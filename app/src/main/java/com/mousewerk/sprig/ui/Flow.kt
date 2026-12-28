package com.mousewerk.sprig.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mousewerk.sprig.app.FlowText
import com.mousewerk.sprig.app.Haptics
import com.mousewerk.sprig.app.PageRect
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.PageFlow
import com.mousewerk.sprig.domain.PageFlow.Kind
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val FLOW_SIZE = "pref.flowSize"
private const val FLOW_FONT = "pref.flowFont"
private const val FLOW_SPACING = "pref.flowSpacing"
private val sizes = listOf(0.8f, 0.9f, 1f, 1.15f, 1.35f, 1.6f, 1.9f)
private val spacings = listOf("tight" to 1.3f, "normal" to 1.5f, "wide" to 1.8f)

private data class Row(val key: String, val page: Int, /** Null where a page begins. */ val block: PageFlow.Block?, val ready: Boolean = true)

/** The document's text in a size that fits the phone, with figures and tables cut out of the page. */
@Composable
fun FlowView(s: ReaderState, source: FlowText, look: String) {
  val app = s.app
  val blocks = remember(source) { mutableStateMapOf<Int, List<PageFlow.Block>>() }
  val rows by remember(source) { derivedStateOf {
    (0 until s.doc.pages).flatMap { p -> val b = blocks[p]; listOf(Row("p$p", p, null, b != null)) + b.orEmpty().mapIndexed { i, block -> Row("$p-$i", p, block) } }
  } }
  val list = rememberLazyListState(s.page)
  val still = reduceMotion
  val loading = remember(source) { HashSet<Int>() }
  suspend fun load(p: Int) { if (p in 0 until s.doc.pages && p !in blocks && loading.add(p)) { blocks[p] = source.blocks(p); loading -= p } }

  // The page a jump goes to must have its text first, or the paragraph can't be found
  LaunchedEffect(s.goTo) {
    val to = s.goTo ?: return@LaunchedEffect
    if (to !in blocks) blocks[to] = source.blocks(to)
    val y = s.hits.getOrNull(s.hit)?.takeIf { it.first == to }?.second?.firstOrNull()?.let { (it.top + it.bottom) / 2 / s.doc.ratio(to) }?.toDouble()
    val at = y?.let { h -> blocks[to]!!.indexOfFirst { it.rect.top <= h && it.rect.bottom > h } } ?: -1
    list.scrollToItem(rows.indexOfFirst { it.key == if (at >= 0) "$to-$at" else "p$to" }.coerceAtLeast(0))
    s.page = to; s.goTo = null
  }
  // Along with the voice, until a finger moves the text
  LaunchedEffect(list) { list.interactionSource.interactions.collect { if (it is androidx.compose.foundation.interaction.DragInteraction.Start) s.following = false } }
  LaunchedEffect(s.mark, s.following) {
    val m = s.mark ?: return@LaunchedEffect
    if (!s.following) return@LaunchedEffect
    load(m.page)
    val i = rows.indexOfFirst { it.page == m.page && it.block == m.block }.takeIf { it >= 0 } ?: return@LaunchedEffect
    val high = list.layoutInfo.viewportSize.height
    val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == i }
    // The sentence's place in a long paragraph, by its share of the text
    fun at(c: Int) = item!!.offset + item.size * c / m.block.text.length.coerceAtLeast(1)
    if (item == null) list.scrollToItem(i, -high * 3 / 10)
    else if (at(m.from) < 0 || at(m.to) > high) { val by = (at(m.from) - high * 0.3f); if (still) list.scrollBy(by) else list.animateScrollBy(by) }
  }
  LaunchedEffect(source) {
    snapshotFlow { list.layoutInfo.visibleItemsInfo.mapNotNull { rows.getOrNull(it.index)?.page }.let { (it.minOrNull() ?: s.page) to (it.maxOrNull() ?: s.page) } }
      .collect { (a, z) -> for (p in listOf(a, z) + (a - 1..z + 2)) s.scope.launch { load(p) } }
  }
  LaunchedEffect(source) {
    snapshotFlow { list.firstVisibleItemIndex }.collect { i -> if (s.goTo == null) rows.getOrNull(i)?.let { s.page = it.page } }
  }

  val size = sizes[(app.prefs.string(FLOW_SIZE).toIntOrNull() ?: 2).coerceIn(sizes.indices)]
  val spacing = spacings.firstOrNull { it.first == app.prefs.string(FLOW_SPACING) }?.second ?: 1.5f
  val family = if (app.prefs.string(FLOW_FONT) == "serif") FontFamily.Serif else FontFamily.Default
  val (paper, ink) = flowColors(look)
  fun style(kind: Kind) = (17 * size * if (kind == Kind.HEADING) 1.25f else 1f).let { sp ->
    TextStyle(ink, sp.sp, if (kind == Kind.HEADING) FontWeight.Bold else FontWeight.Normal, fontFamily = family, lineHeight = (sp * if (kind == Kind.HEADING) 1.3f else spacing).sp,
      hyphens = Hyphens.Auto, lineBreak = LineBreak.Paragraph, textIndent = if (kind == Kind.ITEM) TextIndent(0.sp, (sp * 1.1f).sp) else null)
  }
  /** The block whose words are selected. */
  var chosen by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(s.picked) { if (s.picked == null) chosen = null }

  CompositionLocalProvider(LocalTextToolbar provides Silent) {
    LazyColumn(Modifier.fillMaxSize().background(paper).pointerInput(Unit) {
      // A short touch shows or hides the bars, unless it ends a selection
      awaitEachGesture {
        val down = awaitFirstDown(false, PointerEventPass.Initial)
        val had = s.picked != null
        while (true) {
          val c = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id } ?: break
          if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) break
          if (!c.pressed) { if (c.uptimeMillis - down.uptimeMillis < 250) { if (had) s.picked = null else if (!s.reading) s.chrome = !s.chrome }; break }
        }
      }
    }, list, PaddingValues(bottom = 80.dp), horizontalAlignment = Alignment.CenterHorizontally) {
      items(rows.size, { rows[it].key }, { rows[it].block?.kind?.let { k -> if (k == Kind.CUTOUT) 1 else 2 } ?: 0 }) { i ->
        val row = rows[i]
        val wide = Modifier.widthIn(max = Dim.readable).fillMaxWidth().padding(horizontal = 20.dp)
        val b = row.block
        when {
          b == null -> {
            val label = L("explorePage", "page" to row.page + 1)
            Row(wide.padding(top = 14.dp, bottom = if (row.ready) 8.dp else 420.dp).semantics(true) { contentDescription = label }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
              HorizontalDivider(Modifier.weight(1f), color = ink.copy(alpha = 0.16f))
              Text("${row.page + 1}", style = T.small, color = ink.copy(alpha = 0.66f))
            }
          }
          b.kind == Kind.CUTOUT -> CutOut(s, b, look, wide.padding(vertical = 10.dp))
          else -> FlowBlock(s, row.page, b, style(b.kind), ink, chosen == row.key, { chosen = row.key }, wide.padding(vertical = 7.dp).then(if (b.kind == Kind.HEADING) Modifier.semantics { heading() } else Modifier))
        }
      }
    }
  }
}

