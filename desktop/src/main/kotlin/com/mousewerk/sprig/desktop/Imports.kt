package com.mousewerk.sprig.desktop

import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.CardImport
import com.mousewerk.sprig.domain.L
import org.apache.pdfbox.Loader
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import java.io.File
import java.util.UUID

/** What came out of an import. */
sealed interface Imported {
  data class Cards(val deck: Deck, val count: Int) : Imported
  data class Pdf(val document: Document) : Imported
  data class Failed(val name: String, val message: String) : Imported
}

object Pdfs {
  fun pages(file: File): Int = runCatching { Loader.loadPDF(file).use { it.numberOfPages } }.getOrDefault(0)
}

val cardFiles = listOf("sprig", "csv", "tsv", "txt", "apkg", "colpkg")

private fun imageSize(file: File): Pair<Int, Int>? = runCatching {
  Data.makeFromBytes(file.readBytes()).use { d -> Codec.makeFromData(d).use { it.width to it.height } }
}.getOrNull()

private fun reason(e: Throwable, anki: Boolean) = when {
  e is ImportException && e.reason == ImportException.Reason.TOO_LARGE || e is OutOfMemoryError -> L("importTooLarge")
  e is ImportException && e.reason == ImportException.Reason.NEW_ANKI -> L("decksAnkiNewFormat")
  anki -> L("decksAnkiFailed")
  e is ImportException && e.reason == ImportException.Reason.EMPTY -> L("deckDetailsNoImportPairs")
  e is ImportException -> L("decksNotSprigFile")
  else -> L("deckDetailsImportFailed")
}

private fun DesktopApp.readCards(file: File, anki: Boolean, progress: (Int, Int) -> Unit): SprigDeckFile.Contents {
  val title = file.nameWithoutExtension.trim()
  if (anki) {
    val temp = File(root, "temp/anki-${UUID.randomUUID()}").apply { mkdirs() }
    try { return SprigDeckFile.Contents(title.ifEmpty { L("decksDefaultAnkiName") }, DeckIcon.DEFAULT, AnkiImport.read(file, files, DesktopSql.reader, ::imageSize, temp, progress).cards) } finally { temp.deleteRecursively() }
  }
  val zip = file.inputStream().use { it.read() == 'P'.code && it.read() == 'K'.code }
  if (zip || file.extension.equals("sprig", true)) return SprigDeckFile.read(file, files)
  return SprigDeckFile.Contents(title, DeckIcon.DEFAULT, CardImport.parse(CardImport.decode(Unpacking().bytes(file.inputStream(), Unpacking.MAX_TEXT))))
}

/** Imports one file; not for the window's thread. */
fun DesktopApp.importFile(file: File, into: Deck? = null, progress: (Int, Int) -> Unit = { _, _ -> }): Imported {
  val ext = file.extension.lowercase()
  val anki = ext == "apkg" || ext == "colpkg"
  var copied: File? = null
  return try {
    when {
      ext in cardFiles -> {
        val c = readCards(file, anki, progress)
        if (c.cards.isEmpty()) throw ImportException(ImportException.Reason.EMPTY)
        lateinit var deck: Deck
        var failure: Throwable? = null
        // The lists on screen follow the store, so it changes on their thread
        DesktopApp.onMain { runCatching { store.db.strictly { deck = into?.also { store.append(c.cards, it.id) } ?: store.createDeck(c.name.ifBlank { L("decksDefaultImportedName") }, c.icon, c.cards) } }.onFailure { failure = it } }
        failure?.let { throw it }
        Imported.Cards(deck, c.cards.size)
      }
      ext == "pdf" && into == null -> {
        val saved = files.add(file.inputStream(), file.name, files.library, "document.pdf").also { copied = File(files.library, it) }
        val pages = Pdfs.pages(copied!!)
        lateinit var d: Document
        var failure: Throwable? = null
        DesktopApp.onMain { runCatching { d = store.db.strictly { store.addDocument(file.nameWithoutExtension.trim().ifEmpty { L("pdfDocument") }, saved, pages, null) } }.onFailure { failure = it } }
        failure?.let { throw it }
        Imported.Pdf(d)
      }
      else -> Imported.Failed(file.name, L("incomingUnsupported"))
    }
  } catch (e: Throwable) { copied?.delete(); Imported.Failed(file.name, if (ext == "pdf") L("exploreSaveDocFailed") else reason(e, anki)) }
}
