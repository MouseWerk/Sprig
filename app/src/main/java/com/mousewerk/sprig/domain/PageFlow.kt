package com.mousewerk.sprig.domain

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Turns the lines of a PDF page into text that flows: columns one after the other, paragraphs joined,
 * running heads left out, pictures and tables kept as cut-outs. Places are shares of the page from its
 * top left. The iOS app has the same rules (PageFlow.swift).
 */
object PageFlow {
  data class Rect(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val width get() = right - left
    val height get() = bottom - top
    fun union(o: Rect) = Rect(min(left, o.left), min(top, o.top), max(right, o.right), max(bottom, o.bottom))
    /** The part of the lower one's height both share. */
    fun overlap(o: Rect) = max(0.0, min(bottom, o.bottom) - max(top, o.top)) / max(0.0001, min(height, o.height))
  }

  /** One line, or the part of it between two wide gaps. */
  data class Line(val text: String, val rect: Rect, /** Its first character in the page's text. */ val start: Int = 0) {
    /** The characters a mark at [r] covers, by its share of the line, rounded to whole words. */
    fun covered(r: Rect): Pair<Int, Int>? {
      if (r.overlap(rect) <= 0.5 || r.right <= rect.left + 0.002 || r.left >= rect.right - 0.002 || text.isEmpty()) return null
      fun at(x: Double) = ((x - rect.left) / max(0.0001, rect.width) * text.length).coerceIn(0.0, text.length.toDouble())
      val words = Regex("\\S+").findAll(text).map { it.range.first to it.range.last + 1 }.toList()
      val from = words.minByOrNull { abs(it.first - at(r.left)) }?.first ?: return null
      val to = words.filter { it.second > from }.minByOrNull { abs(it.second - at(r.right)) }?.second ?: return null
      return from to to
    }
  }
  enum class Kind { PARAGRAPH, HEADING, ITEM, CUTOUT }
  /** Where a stretch of a block's text stands on the pages. */
  data class Piece(val at: Int, val length: Int, val page: Int, val line: Line)
  data class Block(val kind: Kind, val page: Int, val rect: Rect, val text: String = "", val pieces: List<Piece> = emptyList(), private val size: Double = 0.0) {
    internal val height get() = size
  }
  /** Characters [from] until [to] of a line. */
  data class Place(val page: Int, val line: Line, val from: Int, val to: Int)

  // Running heads

  /** The lines of a page without running heads and page numbers: what stands at the same height, digits aside, on at least 3 of 5 pages in a row. Larger print is a heading, even if the next page has the same one. */
  fun body(index: Int, pages: (Int) -> List<Line>): List<Line> {
    fun bare(l: Line) = l.text.filter { !it.isDigit() && !it.isWhitespace() }
    val around = (index - 2..index + 2).filter { it != index }.map(pages)
    val own = pages(index); val usual = usualSize(own)
    return own.filter { l ->
      if (l.rect.bottom >= 0.12 && l.rect.top <= 0.88 || own.size >= 3 && l.rect.height >= usual * 1.15) return@filter true
      val text = bare(l)
      around.count { p -> p.any { abs(it.rect.top - l.rect.top) <= 0.01 && bare(it) == text } } < 2
    }
  }

  // Order

  /** Three or more rows of at least three parts each are a table: cut out as one picture, since its text makes no sense in a row. */
  fun tables(lines: List<Line>): Pair<List<Line>, List<Rect>> {
    val rows = ArrayList<MutableList<Line>>()
    for (l in lines.sortedBy { it.rect.top }) { val last = rows.lastOrNull(); if (last != null && last[0].rect.overlap(l.rect) > 0.5) last += l else rows += mutableListOf(l) }
    val found = ArrayList<Rect>()
    var run = ArrayList<List<Line>>()
    fun close() { if (run.size >= 3) found += run.flatten().map { it.rect }.reduce(Rect::union); run = ArrayList() }
    for (row in rows) {
      if (row.size >= 3 && (run.isEmpty() || row[0].rect.top - run.last()[0].rect.bottom < 0.04)) run += row
      else { close(); if (row.size >= 3) run += row }
    }
    close()
    return lines.filter { l -> found.none { l.rect.top >= it.top - 0.001 && l.rect.bottom <= it.bottom + 0.001 } } to found
  }

  /** Where a gap runs down between two columns. */
  fun gutter(lines: List<Line>): Double? {
    if (lines.size < 6) return null
    val total = lines.sumOf { it.rect.height }
    var best: Pair<Double, Double>? = null
    for (step in 0..120) {
      val x = 0.2 + step * 0.005
      val left = lines.filter { it.rect.right <= x + 0.01 }.map { it.rect }
      val right = lines.filter { it.rect.right > x + 0.01 && it.rect.left >= x - 0.01 }.map { it.rect }
      val crossing = lines.filter { it.rect.right > x + 0.01 && it.rect.left < x - 0.01 }.sumOf { it.rect.height }
      if (crossing > total * 0.25 || left.size < 3 || right.size < 3) continue
      // Side by side, not one below the other
      if (left.reduce(Rect::union).overlap(right.reduce(Rect::union)) <= 0.5 || right.sumOf { it.height } < total * 0.15 || left.sumOf { it.height } < total * 0.15) continue
      if (crossing < (best?.second ?: Double.MAX_VALUE) - 1e-9) best = x to crossing
    }
    return best?.first
  }

