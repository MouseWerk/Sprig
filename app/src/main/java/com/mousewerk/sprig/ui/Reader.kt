package com.mousewerk.sprig.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.StickyNote2
import androidx.compose.material.icons.automirrored.rounded.Toc
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke as Line2
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.app.*
import com.mousewerk.sprig.data.Marks
import com.mousewerk.sprig.data.Stroke
import com.mousewerk.sprig.data.Document
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.domain.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import kotlin.math.hypot
import kotlin.math.roundToInt

const val READER_SCROLL = "pref.readerScroll"
const val READER_SOURCE = "pref.readerCardSource"
const val READER_COLOR = "pref.readerHighlight"
const val READER_CHAPTER = "pref.readerChapterProgress"
const val READER_SPREAD = "pref.readerSpread"
const val READER_COVER = "pref.readerCover"
/** Per document, by its file: whether the margins are cut away. */
const val READER_CROP = "readerCrop."
/** Per document, by its file: whether it opens as flowing text. */
const val READER_FLOW = "readerFlow."
const val READER_SPEED = "pref.readerSpeechRate"
private const val READER_DECK = "pref.readerCardDeck"

/** Marker and pen colours, the same names as on iOS. */
val inkColors = listOf("green" to Color(0xFF3FA37C), "blue" to Color(0xFF3B82D6), "pink" to Color(0xFFE0608A), "purple" to Color(0xFF8E62D0), "yellow" to Color(0xFFF2C200))
private val black = Color(0xFF14201B)
/** One of the names above, or "#RRGGBB" for lines other apps drew. */
fun inkColor(name: String) = if (name.startsWith("#")) Color(0xFF000000 or name.drop(1).toLong(16)) else inkColors.firstOrNull { it.first == name }?.second ?: black
/** The marker colour that looks most like a mark's, also of marks other apps made. */
private fun near(name: String): String {
  if (inkColors.any { it.first == name }) return name
  fun hue(c: Color) = FloatArray(3).also { android.graphics.Color.colorToHSV(android.graphics.Color.rgb((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt()), it) }[0]
  val own = hue(inkColor(name))
  return inkColors.minBy { (_, c) -> kotlin.math.abs(hue(c) - own).let { minOf(it, 360 - it) } }.first
}
/** Black ink, also the pure black of the iOS app. */
private fun dark(c: Color) = c.red + c.green + c.blue < 0.4f
private fun colorKey(name: String) = "readerColor" + name.replaceFirstChar { it.uppercase() }

enum class Tool { PEN, MARKER, ERASER, COVER }

private val speeds = listOf("slow" to 0.8f, "normal" to 1f, "fast" to 1.25f, "faster" to 1.5f)
private fun speedKey(id: String) = when (id) { "slow" -> "readerRateSlow"; "fast" -> "readerRateFast"; "faster" -> "readerRateFaster"; else -> "readerRateNormal" }

/** Everything the open document knows while it is on screen. */
@Stable
class ReaderState(val app: AppModel, val id: String, val doc: PdfDoc, val ink: Ink, /** Marks other apps left in the file. */ val printed: Map<Int, List<Stroke>>, val scope: CoroutineScope, start: Int) {
  var page by mutableIntStateOf(start)
  /** A page to jump to; the view goes there and clears it. */
  var goTo by mutableStateOf<Int?>(null)
  var chrome by mutableStateOf(true)
  var zoom by mutableFloatStateOf(1f)
  var x by mutableFloatStateOf(0f)

  /** The part of each page that shows while the margins are cut away. */
  var boxes by mutableStateOf<Map<Int, PageCrop.Box>>(emptyMap()); private set
  var cropped by mutableStateOf(false); private set
  private var cropJob: Job? = null
  fun box(page: Int) = boxes[page] ?: PageCrop.Box.FULL
  /** Height by width of what shows of a page. */
  fun ratio(page: Int): Float = box(page).let { doc.ratio(page) * (it.height / it.width).toFloat() }

  /** Cuts the margins away, first after a look at a few pages, then with more room for those that need it. */
  suspend fun crop(): Boolean {
    val quick = doc.margins(false)
    if (quick.isEmpty()) return false
    boxes = quick; cropped = true
    cropJob = scope.launch { val all = doc.margins(true); if (cropped && all.isNotEmpty() && all != boxes) boxes = all }
    return true
  }
  fun setCrop(on: Boolean) {
    document?.let { app.prefs.set(READER_CROP + it.fileName, on.toString()) }
    cropJob?.cancel(); zoom = 1f; x = 0f
    if (on) cropJob = scope.launch { if (!crop()) app.toast(L("readerCropNothing")) } else { cropped = false; boxes = emptyMap() }
  }

  /** Text instead of pages, once it is known that there is some. */
  var flow by mutableStateOf<FlowText?>(null); private set
  @android.annotation.SuppressLint("NewApi")
  fun setFlow(on: Boolean) {
    val key = document?.let { READER_FLOW + it.fileName }
    picked = null; zoom = 1f; x = 0f
    if (!on) { flow = null; goTo = page; key?.let { app.prefs.set(it, "false") }; return }
    if (flow != null || !PdfDoc.hasText) return
    scope.launch {
      val f = text
      if (f == null || !f.hasText()) { app.toast(L("flowNoText")); return@launch }
      tool = null; area = false; goTo = page; flow = f
      key?.let { app.prefs.set(it, "true") }
    }
  }

  /** Words selected in the flowing text, at their places on the pages. */
  @android.annotation.SuppressLint("NewApi")
  suspend fun pick(places: List<PageFlow.Place>) {
    val parts = places.groupBy { it.page }.mapNotNull { (p, l) ->
      val found = l.mapNotNull { doc.select(p, it.line.start + it.from, it.line.start + it.to) }
      if (found.isEmpty()) null else p to PdfDoc.Selection(found.joinToString("\n") { it.text }, found.flatMap { it.rects })
    }
    val (page, first) = parts.firstOrNull() ?: return
    picked = page to PdfDoc.Selection(first.text, first.rects, parts.drop(1))
  }

  // Covers

  val covers: List<PageCover> get() = document?.covers.orEmpty()
  /** Those that are looked under; closing the document covers them again. */
  var lifted by mutableStateOf<Set<PageCover>>(emptySet())
  /** Turning covers into cards. */
  var coverCards by mutableStateOf(false)
  fun setCovers(new: List<PageCover>) { document?.let { app.store.save(it.copy(covers = PageCover.sorted(new))) }; lifted = lifted intersect new.toSet() }
  /** Looks under the cover at a place, or puts it back. */
  fun lift(page: Int, x: Double, y: Double): Boolean {
    val c = PageCover.at(covers, page, x, y) ?: return false
    app.haptics.play(Haptics.Event.SELECT)
    lifted = if (c in lifted) lifted - c else lifted + c
    return true
  }
  /** [r] measures both ways by the page's width, as marks do. */
  fun cover(page: Int, r: PageRect) {
    val h = doc.ratio(page)
    setCovers(covers + PageCover(page, PagePlace.numbers(PageFlow.Rect(r.left.toDouble(), r.top.toDouble() / h, r.right.toDouble(), r.bottom.toDouble() / h))))
    app.haptics.play(Haptics.Event.SELECT)
  }

  var tool by mutableStateOf<Tool?>(null)
  var color by mutableStateOf(app.prefs.string(READER_COLOR).ifEmpty { "green" })
  /** Dragging a frame around the part that becomes a card. */
  var area by mutableStateOf(false)

  var picked by mutableStateOf<Pair<Int, PdfDoc.Selection>?>(null)
  var card by mutableStateOf<CardSeed?>(null)

  var searching by mutableStateOf(false)
  var hits by mutableStateOf<List<Pair<Int, List<PageRect>>>>(emptyList())
  var hit by mutableIntStateOf(-1)
  var reading by mutableStateOf(false)
  private var readJob: Job? = null

  var outline by mutableStateOf<List<OutlineEntry>?>(null)
  /** The mark whose note is being written. */
  var noting by mutableStateOf<PdfNotes.Item?>(null)

  class CardSeed(val page: Int, val question: String, val image: String?, val answer: String = "", val place: PagePlace? = null)

  /** Parts of a page as a card keeps them: the page's marks measure both ways by its width. */
  fun place(page: Int, rects: List<PageRect>) = doc.ratio(page).let { h -> PagePlace.of(id, page, rects.map { PageFlow.Rect(it.left.toDouble(), it.top.toDouble() / h, it.right.toDouble(), it.bottom.toDouble() / h) }) }
  fun place(n: PdfNotes.Item) = place(n.page, ink.of(n.page).getOrNull(n.index)?.points?.chunked(4)?.filter { it.size == 4 }?.map { (l, t, r, b) -> PageRect(l, t, r, b) }.orEmpty())

  val document: Document? get() = app.store.document(id)

  /** Where a jump came from and where it landed; gone after reading on a few pages from there. */
  var back by mutableStateOf<Pair<Int, Int>?>(null)

  fun jump(to: Int) { goTo = to.coerceIn(0, doc.pages - 1) }
  /** A jump far enough to want the way back. */
  fun leap(to: Int) { val from = page; jump(to); back = if (kotlin.math.abs(to - from) > 1) from to to else null }

  /** Keeps the place; other changes to the document (name, bookmarks) stay untouched. */
  fun savePlace() { document?.let { if (it.page != page || it.totalPages != doc.pages || it.lastReadAt == null) app.store.save(it.copy(page = page, totalPages = doc.pages, lastReadAt = Instant.now())); app.store.noteReading(page, it.id) } }

  fun toggleBookmark() {
    val d = document ?: return
    val on = page in d.bookmarks
    app.haptics.play(Haptics.Event.SELECT)
    app.store.save(d.copy(bookmarks = if (on) d.bookmarks - page else (d.bookmarks + page).sorted()))
    app.toast(L(if (on) "readerBookmarkRemoved" else "readerBookmarkAdded"))
  }

  fun mark(page: Int, s: PdfDoc.Selection, note: Boolean = false) {
    for ((p, more) in s.more) mark(p, more)
    val text = PdfNotes.clean(s.text)
    ink.change(page, ink.of(page) + Stroke("rects", if (color == "black") "green" else color, 0f, s.rects.flatMap { listOf(it.left, it.top, it.right, it.bottom) }, text))
    if (note) noting = PdfNotes.Item(page, ink.of(page).lastIndex, text, "", color)
    app.store.bump { it.copy(highlights = it.highlights + 1) }
    app.haptics.play(Haptics.Event.SELECT)
    picked = null
  }

  /** Marks from another device come without their words. */
  suspend fun readMarkedText() {
    if (!PdfDoc.hasText) return
    for ((page, list) in ink.pages) {
      val found = HashMap<String, String>()
      for (m in list) if (m.isText && m.text.isEmpty() && m.id.isNotEmpty()) {
        val lines = m.points.chunked(4).filter { it.size == 4 }.map { (l, t, r, b) -> val y = (t + b) / 2; doc.select(page, l + 0.002f to y, r - 0.002f to y)?.text.orEmpty() }
        PdfNotes.clean(lines.joinToString("\n")).ifEmpty { null }?.let { found[m.id] = it }
      }
      if (found.isNotEmpty()) ink.setTexts(page, found)
    }
  }

  fun cut(page: Int, r: PageRect) {
    area = false
    scope.launch {
      val b = doc.crop(page, r) ?: return@launch
      val name = withContext(Dispatchers.IO) { val out = ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, 88, out); runCatching { app.files.addImage(out.toByteArray(), "area.jpg") }.getOrNull() }
      if (name == null) app.notice = L("error") else card = CardSeed(page, "", name, place = place(page, listOf(r)))
    }
  }

  /** One picture card per cover, or null if a picture can't be kept; then none is. */
  suspend fun cardsOfCovers(covers: List<PageCover>): List<CardPair>? {
    val written = ArrayList<String>()
    try {
      return covers.map { c ->
        val area = c.area!!; val b = box(c.page); val h = doc.ratio(c.page)
        val f = PageCover.frame(area, PageFlow.Rect(b.left, b.top, b.left + b.width, b.top + b.height))
        val picture = doc.crop(c.page, PageRect(f.left.toFloat(), f.top.toFloat() * h, f.right.toFloat(), f.bottom.toFloat() * h)) ?: throw java.io.IOException()
        // What else is covered in the picture stays covered
        val fields = covers.filter { it.page == c.page }.mapNotNull { o -> o.area?.takeIf { it.top < f.bottom && it.bottom > f.top }?.let { r ->
          fun x(v: Double): Float = ((v - f.left) / f.width).toFloat()
          fun y(v: Double): Float = ((v - f.top) / f.height).toFloat()
          o to ImageOcclusion.Box(ImageOcclusion.area(x(r.left), y(r.top), x(r.right), y(r.bottom)))
        } }
        withContext(Dispatchers.IO) {
          val out = ByteArrayOutputStream(); picture.compress(Bitmap.CompressFormat.JPEG, 88, out)
          val name = app.files.addImage(out.toByteArray(), "page.jpg").also { written += it }
          val mask = app.files.addImage(ImageOcclusion.svg(fields.first { it.first == c }.second, fields.map { it.second }, true, picture.width, picture.height).toByteArray(), "mask.svg").also { written += it }
          ImageOcclusion.card("", "", name, mask).copy(place = PagePlace(id, c.page, c.rect))
        }
      }
    } catch (e: java.io.IOException) { withContext(Dispatchers.IO) { written.forEach { File(app.files.images, it).delete() } }; return null }
  }

  /** The document's text with its layout. */
  @get:android.annotation.SuppressLint("NewApi")
  val text: FlowText? by lazy { if (PdfDoc.hasText) FlowText(doc) else null }

  // One column at a time

  /** The column that fills the width after a double tap, and the zoom that does it. */
  class Focus(val page: Int, val areas: List<PageFlow.Rect>, val at: Int, val zoom: Float) { val area get() = areas[at] }
  var focus: Focus? = null
  /** What a double tap at a place of the page zooms to: its column if that gains something, else null. [full] is the page's width at zoom 1. */
  @android.annotation.SuppressLint("NewApi")
  suspend fun column(page: Int, x: Double, y: Double, wide: Float, full: Float): Focus? {
    val areas = text?.areas(page) ?: return null
    val at = PageFlow.area(x, y, areas) ?: return null
    val to = 0.94f * wide / (areas[at].width.toFloat() / box(page).width.toFloat() * full)
    return if (to > 1.15f) Focus(page, areas, at, to.coerceAtMost(4f)) else null
  }
  @android.annotation.SuppressLint("NewApi")
  suspend fun nextFocus(f: Focus, by: Int): Focus? {
    if (f.at + by in f.areas.indices) return Focus(f.page, f.areas, f.at + by, f.zoom)
    val page = f.page + by
    if (page !in 0 until doc.pages) return null
    val areas = text?.areas(page).orEmpty()
    return if (areas.isEmpty()) null else Focus(page, areas, if (by > 0) 0 else areas.lastIndex, f.zoom)
  }

  // Reading along

  /** The sentence that is being read: its page, its block and the characters there. */
  class ReadingMark(val page: Int, val block: PageFlow.Block, val from: Int, val to: Int, val rects: List<Pair<Int, PageRect>>)
  var mark by mutableStateOf<ReadingMark?>(null); private set
  /** The view goes along with the voice until the reader scrolls away. */
  var following by mutableStateOf(true)

  fun readAloud(from: Int = page, sentence: Int = 0) {
    val source = text ?: return
    readJob?.cancel(); app.voice.stop()
    if (!reading) app.store.bump { it.copy(readAlouds = it.readAlouds + 1) }
    reading = true; following = true
    readJob = scope.launch {
      var at = from
      var first = sentence
      var silent = 0
      pages@ while (at < doc.pages) {
        @android.annotation.SuppressLint("NewApi")
        val script = SpokenPage(source.blocks(at))
        if (script.sentences.isEmpty()) { if (++silent > 3) break; at++; continue }
        silent = 0
        if (at != page && following) jump(at)
        val language = LanguageGuess.of(listOf(script.blocks.joinToString("\n") { it.text }))
        for (n in first until script.sentences.size) {
          val one = script.sentences[n]; val block = script.blocks[one.block]
          mark = ReadingMark(at, block, one.from, one.to, PageFlow.places(block, one.from, one.to).map { p ->
            val r = p.line.rect; val k = r.width / p.line.text.length.coerceAtLeast(1); val ratio = doc.ratio(p.page)
            p.page to PageRect((r.left + k * p.from).toFloat(), (r.top * ratio).toFloat(), (r.left + k * p.to).toFloat(), (r.bottom * ratio).toFloat())
          })
          val rate = speeds.firstOrNull { it.first == app.prefs.string(READER_SPEED) }?.second ?: 1f
          // The voice takes a few thousand letters at a time
          for (part in script.text(one).chunked(1500)) { val ok = kotlinx.coroutines.CompletableDeferred<Boolean>(); app.voice.speak(part, language, rate, more = true) { ok.complete(it) }; if (!ok.await()) break@pages }
        }
        first = 0
        at++
      }
      app.voice.stop()
      reading = false; mark = null
    }
  }

  /** While it reads aloud, a tap on a sentence goes on from there. */
  @android.annotation.SuppressLint("NewApi")
  fun readFrom(page: Int, at: (PageFlow.Block) -> Int?, orElse: () -> Unit) {
    scope.launch { SpokenPage(text?.blocks(page).orEmpty()).find(at)?.let { readAloud(page, it) } ?: orElse() }
  }
  fun readFrom(page: Int, x: Double, y: Double, orElse: () -> Unit) = readFrom(page, { b ->
    b.pieces.firstOrNull { it.page == page && y in it.line.rect.top - 0.004..it.line.rect.bottom + 0.004 && x in it.line.rect.left - 0.01..it.line.rect.right + 0.01 }
      ?.let { it.at + ((x - it.line.rect.left) / it.line.rect.width * it.length).toInt().coerceIn(0, maxOf(0, it.length - 1)) }
  }, orElse)

  fun stopReading() { reading = false; mark = null; readJob?.cancel(); app.voice.stop() }
}

