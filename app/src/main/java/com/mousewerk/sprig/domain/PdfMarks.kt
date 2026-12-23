package com.mousewerk.sprig.domain

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.util.Locale
import kotlin.math.roundToInt

/** One line of a pen or marker, or a stretch of marked text ("rects": left, top, right, bottom each). Positions in shares of the page's width as shown. */
class PdfMark(val kind: String, /** 0xRRGGBB */ val color: Int, val width: Float, val points: List<Float>, val note: String = "")

/**
 * Writes marks into a copy of a PDF as ordinary annotations. The copy is the
 * old file byte for byte with an update added at its end, the way PDF means
 * changes to be saved: pages keep their text and sharpness, and other apps can
 * edit or remove the marks.
 */
object PdfMarks {
  /** False when this file can't take marks (protected, damaged or unusual); [to] is not usable then. */
  fun write(from: File, marks: Map<Int, List<PdfMark>>, to: File): Boolean = try {
    val update = RandomAccessFile(from, "r").use { f ->
      check(f.length() < Int.MAX_VALUE - 100_000_000L)
      Update(PdfFile(f.channel.map(FileChannel.MapMode.READ_ONLY, 0, f.length()))).build(marks)
    }
    to.parentFile?.mkdirs()
    to.outputStream().use { out -> from.inputStream().use { it.copyTo(out) }; update.writeTo(out) }
    true
  } catch (_: Exception) { false } catch (_: StackOverflowError) { false } catch (_: OutOfMemoryError) { false }

  /**
   * Pen lines, and [highlights] when wanted, that are in the file already, from
   * another app or a copy Sprig made. Android's own renderer leaves lines out.
   */
  fun read(from: File, highlights: Boolean): Map<Int, List<PdfMark>> = try {
    RandomAccessFile(from, "r").use { f ->
      val pdf = PdfFile(f.channel.map(FileChannel.MapMode.READ_ONLY, 0, minOf(f.length(), Int.MAX_VALUE.toLong())))
      pdf.references(pdf.start())
      val found = HashMap<Int, List<PdfMark>>()
      pages(pdf).forEachIndexed { i, page ->
        val list = pdf.list(pdf.dict(page.ref)!!["Annots"]) ?: return@forEachIndexed
        val place = Place(page)
        // One that can't be read is left out, the others stay
        list.flatMap { a -> runCatching { marks(pdf, pdf.dict(a)!!, place, highlights) }.getOrDefault(emptyList()) }.let { if (it.isNotEmpty()) found[i] = it }
      }
      found
    }
  } catch (_: Exception) { emptyMap() } catch (_: StackOverflowError) { emptyMap() } catch (_: OutOfMemoryError) { emptyMap() }

  private fun marks(pdf: PdfFile, a: Map<String, Any?>, place: Place, highlights: Boolean): List<PdfMark> {
    fun numbers(o: Any?) = pdf.list(o).orEmpty().map { pdf.value(it) as Double }
    val kind = (pdf.value(a["Subtype"]) as? PdfName)?.value
    // Hidden, or not meant for the screen
    if ((pdf.int(a["F"]) ?: 0) and (2 or 32) != 0) return emptyList()
    val c = numbers(a["C"])
    val rgb = when (c.size) { 1 -> listOf(c[0], c[0], c[0]); 3 -> c; 4 -> c.take(3).map { (1 - it) * (1 - c[3]) }; else -> listOf(0.0, 0.0, 0.0) }
    val color = rgb.fold(0) { sum, v -> sum * 256 + (v.coerceIn(0.0, 1.0) * 255).roundToInt() }
    if (kind == "Ink") {
      val width = pdf.value(pdf.dict(a["BS"])?.get("W")) as? Double ?: numbers(pdf.list(a["Border"])?.take(3)).getOrNull(2) ?: 1.0
      val clear = (pdf.value(a["CA"]) as? Double ?: 1.0) < 0.9
      return pdf.list(a["InkList"]).orEmpty().map { line -> numbers(line).chunked(2).filter { it.size == 2 }.flatMap { (x, y) -> place.back(x, y) } }
        .filter { it.isNotEmpty() }.map { PdfMark(if (clear) "marker" else "pen", color, (width / place.wide).toFloat(), it) }
    }
    if (kind != "Highlight" || !highlights) return emptyList()
    val rects = numbers(a["QuadPoints"]).chunked(8).filter { it.size == 8 }.flatMap { q ->
      val corners = q.chunked(2).map { (x, y) -> place.back(x, y) }
      listOf(corners.minOf { it[0] }, corners.minOf { it[1] }, corners.maxOf { it[0] }, corners.maxOf { it[1] })
    }
    return if (rects.isEmpty()) emptyList() else listOf(PdfMark("rects", color, 0f, rects))
  }

