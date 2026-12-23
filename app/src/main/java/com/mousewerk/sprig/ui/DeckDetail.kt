package com.mousewerk.sprig.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.app.CardPrinter
import com.mousewerk.sprig.app.Haptics
import com.mousewerk.sprig.app.StudyRequest
import com.mousewerk.sprig.app.appendTo
import com.mousewerk.sprig.app.StudyRequest.Kind
import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.FormatStyle
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val PAGE = 200

private enum class CardFilter(val key: String) {
  ALL("deckDetailsFilterAll"), LEARNED("deckDetailsFilterLearned"), UNSURE("deckDetailsFilterUnsure"), NEW("deckDetailsFilterNew");
  fun shows(c: Card) = when (this) { ALL -> true; LEARNED -> c.status == CardStatus.LEARNED; UNSURE -> c.status == CardStatus.UNSURE; NEW -> c.status == CardStatus.NEW }
}

/** One deck: how it stands, the one way in, study modes, options, and its cards. */
@Composable
fun DeckScreen(id: String) {
  val app = LocalApp.current
  val store = app.store
  val nav = LocalNav.current
  val context = androidx.compose.ui.platform.LocalContext.current
  val scope = rememberCoroutineScope()
  val deck = store.deck(id)
  if (deck == null) { Gone(); Box(Modifier.fillMaxSize().background(C.screen)); return }
  val cards by produceState<List<Card>?>(null, id, store.version) { value = withContext(Dispatchers.IO) { store.cards(id) } }
  val exam = deck.examDate?.let { DayKey.daysBetween(DayKey.of(), it) }?.takeIf { it in 2..180 }
  val forecast by produceState<MemoryForecast?>(null, id, store.version, exam) { value = withContext(Dispatchers.IO) { MemoryForecast.make(store.forecastInput(id), exam ?: 30, untilExam = exam != null) } }
  var query by rememberSaveable { mutableStateOf("") }
  var filter by rememberSaveable { mutableStateOf(CardFilter.ALL) }
  var limit by rememberSaveable { mutableIntStateOf(PAGE) }
  var editing by remember { mutableStateOf<Card?>(null) }
  var adding by remember { mutableStateOf(false) }
  var rename by remember { mutableStateOf(false) }
  var reset by remember { mutableStateOf(false) }
  var copies by remember { mutableStateOf<List<Card>>(emptyList()) }
  val s = store.summary(id)
  val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> app.appendTo(deck, uris) }

  /** Writes a file in the background and hands it to the share sheet. */
  fun share(name: String, mime: String, busy: String?, write: (File) -> Unit) = scope.launch {
    app.busy = busy
    val file = File(context.cacheDir, "share/$name")
    val ok = withContext(Dispatchers.IO) { runCatching { file.parentFile!!.deleteRecursively(); file.parentFile!!.mkdirs(); write(file) }.isSuccess }
    app.busy = null
    if (ok) context.shareFile(file, mime) else app.notice = L("deckDetailsExportFailed")
  }

  val found = remember(cards, query, filter) {
    val q = query.trim()
    cards.orEmpty().filter { filter.shows(it) && (q.isEmpty() || it.question.contains(q, true) || it.answer.contains(q, true)) }
  }
  Screen(deck.name, back = { nav.popBackStack() }, actions = {
    var plus by remember { mutableStateOf(false) }
    Box {
      IconBtn(Icons.Rounded.Add, L("deckDetailsAddCard")) { plus = true }
      Menu(plus, { plus = false }) {
        MenuItem(L("deckDetailsAddCard"), Icons.Rounded.Add) { plus = false; adding = true }
        MenuItem(L("occlusionTitle"), Icons.Rounded.AddPhotoAlternate) { plus = false; nav.go("pictureCards/$id") }
        MenuItem(L("noteCardsTitle"), Icons.AutoMirrored.Rounded.PlaylistAdd) { plus = false; nav.go("noteCards/$id") }
      }
    }
    RowMenu { close ->
      MenuItem(L("deckDetailsNotebook"), Icons.AutoMirrored.Rounded.Notes) { close(); nav.go("notebook/$id") }
      MenuItem(L("edit"), Icons.Rounded.Edit) { close(); rename = true }
      MenuItem(L("deckDetailsShareDeck"), Icons.Rounded.Share) { close(); share(SprigDeckFile.safeFileName(deck.name), "application/octet-stream", null) { f -> SprigDeckFile.export(deck.name, deck.icon, store.cards(id).map { CardPair(it.question, it.answer) }, app.files.images, f) } }
      MenuItem(L("deckPrint"), Icons.Rounded.Print, enabled = s.total > 0) { close(); share(FileStore.safeName(deck.name, "Sprig") + ".pdf", "application/pdf", L("deckPrintBusy")) { f -> CardPrinter.write(store.cards(id), app.files.images, f) } }
      MenuItem(L("deckDetailsImportCsv"), Icons.Rounded.FileOpen) { close(); pick.launch(arrayOf("text/*", "application/csv", "application/octet-stream")) }
      MenuItem(L("deckDuplicatesFind"), Icons.Rounded.ContentCopy, enabled = s.total > 1) {
        close()
        scope.launch { copies = withContext(Dispatchers.IO) { store.duplicates(id) }; if (copies.isEmpty()) app.notice = L("deckDuplicatesNone") }
      }
      MenuItem(L("deckDetailsResetProgress"), Icons.Rounded.RestartAlt) { close(); reset = true }
      MenuItem(L("delete"), Icons.Rounded.Delete, danger = true) { close(); nav.popBackStack(); app.deleteDeck(deck) }
    }
  }) { p ->
    val gap = 20.dp
    LazyColumn(Modifier.fillMaxSize().consumeWindowInsets(p).imePadding(), contentPadding = PaddingValues(Dim.gutter, p.calculateTopPadding() + 4.dp, Dim.gutter, p.calculateBottomPadding() + 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
      val wide = Modifier.widthIn(max = Dim.readable)
      item("head") { Box(wide.padding(bottom = gap)) { Header(deck, s) { adding = true } } }
      item("modes") { Box(wide.padding(bottom = gap)) { Modes(deck, s) } }
      val f = forecast
      if (f != null && f.cards >= 5) item("memory") { Box(wide.padding(bottom = gap)) { MemoryCurve(f, exam) } }
      item("options") { Box(wide.padding(bottom = gap)) { Options(deck, s) } }
      val list = cards
      if (list != null) item("confused") { Confused(deck, list, wide.padding(bottom = gap)) }
      item("cards") {
        Column(wide, Arrangement.spacedBy(10.dp)) {
          Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(L("cards"), Modifier.weight(1f), style = T.head, color = C.text)
            TextButton({ adding = true }) { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(L("deckDetailsAddCard"), style = T.subBold) }
          }
          SearchField(query, { query = it; limit = PAGE }, L("deckDetailsSearchCards"))
          if (hugeText()) Row(Modifier.horizontalScrollRow(), Arrangement.spacedBy(8.dp)) { for (x in CardFilter.entries) Chip(L(x.key), filter == x) { filter = x; limit = PAGE } }
          else Segments(CardFilter.entries.map { it to L(it.key) }, filter) { filter = it; limit = PAGE }
          Spacer(Modifier.height(4.dp))
        }
      }
      val shown = found.take(limit)
      if (list != null && shown.isEmpty()) item("none") {
        Box(wide.fillMaxWidth().clip(RoundedCornerShape(Dim.card)).background(C.surface).padding(20.dp)) { Text(L(if (s.total == 0) "deckDetailsNoCardsYet" else "deckDetailsNoMatches"), style = T.body, color = C.subtle) }
      }
      itemsIndexed(shown, key = { _, c -> c.uid }) { i, c ->
        val top = if (i == 0) Dim.card else 0.dp
        val bottom = if (i == shown.lastIndex) Dim.card else 0.dp
        Column(wide.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(C.surface)) {
          if (i > 0) Line()
          CardRow(c) { editing = c }
        }
      }
      if (found.size > shown.size) item("more") { TextButton({ limit += PAGE }, Modifier.padding(top = 8.dp)) { Text(L("deckDetailsShowMore"), style = T.subBold) } }
    }
  }
  if (adding) CardEditor(deck, null) { adding = false }
  editing?.let { c -> key(c.uid) { CardEditor(deck, c) { editing = null } } }
  if (rename) DeckSheet(deck, null) { rename = false }
  if (copies.isNotEmpty()) Ask(plural(copies.size, "deckDuplicatesOne", "deckDuplicatesMany"), L("deckDuplicatesMessage"), L("deckDuplicatesRemove"), true, { copies = emptyList() }) { app.haptics.play(Haptics.Event.DELETE); store.delete(store.duplicates(id), id) }
  if (reset) Ask(L("deckDetailsResetTitle"), L("deckDetailsResetMessage"), L("deckDetailsReset"), true, { reset = false }) { store.resetProgress(id); app.toast(L("deckDetailsProgressReset")) }
}

