package com.mousewerk.sprig.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.mousewerk.sprig.data.Card
import com.mousewerk.sprig.domain.CardText
import com.mousewerk.sprig.domain.LanguageGuess
import com.mousewerk.sprig.domain.Strings
import java.util.Locale

/** Reads card text aloud with the voices on the device, in the language it is written in. */
class Voice(context: Context) {
  private val audio = context.getSystemService(AudioManager::class.java)
  private val main = Handler(Looper.getMainLooper())
  private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
  /** Other apps' music gets quieter while a card is read, and comes back after. */
  private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes).build()
  private var ready: Boolean? = null
  private var waiting: (() -> Unit)? = null
  private var turn = 0
  private var done: ((Boolean) -> Unit)? = null
  private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status -> main.post { ready = status == TextToSpeech.SUCCESS; begin(); waiting?.invoke(); waiting = null } }

  private fun begin() {
    tts.setAudioAttributes(attributes)
    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
      override fun onStart(id: String?) {}
      override fun onDone(id: String?) { main.post { finished(id, true) } }
      @Deprecated("Deprecated in Java") override fun onError(id: String?) { main.post { finished(id, false) } }
      override fun onError(id: String?, code: Int) { main.post { finished(id, false) } }
    })
  }

  private fun finished(id: String?, ok: Boolean) {
    if (id != "$turn") return
    audio.abandonAudioFocusRequest(focus)
    done.also { done = null }?.invoke(ok)
  }

  /** [then] hears whether the text was read to the end; it isn't called after [stop]. */
  fun speak(raw: String, language: String?, rate: Float = 1f, duck: Boolean = true, then: ((Boolean) -> Unit)? = null) {
    stop()
    val text = CardText.speakable(raw)
    if (text.isBlank()) { then?.let { main.post { it(true) } }; return }
    if (ready == false) { then?.let { main.post { it(false) } }; return }
    turn++
    done = then
    val id = "$turn"
    val go = {
      if (id == "$turn") {
        if (duck) audio.requestAudioFocus(focus)
        val locale = language?.let { Locale.forLanguageTag(it) } ?: Strings.locale
        if (tts.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) tts.setLanguage(Locale.getDefault())
        tts.setSpeechRate(rate)
        if (ready != true || tts.speak(text.take(TextToSpeech.getMaxSpeechInputLength() - 1), TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) finished(id, false)
      }
    }
    if (ready == null) waiting = go else go()
  }

  fun stop() {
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
