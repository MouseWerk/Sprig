package com.mousewerk.sprig.ui

import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.app.Haptics
import com.mousewerk.sprig.app.StudyRequest
import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The frame of every question mode: progress on top, scrolling content, the main button always in reach. */
@Composable
private fun Round(p: PaddingValues, done: Int, total: Int, bottom: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
  val app = LocalApp.current
  val value = done.toFloat() / max(1, total)
  Column(Modifier.fillMaxSize().padding(p).consumeWindowInsets(p).imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
    Row(Modifier.widthIn(max = 600.dp).fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
      Bar(value, Modifier.weight(1f), 5.dp)
      if (app.prefs.bool(Prefs.FOCUS_PLANT)) SessionPlant(value)
    }
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
      Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally, content)
    }
    Box(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) { bottom() }
  }
}

/** The surface of a card. Cards still to come peek out below it, as in Swipe, and it blushes with the answer. */
@Composable
private fun Modifier.studySurface(left: Int = 0, right: Boolean? = null): Modifier {
  val shape = RoundedCornerShape(32.dp)
  val base = C.surface
  val fill by animateColorAsState(when (right) { true -> C.sprigFill; false -> C.danger.copy(alpha = 0.12f).compositeOver(base); null -> base }, tween(260), label = "blush")
  val below = if (left <= 0) Modifier else Modifier.padding(bottom = 20.dp).drawBehind {
    for (n in minOf(left, 2) downTo 1) {
      val x = 14.dp.toPx() * n
      drawRoundRect(base.copy(alpha = if (n == 1) 0.8f else 0.5f), Offset(x, 10.dp.toPx() * n), Size(size.width - 2 * x, size.height), CornerRadius(32.dp.toPx()))
    }
  }
  return then(below).shadow(5.dp, shape, ambientColor = Color.Black.copy(alpha = 0.2f), spotColor = Color.Black.copy(alpha = 0.15f)).background(fill, shape)
}

@Composable
private fun StudyCard(modifier: Modifier = Modifier, min: Int = 190, left: Int = 0, right: Boolean? = null, content: @Composable ColumnScope.() -> Unit) =
  Column(modifier.fillMaxWidth().studySurface(left, right).heightIn(min = min.dp).padding(24.dp),
    Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally, content)

/** The question on its card; the next one fades in. [left] cards wait below, [right] says how it was answered. */
@Composable
private fun Prompt(raw: String, compact: Boolean = false, left: Int = 0, right: Boolean? = null) {
  val still = reduceMotion
  AnimatedContent(raw, transitionSpec = { (fadeIn(tween(200)) + if (still) fadeIn() else scaleIn(tween(240), 0.95f)) togetherWith fadeOut(tween(90)) using SizeTransform(clip = false) }, label = "prompt") { text ->
    StudyCard(min = if (compact) 90 else 190, left = left, right = right) {
      Text(sideName("deckDetailsQuestionLabel"), style = T.footBold, color = C.sprig)
      CardContent(text, if (compact) cardType.answer.copy(fontWeight = FontWeight.SemiBold) else cardType.prompt, center = true)
    }
  }
}

/** Several right answers one after another. */
@Composable
private fun RunPill(run: Int) = AnimatedVisibility(run >= 2, enter = fadeIn(tween(160)) + scaleIn(spring(0.55f, 500f), 0.6f), exit = fadeOut(tween(90))) {
  Row(Modifier.background(C.streak.copy(alpha = 0.12f), CircleShape).padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
    Icon(Icons.Rounded.LocalFireDepartment, null, Modifier.size(18.dp), C.streak); Text(L("studyRun", "n" to run), style = T.subBold, color = C.streak)
  }
}

/** Shakes from side to side each time [count] goes up. */
fun Modifier.shake(count: Int) = composed {
  val a = remember { Animatable(0f) }
  val still = reduceMotion
  LaunchedEffect(count) { if (count > 0 && !still) { for (x in listOf(9f, -8f, 6f, -4f, 2f, 0f)) a.animateTo(x, tween(55)) } }
  graphicsLayer { translationX = a.value * density }
}

/** The end of a round: the score, a word of encouragement, again or done. */
@Composable
fun RoundResult(p: PaddingValues, percent: Int, detail: String, message: String, again: () -> Unit, close: () -> Unit) {
  val app = LocalApp.current
  var ring by remember { mutableFloatStateOf(0f) }
  LaunchedEffect(Unit) { app.haptics.play(Haptics.Event.DONE); ring = percent / 100f }
  Box(Modifier.fillMaxSize()) {
    Page(p) {
      SCard(padding = 28.dp) {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
          Ring(ring, 170.dp, 14.dp) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              Icon(if (percent >= 80) Icons.Rounded.EmojiEvents else if (percent >= 50) Icons.Rounded.Star else Icons.Rounded.Eco, null, Modifier.size(28.dp), C.sprig)
              CountUp(percent, percentSuffix, T.large)
            }
          }
          Text(detail, style = T.body, color = C.subtle, textAlign = TextAlign.Center)
          Text(message, style = T.title3, color = C.text, textAlign = TextAlign.Center)
          Spacer(Modifier.height(4.dp))
          PrimaryButton(L("swipeDone"), onClick = close)
          QuietButton(L("focusTryAgain"), onClick = again)
        }
      }
      SlippingCards()
    }
    Confetti(percent >= 60)
  }
}

private fun percent(n: Int, of: Int) = Srs.jsRound(n.toDouble() / max(1, of) * 100).toInt()

@Composable
private fun Nothing(p: PaddingValues, icon: ImageVector, title: String, text: String? = null) = Box(Modifier.fillMaxSize().padding(p), Alignment.Center) { Empty(icon, title, text) }

// Quiz

private class QuizQuestion(val card: Card, val options: List<PracticeExam.Option>, val correct: String)

