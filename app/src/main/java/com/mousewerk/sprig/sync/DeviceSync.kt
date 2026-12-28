package com.mousewerk.sprig.sync

import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.max

/**
 * The data and rules of the direct sync between two devices, as the iOS
 * app's docs/SYNC_PROTOCOL.md describes them. Everything here is pure; the
 * shared fixtures check both apps.
 */
object DeviceSync {
  const val VERSION = 1
  const val CHUNK = 4 * 1024 * 1024

  @Serializable data class Device(val id: String, val name: String, val platform: String, val app: String)
  @Serializable data class FileKey(val kind: String, val name: String)
  @Serializable data class Exchange(val protocol: Int, val device: Device, val baseId: String? = null, val snapshot: Snapshot)
  @Serializable data class Merged(val protocol: Int, val device: Device, val syncId: String, val result: Snapshot, val wanted: List<FileKey>)
  /**
   * What the host remembers as shared with a guest running [app]. Apps before
   * 3.3 drop `paused` and `tags`, so those aren't shared yet: remembered, they
   * would look taken away once the guest is updated.
   */
  fun shared(result: Snapshot, app: String): Snapshot {
    val (major, minor) = app.split('.').map { it.toIntOrNull() ?: 0 }.let { (it.getOrNull(0) ?: 0) to (it.getOrNull(1) ?: 0) }
    if (major > 3 || major == 3 && minor >= 4) return result
    // Covers came with 3.4. A card's source isn't left out: that it is missing never says it was taken off
    val uncovered = result.copy(documents = result.documents.map { it.copy(covers = null) }, plans = null)
    return if (major == 3 && minor >= 3) uncovered else uncovered.copy(cards = result.cards.map { it.copy(paused = null, tags = null) })
  }
  /** What a device remembers of its last sync with another one. */
  @Serializable data class Base(val syncId: String, val result: Snapshot, /** On the host: what the guest sent, and the baseId it sent it with. */ val guest: Snapshot? = null, val from: String? = null) {
    /**
     * The state both sides share when the guest comes with [baseId]. If it
     * never got the last result, that is what it sent last time: the host has
     * all of it already, so only what came later counts.
     */
    fun common(baseId: String?): Snapshot? = if (baseId == syncId) result else if (from == baseId) guest else null
  }
  @Serializable data class Get(val kind: String, val name: String, val offset: Long)
  @Serializable data class Put(val kind: String, val name: String, val offset: Long, val total: Long, val sha256: String, val modifiedAt: @Contextual Instant)

  @Serializable data class SDeck(val id: String, val name: String, val icon: String, val createdAt: @Contextual Instant, val direction: String = "normal", val examDate: String? = null, val notes: String = "", val folderID: String? = null)
  @Serializable data class SCard(val uid: String, val deckID: String, val index: Int, val question: String, val answer: String, val srs: SrsState? = null, val learned: Boolean = false, val unsure: Boolean = false,
    /** Missing from apps that don't know them, which is not the same as "no". */
    val paused: Boolean? = null, val tags: List<String>? = null,
    /** Since 3.4. Also missing where a card never came from a PDF; a place that was taken off has an empty `doc`. */
    val source: PagePlace? = null) {
    /** Equal, where a missing value equals any. */
    fun same(o: SCard) = copy(paused = paused ?: o.paused, tags = tags ?: o.tags, source = source ?: o.source) == o.copy(paused = o.paused ?: paused, tags = o.tags ?: tags, source = o.source ?: source)
  }
  @Serializable data class SFolder(val id: String, val name: String, val kind: String, val parentID: String? = null, val createdAt: @Contextual Instant)
  @Serializable data class SDocument(val id: String, val name: String, val fileName: String, val folderID: String? = null, val createdAt: @Contextual Instant, val page: Int = 0, val totalPages: Int = 0,
    val lastReadAt: @Contextual Instant? = null, val bookmarks: List<Int> = emptyList(), /** Since 3.4, missing from apps that don't know them. */ val covers: List<PageCover>? = null) {
    fun same(o: SDocument) = copy(covers = covers ?: o.covers) == o.copy(covers = o.covers ?: covers)
  }
  @Serializable data class STrack(val id: String, val name: String, val fileName: String, val folderID: String? = null, val createdAt: @Contextual Instant, val duration: Double = 0.0, val position: Double = 0.0)
  @Serializable data class SConfusion(val deckID: String, val uidA: String, val uidB: String, val count: Int)
  @Serializable data class SReflection(val deckID: String, val deckName: String, val note: String, val cardsReviewed: Int, val accuracy: Int, val createdAt: @Contextual Instant)
  @Serializable data class SFile(val kind: String, val name: String, val size: Long, val sha256: String, val modifiedAt: @Contextual Instant) { val key get() = FileKey(kind, name) }

