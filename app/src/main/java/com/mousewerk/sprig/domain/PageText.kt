package com.mousewerk.sprig.domain

import java.text.Normalizer

/**
 * The text of a PDF as the search on Home keeps it: one file per document, a
 * first line that names the version of the PDF, then the pages, divided by
 * form feeds. A page's notes follow its text.
 */
class PageText private constructor(val stamp: String, val pages: List<String>, @Suppress("UNUSED_PARAMETER") kept: Boolean) {
  constructor(stamp: String, pages: List<String>) : this(stamp, limited(pages), true)

  /** [page] from 0; [pages]: how many have the words; [snippet]: the words with a little of what is around them, [at] in it. */
  data class Hit(val page: Int, val pages: Int, val snippet: String, val at: IntRange)

  val file: String get() = stamp + "\n" + pages.joinToString("\u000C")

  fun hit(query: String): Hit? {
    val want = Folded(plain(query)).text
    if (want.isEmpty()) return null
    var first: Hit? = null
    var count = 0
    for ((i, page) in pages.withIndex()) {
      if (page.isEmpty()) continue
      val f = Folded(page)
      val at = f.text.indexOf(want)
      if (at < 0) continue
      count++
      if (first == null) first = snippet(page, f.source(at), f.source(at + want.length - 1) + 1, i)
    }
    return first?.copy(pages = count)
  }

  /** Text without accents and capitals that still knows where each character came from. */
  private class Folded(s: String) {
    val text: String
    private val from: IntArray?
    init {
      if (s.all { it.code < 128 }) { text = s.lowercase(java.util.Locale.ROOT); from = null }
      else {
        val out = StringBuilder(s.length); var at = IntArray(s.length + 16)
        for (i in s.indices) for (c in (if (s[i].code < 128) s[i].toString() else Normalizer.normalize(s[i].toString(), Normalizer.Form.NFD)).lowercase(java.util.Locale.ROOT)) {
          if (Character.getType(c) == Character.NON_SPACING_MARK.toInt()) continue
          if (out.length == at.size) at = at.copyOf(at.size * 2)
          at[out.length] = i; out.append(c)
        }
        text = out.toString(); from = at
      }
    }
    fun source(i: Int) = from?.get(i) ?: i
  }

  companion object {
    /** More than any book; a file that is all text must not fill the memory. */
    private const val MAX = 4_000_000

    private fun limited(pages: List<String>): List<String> { var room = MAX; return pages.map { p -> plain(p).take(room).also { room -= it.length } } }

    fun read(file: String): PageText? { val end = file.indexOf('\n'); return if (end < 0) null else PageText(file.substring(0, end), file.substring(end + 1).split('\u000C'), true) }

    private val divided = Regex("(\\p{L})-[ \\t]*\\R[ \\t]*(?=\\p{Ll})")
    private val gaps = Regex("[\\s\\p{Z}\\u000C]+")
    /** On one line, words divided at the end of a line joined again. */
    fun plain(s: String) = s.replace("\u00AD", "").replace(divided, "$1").replace(gaps, " ").trim()

    /** About 40 characters before and 80 after, cut between words. */
    private fun snippet(s: String, start: Int, end: Int, page: Int): Hit {
      var from = maxOf(0, start - 40); var to = minOf(s.length, end + 80)
      if (from > 0) s.indexOf(' ', from).let { if (it in from until start) from = it + 1 }
      if (to < s.length) s.lastIndexOf(' ', to - 1).let { if (it >= end) to = it }
      val before = if (from > 0) "… " else ""
      return Hit(page, 0, before + s.substring(from, to) + if (to < s.length) " …" else "", (before.length + start - from) until (before.length + end - from))
    }
  }
}