@Composable
fun ReaderScreen(id: String) {
  val app = LocalApp.current
  val nav = LocalNav.current
  val scope = rememberCoroutineScope()
  val d = app.store.document(id)
  if (d == null) { Gone(); return }
  var password by remember { mutableStateOf<String?>(null) }
  val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600
  val opened by produceState<Any?>(null, id, password) {
    val ink = Ink(app, d.fileName)
    value = try {
      val file = File(app.files.library, d.fileName)
      val inside = withContext(Dispatchers.IO) { PdfMarks.content(file).also { ink.load(it) } }
      val doc = PdfDoc.open(file, password)
      doc.plain = inside != null
      val printed = withContext(Dispatchers.IO) { (inside?.others ?: PdfMarks.read(file, !PdfDoc.hasText)).mapValues { (_, l) -> l.map(Marks::stroke) } }
      ReaderState(app, id, doc, ink, printed, scope, d.page.coerceIn(0, maxOf(0, doc.pages - 1))).also { if (app.prefs.chosen(READER_CROP + d.fileName)?.toBooleanStrictOrNull() ?: narrow) it.crop(); if (app.prefs.string(READER_FLOW + d.fileName) == "true") it.setFlow(true) }
    } catch (e: PdfDoc.Failure) { e.problem }
  }
  DisposableEffect(opened) { val s = opened; onDispose { if (s is ReaderState) { s.stopReading(); s.savePlace(); s.doc.close() } } }
  when (val s = opened) {
    is ReaderState -> Reader(s)
    is PdfDoc.Problem -> Screen(d.name, back = { nav.popBackStack() }) { p ->
      // The keyboard takes its share, the rest scrolls: field and button stay in reach
      Box(Modifier.fillMaxSize().padding(p).consumeWindowInsets(p).imePadding(), Alignment.Center) {
        when (s) {
          PdfDoc.Problem.MISSING -> Empty(Icons.Rounded.SearchOff, L("readerMissingTitle"), L("readerMissingMessage"))
          PdfDoc.Problem.LOCKED -> if (!PdfDoc.takesPassword) Empty(Icons.Rounded.Lock, L("readerLockedTitle"), L("readerLockedAndroid")) else Column(Modifier.widthIn(max = 460.dp).verticalScroll(rememberScrollState(), reverseScrolling = true).padding(horizontal = Dim.gutter).padding(bottom = 16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
            var typed by remember { mutableStateOf("") }
            Empty(Icons.Rounded.Lock, L("readerLockedTitle"), L(if (password == null) "readerLockedMessage" else "readerWrongPassword"))
            val go = { if (typed.isNotEmpty()) password = typed }
            TextField(typed, { typed = it }, Modifier.fillMaxWidth(), label = { Text(L("readerPassword")) }, singleLine = true, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), shape = RoundedCornerShape(18.dp),
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = androidx.compose.ui.text.input.ImeAction.Go), keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = { go() }),
              colors = TextFieldDefaults.colors(focusedContainerColor = C.surface, unfocusedContainerColor = C.surface, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
            PrimaryButton(L("readerUnlock"), Modifier.fillMaxWidth(), enabled = typed.isNotEmpty() && typed != password) { go() }
          }
          PdfDoc.Problem.DAMAGED -> Empty(Icons.Rounded.BrokenImage, L("readerDamagedTitle"), L("readerDamagedMessage"))
        }
      }
    }
    else -> Box(Modifier.fillMaxSize().background(C.screen), Alignment.Center) { CircularProgressIndicator(color = C.sprig) }
  }
}

