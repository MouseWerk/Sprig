package com.mousewerk.sprig.sync

import com.mousewerk.sprig.data.FileStore
import com.mousewerk.sprig.data.MarkStore
import com.mousewerk.sprig.data.Stroke
import com.mousewerk.sprig.domain.PdfMarks
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.UUID

/**
 * Marks in PDFs and the sync. On the wire a PDF is one file of which the newer
 * one wins, and the iOS app keeps marks inside it. So before a sync the marks
 * made here are written into their PDFs, and when a PDF arrives, its marks are
 * joined with the ones made here. What both devices had last (kept per device)
 * tells a deleted mark from a new one.
 *
 * iOS 3.1.0 replaces its file without looking, so a file made here may only win
 * when the other side's was not touched since: see [asHost] and [asGuest].
 */
open class PdfSync(private val marks: MarkStore, private val memory: SyncMemory) {
  /** Checksums within one sync, by file, time and size. */
  private val sums = HashMap<Triple<String, Long, Long>, String>()

  /** A new sync begins. */
  fun begin() = synchronized(sums) { sums.clear() }
  fun sha(file: File): String { val key = Triple(file.path, file.lastModified(), file.length()); return synchronized(sums) { sums[key] } ?: FileStore.sha256(file).also { synchronized(sums) { sums[key] = it } } }

  private fun strokes(file: PdfMarks.Content, name: String): Map<Int, List<Stroke>> = marks.get(name).let { m -> file.own.keys.associateWith { com.mousewerk.sprig.data.Marks.named(file, it, m.pages[it].orEmpty() + m.gone[it].orEmpty()) } }

  private fun remember(peer: String, name: String, file: PdfMarks.Content, sha: String, size: Long) = memory.share(peer, SyncMemory.Shared(name, sha, size, strokes(file, name)))

  /** PDFs with marks that can't be written into them: protected or damaged ones. */
  fun stuck(names: Collection<String>): List<String> = names.filter { !marks.get(it).isEmpty && marks.pdf(it).isFile && PdfMarks.content(marks.pdf(it)) == null }

  /** PDFs that don't hold all marks yet: they go over with the next sync. */
  open fun pending(names: Collection<String>): Int = names.count { n -> val m = marks.get(n); !m.isEmpty && PdfMarks.content(marks.pdf(n))?.let { !m.change(it).isEmpty } == true }

  /** Writes what was marked since the last time into the PDFs. A PDF without news stays as it is, byte for byte. */
  open fun prepare(names: Collection<String>) {
    // Up to 3.1.1 only the outcome of a sync was kept, without a word on whether the files got through
    for (peer in memory.peers()) if (!memory.tracks(peer)) {
      for (f in memory.base(peer)?.result?.files.orEmpty()) if (f.kind == "library" && f.name in names && marks.pdf(f.name).isFile) agreed(peer, listOf(f))
      memory.track(peer)
    }
    marks.files.library.listFiles()?.filter { it.name.startsWith(TEMP) }?.forEach { it.delete() }
    names.forEach(::write)
  }

  private fun write(name: String) {
    val pdf = marks.pdf(name)
    if (marks.get(name).isEmpty || !pdf.isFile) return
    val old = PdfMarks.content(pdf) ?: return
    // The names are safe before the PDF has them
    val now = marks.update(name) { it.adopt(old).named() }
    marks.write(name)
    val change = now.change(old)
    if (!change.isEmpty) {
      val temp = File(pdf.parentFile, TEMP + UUID.randomUUID())
      try {
        if (!PdfMarks.change(pdf, change.remove, change.add, temp)) return
        // Only a file that holds all of it may take the old one's place
        val new = PdfMarks.content(temp)
        if (new == null || !now.change(new).isEmpty) return
        temp.setLastModified(maxOf(System.currentTimeMillis(), pdf.lastModified() + 2000))
        if (!temp.renameTo(pdf)) throw IOException("Could not move into place")
      } finally { temp.delete() }
      marks.files.covers?.let { File(it, "$name.webp").delete() }
      marks.changed(name)
    }
    if (now.gone.isNotEmpty()) {
      val done = now.gone.values.flatten().map { it.id }.toSet()
      marks.update(name) { m -> m.copy(gone = m.gone.mapValues { (_, l) -> l.filter { it.id !in done } }.filterValues { it.isNotEmpty() }) }
      marks.write(name)
    }
  }

