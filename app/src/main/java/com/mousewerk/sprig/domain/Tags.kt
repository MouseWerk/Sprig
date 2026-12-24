package com.mousewerk.sprig.domain

import com.mousewerk.sprig.data.Store
import java.text.BreakIterator

/** Tags of cards: short texts, each once whatever its case, in an order that is the same on both platforms. */
object Tags {
  const val MAX = 40
  private val gaps = Regex("[\\s,\\p{Z}]+")

  /** The tag as it is kept, or null when nothing is left of it. */
  fun clean(raw: String): String? {
    val s = raw.replace(gaps, " ").trim()
    // Counted as a reader counts, so an emoji is never cut in half
    val signs = BreakIterator.getCharacterInstance().apply { setText(s) }
    var end = 0
    for (i in 0 until MAX) { val next = signs.next(); if (next == BreakIterator.DONE) break; end = next }
    return s.substring(0, end).trim().ifEmpty { null }
  }

  fun key(tag: String) = tag.lowercase(java.util.Locale.ROOT)

  /** Cleaned, without doubles (the first spelling stays) and sorted. */
  fun normalize(tags: Iterable<String>): List<String> =
    tags.mapNotNull(::clean).distinctBy(::key).sortedWith { a, b -> Store.compareUtf8(key(a), key(b)).let { if (it != 0) it else Store.compareUtf8(a, b) } }

  /** Several tags typed in one go. */
  fun typed(text: String): List<String> = normalize(text.split(',', '\n'))

  fun stored(tags: List<String>): String = if (tags.isEmpty()) "" else tags.joinToString("\n", "\n", "\n")
  fun read(stored: String): List<String> = if (stored.isEmpty()) emptyList() else stored.split('\n').filter { it.isNotEmpty() }

  /** Anki separates tags by spaces and marks cards with two of its own. */
  fun anki(text: String): List<String> = normalize(text.split(Regex("[\\s\\u3000]+")).filter { key(it) != "leech" && key(it) != "marked" })
}