@Composable
private fun Reader(s: ReaderState) {
  val app = s.app
  val nav = LocalNav.current
  val c = LocalContext.current
  val look = app.prefs.string(Prefs.READER_APPEARANCE).let { if (it == "sepia" || it == "night") it else "normal" }
  // A phone lying on its side: the page fills the width and scrolls, whatever is set, and the bars make room
  val flat = androidx.compose.ui.platform.LocalConfiguration.current.let { it.screenHeightDp < 480 && it.screenWidthDp > it.screenHeightDp }
  val paged = !flat && app.prefs.string(READER_SCROLL) == "paged"
  LaunchedEffect(flat) { if (flat) s.chrome = false else s.chrome = true }
  var panel by remember { mutableStateOf(false) }
  var ask by remember { mutableStateOf(false) }
  var sizes by remember { mutableStateOf(false) }
  KeepAwake()
  LaunchedEffect(Unit) { if (s.page > 0) app.toast(L("pdfResumedOnPage", "n" to s.page + 1)); s.document?.let { app.store.save(it.copy(lastReadAt = Instant.now(), totalPages = s.doc.pages)) } }
  LaunchedEffect(app.marksChanged) { if (app.marksChanged > 0) s.ink.reload() }
  LaunchedEffect(s, app.marksChanged) { s.readMarkedText() }
  LaunchedEffect(s) { s.outline = withContext(Dispatchers.IO) { s.document?.let { PdfOutline.read(File(app.files.library, it.fileName)) } ?: emptyList() } }
  LaunchedEffect(s.page) { s.back?.let { (_, to) -> if (s.goTo == null && kotlin.math.abs(s.page - to) > 3) s.back = null }; delay(700); s.savePlace() }
  androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { s.savePlace() }
  BackHandler(s.tool != null || s.area || s.picked != null || s.searching) {
    if (s.picked != null) s.picked = null else if (s.area) s.area = false else if (s.searching) { s.searching = false; s.hits = emptyList() } else s.tool = null
  }
  val ground = when (look) { "night" -> Color(0xFF000000); "sepia" -> Color(0xFFE8DFCB); else -> C.fill }

  Column(Modifier.fillMaxSize().background(C.screen)) {
    AnimatedVisibility(s.chrome || s.tool != null || s.searching, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
      Column(Modifier.background(C.surface).statusBarsPadding()) {
        if (s.searching) SearchBar(s)
        else Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
          IconBtn(Icons.AutoMirrored.Rounded.ArrowBack, L("back"), tint = C.text) { nav.popBackStack() }
          Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = L("pdfJumpToPage")) { ask = true }.padding(8.dp, 6.dp)) {
            Text(s.document?.name ?: "", style = T.head, color = C.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val left = remember(s.outline, s.page) { s.outline?.let { PdfOutline.pagesLeft(it, s.page, s.doc.pages) } }?.takeIf { app.prefs.chosen(READER_CHAPTER) !in listOf("false", "0") }
            Text(L("readerPageOf", "page" to s.page + 1, "total" to s.doc.pages) + when (left) { null -> ""; 0 -> " · " + L("readerChapterLastShort"); else -> " · " + L("readerChapterLeftShort", "n" to left) }, style = T.foot, color = C.subtle, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          val marked = s.page in (s.document?.bookmarks ?: emptyList())
          IconBtn(if (marked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, L(if (marked) "readerRemoveBookmark" else "readerAddBookmark"), tint = C.sprig) { s.toggleBookmark() }
          IconBtn(Icons.Rounded.GridView, L("readerPages"), tint = C.sprig) { panel = true }
          var menu by remember { mutableStateOf(false) }
          Box {
            IconBtn(Icons.Rounded.MoreVert, L("more"), tint = C.sprig) { menu = true }
            Menu(menu, { menu = false }) {
              if (PdfDoc.hasText) {
                MenuItem(L("readerSearch"), Icons.Rounded.Search) { menu = false; s.tool = null; s.searching = true }
                MenuItem(L(if (s.reading) "readerStopReading" else "readerReadAloud"), Icons.Rounded.RecordVoiceOver) { menu = false; if (s.reading) s.stopReading() else s.readAloud() }
              }
              if (s.flow == null) MenuItem(L("readerCardFromArea"), Icons.Rounded.Crop) { menu = false; s.tool = null; s.picked = null; s.area = true }
              MenuItem(L("readerShare"), Icons.Rounded.Share) { menu = false; s.document?.let { app.sharePdf(c, it) } }
              if (s.ink.pages.isNotEmpty()) MenuItem(L("readerShareMarked"), Icons.Rounded.BorderColor) { menu = false; s.document?.let { app.sharePdf(c, it, true) } }
              if (s.flow == null && s.covers.isNotEmpty()) {
                val open = s.covers.any { it !in s.lifted }
                MenuItem(L(if (open) "readerUncoverAll" else "readerCoverAll"), if (open) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff) { menu = false; s.lifted = if (open) s.covers.toSet() else emptySet() }
              }
              if (s.flow == null) MenuItem(L("readerCrop"), if (s.cropped) Icons.Rounded.Check else null) { menu = false; s.setCrop(!s.cropped) }
              HorizontalDivider(color = C.line)
              if (s.flow == null) for ((v, key) in listOf("continuous" to "readerContinuous", "paged" to "readerPageByPage")) MenuItem(L(key), if (paged == (v == "paged")) Icons.Rounded.Check else null) { menu = false; s.goTo = s.page; s.zoom = 1f; s.x = 0f; app.prefs.set(READER_SCROLL, v) }
              HorizontalDivider(color = C.line)
              for ((v, key) in listOf("normal" to "readerNormal", "sepia" to "readerSepia", "night" to "readerNight")) MenuItem(L(key), if (look == v) Icons.Rounded.Check else null) { menu = false; app.prefs.set(Prefs.READER_APPEARANCE, v) }
            }
          }
        }
      }
    }
    Box(Modifier.weight(1f).fillMaxWidth().background(ground).clipToBounds()) {
      val flow = s.flow
      if (s.doc.pages > 0) { if (flow != null) FlowView(s, flow, look) else if (paged) PagedView(s, look) else ScrollView(s, look) }
      if (s.area) Text(L("readerAreaHint"), Modifier.align(Alignment.TopCenter).padding(12.dp).background(C.raised, CircleShape).padding(horizontal = 18.dp, vertical = 10.dp), style = T.subBold, color = C.text)
      s.back?.let { (from, _) ->
        if (s.chrome && s.picked == null && !s.reading && s.tool == null) QuietPill(L("readerBackToPage", "page" to from + 1), Modifier.align(Alignment.BottomStart).padding(12.dp)) { s.leap(from) }
      }
      s.picked?.let { (page, sel) -> SelectionTools(Modifier.align(Alignment.BottomCenter).padding(12.dp), s, page, sel) }
      if (s.reading) Row(Modifier.align(Alignment.BottomCenter).padding(12.dp).background(C.raised, CircleShape).padding(start = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Wave(Modifier.size(22.dp))
        if (s.following || s.mark == null) Text(L("readerReadAloud"), style = T.subBold, color = C.text)
        else TextButton({ s.following = true }) { Text(L("readerToSentence"), style = T.subBold, color = C.sprig) }
        IconBtn(Icons.Rounded.Stop, L("readerStopReading"), tint = C.sprig) { s.stopReading() }
      }
    }
    AnimatedVisibility(s.chrome || s.tool != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
      Box(Modifier.fillMaxWidth().background(C.surface).navigationBarsPadding(), Alignment.Center) {
        if (s.tool != null) MarkupBar(s)
        else Row(Modifier.widthIn(max = Dim.readable).fillMaxWidth().padding(start = 20.dp, end = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
          var drag by remember { mutableStateOf<Float?>(null) }
          val where = L("readerPageOf", "page" to (drag?.roundToInt() ?: s.page) + 1, "total" to s.doc.pages)
          val label = L("a11yPagePosition")
          if (drag != null) Text("${drag!!.roundToInt() + 1}", style = T.bodyBold, color = C.sprig)
          if (s.doc.pages > 1) Slider(drag ?: s.page.toFloat(), { drag = it }, Modifier.weight(1f).semantics { contentDescription = label; stateDescription = where }, valueRange = 0f..(s.doc.pages - 1).toFloat(), onValueChangeFinished = { drag?.let { s.leap(it.roundToInt()) }; drag = null })
          else Spacer(Modifier.weight(1f))
          if (PdfDoc.hasText) IconBtn(if (s.flow == null) Icons.AutoMirrored.Rounded.Article else Icons.Rounded.PictureAsPdf, L(if (s.flow == null) "flowOpen" else "flowClose"), tint = C.sprig) { app.haptics.play(Haptics.Event.SELECT); s.setFlow(s.flow == null) }
          if (s.flow != null) IconBtn(Icons.Rounded.FormatSize, L("flowSettings"), tint = C.sprig) { sizes = true }
          else IconBtn(Icons.Rounded.Draw, L("readerMarkup"), tint = C.sprig) { s.picked = null; s.area = false; s.tool = Tool.MARKER }
        }
      }
    }
  }
  if (sizes) FlowSettings(s) { sizes = false }
  if (panel) Panels(s) { panel = false }
  if (ask) {
    var text by remember { mutableStateOf("") }
    val n = text.toIntOrNull()
    Ask(L("pdfJumpToPage"), null, L("pdfGo"), close = { ask = false }, enabled = n != null && n in 1..s.doc.pages, content = { Field(text, { text = it.filter(Char::isDigit).take(6) }, "1 – ${s.doc.pages}", single = true, options = KeyboardOptions(keyboardType = KeyboardType.Number)) }) { s.leap(n!! - 1) }
  }
  s.card?.let { MakeCard(s, it) { s.card = null } }
  if (s.coverCards) CoverCards(s) { s.coverCards = false }
  s.noting?.let { NoteEditor(s, it) { s.noting = null } }
}

// The pages

/** All pages below each other; two fingers zoom, and with more than the width the page moves sideways too. */
@Composable
private fun ScrollView(s: ReaderState, look: String) = BoxWithConstraints(Modifier.fillMaxSize()) {
  val wide = constraints.maxWidth.toFloat(); val high = constraints.maxHeight.toFloat()
  val density = LocalDensity.current
  val base = minOf(wide, with(density) { 900.dp.toPx() })
  val list = rememberLazyListState(s.page)
  val scope = rememberCoroutineScope()
  val full = base * s.zoom
  fun limit(x: Float) = x.coerceIn(0f, maxOf(0f, base * s.zoom - wide))

  /** Zooms so that the point under the fingers stays there. */
  fun zoomBy(factor: Float, at: Offset, pan: Offset) {
    val new = (s.zoom * factor).coerceIn(1f, 5f)
    val f = new / s.zoom
    val item = list.layoutInfo.visibleItemsInfo.let { all -> all.firstOrNull { at.y < it.offset + it.size } ?: all.lastOrNull() } ?: return
    val inset = maxOf(0f, (wide - base * s.zoom) / 2); s.zoom = new
    val insetNow = maxOf(0f, (wide - base * new) / 2)
    s.x = limit((s.x + at.x - inset) * f - at.x + insetNow - pan.x)
    if (factor != 1f) s.focus = null
    list.requestScrollToItem(item.index, ((at.y - item.offset) * f - at.y - pan.y).roundToInt())
  }
  val still = reduceMotion
  /** The page at a point of the view and the place on it, as shares of the whole page. */
  fun spot(at: Offset): Triple<Int, Double, Double>? {
    val item = list.layoutInfo.visibleItemsInfo.firstOrNull { at.y >= it.offset && at.y < it.offset + it.size } ?: return null
    val now = base * s.zoom; val b = s.box(item.index)
    return Triple(item.index, b.left + (s.x + at.x - maxOf(0f, (wide - now) / 2)) / now * b.width, b.top + (at.y - item.offset) / item.size * b.height)
  }
  /** How far the page is moved when the column begins at the left edge. */
  fun left(f: ReaderState.Focus, zoom: Float) = s.box(f.page).let { ((f.area.left - it.left) / it.width).toFloat() * base * zoom - 0.03f * wide }
  /** A height on a page in pixels from the item's top. */
  fun down(page: Int, y: Double) = s.box(page).let { ((y - it.top) / it.height).toFloat() * base * s.zoom * s.ratio(page) }
  suspend fun step(f: ReaderState.Focus, by: Int) {
    val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == f.page }
    val more = item != null && if (by > 0) item.offset + down(f.page, f.area.bottom) > high + 4 else item.offset + down(f.page, f.area.top) < -4
    if (more) { val d = high * 0.85f * by; if (still) list.scrollBy(d) else list.animateScrollBy(d, tween(320)); return }
    val next = s.nextFocus(f, by) ?: return
    s.focus = next
    val at = (down(next.page, next.area.top) - 12 * density.density).roundToInt()
    s.x = limit(left(next, s.zoom))
    if (still) list.scrollToItem(next.page, at) else list.animateScrollToItem(next.page, at)
  }
  LaunchedEffect(s.goTo) { s.goTo?.let { list.scrollToItem(it); s.page = it; s.goTo = null; s.focus = null } }
  // Along with the voice, until a finger moves the page
  LaunchedEffect(list) { list.interactionSource.interactions.collect { if (it is androidx.compose.foundation.interaction.DragInteraction.Start) s.following = false } }
  LaunchedEffect(s.mark, s.following) {
    val (page, r) = s.mark?.rects?.firstOrNull() ?: return@LaunchedEffect
    if (!s.following) return@LaunchedEffect
    val ratio = s.doc.ratio(page); val end = s.mark!!.rects.last { it.first == page }.second
    val top = down(page, (r.top / ratio).toDouble()); val bottom = down(page, (end.bottom / ratio).toDouble())
    val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == page }
    if (item != null && item.offset + top >= 0 && item.offset + bottom <= high) return@LaunchedEffect
    val to = (top - high * 0.3f).roundToInt()
    if (still || item == null) list.scrollToItem(page, to) else list.animateScrollToItem(page, to)
  }
  LaunchedEffect(list) {
    snapshotFlow { val v = list.layoutInfo.visibleItemsInfo; if (v.isEmpty()) -1 else if (!list.canScrollForward && list.canScrollBackward) v.last().index else (v.firstOrNull { it.offset + it.size > list.layoutInfo.viewportSize.height * 0.4f } ?: v.last()).index }
      .collect { if (it >= 0 && s.goTo == null) s.page = it }
  }
  LaunchedEffect(wide) { s.x = limit(s.x) }
  Box(Modifier.fillMaxSize()
    .twoFingers { z, at, pan -> zoomBy(z, at, pan) }
    .pointerInput(s.tool, s.area, wide, high) {
      if (s.tool != null || s.area) return@pointerInput
      detectTapGestures(onDoubleTap = { at ->
        val spot = spot(at)
        scope.launch {
          val f = if (s.zoom > 1.05f) null else spot?.let { (page, x, y) -> s.column(page, x, y, wide, base) }
          val start = s.zoom; val to = if (start > 1.05f) 1f else f?.zoom ?: 2f
          var last = start
          Animatable(start).animateTo(to, tween(if (still) 1 else 260)) {
            zoomBy(value / last, at, Offset.Zero); last = value
            // The column moves to the left edge on the way
            if (f != null) s.x = s.x + (limit(left(f, value)) - s.x) * ((value - start) / (to - start)).coerceIn(0f, 1f)
          }
          s.focus = f
        }
      }, onTap = { at ->
        val f = s.focus; val spot = spot(at)
        if (s.picked != null) s.picked = null
        else if (spot != null && s.lift(spot.first, spot.second, spot.third)) Unit
        else if (s.reading && spot != null) s.readFrom(spot.first, spot.second, spot.third) { s.chrome = !s.chrome }
        else if (f != null && (at.y > high * 2 / 3 || at.y < high / 3)) scope.launch { step(f, if (at.y > high / 2) 1 else -1) }
        else s.chrome = !s.chrome
      })
    }
    .draggable(rememberDraggableState { s.x = limit(s.x - it) }, Orientation.Horizontal, enabled = full > wide && s.tool == null && !s.area, onDragStopped = { v ->
      Animatable(s.x).animateDecay(-v, exponentialDecay()) { s.x = limit(value) }
    })) {
    LazyColumn(Modifier.fillMaxHeight().layout { m, k ->
      val w = maxOf(full, wide).roundToInt()
      val p = m.measure(Constraints.fixed(w, k.maxHeight))
      layout(k.maxWidth, k.maxHeight) { p.place(-s.x.roundToInt(), 0) }
    }, list, contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally, userScrollEnabled = s.tool == null && !s.area) {
      items(s.doc.pages, key = { it }) { i -> PageView(s, i, full, look, Modifier) }
    }
  }
}

/** One page at a time, turned like a book; on a wide screen two, like an open one. */
@Composable
private fun PagedView(s: ReaderState, look: String) = BoxWithConstraints(Modifier.fillMaxSize()) {
  val wide = constraints.maxWidth.toFloat(); val high = constraints.maxHeight.toFloat()
  val spread = s.app.prefs.string(READER_SPREAD).ifEmpty { "automatic" }
  val two = isWide() && s.doc.pages > 1 && (spread == "always" || spread == "automatic" && wide > high)
  val cover = s.app.prefs.chosen(READER_COVER) !in listOf("false", "0")
  key(two, cover) { Spreads(s, look, wide, high, if (!two) 1 else 2, if (two && cover) 1 else 0) }
}

@Composable
private fun Spreads(s: ReaderState, look: String, wide: Float, high: Float, side: Int, shift: Int) {
  /** The pages that lie next to each other; the cover alone when [shift] is 1. */
  fun together(i: Int) = (i * side - shift until i * side - shift + side).filter { it in 0 until s.doc.pages }
  fun index(page: Int) = (page + shift) / side
  val pager = rememberPagerState(index(s.page)) { index(s.doc.pages - 1) + 1 }
  val scope = rememberCoroutineScope()
  var y by remember { mutableFloatStateOf(0f) }
  val still = reduceMotion
  LaunchedEffect(s.goTo) { s.goTo?.let { val to = index(it); if (still || kotlin.math.abs(to - pager.currentPage) > 3) pager.scrollToPage(to) else pager.animateScrollToPage(to); s.page = it; s.goTo = null } }
  LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { val here = together(it); if (s.page !in here || s.zoom != 1f) { s.zoom = 1f; s.x = 0f; y = 0f }; if (s.goTo == null && s.page !in here) here.firstOrNull()?.let { p -> s.page = p } } }
  /** Width and height of the pages next to each other, all as high as the first. */
  fun fit(i: Int): Size { val sum = together(i).sumOf { 1.0 / s.ratio(it) }.toFloat(); val h = minOf(high, wide / maxOf(sum, 0.01f)); return Size(h * sum, h) }
  fun limit() { val f = fit(index(s.page)); val w = f.width * s.zoom; val h = f.height * s.zoom; val a = maxOf(0f, (w - wide) / 2); val b = maxOf(0f, (h - high) / 2); s.x = s.x.coerceIn(-a, a); y = y.coerceIn(-b, b) }
  fun zoomBy(factor: Float, at: Offset, pan: Offset) {
    val new = (s.zoom * factor).coerceIn(1f, 5f); val f = new / s.zoom
    val cx = at.x - wide / 2; val cy = at.y - high / 2
    s.x = cx - (cx - s.x) * f + pan.x; y = cy - (cy - y) * f + pan.y; s.zoom = new
    limit()
  }
  /** The page at a point of the view and the place on it. */
  fun spot(at: Offset): Triple<Int, Double, Double>? {
    val here = together(index(s.page)); val f = fit(index(s.page)); val h = f.height * s.zoom
    var x = at.x - (wide - f.width * s.zoom) / 2 - s.x; val v = (at.y - (high - h) / 2 - y) / h
    if (v !in 0f..1f || x < 0) return null
    for (p in here) { val w = h / s.ratio(p); if (x <= w) { val b = s.box(p); return Triple(p, b.left + x / w * b.width, b.top + v * b.height) }; x -= w }
    return null
  }
  LaunchedEffect(pager) { pager.interactionSource.interactions.collect { if (it is androidx.compose.foundation.interaction.DragInteraction.Start) s.following = false } }
  LaunchedEffect(s.following) { if (s.following) s.mark?.let { if (it.page != s.page) s.jump(it.page) } }
  HorizontalPager(pager, Modifier.fillMaxSize()
    .twoFingers { z, at, pan -> zoomBy(z, at, pan) }
    .pointerInput(s.tool, s.area, wide, high) {
      if (s.tool != null || s.area) return@pointerInput
      detectTapGestures(onDoubleTap = { at ->
        val spot = spot(at)
        scope.launch {
          val f = if (s.zoom > 1.05f || side > 1) null else spot?.let { (page, x, y) -> s.column(page, x, y, wide, fit(index(page)).width) }
          val start = s.zoom; val to = if (start > 1.05f) 1f else f?.zoom ?: 2f
          var last = start
          Animatable(start).animateTo(to, tween(if (still) 1 else 260)) {
            zoomBy(value / last, at, Offset.Zero); last = value
            if (f != null) { val b = s.box(f.page); val w = fit(index(f.page)).width * value; val goal = 0.03f * wide - wide / 2 - (((f.area.left - b.left) / b.width).toFloat() - 0.5f) * w; s.x += (goal - s.x) * ((value - start) / (to - start)).coerceIn(0f, 1f); limit() }
          }
        }
      }, onTap = { at ->
        val spot = spot(at)
        if (s.picked != null) s.picked = null
        else if (spot != null && s.lift(spot.first, spot.second, spot.third)) Unit
        else if (s.reading && spot != null) s.readFrom(spot.first, spot.second, spot.third) { s.chrome = !s.chrome }
        else if (s.zoom == 1f && at.x < size.width * 0.18f && pager.currentPage > 0) s.jump(together(pager.currentPage - 1).first())
        else if (s.zoom == 1f && at.x > size.width * 0.82f && pager.currentPage < pager.pageCount - 1) s.jump(together(pager.currentPage + 1).first())
        else s.chrome = !s.chrome
      })
    }
    .then(if (s.zoom > 1f && s.tool == null && !s.area) Modifier.pointerInput(wide, high) { detectDragGestures { change, d -> change.consume(); s.x += d.x; y += d.y; limit() } } else Modifier),
    userScrollEnabled = s.zoom == 1f && s.tool == null && !s.area, key = { it }) { i ->
    val here = i == index(s.page)
    Box(Modifier.fillMaxSize().clipToBounds(), Alignment.Center) {
      val h = fit(i).height * if (here) s.zoom else 1f
      Row(Modifier.layout { m, k ->
        val p = m.measure(Constraints())
        layout(k.maxWidth, k.maxHeight) { p.place(((k.maxWidth - p.width) / 2 + if (here) s.x else 0f).roundToInt(), ((k.maxHeight - p.height) / 2 + if (here) y else 0f).roundToInt()) }
      }) { for (n in together(i)) key(n) { PageView(s, n, h / s.ratio(n), look, Modifier) } }
    }
  }
}

