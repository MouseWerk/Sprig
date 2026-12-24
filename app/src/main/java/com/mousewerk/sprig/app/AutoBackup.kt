package com.mousewerk.sprig.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mousewerk.sprig.data.Backup
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.data.backupSnapshot
import com.mousewerk.sprig.domain.BackupPlan
import com.mousewerk.sprig.domain.L
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Once a day a backup goes to a folder the user picked, on the device or in any cloud storage that offers folders. */
class AutoBackup(private val app: AppModel) {
  private val prefs = app.prefs
  private val resolver = app.context.contentResolver
  private val access = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
  var running by mutableStateOf(false); private set

  val on get() = prefs.chosen(Prefs.AUTO_BACKUP_FOLDER) != null
  val folderName get() = prefs.string(Prefs.AUTO_BACKUP_NAME)
  val failed get() = prefs.bool(Prefs.AUTO_BACKUP_FAILED)
  val last: Instant? get() = prefs.chosen(Prefs.AUTO_BACKUP_LAST)?.toLongOrNull()?.let(Instant::ofEpochMilli)

  /** Remembers the folder and writes a first backup. False when the folder can't be used. */
  fun choose(folder: Uri): Boolean {
    val old = prefs.chosen(Prefs.AUTO_BACKUP_FOLDER)
    try { resolver.takePersistableUriPermission(folder, access) } catch (_: SecurityException) { return false }
    if (old != null && old != "$folder") release(old)
    prefs.set(Prefs.AUTO_BACKUP_FOLDER, folder)
    prefs.set(Prefs.AUTO_BACKUP_NAME, runCatching { name(root(folder)) }.getOrNull() ?: folder.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: "")
    prefs.set(Prefs.AUTO_BACKUP_LAST, null)
    prefs.set(Prefs.AUTO_BACKUP_FAILED, null)
    app.scope.launch { write() }
    return true
  }

  /** What is in the folder stays. */
  fun turnOff() {
    prefs.chosen(Prefs.AUTO_BACKUP_FOLDER)?.let(::release)
    for (k in listOf(Prefs.AUTO_BACKUP_FOLDER, Prefs.AUTO_BACKUP_NAME, Prefs.AUTO_BACKUP_LAST, Prefs.AUTO_BACKUP_FAILED, Prefs.AUTO_BACKUP_OPEN)) prefs.set(k, null)
  }

  /** Writes today's backup if one is due. */
  fun check(leaving: Boolean) {
    if (on && !running && BackupPlan.isDue(last, Instant.now(), leaving)) app.scope.launch { write() }
  }

  /** An empty Sprig writes none, so it never pushes out the backups of what was there before. */
  private suspend fun write() {
    val folder = prefs.chosen(Prefs.AUTO_BACKUP_FOLDER)?.let(Uri::parse) ?: return
    val store = app.store
    if (running || store.decks.isEmpty() && store.documents.isEmpty() && store.tracks.isEmpty()) return
    running = true
    val device = prefs.chosen(Prefs.AUTO_BACKUP_DEVICE) ?: "${Build.MODEL.filter { it.isLetterOrDigit() || it == ' ' || it == '-' }.trim().ifEmpty { "Phone" }} ${UUID.randomUUID().toString().take(4).uppercase()}".also { prefs.set(Prefs.AUTO_BACKUP_DEVICE, it) }
    val good = try {
      store.db.saveAgain()
      val (backup, refs) = store.backupSnapshot()
      val unfinished = prefs.chosen(Prefs.AUTO_BACKUP_OPEN)
      withContext(Dispatchers.IO) {
        // Left half written when Android ended Sprig in the middle
        if (unfinished != null) runCatching { DocumentsContract.deleteDocument(resolver, Uri.parse(unfinished)) }
        val file = File(app.context.cacheDir, "auto-backup.json")
        try {
          // Whole on the device first: a file that can't be read must not cost the backup in the folder
          Backup.write(backup, refs, app.files, file.outputStream())
          deliver(file, folder, BackupPlan.fileName(device, LocalDate.now()), device)
        } finally { file.delete() }
      }
      true
    } catch (e: Exception) { Log.e("Sprig", "The automatic backup failed", e); false }
    running = false
    // Turned off or moved meanwhile: this result means nothing any more
    if (prefs.chosen(Prefs.AUTO_BACKUP_FOLDER) != "$folder") return
    if (good) prefs.set(Prefs.AUTO_BACKUP_LAST, Instant.now().toEpochMilli())
    // Said once, on screen when the app is opened again; Settings keeps showing it
    if (!good && !failed) app.notice = L("autoBackupFailedNotice")
    prefs.set(Prefs.AUTO_BACKUP_FAILED, if (good) null else true)
  }

  private suspend fun deliver(file: File, folder: Uri, name: String, device: String) {
    val target = children(folder)[name] ?: DocumentsContract.createDocument(resolver, root(folder), "application/json", name) ?: throw IOException("The folder takes no file")
    withContext(Dispatchers.Main) { prefs.set(Prefs.AUTO_BACKUP_OPEN, target) }
    try {
      (resolver.openOutputStream(target, "wt") ?: throw IOException("The folder takes no file")).use { out -> file.inputStream().use { it.copyTo(out) } }
    } catch (e: Exception) { runCatching { DocumentsContract.deleteDocument(resolver, target) }; throw e }
    withContext(Dispatchers.Main) { prefs.set(Prefs.AUTO_BACKUP_OPEN, null) }
    val now = children(folder)
    for (old in BackupPlan.outdated(now.keys.toList(), device)) runCatching { DocumentsContract.deleteDocument(resolver, now.getValue(old)) }
  }

  private fun root(folder: Uri): Uri = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))

  private fun name(document: Uri): String? = resolver.query(document, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }

  /** The folder's files by name. */
  private fun children(folder: Uri): Map<String, Uri> {
    val list = DocumentsContract.buildChildDocumentsUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
    val out = HashMap<String, Uri>()
    (resolver.query(list, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME), null, null, null) ?: throw IOException("The folder can't be read")).use {
      while (it.moveToNext()) out[it.getString(1) ?: continue] = DocumentsContract.buildDocumentUriUsingTree(folder, it.getString(0))
    }
    return out
  }

  private fun release(folder: String) { runCatching { resolver.releasePersistableUriPermission(Uri.parse(folder), access) } }
}