  private class Page(val ref: PdfRef, val box: List<Double>, val turn: Int)

  /** Shares of the shown width to points on the page, which may lie on its side. */
  private class Place(p: Page) {
    private val x0 = p.box[0]; private val y0 = p.box[1]; private val x1 = p.box[2]; private val y1 = p.box[3]
    private val turn = p.turn
    val wide = if (turn % 180 == 0) x1 - x0 else y1 - y0
    fun of(u: Float, v: Float): Pair<Double, Double> = when (turn) {
      90 -> x0 + v * wide to y0 + u * wide
      180 -> x1 - u * wide to y0 + v * wide
      270 -> x1 - v * wide to y1 - u * wide
      else -> x0 + u * wide to y1 - v * wide
    }
    fun back(x: Double, y: Double): List<Float> = when (turn) {
      90 -> listOf(y - y0, x - x0)
      180 -> listOf(x1 - x, y - y0)
      270 -> listOf(y1 - y, x1 - x)
      else -> listOf(x - x0, y1 - y)
    }.map { (it / wide).toFloat() }
  }

  private fun pages(pdf: PdfFile): List<Page> {
    val out = ArrayList<Page>(); val seen = HashSet<Int>()
    fun numbers(o: Any?) = pdf.list(o)?.map { pdf.value(it) as Double }?.takeIf { it.size == 4 }?.let { (a, b, c, d) -> listOf(minOf(a, c), minOf(b, d), maxOf(a, c), maxOf(b, d)) }?.takeIf { it[2] > it[0] && it[3] > it[1] }
    fun walk(o: Any?, depth: Int, media: List<Double>?, crop: List<Double>?, turn: Int) {
      check(depth < 40 && o is PdfRef && seen.add(o.number))
      val d = pdf.dict(o)!!
      val m = numbers(d["MediaBox"]) ?: media; val c = numbers(d["CropBox"]) ?: crop; val t = pdf.int(d["Rotate"]) ?: turn
      val kids = pdf.list(d["Kids"])
      if (kids != null) { kids.forEach { walk(it, depth + 1, m, c, t) }; return }
      val sheet = m ?: listOf(0.0, 0.0, 612.0, 792.0)
      val shown = c?.let { listOf(maxOf(it[0], sheet[0]), maxOf(it[1], sheet[1]), minOf(it[2], sheet[2]), minOf(it[3], sheet[3])) }?.takeIf { it[2] > it[0] && it[3] > it[1] } ?: sheet
      out += Page(o, shown, Math.floorMod(t, 360))
    }
    walk(pdf.dict(pdf.root)!!["Pages"], 0, null, null, 0)
    return out
  }

  private class Update(val pdf: PdfFile) {
    private val out = ByteArrayOutputStream()
    private val places = sortedMapOf<Int, Pair<Int, Int>>()
    private var next = 0

    private fun put(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))
    private fun begin(number: Int, generation: Int = 0) { places[number] = pdf.b.limit() + out.size() to generation; put("$number $generation obj\n") }