/** Paper and ink of the reading mode in the page's colours. */
private fun flowColors(look: String) = when (look) { "night" -> Color(0xFF141414) to Color(0xFFE4E4E4); "sepia" -> Color(0xFFF6ECD6) to Color(0xFF2B2318); else -> Color.White to Color(0xFF161616) }

/** The words' own menu stays away: the reader has its own below. */
private object Silent : TextToolbar {
  override val status = TextToolbarStatus.Hidden
  override fun hide() {}
  override fun showMenu(rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?, onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?) {}
}

@Composable
private fun FlowBlock(s: ReaderState, page: Int, b: PageFlow.Block, style: TextStyle, ink: Color, chosen: Boolean, choose: () -> Unit, modifier: Modifier) {
  val pages = b.pieces.map { it.page }.distinct()
  val marks = pages.map { s.ink.of(it) to s.printed[it] }
  val read = s.mark?.takeIf { it.block == b }
  val accent = C.sprig
  val text = remember(b, marks, ink, read) { marked(s, b, ink, read, accent) }
  var layout by remember { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
  var range by remember(b) { mutableStateOf(TextRange.Zero) }
  var job by remember { mutableStateOf<Job?>(null) }
  LaunchedEffect(chosen) { if (!chosen) range = TextRange(range.max) }
  BasicTextField(TextFieldValue(text, range), { v ->
    if (v.selection == range) return@BasicTextField
    range = v.selection
    if (!range.collapsed) {
      choose()
      job?.cancel()
      job = s.scope.launch { s.pick(PageFlow.places(b, range.min, range.max)) }
    }
  }, modifier.then(if (!s.reading) Modifier else Modifier.pointerInput(b) {
    awaitEachGesture {
      val down = awaitFirstDown(false, PointerEventPass.Initial)
      while (true) {
        val c = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id } ?: break
        if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) break
        if (!c.pressed) { if (c.uptimeMillis - down.uptimeMillis < 250) layout?.getOffsetForPosition(c.position)?.let { at -> s.readFrom(page, { if (it == b) at else null }) {} }; break }
      }
    }
  }), onTextLayout = { layout = it }, readOnly = true, textStyle = style, cursorBrush = SolidColor(Color.Transparent))
}

