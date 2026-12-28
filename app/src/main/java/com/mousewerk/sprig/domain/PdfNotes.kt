package com.mousewerk.sprig.domain

/** Marked text of a PDF as a list, as cards, and as a text to share. */
object PdfNotes {
  data class Item(val page: Int, /** Its place in the page's marks; -1 for all drawings of a page. */ val index: Int, val text: String, val note: String, val color: String, val strokes: Int = 0) { val isText get() = index >= 0 }

  private val ligatures = mapOf("\uFB00" to "ff", "\uFB01" to "fi", "\uFB02" to "fl", "\uFB03" to "ffi", "\uFB04" to "ffl", "\uFB05" to "st", "\uFB06" to "st")

  /** Text from a PDF as prose: split words joined, hard line ends gone, paragraphs kept. */
  fun clean(raw: String): String {
    var s = raw.replace("\r\n", "\n").replace('\r', '\n').replace("\u00AD", "").replace('\u2028', '\n')
    for ((a, b) in ligatures) s = s.replace(a, b)
    s = s.replace(Regex("(\\p{L})-[ \\t]*\\n[ \\t]*(\\p{Ll})"), "$1$2").replace(Regex("-[ \\t]*\\n[ \\t]*(\\p{Lu})"), "-$1")
    return s.split(Regex("\\n[ \\t]*\\n")).map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")
  }

  /** The marked text asks, its note answers. Without a note the source line is the answer, so no card is blank. */
  fun pairs(items: List<Item>, withSource: Boolean, place: (Item) -> PagePlace? = { null }, source: (Int) -> String): List<CardPair> = items.filter { it.isText && it.text.isNotEmpty() }.map { i ->
    CardPair(i.text, listOfNotNull(i.note.trim().ifEmpty { null }, source(i.page).takeIf { withSource }).joinToString("\n\n").ifEmpty { source(i.page) }, place = place(i))
  }

  /** For sharing: the document's name, then each page's marks. */
  fun markdown(items: List<Item>, title: String, page: (Int) -> String, drawing: String): String {
    val lines = arrayListOf("# $title")
    var last = -1
    for (i in items) {
      if (i.page != last) { lines += listOf("", "## ${page(i.page + 1)}", ""); last = i.page }
      if (!i.isText) lines += "- _${drawing}_"
      else { lines += "- " + i.text.replace("\n\n", " "); if (i.note.isNotEmpty()) lines += "  > " + i.note.replace("\n", "\n  > ") }
    }
    return lines.joinToString("\n") + "\n"
  }
}
