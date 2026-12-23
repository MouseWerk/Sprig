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
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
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
import com.mousewerk.sprig.app.Stroke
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
const val READER_SPEED = "pref.readerSpeechRate"
private const val READER_DECK = "pref.readerCardDeck"

/** Marker and pen colours, the same names as on iOS. */
val inkColors = listOf("green" to Color(0xFF3FA37C), "blue" to Color(0xFF3B82D6), "pink" to Color(0xFFE0608A), "purple" to Color(0xFF8E62D0), "yellow" to Color(0xFFF2C200))
private val black = Color(0xFF14201B)
private fun inkColor(name: String) = inkColors.firstOrNull { it.first == name }?.second ?: black
private fun colorKey(name: String) = "readerColor" + name.replaceFirstChar { it.uppercase() }

enum class Tool { PEN, MARKER, ERASER }

private val speeds = listOf("slow" to 0.8f, "normal" to 1f, "fast" to 1.25f, "faster" to 1.5f)
private fun speedKey(id: String) = when (id) { "slow" -> "readerRateSlow"; "fast" -> "readerRateFast"; "faster" -> "readerRateFaster"; else -> "readerRateNormal" }

/** Everything the open document knows while it is on screen. */
@Stable
class ReaderState(val app: AppModel, val id: String, val doc: PdfDoc, val ink: Ink, val scope: CoroutineScope, start: Int) {
  var page by mutableIntStateOf(start)
  /** A page to jump to; the view goes there and clears it. */
  var goTo by mutableStateOf<Int?>(null)
  var chrome by mutableStateOf(true)
  var zoom by mutableFloatStateOf(1f)
  var x by mutableFloatStateOf(0f)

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

  class CardSeed(val page: Int, val question: String, val image: String?)

  val document: Document? get() = app.store.document(id)

  fun jump(to: Int) { goTo = to.coerceIn(0, doc.pages - 1) }

  /** Keeps the place; other changes to the document (name, bookmarks) stay untouched. */
  fun savePlace() { document?.let { if (it.page != page || it.totalPages != doc.pages || it.lastReadAt == null) app.store.save(it.copy(page = page, totalPages = doc.pages, lastReadAt = Instant.now())) } }

  fun toggleBookmark() {
    val d = document ?: return
    val on = page in d.bookmarks
    app.haptics.play(Haptics.Event.SELECT)
    app.store.save(d.copy(bookmarks = if (on) d.bookmarks - page else (d.bookmarks + page).sorted()))
    app.toast(L(if (on) "readerBookmarkRemoved" else "readerBookmarkAdded"))
  }

  fun mark(page: Int, s: PdfDoc.Selection) {
    ink.change(page, ink.of(page) + Stroke("rects", color, 0f, s.rects.flatMap { listOf(it.left, it.top, it.right, it.bottom) }))
    app.store.bump { it.copy(highlights = it.highlights + 1) }
    app.haptics.play(Haptics.Event.SELECT)
    picked = null
  }

  fun cut(page: Int, r: PageRect) {
    area = false
    scope.launch {
      val b = doc.crop(page, r) ?: return@launch
      val name = withContext(Dispatchers.IO) { val out = ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, 88, out); runCatching { app.files.addImage(out.toByteArray(), "area.jpg") }.getOrNull() }
      if (name == null) app.notice = L("error") else card = CardSeed(page, "", name)
    }
  }

  fun readAloud() {
    if (!PdfDoc.hasText) return
    reading = true
    readJob = scope.launch {
      var at = page
      var silent = 0
      app.store.bump { it.copy(readAlouds = it.readAlouds + 1) }
      while (reading && at < doc.pages) {
        val text = doc.text(at).replace(Regex("-\\n(?=\\p{Ll})"), "").replace('\n', ' ')
        if (at != page) jump(at)
        if (text.isBlank()) { if (++silent > 3) break; at++; continue }
        silent = 0
        val language = LanguageGuess.of(listOf(text))
        val rate = speeds.firstOrNull { it.first == app.prefs.string(READER_SPEED) }?.second ?: 1f
        var good = true
        // The voice takes a few thousand letters at a time
        for (part in sentences(text)) { val ok = kotlinx.coroutines.CompletableDeferred<Boolean>(); app.voice.speak(part, language, rate) { ok.complete(it) }; if (!ok.await()) { good = false; break } }
        if (!good) break
        at++
      }
      reading = false
    }
  }

  fun stopReading() { reading = false; readJob?.cancel(); app.voice.stop() }

  private fun sentences(text: String): List<String> {
    val out = ArrayList<String>(); val now = StringBuilder()
    for (s in text.split(Regex("(?<=[.!?])\\s+"))) for (part in s.chunked(1500)) { if (now.length + part.length > 1500) { out += now.toString(); now.clear() }; now.append(part).append(' ') }
    if (now.isNotBlank()) out += now.toString()
    return out
  }
}

