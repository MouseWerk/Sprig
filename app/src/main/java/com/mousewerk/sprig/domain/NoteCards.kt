package com.mousewerk.sprig.domain

/**
 * Finds cards in ordinary notes by the way people write them down, with
 * fixed rules: the same text always gives the same cards.
 *
 * - `Q:` / `F:` / `Frage:` with `A:` / `Antwort:`
 * - a line that ends in `?`, with its answer below
 * - `Term: meaning`, `Term – meaning`, `Term = meaning`, `Term -> meaning`, a tab, `**Term** meaning`
 * - a sentence with `==marks==`: the marked words are asked
 * - a heading with at least two bullet points below: the list is the answer
 */
object NoteCards {
  // Java's \s leaves out the fixed and narrow spaces that copied text is full of
  private const val W = "[\\s\\u00A0\\u2000-\\u200A\\u202F]"
  private val heading = Regex("^#{1,6}$W+")
  private val bullet = Regex("^(?:[-*•‣–]|\\d{1,3}[.)])$W+")
  private val label = Regex("^\\**(?:(q|f|question|frage)|a|answer|antwort)$W*:\\**$W*", RegexOption.IGNORE_CASE)
  private val bold = Regex("\\*\\*([^*]+)\\*\\*$W*(?:[:=–—-]$W*)?(.+)")
  private val sign = Regex("\\t+|$W*(?:->|=>|→)$W*|$W+[–—=-]$W+|:$W+")

  private enum class Label { QUESTION, ANSWER }

  private class Line(raw: String) {
    /** Without the bullet or `#` in front. */
    val text: String
    val isBullet: Boolean
    val isHeading: Boolean
    val label: Label?
    /** What follows the label. */
    val rest: String
    val shown get() = if (isBullet) "• $text" else text

    init {
      val s = raw.trim()
      val h = heading.find(s); val b = if (h == null) bullet.find(s) else null
      isHeading = h != null; isBullet = b != null
      text = s.substring((h ?: b)?.range?.let { it.last + 1 } ?: 0).trim()
      val m = NoteCards.label.find(text)
      label = m?.let { if (it.groups[1] == null) Label.ANSWER else Label.QUESTION }
      rest = m?.let { text.substring(it.range.last + 1) } ?: ""
    }
  }

  fun find(text: String): List<CardPair> {
    val lines = text.replace("\r\n", "\n").replace("\r", "\n").split("\n").map(::Line)
    val out = ArrayList<CardPair>(); val seen = HashSet<String>()
    fun add(question: String, answer: String) {
      val q = question.trim(); val a = answer.trim()
      if (q.isNotEmpty() && a.isNotEmpty() && seen.add(q.lowercase() + "\u0001" + a.lowercase())) out += CardPair(q, a)
    }
    var i = 0
    // The lines up to the next blank one, heading, question or `Q:`
    fun block(): List<Line> {
      val part = ArrayList<Line>()
      while (i < lines.size && lines[i].text.isNotEmpty() && !lines[i].isHeading && lines[i].label != Label.QUESTION && !lines[i].text.endsWith("?")) part += lines[i++]
      return part
    }
    while (i < lines.size) {
      val line = lines[i++]
      if (line.text.isEmpty()) continue
      if (line.label == Label.QUESTION) {
        val question = arrayListOf(line.rest)
        while (i < lines.size && lines[i].text.isNotEmpty() && lines[i].label == null) question += lines[i++].text
        while (i < lines.size && lines[i].text.isEmpty()) i++
        if (i >= lines.size || lines[i].label != Label.ANSWER) continue
        val first = lines[i++].rest
        add(question.joinToString("\n"), (listOf(first) + block().map { it.shown }).joinToString("\n"))
        continue
      }
      if (line.text.endsWith("?")) {
        if (i < lines.size && lines[i].text.isEmpty()) continue
        add(line.text, block().joinToString("\n") { if (it.label == Label.ANSWER) it.rest else it.shown })
        continue
      }
      val pair = definition(line) ?: marked(line.text)
      if (pair != null) { add(pair.question, pair.answer); continue }
      if (!line.isHeading && !line.text.endsWith(":")) continue
      // A list of definitions is many cards, not one
      var k = i
      while (k < lines.size && lines[k].text.isEmpty() && line.isHeading) k++
      val points = ArrayList<Line>()
      while (k < lines.size && lines[k].isBullet && definition(lines[k]) == null && marked(lines[k].text) == null && !lines[k].text.endsWith("?")) points += lines[k++]
      if (points.size < 2) continue
      i = k
      add(line.text.removeSuffix(":"), points.joinToString("\n") { it.shown })
    }
    return out
  }

  private fun definition(line: Line): CardPair? {
    if (line.isHeading || line.label != null) return null
    val s = line.text
    bold.matchEntire(s)?.let { return pair(it.groupValues[1].removeSuffix(":"), it.groupValues[2]) }
    // The first of them counts: "Term: a - b" is asked for the term
    val m = sign.find(s)?.takeIf { it.range.first > 0 } ?: return null
    return pair(s.substring(0, m.range.first), s.substring(m.range.last + 1))
  }

  private fun pair(term: String, meaning: String): CardPair? {
    val q = term.trim(); val a = meaning.trim()
    // A whole sentence before the sign is prose, not a term
    if (a.none(Char::isLetterOrDigit) || q.none(Char::isLetterOrDigit) || q.length > 80 || q.split(" ").count { it.isNotEmpty() } > 8 || ". " in q || ", " in q) return null
    return CardPair(q, a)
  }

  private fun marked(s: String): CardPair? {
    val marks = CardText.highlight.findAll(s).toList()
    if (marks.isEmpty() || CardText.highlight.replace(s, "").none(Char::isLetter)) return null
    return CardPair(CardText.highlight.replace(s, "[…]"), marks.joinToString(", ") { it.groupValues[1] })
  }
}