private fun quizQuestions(cards: List<Card>, count: Int): List<QuizQuestion> {
  val usable = cards.filter { it.question.isNotBlank() && PracticeExam.key(it.answer).isNotEmpty() }
  val owners = LinkedHashMap<String, Int>()
  for (c in usable) owners.putIfAbsent(PracticeExam.key(c.answer), c.index)
  if (owners.size < 4) return emptyList()
  return usable.shuffled().take(count).map { c ->
    val key = PracticeExam.key(c.answer)
    QuizQuestion(c, ((owners.keys - key).shuffled().take(3).map { PracticeExam.Option(it, owners.getValue(it)) } + PracticeExam.Option(key, c.index)).shuffled(), key)
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuizStudy(deck: Deck, close: () -> Unit) {
  val app = LocalApp.current
  var round by remember { mutableIntStateOf(0) }
  val cards = remember { app.store.studyCards(deck.id) }
  val questions = remember(round) { quizQuestions(cards, app.prefs.int(Prefs.SESSION_LENGTH)) }
  var index by remember(round) { mutableIntStateOf(0) }
  var chosen by remember(round) { mutableStateOf<PracticeExam.Option?>(null) }
  var score by remember(round) { mutableIntStateOf(0) }
  // Right answers in a row
  var run by remember(round) { mutableIntStateOf(0) }
  var done by remember(round) { mutableStateOf(false) }
  var shakes by remember { mutableIntStateOf(0) }
  val clock = remember(round) { StudyClock() }
  val toasts = remember { Toasts() }
  Screen(deck.name, back = close, close = true, subtitle = if (done || questions.isEmpty()) null else L("swipeProgress", "n" to index + 1, "total" to questions.size)) { p ->
    if (questions.isEmpty()) { Nothing(p, Icons.Rounded.Checklist, L("quizNotEnoughCards"), L("quizNotEnoughCardsText")); return@Screen }
    if (done) {
      val pct = percent(score, questions.size)
      RoundResult(p, pct, L("quizResultCorrect", "n" to score, "total" to questions.size), L(if (pct >= 80) "quizExcellent" else if (pct >= 50) "quizNiceKeepPracticing" else "quizKeepAtIt"), { round++ }, close)
      Box(Modifier.fillMaxSize().padding(p)) { toasts.View(Modifier.align(Alignment.TopCenter)) }
      return@Screen
    }
    val q = questions[index]
    val picked = chosen
    Round(p, index + if (picked == null) 0 else 1, questions.size, bottom = {
      if (picked != null) PrimaryButton(L(if (index + 1 < questions.size) "quizNextQuestion" else "quizSeeResults")) {
        app.haptics.play(Haptics.Event.FLIP); chosen = null
        if (index + 1 < questions.size) index++ else { done = true; toasts.show(app, app.store.recordQuizFinished()) }
      }
    }) {
      Prompt(q.card.question, left = questions.size - index - 1, right = picked?.let { it.text == q.correct })
      q.options.forEachIndexed { i, o ->
        val right = o.text == q.correct
        val state = if (picked == null) 0 else if (right) 1 else if (o == picked) 2 else 3
        OptionButton(o.text, "${'A' + i}", state, Modifier.shake(if (state == 2) shakes else 0)) {
          if (chosen != null) return@OptionButton
          chosen = o
          if (right) { score++; run++; app.haptics.play(Haptics.Event.CORRECT) } else {
            app.haptics.play(Haptics.Event.WRONG); shakes++; run = 0
            cards.firstOrNull { it.index == o.card }?.let { app.store.recordConfusion(deck.id, q.card, it) }
          }
          toasts.show(app, app.store.recordStudy(1, clock.take(), if (right) Grade.GOOD else Grade.AGAIN))
        }
      }
      if (picked != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Verdict(picked.text == q.correct, L(if (picked.text == q.correct) "typeCorrect" else "typeNotQuite")); RunPill(run)
      }
    }
    Box(Modifier.fillMaxSize().padding(p)) { toasts.View(Modifier.align(Alignment.TopCenter)) }
  }
}

@Composable
private fun Verdict(right: Boolean, text: String) = Row(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
  Icon(if (right) Icons.Rounded.CheckCircle else Icons.Rounded.Cancel, null, tint = if (right) C.sprig else C.danger); Text(text, style = T.head, color = if (right) C.sprig else C.danger)
}

/** An answer to choose. State: 0 open, 1 right, 2 wrong, 3 neither. */
@Composable
private fun OptionButton(text: String, letter: String, state: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
  val tint = when (state) { 1 -> C.sprig; 2 -> C.danger; else -> Color.Transparent }
  val spoken = when (state) { 1 -> L("typeCorrect"); 2 -> L("typeNotQuite"); else -> "" }
  val shape = RoundedCornerShape(22.dp)
  Row(modifier.fillMaxWidth().graphicsLayer { alpha = if (state == 3) 0.55f else 1f }.clip(shape).press(state == 0, onClick = onClick).background(when (state) { 1 -> C.sprigFill; 2 -> C.danger.copy(alpha = 0.12f); else -> C.surface }).border(2.dp, tint, shape)
    .semantics(mergeDescendants = true) { stateDescription = spoken }.heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Box(Modifier.size(32.dp).background(when (state) { 1 -> C.sprig; 2 -> C.danger; else -> C.sprigFill }, CircleShape).clearAndSetSemantics { }, Alignment.Center) {
      when (state) { 1 -> Icon(Icons.Rounded.Check, null, Modifier.size(20.dp), C.onSprig); 2 -> Icon(Icons.Rounded.Close, null, Modifier.size(20.dp), C.onDanger); else -> Text(letter, style = T.subBold, color = C.sprig) }
    }
    Text(text, Modifier.weight(1f), style = cardType.body.copy(fontWeight = if (state == 1) FontWeight.SemiBold else FontWeight.Normal), color = C.text)
  }
}

// Type

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TypeStudy(deck: Deck, close: () -> Unit) {
  val app = LocalApp.current
  val store = app.store
  var round by remember { mutableIntStateOf(0) }
  val cards = remember(round) { store.roundStarts(); store.studyCards(deck.id).filter { CardText.stripImages(it.answer).isNotBlank() }.shuffled().take(app.prefs.int(Prefs.SESSION_LENGTH)) }
  var index by remember(round) { mutableIntStateOf(0) }
  var typed by remember(round) { mutableStateOf("") }
  var verdict by remember(round) { mutableStateOf<Fuzzy.Verdict?>(null) }
  var before by remember(round) { mutableStateOf<SrsState?>(null) }
  var counted by remember(round) { mutableStateOf(false) }
  var runBefore by remember(round) { mutableIntStateOf(0) }
  var score by remember(round) { mutableIntStateOf(0) }
  // Right answers in a row
  var run by remember(round) { mutableIntStateOf(0) }
  var done by remember(round) { mutableStateOf(false) }
  var shakes by remember { mutableIntStateOf(0) }
  var focused by remember { mutableStateOf(false) }
  val clock = remember(round) { StudyClock() }
  val focus = remember { FocusRequester() }
  val keyboard = LocalSoftwareKeyboardController.current
  val toasts = remember { Toasts() }
  Screen(deck.name, back = close, close = true, subtitle = if (done || cards.isEmpty()) null else L("swipeProgress", "n" to index + 1, "total" to cards.size)) { p ->
    if (cards.isEmpty()) { Nothing(p, Icons.Rounded.Keyboard, L("deckDetailsNoCardsToStudy")); return@Screen }
    if (done) {
      val pct = percent(score, cards.size)
      RoundResult(p, pct, L("quizResultCorrect", "n" to score, "total" to cards.size), L(if (pct >= 80) "typeExcellentRecall" else if (pct >= 50) "typeSolid" else "typeToughRound"), { round++ }, close)
      return@Screen
    }
    val card = cards[index]
    val v = verdict
    val right = v?.let { it != Fuzzy.Verdict.WRONG || counted }
    fun check() {
      if (typed.isBlank() || verdict != null) return
      val r = Fuzzy.checkCard(typed, card.answer)
      verdict = r
      runBefore = run
      if (r != Fuzzy.Verdict.WRONG) { score++; run++; app.haptics.play(Haptics.Event.CORRECT) } else { app.haptics.play(Haptics.Event.WRONG); shakes++; run = 0 }
      val (old, update) = store.typed(card, when (r) { Fuzzy.Verdict.EXACT -> Grade.GOOD; Fuzzy.Verdict.CLOSE -> Grade.CLOSE; else -> Grade.AGAIN }, clock.take())
      before = old
      toasts.show(app, update)
    }
    fun next() { app.haptics.play(Haptics.Event.FLIP); if (index + 1 < cards.size) { index++; typed = ""; verdict = null; counted = false } else { keyboard?.hide(); done = true } }
    LaunchedEffect(index, round) { runCatching { focus.requestFocus() } }
    Round(p, index + if (v == null) 0 else 1, cards.size, bottom = {
      if (v == null) PrimaryButton(L("typeCheck"), enabled = typed.isNotBlank()) { check() } else PrimaryButton(L(if (index + 1 < cards.size) "quizNextQuestion" else "quizSeeResults")) { next() }
    }) {
      Prompt(card.question, focused && !isWide(), cards.size - index - 1, right)
      val tint = when (right) { true -> C.sprig; false -> C.danger; null -> C.sprig }
      OutlinedTextField(typed, { if (verdict == null) typed = it }, Modifier.fillMaxWidth().shake(shakes).focusRequester(focus).onFocusChanged { focused = it.isFocused }, placeholder = { Text(L("typeYourAnswer"), style = cardType.answer, color = C.subtle) }, singleLine = false, maxLines = 4,
        // Stays open after checking, so the keyboard doesn't jump away; the text is locked
        readOnly = v != null, textStyle = cardType.answer, shape = RoundedCornerShape(24.dp),
        trailingIcon = if (right == null) null else ({ Icon(if (right) Icons.Rounded.CheckCircle else Icons.Rounded.Cancel, null, tint = tint) }),
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, false, imeAction = if (v == null) ImeAction.Done else ImeAction.Next), keyboardActions = KeyboardActions(onAny = { if (verdict == null) check() else next() }),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = tint, unfocusedBorderColor = if (right == null) C.line else tint,
          focusedContainerColor = when (right) { true -> C.sprigFill; false -> C.danger.copy(alpha = 0.1f); null -> C.surface }, unfocusedContainerColor = when (right) { true -> C.sprigFill; false -> C.danger.copy(alpha = 0.1f); null -> C.surface }))
      if (v != null) SCard {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
          Verdict(right == true, L(when { v == Fuzzy.Verdict.EXACT -> "typeCorrect"; v == Fuzzy.Verdict.CLOSE -> "typeCloseEnough"; counted -> "typeCountedRight"; else -> "typeNotQuite" }))
          if (right == true) RunPill(run)
        }
        if (v != Fuzzy.Verdict.EXACT) {
          Text(L("quizCorrectAnswer"), Modifier.padding(top = 10.dp), style = T.footBold, color = C.subtle)
          CardContent(CardText.stripImages(card.answer), cardType.body.copy(fontWeight = FontWeight.SemiBold))
        }
        InPdfButton(card, Modifier.padding(top = 12.dp))
        if (v == Fuzzy.Verdict.WRONG && !counted) SmallButton(L("typeMyAnswerWasRight"), Modifier.padding(top = 12.dp)) { app.haptics.play(Haptics.Event.SELECT); counted = true; score++; run = runBefore + 1; store.overrideTyped(card, before) }
      }
    }
    Box(Modifier.fillMaxSize().padding(p)) { toasts.View(Modifier.align(Alignment.TopCenter)) }
  }
}