/** Zooming and moving with two fingers, before anything below sees them. */
private fun Modifier.twoFingers(change: (Float, Offset, Offset) -> Unit) = composed {
  val now by rememberUpdatedState(change)
  pointerInput(Unit) {
    awaitEachGesture {
      awaitFirstDown(false, PointerEventPass.Initial)
      do {
        val e = awaitPointerEvent(PointerEventPass.Initial)
        if (e.changes.count { it.pressed } >= 2) {
          val z = e.calculateZoom(); val pan = e.calculatePan()
          if (z != 1f || pan != Offset.Zero) now(z, e.calculateCentroid(false), pan)
          e.changes.forEach { it.consume() }
        }
      } while (e.changes.any { it.pressed })
    }
  }
}

private val invert = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(-0.92f, 0f, 0f, 0f, 235f, 0f, -0.92f, 0f, 0f, 235f, 0f, 0f, -0.92f, 0f, 235f, 0f, 0f, 0f, 1f, 0f)))
private val sepia = ColorFilter.tint(Color(0xFFF6ECD6), BlendMode.Multiply)

fun pageFilter(look: String) = when (look) { "night" -> invert; "sepia" -> sepia; else -> null }

/** What shows of a page, [wide] pixels across; the whole page lies behind it, so marks and touches keep their places. */
@Composable
private fun PageView(s: ReaderState, i: Int, wide: Float, look: String, modifier: Modifier) {
  val box = s.box(i)
  if (box == PageCrop.Box.FULL) { WholePage(s, i, wide, look, modifier); return }
  val full = wide / box.width.toFloat()
  val density = LocalDensity.current
  // Known only after the page was drawn once
  val high = full * s.doc.ratio(i) * box.height.toFloat()
  Box(modifier.requiredSize(with(density) { wide.toDp() }, with(density) { high.toDp() }).clipToBounds()) {
    WholePage(s, i, full, look, Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).offset { androidx.compose.ui.unit.IntOffset((-box.left * full).roundToInt(), (-box.top * full * s.doc.ratio(i)).roundToInt()) })
  }
}

