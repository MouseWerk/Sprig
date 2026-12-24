package com.mousewerk.sprig.domain

import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/** Two cards (by index) mixed up in a quiz. */
data class ConfusionPair(val a: Int, val b: Int, val count: Int)

/** Today's cards: due ones first (nearest exam, then most due), topped up with exam pacing and often-confused cards. */
data class TodayPlan(val entries: List<Entry> = emptyList(), val dueCount: Int = 0, val examCount: Int = 0, val trickyCount: Int = 0) {
  data class Entry(val deckId: String, val deckName: String, val cards: List<Int>)

  val total: Int get() = dueCount + examCount + trickyCount

  /** What the plan needs to know of a deck; the lists are only read when needed. */
  interface Source {
    val id: String
    val name: String
    val total: Int
    val due: Int
    val exam: ExamPlan?
    fun dueByPriority(limit: Int): List<Int>
    fun learned(): Set<Int>
    /** Cards with a schedule that aren't paused: only these are added beyond the due ones, new cards have their own allowance. */
    fun scheduled(): Set<Int>
    fun confusions(): List<ConfusionPair>
  }

  /** "13 due · 5 exam prep · 2 tricky" or "Ready when you are". */
  val subtitle: String get() {
    val parts = listOfNotNull(
      if (dueCount > 0) L("homeDueCount", "n" to dueCount) else null,
      if (examCount > 0) L("homeExamPrepCount", "n" to examCount) else null,
      if (trickyCount > 0) L("homeTrickyCount", "n" to trickyCount) else null,
    )
    return (if (parts.isEmpty()) L("homeReadyWhenYouAre") else parts.joinToString(" · ")) + if (entries.size > 1) L("homeDecksSuffix", "n" to entries.size) else ""
  }

  companion object {
    fun build(decks: List<Source>, dailyGoal: Int): TodayPlan {
      val target = max(5, dailyGoal)
      fun days(d: Source) = d.exam?.daysLeft?.takeIf { it >= 0 } ?: Int.MAX_VALUE
      val ranked = decks.filter { it.total > 0 }.sortedWith(compareBy<Source> { days(it) }.thenByDescending { it.due })
      val entries = ArrayList<Entry>()
      var due = 0
      var exam = 0
      var tricky = 0
      fun left() = target - due - exam - tricky
      for (deck in ranked) {
        if (left() <= 0) break
        val picked = LinkedHashSet<Int>()
        val scheduled = lazy { deck.scheduled() }
        if (deck.due > 0) for (i in deck.dueByPriority(left())) { if (left() <= 0) break; if (picked.add(i)) due++ }
        val plan = deck.exam
        if (plan != null && plan.daysLeft >= 0 && !plan.onTrack) {
          val learned = deck.learned()
          val pace = min(plan.cardsPerDay, left() + picked.size)
          var i = 0
          while (i < deck.total && picked.size < pace && left() > 0) {
            if (i in scheduled.value && i !in learned && picked.add(i)) exam++
            i++
          }
        }
        if (left() > 0) for (pair in deck.confusions().filter { it.count >= 2 }.sortedByDescending { it.count }.take(3)) {
          for (i in listOf(pair.a, pair.b)) if (left() > 0 && i in scheduled.value && picked.add(i)) tricky++
        }
        if (picked.isNotEmpty()) entries += Entry(deck.id, deck.name, picked.sorted())
      }
      return TodayPlan(entries, due, exam, tricky)
    }
  }
}

/** The parts of a card the practice modes need. */
data class CardSource(val index: Int, val question: String, val answer: String)

/** A practice exam made from a deck's own cards. Nothing is marked until it is handed in. */
object PracticeExam {
  enum class Kind(val labelKey: String) { CHOICE("examKindChoice"), STATEMENT("examKindStatement"), TYPED("examKindTyped") }

  data class Option(val text: String, val card: Int)

  sealed interface Task {
    data class Choice(val options: List<Option>) : Task
    /** An answer to call true or false; it belongs to the card at [owner]. */
    data class Statement(val shown: String, val owner: Int) : Task
    data object Typed : Task
  }

  data class Question(val id: Int, val card: CardSource, val correct: String, val task: Task)

