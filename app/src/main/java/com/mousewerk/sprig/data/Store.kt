package com.mousewerk.sprig.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mousewerk.sprig.domain.*
import java.io.File
import java.text.Collator
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** What a grade changed, to take it back. */
data class GradeResult(
  val previous: SrsState?, val learned: Boolean, val unsure: Boolean, val update: StatsUpdate, val seconds: Int, val dayKey: String,
  /** Dew the grade dripped. */
  val dew: Int = 0,
  /** The card's first schedule: it counts against today's new cards. */
  val first: Boolean = false,
  /** How often it had been missed before; null when the grade didn't touch that. */
  val misses: Int? = null,
)

/** A deleted deck, kept until its undo message is gone. */
class RemovedDeck internal constructor(val deck: Deck, internal val cards: List<Card>, internal val confusions: List<Confusion>, internal val grove: GroveEconomy, internal val images: Set<String>)

enum class ShopResult { OK, NOT_ENOUGH_DEW, ALREADY_ACTIVE, FULL }

/**
 * App state and every write: decks, cards, grades, stats. Screens read the
 * lists here (they are Compose state) and call into the store to change
 * things. Free of Android classes, so unit tests run it as it is.
 */
class Store(val db: Sql, val files: FileStore, val prefs: Prefs, private val clock: () -> Instant = ::nowMs) {
  /** Called after changes the widget and the reminders depend on. */
  var onChange: () -> Unit = {}

  var decks by mutableStateOf(emptyList<Deck>()); private set
  var folders by mutableStateOf(emptyList<Folder>()); private set
  var documents by mutableStateOf(emptyList<Document>()); private set
  var tracks by mutableStateOf(emptyList<Track>()); private set
  var stats by mutableStateOf(UserStats()); private set
  var grove by mutableStateOf(GroveEconomy()); private set
  /** Study plans, in the order they were made. */
  var plans by mutableStateOf(emptyList<ExamSchedule>()); private set
  /** Counts up with every change to cards or their schedules. */
  var version by mutableIntStateOf(0); private set
  private var counts by mutableStateOf(emptyMap<String, DeckSummary>())
  /** The day the counts were made for. */
  private var countedFor = Instant.MIN

  /** Dew earned in the study session on screen. */
  var sessionDew = 0

  /** Cards (uid) of the round on screen that were missed so often that pausing them helps. */
  var slipping by mutableStateOf(emptyList<String>()); private set
  fun roundStarts() { slipping = emptyList() }

  init {
    createTables()
    reload()
  }

  private fun createTables() {
    db.exec("CREATE TABLE IF NOT EXISTS deck(id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, icon TEXT NOT NULL, created_at INTEGER NOT NULL, direction TEXT NOT NULL, exam_date TEXT, notes TEXT NOT NULL, folder_id TEXT)")
    db.exec("CREATE TABLE IF NOT EXISTS card(uid TEXT PRIMARY KEY NOT NULL, deck_id TEXT NOT NULL, idx INTEGER NOT NULL, question TEXT NOT NULL, answer TEXT NOT NULL, interval REAL NOT NULL DEFAULT 0, repetition INTEGER NOT NULL DEFAULT 0, ease REAL NOT NULL DEFAULT 2.5, due_at INTEGER, learned INTEGER NOT NULL DEFAULT 0, unsure INTEGER NOT NULL DEFAULT 0, paused INTEGER NOT NULL DEFAULT 0, tags TEXT NOT NULL DEFAULT '', source TEXT)")
    // Older databases lack these
    val columns = db.query("PRAGMA table_info(card)") { it.string(1) }
    // Nothing works without them: without space for that, the app tries again later (see SprigApp.start)
    db.strictly {
      if ("paused" !in columns) db.exec("ALTER TABLE card ADD COLUMN paused INTEGER NOT NULL DEFAULT 0")
      if ("tags" !in columns) db.exec("ALTER TABLE card ADD COLUMN tags TEXT NOT NULL DEFAULT ''")
      if ("source" !in columns) db.exec("ALTER TABLE card ADD COLUMN source TEXT")
    }
    db.exec("CREATE INDEX IF NOT EXISTS card_deck ON card(deck_id, idx)")
    db.exec("CREATE INDEX IF NOT EXISTS card_due ON card(deck_id, due_at)")
    db.exec("CREATE TABLE IF NOT EXISTS folder(id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL, parent_id TEXT, created_at INTEGER NOT NULL)")
    db.exec("CREATE TABLE IF NOT EXISTS document(id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, file TEXT NOT NULL, folder_id TEXT, created_at INTEGER NOT NULL, page INTEGER NOT NULL, pages INTEGER NOT NULL, read_at INTEGER, bookmarks TEXT NOT NULL, covers TEXT)")
    if ("covers" !in db.query("PRAGMA table_info(document)") { it.string(1) }) db.strictly { db.exec("ALTER TABLE document ADD COLUMN covers TEXT") }
    db.exec("CREATE TABLE IF NOT EXISTS track(id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, file TEXT NOT NULL, folder_id TEXT, created_at INTEGER NOT NULL, duration REAL NOT NULL, position REAL NOT NULL)")
    db.exec("CREATE TABLE IF NOT EXISTS confusion(deck_id TEXT NOT NULL, uid_a TEXT NOT NULL, uid_b TEXT NOT NULL, count INTEGER NOT NULL, PRIMARY KEY(deck_id, uid_a, uid_b))")
    db.exec("CREATE TABLE IF NOT EXISTS reflection(id INTEGER PRIMARY KEY, deck_id TEXT NOT NULL, deck_name TEXT NOT NULL, note TEXT NOT NULL, reviewed INTEGER NOT NULL, accuracy INTEGER NOT NULL, created_at INTEGER NOT NULL)")
    db.exec("CREATE TABLE IF NOT EXISTS record(name TEXT PRIMARY KEY NOT NULL, json TEXT NOT NULL)")
  }

  /**
   * Names this database. A new or emptied one gets a new name, so device sync
   * notices that what it remembers belongs to data that is gone.
   */
  val installation: String get() = record("installation") ?: UUID.randomUUID().toString().also { saveRecord("installation", it) }

  /** Reads everything again (start, restore, sync). */
  fun reload() {
    readDecks(); readFolders(); readDocuments(); readTracks()
    stats = record("stats")?.let { runCatching { SprigJson.standard.decodeFromString(UserStats.serializer(), it) }.getOrNull() } ?: UserStats()
    grove = record("grove")?.let { runCatching { SprigJson.standard.decodeFromString(GroveEconomy.serializer(), it) }.getOrNull() } ?: GroveEconomy(lastCollectedAt = clock())
    plans = record("plans")?.let { runCatching { SprigJson.standard.decodeFromString(planList, it) }.getOrNull() } ?: emptyList()
    cardsChanged(null)
  }

