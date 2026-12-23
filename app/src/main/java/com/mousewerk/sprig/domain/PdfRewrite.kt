package com.mousewerk.sprig.domain

import java.io.OutputStream
import java.util.Locale

/**
 * Writes a PDF anew with only what it still uses: older versions of its parts
 * and whatever nothing points to any more stay behind. Every part is copied as
 * it is, so pages, texts and other apps' annotations don't change. Whatever is
 * odd throws, for a part left out by mistake would be missing in the copy.
 */
internal class PdfRewrite(private val pdf: PdfFile, private val out: OutputStream) {
  private var size = 0L
  private val places = sortedMapOf<Int, Pair<Long, Int>>()

  private fun put(b: ByteArray) { out.write(b); size += b.size }
  private fun put(s: String) = put(s.toByteArray(Charsets.ISO_8859_1))
  private fun put(l: PdfLexer, from: Int, to: Int) {
    val part = ByteArray(1 shl 16); val b = l.b.duplicate(); b.position(from)
    while (b.position() < to) { val n = minOf(part.size, to - b.position()); b.get(part, 0, n); out.write(part, 0, n); size += n }
  }

  /** [listed] are the annotations on the pages: a mark of Sprig that isn't among them was removed. */
  fun write(listed: Set<Int>) {
    check(!pdf.encrypted)
    val head = PdfLexer(pdf.b, 0).let { l -> String(ByteArray(minOf(8, l.end)) { l.b.get(it) }, Charsets.ISO_8859_1) }
    put((if (Regex("%PDF-[12]\\.\\d").matches(head)) head else "%PDF-1.7") + "\n%")
    put(byteArrayOf(-30, -29, -49, -45, 10))
    val root = pdf.root as PdfRef; val info = pdf.trailer["Info"] as? PdfRef
    val todo = ArrayDeque(listOfNotNull(root, info)); val seen = HashSet<Int>()
    while (todo.isNotEmpty()) {
      val ref = todo.removeFirst()
      if (!seen.add(ref.number)) continue
      val place = pdf.places[ref.number] ?: continue // Counts as empty, as before
      val o = pdf.value(ref)
      if (ref.number !in listed && pdf.dict(o)?.keys?.any { it == "SprigGroup" || it == "SprigInk" } == true) continue
      if (place.first == 0) check(PdfLexer(pdf.b, place.second).word().toInt() == ref.number)
      val l = pdf.source(ref) ?: throw IllegalStateException("no source")
      l.skip()
      val from = l.at
      if (o == null) check(l.word() == "null") else l.next()
      places[ref.number] = size to ref.generation
      put("${ref.number} ${ref.generation} obj\n")
      if (o is PdfStream) {
        val n = pdf.int(o.dict["Length"]) ?: throw IllegalStateException("length")
        check(n >= 0 && o.at.toLong() + n <= pdf.b.limit() && PdfLexer(pdf.b, o.at + n).word() == "endstream")
        put(l, from, o.at + n)
        put("\nendstream")
      } else put(l, from, l.at)
      put("\nendobj\n")
      follow(o, todo)
    }
    finish(root, info)
  }

  private fun follow(o: Any?, todo: ArrayDeque<PdfRef>) {
    when (o) {
      is PdfRef -> todo += o
      is List<*> -> o.forEach { follow(it, todo) }
      is Map<*, *> -> o.values.forEach { follow(it, todo) }
      is PdfStream -> follow(o.dict, todo)
    }
  }

  private fun finish(root: PdfRef, info: PdfRef?) {
    check(root.number in places && size < 9_999_999_999)
    val start = size
    put("xref\n0 1\n0000000000 65535 f \n")
    val runs = ArrayList<ArrayList<Int>>()
    for (n in places.keys) if (runs.lastOrNull()?.last() == n - 1) runs.last() += n else runs += arrayListOf(n)
    for (run in runs) { put("${run[0]} ${run.size}\n"); for (n in run) put(String.format(Locale.ROOT, "%010d %05d n \n", places[n]!!.first, places[n]!!.second)) }
    put("trailer\n<</Size ${places.lastKey() + 1}/Root ${root.number} ${root.generation} R")
    if (info != null && info.number in places) put("/Info ${info.number} ${info.generation} R")
    pdf.list(pdf.trailer["ID"])?.let { ids -> put("/ID[${ids.joinToString("") { id -> "<" + (pdf.value(id) as PdfText).bytes.joinToString("") { "%02X".format(it) } + ">" }}]") }
    put(">>\nstartxref\n$start\n%%EOF\n")
  }
}
