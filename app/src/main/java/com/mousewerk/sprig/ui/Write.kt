package com.mousewerk.sprig.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.app.Haptics
import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/** What is written on the sheet. */
@Stable
private class InkSheet {
  val strokes = mutableStateListOf<List<Offset>>()
  /** The line being drawn; [drawn] counts its points, so the sheet draws again. */
  val line = ArrayList<Offset>()
  var drawn by mutableIntStateOf(0)

  fun start(at: Offset) { line.clear(); line += at; drawn = 1 }
  fun to(at: Offset) { if (at != line.lastOrNull()) { line += at; drawn = line.size } }
  fun end(keep: Boolean) { if (keep && line.isNotEmpty()) strokes += line.toList(); line.clear(); drawn = 0 }
  fun undo() { strokes.removeLastOrNull() }
  fun clear() { strokes.clear(); end(false) }
}

/** A line through the middles between its points, so it has no corners. */
private fun DrawScope.ink(p: List<Offset>, color: Color, width: Float) {
  if (p.isEmpty()) return
  if (p.size == 1 || p.all { (it - p[0]).getDistance() < 1f }) { drawCircle(color, width * 0.6f, p[0]); return }
  val path = Path().apply {
    moveTo(p[0].x, p[0].y)
    for (i in 1 until p.size - 1) quadraticTo(p[i].x, p[i].y, (p[i].x + p[i + 1].x) / 2, (p[i].y + p[i + 1].y) / 2)
    lineTo(p.last().x, p.last().y)
  }
  drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private class WriteItem(val card: Card, val reversed: Boolean) {
  val front get() = if (reversed) card.answer else card.question
  val back get() = if (reversed) card.question else card.answer
}

/** Due cards first, then the rest of the deck, until the round is full. */
private fun writeItems(store: Store, deck: Deck, n: Int): List<WriteItem> {
  fun usable(c: Card) = c.question.isNotBlank() && c.answer.isNotBlank()
  val due = store.dueByPriority(deck.id, n).filter(::usable).shuffled()
  val ids = due.map { it.uid }.toSet()
  return (due + if (due.size >= n) emptyList() else store.studyCards(deck.id).filter { it.uid !in ids && usable(it) }.shuffled()).take(n)
    .map { WriteItem(it, deck.direction == StudyDirection.REVERSED || deck.direction == StudyDirection.MIXED && Random.nextBoolean()) }
}

/** Write: answer with finger or pen, then compare and grade yourself. Nothing is recognised or stored. */
@Composable
fun WriteStudy(deck: Deck, close: () -> Unit) {
  val app = LocalApp.current
  val store = app.store
  var round by remember { mutableIntStateOf(0) }
  val items = remember(round) { store.roundStarts(); writeItems(store, deck, app.prefs.int(Prefs.SESSION_LENGTH)) }
  var index by remember(round) { mutableIntStateOf(0) }
  var shown by remember(round) { mutableStateOf(false) }
  var known by remember(round) { mutableIntStateOf(0) }
  var done by remember(round) { mutableStateOf(false) }
  val clock = remember(round) { StudyClock() }
  val sheet = remember(round) { InkSheet() }
  val toasts = remember { Toasts() }
  val languages by remember { lazy { app.languages(deck, store.cards(deck.id)) } }
  LaunchedEffect(round, index, shown, done) { if (!done) items.getOrNull(index)?.let { app.autoplay(if (shown) it.back else it.front) { if (shown == it.reversed) languages.first else languages.second } } }
  Screen(deck.name, back = close, close = true, subtitle = if (done || items.isEmpty()) null else L("swipeProgress", "n" to index + 1, "total" to items.size)) { p ->
    if (items.isEmpty()) { Box(Modifier.fillMaxSize().padding(p), Alignment.Center) { Empty(Icons.Rounded.Draw, L("deckDetailsNoCardsToStudy")) }; return@Screen }
    if (done) {
      val pct = Srs.jsRound(known.toDouble() / items.size * 100).toInt()
      RoundResult(p, pct, L("gapsResult", "n" to known, "total" to items.size), L(if (pct >= 80) "quizExcellent" else if (pct >= 50) "quizNiceKeepPracticing" else "quizKeepAtIt"), { round++ }, close)
      return@Screen
    }
    val item = items[index]
    fun grade(g: Int) {
      app.haptics.play(if (g >= 4) Haptics.Event.GOOD else if (g == 3) Haptics.Event.HARD else Haptics.Event.AGAIN)
      app.quiet()
      toasts.show(app, store.swipe(item.card, g, clock.take()).update)
      if (g >= 3) known++
      sheet.clear(); shown = false
      if (index + 1 < items.size) index++ else done = true
    }
    Column(Modifier.fillMaxSize().padding(p), horizontalAlignment = Alignment.CenterHorizontally) {
      val value = index.toFloat() / items.size
      Column(Modifier.widthIn(max = 900.dp).weight(1f).fillMaxWidth().padding(horizontal = 24.dp), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
          Bar(value, Modifier.weight(1f), 5.dp)
          if (app.prefs.bool(Prefs.FOCUS_PLANT)) SessionPlant(value)
        }
        if (shown) Compare(item, sheet, Modifier.weight(1f)) else {
          key(index) {
            Column(Modifier.fillMaxWidth().heightIn(max = 230.dp).writeCard().verticalScroll(rememberScrollState()).padding(18.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
              Text(sideName(if (item.reversed) "swipeAnswer" else "deckDetailsQuestionLabel"), style = T.footBold, color = C.sprig)
              CardContent(item.front, cardType.answer.copy(fontWeight = FontWeight.SemiBold), center = true)
            }
          }
          InkField(sheet, Modifier.weight(1f))
        }
      }
      Box(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
        if (!shown) PrimaryButton(L("swipeShowAnswer")) { app.haptics.play(Haptics.Event.FLIP); app.quiet(); sheet.end(true); shown = true }
        else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          GradeButton("swipeAgain", store.daysUntil(item.card, Grade.AGAIN), C.danger, C.danger.copy(alpha = 0.12f)) { grade(Grade.AGAIN) }
          GradeButton("swipeHard", store.daysUntil(item.card, Grade.HARD), C.hard, C.hardFill) { grade(Grade.HARD) }
          GradeButton("swipeGood", store.daysUntil(item.card, Grade.GOOD), C.sprig, C.sprigFill) { grade(Grade.GOOD) }
        }
      }
    }
    Box(Modifier.fillMaxSize().padding(p)) { toasts.View(Modifier.align(Alignment.TopCenter)) }
  }
}

