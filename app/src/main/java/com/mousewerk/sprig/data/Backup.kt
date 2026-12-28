@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.mousewerk.sprig.data

import com.mousewerk.sprig.domain.*
import com.mousewerk.sprig.sync.DeviceSync
import kotlinx.serialization.Contextual
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.Base64
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

/**
 * One JSON file with everything, the same format as the iOS app's version 3:
 * a backup made on one can be restored on the other. Restoring merges:
 * nothing already on the device is replaced.
 */
@Serializable
data class BackupFile(
  val app: String = APP, val version: Int = 3, val createdAt: @Contextual Instant = nowMs(),
  val decks: List<DeckData> = emptyList(), val folders: List<FolderData> = emptyList(), val documents: List<DocumentData> = emptyList(),
  val tracks: List<TrackData> = emptyList(), val reflections: List<ReflectionData> = emptyList(),
  val stats: UserStats? = null, val grove: GroveEconomy? = null, val prefs: Map<String, String> = emptyMap(),
  val files: Map<String, Map<String, @Serializable(Base64Bytes::class) Blob>> = emptyMap(), val skipped: List<String> = emptyList(),
  /** Added in 3.4. */ val plans: List<ExamSchedule>? = null,
) {
  @Serializable data class DeckData(val id: String, val name: String, val icon: String, val createdAt: @Contextual Instant, val direction: String = "normal",
    val examDate: String? = null, val notes: String = "", val folderID: String? = null, val learned: List<Int> = emptyList(), val unsure: List<Int> = emptyList(), val cards: List<CardData> = emptyList())
  @Serializable data class CardData(val index: Int, val question: String, val answer: String, val srs: SrsState? = null, val uid: String? = null, val paused: Boolean? = null, val tags: List<String>? = null,
    /** Added in 3.4. */ val source: PagePlace? = null)
  @Serializable data class FolderData(val id: String, val name: String, val kind: String, val parentID: String? = null, val createdAt: @Contextual Instant)
  @Serializable data class DocumentData(val id: String, val name: String, val fileName: String, val folderID: String? = null, val createdAt: @Contextual Instant,
    val page: Int = 0, val totalPages: Int = 0, val lastReadAt: @Contextual Instant? = null, val bookmarks: List<Int>? = null, val covers: List<PageCover>? = null)
  @Serializable data class TrackData(val id: String, val name: String, val fileName: String, val folderID: String? = null, val createdAt: @Contextual Instant, val duration: Double = 0.0, val position: Double = 0.0)
  @Serializable data class ReflectionData(val deckID: String, val deckName: String, val note: String, val cardsReviewed: Int, val accuracy: Int, val createdAt: @Contextual Instant)

  companion object {
    const val APP = "Sprig"
    const val MAX_FILE = 50L * 1024 * 1024
    const val MAX_TOTAL = 300L * 1024 * 1024
  }
}

data class RestoreResult(val decks: Int, val audio: Int, val documents: Int, /** Files of the backup that could not be written. */ val failed: List<String>,
  /** Names of what the backup itself holds only in part, as its files were left out. */ val missing: List<String> = emptyList(),
  /** Cards of decks that are still there, which the decks no longer have. */ val gone: List<MissingCard> = emptyList())

/** A card only the backup has. Nothing brings it back but the user. */
data class MissingCard(val deckId: String, val card: BackupFile.CardData, val learned: Boolean, val unsure: Boolean) {
  companion object {
    /** Those of a deck in the backup that the device lacks: neither the card itself, in whatever deck it is now, nor one with the same text in this deck. */
    fun of(d: BackupFile.DeckData, uids: Set<String>, texts: Set<Pair<String, String>>): List<MissingCard> {
      val learned = d.learned.toSet(); val unsure = d.unsure.toSet(); val seen = texts.toHashSet()
      return d.cards.filter { c -> if (c.uid != null && c.uid in uids) false else seen.add(c.question to c.answer) }
        .map { MissingCard(d.id, it, it.index in learned, it.index !in learned && it.index in unsure) }
    }
  }
}

/** Marks in PDFs lie next to them. Only backups of the Android app have this kind; the iOS app passes over it. */
private const val INK = "ink"
private fun FileStore.backupFolder(kind: String): File? = if (kind == INK) library else folder(kind)

