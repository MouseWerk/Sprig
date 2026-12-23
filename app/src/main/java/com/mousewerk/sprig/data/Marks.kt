package com.mousewerk.sprig.data

import com.mousewerk.sprig.domain.PdfMark
import com.mousewerk.sprig.domain.PdfMarks
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.abs

/** One pen line, marker line or a stretch of marked text; positions in shares of the page's width. */
@Serializable
data class Stroke(val kind: String, /** One of [Marks.colors], or "#RRGGBB". */ val color: String, val width: Float = 0f, val points: List<Float>, /** What was marked, and what was written about it. */ val text: String = "", val note: String = "",
  /** Its name in the PDF itself; empty until it was written there. */ val id: String = "") {
  val isText get() = kind != "pen" && kind != "marker"
  val rgb: Int get() = if (color.startsWith("#")) color.drop(1).toIntOrNull(16) ?: 0 else Marks.colors[color] ?: Marks.BLACK
  fun pdf() = PdfMark(kind, rgb, width, points, note, id)
}

/** Everything marked in one PDF, by page. */
@Serializable
data class Marks(val version: Int = 2, val pages: Map<Int, List<Stroke>> = emptyMap(), /** Deleted here, but still in the PDF until the next sync. */ val gone: Map<Int, List<Stroke>> = emptyMap(),
  /** Only while a PDF is being replaced: the checksum of the new one. See [MarkStore.replace]. */ val of: String = "") {
  val isEmpty get() = pages.isEmpty() && gone.isEmpty()

  /** Puts [after] in the place of [before] on a page, and keeps what came in from elsewhere meanwhile. */
  fun edit(page: Int, before: List<Stroke>, after: List<Stroke>): Marks {
    val here = pages[page].orEmpty()
    val next = if (here == before) after else {
      // The reader may still hold marks as they were before a sync named them
      val old = before.toSet()
      fun List<Stroke>.has(s: Stroke) = s in this || s.copy(id = "") in this
      here.filter { !before.has(it) || after.has(it) } + after.filter { it !in old && it !in here }
    }
    val names = next.mapNotNull { it.id.ifEmpty { null } }.toSet()
    val lost = (gone[page].orEmpty() + here.filter { it.id.isNotEmpty() }).filter { it.id !in names }.distinctBy { it.id }
    return copy(pages = pages.with(page, next), gone = gone.with(page, lost))
  }

  /** Gives every mark a name, so it is known again after its trip through a PDF. */
  fun named(): Marks = if (pages.values.all { l -> l.all { it.id.isNotEmpty() } }) this else copy(pages = pages.mapValues { (_, l) -> l.map { if (it.id.isEmpty()) it.copy(id = newId()) else it } })

  /** Takes in what [file] holds and this doesn't know yet. */
  fun adopt(file: PdfMarks.Content): Marks {
    var out = this
    for ((page, found) in file.own) {
      val mine = out.pages[page].orEmpty()
      val known = match(mine + out.gone[page].orEmpty(), found)
      val fresh = found.filterIndexed { i, _ -> known[i] == null }.map(::stroke)
      if (fresh.isNotEmpty()) out = out.copy(pages = out.pages.with(page, mine + fresh))
    }
    return out
  }

  /** What has to happen in a PDF for it to hold exactly these marks. */
  class Change(val remove: Map<Int, Set<Int>>, val add: Map<Int, List<PdfMark>>) { val isEmpty get() = remove.isEmpty() && add.isEmpty() }

  /** Compares with what [file] holds. Marks this doesn't know stay in the file; [adopt] takes them in first. */
  fun change(file: PdfMarks.Content): Change {
    val remove = HashMap<Int, Set<Int>>(); val add = HashMap<Int, List<PdfMark>>()
    for (page in pages.keys + gone.keys) {
      val mine = pages[page].orEmpty(); val found = file.all(page)
      val known = match(mine + gone[page].orEmpty(), found)
      val out = HashSet<Int>(); val there = HashSet<Int>()
      found.forEachIndexed { i, m ->
        val k = known[i] ?: return@forEachIndexed
        if (k < mine.size && same(mine[k], m)) there += k else out += m.at
      }
      // Other programs may keep several lines in one annotation; it goes as a whole, so the others are written again
      found.forEachIndexed { i, m -> if (m.at.any { it in out }) known[i]?.let { there -= it } }
      val fresh = mine.filterIndexed { k, _ -> k !in there }.map { it.pdf() }
      if (out.isNotEmpty()) remove[page] = out
      if (fresh.isNotEmpty()) add[page] = fresh
    }
    return Change(remove, add)
  }

  /**
   * Joins these marks with those of a PDF that another device sent. [base] is
   * what both devices had before: a mark in it that one side no longer has was
   * deleted there. Without it nothing counts as deleted. A mark whose note was
   * changed on one side while the other deleted it stays, so no words are lost.
   */
  fun join(base: Map<Int, List<Stroke>>, file: PdfMarks.Content): Marks {
    var out = this
    for (page in pages.keys + gone.keys + file.own.keys) {
      val mine = pages[page].orEmpty()
      val old = base[page].orEmpty().associateBy { it.id }
      // Deleted here: lately, or already taken out of the PDF before this sync
      val seen = (mine + gone[page].orEmpty()).map { it.id }.toSet()
      val lost = gone[page].orEmpty() + old.values.filter { it.id !in seen }
      val theirs = named(file, page, mine + lost + old.values).associateBy { it.id }
      val kept = mine.mapNotNull { m ->
        val b = old[m.id]; val t = theirs[m.id]
        when {
          // Drawn while the sync ran
          m.id.isEmpty() -> m
          t != null -> m.copy(note = note(b?.note, m.note, t.note), color = if (near(m.rgb, t.rgb) || b != null && near(b.rgb, t.rgb)) m.color else t.color)
          b == null || m.note.isNotBlank() && m.note.trim() != b.note.trim() -> m
          else -> null
        }
      }
      val back = lost.filter { l -> val b = old[l.id]; val t = theirs[l.id]; b != null && t != null && t.note.isNotBlank() && t.note.trim() != b.note.trim() }.map { it.id }.toSet()
      val here = mine.map { it.id }.toSet(); val dead = lost.map { it.id }.toSet() - back
      out = out.copy(pages = out.pages.with(page, kept + theirs.values.filter { it.id !in here && it.id !in dead }), gone = out.gone.with(page, lost.filter { it.id in dead && it.id in theirs }))
    }
    return out
  }

  companion object {
    /** The names of the app's marker and pen colours. */
    val colors = mapOf("green" to 0x3FA37C, "blue" to 0x3B82D6, "pink" to 0xE0608A, "purple" to 0x8E62D0, "yellow" to 0xF2C200)
    const val BLACK = 0x14201B

    fun newId() = UUID.randomUUID().toString().uppercase()
    fun hex(rgb: Int) = String.format(java.util.Locale.ROOT, "#%06X", rgb)
    fun stroke(m: PdfMark) = Stroke(m.kind, hex(m.color), m.width, m.points, "", m.note, m.id.ifEmpty { placeId(m) })
    /** A line that came without a name gets the same one whenever its file is read. */
    private fun placeId(m: PdfMark) = UUID.nameUUIDFromBytes("${m.kind} ${m.color} ${m.points}".toByteArray()).toString().uppercase()
    private fun <T> Map<Int, List<T>>.with(page: Int, list: List<T>) = if (list.isEmpty()) this - page else this + (page to list)

    /** Sprig's own marks first, then the rest: one of ours may have lost its keys in another app. */
    private fun PdfMarks.Content.all(page: Int) = own[page].orEmpty() + others[page].orEmpty()

    private fun near(a: Int, b: Int) = listOf(16, 8, 0).all { abs((a shr it and 255) - (b shr it and 255)) <= 3 }
    private fun same(s: Stroke, m: PdfMark) = !s.isText || near(s.rgb, m.color) && s.note.trim() == m.note.trim()

    private fun note(old: String?, mine: String, theirs: String): String {
      val a = mine.trim(); val b = theirs.trim()
      return when { a == b || b == old?.trim() -> mine; a == old?.trim() || a.isEmpty() -> b; b.isEmpty() || b in a -> mine; a in b -> b; else -> "$a\n\n$b" }
    }

    /** Sprig's marks on a page of a file, under the names they have in [known]. */
    fun named(file: PdfMarks.Content, page: Int, known: List<Stroke>): List<Stroke> {
      val names = known.filter { it.id.isNotEmpty() }.distinctBy { it.id }
      val found = file.all(page); val own = file.own[page].orEmpty().size
      return match(names, found).mapIndexedNotNull { i, k -> if (k != null) stroke(found[i]).copy(id = names[k].id) else if (i < own) stroke(found[i]) else null }
    }

    /**
     * For each mark found in a file, the place of the one in [known] it is.
     * By name first; the iOS app draws a page's lines anew when one of them
     * changes and drops the names, so the rest go by kind and place.
     */
    fun match(known: List<Stroke>, found: List<PdfMark>): List<Int?> {
      val names = HashMap<String, Int>()
      known.forEachIndexed { i, s -> if (s.id.isNotEmpty()) names.putIfAbsent(s.id, i) }
      val out = arrayOfNulls<Int>(found.size); val used = HashSet<Int>()
      found.forEachIndexed { i, m -> names[m.id]?.let { if (used.add(it)) out[i] = it } }
      if (found.indices.none { out[it] == null && found[it].id.isEmpty() }) return out.toList()
      val boxes = known.map { box(it.points, it.isText) }
      val pairs = ArrayList<Triple<Float, Int, Int>>()
      found.forEachIndexed { i, m ->
        if (out[i] != null || m.id.isNotEmpty()) return@forEachIndexed
        val b = box(m.points, m.isText)
        known.forEachIndexed { k, s -> if (k !in used && s.kind == m.kind) { val far = b.indices.maxOf { abs(b[it] - boxes[k][it]) }; if (far < if (m.isText) 0.004f else 0.012f) pairs += Triple(far, i, k) } }
      }
      for ((_, i, k) in pairs.sortedBy { it.first }) if (out[i] == null && used.add(k)) out[i] = k
      return out.toList()
    }

    /** Where a mark is; for a line also where it starts and ends. */
    private fun box(p: List<Float>, text: Boolean): FloatArray {
      val x = p.filterIndexed { i, _ -> i % 2 == 0 }; val y = p.filterIndexed { i, _ -> i % 2 == 1 }
      if (y.isEmpty()) return FloatArray(if (text) 4 else 8) { -9f }
      val edges = floatArrayOf(x.min(), y.min(), x.max(), y.max())
      return if (text) edges else edges + floatArrayOf(x.first(), y.first(), x[y.size - 1], y.last())
    }
  }
}

