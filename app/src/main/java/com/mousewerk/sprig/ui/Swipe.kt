package com.mousewerk.sprig.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.Eco
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.mousewerk.sprig.app.Haptics
import com.mousewerk.sprig.app.StudyRequest
import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/** Opens the right mode for a study request. */
@Composable
fun StudyScreen(r: StudyRequest, close: () -> Unit) {
  val app = LocalApp.current
  DisposableEffect(Unit) { onDispose { app.quiet() } }
  KeepAwake()
  // The deck as it was when the round began; deleting it elsewhere can't break the screen
  val deck = remember { app.store.deck(r.deckId) }
  if (deck == null) { Screen("", back = close, close = true) { p -> Box(Modifier.fillMaxSize().padding(p), Alignment.Center) { Empty(Icons.Rounded.CheckCircle, L("swipeAllCaughtUp")) } }; return }
  when (r.kind) {
    StudyRequest.Kind.SWIPE -> SwipeStudy(deck, r, close)
    StudyRequest.Kind.QUIZ -> QuizStudy(deck, close)
    StudyRequest.Kind.TYPE -> TypeStudy(deck, close)
    StudyRequest.Kind.FEED -> FeedStudy(deck, close)
    StudyRequest.Kind.EXAM -> ExamStudy(deck, close)
    StudyRequest.Kind.MATCH -> MatchStudy(deck, close)
    StudyRequest.Kind.LISTEN -> ListenStudy(deck, close)
    StudyRequest.Kind.GAPS -> GapStudy(deck, close)
    StudyRequest.Kind.WRITE -> WriteStudy(deck, close)
  }
}

/** Reading a card takes a while; the screen stays on meanwhile. */
@Composable
fun KeepAwake() {
  val view = androidx.compose.ui.platform.LocalView.current
  // Counted: the next screen appears before the last one goes
  DisposableEffect(view) { awake++; view.keepScreenOn = true; onDispose { awake--; view.keepScreenOn = awake > 0 } }
}
private var awake = 0

/** Seconds since the last answer, at most a minute, so a forgotten phone doesn't count. */
class StudyClock {
  private var last = System.nanoTime()
  fun take(): Int { val now = System.nanoTime(); val s = ((now - last) / 1e9).roundToInt().coerceIn(0, 60); last = now; return s }
}

/** One round of swiping. */
class SwipeRound(private val app: com.mousewerk.sprig.app.AppModel, private val deck: Deck, private val r: StudyRequest) {
  private lateinit var queue: SwipeQueue<Card>
  /** What undo takes back: a grade, or a pause with all places the card had in the round. */
  private sealed interface Step
  private class Graded(val g: SwipeQueue.Graded<Card, GradeResult>) : Step
  private class Paused(val card: Card, val places: List<Pair<Int, SwipeQueue.Item<Card>>>) : Step
  private val history = ArrayList<Step>()
  private val grades get() = history.mapNotNull { (it as? Graded)?.g }
  private val clock = StudyClock()
  /** Cards changed during the round (highlights, new schedules). */
  private val fresh = mutableStateMapOf<String, Card>()
  var position by mutableIntStateOf(0); private set
  var total by mutableIntStateOf(0); private set
  var flipped by mutableStateOf(false)
  var good by mutableIntStateOf(0); private set
  var hard by mutableIntStateOf(0); private set
  var again by mutableIntStateOf(0); private set
  var xp by mutableIntStateOf(0); private set
  var boosted by mutableStateOf(false); private set
  private var dewStart = 0
  val languages: Pair<String?, String?> by lazy { app.languages(deck, app.store.cards(deck.id)) }

  init { load(!r.all) }

  /** The same cards once more when nothing is due any longer; their schedules stay. */
  fun again() = load(!r.all, if (r.cards == null && !r.all && app.store.summary(deck.id).due == 0) queue.items.map { it.card.index }.distinct() else null)

  fun load(due: Boolean, same: List<Int>? = null) {
    app.store.roundStarts()
    val limit = app.prefs.int(Prefs.ROUND_SIZE)
    val cards = (same ?: r.cards)?.let { app.store.cardsAt(deck.id, it).filter { c -> !c.paused } } ?: if (due) app.store.dueByPriority(deck.id, if (limit > 0) limit else -1) else app.store.studyCards(deck.id)
    queue = SwipeQueue(cards.shuffled().map { it to (deck.direction == StudyDirection.REVERSED || deck.direction == StudyDirection.MIXED && Random.nextBoolean()) })
    history.clear(); fresh.clear()
    position = 0; total = queue.items.size; flipped = false; good = 0; hard = 0; again = 0; xp = 0; boosted = false
    dewStart = app.store.sessionDew
    clock.take()
  }

  val item: SwipeQueue.Item<Card>? get() = queue.items.getOrNull(position).also { total }
  /** The card after this one, seen below it while this one moves. */
  val following: SwipeQueue.Item<Card>? get() = queue.items.getOrNull(position + 1).also { total }
  fun card(i: SwipeQueue.Item<Card>): Card = fresh[i.card.uid] ?: i.card
  val finished get() = total > 0 && position >= total
  // History is no state; what is read first makes the button follow it
  val canUndo get() = steps >= 0 && position >= 0 && history.isNotEmpty()
  val reviewed get() = good + hard + again
  val accuracy get() = if (reviewed == 0) 0 else Srs.jsRound((good + hard).toDouble() / reviewed * 100).toInt()
  val dew get() = max(0, app.store.sessionDew - dewStart)
  val missed get() = grades.filter { it.item.misses == 0 && it.grade < 3 }.mapNotNull { app.store.card(it.item.card.uid)?.takeIf { c -> !c.paused } }

