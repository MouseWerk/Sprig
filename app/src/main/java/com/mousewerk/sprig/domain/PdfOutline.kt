package com.mousewerk.sprig.domain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.InflaterInputStream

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
    RandomAccessFile(file, "r").use { f -> Reader(f.channel.map(FileChannel.MapMode.READ_ONLY, 0, minOf(f.length(), Int.MAX_VALUE.toLong()))).outline() }
  } catch (_: Exception) { emptyList() } catch (_: StackOverflowError) { emptyList() } catch (_: OutOfMemoryError) { emptyList() }

  /** Pages after [page] before the next entry starts; null before the first entry or with fewer than two. */
  fun pagesLeft(list: List<OutlineEntry>, page: Int, pages: Int): Int? {
    val starts = list.map { it.page }.filter { it in 0 until pages }.distinct().sorted()
    if (starts.size < 2 || page !in starts.first() until pages) return null
    return (starts.firstOrNull { it > page } ?: pages) - page - 1
  }

  private data class Ref(val number: Int)
  private data class Name(val value: String)
  private class Text(val bytes: ByteArray)
  private class Stream(val dict: Map<String, Any?>, val at: Int)
  private object End

  private class Lexer(val b: ByteBuffer, var at: Int) {
    val end = b.limit()
    fun peek() = if (at < end) b.get(at).toInt() and 255 else -1
    private fun isSpace(c: Int) = c == 0 || c == 9 || c == 10 || c == 12 || c == 13 || c == 32
    private fun isDelimiter(c: Int) = c == -1 || isSpace(c) || c.toChar() in "()<>[]{}/%"
    fun skip() { while (true) { val c = peek(); if (c == '%'.code) { while (peek() != -1 && peek() != 10 && peek() != 13) at++ } else if (c != -1 && isSpace(c)) at++ else return } }
    fun word(): String { skip(); val s = StringBuilder(); while (!isDelimiter(peek()) && s.length < 256) s.append(b.get(at++).toInt().and(255).toChar()); return s.toString() }

    /** The next object; [End] at a closing bracket. */
    fun next(depth: Int = 0): Any? {
      require(depth < 60)
      skip()
      when (peek()) {
        -1 -> throw IllegalStateException("end")
        '/'.code -> { at++; val s = StringBuilder(); while (!isDelimiter(peek())) { var c = b.get(at++).toInt() and 255; if (c == '#'.code && at + 1 < end) { val h = hex(b.get(at)) * 16 + hex(b.get(at + 1)); if (h >= 0) { c = h; at += 2 } }; s.append(c.toChar()) }; return Name(s.toString()) }
        '('.code -> return literal()
        '['.code -> { at++; val list = ArrayList<Any?>(); while (true) { val o = next(depth + 1); if (o === End) return list; list += o } }
        ']'.code -> { at++; return End }
        '>'.code -> { at++; if (peek() == '>'.code) at++; return End }
        '<'.code -> {
          at++
          if (peek() != '<'.code) return hexText()
          at++
          val map = HashMap<String, Any?>()
          while (true) { val k = next(depth + 1); if (k === End) break; map[(k as Name).value] = next(depth + 1) }
          val back = at
          skip()
          if (at + 6 <= end && "stream".indices.all { b.get(at + it).toInt() == "stream"[it].code }) { at += 6; if (peek() == 13) at++; if (peek() == 10) at++; return Stream(map, at) }
          at = back
          return map
        }
      }
      val w = word()
      if (w.isEmpty()) { at++; return null }
      val n = w.toDoubleOrNull() ?: return if (w == "true") true else if (w == "false") false else null
      if (w.all { it in '0'..'9' }) {
        val back = at
        val g = word()
        if (g.isNotEmpty() && g.all { it in '0'..'9' }) { skip(); if (peek() == 'R'.code) { at++; if (isDelimiter(peek())) return Ref(w.toInt()) } }
        at = back
      }
      return n
    }

    private fun hex(c: Byte) = Character.digit(c.toInt().toChar(), 16)
    private fun hexText(): Text {
      val out = ByteArrayOutputStream(); var high = -1
      while (true) { val c = peek(); if (c == -1) break; at++; if (c == '>'.code) break; val v = Character.digit(c.toChar(), 16); if (v < 0) continue; if (high < 0) high = v else { out.write(high * 16 + v); high = -1 } }
      if (high >= 0) out.write(high * 16)
      return Text(out.toByteArray())
    }
    private fun literal(): Text {
      at++
      val out = ByteArrayOutputStream(); var open = 1
      while (at < end) {
        val c = b.get(at++).toInt() and 255
        when (c.toChar()) {
          '(' -> { open++; out.write(c) }
          ')' -> { if (--open == 0) break; out.write(c) }
          '\\' -> {
            val e = b.get(at++).toInt().toChar()
            when (e) {
              'n' -> out.write(10); 'r' -> out.write(13); 't' -> out.write(9); 'b' -> out.write(8); 'f' -> out.write(12)
              '\r' -> if (peek() == 10) at++
              '\n' -> {}
              in '0'..'7' -> { var v = e - '0'; repeat(2) { if (peek() in 48..55) v = v * 8 + (b.get(at++) - 48) }; out.write(v and 255) }
              else -> out.write(e.code)
            }
          }
          else -> out.write(c)
        }
      }
      return Text(out.toByteArray())
    }
  }

  private class Reader(val b: ByteBuffer) {
    /** Where an object is: an offset, or a place inside a packed stream of objects. */
    private val places = HashMap<Int, Pair<Int, Int>>()
    private val packed = HashMap<Int, Map<Int, Any?>>()
    private val opened = HashMap<Int, Any?>()
    private var root: Any? = null
    private var encrypted = false

    @Suppress("UNCHECKED_CAST")
    private fun dict(o: Any?): Map<String, Any?>? = when (val v = value(o)) { is Map<*, *> -> v as Map<String, Any?>; is Stream -> v.dict; else -> null }
    private fun list(o: Any?): List<Any?>? = value(o) as? List<Any?>
    private fun int(o: Any?): Int? = (value(o) as? Double)?.toInt()

    private fun value(o: Any?): Any? {
      if (o !is Ref) return o
      if (o.number in opened) return opened[o.number]
      opened[o.number] = null // An object that leads to itself ends here
      val (kind, at) = places[o.number] ?: return null
      val v = if (kind == 0) at(at) else packed.getOrPut(at) { unpack(at) }[o.number]
      opened[o.number] = v
      return v
    }

    private fun at(offset: Int): Any? { val l = Lexer(b, offset); l.word(); l.word(); check(l.word() == "obj"); return l.next() }

    private fun content(s: Stream): ByteArray {
      val n = int(s.dict["Length"]) ?: throw IllegalStateException("length")
      check(n >= 0 && s.at + n <= b.limit())
      val raw = ByteArray(n); val copy = b.duplicate(); copy.position(s.at); copy.get(raw)
      val filter = value(s.dict["Filter"]).let { if (it is List<*>) value(it.singleOrNull()) else it } as? Name ?: return raw
      check(filter.value == "FlateDecode" || filter.value == "Fl")
      val plain = InflaterInputStream(ByteArrayInputStream(raw)).use { i -> val out = ByteArrayOutputStream(); val part = ByteArray(16384); try { while (true) { val k = i.read(part); if (k < 0) break; out.write(part, 0, k); check(out.size() < 64_000_000) } } catch (_: java.io.EOFException) { }; out.toByteArray() }
      val p = dict(value(s.dict["DecodeParms"]).let { if (it is List<*>) it.firstOrNull() else it })
      return if ((int(p?.get("Predictor")) ?: 1) < 10) plain else unfilter(plain, int(p!!["Columns"]) ?: 1, maxOf(1, (int(p["Colors"]) ?: 1) * (int(p["BitsPerComponent"]) ?: 8) / 8))
    }

    /** Undoes PNG's row filters. */
    private fun unfilter(d: ByteArray, columns: Int, wide: Int): ByteArray {
      val row = columns * wide; val rows = d.size / (row + 1); val out = ByteArray(rows * row)
      for (r in 0 until rows) for (i in 0 until row) {
        val x = d[r * (row + 1) + 1 + i].toInt() and 255
        val left = if (i >= wide) out[r * row + i - wide].toInt() and 255 else 0
        val up = if (r > 0) out[(r - 1) * row + i].toInt() and 255 else 0
        val corner = if (r > 0 && i >= wide) out[(r - 1) * row + i - wide].toInt() and 255 else 0
        out[r * row + i] = (x + when (d[r * (row + 1)].toInt()) {
          1 -> left; 2 -> up; 3 -> (left + up) / 2
          4 -> { val p = left + up - corner; val a = kotlin.math.abs(p - left); val u = kotlin.math.abs(p - up); val c = kotlin.math.abs(p - corner); if (a <= u && a <= c) left else if (u <= c) up else corner }
          else -> 0
        }).toByte()
      }
      return out
    }

    private fun unpack(number: Int): Map<Int, Any?> {
      val s = value(Ref(number)) as? Stream ?: return emptyMap()
      val d = ByteBuffer.wrap(content(s)); val head = Lexer(d, 0); val first = int(s.dict["First"]) ?: return emptyMap()
      val index = (0 until (int(s.dict["N"]) ?: 0)).map { head.word().toInt() to head.word().toInt() }
      return index.associate { (n, at) -> n to runCatching { Lexer(d, first + at).next() }.getOrNull() }
    }

    private fun references(start: Int) {
      val seen = HashSet<Int>(); val todo = ArrayDeque(listOf(start))
      while (todo.isNotEmpty()) {
        val at = todo.removeFirst()
        if (at !in 0 until b.limit() || !seen.add(at)) continue
        val l = Lexer(b, at)
        val trailer: Map<String, Any?>
        if (l.word() == "xref") {
          while (true) {
            val w = l.word()
            if (w == "trailer") break
            val from = w.toInt(); val n = l.word().toInt()
            for (k in 0 until n) { val offset = l.word().toLong(); l.word(); if (l.word() == "n" && offset < b.limit()) places.putIfAbsent(from + k, 0 to offset.toInt()) }
          }
          @Suppress("UNCHECKED_CAST")
          trailer = l.next() as Map<String, Any?>
          // The hidden half of a file with both kinds comes before the older versions
          int(trailer["XRefStm"])?.let { todo.addFirst(it) }
        } else {
          val s = at(at) as Stream
          trailer = s.dict
          val d = content(s); val w = list(s.dict["W"])!!.map { int(it)!! }
          val index = list(s.dict["Index"])?.map { int(it)!! } ?: listOf(0, int(s.dict["Size"])!!)
          var p = 0
          fun field(n: Int, otherwise: Int): Int { if (n == 0) return otherwise; var v = 0L; repeat(n) { v = v * 256 + (d[p++].toInt() and 255) }; return if (v > Int.MAX_VALUE) -1 else v.toInt() }
          for (part in index.chunked(2)) for (k in 0 until part[1]) {
            if (p + w.sum() > d.size) break
            val kind = field(w[0], 1); val x = field(w[1], 0); field(w[2], 0)
            if (kind == 1 && x >= 0) places.putIfAbsent(part[0] + k, 0 to x) else if (kind == 2) places.putIfAbsent(part[0] + k, 1 to x)
          }
        }
        if (root == null) root = trailer["Root"]
        if (trailer["Encrypt"] != null) encrypted = true
        (trailer["Prev"] as? Double)?.let { todo += it.toInt() }
      }
    }

    private fun start(): Int {
      val mark = "startxref"
      for (at in b.limit() - mark.length downTo maxOf(0, b.limit() - 4096)) if (mark.indices.all { b.get(at + it).toInt() == mark[it].code }) return Lexer(b, at + mark.length).word().toInt()
      throw IllegalStateException("no startxref")
    }

    fun outline(): List<OutlineEntry> {
      references(start())
      // With a password the titles are unreadable too
      if (encrypted) return emptyList()
      val catalog = dict(root) ?: return emptyList()
      val first = dict(catalog["Outlines"])?.get("First") ?: return emptyList()
      val order = HashMap<Int, Int>(); var count = 0
      val seenPages = HashSet<Int>()
      fun pages(o: Any?, depth: Int) {
        if (depth > 40 || o is Ref && !seenPages.add(o.number)) return
        val d = dict(o) ?: return
        val kids = list(d["Kids"])
        if (kids == null) { if (o is Ref) order[o.number] = count; count++ } else kids.forEach { pages(it, depth + 1) }
      }
      pages(catalog["Pages"], 0)

      val names = HashMap<String, Any?>()
      dict(catalog["Dests"])?.let { names += it }
      fun tree(o: Any?, depth: Int) {
        val d = dict(o) ?: return
        if (depth > 20) return
        list(d["Names"])?.chunked(2)?.forEach { if (it.size == 2) (value(it[0]) as? Text)?.let { k -> names.putIfAbsent(String(k.bytes, Charsets.ISO_8859_1), it[1]) } }
        list(d["Kids"])?.forEach { tree(it, depth + 1) }
      }
      dict(catalog["Names"])?.get("Dests")?.let { tree(it, 0) }

      fun page(o: Any?, depth: Int = 0): Int {
        if (depth > 5) return -1
        return when (val v = value(o)) {
          is Name -> page(names[v.value], depth + 1)
          is Text -> page(names[String(v.bytes, Charsets.ISO_8859_1)], depth + 1)
          is Map<*, *> -> page(v["D"], depth + 1)
          is List<*> -> when (val p = v.firstOrNull()) { is Ref -> order[p.number] ?: -1; is Double -> p.toInt().takeIf { it in 0 until count } ?: -1; else -> -1 }
          else -> -1
        }
      }

      val out = ArrayList<OutlineEntry>(); val seen = HashSet<Int>()
      fun walk(start: Any?, depth: Int) {
        var o = start
        while (o is Ref && seen.add(o.number) && out.size < MAX) {
          val d = dict(o) ?: return
          val title = (value(d["Title"]) as? Text)?.let(::decode).orEmpty().replace(Regex("[\\s\\p{Cntrl}]+"), " ").trim()
          val to = d["Dest"] ?: dict(d["A"])?.takeIf { value(it["S"]) == Name("GoTo") }?.get("D")
          if (title.isNotEmpty()) out += OutlineEntry(title, page(to), depth)
          if (depth < 8) walk(d["First"], if (title.isEmpty()) depth else depth + 1)
          o = d["Next"]
        }
      }
      walk(first, 0)
      return out
    }

    private fun decode(t: Text): String {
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
}
