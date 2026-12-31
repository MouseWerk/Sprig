package com.mousewerk.sprig.desktop

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.data.Deck
import com.mousewerk.sprig.domain.*
import com.mousewerk.sprig.ui.C
import com.mousewerk.sprig.ui.Dim
import com.mousewerk.sprig.ui.T
import kotlinx.coroutines.delay
import java.time.ZoneId

@Composable
fun PracticeView(place: Place.Practice) {
  val app = LocalApp.current
  val deck = app.store.deck(place.deckId)
  if (deck == null) { LaunchedEffect(Unit) { app.go(Place.Decks) }; return }
  val close = { app.go(Place.InDeck(deck.id)) }
  when (place.mode) {
    Mode.QUIZ -> QuizView(deck, close); Mode.TYPE -> TypeView(deck, close); Mode.GAPS -> GapsView(deck, close)
    Mode.MATCH -> MatchView(deck, close); Mode.EXAM -> ExamView(deck, close)
  }
}

/** Level, freeze and badge messages after an answer. */
fun DesktopApp.celebrate(u: StatsUpdate?) {
  if (u == null) return
  val badge = u.newAchievements.firstNotNullOfOrNull { id -> Achievement.all.firstOrNull { it.id == id } }
  when {
    u.leveledUp -> say(L("focusLevelUp", "level" to u.newLevel, "rank" to L(Levels.rankKey(u.newLevel))))
    badge != null -> say(L("focusAchievementUnlocked", "title" to L(badge.titleKey)))
    u.freezeUsed -> say(L("swipeFreezeUsed"))
    u.freezeEarned -> say(L("swipeFreezeEarned"))
  }
}

private fun digit(k: Key): Int? = when (k) {
  Key.One, Key.NumPad1 -> 0; Key.Two, Key.NumPad2 -> 1; Key.Three, Key.NumPad3 -> 2; Key.Four, Key.NumPad4 -> 3; else -> null
}
private val KeyEvent.isEnter get() = key == Key.Enter || key == Key.NumPadEnter

/** The frame of every mode: title and progress on top, content that scrolls, the main button always in reach. */
@Composable
private fun Frame(title: String, close: () -> Unit, step: Any?, count: String? = null, progress: Float? = null, hint: String? = null, ownFocus: Boolean = true, keys: (KeyEvent) -> Boolean = { false }, bottom: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
  val focus = remember { FocusRequester() }
  // What had the focus may be gone with the last question
  LaunchedEffect(step, ownFocus) { if (ownFocus) runCatching { focus.requestFocus() } }
  Column(Modifier.fillMaxSize().focusRequester(focus).focusable().onPreviewKeyEvent { e ->
    if (e.type != KeyEventType.KeyDown) false else if (e.key == Key.Escape) { close(); true } else keys(e)
  }.padding(horizontal = 32.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Column(Modifier.widthIn(max = 780.dp).fillMaxSize(), Arrangement.spacedBy(16.dp)) {
      PageHead(title, close) { if (count != null) Text(count, style = T.sub, color = C.subtle) }
      if (progress != null) Bar(progress)
      val scroll = rememberScrollState()
      LaunchedEffect(step) { scroll.scrollTo(0) }
      Box(Modifier.weight(1f).fillMaxWidth()) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally, content)
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).offset(x = 14.dp).fillMaxHeight())
      }
      bottom?.invoke()
      if (hint != null) Text(hint, Modifier.fillMaxWidth(), style = T.foot, color = C.subtle, textAlign = TextAlign.Center)
    }
  }
}

@Composable
private fun Prompt(raw: String, right: Boolean? = null) {
  val shape = RoundedCornerShape(Dim.card)
  Column(Modifier.fillMaxWidth().clip(shape).background(when (right) { true -> C.sprigFill; false -> C.danger.copy(alpha = 0.12f); null -> C.surface }).heightIn(min = 150.dp).padding(28.dp), Arrangement.Center, Alignment.CenterHorizontally) {
    CardSide(raw, cardStyles().first)
  }
}

