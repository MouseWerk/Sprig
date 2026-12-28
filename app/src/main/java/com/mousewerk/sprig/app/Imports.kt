package com.mousewerk.sprig.app

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

enum class FileKind { DECK, ANKI, PDF, AUDIO, UNKNOWN }

val deckExtensions = setOf("sprig", "csv", "tsv", "txt")
val ankiExtensions = setOf("apkg", "colpkg")

fun fileKind(name: String, file: File? = null): FileKind {
  val ext = name.substringAfterLast('.', "").lowercase()
  return when {
    ext in deckExtensions -> FileKind.DECK
    ext in ankiExtensions -> FileKind.ANKI
    ext == "pdf" -> FileKind.PDF
    ext in audioExtensions -> FileKind.AUDIO
    // Some apps hand files over without their ending: look inside
    file != null -> {
      val head = runCatching { file.inputStream().use { i -> ByteArray(4).also { i.read(it) } } }.getOrNull() ?: return FileKind.UNKNOWN
      if (head.decodeToString() == "%PDF") FileKind.PDF
      else if (head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) runCatching {
        java.util.zip.ZipFile(file).use { z -> if (z.entries().asSequence().any { it.name.startsWith("collection.anki") }) FileKind.ANKI else FileKind.DECK }
      }.getOrDefault(FileKind.UNKNOWN)
      else FileKind.UNKNOWN
    }
    else -> FileKind.UNKNOWN
  }
}

/** What came out of an import. */
sealed interface Imported {
  data class NewDeck(val deck: Deck, val cards: Int) : Imported
  data class Pdf(val document: Document) : Imported
  data class Sound(val track: Track) : Imported
  data class Failed(val message: String) : Imported
}

fun pdfPages(file: File): Int = runCatching { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { it.pageCount } } }.getOrDefault(0)

private fun pagesOf(c: Context, data: Blob): Int {
  val temp = File(c.cacheDir, "pages-${java.util.UUID.randomUUID()}.pdf")
  return try { FileStore.write(temp, data.open()); pdfPages(temp) } catch (_: Exception) { 0 } finally { temp.delete() }
}

private fun audioSeconds(file: File): Double = runCatching {
  MediaMetadataRetriever().run { try { setDataSource(file.path); extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toDouble()?.div(1000) } finally { release() } }
}.getOrNull() ?: 0.0

private fun imageSize(file: File): Pair<Int, Int>? {
  val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  BitmapFactory.decodeFile(file.path, o)
  return if (o.outWidth > 0) o.outWidth to o.outHeight else null
}

private fun message(e: Throwable, anki: Boolean) = when {
  e is ImportException && e.reason == ImportException.Reason.TOO_LARGE || e is OutOfMemoryError -> L("importTooLarge")
  e is ImportException && e.reason == ImportException.Reason.NEW_ANKI -> L("decksAnkiNewFormat")
  anki -> L("decksAnkiFailed")
  e is ImportException && e.reason == ImportException.Reason.EMPTY -> L("deckDetailsNoImportPairs")
  e is ImportException -> L("decksNotSprigFile")
  else -> L("deckDetailsImportFailed")
}

/** The cards of a deck file: .sprig, Anki, CSV or plain text. Not for the main thread. */
private fun AppModel.readCards(file: File, name: String, progress: (Int, Int) -> Unit = { _, _ -> }): SprigDeckFile.Contents {
  val title = name.substringBeforeLast('.').trim()
  if (fileKind(name, file) == FileKind.ANKI) {
    val temp = File(context.cacheDir, "anki-${java.util.UUID.randomUUID()}").apply { mkdirs() }
    try { return SprigDeckFile.Contents(title.ifEmpty { L("decksDefaultAnkiName") }, DeckIcon.DEFAULT, AnkiImport.read(file, files, AndroidSql.reader, ::imageSize, temp, progress).cards) } finally { temp.deleteRecursively() }
  }
  val zip = file.inputStream().use { it.read() == 'P'.code && it.read() == 'K'.code }
  if (zip || name.endsWith(".sprig", true)) return SprigDeckFile.read(file, files)
  val cards = CardImport.parse(CardImport.decode(Unpacking().bytes(file.inputStream(), Unpacking.MAX_TEXT)))
  if (cards.isEmpty()) throw ImportException(ImportException.Reason.EMPTY)
  return SprigDeckFile.Contents(title, DeckIcon.DEFAULT, cards)
}