  @Serializable
  data class Snapshot(
    val decks: List<SDeck> = emptyList(), val cards: List<SCard> = emptyList(), val folders: List<SFolder> = emptyList(), val documents: List<SDocument> = emptyList(), val tracks: List<STrack> = emptyList(),
    val confusions: List<SConfusion> = emptyList(), val reflections: List<SReflection> = emptyList(), val stats: UserStats = UserStats(), val grove: GroveEconomy = GroveEconomy(lastCollectedAt = DISTANT_PAST), val files: List<SFile> = emptyList(),
    /** Study plans (3.4). Missing from apps that don't know them, which never means "none". */
    val plans: List<ExamSchedule>? = null,
  )

  // Merging

  /** [base] is the result of the last sync of these two devices, or null. */
  fun merge(base: Snapshot?, host: Snapshot, guest: Snapshot): Snapshot {
    /** One value both sides have: the changed side wins, [rule] settles a conflict. */
    fun <B, V> pick(b: B?, of: (B) -> V, h: V, g: V, rule: (V, V) -> V = { a, _ -> a }): V {
      if (h == g) return h
      if (b != null) { val old = of(b); if (g == old) return h; if (h == old) return g }
      return rule(h, g)
    }
    fun <T, K> records(b: List<T>, h: List<T>, g: List<T>, key: (T) -> K, ignoreBase: Boolean = false, same: (T, T) -> Boolean = { a, c -> a == c }, both: (T?, T, T) -> T): List<T> {
      fun index(rows: List<T>): Map<K, T> { val m = LinkedHashMap<K, T>(); for (r in rows) m.putIfAbsent(key(r), r); return m }
      val old = index(b); val mine = index(h); val theirs = index(g)
      return (mine.keys + theirs.keys).mapNotNull { k ->
        val a = mine[k]; val c = theirs[k]
        if (a != null && c != null) both(old[k], a, c)
        // Unchanged here and gone there: it was deleted there
        else (a ?: c)!!.takeIf { ignoreBase || old[k]?.let { o -> same(o, it) } != true }
      }
    }
    fun <T> old(f: (Snapshot) -> List<T>) = base?.let(f).orEmpty()

    val decks = records(old { it.decks }, host.decks, guest.decks, { it.id }) { b, h, g ->
      SDeck(h.id, pick(b, { it.name }, h.name, g.name), pick(b, { it.icon }, h.icon, g.icon), pick(b, { it.createdAt }, h.createdAt, g.createdAt), pick(b, { it.direction }, h.direction, g.direction),
        pick(b, { it.examDate }, h.examDate, g.examDate), pick(b, { it.notes }, h.notes, g.notes), pick(b, { it.folderID }, h.folderID, g.folderID))
    }
    /** A value one side may not know: then the other's counts. */
    fun <V : Any> known(b: V?, h: V?, g: V?, rule: (V, V) -> V): V? = when {
      h == null -> g
      g == null || h == g -> h
      b != null && g == b -> h
      b != null && h == b -> g
      else -> rule(h, g)
    }
    fun progress(c: SCard) = Triple(c.srs, c.learned, c.unsure)
    val exams = decks.associate { it.id to it.examDate }
    val cards = records(old { it.cards }, host.cards, guest.cards, { it.uid }, same = SCard::same) { b, h, g ->
      val p = pick(b, ::progress, progress(h), progress(g)) { a, c -> if (studiedLater(c.first, a.first, exams[h.deckID])) c else a }
      SCard(h.uid, pick(b, { it.deckID }, h.deckID, g.deckID), pick(b, { it.index }, h.index, g.index), pick(b, { it.question }, h.question, g.question), pick(b, { it.answer }, h.answer, g.answer), p.first, p.second, p.third,
        known(b?.paused, h.paused, g.paused) { a, c -> a || c }, known(b?.tags, h.tags, g.tags) { a, c -> Tags.normalize(a + c) }, known(b?.source, h.source, g.source) { a, _ -> a })
    }
    val folders = records(old { it.folders }, host.folders, guest.folders, { it.id }) { b, h, g ->
      SFolder(h.id, pick(b, { it.name }, h.name, g.name), pick(b, { it.kind }, h.kind, g.kind), pick(b, { it.parentID }, h.parentID, g.parentID), pick(b, { it.createdAt }, h.createdAt, g.createdAt))
    }
    val documents = records(old { it.documents }, host.documents, guest.documents, { it.id }, same = SDocument::same) { b, h, g ->
      val spot = pick(b, { it.page to it.lastReadAt }, h.page to h.lastReadAt, g.page to g.lastReadAt) { a, c -> if ((c.second ?: Instant.MIN) > (a.second ?: Instant.MIN)) c else a }
      SDocument(h.id, pick(b, { it.name }, h.name, g.name), pick(b, { it.fileName }, h.fileName, g.fileName), pick(b, { it.folderID }, h.folderID, g.folderID), pick(b, { it.createdAt }, h.createdAt, g.createdAt), spot.first,
        pick(b, { it.totalPages }, h.totalPages, g.totalPages, ::max), spot.second, pick(b, { it.bookmarks }, h.bookmarks, g.bookmarks) { a, c -> (a + c).distinct().sorted() }, known(b?.covers, h.covers, g.covers) { a, c -> PageCover.sorted(a + c) })
    }
    val tracks = records(old { it.tracks }, host.tracks, guest.tracks, { it.id }) { b, h, g ->
      STrack(h.id, pick(b, { it.name }, h.name, g.name), pick(b, { it.fileName }, h.fileName, g.fileName), pick(b, { it.folderID }, h.folderID, g.folderID), pick(b, { it.createdAt }, h.createdAt, g.createdAt),
        pick(b, { it.duration }, h.duration, g.duration), pick(b, { it.position }, h.position, g.position))
    }
    val confusions = records(old { it.confusions }, host.confusions, guest.confusions, { Triple(it.deckID, it.uidA, it.uidB) }) { b, h, g -> h.copy(count = pick(b, { it.count }, h.count, g.count, ::max)) }
    val reflections = records(old { it.reflections }, host.reflections, guest.reflections, { it.deckID to it.createdAt.epochSecond }) { b, h, g ->
      SReflection(h.deckID, pick(b, { it.deckName }, h.deckName, g.deckName), pick(b, { it.note }, h.note, g.note), pick(b, { it.cardsReviewed }, h.cardsReviewed, g.cardsReviewed), pick(b, { it.accuracy }, h.accuracy, g.accuracy),
        pick(b, { it.createdAt }, h.createdAt, g.createdAt))
    }
    // Without the base: a file that never arrived must not count as deleted
    val files = records(emptyList(), host.files, guest.files, { it.key }, ignoreBase = true) { _, h, g -> if (h.sha256 != g.sha256 && g.modifiedAt > h.modifiedAt) g else h }
    return tidy(Snapshot(decks, cards, folders, documents, tracks, confusions, reflections, stats(base?.stats, host.stats, guest.stats), grove(base?.grove, host.grove, guest.grove), files, plans(base?.plans, host.plans, guest.plans)))
  }