@Composable
fun Modifier.horizontalScrollRow() = horizontalScroll(rememberScrollState())

@Composable
private fun Header(deck: Deck, s: DeckSummary, add: () -> Unit) {
  val app = LocalApp.current
  Hero(symbol(deck.icon)) {
    Adaptive(16.dp) { m ->
      Row(m, Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Mastery(s.mastery, 68.dp)
        Column(Modifier.weight(1f)) {
          Text(deck.name, style = T.title2, color = C.text)
          Text(plural(s.total, "cardsCountOne", "deckDetailsCardsCount"), style = T.sub, color = C.subtle)
        }
      }
    }
    if (s.total > 0) Row(Modifier.fillMaxWidth().padding(top = 18.dp), Arrangement.spacedBy(8.dp)) {
      Figure(s.learned, "deckFigureLearned", C.sprig, Modifier.weight(1f)); Figure(max(0, s.total - s.learned), "deckFigureOpen", C.info, Modifier.weight(1f)); Figure(s.due, "deckFigureDue", C.streak, Modifier.weight(1f))
    }
    val size = app.prefs.int(Prefs.ROUND_SIZE)
    val round = if (size > 0) min(size, s.due) else s.due
    if (s.total == 0) PrimaryButton(L("deckDetailsAddCard"), Modifier.padding(top = 18.dp), Icons.Rounded.Add, onClick = add)
    else PrimaryButton(if (s.due > 0) L(if (round < s.due) "deckReviewRound" else "deckDetailsReviewDueCount", "n" to round) else L("deckDetailsAllClear"), Modifier.padding(top = 18.dp),
      if (s.due > 0) Icons.Rounded.PlayArrow else Icons.Rounded.Check, s.due > 0) { app.study = StudyRequest(Kind.SWIPE, deck.id, false) }
  }
}

