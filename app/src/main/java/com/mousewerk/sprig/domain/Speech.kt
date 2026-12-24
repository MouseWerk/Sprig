package com.mousewerk.sprig.domain

import java.util.Locale

/** Makes written text sound right: abbreviations in full, pauses between lines, no arrows read out. The same rules as on iOS (speech.json). */
object SpeechText {
  // Also the narrow and fixed spaces a "z. B." is set with
  private const val GAP = "[\\s\\p{Z}]"
  private fun short(vararg list: Pair<String, String>) = list.map { (p, words) -> Regex("(?<![\\p{L}\\d.])$p", RegexOption.IGNORE_CASE) to words }
  private val short = mapOf(
    "de" to short("z\\.$GAP?B\\." to "zum Beispiel", "d\\.$GAP?h\\." to "das heißt", "u\\.$GAP?a\\." to "unter anderem", "bzw\\." to "beziehungsweise", "usw\\." to "und so weiter",
      "ca\\." to "circa", "evtl\\." to "eventuell", "ggf\\." to "gegebenenfalls", "vgl\\." to "vergleiche", "inkl\\." to "inklusive"),
    "en" to short("e\\.g\\." to "for example", "i\\.e\\." to "that is", "etc\\." to "et cetera", "vs\\." to "versus", "approx\\." to "approximately"),
  )
  private val arrow = Regex("$GAP*(?:<->|->|=>|[→⇒⟶↔⇔])$GAP*")
  private val slash = Regex("[ \\t]+/[ \\t]+")
  private val bullet = Regex("^[-•–*]$GAP+")
  private val spaces = Regex("$GAP+")

  fun aloud(text: String, language: String?): String {
    var s = text
    for ((p, words) in language?.let { short[SpeechVoices.base(it)] }.orEmpty()) s = s.replace(p, words)
    s = s.replace(arrow, ", ").replace(slash, ", ")
    val lines = s.lines().map { it.trim().replace(bullet, "") }.filter { it.isNotEmpty() }
    return lines.mapIndexed { i, l -> if (i == lines.lastIndex || l.last() in ".!?:;,…") l else "$l." }.joinToString(" ").replace(spaces, " ")
  }
}

/** Which of the device's voices reads a language. */
object SpeechVoices {
  data class Info(val id: String, val locale: Locale, val quality: Int, val network: Boolean = false, val installed: Boolean = true)

  private val twoLetters: Map<String, String> by lazy { Locale.getISOLanguages().associateBy { runCatching { Locale(it).isO3Language }.getOrDefault("") } }

  /** "de" for de, de-AT, de_DE and the three letters some engines use. */
  fun base(language: String): String = language.takeWhile { it != '-' && it != '_' }.lowercase(Locale.ROOT).let { twoLetters[it] ?: it }
  fun base(l: Locale): String = base(l.language)

  private fun region(l: Locale): String = runCatching { l.isO3Country }.getOrNull()?.takeIf { it.isNotEmpty() } ?: l.country

  /** Every voice for a language that works without a network, best first: quality, the reader's region, the language's [home] ("US" for English), the system's own choice. */
  fun forLanguage(all: Collection<Info>, language: String, reader: Locale, home: String?, standard: String?): List<Info> {
    val b = base(language); val here = region(reader); val main = home?.let { region(Locale(b, it)) }
    return all.filter { !it.network && it.installed && base(it.locale) == b }
      .sortedWith(compareByDescending<Info> { it.quality }.thenByDescending { here.isNotEmpty() && region(it.locale) == here }.thenByDescending { !main.isNullOrEmpty() && region(it.locale) == main }.thenByDescending { it.id == standard }.thenBy { it.id })
  }

  /** The chosen voice while it is there, else the best. */
  fun pick(all: Collection<Info>, language: String, chosen: String?, reader: Locale, home: String?, standard: String?): Info? =
    forLanguage(all, language, reader, home, standard).let { list -> list.firstOrNull { it.id == chosen } ?: list.firstOrNull() }

  val rates = listOf("0.75", "0.9", "1", "1.15", "1.3")
  /** A second tap on the speaker reads this much slower. */
  const val SLOW = 0.7f
}

/** Taps on the speaker: the same text again is read slowly, then normally, and so on. */
class SpeakerTaps {
  private var last: String? = null
  private var slow = false
  fun tap(text: String): Boolean { slow = text == last && !slow; last = text; return slow }
}