  private fun tally(grade: Int, n: Int) { if (grade >= 4) good += n else if (grade == 3) hard += n else again += n }

  fun setText(i: SwipeQueue.Item<Card>, question: String, answer: String) {
    val c = card(i)
    app.store.saveCard(c, question, answer)
    app.store.card(c.uid)?.let { fresh[c.uid] = it }
  }

  /** What is left to show of a grade that is already saved. */
  private var pending: (() -> Unit)? = null

  /** Saves a grade at once; the card stays in front until [advance], so it can fly off as it was. */
  fun grade(g: Int): StatsUpdate? {
    if (pending != null) return null
    val i = item ?: return null
    if (app.store.grove.boostActive()) boosted = true
    val r = app.store.swipe(card(i), g, clock.take(), i.misses > 0)
    val at = if (g < 3 && app.prefs.bool(Prefs.REPEAT_MISSED)) queue.requeue(position) else null
    history += Graded(SwipeQueue.Graded(position, i, g, r, at))
    pending = {
      app.store.card(i.card.uid)?.let { fresh[i.card.uid] = it }
      if (i.misses == 0) tally(g, 1)
      xp += r.update.xpGained
      flipped = false
      total = queue.items.size
      position++
    }
    return r.update
  }

  fun advance() { val p = pending ?: return; pending = null; p() }

  /** Takes the card in front out of this round and out of studying, without a grade. */
  fun pause() {
    advance()
    val c = item?.let(::card) ?: return
    val places = queue.items.withIndex().filter { it.index >= position && it.value.card.uid == c.uid }.map { it.index to it.value }
    for ((at, _) in places.asReversed()) queue.items.removeAt(at)
    app.store.setPaused(listOf(c), true)
    history += Paused(c, places)
    flipped = false
    total = queue.items.size
    steps++
  }

  /** Counts pauses and their return: another card is in front although the position is the same. */
  var steps by mutableIntStateOf(0); private set

  /** Whether this card was paused last, so undo brings it back into the round. */
  fun pausedLast(uid: String) = (history.lastOrNull() as? Paused)?.card?.uid == uid

  /** Takes the last step back. A grade is returned, so the card can come back from its side. */
  fun undo(): Int? {
    advance()
    val step = history.removeLastOrNull() ?: return null
    if (step is Paused) {
      app.store.setPaused(listOf(step.card), false)
      for ((at, i) in step.places) queue.items.add(at, i)
      app.store.card(step.card.uid)?.let { fresh[it.uid] = it }
      flipped = false
      total = queue.items.size
      steps++
      return null
    }
    val last = (step as Graded).g
    app.store.undo(last.item.card, last.result)
    if (last.item.misses == 0) tally(last.grade, -1)
    last.requeuedAt?.let { queue.items.removeAt(it) }
    app.store.card(last.item.card.uid)?.let { fresh[it.uid] = it }
    xp -= last.result.update.xpGained
    total = queue.items.size
    position = last.position
    flipped = false
    return last.grade
  }

  /** Days until the card returns for Again, Hard and Good. */
  fun days(i: SwipeQueue.Item<Card>): List<Int> {
    val c = card(i)
    val s = c.srs
    if (i.misses > 0 && s != null) return List(3) { Srs.daysAway(s) }
    return listOf(Grade.AGAIN, Grade.HARD, Grade.GOOD).map { app.store.daysUntil(c, it) }
  }
}

@Composable
private fun SwipeStudy(deck: Deck, r: StudyRequest, close: () -> Unit) {
  val app = LocalApp.current
  val round = remember { SwipeRound(app, deck, r) }
  var marking by remember { mutableStateOf(false) }
  val toasts = remember { Toasts() }
  val item = round.item
  val plant = app.prefs.bool(Prefs.FOCUS_PLANT)
  val undo = remember { mutableStateOf<() -> Unit>({}) }
  val pause = remember { mutableStateOf<() -> Unit>({}) }
  Screen(deck.name, back = close, close = true, subtitle = if (item == null) null else L("swipeProgress", "n" to round.position + 1, "total" to round.total), actions = {
    if (item != null) {
      PlantToggle()
      IconBtn(Icons.AutoMirrored.Rounded.VolumeUp, L("a11yReadCardAloud")) {
        val c = round.card(item)
        val question = round.flipped == item.reversed
        app.readAloud(if (question) c.question else c.answer, if (question) round.languages.first else round.languages.second)
        app.store.bump { it.copy(readAlouds = it.readAlouds + 1) }
      }
      if (marking) IconBtn(Icons.Rounded.BorderColor, L("a11yHighlightModeOff"), Modifier.background(C.sprig, CircleShape), tint = C.onSprig) { app.haptics.play(Haptics.Event.SELECT); marking = false }
      if (round.canUndo) IconBtn(Icons.AutoMirrored.Rounded.Undo, L("a11yUndoLastSwipe")) { undo.value() }
      RowMenu { done ->
        MenuItem(L("editorHighlightWords"), if (marking) Icons.Rounded.Check else Icons.Rounded.BorderColor) { done(); app.haptics.play(Haptics.Event.SELECT); marking = !marking }
        MenuItem(L("cardPause"), Icons.Rounded.Pause) { done(); pause.value() }
      }
    }
  }) { p ->
    Box(Modifier.fillMaxSize().padding(p)) {
      when {
        round.total == 0 -> Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
          Empty(Icons.Rounded.CheckCircle, L("swipeAllCaughtUp"), L("swipeNoCardsDue")) { PrimaryButton(L("swipeStudyAllCards"), Modifier.widthIn(max = 320.dp).padding(top = 8.dp)) { round.load(false) } }
        }
        round.finished -> Summary(round, deck, r, close)
        item != null -> Column(Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
          Column(Modifier.widthIn(max = 600.dp).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
              Bar(round.position.toFloat() / max(1, round.total), Modifier.weight(1f), 5.dp)
              if (plant) SessionPlant(round.position.toFloat() / max(1, round.total))
            }
            SwipeCard(round, item, marking, undo, pause, Modifier.weight(1f)) { toasts.show(app, it) }
          }
        }
      }
      toasts.View(Modifier.align(Alignment.TopCenter))
      if (!app.prefs.bool(Prefs.SWIPE_HINT) && round.total > 0) SwipeTutorial { app.prefs.set(Prefs.SWIPE_HINT, true) }
    }
  }
}