    fun build(marks: Map<Int, List<PdfMark>>): ByteArrayOutputStream {
      val start = pdf.start()
      pdf.references(start)
      // Protected files want new parts locked with the same key
      check(!pdf.encrypted)
      val pages = pages(pdf)
      next = maxOf(pdf.int(pdf.trailer["Size"]) ?: 0, (pdf.places.keys.maxOrNull() ?: 0) + 1)
      put("\n")
      for ((at, list) in marks.toSortedMap()) {
        if (list.isEmpty()) continue
        val page = pages[at]
        val place = Place(page)
        val fresh = list.mapNotNull { annotation(it, place, page.ref) }
        if (fresh.isNotEmpty()) page(page.ref, fresh)
      }
      check(places.isNotEmpty())
      finish(start)
      return out
    }

    /** The page once more, with the new marks in its list of annotations. */
    private fun page(ref: PdfRef, fresh: List<Int>) {
      val old = pdf.dict(ref)!!["Annots"]
      val l = pdf.source(ref)!!
      l.skip()
      check(l.peek() == '<'.code); l.at++; check(l.peek() == '<'.code); l.at++
      begin(ref.number, ref.generation)
      put("<<")
      while (true) {
        l.skip()
        val from = l.at
        val key = l.next()
        if (key === PdfEnd) break
        l.next()
        if ((key as PdfName).value != "Annots") copy(l, from, l.at)
      }
      put("/Annots[")
      if (old is PdfRef) pdf.source(old)?.let { inside(it) } else if (old != null) {
        val again = pdf.source(ref)!!.also { it.skip(); it.at += 2 }
        while (true) { val key = again.next(); if (key === PdfEnd) break; if (key == PdfName("Annots")) { inside(again); break }; again.next() }
      }
      for (n in fresh) put(" $n 0 R")
      put("]>>\nendobj\n")
    }

    /** What stands between the brackets of an array. */
    private fun inside(l: PdfLexer) { l.skip(); if (l.peek() != '['.code) return; val from = l.at + 1; l.next(); copy(l, from, l.at - 1) }
    private fun copy(l: PdfLexer, from: Int, to: Int) { put(" "); for (i in from until to) out.write(l.b.get(i).toInt()); put(" ") }

    private fun n(v: Double) = String.format(Locale.ROOT, "%.2f", v)

