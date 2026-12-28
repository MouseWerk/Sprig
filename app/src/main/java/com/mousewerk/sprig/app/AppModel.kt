package com.mousewerk.sprig.app

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.CardText
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.SpeakerTaps
import com.mousewerk.sprig.domain.SpeechVoices
import com.mousewerk.sprig.domain.Strings
import com.mousewerk.sprig.sync.SyncMemory
import com.mousewerk.sprig.sync.SyncSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** One round of studying: which mode, which deck, which cards. */
data class StudyRequest(
  val kind: Kind, val deckId: String, val all: Boolean = true,
  /** Only these cards (by index). */
  val cards: List<Int>? = null,
  /** Decks still to come in today's plan. */
  val chain: List<com.mousewerk.sprig.domain.TodayPlan.Entry> = emptyList(),
) {
  enum class Kind { SWIPE, QUIZ, TYPE, FEED, EXAM, MATCH, LISTEN, GAPS, WRITE }

  companion object {
    fun plan(entries: List<com.mousewerk.sprig.domain.TodayPlan.Entry>): StudyRequest? =
      entries.firstOrNull()?.let { StudyRequest(Kind.SWIPE, it.deckId, true, it.cards, entries.drop(1)) }
  }
}

/** A file on its way in: from the picker, the share sheet, or another app. */
class Incoming(val file: File, val name: String)

class SprigApp : Application() {
  lateinit var model: AppModel; private set
  override fun onCreate() {
    super.onCreate()
    start()
  }

  /** False when storage is so full that not even the database opens; whoever needs it tries again. */
  fun start(): Boolean {
    if (::model.isInitialized) return true
    try { model = AppModel(this) } catch (e: Exception) { if (AndroidSql.isStorage(e)) return false else throw e }
    model.takeOverOldApp()
    return true
  }

  override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
    super.onConfigurationChanged(newConfig)
    Strings.systemChanged(newConfig.locales[0])
  }
}

/** Whether the data can be used; see [SprigApp.start]. */
val Context.sprigReady: Boolean get() = (applicationContext as SprigApp).start()
val Context.sprig: AppModel get() = (applicationContext as SprigApp).model

/** What the whole app shares: the store, settings, sounds, and what is open. */
class AppModel(val context: Context) {
  val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  val files = FileStore(context.filesDir).apply { covers = File(context.cacheDir, "covers") }
  private val settings = PrefsFile(context) { good -> scope.launch { if (good) saved("settings") else saveFailed("settings") } }
  val prefs = Prefs(settings)
  val store: Store = Store(SavingSql(openDatabase(context), AndroidSql::isStorage) { good ->
    // A moment later, when the change on its way is through
    scope.launch(Dispatchers.Main) { if (good) { saved("database"); store.reload() } else saveFailed("database") }
  }, files, prefs)
  /** Counts the syncs that changed a PDF or the marks in one. */
  var marksChanged by mutableStateOf(0); private set
  val marks = MarkStore(files).apply { changed = { name -> Covers.forget(name); scope.launch(Dispatchers.Main) { marksChanged++ } } }
  val haptics = Haptics(context, prefs)
  private val lazyVoice = lazy { Voice(context, prefs) }
  val voice by lazyVoice
  /** The app is in front again; the voices may have changed. */
  fun voicesMayHaveChanged() { if (lazyVoice.isInitialized()) voice.refresh() }
  /** How fast cards are read. */
  val speechRate: Float get() = prefs.float(Prefs.SPEECH_RATE).takeIf { it in 0.3f..3f } ?: 1f
  private val taps = SpeakerTaps()
  val cardSounds by lazy { CardSounds(this) }
  val playback by lazy { Playback(context) }
  val player by lazy { Player(this) }
  val listener by lazy { Listener(this) }
  val mixer by lazy { Mixer(this) }
  val focus by lazy { FocusSession(this) }
  val sync by lazy {
    val name = Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL
    val memory = SyncMemory(File(context.filesDir, "sync"))
    SyncSession(store, memory, name, version, com.mousewerk.sprig.sync.PdfSync(marks, memory)) { work -> kotlinx.coroutines.runBlocking(Dispatchers.Main) { work() } }
  }
  val upload by lazy { WebUpload(this) }
  val updater by lazy { Updater(this) }
  val texts by lazy { TextIndex(this) }
  val autoBackup by lazy { AutoBackup(this) }
  val version: String = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""