@Composable
private fun Figure(n: Int, key: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier) = Column(modifier.semantics(mergeDescendants = true) {}) {
  Text(number(n), style = T.title3.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = if (n == 0) C.subtle else color)
  Text(L(key), style = T.foot, color = C.subtle)
}

private class Mode(val key: String, val icon: ImageVector, val kind: Kind)
private val modes = listOf(Mode("deckDetailsStudyAll", Icons.Rounded.Style, Kind.SWIPE), Mode("quizTitle", Icons.Rounded.Checklist, Kind.QUIZ), Mode("onboardType", Icons.Rounded.Keyboard, Kind.TYPE),
  Mode("gapsTitle", Icons.Rounded.EditNote, Kind.GAPS), Mode("examShort", Icons.Rounded.School, Kind.EXAM), Mode("matchTitle", Icons.Rounded.GridView, Kind.MATCH),
  Mode("listenTitle", Icons.Rounded.Headphones, Kind.LISTEN), Mode("onboardFeed", Icons.Rounded.SwipeVertical, Kind.FEED))

@Composable
private fun Modes(deck: Deck, s: DeckSummary) {
  val app = LocalApp.current
  Section(L("deckModes")) {
    // Two by two in very large text, so no name is cut off
    val columns = if (hugeText()) 2 else 4
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      for (row in modes.chunked(columns)) Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(10.dp)) {
        for (m in row) Column(Modifier.weight(1f).fillMaxHeight().press(s.total > 0) {
          if (m.kind == Kind.QUIZ && s.total < 4) app.notice = L("deckDetailsQuizNeedsFour") else app.study = StudyRequest(m.kind, deck.id)
        }.clip(RoundedCornerShape(18.dp)).background(C.surface).padding(horizontal = 4.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
          IconBadge(m.icon, 42.dp, if (s.total > 0) C.sprig else C.subtle)
          FitText(L(m.key), T.subBold, if (s.total > 0) C.text else C.subtle)
        }
      }
    }
  }
}