// Feed

@Composable
fun FeedStudy(deck: Deck, close: () -> Unit) {
  val app = LocalApp.current
  val store = app.store
  var cards by remember { mutableStateOf(store.studyCards(deck.id)) }
  var hide by remember { mutableStateOf(false) }
  var marking by remember { mutableStateOf(false) }
  // By page, so a card asks again when it comes round again
  val open = remember { mutableStateListOf<Int>() }
  val seen = remember { mutableStateListOf<String>() }
  val clock = remember { StudyClock() }
  val toasts = remember { Toasts() }
  // Pages run on past the last card, so the feed never ends; a deck with one card has nowhere to go
  val pager = rememberPagerState { if (cards.size < 2) cards.size else Int.MAX_VALUE }
  val languages = remember { app.languages(deck, cards) }
  var moved by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  // Moving on ends the voice, and every card is felt landing
  LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.drop(1).collect { moved = true; app.quiet(); app.haptics.play(Haptics.Event.LAND) } }
  DisposableEffect(Unit) { onDispose { app.quiet() } }
  // Counting saves, so it waits until the page stands still: never in the middle of a swipe, and not for cards that only fly past
  LaunchedEffect(pager, cards) {
    snapshotFlow { pager.settledPage to pager.isScrollInProgress }.collectLatest { (n, moving) ->
      if (moving || cards.isEmpty()) return@collectLatest
      delay(300)
      val uid = cards[n % cards.size].uid
      if (uid !in seen) { seen += uid; toasts.show(app, store.recordStudy(1, clock.take(), null, 2)) }
    }
  }
  if (cards.isEmpty()) { Screen(deck.name, back = close, close = true) { p -> Nothing(p, Icons.Rounded.SwipeVertical, L("feedNoCards"), L("feedNoCardsText")) }; return }
  fun save(c: Card, q: String, a: String) {
    bump(app, c.question + c.answer, q + a)
    store.saveCard(c, q, a)
    store.card(c.uid)?.let { n -> cards = cards.map { if (it.uid == n.uid) n else it } }
  }
  val tones = C.feed
  Screen(deck.name, back = close, close = true, clear = true, subtitle = L("swipeProgress", "n" to pager.currentPage % cards.size + 1, "total" to cards.size), actions = { PlantToggle() }) { p ->
    val slow = with(LocalDensity.current) { 110.dp.toPx() }
    val fling = remember(pager, slow) { FeedFling(pager, slow) }
    Box(Modifier.fillMaxSize()) {
      VerticalPager(pager, Modifier.fillMaxSize().pointerInput(fling) { fling.watch(this) }, beyondViewportPageCount = 1, flingBehavior = fling) { n ->
        val c = cards[n % cards.size]
        val shown = !hide || n in open
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(tones[n % tones.size]))) {
          FeedCard(c, shown, marking, p, n == 0 && !moved && cards.size > 1, { app.haptics.play(Haptics.Event.FLIP); open += n }) { q, a -> save(c, q, a) }
          // The buttons at the thumb, on every page
          Column(Modifier.align(Alignment.BottomEnd).padding(p).padding(end = 14.dp, bottom = 20.dp), Arrangement.spacedBy(14.dp)) {
            RailButton(Icons.AutoMirrored.Rounded.VolumeUp, L("a11yReadCardAloud")) {
              app.readAloud(if (shown) c.answer else c.question, if (shown) languages.second else languages.first)
              store.bump { it.copy(readAlouds = it.readAlouds + 1) }
            }
            RailButton(if (hide) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, L(if (hide) "a11yShowAnswers" else "a11yHideAnswers"), hide) { app.haptics.play(Haptics.Event.SELECT); hide = !hide; open.clear() }
            RailButton(Icons.Rounded.BorderColor, L("editorHighlightWords"), marking) { app.haptics.play(Haptics.Event.SELECT); marking = !marking }
            RailButton(Icons.Rounded.Shuffle, L("a11yShuffleCards")) { app.haptics.play(Haptics.Event.SELECT); cards = cards.shuffled(); open.clear(); scope.launch { pager.scrollToPage(0); fling.at(0) } }
          }
        }
      }
      val value = seen.size.toFloat() / cards.size
      Row(Modifier.align(Alignment.TopCenter).padding(top = p.calculateTopPadding()).widthIn(max = 640.dp).fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Bar(value, Modifier.weight(1f), 5.dp)
        if (app.prefs.bool(Prefs.FOCUS_PLANT)) SessionPlant(value)
      }
      toasts.View(Modifier.align(Alignment.TopCenter).padding(top = p.calculateTopPadding()))
    }
  }
}

