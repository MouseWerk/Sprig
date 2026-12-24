package com.mousewerk.sprig.app

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.mousewerk.sprig.R
import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.CardText
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.plural
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

/** One thing that plays under a notification with controls. */
interface Playing {
  val playing: Boolean
  val title: String
  val subtitle: String
  /** The notification's three buttons: back, play or pause, on. */
  fun back()
  fun toggle()
  fun on()
  fun stop()
  val skipsTime: Boolean
  val position: Double get() = 0.0
  val length: Double get() = 0.0
  val speed: Float get() = 1f
  fun seek(to: Double) {}
  val link: String
}

/** What the media notification shows, and the audio focus that goes with it. One player at a time. */
class Playback(private val c: Context) {
  var now: Playing? = null; private set
  private val audio = c.getSystemService(AudioManager::class.java)
  private var resume = false
  private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
    .setWillPauseWhenDucked(true)
    .setOnAudioFocusChangeListener { change ->
      val p = now ?: return@setOnAudioFocusChangeListener
      when (change) {
        AudioManager.AUDIOFOCUS_GAIN -> if (resume) { resume = false; if (!p.playing) p.toggle() }
        AudioManager.AUDIOFOCUS_LOSS -> { resume = false; if (p.playing) p.toggle() }
        // A call or a spoken direction: it goes on afterwards
        else -> if (p.playing) { p.toggle(); resume = true }
      }
    }.build()
  private val unplugged = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) { now?.let { if (it.playing) it.toggle() } }
  }

  init { ContextCompat.registerReceiver(c, unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED) }

  /** Takes the sound; whatever played before stops. False when a call has it. */
  fun begin(p: Playing): Boolean {
    val before = now
    // The new one first: otherwise the old one's end would also end the service it needs
    now = p
    if (before != null && before !== p) before.stop()
    if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { if (before !== p) end(p); return false }
    resume = false
    return true
  }

  fun changed(p: Playing) { if (now === p) PlaybackService.refresh(c, p.playing) }

  fun end(p: Playing) {
    if (now !== p) return
    now = null
    resume = false
    audio.abandonAudioFocusRequest(focus)
    PlaybackService.refresh(c, false)
  }
}