@Composable
private fun WholePage(s: ReaderState, i: Int, wide: Float, look: String, modifier: Modifier) {
  var ratio by remember { mutableFloatStateOf(s.doc.ratio(i)) }
  val target = wide.roundToInt().coerceAtLeast(1)
  var bitmap by remember { mutableStateOf(s.doc.ready(i, target)) }
  LaunchedEffect(target) {
    if (bitmap?.let { it.width >= target } == true && s.zoom == 1f) return@LaunchedEffect
    // While zooming the old picture is stretched; the sharp one follows when the fingers rest
    if (bitmap != null) delay(160)
    s.doc.render(i, target)?.let { bitmap = it }
    ratio = s.doc.ratio(i)
  }
  val density = LocalDensity.current
  val w = with(density) { wide.toDp() }; val h = w * ratio
  val live = remember { mutableStateListOf<Float>() }
  var frame by remember { mutableStateOf<Rect?>(null) }
  val label = L("readerPageOf", "page" to i + 1, "total" to s.doc.pages)
  val accent = C.sprig
  Box(modifier.requiredSize(w, h).background(if (look == "night") Color(0xFF141414) else if (look == "sepia") Color(0xFFF6ECD6) else Color.White).semantics { contentDescription = label }
    .then(if (s.tool == Tool.COVER) Modifier.drawCover({ frame = it }) { r -> s.cover(i, r) }.pointerInput(i) { detectTapGestures { at -> s.lift(i, (at.x / size.width).toDouble(), (at.y / size.height).toDouble()) } }
      else if (s.tool != null) Modifier.drawInk(s, i, live) else if (s.area) Modifier.pointerInput(i) {
      var from = Offset.Zero
      detectDragGestures({ from = it; frame = Rect(it, it) }, {
        val f = frame; frame = null
        val r = f?.let { PageRect((it.left / size.width).coerceIn(0f, 1f), (it.top / size.width).coerceAtLeast(0f), (it.right / size.width).coerceIn(0f, 1f), (it.bottom / size.width).coerceIn(0f, size.height.toFloat() / size.width)) }
        if (r != null && r.right - r.left > 0.03f && r.bottom - r.top > 0.015f) s.cut(i, r)
      }, { frame = null }) { change, _ -> change.consume(); val at = change.position; frame = Rect(minOf(from.x, at.x), minOf(from.y, at.y), maxOf(from.x, at.x), maxOf(from.y, at.y)) }
    } else if (PdfDoc.hasText) Modifier.pointerInput(i) {
      var from = Offset.Zero
      var job: Job? = null
      fun pick(to: Offset) {
        if (job?.isActive == true) return
        job = s.scope.launch { s.doc.select(i, from.x / size.width to from.y / size.width, to.x / size.width to to.y / size.width)?.let { s.picked = i to it } }
      }
      detectDragGesturesAfterLongPress({ from = it; s.app.haptics.play(Haptics.Event.SELECT); pick(it) }) { change, _ -> change.consume(); pick(change.position) }
    } else Modifier)) {
    Canvas(Modifier.matchParentSize()) {
      bitmap?.let { drawImage(it.asImageBitmap(), dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), colorFilter = pageFilter(look), filterQuality = FilterQuality.Medium) }
      s.printed[i]?.forEach { stroke(it, look == "night") }
      for (stroke in s.ink.of(i)) stroke(stroke, look == "night")
      val tool = s.tool
      if (live.size >= 2 && (tool == Tool.PEN || tool == Tool.MARKER)) stroke(Stroke(if (tool == Tool.PEN) "pen" else "marker", s.color, widthOf(tool), live.toList()), look == "night")
      s.hits.forEachIndexed { n, (page, rects) -> if (page == i) for (r in rects) drawRect(accent.copy(alpha = if (n == s.hit) 0.45f else 0.18f), Offset(r.left * size.width, r.top * size.width), Size((r.right - r.left) * size.width, (r.bottom - r.top) * size.width)) }
      s.picked?.let { (page, sel) -> if (page == i) for (r in sel.rects) drawRect(Color(0xFF3B82D6).copy(alpha = 0.3f), Offset(r.left * size.width, r.top * size.width), Size((r.right - r.left) * size.width, (r.bottom - r.top) * size.width)) }
      s.mark?.rects?.forEach { (page, r) -> if (page == i) drawRect(accent.copy(alpha = 0.25f), Offset(r.left * size.width, r.top * size.width), Size((r.right - r.left) * size.width, (r.bottom - r.top) * size.width)) }
      for (c in s.covers) if (c.page == i) c.area?.let { r ->
        val at = Offset(r.left.toFloat() * size.width, r.top.toFloat() * size.height); val big = Size(r.width.toFloat() * size.width, r.height.toFloat() * size.height); val round = CornerRadius(4.dp.toPx())
        if (c in s.lifted) drawRoundRect(accent, at, big, round, style = Line2(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))) else drawRoundRect(accent, at, big, round)
      }
      frame?.let { drawRect(accent.copy(alpha = 0.15f), it.topLeft, it.size); drawRect(accent, it.topLeft, it.size, style = Line2(2.dp.toPx())) }
    }
    if (bitmap == null) CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), color = C.sprig, strokeWidth = 3.dp)
  }
}

private fun widthOf(t: Tool) = if (t == Tool.MARKER) 0.026f else 0.0045f

private fun DrawScope.stroke(s: Stroke, night: Boolean) {
  val w = size.width
  val color = inkColor(s.color).let { if (night && dark(it)) Color.White else it }
  if (s.isText && s.kind != "rects") {
    for (r in s.points.chunked(4)) if (r.size == 4) { val y = (if (s.kind == "strike") (r[1] + r[3]) / 2 else r[3]) * w; drawLine(color, Offset(r[0] * w, y), Offset(r[2] * w, y), maxOf(1f, (r[3] - r[1]) * w / 14)) }
    return
  }
  if (s.isText) { for (r in s.points.chunked(4)) if (r.size == 4) drawRect(color.copy(alpha = 0.34f), Offset(r[0] * w, r[1] * w), Size((r[2] - r[0]) * w, (r[3] - r[1]) * w)); return }
  val path = Path()
  val p = s.points
  path.moveTo(p[0] * w, p[1] * w)
  if (p.size < 4) path.lineTo(p[0] * w + 0.1f, p[1] * w)
  var k = 2
  while (k + 1 < p.size) { val x = p[k - 2] * w; val y = p[k - 1] * w; path.quadraticTo(x, y, (x + p[k] * w) / 2, (y + p[k + 1] * w) / 2); k += 2 }
  path.lineTo(p[p.size - 2] * w, p[p.size - 1] * w)
  drawPath(path, if (s.kind == "marker") color.copy(alpha = 0.34f) else color, style = Line2(s.width * w, cap = if (s.kind == "marker") StrokeCap.Square else StrokeCap.Round, join = StrokeJoin.Round))
}

