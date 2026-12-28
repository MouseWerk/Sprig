package com.mousewerk.sprig.domain

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

data class CardPair(val question: String, val answer: String, /** Only Anki brings some along. */ val tags: List<String> = emptyList(), /** Where in a PDF it comes from. */ val place: PagePlace? = null)

/**
 * Turns pasted or imported text (CSV, TSV, "a -> b" lines, Anki text exports,
 * plain alternating lines) into cards.
 */
object CardImport {
  fun decode(data: ByteArray): String {
    if (data.size >= 2) {
      if (data[0] == 0xFF.toByte() && data[1] == 0xFE.toByte()) return String(data, 2, data.size - 2, Charsets.UTF_16LE)
      if (data[0] == 0xFE.toByte() && data[1] == 0xFF.toByte()) return String(data, 2, data.size - 2, Charsets.UTF_16BE)
    }
    return try {
      Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(data)).toString()
    } catch (e: java.nio.charset.CharacterCodingException) {
      String(data, runCatching { Charset.forName("windows-1252") }.getOrDefault(Charsets.ISO_8859_1))
    }
  }

  private val headerWords = setOf("question", "answer", "front", "back", "term", "definition", "q", "a", "prompt", "response",
    "frage", "antwort", "vorderseite", "rückseite", "begriff")
  private val arrows = listOf("->", "=>", "→")
  private val directive = Regex("^#(separator|html|tags|columns|notetype|deck|notetype column|deck column|tags column|guid column|if matches):(.*)$", RegexOption.IGNORE_CASE)

  /**
   * [legacy] reads quotes only in comma files, as the original app did (its
   * saved progress counts cards in that reading).
   */
  fun parse(input: String, legacy: Boolean = false): List<CardPair> {
    val text = input.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').trim(' ', '\n', '\u00A0').let { if (it.isBlank()) "" else it }
    if (text.isEmpty()) return emptyList()
    var lines = text.split("\n")
    var delimiter: String? = null
    var html = false
    while (lines.isNotEmpty()) {
      val m = directive.matchEntire(lines[0]) ?: break
      val value = m.groupValues[2]
      when (m.groupValues[1].lowercase()) {
        "separator" -> delimiter = when (val v = value.trim().lowercase()) {
          "tab" -> "\t"; "comma" -> ","; "semicolon" -> ";"; "pipe" -> "|"; "colon" -> ":"; "space" -> " "
          else -> if (value == "\t") "\t" else v.takeIf { it.length == 1 }
        }
        "html" -> html = value.trim().equals("true", ignoreCase = true)
      }
      lines = lines.drop(1)
    }
    val body = lines.filter { it.isNotBlank() }
    if (body.isEmpty()) return emptyList()
    val clean: (String) -> String = { if (html) Html.toText(it) else it }
    if (delimiter == null) delimiter = detectDelimiter(body)

    if (delimiter != null && delimiter in arrows) {
      val cards = body.mapNotNull { splitArrow(it, delimiter!!) }.map { CardPair(clean(it.question), clean(it.answer)) }
      if (cards.size.toDouble() / body.size >= 0.6) return cards
      delimiter = null
    }
    delimiter?.let { d ->
      var rows = (if (legacy && d != ",") body.map { it.split(d) } else splitRows(body.joinToString("\n"), d)).filter { row -> !row.all { it.isBlank() } }
      val first = rows.firstOrNull()
      if (first != null && first.size >= 2 && first[0].trim().lowercase() in headerWords && first[1].trim().lowercase() in headerWords) rows = rows.drop(1)
      val cards = rows.mapNotNull { row ->
        if (row.size < 2) return@mapNotNull null
        val q = row[0].trim()
        val a = if (d == ",") row.drop(1).map { it.trim() }.dropLastWhile { it.isEmpty() }.joinToString(", ") else row[1].trim()
        if (q.isEmpty() || a.isEmpty()) null else CardPair(clean(q), clean(a))
      }
      if (rows.isNotEmpty() && cards.size.toDouble() / rows.size >= 0.6) return repairArrows(cards)
    }
    // Plain text: alternate question and answer lines
    return (0 until body.size - 1 step 2).map { CardPair(clean(body[it].trim()), clean(body[it + 1].trim())) }
  }

  private fun splitArrow(line: String, arrow: String): CardPair? {
    val at = line.indexOf(arrow)
    if (at <= 0) return null
    val q = line.substring(0, at).trim()
    val a = line.substring(at + arrow.length).trim()
    return if (q.isEmpty() || a.isEmpty()) null else CardPair(q, a)
  }

  private fun detectDelimiter(lines: List<String>): String? {
    val sample = lines.take(30)
    val records = joinQuoted(lines)
    val whole = Regex("\\s*\"[\\s\\S]*\"\\s*")
    val quoted = records.count { whole.matches(it) }.toDouble() / maxOf(1, records.size) >= 0.6
    fun hit(c: String) = sample.count { c in it }.toDouble() / sample.size
    if (quoted) {
      val order = listOf("\t", ";", "|", ",", "->", "=>", "→")
      return order.firstOrNull { c ->
        sample.count { "\"$c\"" in it || "\" $c \"" in it || "\"$c \"" in it || "\" $c\"" in it }.toDouble() / sample.size >= 0.6
      } ?: order.firstOrNull { hit(it) >= 0.6 }
    }
    return listOf("\t", ";", "|", "->", "=>", "→", ",").firstOrNull { hit(it) >= 0.6 }
  }

  private fun joinQuoted(lines: List<String>): List<String> {
    val out = ArrayList<String>()
    var current: String? = null
    for (line in lines) {
      val odd = line.count { it == '"' } % 2 == 1
      val c = current
      when {
        c != null -> { val joined = "$c\n$line"; if (odd) { out += joined; current = null } else current = joined }
        odd -> current = line
        else -> out += line
      }
    }
    current?.let { out += it.split("\n") }
    return out
  }

  /**
   * RFC 4180 rows for every delimiter. A quote only opens a quoted field when
   * one closes it right before the next delimiter or line end, so a lone
   * 12" stays text.
   */
  fun splitRows(text: String, delimiter: String): List<List<String>> {
    val d = delimiter[0]
    val rows = ArrayList<List<String>>()
    var row = ArrayList<String>()
    val field = StringBuilder()
    var i = 0
    var fresh = true // at the start of a field, only spaces so far
    while (i < text.length) {
      val ch = text[i]
      if (ch == '"' && fresh) {
        val quoted = readQuoted(text, i, d)
        if (quoted != null) { field.setLength(0); field.append(quoted.first); i = quoted.second; fresh = false; continue }
      }
      when (ch) {
        d -> { row.add(field.toString()); field.setLength(0); fresh = true }
        '\n' -> { row.add(field.toString()); rows += row; row = ArrayList(); field.setLength(0); fresh = true }
        else -> { field.append(ch); if (ch != ' ') fresh = false }
      }
      i++
    }
    row.add(field.toString())
    rows += row
    return rows
  }

  /** The unquoted field starting at [start] and where it ends, or null when it isn't one. */
  private fun readQuoted(text: String, start: Int, d: Char): Pair<String, Int>? {
    val out = StringBuilder()
    var i = start + 1
    while (i < text.length) {
      if (text[i] == '"') {
        if (i + 1 < text.length && text[i + 1] == '"') { out.append('"'); i += 2; continue }
        var end = i + 1
        while (end < text.length && text[end] == ' ' && d != ' ') end++
        return if (end >= text.length || text[end] == d || text[end] == '\n') out.toString() to end else null
      }
      out.append(text[i++])
    }
    return null
  }

  /** Fixes files where "q -> a" lines were split on commas by mistake. */
  private fun repairArrows(cards: List<CardPair>): List<CardPair> {
    if (cards.size < 2) return cards
    fun has(s: String) = arrows.any { it in s }
    if (cards.count { has(it.question) && has(it.answer) }.toDouble() / cards.size < 0.6) return cards
    val fields = cards.flatMap { listOf(it.question, it.answer) }
    val arrow = arrows.maxBy { a -> fields.count { a in it } }
    val repaired = fields.mapNotNull { splitArrow(it, arrow) }
    return if (repaired.size.toDouble() / fields.size >= 0.6) repaired else cards
  }

  /** CSV with every cell quoted. */
  fun csv(cards: List<CardPair>): String = cards.joinToString("\n") { "\"${it.question.replace("\"", "\"\"")}\",\"${it.answer.replace("\"", "\"\"")}\"" }
}