/** One line that shrinks a little before it is cut. */
@Composable
fun FitText(text: String, style: TextStyle, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) =
  Text(text, modifier, color = color, style = style, maxLines = 1, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis, softWrap = false,
    autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(style.fontSize * 0.7f, style.fontSize, style.fontSize * 0.05f))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Options(deck: Deck, s: DeckSummary) {
  val store = LocalApp.current.store
  var picking by remember { mutableStateOf(false) }
  Group {
    ChoiceRow(L("deckDetailsDirection"), StudyDirection.entries.map { it to L(it.labelKey) }, deck.direction, Icons.Rounded.SwapHoriz) { store.update(deck.copy(direction = it)) }
    Line(56.dp)
    ToggleRow(L("groveExam"), deck.examDate != null, Icons.Rounded.Event) { store.update(deck.copy(examDate = if (it) DayKey.of(LocalDate.now().plusDays(14)) else null)) }
    val day = deck.examDate?.let { DayKey.parse(it) }
    if (day != null) {
      Line(56.dp)
      ListRow(L("deckDetailsExamDate"), value = dayText(day, FormatStyle.MEDIUM), modifier = Modifier.padding(start = 38.dp)) { picking = true }
      val plan = deck.examPlan(s)
      if (plan != null && plan.daysLeft >= 0 && !plan.onTrack) { Line(56.dp); ListRow(L("deckDetailsExamPace"), value = plural(plan.cardsPerDay, "deckDetailsExamPerDayOne", "deckDetailsExamPerDay"), modifier = Modifier.padding(start = 38.dp)) }
    }
    if (picking) {
      val today = LocalDate.now().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
      val state = rememberDatePickerState((day ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), selectableDates = object : SelectableDates { override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= today })
      DatePickerDialog({ picking = false }, { TextButton({ picking = false; state.selectedDateMillis?.let { store.update(deck.copy(examDate = DayKey.of(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()))) } }) { Text("OK") } },
        dismissButton = { TextButton({ picking = false }) { Text(L("cancel")) } }, colors = DatePickerDefaults.colors(containerColor = C.raised)) { DatePicker(state, colors = DatePickerDefaults.colors(containerColor = C.raised)) }
    }
  }
}

@Composable
private fun Confused(deck: Deck, cards: List<Card>, modifier: Modifier) {
  val app = LocalApp.current
  val byIndex = remember(cards) { cards.associateBy { it.index } }
  val pairs = remember(cards, app.store.version) { app.store.confusionList(deck.id).filter { it.a in byIndex && it.b in byIndex } }
  if (pairs.isEmpty()) return
  Section(L("deckDetailsOftenConfused"), modifier, L("deckDetailsDrillThese"), { app.study = StudyRequest(Kind.SWIPE, deck.id, true, pairs.flatMap { listOf(it.a, it.b) }.distinct().sorted()) }) {
    Group {
      pairs.forEachIndexed { i, p ->
        if (i > 0) Line()
        Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
          Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
            for (c in listOf(byIndex.getValue(p.a), byIndex.getValue(p.b))) Column { CardLine(c.question); Text("→ " + CardText.display(c.answer).ifBlank { L("deckDetailsImagePlaceholder") }, style = T.sub, color = C.subtle, maxLines = 1, overflow = TextOverflow.Ellipsis) }
          }
          Text("${p.count}×", style = T.subBold, color = C.subtle)
        }
      }
    }
  }
}