/**
 * The marks of all PDFs, each in a small file next to its PDF. Changes count at
 * once and are written by [write]; what storage has no room for stays here
 * until it works. Safe from every thread.
 */
class MarkStore(val files: FileStore) {
  private class Entry(val marks: Marks, val dirty: Boolean, val stamp: Pair<Long, Long>)

  private val entries = HashMap<String, Entry>()
  /** PDFs that are being replaced right now. */
  private val moving = HashSet<String>()
  private val writing = Any()

  /** Told the PDF's name when a sync changed the PDF or its marks. */
  @Volatile var changed: (String) -> Unit = {}

  fun pdf(name: String) = File(files.library, name)
  private fun file(name: String) = File(files.library, "$name.ink")
  private fun next(name: String) = File(files.library, "$name.ink.next")
  private fun stamp(name: String) = file(name).let { it.lastModified() to it.length() }

  fun get(name: String): Marks = synchronized(entries) {
    if (name !in moving && next(name).isFile) settle(name, false)
    val now = stamp(name)
    entries[name]?.let { if (it.dirty || it.stamp == now) return it.marks }
    val marks = if (!file(name).isFile) Marks() else try { read(file(name)).copy(of = "") } catch (_: Exception) { runCatching { file(name).copyTo(File(files.library, "$name.ink.damaged"), true) }; Marks() }
    entries[name] = Entry(marks, false, now)
    marks
  }