@Composable
fun PlantToggle() {
  val app = LocalApp.current
  val on = app.prefs.bool(Prefs.FOCUS_PLANT)
  IconBtn(if (on) Icons.Rounded.Eco else Icons.Outlined.Eco, L(if (on) "a11yFocusModeOff" else "a11yFocusModeOn")) { app.haptics.play(Haptics.Event.SELECT); app.prefs.set(Prefs.FOCUS_PLANT, !on) }
}

/** Level ups, badges and freezes, one after another over the screen. */
class Toasts {
  private var text by mutableStateOf<String?>(null)
  private val waiting = kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.UNLIMITED)

  fun show(app: com.mousewerk.sprig.app.AppModel, u: StatsUpdate) {
    if (u.freezeUsed) waiting.trySend(L("swipeFreezeUsed"))
    if (u.freezeEarned) waiting.trySend(L("swipeFreezeEarned"))
    if (u.leveledUp) { waiting.trySend(L("focusLevelUp", "level" to u.newLevel, "rank" to L(Levels.rankKey(u.newLevel)))); app.haptics.play(Haptics.Event.LEVEL_UP) }
    else if (u.newAchievements.isNotEmpty()) app.haptics.play(Haptics.Event.ACHIEVEMENT)
    badges(u.newAchievements)
  }

  fun say(message: String) { waiting.trySend(message) }

  fun badges(ids: List<String>) { for (id in ids) Achievement.all.firstOrNull { it.id == id }?.let { waiting.trySend(L("focusAchievementUnlocked", "title" to L(it.titleKey))) } }

  @Composable
  fun View(modifier: Modifier) {
    LaunchedEffect(this) { for (t in waiting) { text = t; delay(2200); text = null; delay(250) } }
    var last by remember { mutableStateOf("") }
    text?.let { last = it }
    AnimatedVisibility(text != null, modifier, slideInVertically { -it } + fadeIn(), slideOutVertically { -it } + fadeOut()) {
      Text(last, Modifier.padding(12.dp).shadow(8.dp, CircleShape).background(C.raised, CircleShape).padding(horizontal = 18.dp, vertical = 11.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = T.subBold, color = C.text, textAlign = TextAlign.Center)
    }
  }
}

/** The plant that grows with a session and wilts when you leave for more than a few seconds. */
@Composable
fun SessionPlant(progress: Float) {
  val app = LocalApp.current
  var left by remember { mutableStateOf<Instant?>(null) }
  var wilted by remember { mutableStateOf(false) }
  LifecycleEventEffect(Lifecycle.Event.ON_STOP) { left = Instant.now() }
  LifecycleEventEffect(Lifecycle.Event.ON_START) {
    left?.let { if (Duration.between(it, Instant.now()) > FocusRule.GRACE && !wilted) { wilted = true; app.haptics.play(Haptics.Event.WILTED) } }
    left = null
  }
  val n = (progress * 100).roundToInt()
  val spoken = if (wilted) L("sessionPlantWilted") else L("sessionPlantA11y", "n" to n)
  Row(Modifier.background(C.surface, CircleShape).padding(start = 8.dp, end = 12.dp, top = 3.dp, bottom = 3.dp).clearAndSetSemantics { contentDescription = spoken }, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
    PlantArt(plantStage(progress), Grove.Species.ROUND, Modifier.size(28.dp, 32.dp).graphicsLayer { val young = if (progress < 0.25f) 1.7f else 1f; scaleX = young; scaleY = young; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.92f) }, resting = wilted)
    Text(if (wilted) L("sessionPlantWilted") else percentText(n), style = T.smallBold, color = if (wilted) C.subtle else C.sprig)
  }
}

fun plantStage(p: Float) = when {
  p < 0.05f -> Grove.Stage.SEED; p < 0.25f -> Grove.Stage.SPROUT; p < 0.5f -> Grove.Stage.SAPLING
  p < 0.75f -> Grove.Stage.YOUNG_TREE; p < 1f -> Grove.Stage.FLOURISHING; else -> Grove.Stage.BLOSSOMING
}

