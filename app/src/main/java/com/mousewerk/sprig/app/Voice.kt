package com.mousewerk.sprig.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice as SystemVoice
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mousewerk.sprig.data.Card
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.domain.CardText
import com.mousewerk.sprig.domain.LanguageGuess
import com.mousewerk.sprig.domain.SpeechText
import com.mousewerk.sprig.domain.SpeechVoices
import com.mousewerk.sprig.domain.Strings
import java.util.Locale

/** Reads text aloud with the best voices on the device, in the language it is written in. Nothing of it needs a network. */
class Voice(private val context: Context, private val prefs: Prefs) {
  private val audio = context.getSystemService(AudioManager::class.java)
  private val main = Handler(Looper.getMainLooper())
  private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
  /** Other apps' music gets quieter while a card is read, and comes back after. */
  private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes).build()
  private var ready: Boolean? by mutableStateOf(null)
  /** The engine is still telling which voices there are. */
  val loading get() = ready == null
  private var waiting: (() -> Unit)? = null
  private var turn = 0
  private var done: ((Boolean) -> Unit)? = null
  private lateinit var tts: TextToSpeech
  private var engine: String? = null
  private var system = emptyMap<String, SystemVoice>()
  /** The voices found; empty until the engine is there, or when it names none. */
  var voices by mutableStateOf(emptyList<SpeechVoices.Info>()); private set
  private val standards = HashMap<String, String?>()

  init { connect() }

  private fun connect() {
    ready = null
    var mine: TextToSpeech? = null
    val t = TextToSpeech(context.applicationContext) { status ->
      main.post {
        if (mine !== tts) return@post
        engine = tts.defaultEngine
        begin()
        fun go() { waiting.also { waiting = null }?.invoke() }
        if (status == TextToSpeech.SUCCESS) read(::go) else { ready = false; go() }
      }
    }
    mine = t
    tts = t
  }

  /** Asking for the voices can take a moment, so not on the main thread. */
  private fun read(then: () -> Unit = {}) {
    val from = tts
    Thread {
      val found = runCatching { from.voices }.getOrNull().orEmpty().filterNotNull()
      main.post {
        if (from !== tts) return@post
        system = found.associateBy { it.name }
        standards.clear()
        ready = true
        voices = found.map { SpeechVoices.Info(it.name, it.locale, it.quality, it.isNetworkConnectionRequired, TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()) }
        then()
      }
    }.start()
  }

  /** Voices or even the engine may have been changed in the system's settings while Sprig was away. */
  fun refresh() {
    if (ready == null || tts.isSpeaking) return
    if (tts.defaultEngine != engine) { runCatching { tts.shutdown() }; connect() } else if (ready == true) read()
  }

  private fun begin() {
    tts.setAudioAttributes(attributes)
    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
      override fun onStart(id: String?) {}
      override fun onDone(id: String?) { main.post { finished(id, true) } }
      @Deprecated("Deprecated in Java") override fun onError(id: String?) { main.post { finished(id, false) } }
      override fun onError(id: String?, code: Int) { main.post { finished(id, false) } }
    })
  }

  /** Between two parts of a longer text. */
  private var holding = false

  private fun finished(id: String?, ok: Boolean) {
    if (id != "$turn") return
    if (!holding || !ok) { holding = false; audio.abandonAudioFocusRequest(focus) }
    done.also { done = null }?.invoke(ok)
  }

  /** What the engine itself takes for a language. */
  private fun standard(base: String): String? = standards.getOrPut(base) { runCatching { if (tts.setLanguage(Locale.forLanguageTag(base)) < TextToSpeech.LANG_AVAILABLE) null else tts.voice?.name }.getOrNull() }

  /** The voices of a language, best first. */
  fun all(language: String): List<SpeechVoices.Info> = SpeechVoices.base(language).let { SpeechVoices.forLanguage(voices, it, Locale.getDefault(), home(it), if (ready == true) standard(it) else null) }
  /** The one that reads it: the user's choice, else the best. */
  fun best(language: String): SpeechVoices.Info? = SpeechVoices.base(language).let { SpeechVoices.pick(voices, it, prefs.voice(it), Locale.getDefault(), home(it), if (ready == true) standard(it) else null) }
  /** Where a language is spoken most: English in the US, Portuguese in Brazil. */
  private fun home(base: String): String? = runCatching { android.icu.util.ULocale.addLikelySubtags(android.icu.util.ULocale(base)).country }.getOrNull()

  private fun choose(language: String?) {
    val want = language ?: Strings.locale.toLanguageTag()
    // Without a voice for the language: the device's own, better than none
    val voice = best(want) ?: best(Locale.getDefault().toLanguageTag())
    if (voice != null && system[voice.id]?.let { tts.setVoice(it) } == TextToSpeech.SUCCESS) return
    if (tts.setLanguage(Locale.forLanguageTag(want)) < TextToSpeech.LANG_AVAILABLE) tts.setLanguage(Locale.getDefault())
  }

  /** [then] hears whether the text was read to the end; it isn't called after [stop]. */
  fun speak(raw: String, language: String?, rate: Float = 1f, duck: Boolean = true, /** More follows at once: other sounds stay quiet in between. */ more: Boolean = false, then: ((Boolean) -> Unit)? = null) {
    if (holding && ready == true && !tts.isSpeaking) { turn++; done = null; waiting = null } else stop()
    holding = more
    val text = SpeechText.aloud(CardText.speakable(raw), language)
    if (text.isBlank()) { then?.let { main.post { it(true) } }; return }
    if (ready == false) { then?.let { main.post { it(false) } }; return }
    turn++
    done = then
    val id = "$turn"
    val go = {
      if (id == "$turn") {
        if (duck) audio.requestAudioFocus(focus)
        if (ready == true) choose(language)
        tts.setSpeechRate(rate)
        if (ready != true || tts.speak(text.take(TextToSpeech.getMaxSpeechInputLength() - 1), TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) finished(id, false)
      }
    }
    if (ready == null) waiting = go else go()
  }

  fun stop() {
    holding = false
    turn++
    done = null
    waiting = null
    if (ready == true && tts.isSpeaking) tts.stop()
    audio.abandonAudioFocusRequest(focus)
  }

  companion object {
    /** The languages of a deck's questions and answers: a whole side tells more than one word. */
    fun languages(cards: List<Card>): Pair<String?, String?> {
      val some = cards.take(60)
      return LanguageGuess.of(some.map { CardText.speakable(it.question) }) to LanguageGuess.of(some.map { CardText.speakable(it.answer) })
    }
  }
}