  private fun plans(base: List<ExamSchedule>?, host: List<ExamSchedule>?, guest: List<ExamSchedule>?): List<ExamSchedule>? {
    if (host == null || guest == null) return host ?: guest
    val b = base.orEmpty().associateBy { it.id }; val h = host.associateBy { it.id }; val g = guest.associateBy { it.id }
    return (host + guest).distinctBy { it.id }.mapNotNull { p ->
      val x = h[p.id]; val y = g[p.id]; val old = b[p.id]
      when {
        x == null || y == null -> p.takeIf { it != old }
        x == y || y == old -> x
        x == old -> y
        else -> ExamSchedule.further(x, y)
      }
    }
  }

  /** The time an exam (a day, taken as UTC) can pull reviews into: up to five days before it, a day more for the time zones. */
  private fun examWindow(day: String?): ClosedOpen? {
    val e = runCatching { java.time.LocalDate.parse(day).atStartOfDay(java.time.ZoneOffset.UTC).toInstant() }.getOrNull() ?: return null
    return ClosedOpen(e.minusSeconds(6 * 86_400), e.plusSeconds(86_400))
  }
  private class ClosedOpen(val from: Instant, val to: Instant) { operator fun contains(t: Instant) = t >= from && t < to }

  private fun studiedLater(a: SrsState?, b: SrsState?, exam: String?): Boolean {
    if (a == null) return false
    if (b == null) return true
    // Before an exam the due date no longer tells when the card was studied
    if (a.repetition != b.repetition && a.repetition > 0 && b.repetition > 0) examWindow(exam)?.let { if (a.nextReview in it || b.nextReview in it) return a.repetition > b.repetition }
    // In milliseconds as a double, so fractions of a day count the same on both platforms
    fun review(s: SrsState) = s.nextReview.toEpochMilli() - s.interval * 86_400_000.0
    return if (review(a) != review(b)) review(a) > review(b) else a.repetition > b.repetition
  }