  sealed interface Response {
    data class Picked(val option: Option) : Response
    data class Verdict(val value: Boolean) : Response
    data class Text(val text: String) : Response
    val isEmpty: Boolean get() = this is Text && text.isBlank()
  }

  private const val LONGEST_TYPED = 40

  fun key(answer: String) = CardText.display(answer).trim()
  fun usable(cards: List<CardSource>) = cards.filter { it.question.isNotBlank() && key(it.answer).isNotEmpty() }
  fun typeable(card: CardSource): Boolean { val k = key(card.answer); return k.length <= LONGEST_TYPED && '\n' !in k && Fuzzy.normalize(k).isNotEmpty() }

  /** The kinds a deck has enough material for. */
  fun possibleKinds(cards: List<CardSource>): Set<Kind> {
    val usable = usable(cards)
    val distinct = usable.map { key(it.answer) }.toSet().size
    return buildSet {
      if (distinct >= 4) add(Kind.CHOICE)
      if (distinct >= 2) add(Kind.STATEMENT)
      if (usable.any { typeable(it) }) add(Kind.TYPED)
    }
  }

  /** Up to [count] questions, the kinds in turn so each gets its share. */
  fun build(cards: List<CardSource>, count: Int, kinds: Set<Kind>, rng: Random = Random.Default): List<Question> {
    val usable = usable(cards)
    val pool = usable.distinctBy { key(it.answer) }.map { Option(key(it.answer), it.index) }
    val possible = possibleKinds(cards)
    val allowed = Kind.entries.filter { it in kinds && it in possible }
    if (allowed.isEmpty()) return emptyList()
    val out = ArrayList<Question>()
    var turn = 0
    for (card in usable.shuffled(rng)) {
      if (out.size >= count) break
      val kind = allowed.indices.map { allowed[(turn + it) % allowed.size] }.firstOrNull { it != Kind.TYPED || typeable(card) } ?: continue
      turn++
      val correct = key(card.answer)
      val others = pool.filter { it.text != correct }
      // Wrong answers about as long as the right one, so length gives nothing away
      fun near(n: Int, of: Int) = others.shuffled(rng).take(of).sortedBy { abs(it.text.length - correct.length) }.take(n)
      val task = when (kind) {
        Kind.CHOICE -> Task.Choice((near(3, 16) + Option(correct, card.index)).shuffled(rng))
        Kind.STATEMENT -> (if (rng.nextBoolean()) null else near(1, 8).firstOrNull())?.let { Task.Statement(it.text, it.card) } ?: Task.Statement(correct, card.index)
        Kind.TYPED -> Task.Typed
      }
      out += Question(out.size, card, correct, task)
    }
    return out
  }

  fun isRight(q: Question, response: Response?): Boolean = when (val task = q.task) {
    is Task.Choice -> response is Response.Picked && response.option.text == q.correct
    is Task.Statement -> response is Response.Verdict && response.value == (task.shown == q.correct)
    Task.Typed -> response is Response.Text && Fuzzy.checkCard(response.text, q.card.answer) != Fuzzy.Verdict.WRONG
  }

  @Serializable
  data class Result(val date: @Contextual Instant, val right: Int, val total: Int) {
    val percent: Int get() = if (total == 0) 0 else Srs.jsRound(right.toDouble() / total * 100).toInt()
  }

  const val KEPT_RESULTS = 10
}

/** Pairs of tiles to find against the clock. */
object MatchGame {
  data class Tile(val id: Int, val card: Int, val text: String, val isQuestion: Boolean)

  private const val LONGEST = 90

  fun tiles(cards: List<CardSource>, pairs: Int, rng: Random = Random.Default): List<Tile> {
    val seen = HashSet<String>()
    val out = ArrayList<Tile>()
    for (c in cards.shuffled(rng)) {
      if (out.size >= pairs * 2) break
      val q = PracticeExam.key(c.question)
      val a = PracticeExam.key(c.answer)
      if (q.isEmpty() || a.isEmpty() || q.equals(a, true) || q.length > LONGEST || a.length > LONGEST || q.lowercase() in seen || a.lowercase() in seen) continue
      seen += q.lowercase(); seen += a.lowercase()
      out += Tile(out.size, c.index, q, true)
      out += Tile(out.size, c.index, a, false)
    }
    return if (out.size >= 6) out.shuffled(rng) else emptyList()
  }
}