/** An answer to choose. State: 0 open, 1 right, 2 wrong, 3 neither, 4 chosen but not marked yet. */
@Composable
private fun Option(text: String, sign: String, state: Int, onClick: () -> Unit) {
  val tint = when (state) { 1, 4 -> C.sprig; 2 -> C.danger; else -> Color.Transparent }
  val shape = RoundedCornerShape(18.dp)
  Row(Modifier.fillMaxWidth().alpha(if (state == 3) 0.55f else 1f).clip(shape).background(when (state) { 1, 4 -> C.sprigFill; 2 -> C.danger.copy(alpha = 0.12f); else -> C.surface }).border(2.dp, tint, shape)
    .clickable(state == 0 || state == 4, role = Role.Button, onClick = onClick).semantics { selected = state == 4 }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Box(Modifier.size(30.dp).background(when (state) { 1, 4 -> C.sprig; 2 -> C.danger; else -> C.sprigFill }, CircleShape), Alignment.Center) {
      when (state) {
        1 -> Icon(AppIcons.Check, L("typeCorrect"), Modifier.size(18.dp), C.onSprig); 2 -> Icon(AppIcons.Close, L("typeNotQuite"), Modifier.size(18.dp), C.onDanger)
        else -> Text(sign, style = T.subBold, color = if (state == 4) C.onSprig else C.sprig)
      }
    }
    Text(text, Modifier.weight(1f), style = cardStyles().second, color = C.text)
  }
}

@Composable
private fun Verdict(right: Boolean, text: String, run: Int) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
  Icon(if (right) AppIcons.Check else AppIcons.Close, null, tint = if (right) C.sprig else C.danger); Text(text, style = T.head, color = if (right) C.sprig else C.danger)
  if (run >= 2) Chip(L("studyRun", "n" to run), C.streak, C.streak.copy(alpha = 0.12f))
}

@Composable
private fun Result(percent: Int, detail: String, message: String, again: () -> Unit, close: () -> Unit) = Panel(padding = 32.dp) {
  Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
    Score(percent)
    Text(message, style = T.title3, color = C.text, textAlign = TextAlign.Center)
    Text(detail, style = T.sub, color = C.subtle)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { QuietButton(L("focusTryAgain"), icon = AppIcons.Refresh, onClick = again); PrimaryButton(L("swipeDone"), icon = AppIcons.Check, onClick = close) }
  }
}

@Composable
private fun Score(percent: Int) {
  val color = if (percent >= 50) C.sprig else C.danger
  Box(Modifier.size(132.dp), Alignment.Center) {
    CircularProgressIndicator({ percent / 100f }, Modifier.fillMaxSize(), color, 11.dp, C.fill)
    Text(percentText(percent), style = T.large, color = C.text)
  }
}

private fun percentText(n: Int) = if (Strings.german) "$n\u00A0%" else "$n%"
private fun clockText(seconds: Int) = "%d:%02d".format(seconds / 60, seconds % 60)
private fun nth(n: Int, total: Int) = L("swipeProgress", "n" to n, "total" to total)

@Composable
private fun QuizView(deck: Deck, close: () -> Unit) {
  val app = LocalApp.current
  var times by remember { mutableIntStateOf(0) }
  val r = remember(times) { QuizRound(app.store, app.prefs, deck) }
  val q = r.question
  val picked = r.chosen
  fun next() = app.celebrate(r.next())
  fun choose(o: PracticeExam.Option) = app.celebrate(r.choose(o))
  Frame(deck.name, close, r to r.index, if (q == null) null else nth(r.index + 1, r.questions.size), if (q == null) null else (r.index + if (picked == null) 0 else 1).toFloat() / r.questions.size,
    if (q == null) null else D("1–4 choose, Enter goes on, Esc closes", "1–4 wählt, Enter geht weiter, Esc schließt"),
    keys = { e -> val n = digit(e.key); when {
      n != null -> { r.options.getOrNull(n)?.let(::choose); true }
      e.isEnter && r.chosen != null -> { next(); true }
      e.isEnter && r.finished -> { close(); true }
      else -> false
    } },
    bottom = if (picked == null) null else ({ PrimaryButton(L(if (r.index + 1 < r.questions.size) "quizNextQuestion" else "quizSeeResults"), Modifier.fillMaxWidth().height(52.dp)) { next() } })) {
    when {
      r.questions.isEmpty() -> Empty(AppIcons.Quiz, L("quizNotEnoughCards"), L("quizNotEnoughCardsText"))
      q == null -> percent(r.score, r.questions.size).let { p -> Result(p, L("quizResultCorrect", "n" to r.score, "total" to r.questions.size), L(if (p >= 80) "quizExcellent" else if (p >= 50) "quizNiceKeepPracticing" else "quizKeepAtIt"), { times++ }, close) }
      else -> {
        Prompt(q.card.question, picked?.let { it.text == q.correct })
        r.options.forEachIndexed { i, o -> Option(o.text, "${i + 1}", if (picked == null) 0 else if (o.text == q.correct) 1 else if (o == picked) 2 else 3) { choose(o) } }
        if (picked != null) (picked.text == q.correct).let { Verdict(it, L(if (it) "typeCorrect" else "typeNotQuite"), r.run) }
      }
    }
  }
}