/** The card under the finger, with the cards still to come behind it. */
@Composable
private fun SwipeCard(round: SwipeRound, item: SwipeQueue.Item<Card>, marking: Boolean, undo: MutableState<() -> Unit>, pause: MutableState<() -> Unit>, modifier: Modifier, update: (StatsUpdate) -> Unit) {
  val app = LocalApp.current
  val scope = rememberCoroutineScope()
  val still = reduceMotion
  val dp = LocalDensity.current.density
  val slop = LocalViewConfiguration.current.touchSlop
  var window by remember { mutableStateOf(IntSize(1, 1)) }
  var cardWidth by remember { mutableFloatStateOf(1f) }
  val offset = remember { mutableStateOf(Offset.Zero) }
  var flying by remember { mutableStateOf(false) }
  var moving by remember { mutableStateOf<Job?>(null) }
  // Past the point where letting go grades the card
  var armed by remember { mutableStateOf(false) }
  var held by remember { mutableStateOf(false) }
  // Held below its middle a card turns the other way, like one on a table
  var grip by remember { mutableFloatStateOf(1f) }
  // The next card was already in sight, so it doesn't have to arrive
  var seen by remember { mutableStateOf(false) }
  val under = remember(round.position, round.total, round.steps) { round.following }
  val screen = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
  val limits = SwipeDecision.limits(window.width.toFloat(), window.height * 1.15f, cardWidth, dp)
  val frontScroll = remember(round.position, round.steps) { androidx.compose.foundation.ScrollState(0) }
  val backScroll = remember(round.position, round.steps) { androidx.compose.foundation.ScrollState(0) }
  val focus = remember { FocusRequester() }

  /** Out of the screen on the side of the grade, on the line it was thrown. */
  fun exit(g: Int, speed: Offset = Offset.Zero): Offset {
    val o = offset.value
    if (g == 3) {
      val y = -screen.height - 160 * dp
      val drift = if (speed.y < -300 * dp) speed.x / -speed.y * (o.y - y) else 0f
      return Offset((o.x + drift).coerceIn(-window.width * 0.4f, window.width * 0.4f), y)
    }
    val x = ((screen.width + cardWidth) / 2 + 140 * dp) * if (g >= 4) 1 else -1
    val drift = if (abs(speed.x) > 300 * dp) speed.y / abs(speed.x) * abs(x - o.x) else o.y * 0.5f
    return Offset(x, (o.y + drift).coerceIn(-window.height * 0.35f, window.height * 0.35f))
  }
  /** How far the cards below have moved up, 0 to 1. */
  fun lift() = if (still) 0f else max(abs(offset.value.x) / limits.x, abs(offset.value.y) / limits.y).div(2).coerceIn(0f, 1f)
  suspend fun move(to: Offset, spec: AnimationSpec<Offset>, speed: Offset = Offset.Zero) =
    animate(Offset.VectorConverter, offset.value, to, speed, spec) { v, _ -> offset.value = v }

  fun flip() { app.haptics.play(Haptics.Event.FLIP); round.flipped = !round.flipped }
  fun next() { app.quiet(); seen = under != null && !still; round.advance(); offset.value = Offset.Zero; flying = false; armed = false; held = false; grip = 1f; app.haptics.play(Haptics.Event.LAND) }
  fun grade(g: Int, speed: Offset = Offset.Zero) {
    if (flying || round.item == null) return
    app.haptics.play(if (g >= 4) Haptics.Event.GOOD else if (g == 3) Haptics.Event.HARD else Haptics.Event.AGAIN)
    // Saved before the card flies: leaving in between loses nothing
    app.quiet()
    round.grade(g)?.let(update)
    if (still) { next(); return }
    flying = true
    armed = true
    moving?.cancel()
    moving = scope.launch { move(exit(g, speed), spring(1f, 330f, Offset(50 * dp, 50 * dp)), speed); next() }
  }
  undo.value = {
    if (!flying) round.undo()?.let { g ->
      if (!still) { offset.value = exit(g); moving?.cancel(); moving = scope.launch { move(Offset.Zero, spring(0.85f, 220f)) } }
    }
  }
  pause.value = {
    if (!flying) round.item?.let { i ->
      val uid = i.card.uid
      app.quiet(); app.haptics.play(Haptics.Event.SELECT)
      seen = false; offset.value = Offset.Zero
      round.pause()
      app.undoable(L("cardPausedToast"), { if (round.pausedLast(uid)) round.undo() else app.store.card(uid)?.let { app.store.setPaused(listOf(it), false) } })
    }
  }
  LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
  // The question is heard when the card appears, the answer when it is turned; not again when it is turned back
  val ready = app.prefs.bool(Prefs.SWIPE_HINT)
  LaunchedEffect(round.position, round.steps, ready) {
    var first = true
    snapshotFlow { round.flipped }.collect { back ->
      val c = round.card(item)
      if (ready && (back || first)) { val question = back == item.reversed; app.autoplay(if (question) c.question else c.answer) { if (question) round.languages.first else round.languages.second } } else app.quiet()
      first = false
    }
  }

  val hint = L(if (round.flipped) "flashcardSwipeToGrade" else "flashcardTapToRevealAnswer")
  val names = listOf(L("flashcardFlipCard"), L("swipeGood"), L("swipeHard"), L("swipeAgain"))
  Box(modifier.fillMaxWidth().onSizeChanged { window = it }.focusRequester(focus).focusable()
    .onKeyEvent { e ->
      if (e.type != KeyEventType.KeyDown) false else when (e.key) {
        Key.Spacebar, Key.Enter -> { flip(); true }
        Key.One, Key.DirectionLeft -> { if (round.flipped) grade(0); true }
        Key.Two, Key.DirectionUp -> { if (round.flipped) grade(3); true }
        Key.Three, Key.DirectionRight -> { if (round.flipped) grade(5); true }
        Key.Z -> { undo.value(); true }
        else -> false
      }
    }, contentAlignment = Alignment.Center) {
    val left = round.total - round.position - 1
    Box(Modifier.fillMaxWidth().fillMaxHeight().padding(bottom = 22.dp).heightIn(max = 640.dp).onSizeChanged { cardWidth = it.width.toFloat() }
      .semantics(mergeDescendants = false) {
        // Everything a swipe does is also there for TalkBack
        customActions = listOf(CustomAccessibilityAction(names[0]) { flip(); true }) + if (round.flipped) listOf(CustomAccessibilityAction(names[1]) { grade(5); true }, CustomAccessibilityAction(names[2]) { grade(3); true }, CustomAccessibilityAction(names[3]) { grade(0); true }) else emptyList()
        onClick(hint) { flip(); true }
      }
      .pointerInput(round.position, round.steps, marking) {
        if (!marking) awaitEachGesture {
          val down = awaitFirstDown(false, PointerEventPass.Initial)
          if (flying) return@awaitEachGesture
          val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
          val scroll = if (round.flipped) backScroll else frontScroll
          var base = Offset.Zero
          var total = Offset.Zero
          var dragging = false
          while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            // A second finger: not a swipe
            val c = e.changes.firstOrNull { it.id == down.id }
            if (c == null || e.changes.size > 1 && !dragging) { if (dragging) { armed = false; held = false; moving = scope.launch { move(Offset.Zero, spring(0.62f, 300f)) } }; break }
            tracker.addPosition(c.uptimeMillis, c.position)
            total = c.position - down.position
            // The way up to letting go counts too: on a busy phone a quick flick arrives as down and up, with nothing in between
            if (!dragging) {
              if (total.getDistance() < slop) { if (c.pressed) continue else break }
              // A long card scrolls first, until its end
              if (abs(total.y) > abs(total.x) && (if (total.y < 0) scroll.canScrollForward else scroll.canScrollBackward)) break
              dragging = true
              held = true
              if (offset.value == Offset.Zero) grip = if (down.position.y < size.height * 0.55f) 1f else -1f
              moving?.cancel()
              // Only the few pixels it takes to tell a drag from a tap are left out: the first step of a quick flick can be most of it
              base = offset.value - total * (slop / total.getDistance())
            }
            c.consume()
            offset.value = base + total
            if (!c.pressed) {
              val v = tracker.calculateVelocity()
              val g = SwipeDecision.grade(offset.value.x, offset.value.y, v.x, v.y, limits, dp)
              if (g != null) grade(g, Offset(v.x, v.y)) else { armed = false; held = false; moving = scope.launch { move(Offset.Zero, spring(0.62f, 300f), Offset(v.x, v.y)) } }
              break
            }
            val now = SwipeDecision.grade(offset.value.x, offset.value.y, limits) != null
            if (now != armed) { armed = now; app.haptics.play(if (now) Haptics.Event.THRESHOLD else Haptics.Event.RELEASE) }
          }
        }
      }
      .pointerInput(round.position, round.steps, marking) { if (!marking) detectTapGestures { if (!flying) flip() } }) {
      // The cards below move up one place while this one leaves, so the next is there when it's gone
      fun Modifier.place(n: Int) = graphicsLayer {
        val k = n - lift()
        val s = 1 - 28 * dp * k / size.width
        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
        scaleX = s; scaleY = s; translationY = 10 * dp * k
      }
      if (left >= 3) Box(Modifier.matchParentSize().place(3).graphicsLayer { alpha = 0.5f * lift() }.background(C.surface, RoundedCornerShape(32.dp)))
      if (left >= 2) Box(Modifier.matchParentSize().place(2).graphicsLayer { alpha = 0.5f + 0.3f * lift() }.background(C.surface, RoundedCornerShape(32.dp)))
      if (left >= 1) Box(Modifier.matchParentSize().place(1).clearAndSetSemantics { }) {
        Box(Modifier.matchParentSize().graphicsLayer { alpha = 0.8f + 0.2f * lift() }.background(C.surface, RoundedCornerShape(32.dp)))
        if (under != null && !still) key(round.position, round.steps) {
          // Its text only shows once this card moves; a flip must not give it away
          Box(Modifier.matchParentSize().graphicsLayer { alpha = (lift() * 6).coerceIn(0f, 1f) }) {
            Face(under, round.card(under), false, 0f, false, remember { androidx.compose.foundation.ScrollState(0) }) { }
            if (under.misses > 0) Pill(L("swipeOnceMore"), C.sprig, C.sprigFill, Icons.Rounded.Replay, T.smallBold, Modifier.padding(16.dp))
          }
        }
      }
      key(round.position, round.steps) {
        val arrive = remember { Animatable(if (still || seen || offset.value != Offset.Zero) 1f else 0.94f) }
        LaunchedEffect(Unit) { arrive.animateTo(1f, spring(0.8f, 500f)) }
        val angle by animateFloatAsState(if (round.flipped) 180f else 0f, if (still) snap() else spring(0.8f, 170f), label = "flip")
        val raised by animateFloatAsState(if (held && !still) 1.02f else 1f, spring(0.6f, 500f), label = "held")
        Box(Modifier.matchParentSize().graphicsLayer {
          translationX = offset.value.x; translationY = offset.value.y
          rotationZ = (offset.value.x / (window.width / 2f) * 10).coerceIn(-18f, 18f) * grip
          val s = arrive.value * raised
          scaleX = s; scaleY = s; alpha = ((arrive.value - 0.9f) * 12).coerceIn(0f, 1f)
        }) {
          val card = round.card(item)
          Face(item, card, false, angle, marking, frontScroll) { t -> round.setText(item, if (item.reversed) card.question else t, if (item.reversed) t else card.answer); bumpMarks(app, if (item.reversed) card.answer else card.question, t) }
          Face(item, card, true, angle, marking, backScroll) { t -> round.setText(item, if (item.reversed) t else card.question, if (item.reversed) card.answer else t); bumpMarks(app, if (item.reversed) card.question else card.answer, t) }
          if (item.misses > 0) Pill(L("swipeOnceMore"), C.sprig, C.sprigFill, Icons.Rounded.Replay, T.smallBold, Modifier.padding(16.dp))
          if (marking) Box(Modifier.align(Alignment.TopEnd).padding(12.dp)) { SmallButton(L("flashcardFlipCard"), icon = Icons.Rounded.Autorenew) { flip() } }
          val days = remember(item, card) { round.days(item) }
          Preview(offset, limits, cardWidth, days, armed, app.prefs.bool(Prefs.REPEAT_MISSED) && item.misses + 1 < SwipeQueue.MAX_MISSES)
        }
      }
    }
  }
}