  /** Rule 3: nothing points at something that is gone, and each deck's cards count 0, 1, 2… */
  private fun tidy(s: Snapshot): Snapshot {
    val folders = s.folders.map { it.id }.toSet()
    val decks = s.decks.map { it.id }.toSet()
    fun known(id: String?) = id?.takeIf { it in folders }
    val cards = s.cards.filter { it.deckID in decks }.groupBy { it.deckID }.values.flatMap { own ->
      own.sortedWith(compareBy<SCard> { it.index }.then { a, b -> Store.compareUtf8(a.uid, b.uid) }).mapIndexed { i, c -> c.copy(index = i) }
    }
    val uids = cards.map { it.uid }.toSet()
    val used = HashSet<FileKey>()
    for (c in cards) if ("cardimg/" in c.question || "cardimg/" in c.answer) CardText.imageFiles(c.question + "\n" + c.answer).forEach { used += FileKey("images", it) }
    s.documents.forEach { used += FileKey("library", it.fileName) }
    s.tracks.forEach { used += FileKey("audio", it.fileName) }
    return s.copy(folders = s.folders.map { it.copy(parentID = known(it.parentID)) }, decks = s.decks.map { it.copy(folderID = known(it.folderID)) }, documents = s.documents.map { it.copy(folderID = known(it.folderID)) },
      tracks = s.tracks.map { it.copy(folderID = known(it.folderID)) }, cards = cards, confusions = s.confusions.filter { it.deckID in decks && it.uidA in uids && it.uidB in uids }, files = s.files.filter { it.key in used })
  }

  fun stats(base: UserStats?, h: UserStats, g: UserStats): UserStats {
    fun n(of: (UserStats) -> Int): Int = maxOf(of(h), of(g), if (base == null) 0 else of(h) + of(g) - of(base))
    val later = if (g.lastStudyDate > h.lastStudyDate) g else h
    val streak = if (g.lastStudyDate == h.lastStudyDate) max(h.currentStreak, g.currentStreak) else later.currentStreak
    return UserStats(
      totalCardsReviewed = n { it.totalCardsReviewed }, totalStudyTime = n { it.totalStudyTime }, lastStudyDate = later.lastStudyDate, currentStreak = streak,
      longestStreak = maxOf(h.longestStreak, g.longestStreak, streak), achievements = (h.achievements + g.achievements).distinct().sortedWith(Store::compareUtf8),
      dailyReviews = (h.dailyReviews.keys + g.dailyReviews.keys).associateWith { day -> n { it.dailyReviews[day] ?: 0 } },
      totalXp = n { it.totalXp }, streakFreezes = max(h.streakFreezes, g.streakFreezes), focusSessions = n { it.focusSessions }, quizzesCompleted = n { it.quizzesCompleted }, perfectSessions = n { it.perfectSessions },
      earlySessions = n { it.earlySessions }, lateSessions = n { it.lateSessions }, questsClaimed = n { it.questsClaimed }, harvests = n { it.harvests }, sunshineBought = n { it.sunshineBought }, freezesUsed = n { it.freezesUsed },
      decksCreated = n { it.decksCreated }, cardsAdded = n { it.cardsAdded }, highlights = n { it.highlights }, readAlouds = n { it.readAlouds }, typedCorrect = n { it.typedCorrect },
    )
  }

  fun grove(base: GroveEconomy?, h: GroveEconomy, g: GroveEconomy): GroveEconomy {
    fun <T> join(a: List<T>, b: List<T>) = a + b.filter { it !in a }
    fun larger(b: Int?, x: Int, y: Int) = if (b == null) max(x, y) else max(0, x + y - b)
    return GroveEconomy(
      dew = larger(base?.dew, h.dew, g.dew), seeds = larger(base?.seeds, h.seeds, g.seeds),
      lastCollectedAt = maxOf(h.lastCollectedAt, g.lastCollectedAt), collectedDay = maxOf(h.collectedDay, g.collectedDay), boostUntil = maxOf(h.boostUntil, g.boostUntil),
      burstDate = maxOf(h.burstDate, g.burstDate), burstDewToday = if (h.burstDate == g.burstDate) max(h.burstDewToday, g.burstDewToday) else if (g.burstDate > h.burstDate) g.burstDewToday else h.burstDewToday,
      harvests = (h.harvests.keys + g.harvests.keys).associateWith { maxOf(h.harvests[it] ?: Instant.MIN, g.harvests[it] ?: Instant.MIN) },
      lastStages = g.lastStages + h.lastStages, planters = g.planters + h.planters, speciesOverrides = g.speciesOverrides + h.speciesOverrides,
      questDay = maxOf(h.questDay, g.questDay), questsClaimed = if (h.questDay == g.questDay) join(h.questsClaimed, g.questsClaimed) else if (g.questDay > h.questDay) g.questsClaimed else h.questsClaimed,
      ownedPlanters = (h.ownedPlanters.keys + g.ownedPlanters.keys).associateWith { join(h.ownedPlanters[it].orEmpty(), g.ownedPlanters[it].orEmpty()) },
      ownedDecorations = join(h.ownedDecorations, g.ownedDecorations),
      shownDecorations = when {
        base != null && g.shownDecorations == base.shownDecorations -> h.shownDecorations
        base != null && h.shownDecorations == base.shownDecorations -> g.shownDecorations
        else -> join(h.shownDecorations, g.shownDecorations)
      },
    )
  }