/** Everything in the store without file contents, plus the files to embed by kind and name. */
fun Store.backupSnapshot(): Pair<BackupFile, List<Pair<String, String>>> {
  val cards = allCards().groupBy { it.deckId }
  val refs = LinkedHashSet<Pair<String, String>>()
  // Small, and nowhere else: before anything that could fill the backup
  for (d in documents) refs += INK to d.fileName + ".ink"
  for (c in cards.values.flatten()) for (f in c.imageFiles()) refs += "images" to f
  for (d in documents) refs += "library" to d.fileName
  for (t in tracks) refs += "audio" to t.fileName
  return BackupFile(
    decks = decks.map { d ->
      val own = cards[d.id].orEmpty()
      BackupFile.DeckData(d.id, d.name, d.icon, d.createdAt, d.direction.raw, d.examDate, d.notes, d.folderId, own.filter { it.learned }.map { it.index }, own.filter { it.unsure }.map { it.index },
        own.map { BackupFile.CardData(it.index, it.question, it.answer, it.srs, it.uid, it.paused, it.tags, it.place) })
    },
    folders = folders.map { BackupFile.FolderData(it.id, it.name, it.kind.raw, it.parentId, it.createdAt) },
    documents = documents.map { BackupFile.DocumentData(it.id, it.name, it.fileName, it.folderId, it.createdAt, it.page, it.totalPages, it.lastReadAt, it.bookmarks.ifEmpty { null }, it.covers.ifEmpty { null }) },
    tracks = tracks.map { BackupFile.TrackData(it.id, it.name, it.fileName, it.folderId, it.createdAt, it.duration, it.position) },
    reflections = reflections().map { BackupFile.ReflectionData(it.deckId, it.deckName, it.note, it.cardsReviewed, it.accuracy, it.createdAt) },
    stats = stats, grove = grove,
    prefs = Prefs.backupKeys.mapNotNull { k -> prefs.chosen(k)?.let { k to it } }.toMap(), plans = plans.ifEmpty { null },
  ) to refs.toList()
}

object Backup {
  /**
   * Writes the backup as a stream, one embedded file after another, so a
   * large library doesn't have to fit in memory. Returns what was left out.
   */
  fun write(backup: BackupFile, refs: List<Pair<String, String>>, store: FileStore, to: OutputStream): List<String> {
    val skipped = ArrayList<String>()
    var total = 0L
    val chosen = refs.filter { (kind, name) ->
      val file = store.backupFolder(kind)?.let { File(it, name) }
      if (file == null || !FileStore.isPlainName(name) || !file.isFile) false
      else if (file.length() > BackupFile.MAX_FILE || total + file.length() > BackupFile.MAX_TOTAL) { skipped += name; false }
      else { total += file.length(); true }
    }.groupBy({ it.first }, { it.second })
    // Everything but the files, whose place is marked by an empty object
    val head = SprigJson.backup.encodeToString(BackupFile.serializer(), backup.copy(files = emptyMap(), skipped = skipped))
    val mark = "\"files\":{}"
    val at = head.lastIndexOf(mark)
    to.buffered().use { out ->
      fun text(s: String) = out.write(s.toByteArray())
      fun quoted(s: String) = text(JsonPrimitive(s).toString())
      text(head.substring(0, at) + "\"files\":{")
      chosen.entries.forEachIndexed { i, (kind, names) ->
        if (i > 0) text(",")
        quoted(kind); text(":{")
        names.forEachIndexed { n, name ->
          if (n > 0) text(",")
          quoted(name); text(":\"")
          // The encoder must not close the stream underneath
          val open = object : OutputStream() {
            override fun write(b: Int) = out.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
          }
          Base64.getEncoder().wrap(open).use { o -> File(store.backupFolder(kind)!!, name).inputStream().use { it.copyTo(o) } }
          text("\"")
        }
        text("}")
      }
      text("}" + head.substring(at + mark.length))
    }
    return skipped
  }