@Composable
fun ReaderScreen(id: String) {
  val app = LocalApp.current
  val nav = LocalNav.current
  val scope = rememberCoroutineScope()
  val d = app.store.document(id)
  if (d == null) { LaunchedEffect(Unit) { nav.popBackStack() }; return }
  val opened by produceState<Any?>(null, id) {
    val ink = Ink(app, d.fileName)
    value = try {
      withContext(Dispatchers.IO) { ink.load() }
      val doc = PdfDoc.open(File(app.files.library, d.fileName))
      ReaderState(app, id, doc, ink, scope, d.page.coerceIn(0, maxOf(0, doc.pages - 1)))
    } catch (e: PdfDoc.Failure) { e.problem }
  }
  DisposableEffect(opened) { val s = opened; onDispose { if (s is ReaderState) { s.stopReading(); s.savePlace(); s.doc.close() } } }
  when (val s = opened) {
    is ReaderState -> Reader(s)
    is PdfDoc.Problem -> Screen(d.name, back = { nav.popBackStack() }) { p ->
      Box(Modifier.fillMaxSize().padding(p), Alignment.Center) {
        when (s) {
          PdfDoc.Problem.MISSING -> Empty(Icons.Rounded.SearchOff, L("readerMissingTitle"), L("readerMissingMessage"))
          PdfDoc.Problem.LOCKED -> Empty(Icons.Rounded.Lock, L("readerLockedTitle"), L("readerLockedAndroid"))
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
  val paged = app.prefs.string(READER_SCROLL) == "paged"
  var panel by remember { mutableStateOf(false) }
  var ask by remember { mutableStateOf(false) }
  KeepAwake()
  LaunchedEffect(Unit) { if (s.page > 0) app.toast(L("pdfResumedOnPage", "n" to s.page + 1)); s.document?.let { app.store.save(it.copy(lastReadAt = Instant.now(), totalPages = s.doc.pages)) } }
  LaunchedEffect(s.page) { delay(700); s.savePlace() }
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
            Text(L("readerPageOf", "page" to s.page + 1, "total" to s.doc.pages), style = T.foot, color = C.subtle, maxLines = 1)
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
              MenuItem(L("readerCardFromArea"), Icons.Rounded.Crop) { menu = false; s.tool = null; s.picked = null; s.area = true }
              MenuItem(L("readerShare"), Icons.Rounded.Share) { menu = false; s.document?.let { app.sharePdf(c, it) } }
              HorizontalDivider(color = C.line)
              for ((v, key) in listOf("continuous" to "readerContinuous", "paged" to "readerPageByPage")) MenuItem(L(key), if (paged == (v == "paged")) Icons.Rounded.Check else null) { menu = false; s.goTo = s.page; s.zoom = 1f; s.x = 0f; app.prefs.set(READER_SCROLL, v) }
              HorizontalDivider(color = C.line)
              for ((v, key) in listOf("normal" to "readerNormal", "sepia" to "readerSepia", "night" to "readerNight")) MenuItem(L(key), if (look == v) Icons.Rounded.Check else null) { menu = false; app.prefs.set(Prefs.READER_APPEARANCE, if (v == "normal") "original" else v) }
            }
          }
        }
      }
    }
    Box(Modifier.weight(1f).fillMaxWidth().background(ground).clipToBounds()) {
      if (s.doc.pages > 0) { if (paged) PagedView(s, look) else ScrollView(s, look) }
      if (s.area) Text(L("readerAreaHint"), Modifier.align(Alignment.TopCenter).padding(12.dp).background(C.raised, CircleShape).padding(horizontal = 18.dp, vertical = 10.dp), style = T.subBold, color = C.text)
      s.picked?.let { (page, sel) -> SelectionTools(Modifier.align(Alignment.BottomCenter).padding(12.dp), s, page, sel) }
      if (s.reading) Row(Modifier.align(Alignment.BottomCenter).padding(12.dp).background(C.raised, CircleShape).padding(start = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Wave(Modifier.size(22.dp)); Text(L("readerReadAloud"), style = T.subBold, color = C.text); IconBtn(Icons.Rounded.Stop, L("readerStopReading"), tint = C.sprig) { s.stopReading() }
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
          if (s.doc.pages > 1) Slider(drag ?: s.page.toFloat(), { drag = it }, Modifier.weight(1f).semantics { contentDescription = label; stateDescription = where }, valueRange = 0f..(s.doc.pages - 1).toFloat(), onValueChangeFinished = { drag?.let { s.jump(it.roundToInt()) }; drag = null })
          else Spacer(Modifier.weight(1f))
          IconBtn(Icons.Rounded.Draw, L("readerMarkup"), tint = C.sprig) { s.picked = null; s.area = false; s.tool = Tool.MARKER }
        }
      }
    }
  }
  if (panel) Panels(s) { panel = false }
  if (ask) {
    var text by remember { mutableStateOf("") }
    val n = text.toIntOrNull()
    Ask(L("pdfJumpToPage"), null, L("pdfGo"), close = { ask = false }, enabled = n != null && n in 1..s.doc.pages, content = { Field(text, { text = it.filter(Char::isDigit).take(6) }, "1 – ${s.doc.pages}", single = true, options = KeyboardOptions(keyboardType = KeyboardType.Number)) }) { s.jump(n!! - 1) }
  }
  s.card?.let { MakeCard(s, it) { s.card = null } }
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
    list.requestScrollToItem(item.index, ((at.y - item.offset) * f - at.y - pan.y).roundToInt())
  }
  LaunchedEffect(s.goTo) { s.goTo?.let { list.scrollToItem(it); s.page = it; s.goTo = null } }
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
        val to = if (s.zoom > 1.05f) 1f else 2.4f
        scope.launch { val a = Animatable(s.zoom); var last = s.zoom; a.animateTo(to, tween(260)) { zoomBy(value / last, at, Offset.Zero); last = value } }
      }, onTap = { if (s.picked != null) s.picked = null else s.chrome = !s.chrome })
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