  private fun readDecks() {
    decks = db.query("SELECT id, name, icon, created_at, direction, exam_date, notes, folder_id FROM deck ORDER BY created_at DESC, id") {
      Deck(it.string(0), it.string(1), it.string(2), it.date(3), StudyDirection.of(it.string(4)), it.stringOrNull(5), it.string(6), it.stringOrNull(7))
    }
  }
  private fun readFolders() {
    folders = db.query("SELECT id, name, kind, parent_id, created_at FROM folder ORDER BY created_at, id") {
      Folder(it.string(0), it.string(1), FolderKind.of(it.string(2)), it.stringOrNull(3), it.date(4))
    }
  }
  private fun readDocuments() {
    documents = db.query("SELECT id, name, file, folder_id, created_at, page, pages, read_at, bookmarks, covers FROM document ORDER BY created_at DESC, id") { r ->
      Document(r.string(0), r.string(1), r.string(2), r.stringOrNull(3), r.date(4), r.int(5), r.int(6), r.longOrNull(7)?.let(Instant::ofEpochMilli),
        r.string(8).split(',').mapNotNull { it.toIntOrNull() }, PageCover.read(r.stringOrNull(9)))
    }
  }
  private fun readTracks() {
    tracks = db.query("SELECT id, name, file, folder_id, created_at, duration, position FROM track ORDER BY created_at DESC, id") {
      Track(it.string(0), it.string(1), it.string(2), it.stringOrNull(3), it.date(4), it.double(5), it.double(6))
    }
  }

  private fun Sql.Row.date(i: Int): Instant = Instant.ofEpochMilli(long(i))
  private fun record(name: String): String? = db.query("SELECT json FROM record WHERE name=?", name) { it.string(0) }.firstOrNull()
  private fun saveRecord(name: String, json: String) = db.exec("INSERT OR REPLACE INTO record(name, json) VALUES(?,?)", name, json)

  // Stats

  fun updateStats(new: UserStats) {
    stats = new
    saveRecord("stats", SprigJson.standard.encodeToString(UserStats.serializer(), new))
  }

  /** Counts one more of something achievements track; returns newly earned badges. */
  fun bump(change: (UserStats) -> UserStats): List<String> {
    val (next, fresh) = change(stats).unlocked()
    updateStats(next)
    return fresh
  }

  fun recordStudy(cards: Int, seconds: Int, grade: Int?, bonusXp: Int = 0): StatsUpdate {
    val now = clock()
    val (next, update) = StatsEngine.apply(stats, cards, seconds, grade, bonusXp, grove.boostActive(now), now)
    sessionDew += dripDew(cards)
    updateStats(next)
    onChange()
    return update
  }

  fun recordQuizFinished(): StatsUpdate { stats = stats.copy(quizzesCompleted = stats.quizzesCompleted + 1); return recordStudy(0, 0, null, 10) }

  /** A finished focus session: time, 4 XP a minute, the session count. */
  fun recordFocus(minutes: Int): StatsUpdate { stats = stats.copy(focusSessions = stats.focusSessions + 1); return recordStudy(0, minutes * 60, null, minutes * 4) }

  /** End of a study round: perfect rounds and early or late study. */
  fun recordSessionEnd(reviewed: Int, accuracy: Int): List<String> {
    val hour = clock().atZone(ZoneId.systemDefault()).hour
    return bump {
      it.copy(perfectSessions = it.perfectSessions + if (reviewed >= 10 && accuracy == 100) 1 else 0,
        earlySessions = it.earlySessions + if (hour in 4..7) 1 else 0, lateSessions = it.lateSessions + if (hour >= 22 || hour < 4) 1 else 0)
    }
  }

  // Decks

  fun deck(id: String?): Deck? = if (id == null) null else decks.firstOrNull { it.id == id }

  fun createDeck(name: String, icon: String = DeckIcon.DEFAULT, cards: List<CardPair> = emptyList(), folderId: String? = null): Deck {
    val deck = Deck(UUID.randomUUID().toString().uppercase(), name, icon, clock(), folderId = folderId)
    db.transaction { insertDeck(deck); insertPairs(deck.id, 0, cards) }
    bump { it.copy(decksCreated = it.decksCreated + 1, cardsAdded = it.cardsAdded + cards.size) }
    readDecks()
    cardsChanged(deck.id)
    onChange()
    return deck
  }

  internal fun insertDeck(d: Deck) = db.exec("INSERT OR REPLACE INTO deck(id, name, icon, created_at, direction, exam_date, notes, folder_id) VALUES(?,?,?,?,?,?,?,?)",
    d.id, d.name, d.icon, d.createdAt.toEpochMilli(), d.direction.raw, d.examDate, capped(d.notes), d.folderId)

  internal fun insertCard(c: Card) = db.exec("INSERT OR REPLACE INTO card(uid, deck_id, idx, question, answer, interval, repetition, ease, due_at, learned, unsure, paused, tags, source) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
    c.uid, c.deckId, c.index, capped(c.question), capped(c.answer), c.srs?.interval ?: 0.0, c.srs?.repetition ?: 0, c.srs?.easeFactor ?: 2.5, c.srs?.nextReview?.toEpochMilli(), c.learned, c.unsure, c.paused, Tags.stored(c.tags), c.place?.stored())

  private fun insertPairs(deck: String, first: Int, pairs: List<CardPair>) = pairs.forEachIndexed { i, p -> insertCard(Card(UUID.randomUUID().toString().uppercase(), deck, first + i, p.question, p.answer, tags = p.tags, place = p.place)) }

  fun append(pairs: List<CardPair>, deck: String) {
    if (pairs.isEmpty()) return
    db.transaction { insertPairs(deck, db.count("SELECT COALESCE(MAX(idx), -1) + 1 FROM card WHERE deck_id=?", deck), pairs) }
    bump { it.copy(cardsAdded = it.cardsAdded + pairs.size) }
    cardsChanged(deck)
    onChange()
  }

  fun update(deck: Deck) {
    db.exec("UPDATE deck SET name=?, icon=?, direction=?, exam_date=?, notes=?, folder_id=? WHERE id=?", deck.name, deck.icon, deck.direction.raw, deck.examDate, capped(deck.notes), deck.folderId, deck.id)
    readDecks()
    onChange()
  }

  /** Takes a deck away; [restore] brings it back, [finish] also deletes the images only it used. */
  fun remove(deck: Deck): RemovedDeck {
    // A deck must go even if its cards can't be read
    val cards = runCatching { cards(deck.id) }.getOrDefault(emptyList())
    val confusions = confusions().filter { it.deckId == deck.id }
    val images = cards.flatMap { it.imageFiles() }.toSet()
    val removed = RemovedDeck(deck, cards, confusions, grove, images)
    db.transaction {
      db.exec("DELETE FROM card WHERE deck_id=?", deck.id)
      db.exec("DELETE FROM confusion WHERE deck_id=?", deck.id)
      db.exec("DELETE FROM deck WHERE id=?", deck.id)
      updateGrove(grove.withoutPlant(deck.id))
    }
    readDecks()
    cardsChanged(deck.id)
    onChange()
    return removed
  }