/** Imports one file. Blocking; call it off the main thread. */
fun AppModel.importFile(file: File, name: String, chosen: String? = null, folder: String? = null, progress: (Int, Int) -> Unit = { _, _ -> }): Imported {
  val title = chosen?.trim()?.ifEmpty { null } ?: name.substringBeforeLast('.').trim()
  val kind = fileKind(name, file)
  var copied: File? = null
  return try { store.db.strictly {
    when (kind) {
      FileKind.DECK, FileKind.ANKI -> {
        val c = readCards(file, name, progress)
        if (c.cards.isEmpty()) throw ImportException(ImportException.Reason.EMPTY)
        val deck = store.createDeck(chosen?.trim()?.ifEmpty { null } ?: c.name.ifBlank { title.ifEmpty { L("incomingDefaultDeckName", "date" to today()) } }, c.icon, c.cards, folder)
        Imported.NewDeck(deck, c.cards.size)
      }
      FileKind.PDF -> {
        val saved = files.add(file.inputStream(), if (name.endsWith(".pdf", true)) name else "$name.pdf", files.library, "document.pdf").also { copied = File(files.library, it) }
        Imported.Pdf(store.addDocument(title.ifEmpty { L("pdfDocument") }, saved, pdfPages(File(files.library, saved)), folder))
      }
      FileKind.AUDIO -> {
        val saved = files.add(file.inputStream(), name, files.audio, "audio.mp3").also { copied = File(files.audio, it) }
        Imported.Sound(store.addTrack(title.ifEmpty { L("incomingDefaultAudioName", "date" to today()) }, saved, audioSeconds(File(files.audio, saved)), folder))
      }
      FileKind.UNKNOWN -> Imported.Failed(L("incomingUnsupported"))
    } }
  // Also when memory runs out: a file must never close the app
  } catch (e: Throwable) { copied?.delete(); Imported.Failed(if (kind == FileKind.PDF) L("exploreSaveDocFailed") else message(e, kind == FileKind.ANKI)) }
}

private fun today() = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(Strings.locale))

/** Adds the cards of one or more files to a deck that exists. */
fun AppModel.appendTo(deck: Deck, uris: List<Uri>) {
  if (uris.isEmpty()) return
  scope.launch {
    busy = L("settingsWorking")
    val (added, failed) = withContext(Dispatchers.IO) {
      var added = 0
      var failed: String? = null
      val dir = File(context.cacheDir, "append-${java.util.UUID.randomUUID()}")
      for ((i, uri) in uris.withIndex()) {
        val name = displayName(uri)
        try {
          val file = File(dir, "$i")
          FileStore.write(file, context.contentResolver.openInputStream(uri)!!)
          if (fileKind(name, file).let { it != FileKind.DECK && it != FileKind.ANKI }) throw ImportException(ImportException.Reason.EMPTY)
          val cards = readCards(file, name).cards
          store.db.strictly { store.append(cards, deck.id) }
          added += cards.size
        } catch (e: Throwable) { failed = message(e, fileKind(name) == FileKind.ANKI) }
      }
      dir.deleteRecursively()
      added to failed
    }
    busy = null
    if (failed != null) notice = listOfNotNull(if (added > 0) plural(added, "deckDetailsImportedOne", "deckDetailsImportedMany") else null, failed).joinToString("\n\n")
    else { haptics.play(Haptics.Event.CORRECT); toast(plural(added, "deckDetailsImportedOne", "deckDetailsImportedMany")) }
  }
}

/** Opens the file picker; PDFs and audio go straight into this folder. */
fun AppModel.pickInto(folder: String?) { pickFolder = folder; pickStraight = true; pickFiles = true }