private fun bumpMarks(app: com.mousewerk.sprig.app.AppModel, before: String, after: String) {
  if (after.split("==").size > before.split("==").size) app.store.bump { it.copy(highlights = it.highlights + 1) }
}

/** One side of the card; it turns with the card and shows only while it faces you. */
@Composable
private fun BoxScope.Face(item: SwipeQueue.Item<Card>, card: Card, back: Boolean, angle: Float, marking: Boolean, scroll: androidx.compose.foundation.ScrollState, setText: (String) -> Unit) {
  val visible = if (back) angle > 90 else angle <= 90
  val front = if (item.reversed) card.answer else card.question
  val rear = if (item.reversed) card.question else card.answer
  val frontName = if (item.reversed) L("swipeAnswer") else sideName("deckDetailsQuestionLabel")
  val backName = if (item.reversed) sideName("deckDetailsQuestionLabel") else L("swipeAnswer")
  val type = cardType
  Box(Modifier.matchParentSize().graphicsLayer { rotationY = if (back) angle - 180 else angle; val s = 1 + 0.04f * kotlin.math.sin(Math.toRadians(angle.toDouble())).toFloat(); scaleX = s; scaleY = s; cameraDistance = 14 * density; alpha = if (visible) 1f else 0f }
    .shadow(if (visible) 6.dp else 0.dp, RoundedCornerShape(32.dp), ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.18f)).background(C.surface, RoundedCornerShape(32.dp)).clip(RoundedCornerShape(32.dp))
    .then(if (visible) Modifier else Modifier.clearAndSetSemantics { })) {
    if (!visible && back && angle < 1f) return@Box // nothing to see yet
    BoxWithConstraints(Modifier.fillMaxSize()) {
      val room = maxHeight
      Column(Modifier.fillMaxSize().verticalScroll(scroll, enabled = scroll.maxValue > 0).heightIn(min = room).padding(start = 26.dp, end = 26.dp, top = 28.dp, bottom = 62.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = if (back) Arrangement.Top else Arrangement.Center) {
        if (!back) {
          Text(frontName, Modifier.padding(bottom = 16.dp), style = T.footBold, color = C.sprig)
          if (marking && visible) Highlightable(front, type.prompt, true, setText) else CardContent(front, type.prompt, center = true)
        } else {
          val long = CardText.display(rear).length > 140
          // A picture card shows its picture once, with the asked part framed
          val picture = remember(front, rear) { com.mousewerk.sprig.domain.ImageOcclusion.revealed(front, rear) }
          val header = picture?.front ?: front
          if (header.isNotEmpty()) {
          Text(frontName, Modifier.padding(bottom = 6.dp), style = T.smallBold, color = C.subtle)
          CardContent(header, type.body.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), center = true, color = C.subtle)
          Box(Modifier.padding(top = 18.dp).size(44.dp, 4.dp).background(C.sprigFill, CircleShape))
          }
          Column(Modifier.fillMaxWidth().padding(vertical = 28.dp), Arrangement.spacedBy(14.dp), if (long) Alignment.Start else Alignment.CenterHorizontally) {
            Text(backName, style = T.footBold, color = C.sprig)
            val style = (if (long) type.answer else type.prompt).copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            if (marking && visible) Highlightable(rear, style, !long, setText) else CardContent(rear, style, center = !long, revealed = picture?.masks ?: emptyMap())
            if (visible && !marking) InPdfButton(card)
          }
        }
      }
    }
    Text(L(if (marking) "flashcardTapWordsToHighlight" else if (back) "flashcardSwipeToGrade" else if (item.reversed) "flashcardTapToRevealQuestion" else "flashcardTapToRevealAnswer"),
      Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(C.surface.copy(alpha = 0f), C.surface, C.surface))).padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 18.dp).clearAndSetSemantics { }, style = T.foot, color = C.subtle, textAlign = TextAlign.Center)
  }
}

