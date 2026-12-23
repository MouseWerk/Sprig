package com.mousewerk.sprig.domain

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/**
 * One mark: a line ("pen", "marker") or marked text ("rects", "underline",
 * "strike": left, top, right, bottom per piece). Positions in shares of the
 * page's width as shown.
 */
class PdfMark(val kind: String, /** 0xRRGGBB */ val color: Int, val width: Float, val points: List<Float>, val note: String = "",
  /** The name Sprig gave it; empty for other apps' marks and for lines the iOS app drew. */ val id: String = "",
  /** Its places in the page's list of annotations. */ val at: List<Int> = emptyList()) {
  val isText get() = kind != "pen" && kind != "marker"
}

/**
 * Marks as ordinary annotations in a PDF. They are written as an update at the
 * file's end, the way PDF means changes to be saved: every old byte stays, pages
 * keep their text and sharpness, and other apps can edit or remove the marks.
 *
 * Sprig's own marks are told apart by the keys the iOS app uses: `SprigGroup`
 * ties the lines of one marked text together and names it, `SprigInk` holds the
 * tool of a line. Lines drawn on Android also have a name in `NM`.
 */
object PdfMarks {
  /** What a file holds, by page: Sprig's marks and everybody else's. */
  class Content(val own: Map<Int, List<PdfMark>>, val others: Map<Int, List<PdfMark>>)

  private fun <T> guarded(work: () -> T): T? = try { work() } catch (_: Exception) { null } catch (_: StackOverflowError) { null } catch (_: OutOfMemoryError) { null }

  /** Opens the first [length] bytes, by default all. */
  private fun <T> open(file: File, length: Long = file.length(), work: (PdfFile) -> T): T = RandomAccessFile(file, "r").use { f ->
    check(length < Int.MAX_VALUE - 100_000_000L)
    work(PdfFile(f.channel.map(FileChannel.MapMode.READ_ONLY, 0, length)))
  }

  /** Writes marks into a copy. False when this file can't take marks (protected, damaged or unusual); [to] is not usable then. */
  fun write(from: File, marks: Map<Int, List<PdfMark>>, to: File): Boolean = change(from, emptyMap(), marks, to)

  /** The same, taking the annotations at the places in [remove] off their pages. Throws when [to] can't be written. */
  fun change(from: File, remove: Map<Int, Set<Int>>, add: Map<Int, List<PdfMark>>, to: File): Boolean = append(from, from.length(), remove, add, to)

  private fun append(from: File, length: Long, remove: Map<Int, Set<Int>>, add: Map<Int, List<PdfMark>>, to: File): Boolean {
    val update = guarded { open(from, length) { Update(it).build(remove, add) } } ?: return false
    to.parentFile?.mkdirs()
    to.outputStream().use { out -> start(from, length, out); update.writeTo(out); out.fd.sync() }
    return true
  }

  private fun start(from: File, length: Long, out: java.io.OutputStream) = from.inputStream().use { i ->
    val part = ByteArray(1 shl 16); var left = length
    while (left > 0) { val n = i.read(part, 0, minOf(left, part.size.toLong()).toInt()); if (n < 0) throw java.io.EOFException(); out.write(part, 0, n); left -= n }
  }

  /**
   * A copy to give away, holding exactly the [marks] and nothing Sprig ever
   * wrote besides: an update at the end hides older marks and notes, but their
   * bytes stay in the file. When only Sprig added to the file, the copy starts
   * again from what was there before; otherwise the file is written anew.
   * [remove] and [add] lead from the file as it is to [marks]. False when that
   * isn't possible; [to] is not usable then.
   */
  fun clean(from: File, marks: Map<Int, List<PdfMark>>, remove: Map<Int, Set<Int>>, add: Map<Int, List<PdfMark>>, to: File): Boolean {
    to.parentFile?.mkdirs()
    val first = guarded { before(from) } ?: from.length()
    if (guarded { !traces(from, first) && open(from, first) { own(it) }.own.isEmpty() } == true) {
      if (marks.isNotEmpty()) return append(from, first, emptyMap(), marks, to)
      to.outputStream().use { start(from, first, it) }
      return true
    }
    val temp = File(to.parentFile, "${to.name}.part")
    try {
      if (remove.isEmpty() && add.isEmpty()) from.copyTo(temp, true) else if (!change(from, remove, add, temp)) return false
      val listed = guarded { open(temp) { pdf -> pdf.references(pdf.start()); pages(pdf).flatMap { pdf.list(pdf.dict(it.ref)!!["Annots"]).orEmpty() }.filterIsInstance<PdfRef>().map { it.number }.toSet() } } ?: return false
      var room: java.io.IOException? = null
      val done = guarded { open(temp) { pdf ->
        pdf.references(pdf.start())
        to.outputStream().buffered(1 shl 16).use { out -> try { PdfRewrite(pdf, out).write(listed) } catch (e: java.io.IOException) { room = e; throw e } }
      } }
      room?.let { throw it }
      // The copy has the same pages and marks, or it isn't one
      return done != null && guarded { look(temp) == look(to) } == true
    } finally { temp.delete() }
  }