  /** Takes a PDF that arrived whole. The marks made only here stay and wait for the next sync. */
  open fun receive(peer: String, file: DeviceSync.SFile, temp: File, target: File) {
    val name = file.name
    val arrived = PdfMarks.content(temp)
    if (arrived == null) {
      if (!temp.renameTo(target)) throw IOException("Could not move into place")
      marks.changed(name)
      return
    }
    val old = if (target.isFile) PdfMarks.content(target) else null
    if (old != null) marks.update(name) { it.adopt(old).named() }
    val base = if (old == null) emptyMap() else memory.shared(peer, name)?.marks.orEmpty()
    marks.replace(name, temp, file.sha256) { it.named().join(base, arrived) }
    remember(peer, name, arrived, file.sha256, file.size)
  }

  /** The other device has these files now too. */
  open fun agreed(peer: String, files: Collection<DeviceSync.SFile>) {
    for (f in files) if (f.kind == "library") {
      val pdf = marks.pdf(f.name)
      if (memory.shared(peer, f.name)?.sha256 == f.sha256 || !pdf.isFile || sha(pdf) != f.sha256) continue
      remember(peer, f.name, PdfMarks.content(pdf) ?: PdfMarks.Content(emptyMap(), emptyMap()), f.sha256, f.size)
    }
  }

  /**
   * The host's files as the merge should see them. If the guest changed a PDF,
   * its file wins and the marks made here are joined with it; otherwise ours
   * wins, whatever the clocks say. Without a word on what both had, the guest wins too: joining loses nothing.
   */
  open fun asHost(peer: String, mine: List<DeviceSync.SFile>, guest: List<DeviceSync.SFile>): List<DeviceSync.SFile> {
    val theirs = guest.associateBy { it.key }
    return mine.map { f ->
      val g = theirs[f.key]
      if (f.kind != "library" || g == null || g.sha256 == f.sha256 || PdfMarks.content(marks.pdf(f.name)) == null) f
      else if (g.sha256 == memory.shared(peer, f.name)?.sha256) f.copy(modifiedAt = maxOf(f.modifiedAt, g.modifiedAt.plusSeconds(1)))
      else f.copy(modifiedAt = minOf(f.modifiedAt, g.modifiedAt.minusSeconds(1)))
    }
  }

  /**
   * The guest's files as it tells them at first: PDFs as both had them last, so
   * one that was changed on the host always comes over before ours replaces it.
   */
  open fun asGuest(peer: String, mine: List<DeviceSync.SFile>): List<DeviceSync.SFile> = mine.map { f ->
    if (f.kind != "library") return@map f
    val last = memory.shared(peer, f.name)
    if (last?.sha256 == f.sha256) f.copy(modifiedAt = Instant.EPOCH)
    else if (PdfMarks.content(marks.pdf(f.name)) == null) f
    else f.copy(size = last?.size ?: f.size, sha256 = last?.sha256 ?: f.sha256, modifiedAt = Instant.EPOCH)
  }

  /** The names of the PDFs that differ from the [result] of the first round: ours, or joined ones. */
  open fun news(result: List<DeviceSync.SFile>): Set<String> {
    val files = result.filter { it.kind == "library" }
    prepare(files.map { it.name })
    return files.filter { f -> val pdf = marks.pdf(f.name); pdf.isFile && sha(pdf) != f.sha256 && PdfMarks.content(pdf) != null }.map { it.name }.toSet()
  }

  /** The guest's files in the second round: what is in [news] is newer than anything the host has. */
  open fun again(mine: List<DeviceSync.SFile>, result: List<DeviceSync.SFile>, news: Set<String>): List<DeviceSync.SFile> {
    val theirs = result.associateBy { it.key }
    return mine.map { f -> if (f.kind != "library") f else if (f.name in news) f.copy(modifiedAt = maxOf(f.modifiedAt, theirs[f.key]?.modifiedAt?.plusSeconds(1) ?: f.modifiedAt)) else f.copy(modifiedAt = Instant.EPOCH) }
  }

  private companion object { const val TEMP = ".marks-" }
}