@Composable
private fun CardRow(c: Card, open: () -> Unit) {
  val app = LocalApp.current
  val (icon, tint, key) = when (c.status) {
    CardStatus.LEARNED -> Triple(Icons.Rounded.CheckCircle, C.sprig, "deckDetailsFilterLearned")
    CardStatus.UNSURE -> Triple(Icons.AutoMirrored.Rounded.HelpOutline, C.hard, "deckDetailsFilterUnsure")
    CardStatus.NEW -> Triple(Icons.Rounded.RadioButtonUnchecked, C.subtle, "deckDetailsFilterNew")
  }
  val picture = remember(c.question, c.answer) { (CardText.imageFiles(c.question) + CardText.imageFiles(c.answer)).firstOrNull() }
  ListRowFrame(Modifier, open) {
    if (picture != null) CardThumb(picture)
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) { CardLine(c.question, lines = 3); CardLine(c.answer, T.sub, C.subtle) }
    IconBtn(icon, L(key), Modifier.offset(x = 10.dp), tint = tint) { app.haptics.play(Haptics.Event.SELECT); app.store.cycleStatus(c) }
  }
}

/** What you'd still know until the exam, with and without the planned reviews. */
@Composable
private fun MemoryCurve(f: MemoryForecast, exam: Int?) {
  fun pct(v: Double) = percentText((v * 100).roundToInt())
  val last = f.points.last()
  val green = C.sprig; val red = C.streak; val grid = C.line
  Section(L("memoryTitle")) {
    SCard {
      Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text(pct(f.today), style = T.large, color = C.text); Text(L("memoryToday"), Modifier.padding(bottom = 5.dp), style = T.sub, color = C.subtle) }
      Canvas(Modifier.fillMaxWidth().padding(top = 14.dp).height(140.dp).clearAndSetSemantics { }) {
        for (v in listOf(0f, 0.5f, 1f)) drawLine(grid, Offset(0f, size.height * v), Offset(size.width, size.height * v), 1.dp.toPx())
        fun path(of: (MemoryForecast.Point) -> Double) = Path().apply { f.points.forEach { p -> val x = size.width * p.day / last.day; val y = size.height * (1 - of(p).toFloat()); if (p.day == 0) moveTo(x, y) else lineTo(x, y) } }
        val area = path { it.reviewing }.apply { lineTo(size.width, size.height); lineTo(0f, size.height); close() }
        drawPath(area, Brush.verticalGradient(listOf(green.copy(alpha = 0.22f), green.copy(alpha = 0f))))
        drawPath(path { it.reviewing }, green, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        drawPath(path { it.resting }, red, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 7.dp.toPx()))))
      }
      Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween) {
        Text(L("statsToday"), style = T.small, color = C.subtle); if (!hugeText()) Text(L("memoryInDays", "n" to last.day / 2), style = T.small, color = C.subtle); Text(if (exam != null) L("groveExam") else L("memoryInDays", "n" to last.day), style = T.small, color = C.subtle)
      }
      Column(Modifier.padding(top = 14.dp), Arrangement.spacedBy(6.dp)) {
        Legend(green, L(if (exam == null) "memoryWithReviews" else "memoryWithReviewsExam", "pct" to pct(last.reviewing), "n" to last.day))
        Legend(red, L(if (exam == null) "memoryWithout" else "memoryWithoutExam", "pct" to pct(last.resting), "n" to last.day))
        Text(plural(f.cards, "memoryFooterOne", "memoryFooter"), Modifier.padding(top = 4.dp), style = T.foot, color = C.subtle)
      }
    }
  }
}

@Composable
private fun Legend(color: androidx.compose.ui.graphics.Color, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
  Box(Modifier.padding(top = 8.dp).size(18.dp, 4.dp).background(color, CircleShape)); Text(text, style = T.sub, color = C.text)
}

