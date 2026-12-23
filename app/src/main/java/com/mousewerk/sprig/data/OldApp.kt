package com.mousewerk.sprig.data

import kotlinx.serialization.json.*
import java.io.File
import java.nio.file.Files
import java.time.Instant

/**
 * Takes over what the first Sprig for Android (2.x) left in the same app
 * folder, when this version is installed as an update of it: its database
 * becomes a backup of that app, whose files are links to the originals.
 */
class OldApp(private val root: File) {
  val database = File(root, "SQLite/sprig.db")
  private val decks = File(root, "decks")
  val present get() = database.isFile

  /** The old uri, wherever the app folder was then, as a file in this one. */
  private fun local(uri: String): File? {
    for (folder in listOf("decks", "audio")) {
      val name = uri.substringAfterLast("/$folder/", "")
      if (FileStore.isPlainName(name)) return listOf(name, runCatching { java.net.URI("file:///$name").path.trimStart('/') }.getOrDefault(name)).map { File(root, "$folder/$it") }.firstOrNull { it.isFile }
    }
    return null
  }

  /** [old] is its database, [settings] its stored settings. */
  fun read(old: Sql, settings: Map<String, String>, links: File, pageCount: (Blob) -> Int = { 0 }): BackupFile {
    links.mkdirs()
    var count = 0
    fun content(file: File, ext: String) = buildJsonObject {
      val n = count++
      Files.createSymbolicLink(File(links, "$n").toPath(), file.absoluteFile.toPath())
      put("ext", ext); put("encoding", "utf8"); put("content", "spill:$n")
    }
    fun parsed(text: String?): JsonElement = text?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } ?: JsonNull
    /** A column an older version of the database may not have. */
    fun columns(table: String) = old.query("PRAGMA table_info($table)") { it.string(1) }.toSet()
    fun pick(table: String, vararg names: String) = columns(table).let { have -> names.joinToString { if (it in have) it else "NULL" } }
    val kv = old.query("SELECT key, value FROM kv") { it.string(0) to it.string(1) }.toMap()
    val deckFiles = LinkedHashMap<String, JsonObject>()
    val audioFiles = LinkedHashMap<String, JsonObject>()
    val srs = old.query("SELECT deck_id, card_index, interval, repetition, ease_factor, next_review FROM srs") { r ->
      r.string(0) to (r.int(1).toString() to buildJsonObject { put("interval", r.double(2)); put("repetition", r.int(3)); put("easeFactor", r.double(4)); put("nextReview", r.string(5)) })
    }.groupBy({ it.first }, { it.second })
    val deckList = old.query("SELECT ${pick("decks", "id", "name", "uri", "icon", "type", "folder_id", "study_direction", "learned_indices", "unsure_indices", "created_at", "exam_date", "notes")} FROM decks") { r ->
      val id = r.string(0)
      val type = r.string(4)
      local(r.string(2))?.let { deckFiles[id] = content(it, type) }
      buildJsonObject {
        put("id", id); put("name", r.string(1)); put("icon", r.string(3)); put("type", type); put("folderId", r.stringOrNull(5)); put("studyDirection", r.stringOrNull(6))
        put("learnedIndices", parsed(r.stringOrNull(7))); put("unsureIndices", parsed(r.stringOrNull(8))); put("createdAt", r.longOrNull(9)); put("examDate", r.stringOrNull(10)); put("notes", r.stringOrNull(11))
        put("srsData", JsonObject(srs[id].orEmpty().toMap()))
      }
    }
    val folders = old.query("SELECT ${pick("folders", "id", "name", "parent_id", "created_at", "kind")} FROM folders") { r ->
      buildJsonObject { put("id", r.string(0)); put("name", r.string(1)); put("parentId", r.stringOrNull(2)); put("createdAt", r.longOrNull(3)); put("kind", r.stringOrNull(4)) }
    }
    val tracks = old.query("SELECT ${pick("audio_files", "id", "name", "uri", "duration", "folder_id", "position")} FROM audio_files") { r ->
      local(r.string(2))?.let { audioFiles[r.string(0)] = content(it, "") }
      buildJsonObject { put("id", r.string(0)); put("name", r.string(1)); put("duration", r.double(3)); put("folderId", r.stringOrNull(4)); put("position", r.double(5)) }
    }
    val read = old.query("SELECT ${pick("pdf_progress", "deck_id", "page", "last_read_at")} FROM pdf_progress") { r -> Triple(r.string(0), r.int(1), r.longOrNull(2)) }
    val backup = buildJsonObject {
      put("app", "Sprig"); put("version", 2)
      putJsonObject("data") {
        put("decks", JsonArray(deckList)); put("folders", JsonArray(folders)); put("audioFiles", JsonArray(tracks))
        putJsonObject("pdfProgress") { for ((id, page) in read) put(id, page) }
        put("stats", parsed(kv["stats"])); put("grove", parsed(kv["grove"]))
        putJsonObject("prefs") { for ((k, v) in settings) put(k, v) }
      }
      // Card images stay where they are: this version keeps them in the same folder
      putJsonObject("files") { put("decks", JsonObject(deckFiles)); put("audio", JsonObject(audioFiles)) }
    }
    val b = Spill.reading(links) { LegacyBackup.read(backup.toString().toByteArray(), pageCount) }
    val opened = read.associate { it.first to it.third }
    val notes = (parsed(kv["reflections"]) as? JsonArray).orEmpty().mapNotNull { e ->
      runCatching {
        val o = e.jsonObject
        BackupFile.ReflectionData(o["deckId"]!!.jsonPrimitive.content, o["deckName"]!!.jsonPrimitive.content, o["note"]!!.jsonPrimitive.content, o["cardsReviewed"]!!.jsonPrimitive.double.toInt(),
          o["accuracy"]!!.jsonPrimitive.double.toInt(), Instant.ofEpochMilli(o["createdAt"]!!.jsonPrimitive.double.toLong()))
      }.getOrNull()
    }
    return b.copy(documents = b.documents.map { d -> d.copy(lastReadAt = opened[d.id]?.takeIf { it > 0 }?.let(Instant::ofEpochMilli)) }, reflections = notes,
      skipped = (deckList + tracks).filter { d -> val id = d["id"]!!.jsonPrimitive.content; id !in deckFiles && id !in audioFiles }.map { it["name"]!!.jsonPrimitive.content })
  }

  private val tries get() = File(root, "old-data-tries")

  /** Whether a failed attempt should be repeated at the next start; after a few it won't get better. */
  fun again(): Boolean {
    val n = (runCatching { tries.readText().trim().toInt() }.getOrNull() ?: 0) + 1
    if (n >= MAX_TRIES) return false
    // Without space even this may fail; then it was simply not counted
    runCatching { tries.writeText("$n") }
    return true
  }

  /** After everything was taken over: removes the old database and the copies nothing points at. */
  fun clear(store: Store) {
    val used = store.tracks.map { it.fileName }.toSet()
    File(root, "audio").listFiles()?.forEach { if (it.isFile && it.name !in used) it.delete() }
    decks.deleteRecursively()
    setAside(delete = true)
  }

  /** Something could not be read: the old data stays, but is not tried again at every start. */
  fun setAside(delete: Boolean = false) {
    tries.delete()
    val folder = database.parentFile!!
    if (delete) folder.deleteRecursively() else folder.renameTo(File(root, "SQLite-2.x"))
  }
  companion object {
    const val MAX_TRIES = 5

    /** Failures that say nothing about the old data: no space, no memory, a file that couldn't be read just now. */
    fun mayPass(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(10).any {
      it is java.io.IOException || it is OutOfMemoryError || it.javaClass.simpleName in setOf("SQLiteFullException", "SQLiteDiskIOException", "SQLiteCantOpenDatabaseException") || "disk is full" in it.message.orEmpty() || "disk I/O" in it.message.orEmpty()
    }
  }
}