/** Files picked inside Library or Audio need no sheet; decks among them get one. */
fun AppModel.importStraight(uris: List<Uri>, folder: String?) {
  if (uris.isEmpty()) return
  scope.launch {
    val decks = ArrayList<Uri>()
    var good = 0
    val bad = ArrayList<String>()
    if (uris.size > 1) busy = L("settingsWorking")
    withContext(Dispatchers.IO) {
      for (uri in uris) {
        val name = displayName(uri)
        val temp = File(context.cacheDir, "straight-${java.util.UUID.randomUUID()}")
        try {
          FileStore.write(temp, context.contentResolver.openInputStream(uri)!!)
          val kind = fileKind(name, temp)
          if (kind == FileKind.DECK || kind == FileKind.ANKI) { decks += uri; continue }
          when (val r = importFile(temp, name, null, folder)) { is Imported.Failed -> bad += "$name: ${r.message}"; else -> good++ }
        } catch (_: Throwable) { bad += name } finally { temp.delete() }
      }
    }
    busy = null
    if (bad.isNotEmpty()) notice = bad.joinToString("\n") else if (good > 0) { haptics.play(Haptics.Event.CORRECT); toast(plural(good, "filesAddedOne", "filesAddedMany")) }
    receive(decks)
  }
}

/** Reads a backup file and adds what is missing. Returns the text to show. */
/** One PDF from photos (of a board, a book, notes), a page each, upright and not larger than needed. */
suspend fun AppModel.photosToPdf(uris: List<Uri>, folder: String?): Imported = withContext(Dispatchers.IO) {
  val work = File(context.cacheDir, "photos-${java.util.UUID.randomUUID()}")
  try {
    work.mkdirs()
    val name = L("photosPdfName", "date" to java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(Strings.locale).format(java.time.LocalDate.now()))
    val pdf = File(work, "photos.pdf")
    pdf.outputStream().buffered().use { out ->
      val w = PhotoPdf(out)
      for (uri in uris) {
        val file = File(work, java.util.UUID.randomUUID().toString())
        FileStore.write(file, context.contentResolver.openInputStream(uri)!!)
        val b = com.mousewerk.sprig.ui.Images.load(file, 2000) ?: throw java.io.IOException("not a picture")
        // Pictures with see-through parts get a white ground
        val flat = android.graphics.Bitmap.createBitmap(b.width, b.height, android.graphics.Bitmap.Config.ARGB_8888).also { android.graphics.Canvas(it).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(b, 0f, 0f, null) } }
        val jpeg = java.io.ByteArrayOutputStream(); flat.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, jpeg); flat.recycle()
        w.add(jpeg.toByteArray(), b.width, b.height)
        file.delete()
      }
      w.finish()
    }
    val saved = files.add(pdf.inputStream(), "$name.pdf", files.library, "photos.pdf")
    withContext(Dispatchers.Main) { store.db.strictly { Imported.Pdf(store.addDocument(name, saved, uris.size, folder)) } }
  } catch (_: Exception) { Imported.Failed(L("photosPdfFailed")) } catch (_: OutOfMemoryError) { Imported.Failed(L("photosPdfFailed")) } finally { work.deleteRecursively() }
}

/** The settings of the first Sprig for Android, which kept them in a database of its own. */
private fun oldSettings(c: Context): Map<String, String> = runCatching {
  val file = c.getDatabasePath("RKStorage")
  if (!file.isFile) return emptyMap()
  AndroidSql.reader.open(file).let { db -> try { db.query("SELECT key, value FROM catalystLocalStorage") { it.string(0) to it.string(1) }.toMap() } finally { db.close() } }
}.getOrDefault(emptyMap())