  fun restore(removed: RemovedDeck) {
    val id = removed.deck.id
    val old = removed.grove
    fun <V> back(now: Map<String, V>, then: Map<String, V>) = then[id]?.let { now + (id to it) } ?: now
    db.transaction {
      insertDeck(removed.deck)
      removed.cards.forEach(::insertCard)
      removed.confusions.forEach(::insertConfusion)
      updateGrove(grove.copy(harvests = back(grove.harvests, old.harvests), lastStages = back(grove.lastStages, old.lastStages), planters = back(grove.planters, old.planters),
        ownedPlanters = back(grove.ownedPlanters, old.ownedPlanters), speciesOverrides = back(grove.speciesOverrides, old.speciesOverrides)))
    }
    readDecks()
    cardsChanged(id)
    onChange()
  }

  fun finish(removed: RemovedDeck) {
    if (removed.images.isEmpty() || deck(removed.deck.id) != null) return
    val used = runCatching { usedImages() }.getOrNull() ?: return
    for (file in removed.images) if (file !in used) File(files.images, file).delete()
  }

  fun delete(deck: Deck) = finish(remove(deck))

  internal fun usedImages(): Set<String> = db.query("SELECT question, answer FROM card WHERE question LIKE '%cardimg/%' OR answer LIKE '%cardimg/%'") { it.string(0) + "\n" + it.string(1) }
    .flatMap { CardText.imageFiles(it) }.toSet()

  // Cards

  private val cardColumns = "uid, deck_id, idx, question, answer, interval, repetition, ease, due_at, learned, unsure, paused, tags, source"
  private fun readCard(r: Sql.Row) = Card(r.string(0), r.string(1), r.int(2), r.string(3), r.string(4),
    r.longOrNull(8)?.let { SrsState(r.double(5), r.int(6), r.double(7), Instant.ofEpochMilli(it)) }, r.bool(9), r.bool(10), r.bool(11), Tags.read(r.string(12)), PagePlace.read(r.stringOrNull(13)))

  fun cards(deck: String): List<Card> = db.query("SELECT $cardColumns FROM card WHERE deck_id=? ORDER BY idx", deck, map = ::readCard)
  /** The cards every round and mode chooses from: all that aren't paused. */
  fun studyCards(deck: String): List<Card> = cards(deck).filter { !it.paused }
  fun card(uid: String): Card? = db.query("SELECT $cardColumns FROM card WHERE uid=?", uid, map = ::readCard).firstOrNull()
  fun cardsAt(deck: String, indices: Collection<Int>): List<Card> { val want = indices.toSet(); return if (want.isEmpty()) emptyList() else cards(deck).filter { it.index in want } }
  internal fun allCards(): List<Card> = db.query("SELECT $cardColumns FROM card ORDER BY deck_id, idx", map = ::readCard)

  /** Today's due cards in the order they matter: reviews first, the longest overdue in front, then as many new cards as today allows, in deck order. */
  fun dueByPriority(deck: String, limit: Int = -1): List<Card> = due(cardColumns, deck, clock(), limit, ::readCard)

  private fun <T> due(columns: String, deck: String, at: Instant, limit: Int, read: (Sql.Row) -> T): List<T> {
    val known = db.query("SELECT $columns FROM card WHERE deck_id=? AND paused=0 AND due_at<? ORDER BY due_at, idx LIMIT ?", deck, DayKey.dueCutoff(at).toEpochMilli(), limit, map = read)
    val s = summary(deck, at)
    val new = (s.fresh - s.waiting).let { if (limit < 0) it else min(it, limit - known.size) }
    return if (new <= 0) known else known + db.query("SELECT $columns FROM card WHERE deck_id=? AND paused=0 AND due_at IS NULL ORDER BY idx LIMIT ?", deck, new, map = read)
  }

  /** Takes cards out of studying, or back in; their schedule stays as it is. */
  fun setPaused(cards: Collection<Card>, paused: Boolean) {
    if (cards.isEmpty()) return
    db.transaction { for (c in cards) db.exec("UPDATE card SET paused=? WHERE uid=?", paused, c.uid) }
    prefs.setMisses(cards.map { it.uid }, 0)
    cards.map { it.deckId }.distinct().forEach(::cardsChanged)
    onChange()
  }

  // Tags

  /** A tag, its cards and how many of them are due. */
  data class TagCount(val name: String, val cards: Int, val due: Int)

  private fun taggedCards(): List<Card> { val known = decks.map { it.id }.toSet(); return db.query("SELECT $cardColumns FROM card WHERE tags<>'' ORDER BY deck_id, idx", map = ::readCard).filter { it.deckId in known } }

  /** Every tag in use, in tag order. */
  fun tags(): List<TagCount> {
    val cards = taggedCards()
    val due = cards.map { it.deckId }.distinct().flatMap { d -> due("uid", d, clock(), -1) { it.string(0) } }.toHashSet()
    val names = LinkedHashMap<String, String>(); val all = HashMap<String, Int>(); val now = HashMap<String, Int>()
    for (c in cards) for (t in c.tags) { val k = Tags.key(t); names.putIfAbsent(k, t); all.merge(k, 1, Int::plus); if (c.uid in due) now.merge(k, 1, Int::plus) }
    return Tags.normalize(names.values).map { TagCount(it, all[Tags.key(it)] ?: 0, now[Tags.key(it)] ?: 0) }
  }

  /** The cards with a tag, deck by deck. */
  fun cardsTagged(tag: String): List<Card> { val k = Tags.key(tag); return taggedCards().filter { c -> c.tags.any { Tags.key(it) == k } } }

  /** What to study for a tag, a list of places per deck: today's due cards, or all that aren't paused. */
  fun tagPlan(tag: String, all: Boolean): List<TodayPlan.Entry> {
    val cards = cardsTagged(tag).filter { !it.paused }.groupBy { it.deckId }
    return decks.mapNotNull { d ->
      val own = cards[d.id] ?: return@mapNotNull null
      val want = if (all) own else { val uids = own.map { it.uid }.toSet(); dueByPriority(d.id).filter { it.uid in uids } }
      if (want.isEmpty()) null else TodayPlan.Entry(d.id, d.name, want.map { it.index })
    }
  }

  private fun writeTags(cards: List<Card>, change: (Card) -> List<String>) {
    // A tag that exists already keeps the spelling it has
    val spelling = HashMap<String, String>()
    for (c in taggedCards()) for (t in c.tags) spelling.putIfAbsent(Tags.key(t), t)
    var touched = false
    db.transaction { for (c in cards) { val new = Tags.normalize(Tags.normalize(change(c)).map { spelling[Tags.key(it)] ?: it }); if (new != c.tags) { touched = true; db.exec("UPDATE card SET tags=? WHERE uid=?", Tags.stored(new), c.uid) } } }
    if (touched) cards.map { it.deckId }.distinct().forEach(::cardsChanged)
  }