  /** Lines in rows from top to bottom, each from left to right. */
  private fun inRows(lines: List<Line>): List<Line> {
    val rows = ArrayList<MutableList<Line>>()
    for (l in lines.sortedBy { it.rect.top }) { val last = rows.lastOrNull(); if (last != null && last[0].rect.overlap(l.rect) > 0.5) last += l else rows += mutableListOf(l) }
    return rows.flatMap { r -> r.sortedBy { it.rect.left } }
  }

  /** Lines in the order they are read, as runs that stand below each other in one column. */
  fun columns(lines: List<Line>, depth: Int = 0): List<List<Line>> {
    if (lines.isEmpty()) return emptyList()
    val sorted = inRows(lines)
    val x = (if (depth < 3) gutter(lines) else null) ?: return listOf(sorted)
    val out = ArrayList<List<Line>>()
    val left = ArrayList<Line>(); val right = ArrayList<Line>()
    fun flush() { out += columns(left.toList(), depth + 1); out += columns(right.toList(), depth + 1); left.clear(); right.clear() }
    for (l in sorted) when {
      l.rect.right <= x + 0.01 -> left += l
      l.rect.left >= x - 0.01 -> right += l
      else -> {
        flush()
        // Lines over the whole width stay together
        val last = out.lastOrNull()
        if (last != null && last.last().rect.let { it.left < x - 0.01 && it.right > x + 0.01 }) out[out.lastIndex] = last + l else out += listOf(l)
      }
    }
    flush()
    return out
  }

  /** The columns of a page as areas, in the order they are read. */
  fun areas(lines: List<Line>): List<Rect> = columns(lines).filter { it.isNotEmpty() }.map { run -> run.map { it.rect }.reduce(Rect::union) }

  /** The area at a place, or the nearest one if it is not far. */
  fun area(x: Double, y: Double, areas: List<Rect>): Int? {
    fun away(r: Rect) = maxOf(0.0, r.left - x, x - r.right) + maxOf(0.0, r.top - y, y - r.bottom)
    return areas.indices.minByOrNull { away(areas[it]) }?.takeIf { away(areas[it]) < 0.05 }
  }

  // Paragraphs

  private val item = Regex("""^\s*([•‣▪▸●○◦■□–—➢➤✓·*-]|\(?\d{1,2}[.)]|\(?[a-zA-Z][.)])\s+\S""")
  fun isItem(text: String) = item.containsMatchIn(text)
  private fun ends(text: String) = text.trim().lastOrNull()?.let { it in ".:?!…" } ?: false

  /** Adds a line to a paragraph, without the hyphen of a divided word. */
  fun join(text: String, next: String): String {
    val last = text.lastOrNull() ?: return next
    if (last == '\u00ad') return text.dropLast(1) + next
    if ((last == '-' || last == '‐') && text.dropLast(1).lastOrNull()?.isLetter() == true && next.firstOrNull()?.isLetter() == true)
      return if (next.first().isLowerCase()) text.dropLast(1) + next else text + next
    return "$text $next"
  }

  /**
   * [tight] is only as high as the letters that are there: "zusammen." is lower than "Das Herz".
   * The line's full height, from the top of tall letters to the bottom of deep ones, makes lines comparable.
   * [grain]: the bounds come in whole points, rounded outward, which adds a point or so in all.
   */
  fun fullHeight(text: String, tight: Rect, grain: Double = 0.0): Rect {
    val tall = text.any { it.isUpperCase() || it.isDigit() || it in "bdfhklijtäöüß([{/|!?\"'„“”‚‘’%&" || it.code in 0xE0..0xFF }
    val deep = text.any { it in "gjpqy,;()[]{}/|„‚ç" }
    if (text.none { it.isLetterOrDigit() } || tall && deep) return tight
    val em = max(tight.height / 2, tight.height - 1.3 * grain) / ((if (tall) 0.7 else 0.46) + (if (deep) 0.21 else 0.0))
    return Rect(tight.left, tight.top - if (tall) 0.0 else 0.24 * em, tight.right, tight.bottom + if (deep) 0.0 else 0.21 * em)
  }

  /** The usual height of the document's lines, by how much text has it. */
  fun usualSize(lines: List<Line>): Double {
    val sorted = lines.filter { it.text.length > 1 }.sortedBy { it.rect.height }
    val half = sorted.sumOf { it.text.length } / 2
    var sum = 0
    for (l in sorted) { sum += l.text.length; if (sum > half) return l.rect.height }
    return sorted.lastOrNull()?.rect?.height ?: 0.0
  }

