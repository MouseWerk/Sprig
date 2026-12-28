package com.mousewerk.sprig.domain

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds the margins of a document's pages, so a phone can show the text as wide as the screen.
 * Works on small pictures of the pages; all places are shares of the page, from its top left.
 * The iOS app has the same rules.
 */
object PageCrop {
  /** Rows of content with less than 2 % blank between them. */
  data class Band(val top: Double, val bottom: Double, val left: Double, val right: Double) {
    val height get() = bottom - top
    val middle get() = (top + bottom) / 2
  }

  /** What one page holds: its bands and its shape (width / height). */
  data class Scan(val bands: List<Band>, val aspect: Double)

  data class Box(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val width get() = right - left
    val height get() = bottom - top
    fun union(o: Box) = Box(min(left, o.left), min(top, o.top), max(right, o.right), max(bottom, o.bottom))
    fun contains(o: Box) = left <= o.left + 0.001 && top <= o.top + 0.001 && right >= o.right - 0.001 && bottom >= o.bottom - 0.001
    companion object { val FULL = Box(0.0, 0.0, 1.0, 1.0) }
  }

  const val SAMPLE_WIDTH = 200
  const val SAMPLES = 12

  /** Reads a page picture, one 0xAARRGGBB number a pixel, top row first. */
  fun scan(px: IntArray, w: Int, h: Int): Scan {
    if (w <= 8 || h <= 8 || px.size < w * h) return Scan(emptyList(), if (h > 0) w.toDouble() / h else 1.0)
    // The paper: the median colour of the page's outer frame
    val fx = max(1, w / 50); val fy = max(1, h / 50)
    val tally = Array(3) { IntArray(256) }
    var n = 0
    for (y in 0 until h) for (x in 0 until w) if (y < fy || y >= h - fy || x < fx || x >= w - fx) {
      val p = px[y * w + x]
      tally[0][p shr 16 and 255]++; tally[1][p shr 8 and 255]++; tally[2][p and 255]++
      n++
    }
    val paper = tally.map { t -> var sum = 0; t.indexOfFirst { sum += it; sum * 2 >= n } }
    fun ink(x: Int, y: Int): Boolean { val p = px[y * w + x]; return abs((p shr 16 and 255) - paper[0]) > 24 || abs((p shr 8 and 255) - paper[1]) > 24 || abs((p and 255) - paper[2]) > 24 }
    fun reaches(need: Int, range: IntRange, hit: (Int) -> Boolean): Boolean { var found = 0; for (i in range) if (hit(i) && ++found == need) return true; return false }
    val runs = ArrayList<IntArray>()
    // Two pixels make a row: a single speck of a scan doesn't
    for (y in 0 until h) if (reaches(2, 0 until w) { ink(it, y) }) {
      val last = runs.lastOrNull()
      if (last != null && y - last[1] - 1 <= 0.02 * h) last[1] = y else runs += intArrayOf(y, y)
    }
    val bands = runs.mapNotNull { (top, bottom) ->
      val need = if (bottom - top >= 3) 2 else 1
      val columns = (0 until w).filter { x -> reaches(need, top..bottom) { ink(x, it) } }
      if (columns.isEmpty()) null else Band(top.toDouble() / h, (bottom + 1.0) / h, columns.first().toDouble() / w, (columns.last() + 1.0) / w)
    }
    return Scan(bands, w.toDouble() / h)
  }

  /** Which pages to look at first: up to [SAMPLES], spread evenly. */
  fun samplePages(pages: List<Int>): List<Int> = if (pages.size <= SAMPLES) pages else (0 until SAMPLES).map { pages[it * (pages.size - 1) / (SAMPLES - 1)] }

  /** The common box for pages of one shape, and where their running heads and page numbers sit. No box: cropping gains too little. */
  class Group(scans: List<Scan>) {
    private val heads = repeated(scans.mapNotNull { edge(it.bands, true)?.middle }, scans.size)
    private val feet = repeated(scans.mapNotNull { edge(it.bands, false)?.middle }, scans.size)
    val box: Box? = scans.mapNotNull { box(it, heads, feet) }.reduceOrNull(Box::union)?.takeIf { it.width <= 0.94 }

    /** The box for one page: the common one, wider where the page needs it. */
    fun box(scan: Scan): Box? {
      val all = box ?: return null
      val own = box(scan, heads, feet) ?: return all
      return if (all.contains(own)) all else all.union(own).takeIf { it.width <= 0.94 }
    }
  }

  /** A low band alone at the very top or bottom: a running head or page number, maybe. */
  private fun edge(bands: List<Band>, top: Boolean): Band? = if (bands.size < 2) null else (if (top) bands.first() else bands.last()).takeIf { it.height < 0.03 }

  /** Only what stands at the same height on at least half of the pages is left out: a heading that appears once must stay. */
  private fun repeated(places: List<Double>, count: Int) = places.filter { p -> val same = places.count { abs(it - p) <= 0.015 }; same >= 2 && same * 2 >= count }

  /** A page's content with a little air, never less than half of the page. */
  private fun box(scan: Scan, heads: List<Double>, feet: List<Double>): Box? {
    var bands = scan.bands
    edge(bands, true)?.let { b -> if (heads.any { abs(it - b.middle) <= 0.015 }) bands = bands.drop(1) }
    edge(bands, false)?.let { b -> if (feet.any { abs(it - b.middle) <= 0.015 }) bands = bands.dropLast(1) }
    if (bands.isEmpty()) return null
    val air = 0.02; val airY = air * scan.aspect
    fun atLeastHalf(from: Double, to: Double): Pair<Double, Double> {
      if (to - from >= 0.5) return max(0.0, from) to min(1.0, to)
      val start = ((from + to) / 2 - 0.25).coerceIn(0.0, 0.5)
      return start to start + 0.5
    }
    val x = atLeastHalf(bands.minOf { it.left } - air, bands.maxOf { it.right } + air)
    val y = atLeastHalf(bands.first().top - airY, bands.last().bottom + airY)
    return Box(x.first, y.first, x.second, y.second)
  }
}
