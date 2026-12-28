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
import com.mousewerk.sprig.data.Stroke
import com.mousewerk.sprig.domain.PageCrop
import com.mousewerk.sprig.domain.PageFlow
import com.mousewerk.sprig.domain.PdfMarks
import com.mousewerk.sprig.domain.PdfNotes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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

  /** The reader draws the marks in the file itself, so Android must not draw them as well. */
  @Volatile var plain = false

  /** Highlights and notes in the file are left out by Android unless asked for, which works since version 15. */
  private fun draw(p: PdfRenderer.Page, b: Bitmap, m: Matrix) {
    if (Build.VERSION.SDK_INT >= 35) try {
      val flags = RenderParams.FLAG_RENDER_TEXT_ANNOTATIONS or if (plain) 0 else RenderParams.FLAG_RENDER_HIGHLIGHT_ANNOTATIONS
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

  private val scans = HashMap<Int, PageCrop.Scan>()

  /** What a page holds, without its marks. */
  private suspend fun scan(index: Int): PageCrop.Scan = page(index) { p -> scans.getOrPut(index) { look(p, emptyList()) } } ?: PageCrop.Scan(emptyList(), 1.0)

  private fun look(p: PdfRenderer.Page, hiding: List<PageFlow.Rect>): PageCrop.Scan {
    val w = PageCrop.SAMPLE_WIDTH; val h = (w.toLong() * p.height / p.width).toInt().coerceIn(1, 1200)
    val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    b.eraseColor(Color.WHITE)
    val m = Matrix().apply { setScale(w.toFloat() / p.width, h.toFloat() / p.height) }
    if (Build.VERSION.SDK_INT >= 35) p.render(b, null, m, RenderParams.Builder(RenderParams.RENDER_MODE_FOR_DISPLAY).setRenderFlags(0).build()) else p.render(b, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
    val px = IntArray(w * h)
    b.getPixels(px, 0, w, 0, 0, w, h)
    b.recycle()
    for (r in hiding) for (y in maxOf(0, (r.top * h).toInt() - 1) until minOf(h, (r.bottom * h).toInt() + 2)) for (x in maxOf(0, (r.left * w).toInt() - 1) until minOf(w, (r.right * w).toInt() + 2)) px[y * w + x] = px[0]
    return PageCrop.scan(px, w, h)
  }

  /** The visible part of each page without its margins. A few pages are enough to begin with; [all] looks at every one, for those that need more room. */
  suspend fun margins(all: Boolean): Map<Int, PageCrop.Box> {
    val out = HashMap<Int, PageCrop.Box>()
    // Left and right pages often have different margins, and pages of another shape always
    for (side in 0..1) {
      val mine = (side until pages step 2).toList()
      val first = PageCrop.samplePages(mine)
      val seen = (if (all) mine else first).associateWith { scan(it) }
      val shapes = mine.groupBy { p -> seen[p]?.let { (it.aspect * 50).toInt() } }
      val groups = shapes.filterKeys { it != null }.mapValues { (_, l) -> PageCrop.Group(PageCrop.samplePages(l.filter { it in seen }).map { seen.getValue(it) }) }
      val usual = shapes.filterKeys { it != null }.maxByOrNull { it.value.size }?.key
      for ((shape, l) in shapes) { val g = groups[shape ?: usual] ?: continue; for (p in l) (seen[p]?.let(g::box) ?: if (p in seen) null else g.box)?.let { out[p] = it } }
    }
    return out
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

  /** [more]: what else is selected, where the text flows over several pages. */
  class Selection(val text: String, val rects: List<PageRect>, val more: List<Pair<Int, Selection>> = emptyList()) {
    val all: String get() = (listOf(text) + more.map { it.second.text }).joinToString("\n")
  }

  /** The characters [from] until [to] of a page's text. */
  @RequiresApi(35)
  suspend fun select(index: Int, from: Int, to: Int): Selection? = page(index) { p ->
    p.selectContent(SelectionBoundary(from), SelectionBoundary(to))?.selectedTextContents?.let { list ->
      Selection(list.joinToString("\n") { it.text }.trim(), list.flatMap { t -> t.bounds.map { PageRect(it.left / p.width, it.top / p.width, it.right / p.width, it.bottom / p.width) } })
    }?.takeIf { it.text.isNotEmpty() }
  }

  /** The lines of a page's text with their places. */
  @RequiresApi(35)
  suspend fun lines(index: Int): List<PageFlow.Line> = page(index) { FlowText.lines(it) }.orEmpty()

  /** What a page holds besides the text at [hiding]. */
  suspend fun picture(index: Int, hiding: List<PageFlow.Rect>): PageCrop.Scan = page(index) { look(it, hiding) } ?: PageCrop.Scan(emptyList(), 1.0)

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
  fun forget(name: String) { memory.remove(name) }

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

/** What is marked in the open PDF, with undo. Every change counts at once and is written by the app, not the screen: closing the document or leaving Sprig during a save loses nothing. */
class Ink(private val app: AppModel, private val name: String) {
  var pages by mutableStateOf<Map<Int, List<Stroke>>>(emptyMap()); private set
  private var undo by mutableStateOf<List<Pair<Int, List<Stroke>>>>(emptyList())
  private var redo by mutableStateOf<List<Pair<Int, List<Stroke>>>>(emptyList())
  val canUndo get() = undo.isNotEmpty()
  val canRedo get() = redo.isNotEmpty()

  /** Reads the marks, and takes in those that came inside the PDF. Not for the main thread. */
  fun load(file: PdfMarks.Content?) {
    pages = if (file == null) app.marks.get(name).pages else app.marks.update(name) { it.adopt(file) }.pages
    save(app, name)
  }

  /** A sync changed the marks. */
  suspend fun reload() {
    val now = withContext(Dispatchers.IO) { app.marks.get(name).pages }
    if (now != pages) { pages = now; undo = emptyList(); redo = emptyList() }
  }

  fun of(page: Int): List<Stroke> = pages[page].orEmpty()

  /** The marks for the list: marked text from top to bottom, then a page's drawings as one. */
  fun notes(): List<PdfNotes.Item> = pages.toSortedMap().flatMap { (page, list) ->
    val texts = list.withIndex().filter { it.value.isText }.sortedWith(compareBy({ (it.value.points.getOrElse(1) { 0f } * 100).toInt() }, { it.value.points.getOrElse(0) { 0f } })).map { (i, s) -> PdfNotes.Item(page, i, s.text, s.note, s.color) }
    val lines = list.filter { !it.isText }
    if (lines.isEmpty()) texts else texts + PdfNotes.Item(page, -1, "", "", lines.first().color, lines.size)
  }
  fun setNote(i: PdfNotes.Item, note: String) = change(i.page, of(i.page).mapIndexed { n, s -> if (n == i.index) s.copy(note = note) else s })
  fun delete(i: PdfNotes.Item) = change(i.page, if (i.isText) of(i.page).filterIndexed { n, _ -> n != i.index } else of(i.page).filter { it.isText })

  /** The words under marks that came from another device, which only sends their place. */
  fun setTexts(page: Int, texts: Map<String, String>) {
    pages = app.marks.update(name) { m -> m.copy(pages = m.pages.mapValues { (p, l) -> if (p != page) l else l.map { s -> texts[s.id]?.takeIf { s.text.isEmpty() }?.let { s.copy(text = it) } ?: s } }) }.pages
    save(app, name)
  }

  fun change(page: Int, strokes: List<Stroke>) { undo = (undo + (page to of(page))).takeLast(60); redo = emptyList(); put(page, strokes) }
  /** Goes on with the change that was just made (rubbing over several lines is one step). */
  fun replace(page: Int, strokes: List<Stroke>) = put(page, strokes)
  fun undo(): Int? { val (page, old) = undo.lastOrNull() ?: return null; undo = undo.dropLast(1); redo = redo + (page to of(page)); put(page, old); return page }
  fun redo(): Int? { val (page, new) = redo.lastOrNull() ?: return null; redo = redo.dropLast(1); undo = undo + (page to of(page)); put(page, new); return page }

  private fun put(page: Int, strokes: List<Stroke>) {
    pages = app.marks.update(name) { it.edit(page, of(page), strokes) }.pages
    save(app, name)
  }

  companion object {
    private const val PLACE = "marks"

    private fun save(app: AppModel, name: String) {
      app.scope.launch(Dispatchers.IO) {
        val good = try { app.marks.write(name); true } catch (_: Exception) { false }
        withContext(Dispatchers.Main) { if (!good) app.saveFailed(PLACE) else if (app.marks.waiting.isEmpty()) app.saved(PLACE) }
      }
    }

    /** Tries again to write what is still waiting. */
    fun saveAgain(app: AppModel) { val all = app.marks.waiting; all.forEach { save(app, it) }; if (all.isEmpty()) app.saved(PLACE) }
  }
}