  /** The study round on screen; a new one replaces it. */
  var study by mutableStateOf<StudyRequest?>(null)
  /** Files waiting for their import sheet, one after another. */
  val incoming = mutableStateListOf<Incoming>()
  /** Where a widget, shortcut or notification wants to go. */
  var link by mutableStateOf<Uri?>(null)
  /** The file picker should open (a shortcut or a menu asked for it). */
  var pickFiles by mutableStateOf(false)
  /** Where picked files go, and whether PDFs and audio skip their sheet. */
  var pickFolder: String? = null
  var pickStraight = false
  /** The sheet for a new deck should open. */
  var newDeck by mutableStateOf(false)
  /** A message that needs an OK. */
  var notice by mutableStateOf<String?>(null)
  /** Cards a restored backup has and their decks here don't; the notice asks about them. */
  var missingCards by mutableStateOf<List<com.mousewerk.sprig.data.MissingCard>>(emptyList())
  private val saving = SaveWarning()
  /** The message that changes can't be saved is on screen. */
  var notSaved by mutableStateOf(false)
  /** What a long import is doing right now. */
  var busy by mutableStateOf<String?>(null)
  val snackbar = SnackbarHostState()
  private var refresh: Job? = null

  init {
    Strings.systemChanged(context.resources.configuration.locales[0])
    Strings.choice = prefs.string(Prefs.LANGUAGE)
    File(context.cacheDir, "incoming").deleteRecursively()
    Reminders.channels(context)
    store.onChange = {
      // Widget and reminders follow every change, but not every single card of a fast round
      refresh?.cancel()
      refresh = scope.launch { kotlinx.coroutines.delay(400); refreshOutside() }
    }
  }

  /** Language or settings were replaced from outside (a restore). */
  fun settingsChanged() {
    Strings.choice = prefs.string(Prefs.LANGUAGE)
    Reminders.channels(context)
    refreshOutside()
  }

  /** Ends whatever a card is saying. */
  fun quiet() { voice.stop(); cardSounds.stop() }

  /** The languages of a deck's questions and answers: set by hand, or told from its cards. */
  fun languages(deck: Deck, cards: List<Card>): Pair<String?, String?> {
    val (q, a) = prefs.deckLanguages(deck.id)
    if (q != null && a != null) return q to a
    val found = Voice.languages(cards)
    return (q ?: found.first) to (a ?: found.second)
  }

  /** A tap on the speaker reads one side of a card, slowly when it is tapped again. A side that has only a sound plays it. */
  fun readAloud(raw: String, language: String?) {
    quiet()
    if (CardText.speakable(raw).isBlank()) cardSounds.play(CardText.sounds(raw))
    else voice.speak(raw, language, speechRate * if (taps.tap(raw)) SpeechVoices.SLOW else 1f)
  }

  /** What a side that just came into view says by itself, if it is to: its own sounds, else the voice. */
  fun autoplay(raw: String, language: () -> String?) {
    quiet()
    val files = CardText.sounds(raw)
    if (files.isNotEmpty()) { if (prefs.bool(Prefs.PLAY_SOUNDS)) cardSounds.play(files) }
    else if (prefs.bool(Prefs.AUTO_SPEAK) && CardText.speakable(raw).isNotBlank()) voice.speak(raw, language(), speechRate)
  }

  fun saveFailed(place: String) { if (saving.failed(place)) notSaved = true }
  fun saved(place: String) = saving.saved(place)

  /** Space may have been freed while Sprig was away: writes what is still waiting. */
  fun saveAgain() {
    if (!saving.active) return
    store.db.saveAgain()
    settings.check()
    Ink.saveAgain(this)
  }

  /** Every deck, file and number goes. What past syncs left behind belongs to the old data and is forgotten with it. */
  fun deleteEverything() {
    quiet(); player.stop(); mixer.stopAll(); listener.stop()
    focus.reset()
    sync.stop(); upload.stop()
    autoBackup.turnOff()
    try { store.deleteEverything() } catch (_: Exception) { notSaved = true; store.reload(); return }
    runCatching { sync.forget() }
    // Covers of the PDFs, received and shared files
    context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
    Covers.clear()
    for (name in listOf("SQLite-2.x", "SQLite", "decks", "old-data-tries")) File(context.filesDir, name).deleteRecursively()
    // Databases that were set aside as damaged hold cards too, and the first Sprig kept its settings in one
    context.filesDir.listFiles()?.filter { it.name.startsWith("sprig.db.damaged-") }?.forEach { it.delete() }
    context.deleteDatabase("RKStorage")
    settingsChanged()
  }

  /** Brings widget, reminders and shortcuts up to date. */
  fun refreshOutside() {
    TodayWidget.update(context)
    CardWidget.update(context)
    Reminders.schedule(context, this)
    Shortcuts.update(context, this)
  }

