package com.mousewerk.sprig.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Where in a PDF a card comes from: the document, its page (from 0) and the part of it as fractions [left, top, width, height]. */
@Serializable
data class PagePlace(val doc: String, val page: Int = 0, val rect: List<Double>? = null) {
  /** Taken off the card. Kept as that, so a sync doesn't bring it back; a card that never had a place has none at all. */
  val isRemoved get() = doc.isEmpty()
  /** The part of the page as left, top, right, bottom, if it makes sense. */
  val area: PageFlow.Rect? get() = rect?.let(::area)

  fun stored(): String = json.encodeToString(this)

  companion object {
    private val json = Json { ignoreUnknownKeys = true }
    val REMOVED = PagePlace("")
    fun read(text: String?): PagePlace? = text?.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString<PagePlace>(it) }.getOrNull() }
    fun of(doc: String, page: Int, rects: List<PageFlow.Rect>) = PagePlace(doc, page, rects.reduceOrNull(PageFlow.Rect::union)?.let(::numbers))
    fun numbers(r: PageFlow.Rect) = listOf(r.left, r.top, r.width, r.height).map { Math.round(it * 10000) / 10000.0 }
    fun area(r: List<Double>): PageFlow.Rect? {
      if (r.size != 4 || !r.all(Double::isFinite) || r[2] <= 0 || r[3] <= 0) return null
      val a = PageFlow.Rect(r[0].coerceIn(0.0, 1.0), r[1].coerceIn(0.0, 1.0), (r[0] + r[2]).coerceIn(0.0, 1.0), (r[1] + r[3]).coerceIn(0.0, 1.0))
      return a.takeIf { it.width > 0 && it.height > 0 }
    }
  }
}

/** A part of a page that is covered for learning, in the same fractions. */
@Serializable
data class PageCover(val page: Int, val rect: List<Double>) {
  val area: PageFlow.Rect? get() = PagePlace.area(rect)

  companion object {
    private val json = Json { ignoreUnknownKeys = true }
    /** Each once, in the order of the pages, from the top left. */
    fun sorted(covers: Collection<PageCover>): List<PageCover> = covers.filter { it.page >= 0 && it.area != null }.distinct()
      .sortedWith(compareBy({ it.page }, { it.rect[1] }, { it.rect[0] }, { it.rect[2] }, { it.rect[3] }))
    /** The smallest cover at a place of a page, a little beside it counts too. */
    fun at(covers: List<PageCover>, page: Int, x: Double, y: Double): PageCover? = covers.filter { c -> c.page == page && c.area?.let { x > it.left - 0.01 && x < it.right + 0.01 && y > it.top - 0.006 && y < it.bottom + 0.006 } == true }
      .minByOrNull { it.rect[2] * it.rect[3] }
    /** The part of the page a card about a cover shows: as wide as the page's text, with the lines around it. */
    fun frame(cover: PageFlow.Rect, shown: PageFlow.Rect) = PageFlow.Rect(shown.left, maxOf(shown.top, cover.top - 0.12), shown.right, minOf(shown.bottom, cover.bottom + 0.12)).union(cover)
    fun stored(covers: List<PageCover>): String = if (covers.isEmpty()) "" else json.encodeToString(sorted(covers))
    fun read(text: String?): List<PageCover> = text?.takeIf { it.isNotEmpty() }?.let { runCatching { sorted(json.decodeFromString<List<PageCover>>(it)) }.getOrNull() }.orEmpty()
  }
}