  /** The blocks of one page. [pictures] are the places without text that show something. */
  fun blocks(lines: List<Line>, page: Int, usual: Double, pictures: List<Rect> = emptyList()): List<Block> {
    val (rest, tables) = tables(lines)
    // Cut-outs take part in the order as lines without text
    val all = rest.filter { it.text.isNotBlank() } + (tables + pictures).map { Line("", it) }
    val out = ArrayList<Block>()
    for (column in columns(all)) {
      val texts = column.filter { it.text.isNotEmpty() }
      val lefts = texts.map { it.rect.left }.sorted()
      val left = lefts.getOrElse(lefts.size / 10) { 0.0 }; val right = texts.maxOfOrNull { it.rect.right } ?: 1.0
      val steps = texts.zipWithNext { a, b -> b.rect.top - a.rect.top }.filter { it > 0 }.sorted()
      val step = steps.getOrElse(steps.size / 2) { 0.0 }
      var previous: Line? = null
      for (l in column) {
        if (l.text.isEmpty()) { out += Block(Kind.CUTOUT, page, l.rect); previous = null; continue }
        val text = l.text.trim()
        val large = usual > 0 && l.rect.height >= usual * 1.15 && text.length < 200
        // "3. Effects" in larger print is a heading, not a list
        val item = isItem(text) && !(large && text.first().isDigit())
        val heading = large && !item
        val p = previous; val last = out.lastOrNull()
        if (p != null && last != null && last.kind != Kind.CUTOUT && !item && sameParagraph(p, l, last, heading, left, right, step)) out[out.lastIndex] = append(l, text, last, page)
        // The sentence goes on at the top of the next column
        else if (p == null && l === column.first() && last != null && !item && !heading && goesOn(last, Block(Kind.PARAGRAPH, page, l.rect, text))) out[out.lastIndex] = append(l, text, last, page)
        else out += append(l, text, Block(if (item) Kind.ITEM else if (heading) Kind.HEADING else Kind.PARAGRAPH, page, l.rect, size = l.rect.height), page)
        previous = l
      }
    }
    return out
  }

  private fun sameParagraph(p: Line, l: Line, block: Block, heading: Boolean, left: Double, right: Double, step: Double): Boolean {
    if (heading != (block.kind == Kind.HEADING)) return false
    if (abs(l.rect.height - block.height) > block.height * if (heading) 0.12 else 0.25) return false
    // Parts of one line, on either side of a wide gap
    if (p.rect.overlap(l.rect) > 0.5) return true
    if (step > 0 && l.rect.top - p.rect.top > step * 1.4) return false
    if (heading) return true
    if (ends(p.text) && p.rect.right < left + (right - left) * 0.8) return false
    // A short line over text that is set in: a heading in the same size
    if (block.kind == Kind.PARAGRAPH && p.rect.right < left + (right - left) * 0.5 && l.rect.left - p.rect.left > 0.01) return false
    // The first line of a paragraph is set in; a list's further lines are, too
    if (block.kind == Kind.PARAGRAPH && l.rect.left - left > 0.015 && l.rect.left - p.rect.left > 0.01) return false
    if (block.kind == Kind.ITEM && l.rect.left < block.rect.left - 0.01) return false
    return true
  }

  private fun append(l: Line, text: String, b: Block, page: Int): Block {
    val joined = if (b.text.isEmpty()) text else join(b.text, text)
    val at = joined.length - text.length
    // A hyphen that went shortens the piece before
    val before = b.pieces.lastOrNull()?.let { b.pieces.dropLast(1) + it.copy(length = min(it.length, max(0, at - it.at))) }.orEmpty()
    return b.copy(text = joined, pieces = before + Piece(at, text.length, page, l), rect = if (b.page == page) b.rect.union(l.rect) else b.rect)
  }

  /** Whether the text goes on from the last block of a page to the first of the next. */
  fun goesOn(a: Block, b: Block): Boolean {
    if (a.kind != Kind.PARAGRAPH && a.kind != Kind.ITEM || b.kind != Kind.PARAGRAPH || b.text.isEmpty() || ends(a.text)) return false
    return a.text.endsWith("-") || b.text.first().isLowerCase()
  }

  /** [a] with the text of [b], which begins the next page. */
  fun joined(a: Block, b: Block): Block = b.pieces.fold(a) { all, p -> append(p.line, p.line.text.trim(), all, p.page) }

  /** The block text's characters [from] until [to] as stretches of the pages' lines. */
  fun places(b: Block, from: Int, to: Int): List<Place> = b.pieces.mapNotNull { p ->
    val a = max(from, p.at); val z = min(to, p.at + p.length)
    if (a < z) Place(p.page, p.line, a - p.at, z - p.at) else null
  }
}
