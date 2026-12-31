package com.mousewerk.sprig.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.Strings
import com.mousewerk.sprig.domain.plural
import com.mousewerk.sprig.sync.PdfSync
import com.mousewerk.sprig.sync.SyncMemory
import com.mousewerk.sprig.sync.SyncSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.awt.Desktop
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileLock
import java.time.LocalDate
import javax.swing.SwingUtilities

private val os = System.getProperty("os.name").lowercase()
val isMac = "mac" in os
val isWindows = "win" in os

/** The few texts only the desktop has. All others are the phone apps' own. */
fun D(en: String, de: String) = if (Strings.german) de else en

/** Where everything is kept. SPRIG_HOME names another place (a second profile, tests). */
fun dataFolder(): File {
  System.getenv("SPRIG_HOME")?.takeIf { it.isNotBlank() }?.let { return File(it) }
  val home = System.getProperty("user.home")
  return when {
    isMac -> File(home, "Library/Application Support/Sprig")
    // Local, not roaming: the sync id belongs to this one computer. Not "Sprig": the installer puts the program there
    isWindows -> File(System.getenv("LOCALAPPDATA") ?: "$home/AppData/Local", "Mousewerk/Sprig")
    else -> File(System.getenv("XDG_DATA_HOME") ?: "$home/.local/share", "sprig")
  }
}

/** Settings in one small JSON file. */
class FilePrefs(private val file: File) : Prefs.Backend {
  private val type = MapSerializer(String.serializer(), String.serializer())
  private val values = LinkedHashMap<String, String>()

  @Synchronized override fun load(): Map<String, String> {
    values.clear()
    if (file.isFile) runCatching { SprigJson.standard.decodeFromString(type, file.readText()) }.onSuccess { values.putAll(it) }
      // Not readable: kept beside the new one
      .onFailure { file.renameTo(File(file.path + ".damaged-${System.currentTimeMillis()}")) }
    return values.toMap()
  }
  @Synchronized override fun save(key: String, value: String?) { if (value == null) values.remove(key) else values[key] = value; write() }
  @Synchronized override fun clear() { values.clear(); write() }
  /** Without space the change counts until Sprig is closed, and is written with the next one. */
  private fun write() { runCatching { FileStore.write(file, SprigJson.standard.encodeToString(type, values).byteInputStream()) } }
}

/** Two windows of Sprig on the same data would overwrite each other. Null when another one is open. */
fun lockData(root: File): FileLock? {
  root.mkdirs()
  val file = RandomAccessFile(File(root, "lock"), "rw")
  return runCatching { file.channel.tryLock() }.getOrNull() ?: null.also { file.close() }
}

sealed interface Place {
  data object Home : Place
  data object Decks : Place
  data class InDeck(val id: String) : Place
  data class Study(val rounds: List<RoundRequest>, val back: Place) : Place
  data class Practice(val mode: Mode, val deckId: String) : Place
  data object Library : Place
  data class Reader(val document: String) : Place
  data object Stats : Place
  data object Sync : Place
  data object Settings : Place
}

/** What the whole window shares: the store, settings, sync, and what is open. */
class DesktopApp(val root: File) : AutoCloseable {
  val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
  val files = FileStore(root)
  val prefs = Prefs(FilePrefs(File(root, "settings.json")))
  val version: String = DesktopApp::class.java.getResourceAsStream("/sprig-version.txt")!!.use { it.readBytes().decodeToString().trim() }
  /** Changes can't be written, mostly because the disk is full. */
  var notSaved by mutableStateOf(false)
  private val warning = SaveWarning()
  val store: Store = Store(SavingSql(DesktopSql.open(File(root, "sprig.db")), DesktopSql::isStorage) { good ->
    scope.launch { if (good) { warning.saved("database"); notSaved = false; store.reload() } else if (warning.failed("database")) notSaved = true }
  }, files, prefs)
  private val marks = MarkStore(files)
  val sync: SyncSession by lazy {
    val memory = SyncMemory(File(root, "sync"))
    SyncSession(store, memory, Network.deviceName(), version, PdfSync(marks, memory), platform = if (isMac) "mac" else if (isWindows) "windows" else "linux") { onMain(it) }
  }

  val updates = Updates(this)

  var place by mutableStateOf<Place>(Place.Home)
  /** Goes up each time Ctrl+F or the menu asks for the search field. */
  var searches by mutableStateOf(0); private set
  var searched = 0
  /** A short message at the bottom, with what takes the last step back. */
  class Message(val text: String, val undo: (() -> Unit)? = null, val gone: () -> Unit = {})
  var message by mutableStateOf<Message?>(null); private set
  /** A message that needs an OK. */
  var notice by mutableStateOf<String?>(null)
  var busy by mutableStateOf<String?>(null); private set
  private var messageJob: Job? = null

  init {
    Strings.choice = prefs.string(Prefs.LANGUAGE)
    File(root, "temp").deleteRecursively()
  }

  fun go(to: Place) { place = to }
  /** In the middle of a round nothing may switch the page by accident. */
  val studying get() = place is Place.Study || place is Place.Practice
  fun search() { if (!studying) { if (place !is Place.InDeck) place = Place.Decks; searches++ } }

  fun say(text: String, undo: (() -> Unit)? = null, gone: () -> Unit = {}) {
    messageJob?.cancel(); message?.gone?.invoke()
    val m = Message(text, undo, gone)
    message = m
    messageJob = scope.launch { delay(if (undo == null) 3000 else 7000); if (message === m) { message = null; gone() } }
  }
  fun undoMessage() { val m = message ?: return; messageJob?.cancel(); message = null; m.undo?.invoke() }