/** One finger draws a frame; a second finger ends it and moves the page instead. */
private fun Modifier.drawCover(show: (Rect?) -> Unit, done: (PageRect) -> Unit) = composed {
  val now by rememberUpdatedState(done); val draw by rememberUpdatedState(show)
  pointerInput(Unit) {
    awaitEachGesture {
      // The taps below have taken the first touch already
      val down = awaitFirstDown(false)
      var frame: Rect? = null
      while (true) {
        val e = awaitPointerEvent()
        if (e.changes.count { it.pressed } > 1) { frame = null; break }
        val c = e.changes.firstOrNull { it.id == down.id } ?: break
        if (!c.pressed) break
        val a = down.position; val b = c.position
        if (frame != null || (b - a).getDistance() > viewConfiguration.touchSlop) { frame = Rect(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y)); draw(frame); c.consume() }
      }
      draw(null)
      val w = size.width.toFloat(); val h = size.height.toFloat()
      frame?.let { PageRect((it.left / w).coerceIn(0f, 1f), (it.top / w).coerceIn(0f, h / w), (it.right / w).coerceIn(0f, 1f), (it.bottom / w).coerceIn(0f, h / w)) }?.takeIf { it.right - it.left > 0.012f && it.bottom - it.top > 0.006f }?.let(now)
    }
  }
}

/** One finger or a pen draws; a second finger ends the line and moves the page instead. */
private fun Modifier.drawInk(s: ReaderState, i: Int, live: MutableList<Float>) = pointerInput(i, s.tool, s.color) {
  val tool = s.tool ?: return@pointerInput
  awaitEachGesture {
    val down = awaitFirstDown()
    down.consume()
    val w = size.width.toFloat()
    val before = s.ink.of(i)
    var left = before
    fun rub(at: Offset) {
      val x = at.x / w; val y = at.y / w
      left = left.filterNot { k -> if (k.isText) k.points.chunked(4).any { x in it[0]..it[2] && y in it[1]..it[3] } else k.points.chunked(2).any { hypot(it[0] - x, it[1] - y) < 0.018f + k.width / 2 } }
      PageCover.at(s.covers, i, x.toDouble(), (at.y / size.height).toDouble())?.let { c -> s.setCovers(s.covers - c) }
      if (left.size != s.ink.of(i).size) { if (s.ink.of(i) === before) s.ink.change(i, left) else s.ink.replace(i, left) }
    }
    live.clear()
    if (tool == Tool.ERASER) rub(down.position) else { live += down.position.x / w; live += down.position.y / w }
    var good = true
    while (true) {
      val e = awaitPointerEvent()
      if (e.changes.count { it.pressed } > 1 || e.changes.any { it.isConsumed }) { good = false; break }
      val c = e.changes.firstOrNull { it.id == down.id } ?: break
      if (!c.pressed) break
      for (at in c.historical.map { it.position } + c.position) if (tool == Tool.ERASER) rub(at) else { live += at.x / w; live += at.y / w }
      c.consume()
    }
    if (good && tool != Tool.ERASER && live.isNotEmpty()) {
      s.ink.change(i, before + Stroke(if (tool == Tool.PEN) "pen" else "marker", s.color, widthOf(tool), live.map { (it * 10_000).roundToInt() / 10_000f }))
      if (tool == Tool.MARKER) s.app.store.bump { it.copy(highlights = it.highlights + 1) }
    }
    live.clear()
  }
}

// Bars and sheets

@Composable
private fun QuietPill(text: String, modifier: Modifier, click: () -> Unit) = Row(modifier.clip(CircleShape).background(C.raised).border(1.dp, C.line, CircleShape).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = click).heightIn(min = 48.dp).padding(horizontal = 18.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
  Icon(Icons.AutoMirrored.Rounded.Undo, null, Modifier.size(18.dp), C.sprig); Text(text, style = T.subBold, color = C.text)
}

@Composable
private fun MarkupBar(s: ReaderState) = Column(Modifier.widthIn(max = Dim.readable).fillMaxWidth().padding(vertical = 6.dp)) {
  Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
    for ((t, icon, key) in listOf(Triple(Tool.MARKER, Icons.Rounded.BorderColor, "readerHighlight"), Triple(Tool.PEN, Icons.Rounded.Edit, "readerPen"), Triple(Tool.ERASER, Icons.Rounded.AutoFixNormal, "readerEraser"))) {
      val on = s.tool == t
      IconBtn(icon, L(key), Modifier.semantics { selected = on }.background(if (on) C.sprigFill else Color.Transparent, CircleShape), tint = if (on) C.sprig else C.subtle) { s.tool = t }
    }
    IconBtn(Icons.Rounded.VisibilityOff, L("readerCover"), Modifier.semantics { selected = s.tool == Tool.COVER }.background(if (s.tool == Tool.COVER) C.sprigFill else Color.Transparent, CircleShape), tint = if (s.tool == Tool.COVER) C.sprig else C.subtle) { s.tool = Tool.COVER }
    Spacer(Modifier.width(6.dp))
    if (s.tool != Tool.COVER) for ((name, color) in listOf("black" to (if (C.dark) Color.White else black)) + inkColors) {
      val on = s.color == name
      val label = L(colorKey(name))
      Box(Modifier.size(48.dp).clip(CircleShape).clickable { s.color = name; if (name != "black") s.app.prefs.set(READER_COLOR, name); if (s.tool == Tool.ERASER) s.tool = Tool.PEN }.semantics { contentDescription = label; selected = on }, Alignment.Center) {
        Box(Modifier.size(if (on) 32.dp else 26.dp).border(if (on) 3.dp else 0.dp, if (on) C.sprig else Color.Transparent, CircleShape).padding(if (on) 6.dp else 0.dp).background(color, CircleShape))
      }
    }
  }
  Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    if (s.tool != Tool.COVER) IconBtn(Icons.AutoMirrored.Rounded.Undo, L("readerUndo"), enabled = s.ink.canUndo, tint = if (s.ink.canUndo) C.sprig else C.track) { s.ink.undo()?.let { if (it != s.page) s.jump(it) } }
    if (s.tool != Tool.COVER) IconBtn(Icons.AutoMirrored.Rounded.Redo, L("readerRedo"), enabled = s.ink.canRedo, tint = if (s.ink.canRedo) C.sprig else C.track) { s.ink.redo()?.let { if (it != s.page) s.jump(it) } }
    if (s.tool == Tool.COVER && s.covers.isNotEmpty()) Row(Modifier.weight(1f).padding(horizontal = 4.dp).horizontalScroll(rememberScrollState())) {
      val open = s.covers.any { it !in s.lifted }
      SmallButton(L(if (open) "readerUncoverAll" else "readerCoverAll"), Modifier.padding(horizontal = 4.dp)) { s.app.haptics.play(Haptics.Event.SELECT); s.lifted = if (open) s.covers.toSet() else emptySet() }
      SmallButton(L("readerCoverCards"), Modifier.padding(horizontal = 4.dp), icon = Icons.Rounded.Style) { s.coverCards = true }
    } else Text(L(if (s.tool == Tool.COVER) "readerCoverHint" else "readerTwoFingers"), Modifier.weight(1f).padding(horizontal = 6.dp), style = T.small, color = C.subtle)
    TextButton({ s.tool = null }) { Text(L("swipeDone"), style = T.bodyBold, color = C.sprig) }
  }
}

