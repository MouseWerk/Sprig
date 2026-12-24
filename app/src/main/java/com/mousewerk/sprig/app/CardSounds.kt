package com.mousewerk.sprig.app

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

/** Plays the sounds on cards, one after another. */
class CardSounds(private val m: AppModel) {
  /** What was asked to play, until its end. */
  var playing by mutableStateOf(emptyList<String>()); private set
  private val audio = m.context.getSystemService(AudioManager::class.java)
  private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
  /** Other apps' music gets quieter and Sprig's own player waits, like for the voice. */
  private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes).build()
  private var player: MediaPlayer? = null
  private var turn = 0

  /** [then] hears whether anything could be played; it isn't called after [stop]. */
  fun play(files: List<String>, duck: Boolean = true, then: ((Boolean) -> Unit)? = null) {
    m.voice.stop()
    stop()
    if (files.isEmpty()) { then?.invoke(false); return }
    playing = files
    if (duck) audio.requestAudioFocus(focus)
    next(files, 0, false, ++turn, then)
  }

  private fun next(files: List<String>, i: Int, heard: Boolean, id: Int, then: ((Boolean) -> Unit)?) {
    if (id != turn) return
    release()
    if (i >= files.size) { playing = emptyList(); audio.abandonAudioFocusRequest(focus); then?.invoke(heard); return }
    val p = MediaPlayer()
    player = p
    try {
      p.setAudioAttributes(attributes)
      p.setWakeMode(m.context, android.os.PowerManager.PARTIAL_WAKE_LOCK)
      p.setDataSource(File(m.files.images, files[i]).path)
      p.setOnPreparedListener { if (id == turn) it.start() }
      p.setOnCompletionListener { next(files, i + 1, true, id, then) }
      p.setOnErrorListener { _, what, extra -> Log.w("Sprig", "Playing a card's sound failed: $what/$extra"); next(files, i + 1, heard, id, then); true }
      p.prepareAsync()
    } catch (e: Exception) {
      Log.w("Sprig", "Opening a card's sound failed", e)
      next(files, i + 1, heard, id, then)
    }
  }

  fun stop() {
    turn++
    release()
    if (playing.isNotEmpty()) playing = emptyList()
    audio.abandonAudioFocusRequest(focus)
  }

  private fun release() { player?.release(); player = null }
}

/** Records one sound for a card: AAC in m4a, mono, at most a minute. */
class CardRecorder(private val m: AppModel) {
  /** The side it records for; null while it rests. */
  var side by mutableStateOf<String?>(null); private set
  var seconds by mutableIntStateOf(0); private set
  private val audio = m.context.getSystemService(AudioManager::class.java)
  // Everything else is silent meanwhile, Sprig's own player included, and goes on afterwards
  private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build()
  private var recorder: MediaRecorder? = null
  private var file: File? = null
  private var clock: Job? = null
  private var done: ((String) -> Unit)? = null

  /** False when the microphone can't be used. [then] gets the file's name once the recording ends. */
  fun start(side: String, then: (String) -> Unit): Boolean {
    cancel()
    m.quiet()
    // A call has the microphone
    if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
    m.mixer.hush(true)
    val to = File(m.context.cacheDir, "recording-${UUID.randomUUID()}.m4a")
    file = to
    val r = @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT >= 31) MediaRecorder(m.context) else MediaRecorder()
    recorder = r
    return try {
      r.setAudioSource(MediaRecorder.AudioSource.MIC)
      r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
      r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
      r.setAudioChannels(1)
      r.setAudioSamplingRate(44100)
      r.setAudioEncodingBitRate(96000)
      r.setMaxDuration(LONGEST * 1000)
      r.setOutputFile(to.path)
      r.setOnInfoListener { _, what, _ -> if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) finish() }
      r.setOnErrorListener { _, _, _ -> finish() }
      r.prepare()
      r.start()
      this.side = side; seconds = 0; done = then
      clock = m.scope.launch { while (true) { delay(1000); if (seconds < LONGEST) seconds++ } }
      true
    } catch (e: Exception) {
      Log.w("Sprig", "Recording failed to start", e)
      cancel()
      false
    }
  }

  /** Ends the recording and keeps it. */
  fun finish() {
    val r = recorder ?: return
    val from = file
    val then = done
    // A recording that ends right after it began has nothing in it
    val good = runCatching { r.stop() }.isSuccess
    val name = if (good && from != null && from.length() > 0) runCatching { m.files.addRecording(from) }.getOrNull() else null
    end()
    if (name != null) then?.invoke(name)
  }

  /** Ends the recording and throws it away. */
  fun cancel() { recorder?.let { runCatching { it.stop() } }; end() }

  private fun end() {
    clock?.cancel(); clock = null
    val was = recorder != null
    recorder?.release(); recorder = null
    file?.delete(); file = null
    done = null; side = null; seconds = 0
    if (was) { m.mixer.hush(false); audio.abandonAudioFocusRequest(focus) }
  }

  companion object { const val LONGEST = 60 }
}