/** Lets go of a page like a video feed: a short flick or push is enough, one page at a time, and it snaps in without swinging. */
private class FeedFling(val pager: PagerState, /** Slower than this, in px/s, only the way counts. */ val slow: Float) : TargetedFlingBehavior {
  private var aim = pager.currentPage
  private var moving = false
  private var down = false
  private var start = 0f
  private var y = 0f
  private var speed = 0f

  /** The feed was put on [page] without a swipe. */
  fun at(page: Int) { aim = page; moving = false }

  /** Only looks on; the pager and the cards get every touch as before. */
  suspend fun watch(input: PointerInputScope) = input.awaitPointerEventScope {
    val tracker = VelocityTracker()
    while (true) {
      val change = awaitPointerEvent(PointerEventPass.Initial).changes.first()
      if (change.pressed && !change.previousPressed) { start = change.position.y; tracker.resetTracking() }
      tracker.addPointerInputChange(change)
      y = change.position.y
      if (down && !change.pressed) speed = -tracker.calculateVelocity().y
      down = change.pressed
    }
  }

  override suspend fun ScrollScope.performFling(initialVelocity: Float, onRemainingDistanceUpdated: (Float) -> Unit): Float {
    val size = pager.layoutInfo.pageSize + pager.layoutInfo.pageSpacing
    var velocity = initialVelocity
    // A page caught while it still snaps in is let go by the pager after the first move,
    // with the finger still down: follow it from here until it really lifts
    if (moving && down) {
      var last = y
      while (down) { withFrameNanos {}; scrollBy(last - y); last = y }
      velocity = speed
    }
    val page = pager.currentPage
    val off = pager.currentPageOffsetFraction
    // Not settledPage: that has already changed when the finger lets go past the middle
    val from = aim
    val target = FeedSnap.target(page, off, from, moving, velocity, slow, if (moving) (start - y) / size else page - from + off).coerceIn(0, pager.pageCount - 1)
    aim = target
    // Stays true when the next touch ends this early
    moving = true
    val way = (target - page - off) * size
    var gone = 0f
    AnimationState(0f, velocity).animateTo(way, spring(Spring.DampingRatioNoBouncy, 500f, 0.5f)) {
      // A hard flick must not shoot past the page
      val to = if (way >= 0) min(value, way) else max(value, way)
      gone += scrollBy(to - gone)
      onRemainingDistanceUpdated(way - gone)
      if (abs(way - gone) < 0.5f) cancelAnimation()
    }
    moving = false
    return 0f
  }
}

@Composable
private fun RailButton(icon: ImageVector, label: String, on: Boolean = false, action: () -> Unit) =
  IconButton(action, Modifier.size(48.dp).semantics { selected = on }, colors = IconButtonDefaults.iconButtonColors(if (on) C.sprig else C.surface.copy(alpha = 0.75f), if (on) C.onSprig else C.sprig)) { Icon(icon, label, Modifier.size(22.dp)) }

