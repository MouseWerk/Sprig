package com.mousewerk.sprig.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The ways to practise a deck beside turning its cards. */
enum class Mode(val titleKey: String, val icon: ImageVector) {
  QUIZ("quizTitle", AppIcons.Quiz), TYPE("typeTitle", AppIcons.Type), GAPS("gapsTitle", AppIcons.Gaps), MATCH("matchTitle", AppIcons.Match), EXAM("examTitle", AppIcons.Exam)
}

fun percent(n: Int, of: Int) = Srs.jsRound(n.toDouble() / max(1, of) * 100).toInt()

/** Seconds since the last answer, at most a minute, so a forgotten window doesn't count. */
class StudyClock {
  private var last = System.nanoTime()
  fun take(): Int { val now = System.nanoTime(); return ((now - last) / 1e9).roundToInt().coerceIn(0, 60).also { last = now } }
}

// What follows counts as on the phone: the same store calls with the same grades.

class QuizRound(private val store: Store, prefs: Prefs, private val deck: Deck) {
  private val cards = store.studyCards(deck.id)
  private val clock = StudyClock()
  val questions = PracticeExam.build(cards.map { it.source }, prefs.int(Prefs.SESSION_LENGTH), setOf(PracticeExam.Kind.CHOICE))
  var index by mutableIntStateOf(0); private set
  var chosen by mutableStateOf<PracticeExam.Option?>(null); private set
  var score by mutableIntStateOf(0); private set
  /** Right answers in a row. */
  var run by mutableIntStateOf(0); private set
  val finished get() = questions.isNotEmpty() && index >= questions.size
  val question get() = questions.getOrNull(index)
  val options get() = (question?.task as? PracticeExam.Task.Choice)?.options.orEmpty()

  fun choose(o: PracticeExam.Option): StatsUpdate? {
    val q = question ?: return null
    if (chosen != null) return null
    chosen = o
    val right = o.text == q.correct
    if (right) { score++; run++ } else {
      run = 0
      val a = cards.firstOrNull { it.index == q.card.index }; val b = cards.firstOrNull { it.index == o.card }
      if (a != null && b != null) store.recordConfusion(deck.id, a, b)
    }
    return store.recordStudy(1, clock.take(), if (right) Grade.GOOD else Grade.AGAIN)
  }

  fun next(): StatsUpdate? {
    if (chosen == null) return null
    chosen = null; index++
    return if (finished) store.recordQuizFinished() else null
  }
}

class TypeRound(private val store: Store, prefs: Prefs, deck: Deck) {
  init { store.roundStarts() }
  val cards = store.studyCards(deck.id).filter { CardText.stripImages(it.answer).isNotBlank() }.shuffled().take(prefs.int(Prefs.SESSION_LENGTH))
  private val clock = StudyClock()
  private var before: SrsState? = null
  private var runBefore = 0
  var index by mutableIntStateOf(0); private set
  var typed by mutableStateOf("")
  var verdict by mutableStateOf<Fuzzy.Verdict?>(null); private set
  /** The wrong answer was right after all. */
  var counted by mutableStateOf(false); private set
  var score by mutableIntStateOf(0); private set
  var run by mutableIntStateOf(0); private set
  val finished get() = cards.isNotEmpty() && index >= cards.size
  val card get() = cards.getOrNull(index)
  val right get() = verdict?.let { it != Fuzzy.Verdict.WRONG || counted }

  fun check(): StatsUpdate? {
    val c = card ?: return null
    if (typed.isBlank() || verdict != null) return null
    val v = Fuzzy.checkCard(typed, c.answer)
    verdict = v; runBefore = run
    if (v != Fuzzy.Verdict.WRONG) { score++; run++ } else run = 0
    val (old, update) = store.typed(c, when (v) { Fuzzy.Verdict.EXACT -> Grade.GOOD; Fuzzy.Verdict.CLOSE -> Grade.CLOSE; else -> Grade.AGAIN }, clock.take())
    before = old
    return update
  }

  fun count() {
    val c = card ?: return
    if (verdict != Fuzzy.Verdict.WRONG || counted) return
    counted = true; score++; run = runBefore + 1
    store.overrideTyped(c, before)
  }

  fun next() { if (verdict != null) { index++; typed = ""; verdict = null; counted = false } }
}

class GapRound(private val store: Store, prefs: Prefs, deck: Deck) {
  class Item(val card: Card, val text: GapText) { val gaps = text.pieces.indices.filter { text.pieces[it] is GapText.Piece.Gap } }
  private val clock = StudyClock()
  val items: List<Item>
  var index by mutableIntStateOf(0); private set
  var open by mutableStateOf(emptySet<Int>()); private set
  var known by mutableIntStateOf(0); private set
  init {
    store.roundStarts()
    val n = prefs.int(Prefs.SESSION_LENGTH)
    // Due cards first, then the rest of the deck, until the round is full
    val due = store.dueByPriority(deck.id, n * 3).shuffled()
    val ids = due.map { it.uid }.toSet()
    items = (due.asSequence() + sequence { yieldAll(store.studyCards(deck.id).filter { it.uid !in ids }.shuffled()) }).mapNotNull { c -> GapText.of(c.question, c.answer)?.let { Item(c, it) } }.take(n).toList()
  }
  val finished get() = items.isNotEmpty() && index >= items.size
  val item get() = items.getOrNull(index)
  val allOpen get() = item?.let { open.size >= it.gaps.size } == true

