package com.mousewerk.sprig.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Point
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.RenderParams
import android.graphics.pdf.models.selection.SelectionBoundary
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mousewerk.sprig.data.FileStore
import com.mousewerk.sprig.data.SprigJson
import com.mousewerk.sprig.domain.PdfNotes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.min
import kotlin.math.sqrt

/** A rectangle in shares of the page's width (both ways). */
data class PageRect(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** An open PDF. Android's renderer allows one page at a time, so everything runs on one thread of its own. */
class PdfDoc private constructor(private val fd: ParcelFileDescriptor, private val renderer: PdfRenderer) {
  enum class Problem { MISSING, LOCKED, DAMAGED }
  class Failure(val problem: Problem) : Exception()

  private val worker = Executors.newSingleThreadExecutor()
  private val thread = worker.asCoroutineDispatcher()
  val pages = renderer.pageCount
  private val ratios = ConcurrentHashMap<Int, Float>()
  private val cache = object : LruCache<Pair<Int, Int>, Bitmap>(96 * 1024) { override fun sizeOf(key: Pair<Int, Int>, value: Bitmap) = value.allocationByteCount / 1024 }
  @Volatile private var closed = false

  /** Height by width; the first page's until the page itself was opened. */
  fun ratio(page: Int): Float = ratios[page] ?: ratios[0] ?: 1.414f
  fun known(page: Int) = ratios[page] != null

  private suspend fun <X> page(index: Int, work: (PdfRenderer.Page) -> X): X? = withContext(thread) {
    if (closed || index !in 0 until pages) null
    else runCatching { renderer.openPage(index).use { p -> ratios[index] = p.height.toFloat() / p.width; work(p) } }.getOrNull()
  }

  /** Highlights and notes other apps put into the file are left out by Android unless asked for, which works since version 15. */
  private fun draw(p: PdfRenderer.Page, b: Bitmap, m: Matrix) {
    if (Build.VERSION.SDK_INT >= 35) try {
      val flags = RenderParams.FLAG_RENDER_TEXT_ANNOTATIONS or RenderParams.FLAG_RENDER_HIGHLIGHT_ANNOTATIONS
      p.render(b, null, m, RenderParams.Builder(RenderParams.RENDER_MODE_FOR_DISPLAY).setRenderFlags(flags).build())
      return
    } catch (_: IllegalArgumentException) { }
    p.render(b, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
  }

  /** The picture at this size if it was made before. */
  fun ready(page: Int, width: Int): Bitmap? = cache.get(page to width)

  suspend fun measure(page: Int) { if (!known(page)) page(page) { } }

  suspend fun render(index: Int, width: Int): Bitmap? = ready(index, width) ?: page(index) { p ->
    val scale = min(1.0, sqrt(12_000_000.0 / (width.toDouble() * width * p.height / p.width)))
    val w = (width * scale).toInt().coerceAtLeast(1)
    val b = Bitmap.createBitmap(w, (w.toLong() * p.height / p.width).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    b.eraseColor(Color.WHITE)
    draw(p, b, Matrix().apply { setScale(b.width.toFloat() / p.width, b.height.toFloat() / p.height) })
    b.also { cache.put(index to width, it) }
  }

  /** A part of a page as its own sharp picture. */
  suspend fun crop(index: Int, r: PageRect): Bitmap? = page(index) { p ->
    val wide = (r.right - r.left).coerceAtLeast(0.01f)
    val scale = min(1400f / (wide * p.width), 6f)
    val w = (wide * p.width * scale).toInt().coerceIn(1, 1600)
    val h = ((r.bottom - r.top) * p.width * scale).toInt().coerceIn(1, 2400)
    val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    b.eraseColor(Color.WHITE)
    draw(p, b, Matrix().apply { setScale(scale, scale); postTranslate(-r.left * p.width * scale, -r.top * p.width * scale) })
    b
  }

  class Selection(val text: String, val rects: List<PageRect>)

  @RequiresApi(35)
  suspend fun select(index: Int, from: Pair<Float, Float>, to: Pair<Float, Float>): Selection? = page(index) { p ->
    fun at(v: Pair<Float, Float>) = SelectionBoundary(Point((v.first * p.width).toInt(), (v.second * p.width).toInt()))
    p.selectContent(at(from), at(to))?.selectedTextContents?.let { list ->
      Selection(list.joinToString("\n") { it.text }.trim(), list.flatMap { t -> t.bounds.map { PageRect(it.left / p.width, it.top / p.width, it.right / p.width, it.bottom / p.width) } })
    }?.takeIf { it.text.isNotEmpty() }
  }

  @RequiresApi(35)
  suspend fun find(index: Int, text: String): List<List<PageRect>> = page(index) { p ->
    p.searchText(text).map { m -> m.bounds.map { PageRect(it.left / p.width, it.top / p.width, it.right / p.width, it.bottom / p.width) } }
  }.orEmpty()

  @RequiresApi(35)
  suspend fun text(index: Int): String = page(index) { p -> p.textContents.joinToString("\n") { it.text } }.orEmpty()

  fun close() {
    if (closed) return
    closed = true
    worker.execute { runCatching { renderer.close() }; runCatching { fd.close() } }
    worker.shutdown()
  }

  companion object {
    /** Selecting, searching and reading text came to Android's PDF renderer with version 15. */
    val hasText = Build.VERSION.SDK_INT >= 35

    /** Opening with a password came with the same version. */
    val takesPassword get() = hasText

    suspend fun open(file: File, password: String? = null): PdfDoc = withContext(Dispatchers.IO) {
      if (!file.isFile) throw Failure(Problem.MISSING)
      val fd = try { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) } catch (_: Exception) { throw Failure(Problem.MISSING) }
      try { PdfDoc(fd, if (password != null && Build.VERSION.SDK_INT >= 35) PdfRenderer(fd, android.graphics.pdf.LoadParams.Builder().setPassword(password).build()) else PdfRenderer(fd)) } catch (e: Exception) { runCatching { fd.close() }; throw Failure(if (e is SecurityException) Problem.LOCKED else Problem.DAMAGED) }
    }.also { it.measure(0) }
  }
}

/** Small pictures of first pages for the library's lists. */
object Covers {
  private val lock = Mutex()
  private val memory = LruCache<String, Bitmap>(60)
  fun ready(file: File): Bitmap? = memory.get(file.name)
  fun clear() = memory.evictAll()

  suspend fun of(c: Context, file: File): Bitmap? = ready(file) ?: withContext(Dispatchers.IO) {
    val saved = File(c.cacheDir, "covers/${file.name}.webp")
    val b = lock.withLock {
      if (saved.isFile) BitmapFactory.decodeFile(saved.path)
      else runCatching { val d = PdfDoc.open(file); try { d.render(0, 240) } finally { d.close() } }.getOrNull()?.also { b ->
        runCatching { val out = java.io.ByteArrayOutputStream(); @Suppress("DEPRECATION") b.compress(Bitmap.CompressFormat.WEBP, 80, out); FileStore.write(saved, out.toByteArray().inputStream()) }
      }
    }
    b?.also { memory.put(file.name, it) }
  }
}

/** One pen line, marker line or a stretch of marked text; positions in shares of the page's width. */
@Serializable
data class Stroke(val kind: String, val color: String, val width: Float = 0f, val points: List<Float>, /** What was marked, and what was written about it. */ val text: String = "", val note: String = "")

@Serializable
private data class InkData(val version: Int = 1, val pages: Map<Int, List<Stroke>> = emptyMap())

/**
 * What was drawn on a PDF, in a small file next to it. Every change is
 * written at once and by the app, not the screen: closing the document or
 * leaving Sprig during a save loses nothing.
 */
class Ink(private val app: AppModel, name: String) {
  private val file = File(app.files.library, "$name.ink")
  var pages by mutableStateOf<Map<Int, List<Stroke>>>(emptyMap()); private set
  private var undo by mutableStateOf<List<Pair<Int, List<Stroke>>>>(emptyList())
  private var redo by mutableStateOf<List<Pair<Int, List<Stroke>>>>(emptyList())
  val canUndo get() = undo.isNotEmpty()
  val canRedo get() = redo.isNotEmpty()

  fun load() {
    // Marks storage had no space for are newer than the file
    waiting[file.path]?.let { pages = it; return }
    if (!file.isFile) return
    pages = runCatching { SprigJson.standard.decodeFromString(InkData.serializer(), file.readText()).pages }
      .getOrElse { runCatching { file.copyTo(File(file.path + ".damaged"), true) }; emptyMap() }
  }

  fun of(page: Int): List<Stroke> = pages[page].orEmpty()

  /** The marks for the list: marked text from top to bottom, then a page's drawings as one. */
  fun notes(): List<PdfNotes.Item> = pages.toSortedMap().flatMap { (page, list) ->
    val texts = list.withIndex().filter { it.value.kind == "rects" }.sortedWith(compareBy({ (it.value.points.getOrElse(1) { 0f } * 100).toInt() }, { it.value.points.getOrElse(0) { 0f } })).map { (i, s) -> PdfNotes.Item(page, i, s.text, s.note, s.color) }
    val lines = list.filter { it.kind != "rects" }
    if (lines.isEmpty()) texts else texts + PdfNotes.Item(page, -1, "", "", lines.first().color, lines.size)
  }
  fun setNote(i: PdfNotes.Item, note: String) = change(i.page, of(i.page).mapIndexed { n, s -> if (n == i.index) s.copy(note = note) else s })
  fun delete(i: PdfNotes.Item) = change(i.page, if (i.isText) of(i.page).filterIndexed { n, _ -> n != i.index } else of(i.page).filter { it.kind == "rects" })

  fun change(page: Int, strokes: List<Stroke>) { undo = (undo + (page to of(page))).takeLast(60); redo = emptyList(); put(page, strokes) }
  /** Goes on with the change that was just made (rubbing over several lines is one step). */
  fun replace(page: Int, strokes: List<Stroke>) = put(page, strokes)
  fun undo(): Int? { val (page, old) = undo.lastOrNull() ?: return null; undo = undo.dropLast(1); redo = redo + (page to of(page)); put(page, old); return page }
  fun redo(): Int? { val (page, new) = redo.lastOrNull() ?: return null; redo = redo.dropLast(1); undo = undo + (page to of(page)); put(page, new); return page }

  private fun put(page: Int, strokes: List<Stroke>) {
    pages = if (strokes.isEmpty()) pages - page else pages + (page to strokes)
    save(app, file, pages)
  }

  companion object {
    private const val PLACE = "marks"
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val numbers = ConcurrentHashMap<String, Int>()
    /** Marks that couldn't be written yet, by file. */
    private val waiting = ConcurrentHashMap<String, Map<Int, List<Stroke>>>()

    private fun save(app: AppModel, file: File, now: Map<Int, List<Stroke>>) {
      val mine = numbers.merge(file.path, 1, Int::plus)!!
      app.scope.launch(Dispatchers.IO) {
        val good = locks.getOrPut(file.path) { Mutex() }.withLock {
          if (numbers[file.path] != mine) return@launch // A newer state is already waiting
          try {
            if (now.isEmpty()) file.delete() else FileStore.write(file, SprigJson.standard.encodeToString(InkData.serializer(), InkData(1, now)).byteInputStream())
            waiting.remove(file.path); true
          } catch (_: Exception) { waiting[file.path] = now; false }
        }
        withContext(Dispatchers.Main) { if (!good) app.saveFailed(PLACE) else if (waiting.isEmpty()) app.saved(PLACE) }
      }
    }

    /** Tries again to write what is still waiting; marks on a PDF that is gone go too. */
    fun saveAgain(app: AppModel) {
      for ((path, pages) in waiting) if (File(path.removeSuffix(".ink")).isFile) save(app, File(path), pages) else waiting.remove(path)
      if (waiting.isEmpty()) app.saved(PLACE)
    }

    /** The marks on a PDF, as they are now. Not for the main thread. */
    fun marks(pdf: File): Map<Int, List<Stroke>> {
      val file = File(pdf.path + ".ink")
      return waiting[file.path] ?: if (!file.isFile) emptyMap() else runCatching { SprigJson.standard.decodeFromString(InkData.serializer(), file.readText()).pages }.getOrDefault(emptyMap())
    }
  }
}