@Composable
private fun Modifier.writeCard() = shadow(5.dp, RoundedCornerShape(28.dp), ambientColor = Color.Black.copy(alpha = 0.2f), spotColor = Color.Black.copy(alpha = 0.15f)).background(C.surface, RoundedCornerShape(28.dp)).clip(RoundedCornerShape(28.dp))

@Composable
private fun RowScope.GradeButton(key: String, days: Int, tint: Color, fill: Color, onClick: () -> Unit) =
  Column(Modifier.weight(1f).heightIn(min = 58.dp).press(onClick = onClick).clip(RoundedCornerShape(27.dp)).background(C.surface).background(fill).padding(horizontal = 6.dp, vertical = 8.dp), Arrangement.Center, Alignment.CenterHorizontally) {
    FitText(L(key), T.head, tint); FitText(L("swipeIntervalDays", "n" to days), T.small, tint)
  }

/** The sheet to write on. A pen wins over the hand that rests beside it. */
@Composable
private fun InkField(sheet: InkSheet, modifier: Modifier) {
  val app = LocalApp.current
  val color = C.text
  val label = L("writeSheet")
  val empty = sheet.strokes.isEmpty() && sheet.drawn == 0
  // The back gesture begins at the edges of the screen; a line that begins there is a line
  Box(modifier.fillMaxWidth().writeCard().systemGestureExclusion().semantics { contentDescription = label }) {
    Canvas(Modifier.fillMaxSize().pointerInput(sheet) {
      awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        var id = down.id
        var type = down.type
        sheet.start(down.position)
        while (true) {
          val e = awaitPointerEvent()
          val pen = e.changes.firstOrNull { it.type == PointerType.Stylus && it.pressed && !it.previousPressed }
          if (pen != null && type != PointerType.Stylus) { id = pen.id; type = pen.type; sheet.start(pen.position) }
          val c = e.changes.firstOrNull { it.id == id }
          // Taken away by the system: not a line
          if (c == null || c.isConsumed) { sheet.end(false); break }
          for (h in c.historical) sheet.to(h.position)
          if (c.pressed) sheet.to(c.position)
          e.changes.forEach { it.consume() }
          if (!c.pressed) { sheet.end(true); break }
        }
      }
    }) {
      val width = 4.5.dp.toPx()
      for (s in sheet.strokes) ink(s, color, width)
      if (sheet.drawn > 0) ink(sheet.line, color, width)
    }
    if (empty) Row(Modifier.align(Alignment.Center).padding(24.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Icon(Icons.Rounded.Draw, null, Modifier.size(20.dp), C.subtle); Text(L("writeHint"), style = T.sub, color = C.subtle) }
    if (sheet.strokes.isNotEmpty()) Row(Modifier.align(Alignment.TopEnd).padding(12.dp), Arrangement.spacedBy(8.dp)) {
      for ((icon, key) in listOf(Icons.AutoMirrored.Rounded.Undo to "undo", Icons.Rounded.Delete to "writeClear"))
        Box(Modifier.size(48.dp).clip(CircleShape).background(C.sprigFill).clickable(role = Role.Button) { app.haptics.play(Haptics.Event.SELECT); if (key == "undo") sheet.undo() else sheet.clear() }, Alignment.Center) { Icon(icon, L(key), Modifier.size(22.dp), C.sprig) }
    }
  }
}