/** The question large, the answer below it, clear of the buttons on the right. A long card scrolls inside. */
@Composable
private fun FeedCard(c: Card, shown: Boolean, marking: Boolean, p: PaddingValues, hint: Boolean, reveal: () -> Unit, save: (String, String) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize(), Alignment.TopCenter) {
  val scroll = rememberScrollState()
  // Only a card that is too long may take the finger; otherwise the page has it from the first pixel
  val top = p.calculateTopPadding() + 44.dp
  val bottom = p.calculateBottomPadding()
  val long = scroll.maxValue in 1 until Int.MAX_VALUE
  // A long text fades out below the title instead of running through it
  val fade = if (!long) Modifier else Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val edge = 20.dp.toPx() / size.height
    drawRect(Brush.verticalGradient(0f to Color.Transparent, edge to Color.Black, 1 - edge to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
  }
  Column(Modifier.fillMaxWidth().padding(top = top, bottom = bottom).then(fade).verticalScroll(scroll, enabled = long).heightIn(min = maxHeight - top - bottom).then(if (shown) Modifier else Modifier.clickable(remember { MutableInteractionSource() }, null, onClick = reveal))
    .padding(start = 24.dp, end = 78.dp, top = 20.dp, bottom = 48.dp), Arrangement.Center, Alignment.CenterHorizontally) {
    Column(Modifier.widthIn(max = 620.dp).fillMaxWidth()) {
      // A few words may be big: there is a whole screen for them
      fun TextStyle.times(f: Float) = copy(fontSize = fontSize * f, lineHeight = lineHeight * f)
      val question = cardType.prompt.times(if (CardText.display(c.question).length < 60) 1.4f else 1.15f)
      val answer = cardType.answer.times(if (CardText.display(c.answer).length < 90) 1.15f else 1f)
      Text(if (marking) L("flashcardTapWordsToHighlight") else sideName("deckDetailsQuestionLabel"), style = T.footBold, color = C.sprig)
      Spacer(Modifier.height(12.dp))
      if (marking) Highlightable(c.question, question, false) { save(it, c.answer) } else CardContent(c.question, question)
      Box(Modifier.padding(vertical = 26.dp).size(44.dp, 4.dp).background(C.sprig.copy(alpha = 0.25f), CircleShape))
      if (!shown) FilledTonalButton(reveal, Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.filledTonalButtonColors(C.surface.copy(alpha = 0.75f), C.sprig)) {
        Icon(Icons.Rounded.Visibility, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(L("flashcardTapToRevealAnswer"), style = T.subBold)
      } else {
        Text(sideName("swipeAnswer"), style = T.footBold, color = C.sprig)
        Spacer(Modifier.height(12.dp))
        if (marking) Highlightable(c.answer, answer, false) { save(c.question, it) } else CardContent(c.answer, answer, Modifier.fillMaxWidth())
        if (!marking) InPdfButton(c, Modifier.padding(top = 18.dp))
      }
    }
  }
  if (hint && !long) Row(Modifier.align(Alignment.BottomCenter).padding(p).padding(horizontal = 76.dp, vertical = 16.dp).clearAndSetSemantics {}, Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
    Icon(Icons.Rounded.KeyboardArrowUp, null, Modifier.size(18.dp), C.subtle)
    Text(L("feedSwipeUpForNext"), style = T.footBold, color = C.subtle)
  }
}

private fun bump(app: com.mousewerk.sprig.app.AppModel, before: String, after: String) { if (after.split("==").size > before.split("==").size) app.store.bump { it.copy(highlights = it.highlights + 1) } }

// Gaps

private class GapItem(val card: Card, val gaps: GapText)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GapStudy(deck: Deck, close: () -> Unit) {
  val app = LocalApp.current
  val store = app.store
  var round by remember { mutableIntStateOf(0) }
  val items = remember(round) {
    store.roundStarts()
    val n = app.prefs.int(Prefs.SESSION_LENGTH)
    // Due cards first, then the rest of the deck, until the round is full
    val due = store.dueByPriority(deck.id, n * 3).shuffled()
    val ids = due.map { it.uid }.toSet()
    (due.asSequence() + sequence { yieldAll(store.studyCards(deck.id).filter { it.uid !in ids }.shuffled()) }).mapNotNull { c -> GapText.of(c.question, c.answer)?.let { GapItem(c, it) } }.take(n).toList()
  }
  var index by remember(round) { mutableIntStateOf(0) }
  var open by remember(round) { mutableStateOf(emptySet<Int>()) }
  var known by remember(round) { mutableIntStateOf(0) }
  var done by remember(round) { mutableStateOf(false) }
  val clock = remember(round) { StudyClock() }
  val toasts = remember { Toasts() }
  Screen(deck.name, back = close, close = true, subtitle = if (done || items.isEmpty()) null else L("swipeProgress", "n" to index + 1, "total" to items.size)) { p ->
    if (items.isEmpty()) { Nothing(p, Icons.Rounded.EditNote, L("gapsNoneTitle"), L("gapsNoneText")); return@Screen }
    if (done) {
      val pct = percent(known, items.size)
      RoundResult(p, pct, L("gapsResult", "n" to known, "total" to items.size), L(if (pct >= 80) "quizExcellent" else if (pct >= 50) "quizNiceKeepPracticing" else "quizKeepAtIt"), { round++ }, close)
      return@Screen
    }
    val item = items[index]
    val gaps = item.gaps.pieces.indices.filter { item.gaps.pieces[it] is GapText.Piece.Gap }
    val all = open.size >= gaps.size
    fun grade(g: Int) {
      app.haptics.play(if (g >= 4) Haptics.Event.GOOD else Haptics.Event.AGAIN)
      toasts.show(app, store.swipe(item.card, g, clock.take()).update)
      if (g >= 4) known++
      open = emptySet()
      if (index + 1 < items.size) index++ else done = true
    }
    Round(p, index, items.size, bottom = {
      if (all) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { QuietButton(L("gapsNotYet"), Modifier.weight(1f)) { grade(Grade.AGAIN) }; PrimaryButton(L("gapsKnew"), Modifier.weight(1f)) { grade(Grade.GOOD) } }
      else PrimaryButton(L("gapsReveal")) { app.haptics.play(Haptics.Event.FLIP); open = gaps.toSet() }
    }) {
      StudyCard(min = 280, left = items.size - index - 1) {
        CardContent(if (item.gaps.inQuestion) item.card.answer else item.card.question, cardType.body.copy(fontWeight = FontWeight.Medium), center = true, color = C.subtle)
        Box(Modifier.size(44.dp, 4.dp).background(C.sprigFill, CircleShape))
        // Lines of units; a unit is what belongs together without a space
        val lines = remember(item) {
          val out = arrayListOf(ArrayList<ArrayList<Int>>()); var joined = false
          item.gaps.pieces.forEachIndexed { i, x -> when (x) { GapText.Piece.LineBreak -> { out += ArrayList<ArrayList<Int>>(); joined = false }; GapText.Piece.Joint -> joined = true
            else -> { if (joined && out.last().isNotEmpty()) out.last().last() += i else out.last() += arrayListOf(i); joined = false } } }
          out.filter { it.isNotEmpty() }
        }
        val space = with(LocalDensity.current) { 6.sp.toDp() }
        for (line in lines) FlowRow(horizontalArrangement = Arrangement.spacedBy(space, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
          for (unit in line) FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
            for (i in unit) when (val x = item.gaps.pieces[i]) {
              is GapText.Piece.Word -> Text(x.text, style = cardType.prompt.copy(fontWeight = FontWeight.Normal), color = C.text)
              is GapText.Piece.Gap -> Gap(x.text, i in open, gaps.indexOf(i) + 1) { app.haptics.play(Haptics.Event.FLIP); open = open + i }
              else -> {}
            }
          }
        }
      }
      Text(L(if (all) "gapsGrade" else "gapsHint"), style = T.sub, color = C.subtle, textAlign = TextAlign.Center)
      if (all) InPdfButton(item.card)
    }
    Box(Modifier.fillMaxSize().padding(p)) { toasts.View(Modifier.align(Alignment.TopCenter)) }
  }
}

/** A hidden word that keeps its place, so nothing moves when it opens. */
@Composable
private fun Gap(word: String, shown: Boolean, n: Int, open: () -> Unit) {
  val a by animateFloatAsState(if (shown) 1f else 0f, tween(200), label = "gap")
  val spoken = if (shown) word else L("gapsGapN", "n" to n)
  Box(Modifier.clip(RoundedCornerShape(12.dp)).background(if (shown) C.highlight.copy(alpha = 0.6f) else C.sprigFill).clickable(!shown, onClick = open).clearAndSetSemantics { contentDescription = spoken; if (!shown) { role = Role.Button; onClick { open(); true } } }
    .defaultMinSize(56.dp, 48.dp).padding(horizontal = 10.dp, vertical = 4.dp), Alignment.Center) {
    Text(word, Modifier.graphicsLayer { alpha = a }, style = cardType.prompt, color = C.sprig)
    if (!shown) Box(Modifier.matchParentSize(), Alignment.BottomCenter) { Box(Modifier.padding(bottom = 6.dp).fillMaxWidth().height(2.dp).background(C.sprig.copy(alpha = 0.6f), CircleShape)) }
  }
}

// Match

@Composable
fun MatchStudy(deck: Deck, close: () -> Unit) {
  val app = LocalApp.current
  val huge = hugeText()
  var round by remember { mutableIntStateOf(0) }
  val cards = remember { app.store.studyCards(deck.id) }
  val tiles = remember(round) { MatchGame.tiles(cards.map { it.source }, if (huge) 4 else 6) }
  var picked by remember(round) { mutableStateOf<MatchGame.Tile?>(null) }
  var solved by remember(round) { mutableStateOf(emptySet<Int>()) }
  var wrong by remember(round) { mutableStateOf(emptySet<Int>()) }
  var misses by remember(round) { mutableIntStateOf(0) }
  var time by remember(round) { mutableStateOf<Double?>(null) }
  var record by remember(round) { mutableStateOf(false) }
  val best = remember(round) { app.prefs.matchBest(deck.id) }
  val start = remember(round) { System.nanoTime() }
  var now by remember(round) { mutableIntStateOf(0) }
  LaunchedEffect(round) { while (time == null) { now = ((System.nanoTime() - start) / 1e9).toInt(); delay(250) } }
  LaunchedEffect(wrong) { if (wrong.isNotEmpty()) { delay(500); wrong = emptySet() } }
  fun seconds(s: Double) = L("matchSeconds", "n" to "%.1f".format(Strings.locale, s))
  Screen(L("matchTitle"), back = close, close = true, subtitle = deck.name, actions = { if (tiles.isNotEmpty() && time == null) { val label = L("matchTime"); Text(clock(now.toDouble()), Modifier.padding(end = 16.dp).semantics { contentDescription = "$label ${clock(now.toDouble())}" }, style = T.head, color = C.text) } }) { p ->
    val t = time
    if (tiles.isEmpty()) { Nothing(p, Icons.Rounded.GridView, L("quizNotEnoughCards"), L("matchNeedsCards")); return@Screen }
    if (t != null) {
      Box(Modifier.fillMaxSize()) {
        Page(p) { SCard(padding = 28.dp) { Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
          IconBadge(if (record) Icons.Rounded.EmojiEvents else Icons.Rounded.Verified, 88.dp)
          Text(seconds(t), style = T.hero, color = C.text)
          Text(if (record) L("matchNewBest") else L("matchBest", "time" to seconds(best ?: t)), style = T.title3, color = C.text, textAlign = TextAlign.Center)
          if (misses > 0) Text(plural(misses, "matchMissOne", "matchMissMany"), style = T.sub, color = C.subtle)
          PrimaryButton(L("matchAgain")) { round++ }
          QuietButton(L("swipeDone"), onClick = close)
        } } }
        Confetti(record)
      }
      return@Screen
    }
    fun pick(x: MatchGame.Tile) {
      if (x.id in solved || wrong.isNotEmpty()) return
      val first = picked
      if (first == null || first.id == x.id || first.isQuestion == x.isQuestion) { app.haptics.play(Haptics.Event.SELECT); picked = if (first?.id == x.id) null else x; return }
      picked = null
      if (first.card == x.card) {
        app.haptics.play(Haptics.Event.CORRECT)
        solved = solved + first.id + x.id
        if (solved.size == tiles.size) {
          // A second for every wrong pair, so guessing doesn't pay
          val s = (System.nanoTime() - start) / 1e9 + misses
          record = app.prefs.saveMatch(deck.id, s)
          app.store.recordStudy(tiles.size / 2, min(s.toInt(), 300), null, tiles.size / 2)
          app.haptics.play(if (record) Haptics.Event.ACHIEVEMENT else Haptics.Event.DONE)
          time = s
        }
      } else {
        app.haptics.play(Haptics.Event.WRONG); misses++
        val a = cards.firstOrNull { it.index == first.card }; val b = cards.firstOrNull { it.index == x.card }
        if (a != null && b != null) app.store.recordConfusion(deck.id, a, b)
        wrong = setOf(first.id, x.id)
      }
    }
    Column(Modifier.fillMaxSize().padding(p).padding(horizontal = 6.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
      Bar(solved.size.toFloat() / tiles.size, Modifier.widthIn(max = 860.dp).padding(horizontal = 14.dp).padding(bottom = 10.dp), 6.dp)
      Text(L("matchHint"), Modifier.padding(horizontal = 10.dp).padding(bottom = 4.dp), style = T.sub, color = C.subtle, textAlign = TextAlign.Center)
      BoxWithConstraints(Modifier.widthIn(max = 860.dp).weight(1f)) {
        val columns = if (huge) 2 else if (isWide()) 4 else 3
        val rows = tiles.chunked(columns)
        val height = ((maxHeight - 16.dp - 10.dp * (rows.size - 1)) / rows.size).coerceIn(if (huge) 140.dp else 84.dp, 190.dp)
        // Room around the tiles for the chosen one, which grows
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp)) {
          for (row in rows) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (x in row) Tile(x, picked?.id == x.id, x.id in wrong, x.id in solved, misses, Modifier.weight(1f).height(height)) { pick(x) }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
          }
        }
      }
    }
  }
}