@Composable
private fun TypeView(deck: Deck, close: () -> Unit) {
  val app = LocalApp.current
  var times by remember { mutableIntStateOf(0) }
  val r = remember(times) { TypeRound(app.store, app.prefs, deck) }
  val card = r.card
  val field = remember { FocusRequester() }
  fun enter() { if (r.finished) close() else if (r.verdict == null) app.celebrate(r.check()) else r.next() }
  LaunchedEffect(r, r.index) { if (r.card != null) runCatching { field.requestFocus() } }
  Frame(deck.name, close, r to r.index, if (card == null) null else nth(r.index + 1, r.cards.size), if (card == null) null else r.index.toFloat() / r.cards.size,
    if (card == null) null else D("Enter checks and goes on, Esc closes", "Enter prüft und geht weiter, Esc schließt"), ownFocus = card == null,
    keys = { e -> if (e.isEnter && !e.isShiftPressed && r.cards.isNotEmpty()) { enter(); true } else false },
    bottom = if (card == null) null else ({ PrimaryButton(L(if (r.verdict == null) "typeCheck" else if (r.index + 1 < r.cards.size) "quizNextQuestion" else "quizSeeResults"), Modifier.fillMaxWidth().height(52.dp), enabled = r.verdict != null || r.typed.isNotBlank()) { enter() } })) {
    val v = r.verdict
    val right = r.right
    when {
      r.cards.isEmpty() -> Empty(AppIcons.Type, L("typeNoCards"), L("typeAddCardsFirst"))
      card == null -> percent(r.score, r.cards.size).let { p -> Result(p, L("quizResultCorrect", "n" to r.score, "total" to r.cards.size), L(if (p >= 80) "typeExcellentRecall" else if (p >= 50) "typeSolid" else "typeToughRound"), { times++ }, close) }
      else -> {
        Prompt(card.question, right)
        // Read only after checking, so the field keeps the keyboard and Enter goes on
        OutlinedTextField(r.typed, { if (r.verdict == null) r.typed = it }, Modifier.fillMaxWidth().focusRequester(field), placeholder = { Text(L("typeYourAnswer"), style = cardStyles().second, color = C.subtle) }, readOnly = v != null, maxLines = 4, textStyle = cardStyles().second, shape = RoundedCornerShape(18.dp),
          colors = (if (right == false) C.danger else C.sprig).let { OutlinedTextFieldDefaults.colors(focusedBorderColor = it, unfocusedBorderColor = if (right == null) C.line else it, focusedContainerColor = C.surface, unfocusedContainerColor = C.surface) })
        if (v != null) Panel {
          Verdict(right == true, L(when { v == Fuzzy.Verdict.EXACT -> "typeCorrect"; v == Fuzzy.Verdict.CLOSE -> "typeCloseEnough"; r.counted -> "typeCountedRight"; else -> "typeNotQuite" }), if (right == true) r.run else 0)
          if (v != Fuzzy.Verdict.EXACT) { Text(L("quizCorrectAnswer"), style = T.footBold, color = C.subtle); CardSide(card.answer, cardStyles().second, Modifier.fillMaxWidth()) }
          if (v == Fuzzy.Verdict.WRONG && !r.counted) QuietButton(L("typeMyAnswerWasRight"), icon = AppIcons.Check) { r.count(); field.requestFocus() }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GapsView(deck: Deck, close: () -> Unit) {
  val app = LocalApp.current
  var times by remember { mutableIntStateOf(0) }
  val r = remember(times) { GapRound(app.store, app.prefs, deck) }
  val item = r.item
  fun grade(knew: Boolean) = app.celebrate(r.grade(knew))
  Frame(deck.name, close, r to r.index, if (item == null) null else nth(r.index + 1, r.items.size), if (item == null) null else r.index.toFloat() / r.items.size,
    if (item == null) null else if (r.allOpen) D("1 not yet, 2 knew it, Esc closes", "1 noch nicht, 2 gewusst, Esc schließt") else D("Space shows the words, Esc closes", "Leertaste zeigt die Wörter, Esc schließt"),
    keys = { e -> when {
      item == null -> if (e.isEnter && r.finished) { close(); true } else false
      !r.allOpen && (e.key == Key.Spacebar || e.isEnter) -> { r.revealAll(); true }
      r.allOpen && digit(e.key) == 0 -> { grade(false); true }
      r.allOpen && digit(e.key) == 1 -> { grade(true); true }
      else -> false
    } },
    bottom = if (item == null) null else ({
      if (r.allOpen) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { QuietButton(L("gapsNotYet"), Modifier.weight(1f).height(52.dp)) { grade(false) }; PrimaryButton(L("gapsKnew"), Modifier.weight(1f).height(52.dp)) { grade(true) } }
      else PrimaryButton(L("gapsReveal"), Modifier.fillMaxWidth().height(52.dp)) { r.revealAll() }
    })) {
    when {
      r.items.isEmpty() -> Empty(AppIcons.Gaps, L("gapsNoneTitle"), L("gapsNoneText"))
      item == null -> percent(r.known, r.items.size).let { p -> Result(p, L("gapsResult", "n" to r.known, "total" to r.items.size), L(if (p >= 80) "quizExcellent" else if (p >= 50) "quizNiceKeepPracticing" else "quizKeepAtIt"), { times++ }, close) }
      else -> Panel(padding = 28.dp) {
        val (large, small) = cardStyles()
        CardSide(if (item.text.inQuestion) item.card.answer else item.card.question, small, Modifier.fillMaxWidth().alpha(0.7f))
        Line()
        for (line in remember(item) { gapLines(item.text) }) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
          for (unit in line) Row(verticalAlignment = Alignment.CenterVertically) { for (i in unit) when (val x = item.text.pieces[i]) {
            is GapText.Piece.Word -> Text(x.text, style = large.copy(fontWeight = FontWeight.Normal), color = C.text)
            is GapText.Piece.Gap -> {
              val shown = i in r.open
              val label = L("gapsGapN", "n" to item.gaps.indexOf(i) + 1)
              // Keeps its place, so nothing moves when it opens
              Box(Modifier.clip(RoundedCornerShape(10.dp)).background(if (shown) C.highlight.copy(alpha = 0.6f) else C.sprigFill).clickable(!shown, role = Role.Button) { r.reveal(i) }.then(if (shown) Modifier else Modifier.semantics { contentDescription = label }).padding(horizontal = 10.dp, vertical = 4.dp)) {
                Text(if (shown) x.text else x.text.replace(Regex("\\S"), "\u2007"), Modifier.widthIn(min = 40.dp), style = large, color = C.sprig, textAlign = TextAlign.Center)
              }
            }
            else -> {}
          } }
        }
        Text(L(if (r.allOpen) "gapsGrade" else "gapsHint"), Modifier.fillMaxWidth().padding(top = 8.dp), style = T.sub, color = C.subtle, textAlign = TextAlign.Center)
      }
    }
  }
}

/** Lines of units; a unit is what belongs together without a space. */
fun gapLines(text: GapText): List<List<List<Int>>> {
  val out = arrayListOf(ArrayList<ArrayList<Int>>())
  var joined = false
  text.pieces.forEachIndexed { i, x -> when (x) {
    GapText.Piece.LineBreak -> { out += ArrayList<ArrayList<Int>>(); joined = false }
    GapText.Piece.Joint -> joined = true
    else -> { if (joined && out.last().isNotEmpty()) out.last().last() += i else out.last() += arrayListOf(i); joined = false }
  } }
  return out.filter { it.isNotEmpty() }
}

@Composable
private fun MatchView(deck: Deck, close: () -> Unit) {
  val app = LocalApp.current
  var times by remember { mutableIntStateOf(0) }
  val r = remember(times) { MatchRound(app.store, app.prefs, deck) }
  var now by remember(r) { mutableIntStateOf(0) }
  LaunchedEffect(r) { while (r.time == null) { now = r.seconds.toInt(); delay(250) } }
  LaunchedEffect(r, r.wrong) { if (r.wrong.isNotEmpty()) { delay(500); r.forgive() } }
  fun seconds(s: Double) = L("matchSeconds", "n" to "%.1f".format(Strings.locale, s))
  val t = r.time
  val playing = r.tiles.isNotEmpty() && t == null
  Frame("${L("matchTitle")} · ${deck.name}", close, r to (t == null), if (playing) clockText(now) else null, if (playing) r.solved.size.toFloat() / r.tiles.size else null,
    keys = { e -> if (e.isEnter && t != null) { times++; true } else false }) {
    when {
      r.tiles.isEmpty() -> Empty(AppIcons.Match, L("quizNotEnoughCards"), L("matchNeedsCards"))
      t != null -> Panel(padding = 32.dp) { Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
        Badge(if (r.record) AppIcons.Trophy else AppIcons.Check, 72.dp, C.onSprig, C.sprig)
        Text(seconds(t), style = T.hero, color = C.text)
        Text(if (r.record) L("matchNewBest") else L("matchBest", "time" to seconds(r.best ?: t)), style = T.title3, color = C.text)
        if (r.misses > 0) Text(plural(r.misses, "matchMissOne", "matchMissMany"), style = T.sub, color = C.subtle)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { QuietButton(L("swipeDone"), icon = AppIcons.Check, onClick = close); PrimaryButton(L("matchAgain"), icon = AppIcons.Refresh) { times++ } }
      } }
      else -> {
        Text(D("Click a question, then its answer", "Klicke eine Frage an, dann ihre Antwort"), style = T.sub, color = C.subtle)
        for (row in r.tiles.chunked(4)) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          for (x in row) MatchTile(x, r.picked?.id == x.id, x.id in r.wrong, x.id in r.solved, Modifier.weight(1f).height(132.dp)) { app.celebrate(r.pick(x)) }
          repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
      }
    }
  }
}

@Composable
private fun MatchTile(t: MatchGame.Tile, on: Boolean, bad: Boolean, gone: Boolean, modifier: Modifier, pick: () -> Unit) {
  if (gone) { Spacer(modifier); return }
  val shape = RoundedCornerShape(18.dp)
  // Questions are green, answers white; the chosen one is filled
  Box(modifier.clip(shape).background(if (bad) C.danger.copy(alpha = 0.16f) else if (on) C.sprig else if (t.isQuestion) C.sprigFill else C.surface).border(2.dp, if (bad) C.danger else if (t.isQuestion) Color.Transparent else C.line, shape)
    .clickable(role = Role.Button, onClick = pick).semantics { selected = on }.padding(10.dp), Alignment.Center) {
    Text(t.text, style = if (t.text.length > 45) T.foot else if (t.isQuestion) T.subBold else T.sub, color = if (on) C.onSprig else C.text, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
  }
}

@Composable
private fun ExamView(deck: Deck, close: () -> Unit) {
  val app = LocalApp.current
  val r = remember { ExamRound(app.store, app.prefs, deck) }
  var leave by remember { mutableStateOf(false) }
  var ask by remember { mutableStateOf(false) }
  var left by remember { mutableIntStateOf(0) }
  val running = r.stage == ExamRound.Stage.RUNNING
  fun handIn() { ask = false; r.handIn().let { all -> app.celebrate(all.firstOrNull { it.leveledUp } ?: all.firstOrNull { it.newAchievements.isNotEmpty() } ?: all.firstOrNull()) } }
  fun next() { if (!r.last) r.move(1) else if (r.open > 0) ask = true else handIn() }
  val back = { if (running && r.answers.isNotEmpty()) leave = true else close() }
  LaunchedEffect(running) { while (running && r.timed) { left = r.left(); if (left <= 0) { handIn(); break }; delay(300) } }
  val q = r.question
  val typing = running && q?.task == PracticeExam.Task.Typed
  Frame(if (running) deck.name else "${L("examTitle")} · ${deck.name}", back, r.stage to r.index,
    if (running) nth(r.index + 1, r.questions.size) + if (r.timed) " · " + clockText(left.coerceAtLeast(0)) else "" else null, if (running) (r.questions.size - r.open).toFloat() / r.questions.size else null,
    if (!running) null else if (typing) D("Enter goes on, Esc closes", "Enter geht weiter, Esc schließt") else D("Number keys choose, Enter goes on, Esc closes", "Zifferntasten wählen, Enter geht weiter, Esc schließt"), ownFocus = !typing,
    keys = { e -> val n = if (typing) null else digit(e.key); when {
      !running || q == null -> false
      n != null -> { when (val task = q.task) {
        is PracticeExam.Task.Choice -> task.options.getOrNull(n)?.let { r.answer(PracticeExam.Response.Picked(it)) }
        is PracticeExam.Task.Statement -> if (n < 2) r.answer(PracticeExam.Response.Verdict(n == 0))
        PracticeExam.Task.Typed -> {}
      }; true }
      e.isEnter -> { next(); true }
      else -> false
    } },
    bottom = when {
      r.possible.isEmpty() || r.stage == ExamRound.Stage.DONE -> null
      running -> ({ Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { QuietButton(L("examPrevious"), Modifier.height(52.dp), AppIcons.Back, r.index > 0) { r.move(-1) }; PrimaryButton(L(if (r.last) "examHandIn" else "examNext"), Modifier.weight(1f).height(52.dp)) { next() } } })
      else -> ({ PrimaryButton(L("examStart"), Modifier.fillMaxWidth().height(52.dp)) { r.begin() } })
    }) {
    when {
      r.possible.isEmpty() -> Empty(AppIcons.Exam, L("quizNotEnoughCards"), L("examNeedsCards"))
      r.stage == ExamRound.Stage.SETUP -> ExamSetup(r, deck)
      running && q != null -> {
        Prompt(q.card.question)
        when (val task = q.task) {
          is PracticeExam.Task.Choice -> task.options.forEachIndexed { i, o -> Option(o.text, "${i + 1}", if ((r.answers[q.id] as? PracticeExam.Response.Picked)?.option == o) 4 else 0) { r.answer(PracticeExam.Response.Picked(o)) } }
          is PracticeExam.Task.Statement -> {
            Panel { Text(L("examIsThisRight"), style = T.sub, color = C.subtle); Text(task.shown, style = cardStyles().second.copy(fontWeight = FontWeight.SemiBold), color = C.text) }
            val v = (r.answers[q.id] as? PracticeExam.Response.Verdict)?.value
            Option(L("examTrue"), "1", if (v == true) 4 else 0) { r.answer(PracticeExam.Response.Verdict(true)) }
            Option(L("examFalse"), "2", if (v == false) 4 else 0) { r.answer(PracticeExam.Response.Verdict(false)) }
          }
          PracticeExam.Task.Typed -> {
            val field = remember { FocusRequester() }
            LaunchedEffect(q.id) { runCatching { field.requestFocus() } }
            Field((r.answers[q.id] as? PracticeExam.Response.Text)?.text.orEmpty(), L("typeYourAnswer"), Modifier.focusRequester(field)) { r.answer(PracticeExam.Response.Text(it)) }
          }
        }
      }
      else -> ExamResults(r, deck, close)
    }
  }
  if (leave) Ask(L("examLeaveTitle"), L("examLeaveText"), L("examLeave"), true, { leave = false }) { close() }
  if (ask) Ask(L("examHandInTitle"), plural(r.open, "examUnansweredOne", "examUnansweredMany"), L("examHandIn"), close = { ask = false }) { handIn() }
}

@Composable
private fun ExamSetup(r: ExamRound, deck: Deck) {
  val app = LocalApp.current
  Text(L("examIntro"), Modifier.fillMaxWidth(), style = T.sub, color = C.subtle)
  Panel {
    SettingRow(L("examQuestions")) { Segments(listOf(10, 20, 30, 50).map { it to "$it" }, r.count) { r.count = it } }
    Line()
    SettingRow(L("examTimeLimit"), L("examTimeLimitHint")) { Switch(r.timed, { r.timed = it }) }
  }
  SectionTitleLeft(L("examKinds"))
  Panel { PracticeExam.Kind.entries.filter { it in r.possible }.forEachIndexed { i, k -> if (i > 0) Line(); SettingRow(L(k.labelKey)) { Switch(k in r.chosen, { r.set(k, it) }) } } }
  val past = app.prefs.examResults(deck.id)
  if (past.isNotEmpty()) {
    SectionTitleLeft(L("examPast"))
    Panel { past.takeLast(5).reversed().forEachIndexed { i, x -> if (i > 0) Line(); SettingRow(dayText(x.date.atZone(ZoneId.systemDefault()).toLocalDate())) { Text(percentText(x.percent), style = T.head, color = if (x.percent >= 50) C.sprig else C.danger) } } }
  }
}

@Composable private fun SectionTitleLeft(text: String) = Box(Modifier.fillMaxWidth()) { SectionTitle(text) }

@Composable
private fun ExamResults(r: ExamRound, deck: Deck, close: () -> Unit) {
  val app = LocalApp.current
  val wrong = remember(r.questions) { r.wrong }
  val right = r.questions.size - wrong.size
  val now = percent(right, r.questions.size)
  val before = remember(r.questions) { app.prefs.examResults(deck.id).dropLast(1).lastOrNull()?.percent }
  var all by remember { mutableStateOf(false) }
  Panel(padding = 32.dp) { Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
    Score(now)
    Text(L("quizResultCorrect", "n" to right, "total" to r.questions.size), style = T.head, color = C.text)
    Text(clockText(r.took) + if (before != null && before != now) " · " + L(if (now > before) "examBetter" else "examWorse", "n" to kotlin.math.abs(now - before)) else "", style = T.sub, color = C.subtle)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      QuietButton(L("examAgain"), icon = AppIcons.Refresh) { r.again() }
      if (wrong.isEmpty()) PrimaryButton(L("swipeDone"), icon = AppIcons.Check, onClick = close)
      else { QuietButton(L("swipeDone"), icon = AppIcons.Check, onClick = close); PrimaryButton(plural(wrong.size, "examDrillOne", "examDrillMany"), icon = AppIcons.Play) { app.go(Place.Study(listOf(RoundRequest(deck.id, wrong.map { it.card.index })), Place.InDeck(deck.id))) } }
    }
  } }
  val showAll = all || wrong.isEmpty()
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.weight(1f)) { SectionTitle(L(if (showAll) "examAllAnswers" else "examWrongAnswers")) }
    if (wrong.isNotEmpty() && wrong.size < r.questions.size) TextButton({ all = !all }) { Text(L(if (all) "examShowWrong" else "examShowAll")) }
  }
  Panel { (if (showAll) r.questions else wrong).forEachIndexed { i, q ->
    if (i > 0) Line()
    val a = r.answers[q.id]
    val ok = PracticeExam.isRight(q, a)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
      Icon(if (ok) AppIcons.Check else AppIcons.Close, L(if (ok) "typeCorrect" else "typeNotQuite"), tint = if (ok) C.sprig else C.danger)
      Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
        CardLine(q.card.question, style = T.bodyBold, lines = 6)
        if (!ok) Text(L("examYourAnswer", "answer" to given(q, a)), style = T.sub, color = C.subtle)
        Text(q.correct, style = T.body, color = C.sprig)
      }
    }
  } }
}

private fun given(q: PracticeExam.Question, r: PracticeExam.Response?) = when (r) {
  is PracticeExam.Response.Picked -> r.option.text
  is PracticeExam.Response.Verdict -> "${(q.task as? PracticeExam.Task.Statement)?.shown.orEmpty()} – ${L(if (r.value) "examTrue" else "examFalse")}"
  is PracticeExam.Response.Text -> r.text.ifBlank { "–" }
  null -> "–"
}