/** One page at a time, turned like a book. */
@Composable
private fun PagedView(s: ReaderState, look: String) = BoxWithConstraints(Modifier.fillMaxSize()) {
  val wide = constraints.maxWidth.toFloat(); val high = constraints.maxHeight.toFloat()
  val pager = rememberPagerState(s.page) { s.doc.pages }
  val scope = rememberCoroutineScope()
  var y by remember { mutableFloatStateOf(0f) }
  val still = reduceMotion
  LaunchedEffect(s.goTo) { s.goTo?.let { if (still || kotlin.math.abs(it - pager.currentPage) > 3) pager.scrollToPage(it) else pager.animateScrollToPage(it); s.page = it; s.goTo = null } }
  LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { if (it != s.page || s.zoom != 1f) { s.zoom = 1f; s.x = 0f; y = 0f }; if (s.goTo == null) s.page = it } }
  fun fit(i: Int) = minOf(wide, high / s.doc.ratio(i))
  fun limit() { val w = fit(s.page) * s.zoom; val h = w * s.doc.ratio(s.page); val a = maxOf(0f, (w - wide) / 2); val b = maxOf(0f, (h - high) / 2); s.x = s.x.coerceIn(-a, a); y = y.coerceIn(-b, b) }
  fun zoomBy(factor: Float, at: Offset, pan: Offset) {
    val new = (s.zoom * factor).coerceIn(1f, 5f); val f = new / s.zoom
    val cx = at.x - wide / 2; val cy = at.y - high / 2
    s.x = cx - (cx - s.x) * f + pan.x; y = cy - (cy - y) * f + pan.y; s.zoom = new
    limit()
  }
  HorizontalPager(pager, Modifier.fillMaxSize()
    .twoFingers { z, at, pan -> zoomBy(z, at, pan) }
    .pointerInput(s.tool, s.area, wide, high) {
      if (s.tool != null || s.area) return@pointerInput
      detectTapGestures(onDoubleTap = { at ->
        val to = if (s.zoom > 1.05f) 1f else 2.4f
        scope.launch { val a = Animatable(s.zoom); var last = s.zoom; a.animateTo(to, tween(260)) { zoomBy(value / last, at, Offset.Zero); last = value } }
      }, onTap = { at ->
        if (s.picked != null) s.picked = null
        else if (s.zoom == 1f && at.x < size.width * 0.18f && s.page > 0) s.jump(s.page - 1)
        else if (s.zoom == 1f && at.x > size.width * 0.82f && s.page < s.doc.pages - 1) s.jump(s.page + 1)
        else s.chrome = !s.chrome
      })
    }
    .then(if (s.zoom > 1f && s.tool == null && !s.area) Modifier.pointerInput(wide, high) { detectDragGestures { change, d -> change.consume(); s.x += d.x; y += d.y; limit() } } else Modifier),
    userScrollEnabled = s.zoom == 1f && s.tool == null && !s.area, key = { it }) { i ->
    val here = i == s.page
    Box(Modifier.fillMaxSize().clipToBounds(), Alignment.Center) {
      val w = fit(i) * if (here) s.zoom else 1f
      PageView(s, i, w, look, Modifier.layout { m, k ->
        val p = m.measure(Constraints())
        layout(k.maxWidth, k.maxHeight) { p.place(((k.maxWidth - p.width) / 2 + if (here) s.x else 0f).roundToInt(), ((k.maxHeight - p.height) / 2 + if (here) y else 0f).roundToInt()) }
      })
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

@Composable
private fun PageView(s: ReaderState, i: Int, wide: Float, look: String, modifier: Modifier) {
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
    .then(if (s.tool != null) Modifier.drawInk(s, i, live) else if (s.area) Modifier.pointerInput(i) {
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
      bitmap?.let { drawImage(it.asImageBitmap(), dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), colorFilter = if (look == "night") invert else if (look == "sepia") sepia else null, filterQuality = FilterQuality.Medium) }
      for (stroke in s.ink.of(i)) stroke(stroke, look == "night")
      val tool = s.tool
      if (live.size >= 2 && (tool == Tool.PEN || tool == Tool.MARKER)) stroke(Stroke(if (tool == Tool.PEN) "pen" else "marker", s.color, widthOf(tool), live.toList()), look == "night")
      s.hits.forEachIndexed { n, (page, rects) -> if (page == i) for (r in rects) drawRect(accent.copy(alpha = if (n == s.hit) 0.45f else 0.18f), Offset(r.left * size.width, r.top * size.width), Size((r.right - r.left) * size.width, (r.bottom - r.top) * size.width)) }
      s.picked?.let { (page, sel) -> if (page == i) for (r in sel.rects) drawRect(Color(0xFF3B82D6).copy(alpha = 0.3f), Offset(r.left * size.width, r.top * size.width), Size((r.right - r.left) * size.width, (r.bottom - r.top) * size.width)) }
      frame?.let { drawRect(accent.copy(alpha = 0.15f), it.topLeft, it.size); drawRect(accent, it.topLeft, it.size, style = Line2(2.dp.toPx())) }
    }
    if (bitmap == null) CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), color = C.sprig, strokeWidth = 3.dp)
  }
}