/** Once, when this version was installed over Sprig 2.x: brings its decks, files, progress and settings along. */
fun AppModel.takeOverOldApp() {
  val old = OldApp(context.filesDir)
  if (!old.present) return
  busy = L("settingsWorking")
  scope.launch {
    val said = withContext(Dispatchers.IO) {
      val links = File(context.cacheDir, "old-${java.util.UUID.randomUUID()}")
      try {
        val settings = oldSettings(context)
        val db = AndroidSql.open(old.database)
        val b = try { old.read(db, settings, links) { pagesOf(context, it) } } finally { db.close() }
        val r = store.mergeBackup(b)
        settings["sprig_language"]?.takeIf { it == "en" || it == "de" }?.let { prefs.set(Prefs.LANGUAGE, it) }
        settings["sprig_theme_mode"]?.takeIf { it == "light" || it == "dark" }?.let { prefs.set(Prefs.THEME, it) }
        val lost = (b.skipped + r.missing).distinct()
        // Not written, as a rule for lack of space: what is there stays, the rest is added at the next start
        if (r.failed.isNotEmpty() && old.again()) L("oldDataLater")
        else if (r.failed.isEmpty() && lost.isEmpty()) { old.clear(store); null }
        else { old.setAside(); L("restoreFilesFailed", "files" to (r.failed + lost).joinToString(", ")) }
      } catch (e: Throwable) {
        android.util.Log.e("Sprig", "Taking over the old app failed", e)
        if (OldApp.mayPass(e) && old.again()) L("oldDataLater") else { old.setAside(); L("oldDataFailed") }
      }
      finally { links.deleteRecursively() }
    }
    settingsChanged()
    busy = null
    if (said != null) notice = said
  }
}

suspend fun AppModel.restoreBackup(uri: Uri): String = withContext(Dispatchers.IO) {
  val temp = File(context.cacheDir, "restore-${java.util.UUID.randomUUID()}")
  try {
    val b = Backup.read(context.contentResolver.openInputStream(uri)!!, temp) { pagesOf(context, it) }
    val r = store.mergeBackup(b)
    withContext(Dispatchers.Main) { settingsChanged() }
    val parts = listOfNotNull(
      if (r.decks > 0) plural(r.decks, "restoredDecksOne", "restoredDecks") else null,
      if (r.documents > 0) plural(r.documents, "restoredPdfsOne", "restoredPdfs") else null,
      if (r.audio > 0) plural(r.audio, "restoredAudioOne", "restoredAudio") else null)
    if (r.gone.isNotEmpty()) withContext(Dispatchers.Main) { missingCards = r.gone }
    val done = if (parts.isEmpty()) (if (r.gone.isEmpty()) L("restoredNothing") else null) else L("restoredList", "list" to parts.joinToString(", "))
    listOfNotNull(done, if (r.failed.isNotEmpty()) L("restoreFilesFailed", "files" to r.failed.joinToString(", ")) else null,
      if (r.missing.isNotEmpty()) L("restoreIncomplete", "names" to r.missing.joinToString(", ")) else null,
      if (r.gone.isNotEmpty()) plural(r.gone.size, "restoreMissingOne", "restoreMissing") else null).joinToString("\n\n")
  } catch (_: Exception) { L("settingsRestoreReadFailed") } catch (_: OutOfMemoryError) { L("settingsRestoreReadFailed") } finally { temp.deleteRecursively() }
}

/** Writes everything into one file; returns it and the names left out. */
suspend fun AppModel.writeBackup(): Pair<File, List<String>> = withContext(Dispatchers.IO) {
  store.db.saveAgain()
  val dir = File(context.cacheDir, "share").apply { mkdirs() }
  dir.listFiles()?.filter { it.name.startsWith("Sprig-Backup") }?.forEach { it.delete() }
  val file = File(dir, "Sprig-Backup-${java.time.LocalDate.now()}.json")
  val (backup, refs) = withContext(Dispatchers.Main) { store.backupSnapshot() }
  file to Backup.write(backup, refs, files, file.outputStream())
}

/** This device's address in its own Wi-Fi, or nothing without one. */
fun wifiAddress(c: Context): String? {
  val m = c.getSystemService(ConnectivityManager::class.java)
  @Suppress("DEPRECATION")
  for (n in m.allNetworks) {
    val caps = m.getNetworkCapabilities(n) ?: continue
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) continue
    m.getLinkProperties(n)?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.let { return it.hostAddress }
  }
  // This phone may itself be the hotspot the other one is in
  return runCatching {
    NetworkInterface.getNetworkInterfaces().asSequence().filter { it.isUp && !it.isLoopback && Regex("^(wlan|ap|swlan|softap).*").matches(it.name) }
      .flatMap { it.inetAddresses.asSequence() }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
  }.getOrNull()
}