@Composable
private fun Tile(t: MatchGame.Tile, on: Boolean, bad: Boolean, gone: Boolean, shakes: Int, modifier: Modifier, pick: () -> Unit) {
  val a by animateFloatAsState(if (gone) 0f else 1f, tween(220), label = "tile")
  val lift by animateFloatAsState(if (on && !reduceMotion) 1f else 0f, spring(0.6f, 600f), label = "lift")
  // Questions are green, answers white; the chosen one is filled
  val base = if (t.isQuestion) C.sprigFill else C.surface
  val fill by animateColorAsState(if (bad) C.danger.copy(alpha = 0.16f).compositeOver(base) else if (on) C.sprig else base, tween(140), label = "fill")
  val shape = RoundedCornerShape(24.dp)
  Box(modifier.shake(if (bad) shakes else 0).graphicsLayer { alpha = a; scaleX = (0.6f + 0.4f * a) * (1 + 0.04f * lift); scaleY = scaleX; shadowElevation = if (gone) 0f else (2.dp + 6.dp * lift).toPx(); this.shape = shape; ambientShadowColor = Color.Black.copy(alpha = 0.2f); spotShadowColor = Color.Black.copy(alpha = 0.2f) }
    .then(if (gone) Modifier.clearAndSetSemantics { } else Modifier.semantics { selected = on }).clip(shape).press(!gone, onClick = pick)
    .background(fill).border(2.dp, if (bad) C.danger else Color.Transparent, shape).padding(8.dp), Alignment.Center) {
    val style = if (t.isQuestion) T.subBold else T.sub
    // The longest word decides how large the text may get: a word never breaks in the middle
    val measure = androidx.compose.ui.text.rememberTextMeasurer()
    BoxWithConstraints(contentAlignment = Alignment.Center) {
      val room = constraints.maxWidth
      val most = remember(t.text, room, style) {
        val word = t.text.split(Regex("\\s+")).maxOfOrNull { measure.measure(it, style, softWrap = false).size.width } ?: 0
        (if (word > 0) (room * 0.97f / word).coerceIn(0.45f, 1.1f) else 1f)
      }
      Text(t.text, color = if (on) C.onSprig else C.text, style = style, textAlign = TextAlign.Center, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(style.fontSize * minOf(0.6f, most * 0.95f), style.fontSize * most, style.fontSize * 0.02f))
    }
  }
}