  /** Reads a backup of this app or of the original app. Large files wait in [temp] until they are restored; the caller deletes it. */
  fun read(input: InputStream, temp: File, pageCount: (Blob) -> Int = { 0 }): BackupFile = input.use { i -> Spill.slim(i, temp) }.let { data -> Spill.reading(temp) { read(data, pageCount) } }

  private fun read(data: ByteArray, pageCount: (Blob) -> Int): BackupFile {
    // The original app puts everything under "data"; its file is a tree of its own
    if (LegacyBackup.looksLegacy(data)) return LegacyBackup.read(data, pageCount)
    val b = SprigJson.backup.decodeFromStream(BackupFile.serializer(), data.inputStream())
    if (b.app != BackupFile.APP) throw IOException("Not a Sprig backup")
    return b
  }
}

/** Adds what the device lacks: existing ids and files are never replaced. */
fun Store.mergeBackup(b: BackupFile): RestoreResult {
  val failed = ArrayList<String>()
  val missing = LinkedHashSet<String>()
  val fresh = ArrayList<File>()
  val written = HashMap<Pair<String, String>, Boolean>()
  /** True when the file is in place afterwards. */
  fun put(kind: String, name: String): Boolean = written.getOrPut(kind to name) {
    val target = files.backupFolder(kind)?.takeIf { FileStore.isPlainName(name) }?.let { File(it, name) } ?: return@getOrPut false
    if (target.exists()) return@getOrPut true
    val data = b.files[kind]?.get(name) ?: return@getOrPut false
    try { FileStore.write(target, data.open()); fresh += target; true } catch (_: Exception) { failed += name.substringAfter('_', name); false }
  }
  val haveDecks = decks.map { it.id }.toSet()
  val haveFolders = folders.map { it.id }.toSet()
  val haveDocs = documents.map { it.id }.toSet()
  val haveTracks = tracks.map { it.id }.toSet()
  val newDecks = b.decks.filter { it.id !in haveDecks }.distinctBy { it.id }
  // Files first, so nothing in the database points at one that isn't there
  for (d in newDecks) for (c in d.cards) for (f in CardText.imageFiles(c.question + "\n" + c.answer)) if (!put("images", f) && b.files["images"]?.containsKey(f) != true) missing += d.name
  // Decks that are here already may still lack a picture an earlier attempt had no space for
  if (newDecks.size < b.decks.size && b.files["images"].orEmpty().isNotEmpty()) usedImages().forEach { if (b.files["images"]!!.containsKey(it)) put("images", it) }
  val gone = if (newDecks.size == b.decks.size) emptyList() else {
    val uids = db.query("SELECT uid FROM card") { it.string(0) }.toHashSet()
    b.decks.filter { it.id in haveDecks }.distinctBy { it.id }.flatMap { d -> MissingCard.of(d, uids, db.query("SELECT question, answer FROM card WHERE deck_id=?", d.id) { it.string(0) to it.string(1) }.toSet()) }
  }
  for (m in gone) for (f in CardText.imageFiles(m.card.question + "\n" + m.card.answer)) put("images", f)
  fun lacks(kind: String, file: String, name: String) { if (b.files[kind]?.containsKey(file) != true) missing += name }
  val docs = b.documents.filter { it.id !in haveDocs && put("library", it.fileName).also { ok -> if (!ok) lacks("library", it.fileName, it.name) } }
  val audio = b.tracks.filter { it.id !in haveTracks && put("audio", it.fileName).also { ok -> if (!ok) lacks("audio", it.fileName, it.name) } }
  val held = documents.associate { it.id to it.fileName } + docs.associate { it.id to it.fileName }
  for (d in b.documents) if (held[d.id] == d.fileName && b.files[INK]?.containsKey(d.fileName + ".ink") == true) put(INK, d.fileName + ".ink")
  try { db.strictly { db.transaction {
    val taken = db.query("SELECT uid FROM card") { it.string(0) }.toHashSet()
    for (d in newDecks) {
      insertDeck(Deck(d.id, d.name, DeckIcon.symbol(d.icon), d.createdAt, StudyDirection.of(d.direction), d.examDate, d.notes, d.folderID))
      val learned = d.learned.toSet()
      val unsure = d.unsure.toSet()
      for (c in d.cards) {
        val uid = c.uid?.takeIf { it.isNotEmpty() && it !in taken } ?: UUID.randomUUID().toString().uppercase()
        taken += uid
        insertCard(Card(uid, d.id, c.index, c.question, c.answer, c.srs, c.index in learned, c.index !in learned && c.index in unsure, c.paused ?: false, Tags.normalize(c.tags.orEmpty()), c.source))
      }
    }
    for (f in b.folders) if (f.id !in haveFolders) save(Folder(f.id, f.name, FolderKind.of(f.kind), f.parentID, f.createdAt))
    for (d in docs) save(Document(d.id, d.name, d.fileName, d.folderID, d.createdAt, d.page, d.totalPages, d.lastReadAt,
      d.bookmarks.orEmpty().filter { it >= 0 && (d.totalPages == 0 || it < d.totalPages) }.distinct().sorted(), PageCover.sorted(d.covers.orEmpty())))
    for (t in audio) save(Track(t.id, t.name, t.fileName, t.folderID, t.createdAt, t.duration, t.position))
    if (!b.plans.isNullOrEmpty()) keepPlans(plans + b.plans)
    b.stats?.let { updateStats(DeviceSync.stats(null, stats, it)) }
    b.grove?.let { updateGrove(DeviceSync.restoredGrove(grove, it)) }
    val have = reflections().map { it.deckId to it.createdAt.epochSecond }.toSet()
    for (r in b.reflections) if (r.deckID to r.createdAt.epochSecond !in have) insertReflection(Reflection(r.deckID, r.deckName, r.note, r.cardsReviewed, r.accuracy, r.createdAt))
  } } } catch (e: Throwable) { fresh.forEach { it.delete() }; reload(); throw e }
  for ((k, v) in b.prefs) if (k in Prefs.backupKeys && prefs.chosen(k) == null) prefs.set(k, v)
  reload()
  onChange()
  return RestoreResult(newDecks.size, audio.size, docs.size, failed, missing.toList(), gone)
}