  fun setTags(card: Card, tags: List<String>) = writeTags(listOf(card)) { tags }
  /** Adds and removes tags on several cards, their other ones stay. */
  fun changeTags(cards: List<Card>, add: List<String>, remove: List<String> = emptyList()) {
    val off = remove.map(Tags::key).toSet()
    writeTags(cards.mapNotNull { card(it.uid) }) { c -> c.tags.filter { Tags.key(it) !in off } + add }
  }

  /** Gives a tag another name on every card, or takes it off with null. Cards that have the new one already keep it once. */
  fun renameTag(old: String, new: String?) {
    val k = Tags.key(old)
    val name = new?.let(Tags::clean)
    if (new != null && name == null) return
    val cards = cardsTagged(old)
    val other = if (name == null || Tags.key(name) == k) name else taggedCards().flatMap { it.tags }.firstOrNull { Tags.key(it) == Tags.key(name) } ?: name
    db.transaction { for (c in cards) db.exec("UPDATE card SET tags=? WHERE uid=?", Tags.stored(Tags.normalize(c.tags.filter { Tags.key(it) != k } + listOfNotNull(other))), c.uid) }
    cards.map { it.deckId }.distinct().forEach(::cardsChanged)
  }

  fun saveCard(card: Card, question: String, answer: String) {
    val before = card.imageFiles()
    db.exec("UPDATE card SET question=?, answer=? WHERE uid=?", capped(question), capped(answer), card.uid)
    dropImages(before)
    cardsChanged(card.deckId)
  }

  /** Forgets where in a PDF a card comes from. */
  fun removePlace(card: Card) {
    db.exec("UPDATE card SET source=? WHERE uid=?", PagePlace.REMOVED.stored(), card.uid)
    cardsChanged(card.deckId)
  }

  /** Deletes those of these images that no card uses any more. */
  fun dropImages(names: List<String>) {
    if (names.isEmpty()) return
    val used = usedImages()
    for (n in names) if (n !in used) File(files.images, n).delete()
  }

  /** Removes a card and closes the gap in the deck's order. */
  fun delete(card: Card) {
    db.transaction {
      val index = db.query("SELECT idx FROM card WHERE uid=?", card.uid) { it.int(0) }.firstOrNull() ?: return@transaction
      db.exec("DELETE FROM card WHERE uid=?", card.uid)
      db.exec("UPDATE card SET idx=idx-1 WHERE deck_id=? AND idx>?", card.deckId, index)
      db.exec("DELETE FROM confusion WHERE uid_a=? OR uid_b=?", card.uid, card.uid)
    }
    dropImages(card.imageFiles())
    cardsChanged(card.deckId)
    onChange()
  }

  /** The spare copies in a deck: same question and answer apart from spacing, sounds and pictures included. The best known copy, else the first, is not in the list. */
  fun duplicates(deck: String): List<Card> {
    fun tidy(s: String) = s.trim().replace(spaces, " ")
    return cards(deck).groupBy { tidy(it.question) to tidy(it.answer) }.values.filter { it.size > 1 }.flatMap { same ->
      val best = same.sortedWith(compareByDescending<Card> { it.srs?.interval ?: 0.0 }.thenByDescending { it.srs?.repetition ?: -1 }).first()
      same.filter { it.uid != best.uid }
    }
  }
  private val spaces = Regex("\\s+")

  /** Removes several cards of a deck at once and closes the gaps in its order. */
  fun delete(cards: List<Card>, deck: String) {
    if (cards.isEmpty()) return
    db.transaction {
      for (c in cards) { db.exec("DELETE FROM card WHERE uid=? AND deck_id=?", c.uid, deck); db.exec("DELETE FROM confusion WHERE uid_a=? OR uid_b=?", c.uid, c.uid) }
      db.query("SELECT uid FROM card WHERE deck_id=? ORDER BY idx", deck) { it.string(0) }.forEachIndexed { i, uid -> db.exec("UPDATE card SET idx=? WHERE uid=?", i, uid) }
    }
    dropImages(cards.flatMap { it.imageFiles() })
    cardsChanged(deck)
    onChange()
  }

