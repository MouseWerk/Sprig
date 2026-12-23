package com.mousewerk.sprig.domain

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.text.NumberFormat
import java.util.Locale

/**
 * Sprig's texts in English and German, under the same keys as the iOS app
 * (resources/i18n, made by tools/strings.py). The language can be switched in
 * Settings without a restart, so views read it as state.
 */
object Strings {
  /** "system", "en" or "de". */
  var choice by mutableStateOf("system")
  private var system by mutableStateOf(Locale.getDefault())

  fun systemChanged(locale: Locale) { system = locale }

  val german: Boolean get() = when (choice) { "de" -> true; "en" -> false; else -> system.language == "de" }

  /** For numbers and dates in the chosen language. */
  val locale: Locale get() = when (choice) {
    "de" -> Locale.GERMANY
    "en" -> Locale.US
    // Texts exist in two languages; dates and numbers match them
    else -> if (system.language == "de" || system.language == "en") system else Locale.US
  }

  private val en by lazy { load("en") }
  private val de by lazy { load("de") }

  private fun load(lang: String): Map<String, String> {
    val text = Strings::class.java.getResourceAsStream("/i18n/$lang.json")!!.use { it.readBytes().decodeToString() }
    return Json.parseToJsonElement(text).jsonObject.mapValues { it.value.jsonPrimitive.content }
  }

  fun has(key: String) = key in en && key in de
  fun raw(key: String): String = (if (german) de[key] else null) ?: en[key] ?: key
}

/** One of Sprig's texts, with `{placeholder}`s filled. */
fun L(key: String, vararg args: Pair<String, Any>): String {
  var text = Strings.raw(key)
  for ((name, value) in args) text = text.replace("{$name}", if (value is Int) number(value) else value.toString())
  return text
}

/** "95%" or, in German, "95 %". */
fun percentText(n: Int): String = L("percentValue", "n" to n)
/** What follows the number, for one that counts up. */
val percentSuffix: String get() = L("percentValue", "n" to "")

/** Picks the singular or plural key and fills `{n}`. */
fun plural(n: Int, one: String, many: String, vararg args: Pair<String, Any>): String = L(if (n == 1) one else many, "n" to n, *args)

/** A whole number with the language's grouping: 5,000 / 5.000. */
fun number(n: Int): String = NumberFormat.getIntegerInstance(Strings.locale).format(n)

/** A number with at most two decimals: 1.25 / 1,25. */
fun number(n: Double): String = NumberFormat.getNumberInstance(Strings.locale).apply { maximumFractionDigits = 2 }.format(n)