// Practice exam

private const val SECONDS_EACH = 30

@Composable
fun ExamStudy(deck: Deck, close: () -> Unit) {
  val app = LocalApp.current
  val store = app.store
  val cards = remember { store.studyCards(deck.id) }
  val sources = remember { cards.map { it.source } }
  val possible = remember { PracticeExam.possibleKinds(sources) }
  var kinds by remember { mutableStateOf(PracticeExam.Kind.entries.toSet()) }
  var count by remember { mutableIntStateOf(20) }
  var timed by remember { mutableStateOf(false) }
  // 0 setting up, 1 running, 2 handed in
  var stage by remember { mutableIntStateOf(0) }
  var questions by remember { mutableStateOf(emptyList<PracticeExam.Question>()) }
  val answers = remember { mutableStateMapOf<Int, PracticeExam.Response>() }
  var index by remember { mutableIntStateOf(0) }
  var started by remember { mutableLongStateOf(0L) }
  var took by remember { mutableIntStateOf(0) }
  var leave by remember { mutableStateOf(false) }
  var handIn by remember { mutableStateOf(false) }
  var left by remember { mutableIntStateOf(0) }
  val chosen = kinds intersect possible
  val open = questions.count { answers[it.id]?.isEmpty != false }

  fun finish() {
    if (stage != 1) return
    took = max(1, ((System.currentTimeMillis() - started) / 1000).toInt())
    val right = questions.count { PracticeExam.isRight(it, answers[it.id]) }
    val answered = questions.size - open
    for (q in questions) (answers[q.id] as? PracticeExam.Response.Picked)?.let { r -> if (r.option.text != q.correct) { val a = cards.firstOrNull { it.index == q.card.index }; val b = cards.firstOrNull { it.index == r.option.card }; if (a != null && b != null) store.recordConfusion(deck.id, a, b) } }
    // Idle time doesn't count as study time
    val seconds = min(took, questions.size * 60)
    if (right > 0) store.recordStudy(right, seconds, Grade.GOOD)
    if (answered - right > 0) store.recordStudy(answered - right, if (right > 0) 0 else seconds, Grade.AGAIN)
    if (answered > 0) { store.recordQuizFinished(); app.prefs.addExam(deck.id, PracticeExam.Result(nowMs(), right, questions.size)) }
    app.haptics.play(Haptics.Event.DONE)
    stage = 2
  }
  val end by rememberUpdatedState(::finish)
  // Measured against the clock on the wall, so time in the background counts too
  LaunchedEffect(stage, started) {
    if (stage == 1 && timed) while (true) {
      left = (questions.size * SECONDS_EACH - (System.currentTimeMillis() - started) / 1000).toInt()
      if (left <= 0) { end(); break }
      delay(300)
    }
  }
  val back = { if (stage == 1 && answers.isNotEmpty()) leave = true else close() }
  androidx.activity.compose.BackHandler(stage == 1 && answers.isNotEmpty()) { leave = true }
  Screen(if (stage == 0) L("examTitle") else deck.name, back = back, close = true, subtitle = if (stage == 1) L("swipeProgress", "n" to index + 1, "total" to questions.size) else null, actions = {
    if (stage == 1 && timed) { val label = L("examTimeLeft"); Text(clock(left.toDouble()), Modifier.padding(end = 16.dp).semantics { contentDescription = "$label ${clock(left.toDouble())}" }, style = T.head, color = if (left < 30) C.danger else C.text) }
  }) { p ->
    when {
      possible.isEmpty() -> Nothing(p, Icons.Rounded.School, L("quizNotEnoughCards"), L("examNeedsCards"))
      stage == 0 -> Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
          Page(PaddingValues(top = p.calculateTopPadding())) {
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
              IconBadge(Icons.Rounded.School, 72.dp); Text(deck.name, style = T.title2, color = C.text, textAlign = TextAlign.Center); Text(L("examIntro"), style = T.sub, color = C.subtle, textAlign = TextAlign.Center)
            }
            Group(footer = L("examTimeLimitHint")) {
              ChoiceRow(L("examQuestions"), listOf(10, 20, 30, 50).map { it to number(it) }, count) { count = it }
              Line(); ToggleRow(L("examTimeLimit"), timed) { timed = it }
            }
            Group(header = L("examKinds")) {
              PracticeExam.Kind.entries.filter { it in possible }.forEachIndexed { i, k ->
                if (i > 0) Line(56.dp)
                ToggleRow(L(k.labelKey), k in chosen, when (k) { PracticeExam.Kind.CHOICE -> Icons.Rounded.Checklist; PracticeExam.Kind.STATEMENT -> Icons.Rounded.Rule; PracticeExam.Kind.TYPED -> Icons.Rounded.Keyboard }) { on -> if (on) kinds = kinds + k else if (chosen.size > 1) kinds = kinds - k }
              }
            }
            val past = app.prefs.examResults(deck.id)
            if (past.isNotEmpty()) Group(header = L("examPast")) {
              past.takeLast(5).reversed().forEachIndexed { i, r -> if (i > 0) Line(); ListRow(dayText(r.date), end = { Text(percentText(r.percent), style = T.head, color = if (r.percent >= 50) C.sprig else C.danger) }) }
            }
          }
        }
        Box(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 600.dp).padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = p.calculateBottomPadding() + 12.dp)) {
          PrimaryButton(L("examStart")) {
            questions = PracticeExam.build(sources, count, chosen)
            if (questions.isNotEmpty()) { answers.clear(); index = 0; started = System.currentTimeMillis(); left = questions.size * SECONDS_EACH; stage = 1; app.haptics.play(Haptics.Event.SELECT) }
          }
        }
      }
      stage == 1 -> {
        val q = questions[index]
        fun move(step: Int) { if (step > 0 && index + 1 >= questions.size) { if (open > 0) handIn = true else finish() } else index = max(0, index + step) }
        Round(p, questions.size - open, questions.size, bottom = {
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton({ move(-1) }, Modifier.size(64.dp, 54.dp), index > 0, contentPadding = PaddingValues(0.dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, L("examPrevious")) }
            PrimaryButton(L(if (index + 1 < questions.size) "examNext" else "examHandIn"), Modifier.weight(1f)) { move(1) }
          }
        }) {
          when (val task = q.task) {
            is PracticeExam.Task.Choice -> { Prompt(q.card.question, left = questions.size - index - 1); for (o in task.options) Choice(o.text, (answers[q.id] as? PracticeExam.Response.Picked)?.option == o) { app.haptics.play(Haptics.Event.SELECT); answers[q.id] = PracticeExam.Response.Picked(o) } }
            is PracticeExam.Task.Statement -> {
              Prompt(q.card.question, left = questions.size - index - 1)
              StudyCard(min = 100) { Text(L("examIsThisRight"), style = T.sub, color = C.subtle); Text(task.shown, style = cardType.answer.copy(fontWeight = FontWeight.SemiBold), color = C.text, textAlign = TextAlign.Center) }
              val v = (answers[q.id] as? PracticeExam.Response.Verdict)?.value
              Choice(L("examTrue"), v == true) { app.haptics.play(Haptics.Event.SELECT); answers[q.id] = PracticeExam.Response.Verdict(true) }
              Choice(L("examFalse"), v == false) { app.haptics.play(Haptics.Event.SELECT); answers[q.id] = PracticeExam.Response.Verdict(false) }
            }
            PracticeExam.Task.Typed -> {
              var focused by remember { mutableStateOf(false) }
              Prompt(q.card.question, focused && !isWide(), questions.size - index - 1)
              OutlinedTextField((answers[q.id] as? PracticeExam.Response.Text)?.text ?: "", { answers[q.id] = PracticeExam.Response.Text(it) }, Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }, placeholder = { Text(L("typeYourAnswer"), style = cardType.answer, color = C.subtle) }, singleLine = true, textStyle = cardType.answer, shape = RoundedCornerShape(24.dp),
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, false, imeAction = ImeAction.Next), keyboardActions = KeyboardActions(onAny = { move(1) }),
                colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = C.surface, unfocusedContainerColor = C.surface, unfocusedBorderColor = C.line))
            }
          }
        }
      }
      else -> ExamResults(p, deck, questions, answers, took, { stage = 0 }, close)
    }
  }
  if (leave) Ask(L("examLeaveTitle"), L("examLeaveText"), L("examLeave"), true, { leave = false }, action = close)
  if (handIn) Ask(L("examHandInTitle"), plural(open, "examUnansweredOne", "examUnansweredMany"), L("examHandIn"), close = { handIn = false }) { finish() }
}