  fun deleteDeck(deck: Deck) {
    val removed = store.remove(deck)
    if ((place as? Place.InDeck)?.id == deck.id) place = Place.Decks
    say(L("deckDeleted", "name" to deck.name), { store.restore(removed) }, { store.finish(removed) })
  }

  private fun work(job: suspend () -> Unit) {
    if (busy != null) return
    scope.launch { busy = L("settingsWorking"); try { job() } finally { busy = null } }
  }

  /** Decks, Anki packages and PDFs, picked or dropped on the window. With [into], the cards go to that deck. */
  fun import(list: List<File>, into: Deck? = null) = work {
    val done = ArrayList<Imported>()
    withContext(Dispatchers.IO) { for (f in list) done += importFile(f, into) { n, total -> scope.launch { if (busy != null) busy = L("decksImportAnkiProgress", "current" to n, "total" to total) } } }
    val failed = done.filterIsInstance<Imported.Failed>()
    val cards = done.filterIsInstance<Imported.Cards>()
    val pdfs = done.count { it is Imported.Pdf }
    if (failed.isNotEmpty()) notice = failed.joinToString("\n") { "${it.name}: ${it.message}" }
    else if (cards.isNotEmpty()) say(plural(cards.sumOf { it.count }, "deckDetailsImportedOne", "deckDetailsImportedMany"))
    else if (pdfs > 0) say(plural(pdfs, "filesAddedOne", "filesAddedMany"))
    if (into == null && failed.isEmpty()) { if (cards.size == 1 && pdfs == 0) place = Place.InDeck(cards[0].deck.id) else if (pdfs > 0 && cards.isEmpty()) place = Place.Library }
  }

  /** Files opened outside the window. The page would change under a round that is open. */
  fun receive(files: List<File>) {
    if (files.isEmpty()) return
    if (studying) notice = D("Finish this round first, then open the file again.", "Beende erst diese Runde und öffne die Datei dann noch einmal.") else import(files)
  }

  fun exportDeck(deck: Deck, to: File) = work {
    val cards = store.cards(deck.id).map { com.mousewerk.sprig.domain.CardPair(it.question, it.answer, it.tags) }
    val ok = withContext(Dispatchers.IO) { runCatching {
      if (to.name.endsWith(".csv", true)) FileStore.write(to, com.mousewerk.sprig.domain.CardImport.csv(cards).byteInputStream())
      else SprigDeckFile.export(deck.name, deck.icon, cards, files.images, to)
    }.isSuccess }
    if (ok) say(D("Saved as ${to.name}", "Gespeichert als ${to.name}")) else notice = L("deckDetailsExportFailed")
  }

  fun backup(to: File) = work {
    val (data, refs) = store.backupSnapshot()
    // Written beside it first, so a full disk never costs the older backup
    val part = File(to.absoluteFile.parentFile, ".${to.name}.part")
    val skipped = withContext(Dispatchers.IO) { runCatching { Backup.write(data, refs, files, part.outputStream()).also { FileStore.move(part, to) } }.also { part.delete() }.getOrNull() }
    when {
      skipped == null -> notice = L("settingsBackupFailed")
      skipped.isNotEmpty() -> notice = L("settingsBackupSkipped", "files" to skipped.joinToString(", "))
      else -> say(D("Saved as ${to.name}", "Gespeichert als ${to.name}"))
    }
  }

  /** Adds what is missing here; nothing that exists is replaced. */
  fun restore(from: File) = work {
    val temp = File(root, "temp/restore-${java.util.UUID.randomUUID()}")
    notice = withContext(Dispatchers.IO) { try {
      val b = Backup.read(from.inputStream(), temp) { blob -> val f = File(temp, "pages.pdf"); FileStore.write(f, blob.open()); Pdfs.pages(f) }
      lateinit var r: RestoreResult
      var failure: Throwable? = null
      onMain { runCatching { r = store.mergeBackup(b) }.onFailure { failure = it } }
      failure?.let { throw it }
      Strings.choice = prefs.string(Prefs.LANGUAGE)
      val parts = listOfNotNull(
        if (r.decks > 0) plural(r.decks, "restoredDecksOne", "restoredDecks") else null,
        if (r.documents > 0) plural(r.documents, "restoredPdfsOne", "restoredPdfs") else null,
        if (r.audio > 0) plural(r.audio, "restoredAudioOne", "restoredAudio") else null)
      listOfNotNull(if (parts.isEmpty()) L("restoredNothing") else L("restoredList", "list" to parts.joinToString(", ")),
        if (r.failed.isNotEmpty()) L("restoreFilesFailed", "files" to r.failed.joinToString(", ")) else null,
        if (r.missing.isNotEmpty()) L("restoreIncomplete", "names" to r.missing.joinToString(", ")) else null).joinToString("\n\n")
    } catch (_: Exception) { L("settingsRestoreReadFailed") } catch (_: OutOfMemoryError) { L("settingsRestoreReadFailed") } finally { temp.deleteRecursively() } }
  }

  fun browse(url: String) { runCatching { Desktop.getDesktop().browse(java.net.URI(url)) }.onFailure { notice = url } }

  fun open(file: File) { runCatching { Desktop.getDesktop().open(file) }.onFailure { notice = D("No app on this computer opens this file.", "Kein Programm auf diesem Computer öffnet diese Datei.") } }

  override fun close() {
    sync.stop()
    // Whoever closes the window no longer wants to undo
    message?.gone?.invoke(); message = null
    store.db.saveAgain()
    store.db.close()
  }

  companion object {
    /** Runs [work] on the window's thread and waits for it. */
    fun onMain(work: () -> Unit) = if (SwingUtilities.isEventDispatchThread()) work() else SwingUtilities.invokeAndWait(work)
    fun backupName() = "Sprig-Backup-${LocalDate.now()}.json"
  }
}