/** Fill the gaps: the highlighted words of a card are hidden, else its longest words. */
data class GapText(val pieces: List<Piece>, /** The gaps are in the question; the answer is then the hint. */ val inQuestion: Boolean) {
  sealed interface Piece {
    data class Word(val text: String) : Piece
    data class Gap(val text: String) : Piece
    /** The pieces before and after belong together, without a space. */
    data object Joint : Piece
    data object LineBreak : Piece
  }

  val gapCount get() = pieces.count { it is Piece.Gap }

  companion object {
    fun of(question: String, answer: String): GapText? =
      marked(answer)?.let { GapText(it, false) } ?: marked(question)?.let { GapText(it, true) }
        ?: automatic(answer)?.let { GapText(it, false) } ?: automatic(question)?.let { GapText(it, true) }

    /** Math and code don't survive being cut into words. */
    private fun plain(raw: String): String? {
      if ('$' in raw || "```" in raw) return null
      // Only marks that format something: "C#", "3 * 4" and "my_var" stay as they are
      return CardText.stripImages(raw).replace(heading, "").replace(code, "$1").replace(bold, "$1").replace(italic, "$1").replace(strong, "$1").replace(emphasis, "$1").replace(escaped, "$1")
    }
    private val heading = Regex("(?m)^#{1,6}[ \\t]+")
    private val code = Regex("`([^`\\n]+)`")
    private val bold = Regex("\\*\\*(\\S|\\S.*?\\S)\\*\\*")
    private val italic = Regex("\\*(\\S|\\S.*?\\S)\\*")
    private const val LETTER = "[\\p{L}\\p{N}\\p{M}_]"
    private val strong = Regex("(?<!$LETTER)__(\\S|\\S.*?\\S)__(?!$LETTER)")
    private val emphasis = Regex("(?<!$LETTER)_(\\S|\\S.*?\\S)_(?!$LETTER)")
    private val escaped = Regex("\\\\([*_`~#])")

    private fun words(s: String): List<Piece> = buildList {
      s.split("\n").forEachIndexed { i, line ->
        if (i > 0) add(Piece.LineBreak)
        line.split(Regex("\\s+")).filter { it.isNotEmpty() }.forEach { add(Piece.Word(it)) }
      }
    }

    private fun marked(raw: String): List<Piece>? {
      val s = plain(raw) ?: return null
      if (!CardText.highlight.containsMatchIn(s)) return null
      val out = ArrayList<Piece>()
      var at = 0
      for (m in CardText.highlight.findAll(s)) {
        out += words(s.substring(at, m.range.first))
        // Punctuation, or the rest of the same word
        if (m.range.first > at && !s[m.range.first - 1].isWhitespace()) out += Piece.Joint
        out += Piece.Gap(m.groupValues[1])
        at = m.range.last + 1
        if (at < s.length && !s[at].isWhitespace()) out += Piece.Joint
      }
      return out + words(s.substring(at))
    }

    /** One gap for about six words, at most three, always the longest words. */
    private fun automatic(raw: String): List<Piece>? {
      val pieces = words(plain(raw) ?: return null).toMutableList()
      val count = pieces.count { it is Piece.Word }
      val candidates = pieces.mapIndexedNotNull { i, p -> (p as? Piece.Word)?.text?.count { it.isLetter() }?.takeIf { it >= 4 }?.let { i to it } }
      if (count < 4 || candidates.isEmpty()) return null
      // From the back, as a word with punctuation becomes several pieces
      for ((at, _) in candidates.sortedWith(compareByDescending<Pair<Int, Int>> { it.second }.thenBy { it.first }).take(min(3, max(1, count / 6))).sortedByDescending { it.first }) {
        val w = (pieces.removeAt(at) as Piece.Word).text
        val head = w.takeWhile { !it.isLetterOrDigit() }; val tail = w.takeLastWhile { !it.isLetterOrDigit() }
        pieces.addAll(at, buildList {
          if (head.isNotEmpty()) { add(Piece.Word(head)); add(Piece.Joint) }
          add(Piece.Gap(w.substring(head.length, w.length - tail.length)))
          if (tail.isNotEmpty()) { add(Piece.Joint); add(Piece.Word(tail)) }
        })
      }
      return pieces
    }
  }
}