/** What letting go now would mean: a blush on the card and a disc growing in on that side. */
@Composable
private fun BoxScope.Preview(offset: State<Offset>, l: SwipeDecision.Limits, cardWidth: Float, days: List<Int>, armed: Boolean, againSoon: Boolean) {
  // The disc snaps bigger where letting go counts
  val pop by animateFloatAsState(if (armed) 1f else 0f, if (reduceMotion) snap() else spring(0.42f, 700f), label = "pop")
  val o = offset.value
  if (o == Offset.Zero) return
  val side = o.x / l.x; val rise = -o.y / l.y
  val up = rise > abs(side)
  val good = if (up) 0f else side.coerceIn(0f, 1f); val again = if (up) 0f else (-side).coerceIn(0f, 1f); val hard = if (up) rise.coerceIn(0f, 1f) else 0f
  val tint = if (up) C.hard else if (o.x > 0) C.sprig else C.danger
  Box(Modifier.matchParentSize().background(tint.copy(alpha = (0.15f + 0.07f * pop.coerceIn(0f, 1f)) * max(good, max(again, hard))), RoundedCornerShape(32.dp)).clearAndSetSemantics { }) {
    // The side discs stay where they are on the screen, at most in the card's middle, instead of leaving with the card
    fun Modifier.inSight() = graphicsLayer { val most = max(0f, (cardWidth - size.width) / 2 - 24 * density); translationX = -o.x.coerceIn(-most, most) }
    fun day(i: Int) = L("swipeIntervalDays", "n" to days[i])
    Disc(Icons.Rounded.Check, L("swipeGood"), day(2), C.sprig, C.sprigFill, good, pop, Modifier.align(Alignment.CenterEnd).padding(end = 24.dp).inSight())
    Disc(Icons.Rounded.Close, L("swipeAgain"), if (againSoon) L("swipeThisRound") else day(0), C.danger, C.danger.copy(alpha = 0.12f), again, pop, Modifier.align(Alignment.CenterStart).padding(start = 24.dp).inSight())
    Disc(Icons.Rounded.QuestionMark, L("swipeHard"), day(1), C.hard, C.hardFill, hard, pop, Modifier.align(Alignment.Center))
  }
}