/** The block's text with what is marked in it. */
private fun marked(s: ReaderState, b: PageFlow.Block, ink: Color, read: ReaderState.ReadingMark?, accent: Color) = AnnotatedString.Builder(b.text).apply {
  for (p in b.pieces) {
    val ratio = s.doc.ratio(p.page)
    for (m in s.ink.of(p.page) + s.printed[p.page].orEmpty()) if (m.isText) for (r in m.points.chunked(4)) {
      if (r.size < 4) continue
      val (from, to) = p.line.covered(PageFlow.Rect(r[0].toDouble(), r[1].toDouble() / ratio, r[2].toDouble(), r[3].toDouble() / ratio)) ?: continue
      val a = p.at + from; val z = p.at + minOf(to, p.length)
      val color = inkColor(m.color).let { if (it.red + it.green + it.blue < 0.4f) ink else it }
      if (a < z && z <= b.text.length) addStyle(when (m.kind) { "underline" -> SpanStyle(textDecoration = TextDecoration.Underline); "strike" -> SpanStyle(textDecoration = TextDecoration.LineThrough); else -> SpanStyle(background = color.copy(alpha = 0.34f)) }, a, z)
    }
  }
  if (read != null && read.to <= b.text.length) addStyle(SpanStyle(background = accent.copy(alpha = 0.25f)), read.from, read.to)
}.toAnnotatedString()

/** A figure or table as it is on the page; a touch opens the page there. */
@Composable
private fun CutOut(s: ReaderState, b: PageFlow.Block, look: String, modifier: Modifier) {
  val ratio = s.doc.ratio(b.page)
  val picture by produceState<Bitmap?>(null, b) { value = s.doc.crop(b.page, PageRect(b.rect.left.toFloat(), b.rect.top.toFloat() * ratio, b.rect.right.toFloat(), b.rect.bottom.toFloat() * ratio)) }
  val label = L("flowFigure", "page" to b.page + 1)
  Box(modifier.aspectRatio((b.rect.width / (b.rect.height * ratio)).toFloat().coerceIn(0.33f, 20f)).clickable(onClickLabel = L("flowOpenPage")) { s.page = b.page; s.setFlow(false); s.chrome = true }.semantics { contentDescription = label }) {
    picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, colorFilter = pageFilter(look)) }
  }
}

/** Text size, spacing and font of the reading mode. */
@Composable
fun FlowSettings(s: ReaderState, close: () -> Unit) = Sheet(close) {
  val prefs = s.app.prefs
  val size = (prefs.string(FLOW_SIZE).toIntOrNull() ?: 2).coerceIn(sizes.indices)
  fun step(by: Int) { prefs.set(FLOW_SIZE, "${(size + by).coerceIn(sizes.indices)}"); s.app.haptics.play(Haptics.Event.SELECT) }
  Text(L("flowSettings"), style = T.head, color = C.text)
  Spacer(Modifier.height(12.dp))
  Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
    IconBtn(Icons.Rounded.TextDecrease, L("flowSmaller"), enabled = size > 0, tint = if (size > 0) C.sprig else C.track) { step(-1) }
    for (i in sizes.indices) Box(Modifier.weight(1f).height(5.dp).background(if (i <= size) C.sprig else C.track, CircleShape))
    IconBtn(Icons.Rounded.TextIncrease, L("flowLarger"), enabled = size < sizes.lastIndex, tint = if (size < sizes.lastIndex) C.sprig else C.track) { step(1) }
  }
  Spacer(Modifier.height(8.dp))
  Group {
    ChoiceRow(L("flowFont"), listOf("system" to L("flowSans"), "serif" to L("flowSerif")), prefs.string(FLOW_FONT).ifEmpty { "system" }) { prefs.set(FLOW_FONT, it) }
    Line()
    ChoiceRow(L("flowSpacing"), listOf("tight" to L("flowTight"), "normal" to L("flowNormal"), "wide" to L("flowWide")), prefs.string(FLOW_SPACING).ifEmpty { "normal" }) { prefs.set(FLOW_SPACING, it) }
  }
}