/** Keeps sound playing with the screen off, with controls in the notification and on the lock screen. */
class PlaybackService : Service() {
  private var session: MediaSession? = null
  private var wake: PowerManager.WakeLock? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    val m = sprig
    session = MediaSession(this, "Sprig").apply {
      setCallback(object : MediaSession.Callback() {
        override fun onPlay() { m.playback.now?.let { if (!it.playing) it.toggle() } }
        override fun onPause() { m.playback.now?.let { if (it.playing) it.toggle() } }
        override fun onStop() { m.playback.now?.stop() }
        override fun onSkipToNext() { m.playback.now?.on() }
        override fun onSkipToPrevious() { m.playback.now?.back() }
        override fun onFastForward() { m.playback.now?.on() }
        override fun onRewind() { m.playback.now?.back() }
        override fun onSeekTo(pos: Long) { m.playback.now?.seek(pos / 1000.0) }
        override fun onCustomAction(action: String, extras: Bundle?) { act(action) }
      })
    }
    wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sprig:playback").apply { setReferenceCounted(false) }
    live = this
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    foreground()
    intent?.action?.let(::act)
    update()
    return START_NOT_STICKY
  }

  private fun act(action: String) {
    val m = sprig
    when (action) {
      BACK -> m.playback.now?.back()
      TOGGLE -> m.playback.now?.toggle()
      ON -> m.playback.now?.on()
      STOP -> { m.playback.now?.stop(); m.mixer.stopAll() }
    }
  }

  private fun foreground() = runCatching {
    if (Build.VERSION.SDK_INT >= 29) startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(ID, notification())
  }.onFailure { Log.w("Sprig", "Playing on in the background isn't possible right now", it) }

  internal fun update() {
    val m = sprig
    val p = m.playback.now
    val ambient = m.mixer.playing.isNotEmpty()
    if (p?.playing == true || ambient) {
      if (wake?.isHeld != true) wake?.acquire(12 * 3_600_000L)
      foreground()
    } else {
      wake?.release()
      if (p == null) { session?.isActive = false; stopForeground(STOP_FOREGROUND_REMOVE)
        // From here on it can't carry another player; the next one starts its own
        if (live === this) live = null
        stopSelf(); return
      }
      // Paused: the notification stays and can be swiped away
      foreground()
      stopForeground(STOP_FOREGROUND_DETACH)
    }
  }

  private fun action(name: String) = PendingIntent.getForegroundService(this, name.hashCode(), Intent(this, PlaybackService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)
  private fun button(icon: Int, label: String, name: String) = Notification.Action.Builder(Icon.createWithResource(this, icon), label, action(name)).build()

  private fun notification(): Notification {
    val m = sprig
    val p = m.playback.now
    val b = Notification.Builder(this, Reminders.SOUND).setSmallIcon(R.drawable.ic_leaf).setColor(0xFF2E5C4E.toInt()).setVisibility(Notification.VISIBILITY_PUBLIC).setShowWhen(false)
    if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
    if (p == null) {
      return b.setContentTitle(L("soundMixerTitle")).setContentText(L("soundMixerPlaying", "n" to m.mixer.playing.size)).setContentIntent(Reminders.open(this, "sprig://focus"))
        .addAction(button(R.drawable.ic_stop, L("soundStopAll"), STOP)).setOngoing(true).build()
    }
    val back = L(if (p.skipsTime) "a11yBack15" else "listenPrevious"); val on = L(if (p.skipsTime) "a11yForward15" else "listenNext")
    val s = session!!
    s.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, p.title).putString(MediaMetadata.METADATA_KEY_ARTIST, p.subtitle).apply { if (p.length > 0) putLong(MediaMetadata.METADATA_KEY_DURATION, (p.length * 1000).toLong()) }.build())
    val state = PlaybackState.Builder().setState(if (p.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, if (p.length > 0) (p.position * 1000).toLong() else PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (p.playing) p.speed else 0f)
    var can = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP
    if (p.skipsTime) {
      can = can or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_REWIND or PlaybackState.ACTION_FAST_FORWARD
      state.addCustomAction(BACK, back, R.drawable.ic_back15).addCustomAction(ON, on, R.drawable.ic_on15)
    } else can = can or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
    s.setPlaybackState(state.setActions(can).build())
    s.isActive = true
    return b.setContentTitle(p.title).setContentText(p.subtitle).setContentIntent(Reminders.open(this, p.link)).setDeleteIntent(action(STOP)).setOngoing(p.playing)
      .addAction(button(if (p.skipsTime) R.drawable.ic_back15 else R.drawable.ic_previous, back, BACK))
      .addAction(button(if (p.playing) R.drawable.ic_pause else R.drawable.ic_play, L(if (p.playing) "a11yPause" else "a11yPlay"), TOGGLE))
      .addAction(button(if (p.skipsTime) R.drawable.ic_on15 else R.drawable.ic_next, on, ON))
      .setStyle(Notification.MediaStyle().setMediaSession(s.sessionToken).setShowActionsInCompactView(0, 1, 2)).build()
  }

  /** The app was swiped away while paused: nothing left to show. */
  override fun onTaskRemoved(rootIntent: Intent?) { sprig.playback.now?.let { if (!it.playing) it.stop() } }

  override fun onDestroy() {
    if (live === this) live = null
    wake?.release()
    session?.release()
    super.onDestroy()
  }

  companion object {
    private const val ID = 10
    private const val BACK = "back"
    private const val TOGGLE = "toggle"
    private const val ON = "on"
    private const val STOP = "stop"
    private var live: PlaybackService? = null

    /** Starts the service when something begins to play, and tells it about every change. */
    internal fun refresh(c: Context, start: Boolean) {
      live?.let { it.update(); return }
      if (start) runCatching { ContextCompat.startForegroundService(c, Intent(c, PlaybackService::class.java)) }.onFailure { Log.w("Sprig", "The playback service could not start", it) }
    }
  }
}