/** Puts cards a restore found missing back at the end of their decks, as they were in the backup. */
fun Store.bringBack(gone: List<MissingCard>): Int {
  var count = 0
  db.transaction {
    for ((deck, cards) in gone.groupBy { it.deckId }) {
      if (deck(deck) == null) continue
      var next = db.count("SELECT COALESCE(MAX(idx), -1) + 1 FROM card WHERE deck_id=?", deck)
      for (m in cards.sortedBy { it.card.index }) {
        val c = m.card
        insertCard(Card(c.uid?.takeIf { it.isNotEmpty() } ?: UUID.randomUUID().toString().uppercase(), deck, next++, c.question, c.answer, c.srs, m.learned, m.unsure, c.paused ?: false, Tags.normalize(c.tags.orEmpty()), c.source))
        count++
      }
    }
  }
  reload()
  onChange()
  return count
}

/** Backup file of the original app (versions 1 and 2), read into the current format. */
object LegacyBackup {
  private val apps = setOf("Sprig", "FlashMaster")

  /** Our own files start with their app and version, and have no top-level "data". */
  fun looksLegacy(data: ByteArray): Boolean {
    val o = runCatching { SprigJson.backup.parseToJsonElement(data.decodeToString()) as JsonObject }.getOrNull() ?: return false
    if (o["data"] is JsonObject) return true
    return text(o, "app") in apps && (number(o, "version") ?: 0.0) <= 2
  }