  /** What a copy must have in common with its file. */
  private fun look(file: File): List<Any> = open(file) { pdf ->
    pdf.references(pdf.start())
    pages(pdf).map { p -> listOf(p.ref.number, p.box, p.turn, pdf.list(pdf.dict(p.ref)!!["Annots"]).orEmpty().size) } + own(pdf).own.toSortedMap().map { (page, l) -> page to l.map { listOf(it.kind, it.id, it.color, it.note, it.points) } }
  }

  /** The file's length before Sprig's first update, or its whole length. Only updates that lie one on the other as Sprig wrote them count. */
  private fun before(file: File): Long {
    var length = file.length()
    while (true) {
      val less = guarded { open(file, length) { pdf ->
        val start = pdf.start()
        pdf.references(start)
        val from = pdf.int(pdf.trailer[FROM])!!
        check(from in 1 until length && start > from)
        // Another program may have carried the key along into an update of its own
        check(open(file, from.toLong()) { it.start() } == pdf.int(pdf.trailer["Prev"]))
        from.toLong()
      } } ?: return length
      length = less
    }
  }

  /** Whether Sprig ever wrote into this part of the file. */
  private fun traces(file: File, length: Long): Boolean = open(file, length) { pdf ->
    val b = pdf.b; val word = "/Sprig".toByteArray()
    (0..b.limit() - word.size).any { at -> b.get(at) == word[0] && word.indices.all { b.get(at + it) == word[it] } }
  }

  /** The key in the trailer of Sprig's updates: how long the file was before. */
  private const val FROM = "SprigFrom"

  /** Every mark in a file that Sprig could change; null when it is protected, damaged or unusual. */
  fun content(from: File): Content? = guarded { open(from) { own(it) } }

  private fun own(pdf: PdfFile): Content {
    pdf.references(pdf.start())
    check(!pdf.encrypted)
    val own = HashMap<Int, List<PdfMark>>(); val others = HashMap<Int, List<PdfMark>>()
    each(pdf, true) { i, found ->
      val texts = LinkedHashMap<Pair<String, String>, PdfMark>(); val lines = ArrayList<PdfMark>(); val rest = ArrayList<PdfMark>()
      for ((mark, a) in found) {
        val group = name(pdf, a["SprigGroup"])
        val tool = name(pdf, a["SprigInk"])
        if (mark.isText && group.isNotEmpty()) texts.merge(mark.kind to group, PdfMark(mark.kind, mark.color, 0f, mark.points, mark.note, group, mark.at)) { a, b -> PdfMark(a.kind, a.color, 0f, a.points + b.points, a.note.ifEmpty { b.note }, group, a.at + b.at) }
        else if (!mark.isText && tool.isNotEmpty()) lines += PdfMark(if (tool == "marker") "marker" else "pen", mark.color, mark.width, mark.points, "", name(pdf, a["NM"]).let { if (it.startsWith(NAME) && lines.none { l -> l.at == mark.at }) it.removePrefix(NAME) else "" }, mark.at)
        else rest += mark
      }
      if (texts.isNotEmpty() || lines.isNotEmpty()) own[i] = texts.values + lines
      if (rest.isNotEmpty()) others[i] = rest
    }
    return Content(own, others)
  }

  /** Pen lines, and marked text when [texts], of a file Sprig can only look at. Android's own renderer leaves lines out. */
  fun read(from: File, texts: Boolean): Map<Int, List<PdfMark>> = guarded {
    open(from) { pdf ->
      pdf.references(pdf.start())
      val out = HashMap<Int, List<PdfMark>>()
      each(pdf, texts) { i, found -> out[i] = found.map { it.first } }
      out
    }
  } ?: emptyMap()

  private const val NAME = "sprig-"