/** Plays one audio file at a time and remembers where you stopped. */
class Player(private val m: AppModel) : Playing {
  var current by mutableStateOf<Track?>(null); private set
  /** As stored now: it may have been renamed meanwhile. */
  val track: Track? get() = current?.let { m.store.track(it.id) ?: it }
  override var playing by mutableStateOf(false); private set
  override var position by mutableDoubleStateOf(0.0); private set
  override var length by mutableDoubleStateOf(0.0); private set
  var rate by mutableFloatStateOf(m.prefs.float(Prefs.AUDIO_RATE).takeIf { it in SPEEDS } ?: 1f); private set
  override val speed get() = rate
  override val title get() = track?.let { trackName(it.name) } ?: ""
  override val subtitle get() = "Sprig"
  override val skipsTime = true
  override val link = "sprig://audio"
  private var player: MediaPlayer? = null
  private var ready = false
  private var ticker: Job? = null

  /** False when the file is missing or Android can't play it. */
  fun play(t: Track, failed: () -> Unit): Boolean {
    if (current?.id == t.id && player != null) { toggle(); return true }
    keep()
    release()
    val file = File(m.files.audio, t.fileName)
    return try {
      val p = MediaPlayer()
      p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
      p.setWakeMode(m.context, PowerManager.PARTIAL_WAKE_LOCK)
      p.setDataSource(file.path)
      p.setOnErrorListener { _, what, extra -> Log.w("Sprig", "Playing a track failed: $what/$extra"); stop(); failed(); true }
      p.setOnCompletionListener { finished() }
      p.setOnPreparedListener {
        ready = true
        length = p.duration.coerceAtLeast(0) / 1000.0
        if (t.duration <= 0 && length > 0) m.store.track(t.id)?.let { m.store.save(it.copy(duration = length)) }
        if (t.position > 5 && t.position < length - 0.25) p.seekTo((t.position * 1000).toLong(), MediaPlayer.SEEK_CLOSEST)
        position = if (t.position > 5 && t.position < length - 0.25) t.position else 0.0
        resume()
      }
      player = p; ready = false; current = t; length = t.duration; position = t.position
      p.prepareAsync()
      true
    } catch (e: Exception) {
      Log.w("Sprig", "Opening a track failed", e)
      stop()
      false
    }
  }

  override fun toggle() = if (playing) pause() else resume()

  private fun resume() {
    val p = player ?: return
    if (!ready || !m.playback.begin(this)) return
    if (length > 0 && position >= length - 0.25) { p.seekTo(0); position = 0.0 }
    p.start()
    runCatching { p.playbackParams = p.playbackParams.setSpeed(rate) }
    playing = true
    ticker?.cancel()
    ticker = m.scope.launch {
      var n = 0
      while (true) { delay(500); if (ready) position = p.currentPosition / 1000.0; if (++n % 10 == 0) keep() }
    }
    m.playback.changed(this)
  }

  private fun pause() {
    ticker?.cancel()
    if (ready) player?.let { runCatching { it.pause(); position = it.currentPosition / 1000.0 } }
    playing = false
    keep()
    m.playback.changed(this)
  }

  override fun seek(to: Double) {
    val p = player ?: return
    if (!ready) return
    position = to.coerceIn(0.0, max(0.0, length))
    p.seekTo((position * 1000).toLong(), MediaPlayer.SEEK_CLOSEST)
    keep()
    m.playback.changed(this)
  }

  override fun back() = seek(position - SKIP)
  override fun on() = seek(position + SKIP)

  fun speed(value: Float) {
    rate = value
    m.prefs.set(Prefs.AUDIO_RATE, value)
    if (playing) player?.let { p -> runCatching { p.playbackParams = p.playbackParams.setSpeed(value) } }
    m.playback.changed(this)
  }

  override fun stop() {
    keep()
    release()
    current = null
    playing = false
    m.playback.end(this)
  }