  /** A restored backup adds purchases; the day-bound fields stay as they are on this device. */
  fun restoredGrove(mine: GroveEconomy, theirs: GroveEconomy): GroveEconomy = grove(null, mine, theirs).copy(lastCollectedAt = mine.lastCollectedAt, collectedDay = mine.collectedDay,
    burstDate = mine.burstDate, burstDewToday = mine.burstDewToday, questDay = mine.questDay, questsClaimed = mine.questsClaimed)

  // Pairing and sealing

  data class Invitation(val host: String, val port: Int, val key: ByteArray, val device: String, val name: String) {
    val text: String get() = "sprig-sync://v1?h=$host&p=$port&k=${Base64.getUrlEncoder().withoutPadding().encodeToString(key)}&d=$device&n=${URLEncoder.encode(name, "UTF-8").replace("+", "%20")}"

    companion object {
      private val uuid = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

      fun parse(text: String): Invitation? {
        val t = text.trim()
        val prefix = listOf("sprig-sync://v1?", "sprig-sync://v1/?").firstOrNull { t.startsWith(it) } ?: return null
        val items = t.removePrefix(prefix).split('&').mapNotNull { p ->
          val at = p.indexOf('=')
          // A plus is a plus here, not a space
          if (at < 0) null else p.take(at) to runCatching { URLDecoder.decode(p.substring(at + 1).replace("+", "%2B"), "UTF-8") }.getOrDefault("")
        }.toMap()
        val host = items["h"]?.takeIf(::isLocal) ?: return null
        val port = items["p"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        val key = runCatching { Base64.getUrlDecoder().decode(items["k"].orEmpty().trimEnd('=')) }.getOrNull()?.takeIf { it.size == 32 } ?: return null
        // A code that was only copied in part would sync as if with a new device
        val device = items["d"].orEmpty().lowercase().takeIf { uuid.matches(it) } ?: return null
        return Invitation(host, port, key, device, items["n"].orEmpty())
      }

      /** Only addresses inside a home network: a code can't send data to the internet. */
      fun isLocal(host: String): Boolean {
        val p = host.split('.').map { s -> s.takeIf { it.length in 1..3 && it.all { c -> c in '0'..'9' } }?.toInt()?.takeIf { it <= 255 } ?: return false }
        return p.size == 4 && (p[0] == 10 || p[0] == 127 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31) || (p[0] == 169 && p[1] == 254))
      }
    }

    override fun equals(other: Any?) = other is Invitation && other.text == text
    override fun hashCode() = text.hashCode()
  }

  private val random = SecureRandom()
  fun newKey() = ByteArray(32).also(random::nextBytes)

  fun context(request: Boolean, path: String, id: String) = "sprig1|${if (request) "req" else "res"}|$path|$id".toByteArray()

  fun seal(data: ByteArray, key: ByteArray, request: Boolean, path: String, id: String, nonce: ByteArray = ByteArray(12).also(random::nextBytes)): ByteArray =
    nonce + cipher(Cipher.ENCRYPT_MODE, key, nonce, context(request, path, id)).doFinal(data)

  /** Throws when the data was not sealed with this key for this request. */
  fun unseal(data: ByteArray, key: ByteArray, request: Boolean, path: String, id: String): ByteArray {
    if (data.size < 28) throw IOException("Too short")
    return cipher(Cipher.DECRYPT_MODE, key, data.copyOf(12), context(request, path, id)).doFinal(data, 12, data.size - 12)
  }