  private fun text(o: JsonObject?, key: String): String? = (o?.get(key) as? JsonPrimitive)?.contentOrNull
  private fun number(o: JsonObject?, key: String): Double? = (o?.get(key) as? JsonPrimitive)?.doubleOrNull
  private fun child(o: JsonObject?, key: String): JsonObject? = o?.get(key) as? JsonObject
  private fun list(o: JsonObject?, key: String): List<JsonObject> = (o?.get(key) as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { it as? JsonObject }
  private fun ints(o: JsonObject?, key: String): List<Int> = (o?.get(key) as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.intOrNull }
  private fun int(v: Double?): Int = if (v == null || !v.isFinite() || v <= 0) 0 else min(v, Int.MAX_VALUE.toDouble()).toInt()
  private fun bytes(o: JsonObject?): Blob? {
    val content = text(o, "content") ?: return null
    return Blob.of(content, text(o, "encoding") == "base64")
  }
  private fun date(s: String?): Instant? = when {
    s.isNullOrEmpty() -> null
    s.length == 10 -> DayKey.parse(s)?.atStartOfDay(java.time.ZoneId.systemDefault())?.toInstant()
    else -> runCatching { IsoDate.parse(s) }.getOrNull()
  }
  /** Epoch ms, or the timestamp at the start of a generated id. */
  private fun created(ms: Double?, id: String): Instant? = when {
    ms != null && ms > 0 -> Instant.ofEpochMilli(ms.toLong())
    id.length >= 13 && id.all { it in '0'..'9' } -> Instant.ofEpochMilli(id.take(13).toLong())
    else -> null
  }
  private val safeId = Regex("[A-Za-z0-9_-]+")

  fun read(data: ByteArray, pageCount: (Blob) -> Int = { 0 }, now: Instant = nowMs()): BackupFile {
    val root = SprigJson.backup.parseToJsonElement(data.decodeToString()) as JsonObject
    val p = child(root, "data")
    if (text(root, "app") !in apps || p == null) throw IOException("Not a Sprig backup")
    val fallback = date(text(root, "exportedAt")) ?: now
    val fileMap = child(root, "files")
    val images = HashMap<String, Blob>()
    for ((name, e) in child(fileMap, "images").orEmpty()) if (FileStore.isPlainName(name)) bytes(e as? JsonObject)?.let { images[name] = it }
    val folders = list(p, "folders").mapNotNull { f ->
      val id = text(f, "id")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
      BackupFile.FolderData(id, text(f, "name") ?: "Folder", text(f, "kind")?.takeIf { it in setOf("deck", "pdf", "audio") } ?: "deck", text(f, "parentId")?.takeIf { it.isNotEmpty() }, created(number(f, "createdAt"), id) ?: fallback)
    }
    val kinds = folders.associate { it.id to it.kind }
    fun folder(id: String?, kind: String) = id?.takeIf { it.isNotEmpty() && (kinds[it] ?: kind) == kind }

    val decks = ArrayList<BackupFile.DeckData>()
    val documents = ArrayList<BackupFile.DocumentData>()
    val tracks = ArrayList<BackupFile.TrackData>()
    val library = HashMap<String, Blob>()
    val audio = HashMap<String, Blob>()
    for (d in list(p, "decks")) {
      val id = text(d, "id")?.takeIf { safeId.matches(it) } ?: continue
      val entry = child(child(fileMap, "decks"), id) ?: continue
      val content = bytes(entry) ?: continue
      val name = (text(d, "name") ?: "").trim()
      val made = created(number(d, "createdAt"), id) ?: fallback
      if (text(d, "type") == "pdf" || text(entry, "ext") == "pdf") {
        var file = FileStore.safeName("${id}_${name.ifEmpty { "document" }}", id)
        if (!file.lowercase().endsWith(".pdf")) file += ".pdf"
        val pages = pageCount(content)
        val page = max(0, int(number(child(p, "pdfProgress"), id)) - 1).let { if (pages > 0) min(it, pages - 1) else it }
        documents += BackupFile.DocumentData(id, name.ifEmpty { "Document" }, file, folder(text(d, "folderId"), "pdf"), made, page, pages)
        library[file] = content
        continue
      }
      // Parsed the way the original app built its card cache, so progress still points at the same cards
      val pairs = CardImport.parse(CardImport.decode(content.bytes()), legacy = true)
      fun indices(key: String) = ints(d, key).filter { it in pairs.indices }.distinct()
      val learned = indices("learnedIndices")
      val srs = child(d, "srsData").orEmpty()
      decks += BackupFile.DeckData(id, name.ifEmpty { "Deck" }, DeckIcon.symbol(text(d, "icon") ?: ""), made, StudyDirection.of(text(d, "studyDirection")).raw,
        text(d, "examDate")?.takeIf { DayKey.parse(it) != null && it.length == 10 }, text(d, "notes") ?: "", folder(text(d, "folderId"), "deck"), learned, indices("unsureIndices") - learned.toSet(),
        pairs.mapIndexed { i, pair ->
          val s = srs[i.toString()] as? JsonObject
          BackupFile.CardData(i, pair.question, pair.answer, s?.let {
            SrsState(max(0.0, number(it, "interval") ?: 0.0), int(number(it, "repetition")), max(1.3, number(it, "easeFactor")?.takeIf { e -> e > 0 } ?: 2.5), date(text(it, "nextReview")) ?: now)
          })
        })
    }
    for (a in list(p, "audioFiles")) {
      val id = text(a, "id")?.takeIf { safeId.matches(it) } ?: continue
      val content = bytes(child(child(fileMap, "audio"), id)) ?: continue
      val name = text(a, "name") ?: "audio"
      val file = "${id}_" + FileStore.safeName(name, "audio")
      tracks += BackupFile.TrackData(id, name.substringBeforeLast('.').ifEmpty { name }, file, folder(text(a, "folderId"), "audio"), created(null, id) ?: fallback, max(0.0, number(a, "duration") ?: 0.0), max(0.0, number(a, "position") ?: 0.0))
      audio[file] = content
    }
    val s = child(p, "stats")
    val g = child(p, "grove")
    fun ms(v: Double?) = v?.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it.toLong()) }
    return BackupFile(
      createdAt = fallback, decks = decks, folders = folders, documents = documents, tracks = tracks,
      stats = s?.let {
        UserStats(int(number(s, "totalCardsReviewed")), int(number(s, "totalStudyTime")), (text(s, "lastStudyDate") ?: "").take(10), int(number(s, "currentStreak")), int(number(s, "longestStreak")),
          (s["achievements"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
          child(s, "dailyReviews").orEmpty().mapValues { int((it.value as? JsonPrimitive)?.doubleOrNull) }, int(number(s, "totalXp")), min(UserStats.MAX_FREEZES, int(number(s, "streakFreezes"))),
          int(number(s, "focusSessions")), int(number(s, "quizzesCompleted")))
      },
      grove = g?.let {
        GroveEconomy(dew = int(number(g, "dew")), lastCollectedAt = ms(number(g, "lastCollectedAt")) ?: now, boostUntil = ms(number(g, "boostUntil")) ?: DISTANT_PAST, seeds = int(number(g, "seeds")),
          harvests = child(g, "harvests").orEmpty().mapNotNull { (k, v) -> ms((v as? JsonPrimitive)?.doubleOrNull)?.let { k to it } }.toMap())
      },
      prefs = prefs(child(p, "prefs")), files = mapOf("images" to images, "library" to library, "audio" to audio),
    )
  }

  private fun prefs(old: JsonObject?): Map<String, String> {
    fun value(key: String) = text(old, "sprig_$key") ?: text(old, "csvtudyapp_$key")
    val out = HashMap<String, String>()
    value("library_sort")?.takeIf { it in setOf("newest", "oldest", "nameAsc", "nameDesc") }?.let { out[Prefs.LIBRARY_SORT] = it }
    if (value("onboarded") == "true") out[Prefs.ONBOARDED] = "true"
    val p = value("prefs")?.let { runCatching { SprigJson.backup.parseToJsonElement(it) as JsonObject }.getOrNull() } ?: return out
    fun put(key: String, from: String) = int(number(p, from)).let { if (it > 0) out[key] = "$it" }
    put(Prefs.DAILY_GOAL, "dailyGoal"); put(Prefs.FOCUS_MINUTES, "defaultFocusMinutes"); put(Prefs.SESSION_LENGTH, "studySessionLength")
    number(p, "reminderHour")?.let { out[Prefs.REMINDER_HOUR] = "${it.toInt().coerceIn(5, 23)}" }
    text(p, "streakReminderEnabled")?.let { out[Prefs.REMINDER_ON] = it }
    text(p, "hapticsEnabled")?.let { out[Prefs.HAPTICS] = it }
    number(p, "cardTextScale")?.let { scale -> out[Prefs.CARD_TEXT_SIZE] = listOf(0.85 to "small", 1.0 to "medium", 1.15 to "large", 1.3 to "extraLarge").minBy { kotlin.math.abs(it.first - scale) }.second }
    return out
  }
}
