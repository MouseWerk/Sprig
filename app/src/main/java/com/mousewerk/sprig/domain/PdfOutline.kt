package com.mousewerk.sprig.domain

import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

/** One line of a document's table of contents; [page] counts from 0, -1 when it leads nowhere. */
data class OutlineEntry(val title: String, val page: Int, val depth: Int)

/**
 * Reads the table of contents out of a PDF. Android's own PDF classes don't
 * offer it, so this follows the file's cross references just far enough for
 * the outline and the order of the pages. Anything odd means: no contents.
 */
object PdfOutline {
  private const val MAX = 3000

  fun read(file: File): List<OutlineEntry> = try {
    RandomAccessFile(file, "r").use { f -> PdfFile(f.channel.map(FileChannel.MapMode.READ_ONLY, 0, minOf(f.length(), Int.MAX_VALUE.toLong()))).outline() }
  } catch (_: Exception) { emptyList() } catch (_: StackOverflowError) { emptyList() } catch (_: OutOfMemoryError) { emptyList() }

  /** Pages after [page] before the next entry starts; null before the first entry or with fewer than two. */
  fun pagesLeft(list: List<OutlineEntry>, page: Int, pages: Int): Int? {
    val starts = list.map { it.page }.filter { it in 0 until pages }.distinct().sorted()
    if (starts.size < 2 || page !in starts.first() until pages) return null
    return (starts.firstOrNull { it > page } ?: pages) - page - 1
  }

  private fun PdfFile.outline(): List<OutlineEntry> {
    references(start())
    // With a password the titles are unreadable too
    if (encrypted) return emptyList()
    val catalog = dict(root) ?: return emptyList()
    val first = dict(catalog["Outlines"])?.get("First") ?: return emptyList()
    val order = HashMap<Int, Int>(); var count = 0
    val seenPages = HashSet<Int>()
    fun pages(o: Any?, depth: Int) {
      if (depth > 40 || o is PdfRef && !seenPages.add(o.number)) return
      val d = dict(o) ?: return
      val kids = list(d["Kids"])
      if (kids == null) { if (o is PdfRef) order[o.number] = count; count++ } else kids.forEach { pages(it, depth + 1) }
    }
    pages(catalog["Pages"], 0)

    val names = HashMap<String, Any?>()
    dict(catalog["Dests"])?.let { names += it }
    fun tree(o: Any?, depth: Int) {
      val d = dict(o) ?: return
      if (depth > 20) return
      list(d["Names"])?.chunked(2)?.forEach { if (it.size == 2) (value(it[0]) as? PdfText)?.let { k -> names.putIfAbsent(String(k.bytes, Charsets.ISO_8859_1), it[1]) } }
      list(d["Kids"])?.forEach { tree(it, depth + 1) }
    }
    dict(catalog["Names"])?.get("Dests")?.let { tree(it, 0) }

    fun page(o: Any?, depth: Int = 0): Int {
      if (depth > 5) return -1
      return when (val v = value(o)) {
        is PdfName -> page(names[v.value], depth + 1)
        is PdfText -> page(names[String(v.bytes, Charsets.ISO_8859_1)], depth + 1)
        is Map<*, *> -> page(v["D"], depth + 1)
        is List<*> -> when (val p = v.firstOrNull()) { is PdfRef -> order[p.number] ?: -1; is Double -> p.toInt().takeIf { it in 0 until count } ?: -1; else -> -1 }
        else -> -1
      }
    }

    val out = ArrayList<OutlineEntry>(); val seen = HashSet<Int>()
    fun walk(start: Any?, depth: Int) {
      var o = start
      while (o is PdfRef && seen.add(o.number) && out.size < MAX) {
        val d = dict(o) ?: return
        val title = (value(d["Title"]) as? PdfText)?.let(::decode).orEmpty().replace(Regex("[\\s\\p{Cntrl}]+"), " ").trim()
        val to = d["Dest"] ?: dict(d["A"])?.takeIf { value(it["S"]) == PdfName("GoTo") }?.get("D")
        if (title.isNotEmpty()) out += OutlineEntry(title, page(to), depth)
        if (depth < 8) walk(d["First"], if (title.isEmpty()) depth else depth + 1)
        o = d["Next"]
      }
    }
    walk(first, 0)
    return out
  }

  private fun decode(t: PdfText): String {
    val b = t.bytes
    return when {
      b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16BE)
      b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16LE)
      b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte() -> String(b, 3, b.size - 3, Charsets.UTF_8)
      // PDF's own set is Latin-1 but for a few signs
      else -> buildString { for (x in b) append(signs[x.toInt() and 255] ?: (x.toInt() and 255).toChar()) }
    }
  }
  private val signs = mapOf(0x80 to '\u2022', 0x81 to '\u2020', 0x82 to '\u2021', 0x83 to '\u2026', 0x84 to '\u2014', 0x85 to '\u2013', 0x8B to '\u2030', 0x8C to '\u201E', 0x8D to '\u201C', 0x8E to '\u201D', 0x8F to '\u2018', 0x90 to '\u2019', 0x91 to '\u201A', 0x92 to '\u2122', 0x93 to '\uFB01', 0x94 to '\uFB02', 0xA0 to '\u20AC')
}