  /** The end was reached: start from the top next time. */
  private fun finished() {
    ticker?.cancel()
    playing = false
    position = 0.0
    player?.let { runCatching { it.seekTo(0) } }
    keep()
    m.playback.changed(this)
  }

  private fun release() { ticker?.cancel(); ready = false; player?.release(); player = null }

  /** Writes down where the track is; a deleted one stays deleted. */
  private fun keep() {
    val t = m.store.track(current?.id) ?: return
    if (ready && t.position != position) m.store.save(t.copy(position = position))
  }

  companion object {
    const val SKIP = 15.0
    val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

    fun duration(file: File): Double = runCatching {
      MediaMetadataRetriever().run { try { setDataSource(file.path); (extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) / 1000.0 } finally { release() } }
    }.getOrDefault(0.0)
  }
}

val audioExtensions = setOf("mp3", "m4a", "aac", "wav", "aif", "aiff", "caf", "flac", "ogg", "oga", "opus", "m4b", "3gp", "amr")

/** Track names without a trailing audio file extension. */
fun trackName(name: String) = if (name.substringAfterLast('.', "").lowercase() in audioExtensions) name.substringBeforeLast('.') else name

/** Reads a deck aloud: question, time to think, answer, next card. */
class Listener(private val m: AppModel) : Playing {
  /** What a side says: its own sounds, else its text. */
  class Side(val aloud: String, val sounds: List<String>)
  class Item(val card: Int, val question: String, val answer: String, val questionSays: Side, val answerSays: Side)
  enum class Phase { QUESTION, THINKING, ANSWER }

  var items by mutableStateOf(emptyList<Item>()); private set
  var index by mutableIntStateOf(0); private set
  var phase by mutableStateOf(Phase.QUESTION); private set
  override var playing by mutableStateOf(false); private set
  var finished by mutableStateOf(false); private set
  private var deck: Deck? = null
  private var languages: Pair<String?, String?> = null to null
  private val heard = HashSet<Int>()
  private var run: Job? = null
  val item get() = items.getOrNull(index)
  override val title get() = item?.question ?: ""
  override val subtitle get() = "${deck?.name.orEmpty()} · ${L("swipeProgress", "n" to index + 1, "total" to items.size)}"
  override val skipsTime = false
  override val link = "sprig://listen"

  private fun shown(raw: String) = CardText.speakable(CardText.plainMath(CardText.stripImages(raw))).ifEmpty { if (CardText.sounds(raw).isEmpty()) "" else L("cardSound") }
  private fun says(raw: String) = Side(CardText.speakable(raw), CardText.sounds(raw))

  fun load(d: Deck, onlyDue: Boolean) {
    stop()
    deck = d
    val all = m.store.studyCards(d.id)
    languages = m.languages(d, all)
    items = (if (onlyDue) m.store.dueByPriority(d.id) else all).shuffled().mapNotNull { c ->
      // Shown as the card shows it, read with formulas in words
      val q = shown(c.question); val a = shown(c.answer)
      // A picture alone can't be heard
      if (q.isEmpty() || a.isEmpty()) null else Item(c.index, q, a, says(c.question), says(c.answer))
    }
    index = 0; phase = Phase.QUESTION; finished = false; heard.clear()
  }

  fun play() {
    if (items.isEmpty() || playing || !m.playback.begin(this)) return
    if (finished) { index = 0; finished = false }
    playing = true
    go()
    m.playback.changed(this)
  }

  private fun pause() { if (!playing) return; playing = false; halt(); m.playback.changed(this) }
  override fun toggle() = if (playing) pause() else play()
  override fun back() = skip(-1)
  override fun on() = skip(1)

  private fun skip(step: Int) {
    if (items.isEmpty()) return
    halt()
    finished = false
    index = max(0, min(items.size - 1, index + step))
    phase = Phase.QUESTION
    if (playing) go()
    m.playback.changed(this)
  }

  override fun stop() { playing = false; halt(); items = emptyList(); m.playback.end(this) }
  private fun halt() { run?.cancel(); run = null; m.quiet() }