@Composable
private fun SelectionTools(modifier: Modifier, s: ReaderState, page: Int, sel: PdfDoc.Selection) {
  val c = LocalContext.current
  Row(modifier.background(C.raised, RoundedCornerShape(22.dp)).border(1.dp, C.line, RoundedCornerShape(22.dp)).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    for ((key, icon, work) in listOf(
      Triple("readerHighlight", Icons.Rounded.BorderColor) { s.mark(page, sel) },
      Triple("readerAddNote", Icons.AutoMirrored.Rounded.StickyNote2) { s.mark(page, sel, true) },
      Triple("readerMakeCard", Icons.Rounded.Style) { s.card = ReaderState.CardSeed(page, PdfNotes.clean(sel.all), null, place = s.place(page, sel.rects)); s.picked = null },
      Triple("readerCopyText", Icons.Rounded.ContentCopy) { c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Sprig", sel.all)); s.picked = null }))
      TextButton(work, Modifier.heightIn(min = 52.dp)) { Icon(icon, null, Modifier.size(20.dp), C.sprig); Spacer(Modifier.width(8.dp)); Text(L(key), style = T.subBold, color = C.text) }
  }
}

@android.annotation.SuppressLint("NewApi")
@Composable
private fun SearchBar(s: ReaderState) {
  var text by remember { mutableStateOf("") }
  var busy by remember { mutableStateOf(false) }
  LaunchedEffect(text) {
    s.hits = emptyList(); s.hit = -1
    val q = text.trim()
    if (q.length < 2) { busy = false; return@LaunchedEffect }
    delay(300)
    busy = true
    val from = s.page
    val found = ArrayList<Pair<Int, List<PageRect>>>()
    for (i in 0 until s.doc.pages) { s.doc.find(i, q).forEach { found += i to it }; if (found.size >= 300) break; if (i % 20 == 19) s.hits = found.toList() }
    s.hits = found
    s.hit = found.indexOfFirst { it.first >= from }.let { if (it < 0) found.lastIndex else it }
    found.getOrNull(s.hit)?.let { s.jump(it.first) }
    busy = false
  }
  fun step(by: Int) { if (s.hits.isNotEmpty()) { s.hit = (s.hit + by + s.hits.size) % s.hits.size; s.jump(s.hits[s.hit].first) } }
  Column(Modifier.padding(8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      SearchField(text, { text = it }, L("readerSearchPrompt"), Modifier.weight(1f))
      TextButton({ s.searching = false; s.hits = emptyList() }) { Text(L("swipeDone"), style = T.bodyBold, color = C.sprig) }
    }
    if (text.trim().length >= 2) Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(if (busy) "…" else if (s.hits.isEmpty()) L("decksNoResultsTitle") else "${s.hit + 1} / " + if (s.hits.size >= 300) L("readerResultsCapped", "n" to 300) else plural(s.hits.size, "readerResultsOne", "readerResults"), Modifier.weight(1f), style = T.sub, color = C.subtle)
      IconBtn(Icons.Rounded.KeyboardArrowUp, L("previous"), enabled = s.hits.isNotEmpty(), tint = C.sprig) { step(-1) }
      IconBtn(Icons.Rounded.KeyboardArrowDown, L("next"), enabled = s.hits.isNotEmpty(), tint = C.sprig) { step(1) }
    }
  }
}

/** Small pages, the table of contents, bookmarks, and everything that was marked. */
@Composable
private fun Panels(s: ReaderState, close: () -> Unit) = Sheet(close, scroll = false) {
  var tab by remember { mutableIntStateOf(0) }
  var cards by remember { mutableStateOf(false) }
  val c = LocalContext.current
  Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
    for ((i, key) in listOf("readerPages", "readerContents", "readerBookmarks", "readerNotes").withIndex()) Chip(L(key), tab == i) { tab = i }
  }
  val tall = Modifier.fillMaxWidth().heightIn(max = 560.dp)
  val go = { page: Int -> close(); s.leap(page) }
  /** The chapter a page is in. */
  fun chapter(page: Int) = s.outline?.lastOrNull { it.page in 0..page }?.title
  when (tab) {
    0 -> PageGrid(s, (0 until s.doc.pages).toList(), rememberLazyGridState(maxOf(0, s.page - 3)), tall, go)
    1 -> {
      val list = s.outline
      if (list == null) Box(Modifier.fillMaxWidth().height(160.dp), Alignment.Center) { CircularProgressIndicator(color = C.sprig) }
      else if (list.isEmpty()) Empty(Icons.AutoMirrored.Rounded.Toc, L("readerNoOutline"), L("readerNoOutlineMessage"))
      else {
        val now = list.indexOfLast { it.page in 0..s.page }
        LazyColumn(tall.clip(RoundedCornerShape(Dim.card)).background(C.surface), rememberLazyListState(maxOf(0, now - 3))) {
          items(list.size) { i ->
            val e = list[i]
            val label = e.title + if (e.page >= 0) ", " + L("explorePage", "page" to e.page + 1) else ""
            Row(Modifier.fillMaxWidth().background(if (i == now) C.sprigFill else Color.Transparent).clickable(e.page >= 0) { go(e.page) }.semantics(true) { contentDescription = label; selected = i == now }.heightIn(min = 48.dp)
              .padding(start = 18.dp + 16.dp * minOf(e.depth, 4), end = 18.dp, top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
              Text(e.title, Modifier.weight(1f), style = if (e.depth == 0) T.bodyBold else T.body, color = C.text)
              if (e.page >= 0) Text(number(e.page + 1), style = T.sub, color = C.subtle)
            }
          }
        }
      }
    }
    2 -> {
      val marks = s.document?.bookmarks ?: emptyList()
      if (marks.isEmpty()) Empty(Icons.Rounded.BookmarkBorder, L("readerNoBookmarks"), L("readerNoBookmarksMessage")) else PageGrid(s, marks, rememberLazyGridState(), tall, go, ::chapter)
    }
    else -> {
      val every = s.ink.notes()
      val used = inkColors.map { it.first }.filter { n -> every.any { it.isText && near(it.color) == n } }
      var only by remember { mutableStateOf<String?>(null) }
      val notes = if (only in used) every.filter { it.isText && near(it.color) == only } else every
      if (notes.isEmpty()) Empty(Icons.Rounded.BorderColor, L("readerNoNotes"), L(if (PdfDoc.hasText) "readerNoNotesMessage" else "readerNoMarkupAndroid"))
      else {
        if (used.size > 1) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          Chip(L("readerAllColors"), only !in used) { only = null }
          Spacer(Modifier.weight(1f))
          for (n in used) {
            val label = L(colorKey(n)); val on = only == n
            Box(Modifier.size(48.dp).clip(CircleShape).clickable { only = if (on) null else n }.semantics { contentDescription = label; selected = on }, Alignment.Center) {
              Box(Modifier.size(32.dp).border(if (on) 3.dp else 0.dp, if (on) C.sprig else Color.Transparent, CircleShape).padding(6.dp).background(inkColor(n), CircleShape))
            }
          }
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
          items(notes.groupBy { it.page }.toList(), key = { it.first }) { (page, list) ->
            Group(header = listOfNotNull(L("explorePage", "page" to page + 1), chapter(page)).joinToString(" · ")) {
              list.forEachIndexed { i, n -> if (i > 0) Line(); NoteRow(s, n, { go(n.page) }, close) }
            }
          }
        }
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
          PrimaryButton(L("readerMakeCards"), Modifier.fillMaxWidth(), Icons.Rounded.Style, enabled = notes.any { it.isText && it.text.isNotEmpty() }) { cards = true }
          QuietButton(L("readerExportNotes"), Modifier.fillMaxWidth(), Icons.Rounded.Share) {
            val name = s.document?.name ?: ""
            val text = PdfNotes.markdown(notes, name, { L("explorePage", "page" to it) }, L("readerDrawing"))
            c.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_SUBJECT, L("readerHighlightsOf", "name" to name)).putExtra(android.content.Intent.EXTRA_TEXT, text), null))
          }
        }
      }
    }
  }
  if (cards) BulkCards(s) { cards = false }
}

@Composable
private fun PageGrid(s: ReaderState, list: List<Int>, state: androidx.compose.foundation.lazy.grid.LazyGridState, modifier: Modifier, go: (Int) -> Unit, title: (Int) -> String? = { null }) {
  val marks = s.document?.bookmarks ?: emptyList()
  LazyVerticalGrid(GridCells.Adaptive(104.dp), modifier, state, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    items(list, { it }) { i ->
      val b by produceState(s.doc.ready(i, 260), i) { if (value == null) value = s.doc.render(i, 260) }
      val label = L("explorePage", "page" to i + 1) + if (i in marks) ", " + L("readerBookmarked") else ""
      Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable { go(i) }.semantics(true) { contentDescription = label; selected = i == s.page }.padding(4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(1 / s.doc.ratio(i)).clip(RoundedCornerShape(8.dp)).background(Color.White).border(if (i == s.page) 3.dp else 1.dp, if (i == s.page) C.sprig else C.line, RoundedCornerShape(8.dp))) {
          Canvas(Modifier.matchParentSize()) { b?.let { drawImage(it.asImageBitmap(), dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Medium) }; for (k in s.printed[i].orEmpty() + s.ink.of(i)) stroke(k, false) }
          if (i in marks) Icon(Icons.Rounded.Bookmark, null, Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp), C.sprig)
        }
        Text(number(i + 1), style = T.footBold, color = if (i == s.page) C.sprig else C.subtle)
        title(i)?.let { Text(it, style = T.foot, color = C.subtle, maxLines = 1, overflow = TextOverflow.Ellipsis) }
      }
    }
  }
}

@Composable
private fun NoteRow(s: ReaderState, n: PdfNotes.Item, go: () -> Unit, close: () -> Unit) {
  val c = LocalContext.current
  ListRowFrame(Modifier, go) {
    if (n.isText) Box(Modifier.size(5.dp, 34.dp).background(inkColor(n.color), CircleShape)) else Icon(Icons.Rounded.Draw, null, Modifier.size(22.dp), inkColor(n.color).let { if (dark(it)) C.text else it })
    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
      Text(if (!n.isText) plural(n.strokes, "readerStrokesOne", "readerStrokes") else n.text.ifEmpty { L("readerNoText") }, style = T.body, color = C.text, maxLines = 5, overflow = TextOverflow.Ellipsis)
      if (n.note.isNotEmpty()) Text(n.note, style = T.sub, color = C.subtle, maxLines = 4, overflow = TextOverflow.Ellipsis)
    }
    RowMenu { shut ->
      if (n.isText) {
        MenuItem(L(if (n.note.isEmpty()) "readerAddNote" else "readerEditNote"), Icons.AutoMirrored.Rounded.StickyNote2) { shut(); s.noting = n }
        if (n.text.isNotEmpty()) {
          MenuItem(L("readerMakeCard"), Icons.Rounded.Style) { shut(); close(); s.card = ReaderState.CardSeed(n.page, n.text, null, n.note, s.place(n)) }
          MenuItem(L("readerCopyText"), Icons.Rounded.ContentCopy) { shut(); c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Sprig", n.text)) }
        }
      }
      MenuItem(L("delete"), Icons.Rounded.Delete, danger = true) { shut(); s.app.haptics.play(Haptics.Event.DELETE); s.ink.delete(n) }
    }
  }
}

@Composable
private fun NoteEditor(s: ReaderState, n: PdfNotes.Item, close: () -> Unit) {
  var text by remember { mutableStateOf(n.note) }
  val focus = remember { androidx.compose.ui.focus.FocusRequester() }
  LaunchedEffect(Unit) { delay(250); runCatching { focus.requestFocus() } }
  Sheet(close) {
    Text(L(if (n.note.isEmpty()) "readerAddNote" else "readerEditNote"), style = T.title2, color = C.text)
    if (n.text.isNotEmpty()) Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
      Box(Modifier.width(4.dp).fillMaxHeight().background(inkColor(n.color), CircleShape))
      Text(n.text, style = T.sub, color = C.subtle, maxLines = 8, overflow = TextOverflow.Ellipsis)
    }
    Field(text, { text = it }, L("readerNotePlaceholder"), Modifier.focusRequester(focus), lines = 4)
    PrimaryButton(L("save"), icon = Icons.Rounded.Check, enabled = text.trim() != n.note) { s.ink.setNote(n, text.trim()); s.app.haptics.play(Haptics.Event.SELECT); close() }
    if (n.note.isNotEmpty()) QuietButton(L("readerDeleteNote"), icon = Icons.Rounded.Delete) { s.ink.setNote(n, ""); close() }
  }
}

