package com.mousewerk.sprig.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import kotlin.random.Random

/** One deck's part of studying: certain cards (by index), or what is due, or everything. */
data class RoundRequest(val deckId: String, val cards: List<Int>? = null, val all: Boolean = false)

/** One round of cards, by the same rules as swiping on the phone: missed cards come back a few cards later. */
class Round(private val store: Store, private val prefs: Prefs, val deck: Deck, private val request: RoundRequest) {
  private class Step(val at: Int, val item: SwipeQueue.Item<Card>, val grade: Int, val result: GradeResult, val requeued: Int?)
  private val queue: SwipeQueue<Card>
  private val history = ArrayList<Step>()
  private var last = System.nanoTime()
  var position by mutableIntStateOf(0); private set
  var total by mutableIntStateOf(0); private set
  var flipped by mutableStateOf(false)
  var good by mutableIntStateOf(0); private set
  var hard by mutableIntStateOf(0); private set
  var again by mutableIntStateOf(0); private set
  var xp by mutableIntStateOf(0); private set
  private var ended = false

  init {
    store.roundStarts()
    val limit = prefs.int(Prefs.ROUND_SIZE)
    val cards = request.cards?.let { store.cardsAt(deck.id, it).filter { c -> !c.paused } }
      ?: if (request.all) store.studyCards(deck.id) else store.dueByPriority(deck.id, if (limit > 0) limit else -1)
    queue = SwipeQueue(cards.shuffled().map { it to (deck.direction == StudyDirection.REVERSED || deck.direction == StudyDirection.MIXED && Random.nextBoolean()) })
    total = queue.items.size
  }

  val item: SwipeQueue.Item<Card>? get() = if (position < total) queue.items.getOrNull(position) else null
  val finished get() = total > 0 && position >= total
  val canUndo get() = position > 0
  val reviewed get() = good + hard + again
  val accuracy get() = if (reviewed == 0) 0 else Srs.jsRound((good + hard).toDouble() / reviewed * 100).toInt()

  /** The card as it is now; a repeated one already has a new schedule. */
  private fun now(i: SwipeQueue.Item<Card>) = store.card(i.card.uid) ?: i.card

  /** The sides in the order they are asked. */
  fun sides(i: SwipeQueue.Item<Card>): Pair<String, String> = i.card.let { if (i.reversed) it.answer to it.question else it.question to it.answer }

  /** Seconds since the last answer, at most a minute, so a forgotten window doesn't count. */
  private fun seconds(): Int { val t = System.nanoTime(); return ((t - last) / 1_000_000_000.0).toInt().coerceIn(0, 60).also { last = t } }

  private fun tally(grade: Int, n: Int) { if (grade >= Grade.CLOSE) good += n else if (grade == Grade.HARD) hard += n else again += n }

  fun grade(g: Int): StatsUpdate? {
    val i = item ?: return null
    val r = store.swipe(now(i), g, seconds(), i.misses > 0)
    val at = if (g < Grade.HARD && prefs.bool(Prefs.REPEAT_MISSED)) queue.requeue(position) else null
    history += Step(position, i, g, r, at)
    if (i.misses == 0) tally(g, 1)
    xp += r.update.xpGained
    flipped = false
    total = queue.items.size
    position++
    return r.update
  }

  fun undo() {
    val s = history.removeLastOrNull() ?: return
    store.undo(s.item.card, s.result)
    if (s.item.misses == 0) tally(s.grade, -1)
    s.requeued?.let { queue.items.removeAt(it) }
    xp -= s.result.update.xpGained
    total = queue.items.size
    position = s.at
    flipped = false
  }

  /** Days until the card returns for Again, Hard and Good. */
  fun days(i: SwipeQueue.Item<Card>): List<Int> {
    val c = now(i)
    val s = c.srs
    if (i.misses > 0 && s != null) return List(3) { Srs.daysAway(s) }
    return listOf(Grade.AGAIN, Grade.HARD, Grade.GOOD).map { store.daysUntil(c, it) }
  }

  /** Counts a finished round once, for the badges; returns the new ones. */
  fun end(): List<String> { if (ended || reviewed == 0) return emptyList(); ended = true; return store.recordSessionEnd(reviewed, accuracy) }
}