  /** Cards of any deck whose shown text contains [query], whatever the case and accents, in deck order. Image names never match. */
  fun searchCards(query: String, limit: Int = 40): List<Card> {
    fun plain(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(accents, "").lowercase()
    val want = plain(query.trim())
    if (want.isEmpty()) return emptyList()
    val known = decks.map { it.id }.toSet()
    return db.query("SELECT uid, deck_id, question, answer, tags FROM card ORDER BY idx") { r ->
      r.string(0).takeIf { r.string(1) in known && want in plain(CardText.display(r.string(2)) + "\n" + CardText.display(r.string(3)) + r.string(4)) }
    }.asSequence().filterNotNull().take(limit).mapNotNull(::card).toList()
  }
  private val accents = Regex("\\p{Mn}+")

  fun resetProgress(deck: String) {
    db.exec("UPDATE card SET interval=0, repetition=0, ease=2.5, due_at=NULL, learned=0, unsure=0 WHERE deck_id=?", deck)
    cardsChanged(deck)
    onChange()
  }

  /** Manual toggle in deck details: new, learned, unsure, new. */
  fun cycleStatus(card: Card) {
    setLists(card.uid, learned = card.status == CardStatus.NEW, unsure = card.status == CardStatus.LEARNED)
    cardsChanged(card.deckId)
  }

  private fun setLists(uid: String, learned: Boolean, unsure: Boolean) = db.exec("UPDATE card SET learned=?, unsure=? WHERE uid=?", learned, unsure, uid)
  private fun setSchedule(uid: String, s: SrsState?) = db.exec("UPDATE card SET interval=?, repetition=?, ease=?, due_at=? WHERE uid=?",
    s?.interval ?: 0.0, s?.repetition ?: 0, s?.easeFactor ?: 2.5, s?.nextReview?.toEpochMilli(), uid)

  // Counts

  private fun cardsChanged(deck: String?) {
    val cutoff = DayKey.dueCutoff(clock())
    if (deck == null || cutoff != countedFor) { countedFor = cutoff; counts = count(cutoff, null) }
    else counts = counts - deck + count(cutoff, deck)
    version++
  }

  /** Everything but what depends on settings: [allowed] adds that. */
  private fun count(cutoff: Instant, deck: String?): Map<String, DeckSummary> {
    val at = cutoff.toEpochMilli()
    val where = if (deck == null) "" else "WHERE deck_id=?"
    return db.query("SELECT deck_id, COUNT(*), SUM(due_at IS NOT NULL), SUM(due_at IS NOT NULL AND interval>=${Grove.MATURE_INTERVAL}), SUM(paused=0 AND due_at IS NOT NULL AND due_at<$at), SUM(learned), SUM(paused=0 AND due_at IS NULL), SUM(paused=0 AND learned=0), SUM(paused) FROM card $where GROUP BY deck_id",
      *(if (deck == null) emptyArray() else arrayOf(deck))) { it.string(0) to DeckSummary(it.int(1), 0, it.int(2), it.int(3), it.int(4), it.int(5), it.int(6), 0, it.int(7), it.int(8)) }.toMap()
  }

  /** The counts depend on the day: call when the app comes back. */
  fun dayMayHaveChanged() { if (DayKey.dueCutoff(clock()) != countedFor) cardsChanged(null) }

  /** Fills in what is due on that day. The limit and the exam are read here, so screens follow them at once. */
  private fun allowed(id: String, s: DeckSummary, at: Instant): DeckSummary {
    if (s.fresh == 0) return s.copy(due = s.reviewDue)
    val limit = prefs.int(Prefs.NEW_PER_DAY)
    val pace = deck(id)?.examPlan(s, at)?.let { if (it.daysLeft >= 0) it.cardsPerDay else 0 } ?: 0
    val new = if (limit <= 0) s.fresh else min(s.fresh, max(0, max(limit, pace) - prefs.newOn(DayKey.of(at), id)))
    return s.copy(due = s.reviewDue + new, waiting = s.fresh - new)
  }

  fun summary(deck: String): DeckSummary = summary(deck, clock())
  private fun summary(deck: String, at: Instant): DeckSummary =
    allowed(deck, (if (DayKey.dueCutoff(at) == countedFor) counts else count(DayKey.dueCutoff(at), deck))[deck] ?: DeckSummary(), at)

  // Grading

  private fun schedule(card: Card, grade: Int, prev: SrsState?) = Srs.next(grade, prev, clock(), deck(card.deckId)?.examDate, card.index, prefs.plan)

  /** Counts a miss, or forgets them once the card sits. Returns the count from before if it changed. */
  private fun countMiss(uid: String, grade: Int, prev: SrsState?, next: SrsState): Int? {
    val had = prefs.misses(uid)
    val missed = grade < Grade.HARD && prev != null && Srs.isDue(prev, clock())
    val n = if (next.interval >= SETTLED) 0 else if (missed) had + 1 else had
    if (n == had) return null
    prefs.setMisses(listOf(uid), n)
    if (missed && n >= SLIPPING && n % 3 == 0) slipping = slipping - uid + uid
    return had
  }
  private fun forgetMiss(uid: String, had: Int?) { if (had != null) { prefs.setMisses(listOf(uid), had); slipping = slipping - uid } }

  /** Days until a card comes back after this grade. */
  fun daysUntil(card: Card, grade: Int): Int = Srs.daysAway(schedule(card, grade, card.srs), clock())

  /**
   * A swipe grade: schedule, mastery lists, stats. [again]: a card missed
   * earlier in the same round; its new schedule already stands, and a pass
   * now makes it unsure rather than learned.
   */
  fun swipe(card: Card, grade: Int, seconds: Int, again: Boolean = false): GradeResult {
    val now = card(card.uid) ?: card
    val dew = sessionDew
    val next = if (again) null else schedule(now, grade, now.srs)
    val update = db.transaction {
      if (next != null) setSchedule(card.uid, next)
      val g = if (again) min(grade, Grade.HARD) else grade
      setLists(card.uid, learned = g > Grade.HARD, unsure = g == Grade.HARD)
      recordStudy(1, seconds, grade)
    }
    val today = DayKey.of(clock())
    val first = next != null && now.srs == null
    if (first) prefs.countNew(today, card.deckId, 1)
    val misses = if (next == null) null else countMiss(card.uid, grade, now.srs, next)
    cardsChanged(card.deckId)
    return GradeResult(now.srs, now.learned, now.unsure, update, seconds, today, max(0, sessionDew - dew), first, misses)
  }

  /** What an answer in the card widget changed. Kept, since Android may end the app right after it. */
  @kotlinx.serialization.Serializable
  private class WidgetAnswer(val uid: String, val previous: SrsState?, val learned: Boolean, val unsure: Boolean, val xp: Int, val seconds: Int, val day: String, val dew: Int, val first: Boolean, val misses: Int?, val after: SrsState?)
  private val answerList get() = kotlinx.serialization.builtins.ListSerializer(WidgetAnswer.serializer())
  private fun widgetAnswers() = record("widgetAnswers")?.let { runCatching { SprigJson.standard.decodeFromString(answerList, it) }.getOrNull() }.orEmpty()

  /** Answered in the card widget since Sprig was last open. */
  val widgetAnswerCount: Int get() = widgetAnswers().size
  fun answerInWidget(uid: String, grade: Int) {
    val card = card(uid)?.takeIf { !it.paused && deck(it.deckId) != null } ?: return
    val r = swipe(card, grade, 5)
    saveRecord("widgetAnswers", SprigJson.standard.encodeToString(answerList, widgetAnswers() + WidgetAnswer(uid, r.previous, r.learned, r.unsure, r.update.xpGained, r.seconds, r.dayKey, r.dew, r.first, r.misses, card(uid)?.srs)))
  }
  fun forgetWidgetAnswers() = db.exec("DELETE FROM record WHERE name='widgetAnswers'")
  fun undoWidgetAnswers() {
    // One graded again since then keeps that
    for (a in widgetAnswers().asReversed()) card(a.uid)?.takeIf { it.srs == a.after }?.let { undo(it, GradeResult(a.previous, a.learned, a.unsure, StatsUpdate(xpGained = a.xp), a.seconds, a.day, a.dew, a.first, a.misses)) }
    forgetWidgetAnswers()
  }

  /** A card of the card widget. */
  data class WidgetCard(val uid: String, val deck: String, val front: String, val back: String)
  /** The first of today's cards the widget can show, which is text only, and how many are due in all. */
  fun widgetCard(at: Instant = clock()): Pair<WidgetCard?, Int> {
    val plan = todayPlan(at)
    for (e in plan.entries) {
      val deck = deck(e.deckId) ?: continue
      val rows = db.query("SELECT idx, uid, question, answer FROM card WHERE deck_id=? AND paused=0 AND idx IN (${e.cards.take(200).joinToString(",")})", deck.id) { it.int(0) to WidgetCard(it.string(1), deck.name, it.string(2), it.string(3)) }.toMap()
      for (i in e.cards.take(200)) {
        val c = rows[i] ?: continue
        val q = CardText.widget(c.front) ?: continue; val a = CardText.widget(c.back) ?: continue
        val reversed = deck.direction == StudyDirection.REVERSED || deck.direction == StudyDirection.MIXED && i % 2 == 1
        return c.copy(front = if (reversed) a else q, back = if (reversed) q else a) to plan.total
      }
    }
    return null to plan.total
  }

  fun undo(card: Card, r: GradeResult) {
    db.transaction {
      setSchedule(card.uid, r.previous)
      setLists(card.uid, r.learned, r.unsure)
      updateStats(StatsEngine.revert(stats, r.seconds, r.update.xpGained, r.dayKey))
      if (r.dew > 0) {
        // Otherwise grade, undo, grade again would farm dew up to the daily cap
        val g = grove
        updateGrove(g.copy(dew = max(0, g.dew - r.dew), burstDewToday = if (g.burstDate == r.dayKey) max(0, g.burstDewToday - r.dew) else g.burstDewToday))
        sessionDew = max(0, sessionDew - r.dew)
      }
    }
    if (r.first) prefs.countNew(r.dayKey, card.deckId, -1)
    forgetMiss(card.uid, r.misses)
    cardsChanged(card.deckId)
    onChange()
  }

  /** A typed answer: schedule only (Type leaves the mastery lists alone). */
  fun typed(card: Card, grade: Int, seconds: Int): Pair<SrsState?, StatsUpdate> {
    val now = card(card.uid) ?: card
    val next = schedule(now, grade, now.srs)
    val update = db.transaction {
      setSchedule(card.uid, next)
      recordStudy(1, seconds, grade).also { if (grade >= 4) bump { s -> s.copy(typedCorrect = s.typedCorrect + 1) } }
    }
    if (now.srs == null) prefs.countNew(DayKey.of(clock()), card.deckId, 1)
    typedMisses = card.uid to countMiss(card.uid, grade, now.srs, next)
    cardsChanged(card.deckId)
    return now.srs to update
  }

  /** "I was right": the schedule from before the wrong answer, graded 4. */
  fun overrideTyped(card: Card, previous: SrsState?) {
    val next = schedule(card, Grade.CLOSE, previous)
    setSchedule(card.uid, next)
    typedMisses?.let { (uid, had) -> if (uid == card.uid) forgetMiss(uid, had) }
    typedMisses = null
    countMiss(card.uid, Grade.CLOSE, previous, next)
    cardsChanged(card.deckId)
    onChange()
  }
  /** The card typed last and its misses before, in case the answer was right after all. */
  private var typedMisses: Pair<String, Int?>? = null

  // Confusions, tough cards, plan

  fun confusions(): List<Confusion> = db.query("SELECT deck_id, uid_a, uid_b, count FROM confusion") { Confusion(it.string(0), it.string(1), it.string(2), it.int(3)) }
  internal fun insertConfusion(c: Confusion) = db.exec("INSERT OR REPLACE INTO confusion(deck_id, uid_a, uid_b, count) VALUES(?,?,?,?)", c.deckId, c.uidA, c.uidB, c.count)

  /** Two cards of a deck mixed up in a quiz. */
  fun recordConfusion(deck: String, a: Card, b: Card) {
    if (a.uid == b.uid) return
    val (lo, hi) = if (utf8Less(a.uid, b.uid)) a.uid to b.uid else b.uid to a.uid
    val n = db.count("SELECT count FROM confusion WHERE deck_id=? AND uid_a=? AND uid_b=?", deck, lo, hi)
    insertConfusion(Confusion(deck, lo, hi, n + 1))
  }

  /** With the cards' current places; rows whose cards are gone or paused are left out. */
  fun confusionList(deck: String): List<ConfusionPair> = db.query(
    "SELECT a.idx, b.idx, c.count FROM confusion c JOIN card a ON a.uid=c.uid_a JOIN card b ON b.uid=c.uid_b WHERE c.deck_id=? AND a.paused=0 AND b.paused=0 AND a.deck_id=c.deck_id AND b.deck_id=c.deck_id ORDER BY c.count DESC, a.idx",
    deck) { ConfusionPair(min(it.int(0), it.int(1)), max(it.int(0), it.int(1)), it.int(2)) }

  /** Cards with the lowest ease (below the starting 2.5) across all decks. */
  fun toughestCards(limit: Int = 8): List<Card> = db.query("SELECT $cardColumns FROM card WHERE paused=0 AND due_at IS NOT NULL AND ease<2.5 ORDER BY ease, due_at, idx LIMIT ?", limit, map = ::readCard)

  /** How many studied cards come back on each of the next days, tomorrow first. */
  fun upcomingReviews(days: Int = 7): List<Int> {
    var from = DayKey.dueCutoff(clock())
    return (0 until days).map {
      val end = DayKey.dueCutoff(from)
      db.count("SELECT COUNT(*) FROM card WHERE paused=0 AND due_at>=? AND due_at<?", from.toEpochMilli(), end.toEpochMilli()).also { from = end }
    }
  }

  // Study plans

  private val planList get() = kotlinx.serialization.builtins.ListSerializer(ExamSchedule.serializer())
  fun keepPlans(list: List<ExamSchedule>) {
    val new = list.distinctBy { it.id }.map { it.copy(createdAt = Instant.ofEpochSecond(it.createdAt.epochSecond)) }
    if (new == plans) return
    saveRecord("plans", SprigJson.standard.encodeToString(planList, new))
    plans = new
  }
  /** Every plan, the nearest exam first, past ones last. */
  fun examPlans(): List<ExamSchedule> {
    val (past, open) = plans.partition { it.date < DayKey.of(clock()) }
    return open.sortedWith(compareBy({ it.date }, { it.name })) + past.sortedByDescending { it.date }
  }
  /** Keeps a plan. Its decks take over the exam day, so their own plan leads there too. */
  fun save(plan: ExamSchedule) {
    keepPlans(if (plans.any { it.id == plan.id }) plans.map { if (it.id == plan.id) plan else it } else plans + plan)
    for (id in plan.decks) deck(id)?.let { if (it.examDate != plan.date) update(it.copy(examDate = plan.date)) }
  }
  fun deletePlan(id: String) = keepPlans(plans.filter { it.id != id })
  /** The reader rests on a page (from 0): counts for the plans that have it. */
  fun noteReading(page: Int, document: String) {
    if (plans.isEmpty()) return
    val today = DayKey.of(clock())
    keepPlans(plans.map { p -> if (p.date < today) p else p.note(page + 1, document, today) ?: p })
  }

  /** The tags you would know least of today. */
  fun weakTopics(): List<WeakTopics.Topic> = WeakTopics.rank(db.query("SELECT deck_id, idx, tags, due_at, interval FROM card WHERE paused=0 AND due_at IS NOT NULL AND tags<>''") {
    WeakTopics.Item(it.string(0), it.int(1), Tags.read(it.string(2)), it.date(3), it.double(4))
  }, clock())

  /** The day's cards, of the decks [only] if given. */
  fun todayPlan(at: Instant = clock(), only: Collection<String>? = null): TodayPlan {
    val cutoff = DayKey.dueCutoff(at)
    val sums = if (cutoff == countedFor) counts else count(cutoff, null)
    return TodayPlan.build(decks.filter { only == null || it.id in only }.map { deck ->
      val s = allowed(deck.id, sums[deck.id] ?: DeckSummary(), at)
      object : TodayPlan.Source {
        override val id = deck.id
        override val name = deck.name
        override val total = s.total
        override val due = s.due
        override val exam = deck.examPlan(s, at)
        override fun dueByPriority(limit: Int) = due("idx", deck.id, at, limit) { it.int(0) }
        override fun learned() = db.query("SELECT idx FROM card WHERE deck_id=? AND learned=1", deck.id) { it.int(0) }.toSet()
        override fun scheduled() = db.query("SELECT idx FROM card WHERE deck_id=? AND paused=0 AND due_at IS NOT NULL", deck.id) { it.int(0) }.toSet()
        override fun confusions() = confusionList(deck.id)
      }
    }, prefs.dailyGoal)
  }

  /** Due counts per deck on another day (the widget looks ahead). */
  fun dueOn(at: Instant): Map<String, Int> = count(DayKey.dueCutoff(at), null).mapValues { allowed(it.key, it.value, at).due }

  fun forecastInput(deck: String): List<MemoryForecast.Schedule> = db.query("SELECT due_at, interval, idx FROM card WHERE deck_id=? AND paused=0 AND due_at IS NOT NULL", deck) { MemoryForecast.Schedule(it.date(0), it.double(1), it.int(2)) }

  fun addReflection(deck: Deck, note: String, reviewed: Int, accuracy: Int) = insertReflection(Reflection(deck.id, deck.name, note, reviewed, accuracy, clock()))
  internal fun insertReflection(r: Reflection) {
    db.exec("INSERT INTO reflection(deck_id, deck_name, note, reviewed, accuracy, created_at) VALUES(?,?,?,?,?,?)", r.deckId, r.deckName, r.note, r.cardsReviewed, r.accuracy, r.createdAt.toEpochMilli())
    version++
  }
  fun reflections(deck: String? = null): List<Reflection> = db.query("SELECT deck_id, deck_name, note, reviewed, accuracy, created_at FROM reflection ORDER BY created_at DESC") {
    Reflection(it.string(0), it.string(1), it.string(2), it.int(3), it.int(4), it.date(5))
  }.filter { deck == null || it.deckId == deck }

  // Folders

  fun folders(kind: FolderKind) = folders.filter { it.kind == kind }

  fun createFolder(name: String, kind: FolderKind, parentId: String? = null): Folder? {
    val f = Folder(UUID.randomUUID().toString().uppercase(), name.trim().ifEmpty { return null }, kind, parentId, clock())
    save(f)
    return f
  }

  fun save(f: Folder) {
    db.exec("INSERT OR REPLACE INTO folder(id, name, kind, parent_id, created_at) VALUES(?,?,?,?,?)", f.id, f.name, f.kind.raw, f.parentId, f.createdAt.toEpochMilli())
    readFolders()
  }

  /** Deletes a folder; sub-folders and contents move to the top level. */
  fun delete(f: Folder) {
    db.transaction {
      db.exec("UPDATE folder SET parent_id=NULL WHERE parent_id=?", f.id)
      for (t in listOf("deck", "document", "track")) db.exec("UPDATE $t SET folder_id=NULL WHERE folder_id=?", f.id)
      db.exec("DELETE FROM folder WHERE id=?", f.id)
    }
    readFolders(); readDecks(); readDocuments(); readTracks()
  }

  // Library and audio

  fun document(id: String?) = documents.firstOrNull { it.id == id }
  fun track(id: String?) = tracks.firstOrNull { it.id == id }

  fun addDocument(name: String, fileName: String, pages: Int, folderId: String?): Document =
    Document(UUID.randomUUID().toString().uppercase(), name, fileName, folderId, clock(), totalPages = pages).also(::save)

  fun save(d: Document) {
    db.exec("INSERT OR REPLACE INTO document(id, name, file, folder_id, created_at, page, pages, read_at, bookmarks, covers) VALUES(?,?,?,?,?,?,?,?,?,?)",
      d.id, d.name, d.fileName, d.folderId, d.createdAt.toEpochMilli(), d.page, d.totalPages, d.lastReadAt?.toEpochMilli(), d.bookmarks.sorted().joinToString(","), PageCover.stored(d.covers))
    readDocuments()
  }

  fun delete(d: Document) {
    db.exec("DELETE FROM document WHERE id=?", d.id)
    files.ofDocument(d.fileName).forEach { it.delete() }
    readDocuments()
  }

  fun addTrack(name: String, fileName: String, duration: Double, folderId: String?): Track =
    Track(UUID.randomUUID().toString().uppercase(), name, fileName, folderId, clock(), duration).also(::save)

  fun save(t: Track) {
    db.exec("INSERT OR REPLACE INTO track(id, name, file, folder_id, created_at, duration, position) VALUES(?,?,?,?,?,?,?)", t.id, t.name, t.fileName, t.folderId, t.createdAt.toEpochMilli(), t.duration, t.position)
    readTracks()
  }

  fun delete(t: Track) {
    db.exec("DELETE FROM track WHERE id=?", t.id)
    if (FileStore.isPlainName(t.fileName)) File(files.audio, t.fileName).delete()
    readTracks()
  }

  // Grove

  fun updateGrove(new: GroveEconomy) {
    grove = new
    saveRecord("grove", SprigJson.standard.encodeToString(GroveEconomy.serializer(), new))
  }

  /** The decks as plants: nearest exam first, then the most due. */
  fun plants(): List<Plant> {
    val names = Collator.getInstance(Strings.locale)
    return decks.mapNotNull { d ->
      val s = summary(d.id)
      if (s.total == 0) null else Triple(Plant(d.id, d.name, s.total, s.reviewed, s.mature, s.reviewDue), d.examPlan(s, clock())?.daysLeft?.takeIf { it >= 0 } ?: Int.MAX_VALUE, d.name)
    }.sortedWith(compareBy<Triple<Plant, Int, String>> { it.second }.thenByDescending { it.first.dueCount }.thenComparing({ it.third }, names)).map { it.first }
  }

  fun dewRate(plants: List<Plant> = plants()) = plants.sumOf { if (it.resting) 0.0 else it.stage.dewRate } * Grove.streakMultiplier(stats.liveStreak(clock()))
  fun pendingDew(plants: List<Plant> = plants()) = Grove.pendingDew(dewRate(plants), grove.lastCollectedAt, clock())

  /** Collects the dew plants made while you were away; returns the amount. */
  fun collectDew(): Int {
    val now = clock()
    val from = minOf(grove.lastCollectedAt, now)
    val rate = dewRate()
    val got = Grove.pendingDew(rate, from, now)
    updateGrove(when {
      rate == 0.0 -> grove.copy(lastCollectedAt = now)
      got > 0 -> grove.copy(lastCollectedAt = now, dew = grove.dew + got, collectedDay = DayKey.of(now))
      else -> grove.copy(lastCollectedAt = from)
    })
    return got
  }

  /** One dew per reviewed card, up to 100 a day. */
  fun dripDew(cards: Int): Int {
    if (cards <= 0) return 0
    val today = DayKey.of(clock())
    val so = if (grove.burstDate == today) grove.burstDewToday else 0
    val earned = (Grove.DAILY_REVIEW_DEW_CAP - so).coerceIn(0, cards)
    updateGrove(grove.copy(burstDate = today, burstDewToday = so + earned, dew = grove.dew + earned))
    return earned
  }

  fun buySunshine(): ShopResult {
    if (grove.boostActive(clock())) return ShopResult.ALREADY_ACTIVE
    if (grove.dew < Grove.SUNSHINE_PRICE) return ShopResult.NOT_ENOUGH_DEW
    updateGrove(grove.copy(dew = grove.dew - Grove.SUNSHINE_PRICE, boostUntil = clock() + Grove.SUNSHINE_DURATION))
    bump { it.copy(sunshineBought = it.sunshineBought + 1) }
    return ShopResult.OK
  }

  fun buyFreeze(): ShopResult {
    if (stats.streakFreezes >= UserStats.MAX_FREEZES) return ShopResult.FULL
    if (grove.dew < Grove.FREEZE_PRICE) return ShopResult.NOT_ENOUGH_DEW
    updateGrove(grove.copy(dew = grove.dew - Grove.FREEZE_PRICE))
    updateStats(stats.copy(streakFreezes = stats.streakFreezes + 1))
    return ShopResult.OK
  }

  fun canHarvest(p: Plant): Boolean = p.stage == Grove.Stage.BLOSSOMING && daysUntilHarvest(p) == null

  /** Days until a blossoming plant can be harvested again; null when ready. */
  fun daysUntilHarvest(p: Plant): Int? {
    val left = Grove.HARVEST_COOLDOWN - Duration.between(grove.harvests[p.deckId] ?: return null, clock())
    return if (left > Duration.ZERO) ceil(left.toMillis() / 86_400_000.0).toInt() else null
  }

  fun harvest(p: Plant) {
    if (!canHarvest(p)) return
    updateGrove(grove.copy(harvests = grove.harvests + (p.deckId to clock()), seeds = grove.seeds + 1))
    bump { it.copy(harvests = it.harvests + 1) }
  }

  /** Plants that moved up a stage since the last look (the first run only records). */
  fun detectStageUps(): List<Plant> {
    val all = plants()
    val last = grove.lastStages
    val ups = if (last.isEmpty()) emptyList() else all.filter { p -> last[p.deckId]?.let { p.stage.ordinal > it } == true }
    val now = last + all.associate { it.deckId to it.stage.ordinal }
    if (now != last) updateGrove(grove.copy(lastStages = now))
    return ups
  }

  fun quests(plants: List<Plant> = plants()): List<GroveQuest> {
    val today = DayKey.of(clock())
    val claimed = if (grove.questDay == today) grove.questsClaimed.toSet() else emptySet()
    val goal = prefs.dailyGoal
    return listOfNotNull(
      GroveQuest("review", L("groveQuestReview", "n" to goal), min(stats.dailyReviews[today] ?: 0, goal), goal, 60, "review" in claimed),
      if (plants.isEmpty()) null else GroveQuest("water", L("groveQuestWater"), plants.count { it.dueCount == 0 }, plants.size, 80, "water" in claimed),
      GroveQuest("collect", L("groveQuestCollect"), if (grove.collectedDay == today) 1 else 0, 1, 20, "collect" in claimed),
    )
  }

  /** Pays a finished quest's dew once a day; returns the dew paid. */
  fun claimQuest(id: String): Int {
    val quest = quests().firstOrNull { it.id == id && it.done && !it.claimed } ?: return 0
    val today = DayKey.of(clock())
    updateGrove(grove.copy(questDay = today, questsClaimed = (if (grove.questDay == today) grove.questsClaimed else emptyList()) + id, dew = grove.dew + quest.reward))
    bump { it.copy(questsClaimed = it.questsClaimed + 1) }
    return quest.reward
  }

  fun species(deck: String): Grove.Species = grove.speciesOverrides[deck]?.let { Grove.Species.entries.getOrNull(it) } ?: Grove.species(deck)
  fun planter(deck: String): Grove.Planter? = grove.planters[deck]?.let { Grove.Planter.entries.getOrNull(it) }

  /** Puts a pot under a plant, buying it first if this plant doesn't own it. */
  fun choosePlanter(p: Grove.Planter?, deck: String): ShopResult {
    if (p == null) { updateGrove(grove.copy(planters = grove.planters - deck)); return ShopResult.OK }
    var g = grove
    if (p.ordinal !in g.ownedPlanters[deck].orEmpty()) {
      if (g.dew < p.price) return ShopResult.NOT_ENOUGH_DEW
      g = g.copy(dew = g.dew - p.price, ownedPlanters = g.ownedPlanters + (deck to g.ownedPlanters[deck].orEmpty() + p.ordinal))
    }
    updateGrove(g.copy(planters = g.planters + (deck to p.ordinal)))
    return ShopResult.OK
  }

  /** Plants a harvested seed: the deck grows into a rare species. */
  fun plantRareSeed(s: Grove.Species, deck: String): Boolean {
    if (!s.isRare || grove.seeds <= 0) return false
    updateGrove(grove.copy(seeds = grove.seeds - 1, speciesOverrides = grove.speciesOverrides + (deck to s.ordinal)))
    return true
  }

  fun buyDecoration(d: Grove.Decoration): ShopResult {
    if (d.id in grove.ownedDecorations) return ShopResult.ALREADY_ACTIVE
    if (grove.dew < d.price) return ShopResult.NOT_ENOUGH_DEW
    updateGrove(grove.copy(dew = grove.dew - d.price, ownedDecorations = grove.ownedDecorations + d.id, shownDecorations = grove.shownDecorations + d.id))
    return ShopResult.OK
  }

  fun toggleDecoration(d: Grove.Decoration) {
    if (d.id !in grove.ownedDecorations) return
    updateGrove(grove.copy(shownDecorations = if (d.id in grove.shownDecorations) grove.shownDecorations - d.id else grove.shownDecorations + d.id))
  }

  // Everything

  fun deleteEverything() {
    fun empty() = db.strictly { db.transaction { for (t in listOf("card", "deck", "folder", "document", "track", "confusion", "reflection", "record")) db.exec("DELETE FROM $t") } }
    fun clear() { for (f in listOf(files.library, files.audio, files.images)) f.deleteRecursively() }
    db.forgetWaiting()
    // Even deleting needs a little space; without any, the files make room first
    try { empty() } catch (_: Exception) { clear(); empty() }
    clear()
    prefs.clear()
    reload()
    onChange()
  }

  companion object {
    /** Longer than any card; a row of more than 2 MB could never be read again on Android. */
    const val MAX_TEXT = 300_000
    /** From this interval (days) on a card sits, and its misses are forgotten. */
    const val SETTLED = 21.0
    /** Misses from which on pausing is suggested, and again every three more. */
    const val SLIPPING = 6
    fun capped(s: String) = if (s.length <= MAX_TEXT) s else s.take(MAX_TEXT).let { if (it.last().isHighSurrogate()) it.dropLast(1) else it }

    /** Order by UTF-8 bytes, the same on every platform. */
    fun utf8Less(a: String, b: String) = compareUtf8(a, b) < 0
    fun compareUtf8(a: String, b: String): Int {
      val x = a.toByteArray(); val y = b.toByteArray()
      for (i in 0 until min(x.size, y.size)) { val d = (x[i].toInt() and 0xFF) - (y[i].toInt() and 0xFF); if (d != 0) return d }
      return x.size - y.size
    }
  }
}