  fun undoable(message: String, undo: () -> Unit, gone: () -> Unit = {}) {
    scope.launch {
      snackbar.currentSnackbarData?.dismiss()
      val result = snackbar.showSnackbar(message, L("undo"), duration = SnackbarDuration.Long)
      if (result == SnackbarResult.ActionPerformed) undo() else gone()
    }
  }

  /** What was answered in the card widget can be taken back here. */
  fun tellWidgetAnswers() {
    // In a round nobody would see it; it waits for the next time
    if (study != null) return
    val n = store.widgetAnswerCount
    if (n > 0) undoable(com.mousewerk.sprig.domain.plural(n, "widgetAnsweredOne", "widgetAnswered"), { store.undoWidgetAnswers() }, { store.forgetWidgetAnswers() })
  }

  /** Says once that there is a new version; "View" leads to it. */
  fun updateFound(version: String) {
    scope.launch {
      if (snackbar.showSnackbar(L("updateFound", "v" to version), L("updateView"), duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) link = Uri.parse("sprig://updates")
    }
  }

  fun toast(message: String) { scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(message, duration = SnackbarDuration.Short) } }

  /** Removes a deck with five seconds to change your mind. */
  fun deleteDeck(deck: Deck) {
    haptics.play(Haptics.Event.DELETE)
    val removed = store.remove(deck)
    undoable(L("deckDeleted", "name" to deck.name), { store.restore(removed) }, { store.finish(removed) })
  }

  /** Copies picked or shared files in and queues them for their import sheets. */
  fun receive(uris: List<Uri>) {
    if (uris.isEmpty()) return
    scope.launch {
      val failed = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "incoming")
        val good = ArrayList<Incoming>()
        var failed = 0
        for (uri in uris) runCatching {
          val name = displayName(uri)
          val file = File(dir, "${java.util.UUID.randomUUID()}/${FileStore.safeName(name, "file")}")
          FileStore.write(file, context.contentResolver.openInputStream(uri)!!)
          good += Incoming(file, name)
        }.onFailure { failed++ }
        withContext(Dispatchers.Main) { incoming += good }
        failed
      }
      if (failed > 0) notice = L("deckDetailsImportFailed")
    }
  }

  /** Files another app hands over: only its content, never a path into Sprig's own folder. */
  fun receiveForeign(uris: List<Uri>): Boolean {
    val good = uris.filter { it.scheme == "content" && it.authority?.startsWith(context.packageName) != true }.distinct()
    receive(good)
    return good.isNotEmpty()
  }

  /** Shared text becomes a deck of cards like a text file. */
  fun receiveText(text: String) {
    val file = File(context.cacheDir, "incoming/${java.util.UUID.randomUUID()}/text.txt")
    try { FileStore.write(file, text.byteInputStream()) } catch (_: Exception) { notice = L("deckDetailsImportFailed"); return }
    incoming += Incoming(file, "text.txt")
  }

  fun displayName(uri: Uri): String {
    if (uri.scheme == "content") runCatching {
      context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0)?.let { n -> return n } }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "file"
  }
}

/**
 * SQLite needs a little space just to open. A small file keeps it: on a full
 * device it makes way, and so do covers and other files that can be made again.
 */
private fun openDatabase(context: Context): Sql {
  val file = File(context.filesDir, "sprig.db")
  val reserve = File(context.noBackupFilesDir, "reserve")
  val db = try { AndroidSql.open(file) } catch (e: Exception) {
    if (!AndroidSql.isStorage(e)) throw e
    reserve.delete()
    context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
    AndroidSql.open(file)
  }
  if (!reserve.isFile && context.filesDir.usableSpace > 20_000_000) runCatching { FileStore.write(reserve, ByteArray(512 * 1024).inputStream()) }
  return db
}

/** Settings in Android's own small key-value file. */
private class PrefsFile(context: Context, private val report: (Boolean) -> Unit) : Prefs.Backend {
  private val checker = java.util.concurrent.Executors.newSingleThreadExecutor()
  @Volatile private var good = true
  private val file = context.getSharedPreferences("sprig", Context.MODE_PRIVATE)
  override fun load() = file.all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()
  override fun save(key: String, value: String?) = file.edit().run { if (value == null) remove(key) else putString(key, value) }.apply().also { check() }
  override fun clear() = file.edit().clear().apply().also { check() }

  /** Android says nothing when settings can't be written; an empty commit does, and writes them if they still wait. */
  fun check() = checker.execute { val now = file.edit().commit(); if (now != good) { good = now; report(now) } }
}