/** How much of a deck you still know on a given day, estimated from each card's review interval with a forgetting curve. */
data class MemoryForecast(val points: List<Point>, /** Cards studied at least once. */ val cards: Int) {
  /** [resting]: share still known without studying; [reviewing]: with every review done on its day. */
  data class Point(val day: Int, val resting: Double, val reviewing: Double)
  /** [seed] is the card's index, which spreads the reviews before an exam (see [Srs.next]). */
  data class Schedule(val due: Instant, val interval: Double, val seed: Int = 0)

  val today get() = points.first().resting

  companion object {
    /** When a card falls due you remember it with a chance of 90 %. */
    fun recall(elapsed: Double, interval: Double): Double = (1 + 19.0 / 81.0 * max(0.0, elapsed) / max(0.5, interval)).pow(-0.5)

    /**
     * With [untilExam], day [days] is the deck's exam: reviews that would fall
     * after it happen in the days before, by the same rule as in [Srs.next].
     */
    fun make(cards: List<Schedule>, days: Int, now: Instant = Instant.now(), untilExam: Boolean = false): MemoryForecast? {
      if (cards.isEmpty() || days <= 0) return null
      val midnight = DayKey.dueCutoff(now).plusLocalDays(-1)
      val resting = DoubleArray(days + 1)
      val reviewing = DoubleArray(days + 1)
      for (card in cards) {
        val interval = max(1.0, card.interval)
        val dueDay = Math.floorDiv(Duration.between(midnight, card.due).toMillis(), 86_400_000L).toInt()
        var since = max(0.0, interval - Duration.between(now, card.due).toMillis() / 86_400_000.0)
        // Brought forward for the exam, the due date doesn't tell the last
        // review: it was at most this long ago, so take the middle
        val latest = interval - days
        if (untilExam && latest > 0 && (1..5).any { dueDay == days - 1 - abs(card.seed) % it }) since = min(since, latest / 2)
        var last = -since
        var current = interval
        var next = max(1, dueDay)
        for (d in 0..days) {
          resting[d] += recall(d + since, interval)
          if (d == next) {
            last = d.toDouble()
            current = min(365.0, current * 2.2)
            next = d + ceil(current).toInt()
            if (untilExam && days - d >= 2 && next >= days) next = days - 1 - abs(card.seed) % max(1, min(5, (days - d) / 3))
          }
          reviewing[d] += recall(d - last, current)
        }
      }
      return MemoryForecast((0..days).map { Point(it, resting[it] / cards.size, reviewing[it] / cards.size) }, cards.size)
    }
  }
}

/** How a focus session stands, from timestamps alone. */
object FocusRule {
  enum class Outcome { RUNNING, DONE, WILTED }

  /** Leaving for longer than this wilts the plant. */
  val GRACE: Duration = Duration.ofSeconds(10)

  /** Only time away before the session's end counts. */
  fun outcome(leftAt: Instant?, deadline: Instant, now: Instant): Outcome {
    if (leftAt != null && Duration.between(leftAt, minOf(now, deadline)) > GRACE) return Outcome.WILTED
    return if (now >= deadline) Outcome.DONE else Outcome.RUNNING
  }
}

/** What letting go of a card at some distance means. All in the same unit (px). */
object SwipeDecision {
  data class Limits(val x: Float, val y: Float)

  /** The limits follow the card, not the window, so a swipe on a tablet is as short as on a phone. */
  fun limits(windowW: Float, windowH: Float, cardW: Float, dp: Float) =
    Limits(max(60 * dp, min(windowW * 0.25f, cardW * 0.3f)), max(60 * dp, min(windowH * 0.15f, 140 * dp)))

  /** Good to the right, Again to the left, Hard up; null springs back. */
  fun grade(x: Float, y: Float, l: Limits): Int? = when {
    y < -l.y && abs(x) < l.x -> Grade.HARD
    abs(x) > l.x -> if (x > 0) Grade.GOOD else Grade.AGAIN
    else -> null
  }

