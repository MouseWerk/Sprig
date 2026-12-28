package com.mousewerk.sprig.domain

import com.mousewerk.sprig.data.Store
import java.time.Instant
import kotlin.math.max

/** The tags whose cards you would know least of today, estimated with the same curve as the deck's forecast. */
object WeakTopics {
  /** Fewer studied cards say nothing about a topic. */
  const val MINIMUM = 5
  const val LIMIT = 5
  const val ROUND = 20

  class Item(val deckId: String, val index: Int, val tags: List<String>, val due: Instant, val interval: Double)
  data class Ref(val deckId: String, val index: Int)
  /** [known]: share of its studied cards you would know today. [weakest]: the cards for a round, the weakest first. */
  data class Topic(val tag: String, val known: Double, val cards: Int, val weakest: List<Ref>)

  fun known(item: Item, now: Instant): Double {
    val interval = max(1.0, item.interval)
    return MemoryForecast.recall(max(0.0, interval - (item.due.toEpochMilli() - now.toEpochMilli()) / 86_400_000.0), interval)
  }

  fun rank(items: List<Item>, now: Instant = Instant.now()): List<Topic> {
    val names = HashMap<String, String>()
    val groups = HashMap<String, MutableList<Pair<Item, Double>>>()
    for (item in items) {
      if (item.tags.isEmpty()) continue
      val k = known(item, now)
      for (tag in item.tags) { names.putIfAbsent(Tags.key(tag), tag); groups.getOrPut(Tags.key(tag)) { ArrayList() } += item to k }
    }
    return groups.filter { it.value.size >= MINIMUM }.map { (key, cards) ->
      val weakest = cards.sortedWith(compareBy({ it.second }, { it.first.deckId }, { it.first.index })).take(ROUND)
      Topic(names.getValue(key), cards.sumOf { it.second } / cards.size, cards.size, weakest.map { Ref(it.first.deckId, it.first.index) })
    }.sortedWith { a, b -> a.known.compareTo(b.known).let { if (it != 0) it else Store.compareUtf8(Tags.key(a.tag), Tags.key(b.tag)) } }.take(LIMIT)
  }
}
