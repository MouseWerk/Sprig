package com.mousewerk.sprig.data

import com.mousewerk.sprig.domain.CardSource
import com.mousewerk.sprig.domain.ExamPlan
import com.mousewerk.sprig.domain.PageCover
import com.mousewerk.sprig.domain.PagePlace
import com.mousewerk.sprig.domain.SrsState
import java.time.Instant

enum class StudyDirection(val raw: String, val labelKey: String) {
  NORMAL("normal", "deckDetailsDirectionNormal"), REVERSED("reversed", "deckDetailsDirectionReversed"), MIXED("mixed", "deckDetailsDirectionMixed");
  companion object { fun of(raw: String?) = entries.firstOrNull { it.raw == raw } ?: NORMAL }
}

data class Deck(
  val id: String, val name: String, val icon: String, val createdAt: Instant, val direction: StudyDirection = StudyDirection.NORMAL,
  /** Exam day as a local day key. */
  val examDate: String? = null, val notes: String = "", val folderId: String? = null,
)

enum class CardStatus { NEW, LEARNED, UNSURE }

data class Card(
  val uid: String, val deckId: String, val index: Int, val question: String, val answer: String,
  val srs: SrsState? = null, val learned: Boolean = false, val unsure: Boolean = false,
  /** Out of every round until it is resumed; the schedule waits. */
  val paused: Boolean = false, val tags: List<String> = emptyList(),
  /** Where in a PDF it comes from. */
  val place: PagePlace? = null,
) {
  val status get() = if (learned) CardStatus.LEARNED else if (unsure) CardStatus.UNSURE else CardStatus.NEW
  val source get() = CardSource(index, question, answer)
}

enum class FolderKind(val raw: String) {
  DECK("deck"), PDF("pdf"), AUDIO("audio");
  companion object { fun of(raw: String?) = entries.firstOrNull { it.raw == raw } ?: DECK }
}

data class Folder(val id: String, val name: String, val kind: FolderKind, val parentId: String?, val createdAt: Instant)

data class Document(
  val id: String, val name: String, val fileName: String, val folderId: String?, val createdAt: Instant,
  /** The page read to, counted from 0. */
  val page: Int = 0, val totalPages: Int = 0, val lastReadAt: Instant? = null, val bookmarks: List<Int> = emptyList(),
  /** Parts of the pages that are covered for learning. */
  val covers: List<PageCover> = emptyList(),
) {
  val progress: Float get() = if (totalPages > 0) ((page + 1f) / totalPages).coerceAtMost(1f) else 0f
}

data class Track(
  val id: String, val name: String, val fileName: String, val folderId: String?, val createdAt: Instant,
  /** Both in seconds. */
  val duration: Double, val position: Double = 0.0,
)

data class Confusion(val deckId: String, val uidA: String, val uidB: String, val count: Int)

data class Reflection(val deckId: String, val deckName: String, val note: String, val cardsReviewed: Int, val accuracy: Int, val createdAt: Instant)

/** A deck's counts, read in one query for all decks. */
data class DeckSummary(
  val total: Int = 0,
  /** Due today: scheduled ones and the new cards today's limit lets in. */
  val due: Int = 0,
  /** Reviewed at least once. */
  val reviewed: Int = 0, val mature: Int = 0,
  /** Reviewed cards due today (the Grove's "to water"). */
  val reviewDue: Int = 0, val learned: Int = 0,
  /** New cards that aren't paused, and how many of them the limit holds back today. */
  val fresh: Int = 0, val waiting: Int = 0,
  /** Neither learned nor paused: what an exam still asks for. */
  val open: Int = 0, val paused: Int = 0,
) {
  val mastery: Float get() = if (total == 0) 0f else learned.toFloat() / total
}

fun Deck.examPlan(s: DeckSummary, now: Instant = Instant.now()): ExamPlan? = ExamPlan.make(examDate, s.open, 0, now)

/** The deck icons under the names both apps store (SF Symbols), with the original app's names for .sprig files. */
object DeckIcon {
  const val DEFAULT = "book"
  /** Symbol to original name, in picker order. */
  val map: List<Pair<String, String>> = listOf(
    "book" to "Book", "doc.text" to "FileText", "bookmark" to "Bookmark", "graduationcap" to "GraduationCap", "books.vertical" to "Library",
    "character.book.closed" to "Languages", "chevron.left.forwardslash.chevron.right" to "Code", "atom" to "Atom", "flask" to "FlaskConical",
    "microbe" to "Dna", "function" to "Calculator", "globe" to "Globe", "clock.arrow.circlepath" to "History", "music.note" to "Music",
    "photo" to "Image", "gamecontroller" to "Gamepad2", "brain" to "Brain", "lightbulb" to "Lightbulb", "star" to "Star", "heart" to "Heart",
  )
  val all = map.map { it.first }
  fun symbol(name: String): String = map.firstOrNull { it.second == name || it.first == name }?.first ?: DEFAULT
  fun original(symbol: String): String = map.firstOrNull { it.first == symbol || it.second == symbol }?.second ?: "Book"
}