  private fun read(f: File) = SprigJson.standard.decodeFromString(Marks.serializer(), f.readText())

  /** Changes the marks in memory; [write] follows. */
  fun update(name: String, change: (Marks) -> Marks): Marks = synchronized(entries) {
    val old = get(name)
    val new = change(old)
    if (new != old) entries[name] = Entry(new, true, 0L to 0L)
    new
  }

  /** Writes the newest state. Throws when there is no room; it then stays in memory. */
  fun write(name: String) { synchronized(writing) {
    val now = synchronized(entries) { entries[name]?.takeIf { it.dirty } } ?: return
    if (!pdf(name).isFile) { synchronized(entries) { entries.remove(name) }; return }
    if (now.marks.isEmpty) { if (file(name).exists() && !file(name).delete()) throw IOException("Could not delete the marks") } else save(file(name), now.marks)
    synchronized(entries) { if (entries[name] === now) entries[name] = Entry(now.marks, false, stamp(name)) }
  } }

  private fun save(to: File, marks: Marks) = FileStore.write(to, SprigJson.standard.encodeToString(Marks.serializer(), marks).byteInputStream())

  /** PDFs whose marks are not written yet. */
  val waiting: List<String> get() = synchronized(entries) { entries.filter { it.value.dirty }.keys.toList() }

  /**
   * Puts [temp] in the PDF's place, together with the marks that go with it.
   * Those wait beside it under the new file's checksum: wherever Sprig is
   * stopped, the next look finds out which PDF is there and what belongs to it.
   */
  fun replace(name: String, temp: File, sha: String, join: (Marks) -> Marks): Marks = synchronized(writing) {
    synchronized(entries) { get(name); moving += name }
    try {
      var done: Marks? = null
      while (done == null) {
        val before = get(name)
        val after = join(before)
        save(next(name), after.copy(of = sha))
        synchronized(entries) {
          // Something was drawn in this very moment: once more with it
          if (get(name) == before) {
            if (!temp.renameTo(pdf(name))) { next(name).delete(); throw IOException("Could not move into place") }
            entries.remove(name)
            settle(name, true)
            done = after
          }
        }
      }
      files.covers?.let { File(it, "$name.webp").delete() }
      done
    } finally { synchronized(entries) { moving -= name } }
  }.also { changed(name) }

  /** Finishes a replacement, or drops it when the PDF is still the old one. */
  private fun settle(name: String, sure: Boolean) {
    val next = next(name)
    val marks = runCatching { read(next) }.getOrNull()
    if (marks == null || !sure && runCatching { FileStore.sha256(pdf(name)) }.getOrNull() != marks.of) next.delete()
    else if (marks.isEmpty) { file(name).delete(); next.delete() }
    else if (!next.renameTo(file(name))) throw IOException("Could not move the marks into place")
  }
}