  private fun name(pdf: PdfFile, o: Any?): String = when (val v = pdf.value(o)) { is PdfText -> text(v.bytes); is PdfName -> v.value; else -> "" }
  private fun text(b: ByteArray): String = when {
    b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16BE)
    b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte() -> String(b, 3, b.size - 3, Charsets.UTF_8)
    else -> String(b, Charsets.ISO_8859_1)
  }

  private fun each(pdf: PdfFile, texts: Boolean, page: (Int, List<Pair<PdfMark, Map<String, Any?>>>) -> Unit) = pages(pdf).forEachIndexed { i, p ->
    val list = pdf.list(pdf.dict(p.ref)!!["Annots"]) ?: return@forEachIndexed
    val place = Place(p)
    // One that can't be read is left out, the others stay
    val found = list.flatMapIndexed { n, o -> runCatching { val a = pdf.dict(o)!!; marks(pdf, a, place, n).map { it to a } }.getOrDefault(emptyList()) }.filter { texts || !it.first.isText }
    if (found.isNotEmpty()) page(i, found)
  }

  private fun marks(pdf: PdfFile, a: Map<String, Any?>, place: Place, at: Int): List<PdfMark> {
    fun numbers(o: Any?) = pdf.list(o).orEmpty().map { pdf.value(it) as Double }
    // Hidden, or not meant for the screen
    if ((pdf.int(a["F"]) ?: 0) and (2 or 32) != 0) return emptyList()
    val c = numbers(a["C"])
    val rgb = when (c.size) { 1 -> listOf(c[0], c[0], c[0]); 3 -> c; 4 -> c.take(3).map { (1 - it) * (1 - c[3]) }; else -> listOf(0.0, 0.0, 0.0) }
    val color = rgb.fold(0) { sum, v -> sum * 256 + (v.coerceIn(0.0, 1.0) * 255).roundToInt() }
    val kind = when ((pdf.value(a["Subtype"]) as? PdfName)?.value) {
      "Ink" -> {
        val width = pdf.value(pdf.dict(a["BS"])?.get("W")) as? Double ?: numbers(pdf.list(a["Border"])?.take(3)).getOrNull(2) ?: 1.0
        val clear = (pdf.value(a["CA"]) as? Double ?: 1.0) < 0.9
        return pdf.list(a["InkList"]).orEmpty().map { line -> numbers(line).chunked(2).filter { it.size == 2 }.flatMap { (x, y) -> place.back(x, y) } }
          .filter { it.isNotEmpty() }.map { PdfMark(if (clear) "marker" else "pen", color, (width / place.wide).toFloat(), it, at = listOf(at)) }
      }
      "Highlight" -> "rects"
      "Underline", "Squiggly" -> "underline"
      "StrikeOut" -> "strike"
      else -> return emptyList()
    }
    val rects = numbers(a["QuadPoints"]).chunked(8).filter { it.size == 8 }.flatMap { q ->
      val corners = q.chunked(2).map { (x, y) -> place.back(x, y) }
      listOf(corners.minOf { it[0] }, corners.minOf { it[1] }, corners.maxOf { it[0] }, corners.maxOf { it[1] })
    }
    return if (rects.isEmpty()) emptyList() else listOf(PdfMark(kind, color, 0f, rects, name(pdf, a["Contents"]).trim(), at = listOf(at)))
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

    fun build(remove: Map<Int, Set<Int>>, add: Map<Int, List<PdfMark>>): ByteArrayOutputStream {
      val start = pdf.start()
      pdf.references(start)
      // Protected files want new parts locked with the same key
      check(!pdf.encrypted)
      val pages = pages(pdf)
      next = maxOf(pdf.int(pdf.trailer["Size"]) ?: 0, (pdf.places.keys.maxOrNull() ?: 0) + 1)
      put("\n")
      for (at in (remove.keys + add.keys).toSortedSet()) {
        val page = pages[at]
        val place = Place(page)
        val fresh = add[at].orEmpty().flatMap { annotations(it, place, page.ref) }
        val gone = remove[at].orEmpty()
        if (fresh.isNotEmpty() || gone.isNotEmpty()) page(page.ref, fresh, gone)
      }
      check(places.isNotEmpty())
      finish(start)
      return out
    }

    /** The page once more, with the new marks in its list of annotations and without those that are gone. */
    private fun page(ref: PdfRef, fresh: List<Int>, remove: Set<Int>) {
      val old = pdf.dict(ref)!!["Annots"]
      val all = pdf.list(old).orEmpty()
      // The little window of a note belongs to its mark
      val gone = remove + all.indices.filter { i -> val a = pdf.dict(all[i]); val of = a?.get("Parent"); (pdf.value(a?.get("Subtype")) as? PdfName)?.value == "Popup" && of is PdfRef && remove.any { all.getOrNull(it) == of } }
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
      if (old is PdfRef) pdf.source(old)?.let { inside(it, gone) } else if (old != null) {
        val again = pdf.source(ref)!!.also { it.skip(); it.at += 2 }
        while (true) { val key = again.next(); if (key === PdfEnd) break; if (key == PdfName("Annots")) { inside(again, gone); break }; again.next() }
      }
      for (n in fresh) put(" $n 0 R")
      put("]>>\nendobj\n")
    }

    /** What stands between the brackets of an array, but not the entries in [gone]. */
    private fun inside(l: PdfLexer, gone: Set<Int>) {
      l.skip()
      if (l.peek() != '['.code) return
      l.at++
      var i = 0
      while (true) { l.skip(); val from = l.at; if (l.next() === PdfEnd) return; if (i++ !in gone) copy(l, from, l.at) }
    }
    private fun copy(l: PdfLexer, from: Int, to: Int) { put(" "); for (i in from until to) out.write(l.b.get(i).toInt()); put(" ") }

    private fun n(v: Double) = String.format(Locale.ROOT, "%.2f", v)

    private fun hex(s: String): String = (if (s.all { it.code < 128 }) s.toByteArray(Charsets.US_ASCII) else byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + s.toByteArray(Charsets.UTF_16BE)).joinToString("", "<", ">") { "%02X".format(it) }

    /** One annotation for a line, one per piece for marked text, tied together the way the iOS app does it. */
    private fun annotations(m: PdfMark, place: Place, page: PdfRef): List<Int> {
      val id = m.id.ifEmpty { UUID.randomUUID().toString() }
      if (!m.isText) return listOfNotNull(annotation(m, m.points, place, page, "/SprigInk(${m.kind})/NM${hex(NAME + id)}"))
      return m.points.chunked(4).filter { it.size == 4 }.mapIndexedNotNull { i, r -> annotation(m, r, place, page, "/SprigGroup${hex(id)}/NM${hex("$NAME$id-$i")}" + if (i == 0 && m.note.isNotBlank()) "/Contents${hex(m.note)}" else "") }
    }

    private fun annotation(m: PdfMark, shares: List<Float>, place: Place, page: PdfRef, more: String): Int? {
      val points = shares.chunked(2).filter { it.size == 2 }.map { place.of(it[0], it[1]) }
      if (points.isEmpty()) return null
      val w = if (m.isText) maxOf(0.8, (shares[3] - shares[1]) * place.wide / 14) else m.width * place.wide
      val edge = if (m.isText) 0.0 else w
      val box = listOf(points.minOf { it.first } - edge, points.minOf { it.second } - edge, points.maxOf { it.first } + edge, points.maxOf { it.second } + edge).joinToString(" ", transform = ::n)
      val color = listOf(m.color shr 16, m.color shr 8, m.color).joinToString(" ") { String.format(Locale.ROOT, "%.4f", (it and 255) / 255.0) }
      val clear = m.kind == "rects" || m.kind == "marker"
      val draw = StringBuilder(if (clear) "/G gs\n" else "")
      fun at(p: Pair<Double, Double>) = "${n(p.first)} ${n(p.second)}"
      if (m.kind == "rects") {
        val (a, b) = points
        draw.append("$color rg\n${n(minOf(a.first, b.first))} ${n(minOf(a.second, b.second))} ${n(kotlin.math.abs(b.first - a.first))} ${n(kotlin.math.abs(b.second - a.second))} re\nf")
      } else if (m.isText) {
        val v = if (m.kind == "strike") (shares[1] + shares[3]) / 2 else shares[3] - (w / place.wide).toFloat()
        draw.append("$color RG ${n(w)} w\n${at(place.of(shares[0], v))} m ${at(place.of(shares[2], v))} l S")
      } else {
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
      put("<</Type/Annot/Rect[$box]/P ${page.number} ${page.generation} R/F 4/T(Sprig)/C[$color]/AP<</N $look 0 R>>$more")
      if (clear) put("/CA 0.34")
      if (m.isText) {
        put("/Subtype/${when (m.kind) { "underline" -> "Underline"; "strike" -> "StrikeOut"; else -> "Highlight" }}/QuadPoints[")
        for ((u, v) in listOf(shares[0] to shares[1], shares[2] to shares[1], shares[0] to shares[3], shares[2] to shares[3])) place.of(u, v).let { put(" ${n(it.first)} ${n(it.second)}") }
        put("]")
      } else put("/Subtype/Ink/BS<</W ${n(w)}>>/InkList[[${points.joinToString(" ") { "${n(it.first)} ${n(it.second)}" }}]]")
      put(">>\nendobj\n")
      return number
    }

    /** The list of what was added, in the kind the file already uses. */
    private fun finish(before: Int) {
      val at = pdf.b.limit() + out.size()
      if (pdf.isPacked) places[next++] = at to 0
      val rest = StringBuilder("/Size $next/Prev $before/$FROM ${pdf.b.limit()}")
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