  private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray, aad: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
    init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
    updateAAD(aad)
  }

  // Files

  fun sha256(file: File): String = FileStore.sha256(file)

  private fun FileStore.location(k: FileKey): File? = folder(k.kind)?.takeIf { FileStore.isPlainName(k.name) }?.let { File(it, k.name) }

  /** The files that exist, with their checksums. */
  fun describe(store: FileStore, keys: Collection<FileKey>, sha: (File) -> String = ::sha256): List<SFile> = keys.distinct().mapNotNull { k ->
    val f = store.location(k)?.takeIf { it.isFile } ?: return@mapNotNull null
    SFile(k.kind, k.name, f.length(), sha(f), Instant.ofEpochMilli(f.lastModified()))
  }

  fun read(store: FileStore, k: FileKey, offset: Long): ByteArray = RandomAccessFile(store.location(k) ?: throw IOException("Bad name"), "r").use { f ->
    if (offset < 0 || offset > f.length()) throw IOException("Bad offset")
    f.seek(offset)
    ByteArray(minOf(CHUNK.toLong(), f.length() - offset).toInt()).also(f::readFully)
  }

  /** Adds a part of a file; the last one checks it and puts it in place, or lets [place] do it. */
  fun write(store: FileStore, part: ByteArray, from: Int, file: SFile, offset: Long, place: ((File, File) -> Unit)? = null) {
    val target = store.location(file.key) ?: throw IOException("Bad name")
    val length = part.size - from
    if (offset < 0 || offset + length > file.size) throw IOException("Too much")
    target.parentFile?.mkdirs()
    val temp = File(target.parentFile, ".sync-${file.sha256.filter { it.isLetterOrDigit() }.take(16)}")
    if (offset == 0L) temp.delete()
    RandomAccessFile(temp, "rw").use { f ->
      if (f.length() != offset) throw IOException("Out of order")
      f.seek(offset)
      f.write(part, from, length)
    }
    if (offset + length < file.size) return
    try {
      if (sha256(temp) != file.sha256) throw IOException("Checksum")
      temp.setLastModified(file.modifiedAt.toEpochMilli())
      if (place != null) place(temp, target) else if (!temp.renameTo(target)) throw IOException("Could not move into place")
    } finally { temp.delete() }
  }

  data class Summary(val added: Int = 0, val changed: Int = 0, val removed: Int = 0, val files: Int = 0) {
    val isEmpty get() = added + changed + removed + files == 0

    companion object {
      /** What [new] changes on a device that held [old]. */
      fun of(old: Snapshot, new: Snapshot, files: Int = 0): Summary {
        var added = 0; var changed = 0; var removed = 0
        fun <T> compare(a: List<T>, b: List<T>, same: (T, T) -> Boolean = { x, y -> x == y }, key: (T) -> String) {
          val before = a.associateBy(key)
          for (row in b) { val o = before[key(row)]; if (o == null) added++ else if (!same(o, row)) changed++ }
          removed += before.size - b.count { key(it) in before }
        }
        compare(old.decks, new.decks) { it.id }
        // A new place in the deck is no change worth telling
        compare(old.cards.map { it.copy(index = 0) }, new.cards.map { it.copy(index = 0) }, SCard::same) { it.uid }
        compare(old.documents, new.documents) { it.id }
        compare(old.tracks, new.tracks) { it.id }
        return Summary(added, changed, removed, files)
      }
    }
  }
}

/** The store as a sync snapshot. */
fun Store.deviceSnapshot(): DeviceSync.Snapshot = deviceRows().let { (rows, keys) -> rows.copy(files = DeviceSync.describe(files, keys)) }

/** The rows alone, and the files they need. Hashing those takes long with a large library and doesn't belong on the main thread. */
fun Store.deviceRows(): Pair<DeviceSync.Snapshot, Set<DeviceSync.FileKey>> {
  val keys = LinkedHashSet<DeviceSync.FileKey>()
  val cards = allCards().map { c ->
    if ("cardimg/" in c.question || "cardimg/" in c.answer) c.imageFiles().forEach { keys += DeviceSync.FileKey("images", it) }
    DeviceSync.SCard(c.uid, c.deckId, c.index, c.question, c.answer, c.srs, c.learned, c.unsure, c.paused, c.tags, c.place)
  }
  documents.forEach { keys += DeviceSync.FileKey("library", it.fileName) }
  tracks.forEach { keys += DeviceSync.FileKey("audio", it.fileName) }
  return DeviceSync.Snapshot(
    decks.map { DeviceSync.SDeck(it.id, it.name, it.icon, it.createdAt, it.direction.raw, it.examDate, it.notes, it.folderId) }, cards,
    folders.map { DeviceSync.SFolder(it.id, it.name, it.kind.raw, it.parentId, it.createdAt) },
    documents.map { DeviceSync.SDocument(it.id, it.name, it.fileName, it.folderId, it.createdAt, it.page, it.totalPages, it.lastReadAt, it.bookmarks, it.covers) },
    tracks.map { DeviceSync.STrack(it.id, it.name, it.fileName, it.folderId, it.createdAt, it.duration, it.position) },
    confusions().map { DeviceSync.SConfusion(it.deckId, it.uidA, it.uidB, it.count) },
    reflections().map { DeviceSync.SReflection(it.deckId, it.deckName, it.note, it.cardsReviewed, it.accuracy, it.createdAt) },
    stats, grove, emptyList(), plans,
  ) to keys
}

/**
 * Brings the store from [old] (what it held when the sync began) to [new].
 * Only what differs is touched, and only what was in [old] can be deleted:
 * anything added, studied or read meanwhile stays.
 */