private fun widthOf(t: Tool) = if (t == Tool.MARKER) 0.026f else 0.0045f

private fun DrawScope.stroke(s: Stroke, night: Boolean) {
  val w = size.width
  val color = inkColor(s.color).let { if (night && it == black) Color.White else it }
  if (s.kind == "rects") { for (r in s.points.chunked(4)) if (r.size == 4) drawRect(color.copy(alpha = 0.34f), Offset(r[0] * w, r[1] * w), Size((r[2] - r[0]) * w, (r[3] - r[1]) * w)); return }
  val path = Path()
  val p = s.points
  path.moveTo(p[0] * w, p[1] * w)
  if (p.size < 4) path.lineTo(p[0] * w + 0.1f, p[1] * w)
  var k = 2
  while (k + 1 < p.size) { val x = p[k - 2] * w; val y = p[k - 1] * w; path.quadraticTo(x, y, (x + p[k] * w) / 2, (y + p[k + 1] * w) / 2); k += 2 }
  path.lineTo(p[p.size - 2] * w, p[p.size - 1] * w)
  drawPath(path, if (s.kind == "marker") color.copy(alpha = 0.34f) else color, style = Line2(s.width * w, cap = if (s.kind == "marker") StrokeCap.Square else StrokeCap.Round, join = StrokeJoin.Round))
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
      left = left.filterNot { k -> if (k.kind == "rects") k.points.chunked(4).any { x in it[0]..it[2] && y in it[1]..it[3] } else k.points.chunked(2).any { hypot(it[0] - x, it[1] - y) < 0.018f + k.width / 2 } }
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
private fun MarkupBar(s: ReaderState) = Column(Modifier.widthIn(max = Dim.readable).fillMaxWidth().padding(vertical = 6.dp)) {
  Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
    for ((t, icon, key) in listOf(Triple(Tool.MARKER, Icons.Rounded.BorderColor, "readerHighlight"), Triple(Tool.PEN, Icons.Rounded.Edit, "readerPen"), Triple(Tool.ERASER, Icons.Rounded.AutoFixNormal, "readerEraser"))) {
      val on = s.tool == t
      IconBtn(icon, L(key), Modifier.semantics { selected = on }.background(if (on) C.sprigFill else Color.Transparent, CircleShape), tint = if (on) C.sprig else C.subtle) { s.tool = t }
    }
    Spacer(Modifier.width(6.dp))
    for ((name, color) in listOf("black" to (if (C.dark) Color.White else black)) + inkColors) {
      val on = s.color == name
      val label = L(colorKey(name))
      Box(Modifier.size(48.dp).clip(CircleShape).clickable { s.color = name; if (name != "black") s.app.prefs.set(READER_COLOR, name); if (s.tool == Tool.ERASER) s.tool = Tool.PEN }.semantics { contentDescription = label; selected = on }, Alignment.Center) {
        Box(Modifier.size(if (on) 32.dp else 26.dp).border(if (on) 3.dp else 0.dp, if (on) C.sprig else Color.Transparent, CircleShape).padding(if (on) 6.dp else 0.dp).background(color, CircleShape))
      }
    }
  }
  Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    IconBtn(Icons.AutoMirrored.Rounded.Undo, L("readerUndo"), enabled = s.ink.canUndo, tint = if (s.ink.canUndo) C.sprig else C.track) { s.ink.undo()?.let { if (it != s.page) s.jump(it) } }
    IconBtn(Icons.AutoMirrored.Rounded.Redo, L("readerRedo"), enabled = s.ink.canRedo, tint = if (s.ink.canRedo) C.sprig else C.track) { s.ink.redo()?.let { if (it != s.page) s.jump(it) } }
    Text(L("readerTwoFingers"), Modifier.weight(1f).padding(horizontal = 6.dp), style = T.small, color = C.subtle)
    TextButton({ s.tool = null }) { Text(L("swipeDone"), style = T.bodyBold, color = C.sprig) }
  }
}