  private fun go() {
    run = m.scope.launch {
      while (true) {
        val it = item ?: return@launch
        val began = System.nanoTime()
        phase = Phase.QUESTION
        m.playback.changed(this@Listener)
        say(it.questionSays, languages.first)
        phase = Phase.THINKING
        delay(max(1, m.prefs.int(Prefs.LISTEN_PAUSE)) * 1000L)
        phase = Phase.ANSWER
        say(it.answerSays, languages.second)
        if (heard.add(it.card)) m.store.recordStudy(1, min(60, ((System.nanoTime() - began) / 1e9).toInt()), null, 2)
        delay(1500)
        if (index + 1 < items.size) index++ else { playing = false; finished = true; m.playback.changed(this@Listener); return@launch }
      }
    }
  }

  /** A voice that never reports back must not stop the whole deck. */
  private suspend fun say(side: Side, language: String?) {
    if (side.sounds.isNotEmpty() && suspendCancellableCoroutine { done -> m.cardSounds.play(side.sounds, duck = false) { if (done.isActive) done.resume(it) } }) return
    val text = side.aloud
    withTimeoutOrNull(8000L + (text.length * 200 / m.speechRate).toLong()) { suspendCancellableCoroutine { done -> m.voice.speak(text, language, m.speechRate, duck = false) { if (done.isActive) done.resume(Unit) } } } ?: m.voice.stop()
  }
}

/** Ambient sounds that loop under studying or an audio track. */
class Mixer(private val m: AppModel) {
  class Sound(val id: String, val key: String, val file: Int)

  val volumes = mutableStateMapOf<String, Float>()
  var playing by mutableStateOf(emptySet<String>()); private set
  private val players = HashMap<String, MediaPlayer>()
  private var calling = false
  private var hushed = false
  private val quiet get() = calling || hushed

  init {
    // Calls get silence. There is no permission for this; older phones lower the sound themselves.
    if (Build.VERSION.SDK_INT >= 31) m.context.getSystemService(AudioManager::class.java).addOnModeChangedListener(ContextCompat.getMainExecutor(m.context)) { mode ->
      still { calling = mode != AudioManager.MODE_NORMAL }
    }
  }

  private fun still(change: () -> Unit) {
    val before = quiet
    change()
    if (quiet != before) for (id in playing) players[id]?.let { runCatching { if (quiet) it.pause() else it.start() } }
  }

  /** Silence while a sound is recorded. */
  fun hush(on: Boolean) = still { hushed = on }

  fun volume(id: String) = volumes[id] ?: 0.6f
  fun volume(id: String, v: Float) { volumes[id] = v; players[id]?.setVolume(v, v) }

  /** Starts or pauses one sound; false if it couldn't play. */
  fun toggle(id: String): Boolean {
    if (id in playing) { players[id]?.pause(); playing = playing - id; PlaybackService.refresh(m.context, false); return true }
    val p = players[id] ?: runCatching {
      MediaPlayer.create(m.context, sounds.first { it.id == id }.file, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(), 0)
    }.getOrNull() ?: return false
    p.isLooping = true
    p.setVolume(volume(id), volume(id))
    players[id] = p
    p.start()
    playing = playing + id
    PlaybackService.refresh(m.context, true)
    return true
  }

  fun stopAll() {
    players.values.forEach { it.release() }
    players.clear(); volumes.clear(); playing = emptySet()
    PlaybackService.refresh(m.context, false)
  }

  companion object {
    val sounds = listOf(Sound("rain", "soundRain", R.raw.rain), Sound("forest", "soundForest", R.raw.forest), Sound("waves", "soundOcean", R.raw.waves), Sound("wind", "soundWind", R.raw.wind),
      Sound("fire", "soundCampfire", R.raw.fire), Sound("birds", "soundBirds", R.raw.birds), Sound("river", "soundRiver", R.raw.river), Sound("thunder", "soundThunder", R.raw.thunder))
  }
}