@Composable
private fun Disc(icon: ImageVector, name: String, days: String, tint: Color, fill: Color, amount: Float, pop: Float, modifier: Modifier) {
  if (amount <= 0f) return
  Column(modifier.graphicsLayer { alpha = amount }, Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
    Box(Modifier.graphicsLayer { val s = 0.6f + 0.35f * amount + 0.2f * pop; scaleX = s; scaleY = s }.shadow(8.dp, CircleShape).background(C.surface, CircleShape).background(fill, CircleShape).size(80.dp), Alignment.Center) { Icon(icon, null, Modifier.size(42.dp), tint) }
    Column(Modifier.shadow(4.dp, RoundedCornerShape(22.dp)).background(C.surface, RoundedCornerShape(22.dp)).padding(horizontal = 14.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
      Text(name, style = T.title3, color = tint); Text(days, style = T.subBold, color = tint)
    }
  }
}

/** The first round ever starts with a small card that shows the three swipes. */
@Composable
private fun SwipeTutorial(done: () -> Unit) {
  val still = reduceMotion
  // rest, tap, flipped, good, back, again, back, hard, back
  var phase by remember { mutableIntStateOf(0) }
  LaunchedEffect(Unit) { while (true) { delay(if (still) 1800 else if (phase in listOf(3, 5, 7)) 1300 else 900); phase = (phase + 1) % 9 } }
  val target = when (phase) { 3 -> Offset(110f, 0f); 5 -> Offset(-110f, 0f); 7 -> Offset(0f, -90f); else -> Offset.Zero }
  val at by animateOffsetAsState(target, if (still) snap() else spring(0.8f, 120f), label = "demo")
  val angle by animateFloatAsState(if (phase >= 2) 180f else 0f, if (still) snap() else spring(0.8f, 170f), label = "flip")
  val (tint, icon, key) = when (phase) {
    3 -> Triple(C.sprig, Icons.Rounded.Check, "tutorialGood"); 5 -> Triple(C.danger, Icons.Rounded.Close, "tutorialAgain"); 7 -> Triple(C.hard, Icons.Rounded.QuestionMark, "tutorialHard")
    else -> Triple(C.text, null, "tutorialTap")
  }
  val spoken = L("tutorialA11y")
  Column(Modifier.fillMaxSize().background(C.screen.copy(alpha = 0.97f)).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { }.verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(24.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    Text(L("tutorialTitle"), style = T.title2, color = C.text, textAlign = TextAlign.Center)
    Box(Modifier.fillMaxWidth().height(280.dp).clearAndSetSemantics { contentDescription = spoken }, Alignment.Center) {
      Box(Modifier.offset(at.x.dp, at.y.dp).graphicsLayer { rotationZ = at.x / 9; rotationY = angle; cameraDistance = 14 * density }.shadow(10.dp, RoundedCornerShape(24.dp)).background(C.surface, RoundedCornerShape(24.dp)).size(150.dp, 190.dp), Alignment.Center) {
        Column(Modifier.graphicsLayer { rotationY = if (angle > 90) 180f else 0f }, Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
          if (icon != null) IconBadge(icon, 72.dp, tint, tint.copy(alpha = 0.14f))
          else {
            Text(if (angle > 90) L("swipeAnswer") else sideName("deckDetailsQuestionLabel"), style = T.smallBold, color = C.sprig)
            Box(Modifier.size(90.dp, 10.dp).background(C.fill, CircleShape)); Box(Modifier.size(60.dp, 10.dp).background(C.fill, CircleShape))
          }
        }
      }
      Icon(Icons.Rounded.TouchApp, null, Modifier.offset((at.x + 34).dp, (at.y + 74).dp).size(if (phase == 1) 40.dp else 46.dp), C.subtle)
    }
    Text(L(key), Modifier.heightIn(min = 48.dp), style = T.head, color = tint, textAlign = TextAlign.Center)
    PrimaryButton(L("tutorialGotIt"), Modifier.widthIn(max = 320.dp), onClick = done)
  }
}

/** The end of a round: how it went, what was hard, and what comes next. */
@Composable
private fun Summary(round: SwipeRound, deck: Deck, r: StudyRequest, close: () -> Unit) {
  val app = LocalApp.current
  val store = app.store
  val toasts = remember { Toasts() }
  var note by remember { mutableStateOf("") }
  var saved by remember { mutableStateOf(false) }
  val reviewed = round.reviewed; val accuracy = round.accuracy
  var grown by remember { mutableStateOf<Grove.Stage?>(null) }
  LaunchedEffect(Unit) {
    grown = store.detectStageUps().firstOrNull { it.deckId == deck.id }?.stage
    toasts.badges(store.recordSessionEnd(reviewed, accuracy))
    app.haptics.play(Haptics.Event.DONE)
  }
  val latest by rememberUpdatedState(note)
  fun save() { if (!saved && latest.isNotBlank()) { saved = true; store.addReflection(deck, latest.trim(), reviewed, accuracy) } }
  DisposableEffect(Unit) { onDispose { save() } }
  LifecycleEventEffect(Lifecycle.Event.ON_STOP) { save() }
  val missed = remember { round.missed }
  val left = if (!r.all && r.cards == null) store.summary(deck.id).due else 0
  Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
      Column(Modifier.widthIn(max = Dim.readable).fillMaxWidth().padding(20.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
        IconBadge(Icons.Rounded.EmojiEvents, 88.dp)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          CountUp(accuracy, percentSuffix)
          Text(plural(reviewed, "swipeReviewedOne", "swipeReviewedMany"), style = T.body, color = C.subtle, textAlign = TextAlign.Center)
        }
        Earned(round.xp, round.dew, round.boosted)
        grown?.let { s ->
          SCard { Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            PlantArt(s, store.species(deck.id), Modifier.size(56.dp, 66.dp))
            Column { Text(L("swipePlantGrew"), style = T.head, color = C.text); Text(L("swipeNowA", "name" to deck.name, "stage" to L(s.labelKey)), style = T.sub, color = C.subtle) }
          } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Count(round.good, "swipeGood", C.sprig, Modifier.weight(1f)); Count(round.hard, "swipeHard", C.hard, Modifier.weight(1f)); Count(round.again, "swipeAgain", C.danger, Modifier.weight(1f)) }
        SCard {
          Text(L("swipeReflectionPrompt"), Modifier.padding(bottom = 10.dp), style = T.head, color = C.text)
          Field(note, { note = it }, L("swipeReflectionPlaceholder"), lines = 2)
        }
        if (missed.isNotEmpty()) SCard {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(L("swipeMissedTitle"), Modifier.weight(1f), style = T.head, color = C.text)
            TextButton({ app.study = StudyRequest(StudyRequest.Kind.SWIPE, deck.id, true, missed.map { it.index }, r.chain) }) { Text(L("deckDetailsDrillThese"), style = T.subBold) }
          }
          for (c in missed.take(6)) Column(Modifier.padding(top = 10.dp)) { CardLine(c.question); CardLine(c.answer, T.sub, C.subtle) }
          if (missed.size > 6) Text(L("swipeMissedMore", "n" to missed.size - 6), Modifier.padding(top = 10.dp), style = T.foot, color = C.subtle)
        }
        SlippingCards()
        val next = r.chain.firstOrNull()
        when {
          left > 0 -> { PrimaryButton(L("swipeKeepGoing", "n" to left)) { save(); round.load(true) }; QuietButton(L("swipeStopForToday"), onClick = close) }
          next != null -> {
            PrimaryButton(L("swipeNext", "name" to next.deckName, "n" to next.cards.size)) { app.study = StudyRequest(StudyRequest.Kind.SWIPE, next.deckId, true, next.cards, r.chain.drop(1)) }
            QuietButton(L("swipeStopForToday"), onClick = close)
          }
          else -> { PrimaryButton(L("swipeDone"), onClick = close); QuietButton(L("swipeStudyAgain")) { save(); round.again() } }
        }
      }
    }
    Confetti(accuracy >= 60)
    toasts.View(Modifier.align(Alignment.TopCenter))
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Earned(xp: Int, dew: Int, boosted: Boolean) {
  if (xp <= 0 && dew <= 0 && !boosted) return
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (xp > 0) Pill("+${number(xp)} XP", C.sprig, C.sprigFill, Icons.Rounded.Bolt, T.subBold)
    if (dew > 0) Pill(L("swipeDewEarned", "n" to dew), C.info, icon = Icons.Rounded.WaterDrop, style = T.subBold)
    if (boosted) Pill(L("swipeSunshineBadge"), C.streak, icon = Icons.Rounded.WbSunny, style = T.subBold)
  }
}

@Composable
private fun Count(n: Int, key: String, tint: Color, modifier: Modifier) = SCard(modifier.semantics(mergeDescendants = true) {}, 12.dp) {
  Text("$n", Modifier.fillMaxWidth(), style = T.title2, color = tint, textAlign = TextAlign.Center); Text(L(key), Modifier.fillMaxWidth(), style = T.foot, color = C.subtle, textAlign = TextAlign.Center)
}