/** The answer beside what was written. */
@Composable
private fun Compare(item: WriteItem, sheet: InkSheet, modifier: Modifier) {
  // A picture card shows its picture once, with the asked part framed
  val picture = remember(item) { ImageOcclusion.revealed(item.front, item.back) }
  val header = picture?.front ?: item.front
  val wide = isWide()
  Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
    if (header.isNotEmpty()) CardContent(CardText.withoutSounds(header), cardType.body.copy(fontWeight = FontWeight.Medium), Modifier.padding(horizontal = 12.dp), center = true, color = C.subtle)
    val answer = @Composable { m: Modifier ->
      Column(m.writeCard().padding(22.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        Text(sideName(if (item.reversed) "deckDetailsQuestionLabel" else "swipeAnswer"), style = T.footBold, color = C.sprig)
        CardContent(item.back, cardType.prompt, center = true, revealed = picture?.masks ?: emptyMap())
        InPdfButton(item.card)
      }
    }
    val own = @Composable { m: Modifier ->
      Column(m.writeCard().padding(22.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        Text(L("writeYours"), style = T.footBold, color = C.sprig)
        if (sheet.strokes.isEmpty()) Text(L("writeNothing"), style = T.body, color = C.subtle, textAlign = TextAlign.Center) else Written(sheet.strokes)
      }
    }
    if (wide) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { answer(Modifier.weight(1f)); own(Modifier.weight(1f)) }
    else { answer(Modifier.fillMaxWidth()); own(Modifier.fillMaxWidth()) }
  }
}

/** What was written, cut to its bounds and never larger than it was. */
@Composable
private fun Written(strokes: List<List<Offset>>) {
  val color = C.text
  val dense = LocalDensity.current
  val label = L("writeYours")
  val edge = with(dense) { 6.dp.toPx() }
  val b = remember(strokes.size) {
    val all = strokes.flatten()
    Rect(all.minOf { it.x } - edge, all.minOf { it.y } - edge, all.maxOf { it.x } + edge, all.maxOf { it.y } + edge)
  }
  BoxWithConstraints(Modifier.fillMaxWidth(), Alignment.Center) {
    val s = with(dense) { min(1f, min(maxWidth.toPx() / max(1f, b.width), 300.dp.toPx() / max(1f, b.height))) }
    Canvas(with(dense) { Modifier.size((b.width * s).toDp(), (b.height * s).toDp()) }.semantics { contentDescription = label }) {
      withTransform({ scale(s, s, Offset.Zero); translate(-b.left, -b.top) }) { for (l in strokes) ink(l, color, 4.5.dp.toPx()) }
    }
  }
}
