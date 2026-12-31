package com.mousewerk.sprig.domain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.InflaterInputStream

/*
 * The parts of a PDF Android's own classes don't show: just enough to follow
 * the cross references from object to object. Whatever is odd throws.
 */

/**
 * The first [length] bytes of a file, mapped rather than read. Windows doesn't
 * let a mapped file be replaced or deleted, so there they are read.
 */
internal fun pdfBytes(f: RandomAccessFile, length: Long): ByteBuffer =
  if (File.separatorChar != '\\') f.channel.map(FileChannel.MapMode.READ_ONLY, 0, length)
  else ByteBuffer.wrap(ByteArray(length.toInt()).also { f.seek(0); f.readFully(it) })

internal data class PdfRef(val number: Int) { var generation = 0 }
internal data class PdfName(val value: String)
internal class PdfText(val bytes: ByteArray)
internal class PdfStream(val dict: Map<String, Any?>, val at: Int)
internal object PdfEnd

internal class PdfLexer(val b: ByteBuffer, var at: Int) {
  val end = b.limit()
  fun peek() = if (at < end) b.get(at).toInt() and 255 else -1
  private fun isSpace(c: Int) = c == 0 || c == 9 || c == 10 || c == 12 || c == 13 || c == 32
  private fun isDelimiter(c: Int) = c == -1 || isSpace(c) || c.toChar() in "()<>[]{}/%"
  fun skip() { while (true) { val c = peek(); if (c == '%'.code) { while (peek() != -1 && peek() != 10 && peek() != 13) at++ } else if (c != -1 && isSpace(c)) at++ else return } }
  fun word(): String { skip(); val s = StringBuilder(); while (!isDelimiter(peek()) && s.length < 256) s.append(b.get(at++).toInt().and(255).toChar()); return s.toString() }

  /** The next object; [PdfEnd] at a closing bracket. */
  fun next(depth: Int = 0): Any? {
    require(depth < 60)
    skip()
    when (peek()) {
      -1 -> throw IllegalStateException("end")
      '/'.code -> { at++; val s = StringBuilder(); while (!isDelimiter(peek())) { var c = b.get(at++).toInt() and 255; if (c == '#'.code && at + 1 < end) { val h = hex(b.get(at)) * 16 + hex(b.get(at + 1)); if (h >= 0) { c = h; at += 2 } }; s.append(c.toChar()) }; return PdfName(s.toString()) }
      '('.code -> return literal()
      '['.code -> { at++; val list = ArrayList<Any?>(); while (true) { val o = next(depth + 1); if (o === PdfEnd) return list; list += o } }
      ']'.code -> { at++; return PdfEnd }
      '>'.code -> { at++; if (peek() == '>'.code) at++; return PdfEnd }
      '<'.code -> {
        at++
        if (peek() != '<'.code) return hexText()
        at++
        val map = HashMap<String, Any?>()
        while (true) { val k = next(depth + 1); if (k === PdfEnd) break; map[(k as PdfName).value] = next(depth + 1) }
        val back = at
        skip()
        if (at + 6 <= end && "stream".indices.all { b.get(at + it).toInt() == "stream"[it].code }) { at += 6; if (peek() == 13) at++; if (peek() == 10) at++; return PdfStream(map, at) }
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
      if (g.isNotEmpty() && g.all { it in '0'..'9' }) { skip(); if (peek() == 'R'.code) { at++; if (isDelimiter(peek())) return w.toIntOrNull()?.let { PdfRef(it).also { r -> r.generation = g.toIntOrNull() ?: 0 } } /* Apple's writer sometimes points to objects with impossible numbers: nothing there */ } }
      at = back
    }
    return n
  }

  private fun hex(c: Byte) = Character.digit(c.toInt().toChar(), 16)
  private fun hexText(): PdfText {
    val out = ByteArrayOutputStream(); var high = -1
    while (true) { val c = peek(); if (c == -1) break; at++; if (c == '>'.code) break; val v = Character.digit(c.toChar(), 16); if (v < 0) continue; if (high < 0) high = v else { out.write(high * 16 + v); high = -1 } }
    if (high >= 0) out.write(high * 16)
    return PdfText(out.toByteArray())
  }
  private fun literal(): PdfText {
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
    return PdfText(out.toByteArray())
  }
}

internal class PdfFile(val b: ByteBuffer) {
  /** Where an object is: an offset, or a place inside a packed stream of objects. */
  val places = HashMap<Int, Pair<Int, Int>>()
  private val packed = HashMap<Int, Map<Int, Any?>>()
  private val opened = HashMap<Int, Any?>()
  /** The packed streams [source] read last. */
  private val plain = object : LinkedHashMap<Int, ByteArray>(16, 0.75f, true) { override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ByteArray>) = size > 8 }
  var root: Any? = null
  var encrypted = false
  /** The newest list of objects and whether it is packed. */
  var trailer: Map<String, Any?> = emptyMap(); private set
  var isPacked = false; private set