fun Store.applySync(new: DeviceSync.Snapshot, old: DeviceSync.Snapshot) {
  fun <T, K> gone(a: List<T>, b: List<T>, key: (T) -> K): List<T> { val keep = b.map(key).toSet(); return a.filter { key(it) !in keep } }
  fun <T> changed(a: List<T>, b: List<T>): List<T> { val same = a.toSet(); return b.filter { it !in same } }
  val images = HashSet<String>()
  val dead = ArrayList<File>()
  db.strictly { db.transaction {
    gone(old.folders, new.folders) { it.id }.forEach { db.exec("DELETE FROM folder WHERE id=?", it.id) }
    changed(old.folders, new.folders).forEach { db.exec("INSERT OR REPLACE INTO folder(id, name, kind, parent_id, created_at) VALUES(?,?,?,?,?)", it.id, it.name, it.kind, it.parentID, it.createdAt.toEpochMilli()) }

    gone(old.decks, new.decks) { it.id }.forEach { d -> for (t in listOf("card" to "deck_id", "confusion" to "deck_id", "deck" to "id")) db.exec("DELETE FROM ${t.first} WHERE ${t.second}=?", d.id) }
    changed(old.decks, new.decks).forEach { insertDeck(Deck(it.id, it.name, DeckIcon.symbol(it.icon), it.createdAt, StudyDirection.of(it.direction), it.examDate, it.notes, it.folderID)) }

    val goneCards = gone(old.cards, new.cards) { it.uid }
    goneCards.forEach { db.exec("DELETE FROM card WHERE uid=?", it.uid) }
    val before = old.cards.associateBy { it.uid }
    for (c in new.cards) {
      val was = before[c.uid]
      if (was != null && was.same(c) && (c.source == null || was.source == c.source)) continue
      val here = card(c.uid)
      // Graded while the sync ran: that grade is the newer one
      val now = here?.takeIf { was != null && (it.srs != was.srs || it.learned != was.learned || it.unsure != was.unsure) }
      // Paused or tagged meanwhile stays too, and what the other device doesn't know stays as it is
      val paused = if (here != null && (c.paused == null || was?.paused != null && here.paused != was.paused)) here.paused else c.paused ?: false
      val tags = if (here != null && (c.tags == null || was?.tags != null && here.tags != was.tags)) here.tags else c.tags.orEmpty()
      insertCard(Card(c.uid, c.deckID, c.index, c.question, c.answer, if (now != null) now.srs else c.srs, now?.learned ?: c.learned, now?.unsure ?: c.unsure, paused, Tags.normalize(tags), c.source ?: here?.place))
      before[c.uid]?.let { images += CardText.imageFiles(it.question + "\n" + it.answer) }
    }
    goneCards.forEach { images += CardText.imageFiles(it.question + "\n" + it.answer) }

    gone(old.confusions, new.confusions) { Triple(it.deckID, it.uidA, it.uidB) }.forEach { db.exec("DELETE FROM confusion WHERE deck_id=? AND uid_a=? AND uid_b=?", it.deckID, it.uidA, it.uidB) }
    changed(old.confusions, new.confusions).forEach { insertConfusion(Confusion(it.deckID, it.uidA, it.uidB, it.count)) }

    fun delete(r: DeviceSync.SReflection) = db.exec("DELETE FROM reflection WHERE deck_id=? AND created_at/1000=?", r.deckID, r.createdAt.epochSecond)
    gone(old.reflections, new.reflections) { it.deckID to it.createdAt.epochSecond }.forEach(::delete)
    changed(old.reflections, new.reflections).forEach { delete(it); insertReflection(Reflection(it.deckID, it.deckName, it.note, it.cardsReviewed, it.accuracy, it.createdAt)) }

    gone(old.documents, new.documents) { it.id }.forEach { db.exec("DELETE FROM document WHERE id=?", it.id); dead += files.ofDocument(it.fileName) }
    val documentsBefore = old.documents.associateBy { it.id }
    changed(old.documents, new.documents).filter { FileStore.isPlainName(it.fileName) }.forEach {
      // Read on while the sync ran: the place and the bookmarks stay
      val was = documentsBefore[it.id]; val now = if (was == null) null else document(it.id)
      val read = now?.takeIf { n -> n.lastReadAt != was?.lastReadAt || n.page != was?.page }
      save(Document(it.id, it.name, it.fileName, it.folderID, it.createdAt, read?.page ?: it.page, it.totalPages, if (read != null) read.lastReadAt else it.lastReadAt, now?.bookmarks?.takeIf { b -> b != was?.bookmarks } ?: it.bookmarks,
        now?.covers?.takeIf { c -> it.covers == null || was != null && c != was.covers } ?: it.covers.orEmpty()))
    }
    gone(old.tracks, new.tracks) { it.id }.forEach { db.exec("DELETE FROM track WHERE id=?", it.id); dead += File(files.audio, it.fileName) }
    changed(old.tracks, new.tracks).filter { FileStore.isPlainName(it.fileName) }.forEach { save(Track(it.id, it.name, it.fileName, it.folderID, it.createdAt, it.duration, it.position)) }

    new.plans?.let { list ->
      val before = old.plans.orEmpty().associateBy { it.id }; val here = plans.associateBy { it.id }
      // Read on, changed or made while the sync ran: that stays
      keepPlans(list.mapNotNull { p -> val was = before[p.id]; val now = here[p.id]; if (was == null) p else if (now == null) null else if (now != was) now else p } +
        plans.filter { p -> p.id !in before && list.none { it.id == p.id } })
    }

    // Unlocked while the sync ran: kept, as the counters only ever grow
    updateStats(if (stats == old.stats) new.stats else DeviceSync.stats(old.stats, new.stats, stats))
    updateGrove(if (grove == old.grove) new.grove else DeviceSync.grove(old.grove, new.grove, grove))
  } }
  dead.filter { FileStore.isPlainName(it.name) }.forEach { it.delete() }
  reload()
  dropImages(images.toList())
  onChange()
}