@Composable
private fun SelectionTools(modifier: Modifier, s: ReaderState, page: Int, sel: PdfDoc.Selection) {
  val c = LocalContext.current
  Row(modifier.background(C.raised, RoundedCornerShape(22.dp)).border(1.dp, C.line, RoundedCornerShape(22.dp)).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    for ((key, icon, work) in listOf(
      Triple("readerHighlight", Icons.Rounded.BorderColor) { s.mark(page, sel) },
      Triple("readerMakeCard", Icons.Rounded.Style) { s.card = ReaderState.CardSeed(page, sel.text.replace(Regex("-\\n(?=\\p{Ll})"), "").replace('\n', ' '), null); s.picked = null },
      Triple("readerCopyText", Icons.Rounded.ContentCopy) { c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Sprig", sel.text)); s.picked = null }))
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

/** Small pages, bookmarks, and everything that was marked. */
@Composable
private fun Panels(s: ReaderState, close: () -> Unit) = Sheet(close, scroll = false) {
  var tab by remember { mutableIntStateOf(0) }
  Segments(listOf(0 to L("readerPages"), 1 to L("readerBookmarks"), 2 to L("readerMarkup")), tab, Modifier.fillMaxWidth()) { tab = it }
  val marks = s.document?.bookmarks ?: emptyList()
  val list = when (tab) { 0 -> (0 until s.doc.pages).toList(); 1 -> marks; else -> s.ink.pages.keys.sorted() }
  if (list.isEmpty()) Empty(if (tab == 1) Icons.Rounded.BookmarkBorder else Icons.Rounded.BorderColor, L(if (tab == 1) "readerNoBookmarks" else "readerNoNotes"), L(if (tab == 1) "readerNoBookmarksMessage" else "readerNoMarkupAndroid"))
  else {
    val grid = rememberLazyGridState(if (tab == 0) maxOf(0, s.page - 3) else 0)
    key(tab) {
      LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxWidth().heightIn(max = 560.dp), if (tab == 0) grid else rememberLazyGridState(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items(list, { it }) { i ->
          val b by produceState(s.doc.ready(i, 260), i) { if (value == null) value = s.doc.render(i, 260) }
          val label = L("explorePage", "page" to i + 1)
          Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable { close(); s.jump(i) }.semantics(true) { contentDescription = label; selected = i == s.page }.padding(4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().aspectRatio(1 / s.doc.ratio(i)).clip(RoundedCornerShape(8.dp)).background(Color.White).border(if (i == s.page) 3.dp else 1.dp, if (i == s.page) C.sprig else C.line, RoundedCornerShape(8.dp))) {
              Canvas(Modifier.matchParentSize()) { b?.let { drawImage(it.asImageBitmap(), dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Medium) }; for (k in s.ink.of(i)) stroke(k, false) }
              if (i in marks) Icon(Icons.Rounded.Bookmark, null, Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp), C.sprig)
            }
            Text(number(i + 1), style = T.footBold, color = if (i == s.page) C.sprig else C.subtle)
          }
        }
      }
    }
  }
}

/** A card from marked text or from a framed part of the page. */
@Composable
private fun MakeCard(s: ReaderState, seed: ReaderState.CardSeed, close: () -> Unit) {
  val app = s.app
  val decks = app.store.decks
  var question by remember { mutableStateOf(seed.question) }
  var answer by remember { mutableStateOf("") }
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
      val pair = CardPair(q, a + end)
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
        ChoiceRow(L("readerPageColor"), listOf("normal" to L("readerNormal"), "sepia" to L("readerSepia"), "night" to L("readerNight")), prefs.string(Prefs.READER_APPEARANCE).let { if (it == "sepia" || it == "night") it else "normal" }, Icons.Rounded.InvertColors) { prefs.set(Prefs.READER_APPEARANCE, if (it == "normal") "original" else it) }
        Line(56.dp)
        ChoiceRow(L("readerHighlightColor"), inkColors.map { it.first to L(colorKey(it.first)) }, prefs.string(READER_COLOR).ifEmpty { "green" }, Icons.Rounded.BorderColor) { prefs.set(READER_COLOR, it) }
        if (PdfDoc.hasText) { Line(56.dp); ChoiceRow(L("readerSpeechRate"), speeds.map { it.first to L(speedKey(it.first)) }, prefs.string(READER_SPEED).ifEmpty { "normal" }, Icons.Rounded.RecordVoiceOver) { prefs.set(READER_SPEED, it) } }
      }
      Group(header = L("readerSettingsCards")) { ToggleRow(L("readerIncludeSource"), prefs.chosen(READER_SOURCE)?.let { it == "true" || it == "1" } ?: true, Icons.Rounded.Link) { prefs.set(READER_SOURCE, it) } }
    }
  }
}