  /** The distance decides, and a quick flick in a clear direction counts from a third of the way. */
  fun grade(x: Float, y: Float, vx: Float, vy: Float, l: Limits, dp: Float): Int? {
    grade(x, y, l)?.let { return it }
    val fast = 700 * dp
    if (abs(vx) > fast && abs(vx) > abs(vy) * 1.5f && abs(x) > l.x * 0.33f && (vx > 0) == (x > 0)) return if (x > 0) Grade.GOOD else Grade.AGAIN
    if (vy < -fast && abs(vy) > abs(vx) * 1.5f && y < -l.y * 0.33f) return Grade.HARD
    return null
  }
}

/** The order of a swipe round: missed cards come back a few cards later. Pure, so the rules can be tested. */
class SwipeQueue<C>(cards: List<Pair<C, Boolean>>) {
  /** [misses]: how often it was missed earlier in this round. */
  data class Item<C>(val card: C, val reversed: Boolean, val misses: Int = 0)
  data class Graded<C, R>(val position: Int, val item: Item<C>, val grade: Int, val result: R, val requeuedAt: Int?)

  val items = cards.map { Item(it.first, it.second) }.toMutableList()

  /** Puts a missed card back further on, or at the end; null when it was missed often enough for today. */
  fun requeue(position: Int): Int? {
    val item = items[position]
    if (item.misses + 1 >= MAX_MISSES) return null
    val at = min(position + 1 + GAP, items.size)
    items.add(at, item.copy(misses = item.misses + 1))
    return at
  }

  companion object {
    /** Cards between a miss and seeing the card again. */
    const val GAP = 4
    /** After this many misses a card is left for tomorrow. */
    const val MAX_MISSES = 3
  }
}

/** Which language a text is written in, from its commonest words and letters. */
object LanguageGuess {
  private val words = mapOf(
    "de" to "der die das und ist ein eine nicht mit für auf den dem des von zu im sich wie was wer wo welche welcher wird sind bei aus auch oder ich du er sie es wir ihr durch nach zum zur".split(" "),
    "en" to "the a an and is are of to in for on with what which who where how does do it that this by from as be was not or at i you he she we they".split(" "),
    "es" to "el la los las un una y es son de que en por para con no se qué cómo del al lo más su sin muy".split(" "),
    "fr" to "le la les un une et est sont de des du que qui en pour dans avec pas ne il elle ce cette au aux sur plus quel quelle".split(" "),
    "it" to "il lo la i gli le un una e è sono di che in per con non si del della come cosa più al alla".split(" "),
    "pt" to "o a os as um uma e é são de que em por para com não se do da no na como mais ao".split(" "),
    "nl" to "de het een en is zijn van te in voor op met wat welke niet dat dit bij aan ook of ik je hij zij".split(" "),
  ).mapValues { it.value.toSet() }
  private val letters = mapOf("de" to "äöüß", "es" to "ñ¿¡áíóú", "fr" to "çèêëàâîïôûùœ", "it" to "àèìòù", "pt" to "ãõçâê")

  fun of(texts: List<String>): String? {
    val text = texts.joinToString(" ").lowercase()
    if (text.isBlank()) return null
    for (c in text) when (Character.UnicodeScript.of(c.code)) {
      Character.UnicodeScript.CYRILLIC -> return "ru"
      Character.UnicodeScript.GREEK -> if (text.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.GREEK } > text.length / 3) return "el"
      Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> return "ja"
      Character.UnicodeScript.HANGUL -> return "ko"
      Character.UnicodeScript.HAN -> if (text.none { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HIRAGANA }) return "zh"
      Character.UnicodeScript.ARABIC -> return "ar"
      else -> {}
    }
    val tokens = Regex("\\p{L}+").findAll(text).map { it.value }.toList()
    if (tokens.isEmpty()) return null
    val scores = words.mapValues { (lang, list) -> tokens.count { it in list } + 0.5 * text.count { c -> letters[lang]?.contains(c) == true } }
    val best = scores.maxBy { it.value }
    // Nothing tells: better the device's voice than a wrong one
    return best.key.takeIf { best.value > 0 && scores.values.count { it == best.value } == 1 }
  }
}