/** What this device remembers between syncs: its own id, the last results per other device, and the copy taken before the last sync. */
class SyncMemory(private val root: File) {
  private var id: String? = null
  val deviceId: String get() = id ?: run {
    val file = File(root, "device-id")
    runCatching { UUID.fromString(file.readText().trim()).toString() }.getOrElse { UUID.randomUUID().toString().also { new -> write(file, new) } }.also { id = it }
  }

  /**
   * Forgets every past sync and this device's id when the database isn't the
   * one they were made with (everything was deleted, or the file was damaged).
   * Otherwise the next sync would read "was there, now missing" as deletions.
   */
  fun belongTo(installation: String) {
    val file = File(root, "installation")
    if (runCatching { file.readText() }.getOrNull() == installation) return
    root.listFiles()?.forEach { it.delete() }
    id = null
    write(file, installation)
  }

  private fun file(peer: String) = runCatching { File(root, "base-${UUID.fromString(peer)}.json") }.getOrNull()

  fun base(peer: String): DeviceSync.Base? = file(peer)?.let { f -> runCatching { SprigJson.standard.decodeFromString(DeviceSync.Base.serializer(), f.readText()) }.getOrNull() }
  fun remember(base: DeviceSync.Base, peer: String) { track(peer); file(peer)?.let { write(it, SprigJson.standard.encodeToString(DeviceSync.Base.serializer(), base)) } }

  /** The devices this one has synced with. */
  fun peers(): List<String> = root.list().orEmpty().filter { it.startsWith("base-") && it.endsWith(".json") }.map { it.removePrefix("base-").removeSuffix(".json") }

  /** Whether [shared] knows everything about the PDFs both devices have; not so after an update from 3.1.1 or older. */
  fun tracks(peer: String) = tracksFile(peer)?.isFile == true
  fun track(peer: String) { if (!tracks(peer)) tracksFile(peer)?.let { write(it, "1") } }
  /** Devices write their id in small or in capital letters; here it always counts the same. */
  private fun tracksFile(peer: String) = runCatching { File(root, "tracks-${UUID.fromString(peer)}") }.getOrNull()

  /** A PDF as both devices had it last, and the marks in it. Only noted once both really hold the file. */
  @Serializable class Shared(val name: String, val sha256: String, val size: Long, val marks: Map<Int, List<Stroke>>)

  private fun marksFile(peer: String, name: String) = runCatching { File(root, "marks-${UUID.fromString(peer)}-${UUID.nameUUIDFromBytes(name.toByteArray())}.json") }.getOrNull()
  fun shared(peer: String, name: String): Shared? = marksFile(peer, name)?.takeIf { it.isFile }?.let { f -> runCatching { SprigJson.standard.decodeFromString(Shared.serializer(), f.readText()) }.getOrNull() }
  fun share(peer: String, s: Shared) { marksFile(peer, s.name)?.let { write(it, SprigJson.standard.encodeToString(Shared.serializer(), s)) } }
  /** Forgets the PDFs that no longer exist. */
  fun keepShared(peer: String, names: Collection<String>) {
    val keep = names.mapNotNull { marksFile(peer, it)?.name }.toSet()
    root.listFiles()?.filter { it.name.startsWith("marks-${UUID.fromString(peer)}-") && it.name !in keep }?.forEach { it.delete() }
  }

  fun keepBefore(s: DeviceSync.Snapshot) = write(File(root, "before-sync.json"), SprigJson.standard.encodeToString(DeviceSync.Snapshot.serializer(), s))

  private fun write(file: File, text: String) = FileStore.write(file, text.byteInputStream())
}