    private fun annotation(m: PdfMark, place: Place, page: PdfRef): Int? {
      val rects = m.kind == "rects"
      val points = m.points.chunked(2).filter { it.size == 2 }.map { place.of(it[0], it[1]) }
      if (points.isEmpty() || rects && points.size % 2 != 0) return null
      val w = m.width * place.wide
      val edge = if (rects) 0.0 else w
      val box = listOf(points.minOf { it.first } - edge, points.minOf { it.second } - edge, points.maxOf { it.first } + edge, points.maxOf { it.second } + edge).joinToString(" ", transform = ::n)
      val color = listOf(m.color shr 16, m.color shr 8, m.color).joinToString(" ") { String.format(Locale.ROOT, "%.3f", (it and 255) / 255.0) }
      val clear = m.kind != "pen"
      val draw = StringBuilder(if (clear) "/G gs\n" else "")
      if (rects) {
        // One path, so parts that overlap don't get darker
        draw.append("$color rg\n")
        for ((a, b) in points.chunked(2)) draw.append("${n(minOf(a.first, b.first))} ${n(minOf(a.second, b.second))} ${n(kotlin.math.abs(b.first - a.first))} ${n(kotlin.math.abs(b.second - a.second))} re\n")
        draw.append("f")
      } else {
        fun at(p: Pair<Double, Double>) = "${n(p.first)} ${n(p.second)}"
        fun middle(a: Pair<Double, Double>, b: Pair<Double, Double>, s: Double) = a.first + (b.first - a.first) * s to a.second + (b.second - a.second) * s
        draw.append("$color RG ${n(w)} w ${if (clear) 2 else 1} J 1 j\n${at(points[0])} m\n")
        // The same soft curves as on screen
        var here = points[0]
        for (k in 1 until points.size) { val end = middle(points[k - 1], points[k], 0.5); draw.append("${at(middle(here, points[k - 1], 2 / 3.0))} ${at(middle(end, points[k - 1], 2 / 3.0))} ${at(end)} c\n"); here = end }
        draw.append("${n(points.last().first + if (points.size == 1) 0.01 else 0.0)} ${n(points.last().second)} l S")
      }
      val look = next++
      begin(look)
      put("<</Type/XObject/Subtype/Form/BBox[$box]/Resources<<${if (clear) "/ExtGState<</G<</ca 0.34/CA 0.34/BM/Multiply>>>>" else ""}>>/Length ${draw.length}>>\nstream\n$draw\nendstream\nendobj\n")
      val number = next++
      begin(number)
      put("<</Type/Annot/Rect[$box]/P ${page.number} ${page.generation} R/F 4/T(Sprig)/C[$color]/AP<</N $look 0 R>>")
      if (clear) put("/CA 0.34")
      if (rects) {
        put("/Subtype/Highlight/QuadPoints[")
        for (r in m.points.chunked(4)) if (r.size == 4) for ((u, v) in listOf(r[0] to r[1], r[2] to r[1], r[0] to r[3], r[2] to r[3])) place.of(u, v).let { put(" ${n(it.first)} ${n(it.second)}") }
        put("]")
      } else put("/Subtype/Ink/BS<</W ${n(w)}>>/InkList[[${points.joinToString(" ") { "${n(it.first)} ${n(it.second)}" }}]]")
      if (m.note.isNotBlank()) put("/Contents<FEFF${m.note.toByteArray(Charsets.UTF_16BE).joinToString("") { "%02X".format(it) }}>")
      put(">>\nendobj\n")
      return number
    }

    /** The list of what was added, in the kind the file already uses. */
    private fun finish(before: Int) {
      val at = pdf.b.limit() + out.size()
      if (pdf.isPacked) places[next++] = at to 0
      val rest = StringBuilder("/Size $next/Prev $before")
      for (key in listOf("Root", "Info")) (pdf.trailer[key] as? PdfRef)?.let { rest.append("/$key ${it.number} ${it.generation} R") }
      if (pdf.trailer["Root"] == null) (pdf.root as? PdfRef)?.let { rest.append("/Root ${it.number} ${it.generation} R") }
      pdf.list(pdf.trailer["ID"])?.let { ids -> rest.append("/ID[${ids.joinToString("") { id -> "<" + (pdf.value(id) as PdfText).bytes.joinToString("") { "%02X".format(it) } + ">" }}]") }
      val runs = ArrayList<ArrayList<Int>>()
      for (n in places.keys) if (runs.lastOrNull()?.last() == n - 1) runs.last() += n else runs += arrayListOf(n)
      if (pdf.isPacked) {
        put("${next - 1} 0 obj\n<</Type/XRef$rest/W[1 4 2]/Index[${runs.joinToString(" ") { "${it[0]} ${it.size}" }}]/Length ${places.size * 7}>>\nstream\n")
        for ((offset, generation) in places.values) { out.write(1); for (s in listOf(24, 16, 8, 0)) out.write(offset shr s); out.write(generation shr 8); out.write(generation) }
        put("\nendstream\nendobj\n")
      } else {
        put("xref\n")
        for (run in runs) { put("${run[0]} ${run.size}\n"); for (n in run) put(String.format(Locale.ROOT, "%010d %05d n \n", places[n]!!.first, places[n]!!.second)) }
        put("trailer\n<<$rest>>\n")
      }
      put("startxref\n$at\n%%EOF\n")
    }
  }
}
