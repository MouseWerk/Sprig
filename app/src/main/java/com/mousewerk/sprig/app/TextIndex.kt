package com.mousewerk.sprig.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.mousewerk.sprig.data.Document
import com.mousewerk.sprig.data.FileStore
import com.mousewerk.sprig.domain.PageText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Reads the text of the library's PDFs for the search on Home. It stays on
 * the device, in the cache, and is read again when Android has cleared that.
 * Before Android 15 there is only the text of the notes.
 */
class TextIndex(private val app: AppModel) {
  /** Counts up with every document that was read. */
  var version by mutableIntStateOf(0); private set
  private var work: Job? = null
  private val folder = File(app.context.cacheDir, "pdftext")
  private fun file(name: String) = File(folder, "$name.txt")

  /** Reads what is new or changed, one document at a time, never while a round, a focus session or a sound is running. */
  fun refresh() {
    work?.cancel()
    work = app.scope.launch {
      delay(2000)
      val names = app.store.documents.map { it.fileName }.filter { FileStore.isPlainName(it) }
      withContext(Dispatchers.IO) { val keep = names.map { "$it.txt" }.toSet(); folder.listFiles()?.forEach { if (it.name !in keep) it.delete() } }
      for (name in names) {
        while (app.study != null || app.focus.active || app.player.playing) delay(3000)
        if (withContext(Dispatchers.IO) { runCatching { read(name) }.getOrDefault(false) }) version++
        ensureActive()
      }
    }
  }

  private suspend fun read(name: String): Boolean {
    val pdf = File(app.files.library, name)
    if (!pdf.isFile) return false
    val ink = File(app.files.library, "$name.ink")
    val stamp = "1-${pdf.lastModified()}-${pdf.length()}-${ink.lastModified()}-${PdfDoc.hasText}"
    val target = file(name)
    if (target.isFile && target.bufferedReader().use { it.readLine() } == stamp) return false
    val notes = app.marks.get(name).pages.mapValues { (_, l) -> l.map { it.note }.filter { it.isNotBlank() } }
    // A locked one is remembered with its notes alone
    val doc = try { PdfDoc.open(pdf) } catch (_: PdfDoc.Failure) { null }
    val pages = ArrayList<String>()
    try {
      for (i in 0 until maxOf(doc?.pages ?: 0, (notes.keys.maxOrNull() ?: -1) + 1)) {
        if (!kotlinx.coroutines.currentCoroutineContext().isActive) return false
        val text = if (doc != null && android.os.Build.VERSION.SDK_INT >= 35) doc.text(i) else ""
        pages += (listOf(text) + notes[i].orEmpty()).joinToString("\n")
      }
    } finally { doc?.close() }
    FileStore.write(target, PageText(stamp, pages).file.byteInputStream())
    return true
  }

  /** Where the documents have the words, by document id. */
  suspend fun search(query: String, documents: List<Document>): Map<String, PageText.Hit> = withContext(Dispatchers.IO) {
    val out = HashMap<String, PageText.Hit>()
    for (d in documents) {
      ensureActive()
      if (!FileStore.isPlainName(d.fileName)) continue
      runCatching { file(d.fileName).takeIf { it.isFile }?.readText()?.let { PageText.read(it)?.hit(query) } }.getOrNull()?.let { out[d.id] = it }
    }
    out
  }
}
