package com.mousewerk.sprig.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.speech.tts.Voice as SystemVoice
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.app.Haptics
import com.mousewerk.sprig.app.Voice
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.domain.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

fun languageName(code: String): String = Locale.forLanguageTag(code).getDisplayName(Strings.locale).ifEmpty { code }.replaceFirstChar { it.uppercase(Strings.locale) }

/** Android calls its voices "de-de-x-nfh-local"; a number says as much. It stays the same when the order changes. */
private fun voiceNames(list: List<SpeechVoices.Info>): Map<String, String> = list.map { it.id }.sorted().withIndex().associate { (i, id) -> id to L("speechVoiceN", "n" to i + 1) }

private fun Context.openVoiceSettings() {
  for (action in listOf("com.android.settings.TTS_SETTINGS", Settings.ACTION_ACCESSIBILITY_SETTINGS, Settings.ACTION_SETTINGS))
    if (runCatching { startActivity(Intent(action)) }.isSuccess) return
}

@Composable
private fun Next() = Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = C.subtle)

@Composable
private fun BetterVoices() {
  val c = androidx.compose.ui.platform.LocalContext.current
  Group(footer = L("speechBetter")) { ListRow(L("speechGet"), icon = Icons.Rounded.Download, end = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(18.dp), C.subtle) }) { c.openVoiceSettings() } }
}

/** How cards are read aloud: speed, by itself or not, and the voices. */
@Composable
fun SpeechScreen() {
  val app = LocalApp.current
  val nav = LocalNav.current
  val prefs = app.prefs
  // The app's own language, then those of the decks
  val own = listOf(SpeechVoices.base(Strings.locale.language))
  val languages by produceState(own, app.store.version, own) {
    value = withContext(Dispatchers.IO) { (own + app.store.decks.take(40).flatMap { d -> app.languages(d, app.store.cardsAt(d.id, (0 until 60).toList())).toList().filterNotNull().map(SpeechVoices::base) }).distinct() }
  }
  Screen(L("speechTitle"), back = { nav.popBackStack() }) { p ->
    Page(p, spacing = 24.dp) {
      Group(footer = L("speechFooter")) {
        val now = prefs.float(Prefs.SPEECH_RATE)
        ChoiceRow(L("speechRate"), SpeechVoices.rates.map { it to if (it == "1") L("speechRateNormal") else it.replace('.', java.text.DecimalFormatSymbols.getInstance(Strings.locale).decimalSeparator) + "×" }, SpeechVoices.rates.firstOrNull { it.toFloat() == now } ?: "1", Icons.Rounded.Speed) { prefs.set(Prefs.SPEECH_RATE, it) }
        Line(56.dp)
        ToggleRow(L("speechAuto"), prefs.bool(Prefs.AUTO_SPEAK), Icons.Rounded.RecordVoiceOver) { prefs.set(Prefs.AUTO_SPEAK, it) }
      }
      Group(header = L("speechVoices")) {
        languages.forEachIndexed { i, l ->
          if (i > 0) Line(56.dp)
          val names = remember(app.voice.voices, l, Strings.locale) { voiceNames(app.voice.all(l)) }
          val value = if (names.isEmpty()) (if (app.voice.loading) "" else L("speechNoVoice")) else if (prefs.voice(l) in names) names.getValue(prefs.voice(l)!!) else L("speechAutomatic")
          ListRow(languageName(l), icon = Icons.Rounded.Language, value = value, end = { Next() }) { nav.go("voices/$l") }
        }
      }
      BetterVoices()
    }
  }
}

private val samples = mapOf("de" to "Hallo! So klinge ich, wenn ich deine Karten vorlese.", "en" to "Hello! This is how I sound when I read your cards.",
  "es" to "¡Hola! Así sueno cuando leo tus tarjetas.", "fr" to "Bonjour ! Voici ma voix quand je lis tes cartes.", "it" to "Ciao! Ecco come suono quando leggo le tue carte.",
  "pt" to "Olá! É assim que eu soo quando leio os teus cartões.", "nl" to "Hallo! Zo klink ik als ik je kaarten voorlees.")

/** The voices of one language; a tap chooses one and lets it speak. */
@Composable
fun VoicesScreen(language: String) {
  val app = LocalApp.current
  val nav = LocalNav.current
  DisposableEffect(Unit) { onDispose { app.quiet() } }
  val voices = remember(app.voice.voices, language) { app.voice.all(language) }
  val names = remember(voices, Strings.locale) { voiceNames(voices) }
  val chosen = app.prefs.voice(language)?.takeIf { it in names }
  @Composable fun row(title: String, detail: String, id: String?) = ListRow(title, Modifier.semantics { selected = chosen == id }, sub = detail.ifEmpty { null }, end = { if (chosen == id) Icon(Icons.Rounded.Check, null, tint = C.sprig) }) {
    app.haptics.play(Haptics.Event.SELECT)
    app.prefs.setVoice(language, id)
    app.quiet()
    app.voice.speak(samples[language] ?: Locale.forLanguageTag(language).run { getDisplayLanguage(this) }, language, app.speechRate)
  }
  Screen(languageName(language), back = { nav.popBackStack() }) { p ->
    Page(p, spacing = 24.dp) {
      Group { row(L("speechAutomatic"), if (voices.isEmpty() && LocalApp.current.voice.loading) "" else L(if (voices.isEmpty()) "speechNoVoice" else "speechAutomaticText"), null) }
      if (voices.isNotEmpty()) Group {
        voices.forEachIndexed { i, v ->
          if (i > 0) Line()
          val quality = when { v.quality >= SystemVoice.QUALITY_VERY_HIGH -> L("speechPremium"); v.quality >= SystemVoice.QUALITY_HIGH -> L("speechEnhanced"); else -> null }
          row(names.getValue(v.id), listOfNotNull(quality, v.locale.getDisplayCountry(Strings.locale).ifEmpty { null }).joinToString(" · "), v.id)
        }
      }
      BetterVoices()
    }
  }
}

/** The languages of a deck's two sides, when Sprig guesses wrong. */
@Composable
fun DeckLanguageRows(deck: String) {
  val app = LocalApp.current
  val (q, a) = app.prefs.deckLanguages(deck)
  val codes = remember(app.voice.voices, q, a, Strings.locale) { (app.voice.voices.filter { !it.network && it.installed }.map { SpeechVoices.base(it.locale) } + listOfNotNull(q, a)).distinct().sortedBy { languageName(it) } }
  val options = listOf<Pair<String?, String>>(null to L("speechAutomatic")) + codes.map { it to languageName(it) }
  ChoiceRow(L("deckLanguageQuestion"), options, q, Icons.Rounded.RecordVoiceOver) { app.prefs.setDeckLanguages(deck, it, a) }
  Line(56.dp)
  ChoiceRow(L("deckLanguageAnswer"), options, a, Icons.Rounded.RecordVoiceOver) { app.prefs.setDeckLanguages(deck, q, it) }
}