  @Suppress("UNCHECKED_CAST")
  fun dict(o: Any?): Map<String, Any?>? = when (val v = value(o)) { is Map<*, *> -> v as Map<String, Any?>; is PdfStream -> v.dict; else -> null }
  fun list(o: Any?): List<Any?>? = value(o) as? List<Any?>
  fun int(o: Any?): Int? = (value(o) as? Double)?.toInt()

  fun value(o: Any?): Any? {
    if (o !is PdfRef) return o
    if (o.number in opened) return opened[o.number]
    opened[o.number] = null // An object that leads to itself ends here
    val (kind, at) = places[o.number] ?: return null
    val v = if (kind == 0) at(at) else packed.getOrPut(at) { unpack(at) }[o.number]
    opened[o.number] = v
    return v
  }

  private fun at(offset: Int): Any? { val l = PdfLexer(b, offset); l.word(); l.word(); check(l.word() == "obj"); return l.next() }

  fun content(s: PdfStream): ByteArray {
    val n = int(s.dict["Length"]) ?: throw IllegalStateException("length")
    check(n >= 0 && s.at + n <= b.limit())
    val raw = ByteArray(n); val copy = b.duplicate(); copy.position(s.at); copy.get(raw)
    val filter = value(s.dict["Filter"]).let { if (it is List<*>) value(it.singleOrNull()) else it } as? PdfName ?: return raw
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
    val s = value(PdfRef(number)) as? PdfStream ?: return emptyMap()
    val d = ByteBuffer.wrap(content(s)); val head = PdfLexer(d, 0); val first = int(s.dict["First"]) ?: return emptyMap()
    val index = (0 until (int(s.dict["N"]) ?: 0)).map { head.word().toInt() to head.word().toInt() }
    return index.associate { (n, at) -> n to runCatching { PdfLexer(d, first + at).next() }.getOrNull() }
  }

  fun references(start: Int) {
    val seen = HashSet<Int>(); val todo = ArrayDeque(listOf(start))
    var newest = true
    while (todo.isNotEmpty()) {
      val at = todo.removeFirst()
      if (at !in 0 until b.limit() || !seen.add(at)) continue
      val l = PdfLexer(b, at)
      val more: Map<String, Any?>
      val packed = l.word() != "xref"
      if (!packed) {
        while (true) {
          val w = l.word()
          if (w == "trailer") break
          val from = w.toInt(); val n = l.word().toInt()
          for (k in 0 until n) { val offset = l.word().toLong(); l.word(); if (l.word() == "n" && offset < b.limit()) places.putIfAbsent(from + k, 0 to offset.toInt()) }
        }
        @Suppress("UNCHECKED_CAST")
        more = l.next() as Map<String, Any?>
        // The hidden half of a file with both kinds comes before the older versions
        int(more["XRefStm"])?.let { todo.addFirst(it) }
      } else {
        val s = at(at) as PdfStream
        more = s.dict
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
      if (newest) { trailer = more; isPacked = packed; newest = false }
      if (root == null) root = more["Root"]
      if (more["Encrypt"] != null) encrypted = true
      (more["Prev"] as? Double)?.let { todo += it.toInt() }
    }
  }

  /** Where the text of an object begins, and in what: the file or an unpacked stream. */
  fun source(o: PdfRef): PdfLexer? {
    val (kind, at) = places[o.number] ?: return null
    if (kind == 0) return PdfLexer(b, at).also { it.word(); it.word(); check(it.word() == "obj") }
    val s = value(PdfRef(at)) as? PdfStream ?: return null
    val d = ByteBuffer.wrap(plain.getOrPut(at) { content(s) }); val head = PdfLexer(d, 0)
    repeat(int(s.dict["N"]) ?: 0) { val n = head.word().toInt(); val from = head.word().toInt(); if (n == o.number) return PdfLexer(d, int(s.dict["First"])!! + from) }
    return null
  }

  fun start(): Int {
    val mark = "startxref"
    for (at in b.limit() - mark.length downTo maxOf(0, b.limit() - 4096)) if (mark.indices.all { b.get(at + it).toInt() == mark[it].code }) return PdfLexer(b, at + mark.length).word().toInt()
    throw IllegalStateException("no startxref")
  }
}