/** Adds or edits one card: text, highlights and pictures on both sides. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CardEditor(deck: Deck?, card: Card?, question: String = "", close: () -> Unit) {
  val app = LocalApp.current
  val store = app.store
  var q by remember { mutableStateOf(EditableSide.of(card?.question ?: question)) }
  var a by remember { mutableStateOf(EditableSide.of(card?.answer ?: "")) }
  var into by remember { mutableStateOf(deck) }
  var marking by remember { mutableStateOf(false) }
  var delete by remember { mutableStateOf(false) }
  val added = remember { mutableStateListOf<String>() }
  fun leave() { if (added.isNotEmpty()) store.dropImages(added.toList()); close() }
  val ready = q.raw.isNotBlank() && a.raw.isNotBlank() && into != null
  fun save() {
    val target = into
    if (card == null) { if (target != null) store.append(listOf(CardPair(q.raw, a.raw)), target.id) }
    // A side that wasn't touched stays exactly as stored
    else store.saveCard(card, if (q == EditableSide.of(card.question)) card.question else q.raw, if (a == EditableSide.of(card.answer)) card.answer else a.raw)
    store.dropImages(added.filter { it !in q.raw && it !in a.raw })
    if (card == null && deck == null) app.toast(L("deckDetailsCardAdded"))
    close()
  }
  Sheet(::leave) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(L(if (card == null) "deckDetailsAddCard" else "deckDetailsEditCard"), Modifier.weight(1f), style = T.title2, color = C.text)
      // In reach while the keyboard covers the large button
      if (WindowInsets.isImeVisible) TextButton(::save, enabled = ready) { Text(L("save"), style = T.head) }
    }
    if (deck == null) Group { ChoiceRow(L("homeDeck").replaceFirstChar { it.uppercase() }, store.decks.map { it to it.name }, into, Icons.Rounded.Style) { into = it } }
    EditSide(sideName("deckDetailsQuestionLabel"), L("deckDetailsQuestionPlaceholder"), q, marking, added) { q = it }
    EditSide(L("swipeAnswer"), L("deckDetailsAnswerPlaceholder"), a, marking, added) { a = it }
    Group(footer = L(if (marking) "flashcardTapWordsToHighlight" else "editorHighlightFooter")) { ToggleRow(L("editorHighlightWords"), marking, Icons.Rounded.BorderColor) { marking = it } }
    PrimaryButton(L("save"), enabled = ready, onClick = ::save)
    if (card != null) QuietButton(L("deckDetailsDeleteCard"), danger = true) { delete = true }
  }
  if (delete && card != null) Ask(L("deckDetailsDeleteCard"), L("deckDetailsDeleteFlashcardMessage"), L("delete"), true, { delete = false }) { app.haptics.play(Haptics.Event.DELETE); store.delete(card); close() }
}

/** "QUESTION" as the texts have it, written calmly. */
fun sideName(key: String) = L(key).lowercase(Strings.locale).replaceFirstChar { it.uppercase(Strings.locale) }