/** Many cards at once from the marked text. */
@Composable
private fun BulkCards(s: ReaderState, close: () -> Unit) {
  val app = s.app
  val items = remember { s.ink.notes().filter { it.isText && it.text.isNotEmpty() } }
  val chosen = remember { mutableStateListOf<Int>().apply { addAll(items.indices) } }
  val decks = app.store.decks
  var deck by remember { mutableStateOf(app.prefs.string(READER_DECK).takeIf { app.store.deck(it) != null }) }
  var name by remember { mutableStateOf(s.document?.name ?: "") }
  val source = app.prefs.chosen(READER_SOURCE)?.let { it == "true" || it == "1" } ?: true
  Sheet(close) {
    Text(L("readerMakeCards"), style = T.title2, color = C.text)
    Group(footer = L("readerBulkFooter")) {
      ChoiceRow(L("readerDeck"), decks.map { it.id to it.name } + (null to L("readerNewDeck")), deck, Icons.Rounded.Style) { deck = it }
      Line(56.dp)
      ToggleRow(L("readerIncludeSource"), source, Icons.Rounded.Link) { app.prefs.set(READER_SOURCE, it) }
    }
    if (deck == null) Field(name, { name = it }, L("decksDeckName"), single = true)
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(L("readerBulkChosen", "n" to chosen.size, "total" to items.size), Modifier.weight(1f), style = T.subBold, color = C.subtle)
      val all = chosen.size == items.size
      TextButton({ chosen.clear(); if (!all) chosen.addAll(items.indices) }) { Text(L(if (all) "readerSelectNone" else "readerSelectAll"), style = T.subBold) }
    }
    Group {
      items.forEachIndexed { i, n ->
        if (i > 0) Line()
        val on = i in chosen
        ListRowFrame(Modifier.semantics { selected = on }, { if (!chosen.remove(i)) chosen += i }) {
          PickMark(on)
          Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Text(n.text, style = T.body, color = C.text, maxLines = 4, overflow = TextOverflow.Ellipsis)
            if (n.note.isNotEmpty()) Text(n.note, style = T.sub, color = C.subtle, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(L("explorePage", "page" to n.page + 1), style = T.foot, color = C.subtle)
          }
        }
      }
    }
    PrimaryButton(plural(chosen.size, "readerAddCardOne", "readerAddCards"), icon = Icons.Rounded.Check, enabled = chosen.isNotEmpty() && (deck != null || name.isNotBlank())) {
      val title = s.document?.name ?: ""
      val pairs = PdfNotes.pairs(items.filterIndexed { i, _ -> i in chosen }, source, s::place) { L("readerCardSource", "page" to it + 1, "name" to title) }
      val to = deck
      if (to == null) app.store.createDeck(name.trim(), cards = pairs).let { app.prefs.set(READER_DECK, it.id) } else { app.store.append(pairs, to); app.prefs.set(READER_DECK, to) }
      app.haptics.play(Haptics.Event.CORRECT)
      app.toast(plural(pairs.size, "readerCardsAddedOne", "readerCardsAdded"))
      close()
    }
  }
}

/** A picture card for each cover: the lines around it with the part covered. */
@Composable
private fun CoverCards(s: ReaderState, close: () -> Unit) {
  val app = s.app
  val decks = app.store.decks
  var deck by remember { mutableStateOf(app.prefs.string(READER_DECK).takeIf { app.store.deck(it) != null }) }
  var name by remember { mutableStateOf(s.document?.name ?: "") }
  var busy by remember { mutableStateOf(false) }
  val covers = s.covers
  Sheet(close) {
    Text(L("readerCoverCardsTitle"), style = T.title2, color = C.text)
    Group(header = plural(covers.size, "readerCoverOne", "readerCoverMany"), footer = L("readerCoverCardsFooter")) {
      ChoiceRow(L("readerDeck"), decks.map { it.id to it.name } + (null to L("readerNewDeck")), deck, Icons.Rounded.Style) { deck = it }
    }
    if (deck == null) Field(name, { name = it }, L("decksDeckName"), single = true)
    PrimaryButton(plural(covers.size, "readerAddCardOne", "readerAddCards"), icon = Icons.Rounded.Check, enabled = !busy && covers.isNotEmpty() && (deck != null || name.isNotBlank())) {
      busy = true
      s.scope.launch {
        val pairs = s.cardsOfCovers(covers)
        busy = false
        if (pairs == null) { app.notice = L("error"); return@launch }
        val to = deck
        if (to == null) app.store.createDeck(name.trim(), cards = pairs).let { app.prefs.set(READER_DECK, it.id) } else { app.store.append(pairs, to); app.prefs.set(READER_DECK, to) }
        app.haptics.play(Haptics.Event.CORRECT)
        app.toast(plural(pairs.size, "readerCardsAddedOne", "readerCardsAdded"))
        close()
      }
    }
    QuietButton(L("readerCoverRemoveAll"), danger = true) { s.setCovers(emptyList()); app.haptics.play(Haptics.Event.DELETE); close() }
  }
}

/** A card from marked text or from a framed part of the page. */
@Composable
private fun MakeCard(s: ReaderState, seed: ReaderState.CardSeed, close: () -> Unit) {
  val app = s.app
  val decks = app.store.decks
  var question by remember { mutableStateOf(seed.question) }
  var answer by remember { mutableStateOf(seed.answer) }
  var deck by remember { mutableStateOf(app.prefs.string(READER_DECK).takeIf { app.store.deck(it) != null } ?: decks.firstOrNull()?.id) }
  var name by remember { mutableStateOf(s.document?.name ?: "") }
  var pictureAsks by remember { mutableStateOf(true) }
  val source = app.prefs.chosen(READER_SOURCE)?.let { it == "true" || it == "1" } ?: true
  val cancel = { seed.image?.let { app.store.dropImages(listOf(it)) }; close() }
  Sheet(cancel) {
    Text(L("readerNewCard"), style = T.title2, color = C.text)
    if (seed.image != null) {
      Box(Modifier.fillMaxWidth(), Alignment.Center) { CardImage(seed.image, null, false, 220) }
      Segments(listOf(true to L("readerPictureQuestion"), false to L("readerPictureAnswer")), pictureAsks, Modifier.fillMaxWidth()) { pictureAsks = it }
    }
    Field(question, { question = it }, L("editorQuestion"), lines = 2)
    if (seed.image == null) TextButton({ val q = question; question = answer; answer = q }) { Icon(Icons.Rounded.SwapVert, null, tint = C.sprig); Spacer(Modifier.width(8.dp)); Text(L("readerSwapSides"), style = T.subBold, color = C.sprig) }
    Field(answer, { answer = it }, L("swipeAnswer"), lines = 2)
    Group {
      ChoiceRow(L("readerDeck"), decks.map { it.id to it.name } + (null to L("readerNewDeck")), deck, Icons.Rounded.Style) { deck = it }
      Line(56.dp)
      ToggleRow(L("readerIncludeSource"), source, Icons.Rounded.Link) { app.prefs.set(READER_SOURCE, it) }
    }
    if (deck == null) Field(name, { name = it }, L("decksDeckName"), single = true)
    val picture = seed.image?.let { "![img](cardimg/$it)" }
    val q = listOfNotNull(question.trim().ifEmpty { null }, picture.takeIf { pictureAsks }).joinToString("\n")
    val a = listOfNotNull(answer.trim().ifEmpty { null }, picture.takeIf { !pictureAsks }).joinToString("\n")
    PrimaryButton(L("save"), icon = Icons.Rounded.Check, enabled = q.isNotEmpty() && a.isNotEmpty() && (deck != null || name.isNotBlank())) {
      val end = if (source) "\n\n*" + L("readerCardSource", "page" to seed.page + 1, "name" to (s.document?.name ?: "").replace("*", "")) + "*" else ""
      val pair = CardPair(q, a + end, place = seed.place)
      val to = deck
      if (to == null) app.store.createDeck(name.trim(), cards = listOf(pair)).let { app.prefs.set(READER_DECK, it.id) } else { app.store.append(listOf(pair), to); app.prefs.set(READER_DECK, to) }
      app.haptics.play(Haptics.Event.CORRECT)
      app.toast(plural(1, "readerCardsAddedOne", "readerCardsAdded"))
      close()
    }
  }
}

@Composable
fun ReaderSettingsScreen() {
  val app = LocalApp.current
  val nav = LocalNav.current
  val prefs = app.prefs
  Screen(L("settingsPdfReader"), back = { nav.popBackStack() }) { p ->
    Page(p) {
      Group(footer = L("readerSettingsFooter")) {
        ChoiceRow(L("readerScrolling"), listOf("continuous" to L("readerContinuous"), "paged" to L("readerPageByPage")), if (prefs.string(READER_SCROLL) == "paged") "paged" else "continuous", Icons.Rounded.SwipeVertical) { prefs.set(READER_SCROLL, it) }
        Line(56.dp)
        ChoiceRow(L("readerPageColor"), listOf("normal" to L("readerNormal"), "sepia" to L("readerSepia"), "night" to L("readerNight")), prefs.string(Prefs.READER_APPEARANCE).let { if (it == "sepia" || it == "night") it else "normal" }, Icons.Rounded.InvertColors) { prefs.set(Prefs.READER_APPEARANCE, it) }
        Line(56.dp)
        ChoiceRow(L("readerHighlightColor"), inkColors.map { it.first to L(colorKey(it.first)) }, prefs.string(READER_COLOR).ifEmpty { "green" }, Icons.Rounded.BorderColor) { prefs.set(READER_COLOR, it) }
        if (PdfDoc.hasText) { Line(56.dp); ChoiceRow(L("readerSpeechRate"), speeds.map { it.first to L(speedKey(it.first)) }, prefs.string(READER_SPEED).ifEmpty { "normal" }, Icons.Rounded.RecordVoiceOver) { prefs.set(READER_SPEED, it) } }
      }
      if (isWide()) Group(footer = L("readerSettingsIpadFooter")) {
        ChoiceRow(L("readerTwoPages"), listOf("automatic" to L("readerSpreadAuto"), "always" to L("readerSpreadAlways"), "never" to L("readerSpreadNever")), prefs.string(READER_SPREAD).ifEmpty { "automatic" }, Icons.AutoMirrored.Rounded.MenuBook) { prefs.set(READER_SPREAD, it) }
        Line(56.dp)
        ToggleRow(L("readerCoverAlone"), prefs.chosen(READER_COVER) !in listOf("false", "0"), Icons.Rounded.Book) { prefs.set(READER_COVER, it) }
      }
      Group(header = L("readerSettingsReading"), footer = L("readerSettingsReadingFooter")) { ToggleRow(L("readerShowChapterProgress"), prefs.chosen(READER_CHAPTER) !in listOf("false", "0"), Icons.AutoMirrored.Rounded.Toc) { prefs.set(READER_CHAPTER, it) } }
      Group(header = L("readerSettingsCards")) { ToggleRow(L("readerIncludeSource"), prefs.chosen(READER_SOURCE)?.let { it == "true" || it == "1" } ?: true, Icons.Rounded.Link) { prefs.set(READER_SOURCE, it) } }
    }
  }
}
