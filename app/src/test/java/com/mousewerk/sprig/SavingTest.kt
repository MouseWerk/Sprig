package com.mousewerk.sprig

import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

/** What happens when storage is full: nothing crashes, one warning, nothing lost once there is space. */
class SavingTest {
  private class Full : Exception()
  /** A database whose writes fail while [full]; SQLite takes such a transaction back by itself. */
  private class Tight(val db: JdbcSql) : Sql by db {
    var full = false
    override fun exec(sql: String, vararg args: Any?) { if (full) throw Full(); db.exec(sql, *args) }
    override fun <T> strictly(body: () -> T): T = body()
  }

  private val db = JdbcSql()
  private val tight = Tight(db)
  private val warning = SaveWarning()
  private var shown = 0
  private val saving = SavingSql(tight, { it is Full }) { good -> if (good) warning.saved("db") else if (warning.failed("db")) shown++ }
  private val store = Store(saving, FileStore(tempDir()), Prefs(Prefs.Memory())) { Instant.parse("2026-12-23T10:00:00Z") }
  /** What a fresh start would find. */
  private fun again() = Store(db, FileStore(tempDir()), Prefs(Prefs.Memory())) { Instant.parse("2026-12-23T10:00:00Z") }

  @Test fun aFullStorageLosesNothing() {
    val deck = store.createDeck("A", cards = listOf(CardPair("1", "a"), CardPair("2", "b")))
    val cards = store.cards(deck.id)
    tight.full = true
    store.swipe(cards[0], 5, 3); store.swipe(cards[1], 5, 3)
    val second = store.createDeck("B", cards = listOf(CardPair("3", "c")))
    store.update(second.copy(name = "C"))
    assertEquals("one warning for the whole incident", 1, shown)
    assertEquals(2, store.stats.totalCardsReviewed); assertEquals(0, again().stats.totalCardsReviewed)
    saving.saveAgain(); assertTrue(warning.active)

    tight.full = false
    store.bump { it.copy(readAlouds = 7) }
    assertFalse(warning.active)
    val now = again()
    assertEquals(2, now.stats.totalCardsReviewed); assertEquals(7, now.stats.readAlouds)
    assertEquals(listOf(true, true), now.cards(deck.id).map { it.learned })
    assertEquals(setOf("A", "C"), now.decks.map { it.name }.toSet()); assertEquals(1, now.cards(second.id).size)

    // The next incident is a new one
    tight.full = true; store.bump { it.copy(readAlouds = 8) }; assertEquals(2, shown)
    tight.full = false; saving.saveAgain(); assertFalse(warning.active); assertEquals(8, again().stats.readAlouds)
  }

  @Test fun importsStillHearAboutIt() {
    tight.full = true
    assertThrows(Full::class.java) { saving.strictly { store.createDeck("A", cards = listOf(CardPair("1", "a"))) } }
    assertEquals(0, shown)
    tight.full = false
    saving.saveAgain()
    assertEquals("a failed import doesn't come back later", emptyList<Deck>(), again().decks)
  }

  @Test fun deletingEverythingLeavesNothingWaiting() {
    store.createDeck("A"); tight.full = true; store.createDeck("B")
    assertThrows(Full::class.java) { store.deleteEverything() }
    tight.full = false; store.deleteEverything(); saving.saveAgain()
    assertEquals(emptyList<Deck>(), again().decks); assertFalse(warning.active)
  }

  @Test fun otherMistakesAreNotHidden() { assertThrows(Exception::class.java) { saving.exec("INSERT INTO nothing VALUES(1)") } }

  @Test fun oneWarningForSeveralPlaces() {
    val w = SaveWarning()
    assertTrue(w.failed("a")); assertFalse(w.failed("b")); w.saved("a"); assertTrue(w.active); assertFalse(w.failed("a")); w.saved("a"); w.saved("b")
    assertFalse(w.active); assertTrue(w.failed("a"))
  }
}