@Composable
private fun EditSide(title: String, hint: String, side: EditableSide, marking: Boolean, added: MutableList<String>, change: (EditableSide) -> Unit) {
  val app = LocalApp.current
  val scope = rememberCoroutineScope()
  val now by rememberUpdatedState(side)
  val set by rememberUpdatedState(change)
  val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
    if (uri != null) scope.launch {
      val name = withContext(Dispatchers.IO) { runCatching {
        val temp = File(app.context.cacheDir, "photo-${System.nanoTime()}")
        try {
          FileStore.write(temp, app.context.contentResolver.openInputStream(uri)!!)
          val bytes = java.io.ByteArrayOutputStream()
          Images.load(temp, 2048)!!.compress(android.graphics.Bitmap.CompressFormat.JPEG, 86, bytes)
          app.files.addImage(bytes.toByteArray(), "photo.jpg")
        } finally { temp.delete() }
      }.getOrNull() }
      if (name == null) app.notice = L("deckDetailsSomethingWrong") else { added += name; set(now.adding("![img](cardimg/$name)")) }
    }
  }
  if (marking && side.text.isNotBlank()) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(title, style = T.subBold, color = C.subtle)
    SCard { Highlightable(side.marked, T.body, false) { change(side.copy(marked = it)) } }
  } else Field(side.text, { change(side.typed(it)) }, title, lines = 2, hint = hint)
  for (token in side.images) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    val part = CardText.parts(token).firstOrNull() as? CardText.Part.Image
    if (part != null) CardImage(part.file, part.mask, true, 90)
    Spacer(Modifier.weight(1f))
    IconBtn(Icons.Rounded.Delete, L("a11yRemoveImage"), tint = C.danger) { change(side.removing(token)) }
  }
  TextButton({ pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Icon(Icons.Rounded.AddPhotoAlternate, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(L("cardImageAddImage"), style = T.subBold) }
}

/** Every word can be tapped to mark it, or to take the mark off. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Highlightable(text: String, style: TextStyle, center: Boolean, change: (String) -> Unit) {
  val app = LocalApp.current
  val lines = remember(text) {
    val out = ArrayList<ArrayList<Pair<Int, String>>>().apply { add(ArrayList()) }
    for ((id, s) in Highlighter.tokens(text)) if (id >= 0) out.last() += id to s else if ('\n' in s) out += ArrayList<Pair<Int, String>>()
    out.filter { it.isNotEmpty() }
  }
  Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
    for (line in lines) FlowRow(Modifier.fillMaxWidth(), if (center) Arrangement.Center else Arrangement.Start, Arrangement.spacedBy(2.dp)) {
      for ((id, w) in line) {
        if (w.startsWith("![")) { Text(L("deckDetailsImagePlaceholder"), style = style, color = C.subtle); continue }
        val on = Highlighter.isMarked(w)
        Text(if (on) w.substring(2, w.length - 2) else w, Modifier.clip(RoundedCornerShape(7.dp)).background(if (on) C.highlight else androidx.compose.ui.graphics.Color.Transparent)
          .toggleable(on) { app.haptics.play(Haptics.Event.SELECT); change(Highlighter.toggle(text, id)) }.padding(horizontal = 5.dp, vertical = 5.dp), style = style, color = C.text)
      }
    }
  }
}

/** Free notes for a deck, in simple Markdown. */
@Composable
fun NotebookScreen(id: String) {
  val store = LocalApp.current.store
  val nav = LocalNav.current
  val deck = store.deck(id) ?: run { Gone(); return }
  var text by rememberSaveable { mutableStateOf(deck.notes) }
  var editing by rememberSaveable { mutableStateOf(false) }
  fun save() { store.deck(id)?.let { if (it.notes != text) store.update(it.copy(notes = text)) } }
  // Also when leaving with the back gesture or when the app goes away
  androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE) { save() }
  DisposableEffect(Unit) { onDispose { save() } }
  Screen(L("deckDetailsNotebook"), back = { nav.popBackStack() }, subtitle = deck.name, actions = {
    TextButton({ if (editing) save(); editing = !editing }) { Text(L(if (editing) "deckDetailsNotebookPreview" else "deckDetailsNotebookEdit"), style = T.subBold) }
  }) { p ->
    Page(p, spacing = 8.dp) {
      SCard {
        if (editing) BasicTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 320.dp), textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.sprig),
          keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences),
          decorationBox = { inner -> if (text.isEmpty()) Text(L("deckDetailsNotebookPlaceholder"), style = T.body, color = C.subtle); inner() })
        else if (text.isBlank()) Text(L("deckDetailsNotebookEmpty"), style = T.body, color = C.subtle)
        else CardContent(text, T.body)
      }
      if (editing) Text(L("deckDetailsNotebookHint"), Modifier.padding(horizontal = 18.dp), style = T.foot, color = C.subtle)
      else if (text.isNotBlank()) QuietButton(L("noteCardsTitle"), Modifier.padding(top = 8.dp), Icons.AutoMirrored.Rounded.PlaylistAdd) { save(); nav.go("noteCards/$id/notes") }
    }
  }
}