  fun reveal(gap: Int) { if (item?.gaps?.contains(gap) == true) open = open + gap }
  fun revealAll() { item?.let { open = it.gaps.toSet() } }
  fun grade(knew: Boolean): StatsUpdate? {
    val i = item ?: return null
    if (!allOpen) return null
    val update = store.swipe(i.card, if (knew) Grade.GOOD else Grade.AGAIN, clock.take()).update
    if (knew) known++
    open = emptySet(); index++
    return update
  }
}

class MatchRound(private val store: Store, private val prefs: Prefs, private val deck: Deck) {
  private val cards = store.studyCards(deck.id)
  val tiles = MatchGame.tiles(cards.map { it.source }, 6)
  val best = prefs.matchBest(deck.id)
  private val start = System.nanoTime()
  var picked by mutableStateOf<MatchGame.Tile?>(null); private set
  var solved by mutableStateOf(emptySet<Int>()); private set
  var wrong by mutableStateOf(emptySet<Int>()); private set
  var misses by mutableIntStateOf(0); private set
  /** Set when all pairs are found. */
  var time by mutableStateOf<Double?>(null); private set
  var record = false; private set
  val seconds get() = (System.nanoTime() - start) / 1e9

  fun forgive() { wrong = emptySet() }

  fun pick(x: MatchGame.Tile): StatsUpdate? {
    if (time != null || x.id in solved || wrong.isNotEmpty()) return null
    val first = picked
    if (first == null || first.id == x.id || first.isQuestion == x.isQuestion) { picked = if (first?.id == x.id) null else x; return null }
    picked = null
    if (first.card != x.card) {
      misses++
      val a = cards.firstOrNull { it.index == first.card }; val b = cards.firstOrNull { it.index == x.card }
      if (a != null && b != null) store.recordConfusion(deck.id, a, b)
      wrong = setOf(first.id, x.id)
      return null
    }
    solved = solved + first.id + x.id
    if (solved.size < tiles.size) return null
    // A second for every wrong pair, so guessing doesn't pay
    val s = seconds + misses
    record = prefs.saveMatch(deck.id, s); time = s
    return store.recordStudy(tiles.size / 2, min(s.toInt(), 300), null, tiles.size / 2)
  }
}

class ExamRound(private val store: Store, private val prefs: Prefs, private val deck: Deck) {
  private val cards = store.studyCards(deck.id)
  private val sources = cards.map { it.source }
  val possible = PracticeExam.possibleKinds(sources)
  var kinds by mutableStateOf(PracticeExam.Kind.entries.toSet()); private set
  var count by mutableIntStateOf(20)
  var timed by mutableStateOf(false)
  enum class Stage { SETUP, RUNNING, DONE }
  var stage by mutableStateOf(Stage.SETUP); private set
  var questions by mutableStateOf(emptyList<PracticeExam.Question>()); private set
  val answers = mutableStateMapOf<Int, PracticeExam.Response>()
  var index by mutableIntStateOf(0); private set
  var took = 0; private set
  private var started = 0L

  val chosen get() = kinds intersect possible
  val question get() = questions.getOrNull(index)
  val open get() = questions.count { answers[it.id]?.isEmpty != false }
  val last get() = index + 1 >= questions.size
  /** Seconds left, measured against the clock on the wall, so a sleeping computer doesn't stop it. */
  fun left() = (questions.size * SECONDS_EACH - (System.currentTimeMillis() - started) / 1000).toInt()
  val wrong get() = questions.filter { !PracticeExam.isRight(it, answers[it.id]) }

  /** One kind always stays chosen. */
  fun set(kind: PracticeExam.Kind, on: Boolean) { if (on) kinds = kinds + kind else if ((chosen - kind).isNotEmpty()) kinds = kinds - kind }
  fun begin() {
    questions = PracticeExam.build(sources, count, chosen)
    if (questions.isEmpty()) return
    answers.clear(); index = 0; started = System.currentTimeMillis(); stage = Stage.RUNNING
  }
  fun answer(r: PracticeExam.Response) { val q = question; if (stage == Stage.RUNNING && q != null) answers[q.id] = r }
  fun move(step: Int) { index = (index + step).coerceIn(0, max(0, questions.size - 1)) }
  fun again() { stage = Stage.SETUP }

  fun handIn(): List<StatsUpdate> {
    if (stage != Stage.RUNNING) return emptyList()
    took = max(1, ((System.currentTimeMillis() - started) / 1000).toInt())
    val right = questions.size - wrong.size
    val answered = questions.size - open
    for (q in questions) (answers[q.id] as? PracticeExam.Response.Picked)?.let { r -> if (r.option.text != q.correct) {
      val a = cards.firstOrNull { it.index == q.card.index }; val b = cards.firstOrNull { it.index == r.option.card }
      if (a != null && b != null) store.recordConfusion(deck.id, a, b)
    } }
    stage = Stage.DONE
    // Idle time doesn't count as study time
    val seconds = min(took, questions.size * 60)
    return buildList {
      if (right > 0) add(store.recordStudy(right, seconds, Grade.GOOD))
      if (answered - right > 0) add(store.recordStudy(answered - right, if (right > 0) 0 else seconds, Grade.AGAIN))
      if (answered > 0) { add(store.recordQuizFinished()); prefs.addExam(deck.id, PracticeExam.Result(nowMs(), right, questions.size)) }
    }
  }
  companion object { const val SECONDS_EACH = 30 }
}