@Composable
private fun Choice(text: String, on: Boolean, pick: () -> Unit) {
  val shape = RoundedCornerShape(22.dp)
  Row(Modifier.fillMaxWidth().clip(shape).press(onClick = pick).background(if (on) C.sprigFill else C.surface).border(2.dp, if (on) C.sprig else Color.Transparent, shape).semantics { selected = on }.heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Icon(if (on) Icons.Rounded.RadioButtonChecked else Icons.Rounded.RadioButtonUnchecked, null, tint = if (on) C.sprig else C.subtle)
    Text(text, Modifier.weight(1f), style = cardType.body.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal), color = C.text)
  }
}

@Composable
private fun ExamResults(p: PaddingValues, deck: Deck, questions: List<PracticeExam.Question>, answers: Map<Int, PracticeExam.Response>, took: Int, again: () -> Unit, close: () -> Unit) {
  val app = LocalApp.current
  val wrong = remember { questions.filter { !PracticeExam.isRight(it, answers[it.id]) } }
  val right = questions.size - wrong.size
  val pct = percent(right, questions.size)
  val before = remember { app.prefs.examResults(deck.id).dropLast(1).lastOrNull()?.percent }
  var all by remember { mutableStateOf(false) }
  var ring by remember { mutableFloatStateOf(0f) }
  LaunchedEffect(Unit) { ring = pct / 100f }
  Box(Modifier.fillMaxSize()) {
    Page(p, spacing = 16.dp) {
      SCard(padding = 24.dp) { Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        Ring(ring, 150.dp, 13.dp, if (pct >= 50) C.sprig else C.danger) { CountUp(pct, percentSuffix, T.large) }
        Text(L("quizResultCorrect", "n" to right, "total" to questions.size), style = T.head, color = C.text)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
          Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.Schedule, null, Modifier.size(18.dp), C.subtle); Text(clock(took.toDouble()), style = T.sub, color = C.subtle) }
          if (before != null && before != pct) { val up = pct > before; Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) { Icon(if (up) Icons.AutoMirrored.Rounded.TrendingUp else Icons.AutoMirrored.Rounded.TrendingDown, null, Modifier.size(18.dp), if (up) C.sprig else C.subtle); Text(L(if (up) "examBetter" else "examWorse", "n" to kotlin.math.abs(pct - before)), style = T.sub, color = if (up) C.sprig else C.subtle) } }
        }
      } }
      if (wrong.isNotEmpty()) { PrimaryButton(plural(wrong.size, "examDrillOne", "examDrillMany")) { app.study = StudyRequest(StudyRequest.Kind.SWIPE, deck.id, true, wrong.map { it.card.index }) }; QuietButton(L("swipeDone"), onClick = close) }
      else PrimaryButton(L("swipeDone"), onClick = close)
      val showAll = all || wrong.isEmpty()
      Section(L(if (showAll) "examAllAnswers" else "examWrongAnswers"), action = if (wrong.isNotEmpty() && wrong.size < questions.size) L(if (all) "examShowWrong" else "examShowAll") else null, onAction = { all = !all }) {
        Group { (if (showAll) questions else wrong).forEachIndexed { i, q -> if (i > 0) Line(56.dp); Review(q, answers[q.id]) } }
      }
      TextButton(again, Modifier.align(Alignment.CenterHorizontally)) { Text(L("examAgain"), style = T.head) }
    }
    Confetti(pct >= 80)
  }
}

@Composable
private fun Review(q: PracticeExam.Question, r: PracticeExam.Response?) {
  val ok = PracticeExam.isRight(q, r)
  val given = when (r) {
    is PracticeExam.Response.Picked -> r.option.text
    is PracticeExam.Response.Verdict -> "${(q.task as? PracticeExam.Task.Statement)?.shown.orEmpty()} – ${L(if (r.value) "examTrue" else "examFalse")}"
    is PracticeExam.Response.Text -> r.text.ifBlank { "–" }
    null -> "–"
  }
  Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 18.dp, vertical = 14.dp), Arrangement.spacedBy(12.dp)) {
    Icon(if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Cancel, L(if (ok) "typeCorrect" else "typeNotQuite"), tint = if (ok) C.sprig else C.danger)
    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
      CardLine(q.card.question, T.bodyBold, lines = 6)
      if (!ok) Text(L("examYourAnswer", "answer" to given), style = T.sub, color = C.subtle)
      Text(q.correct, style = T.body, color = C.sprig)
    }
  }
}
