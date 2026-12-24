package com.mousewerk.sprig.data

import com.github.luben.zstd.ZstdInputStream
import com.mousewerk.sprig.domain.CardPair
import com.mousewerk.sprig.domain.CardText
import com.mousewerk.sprig.domain.Html
import com.mousewerk.sprig.domain.Tags
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.net.URLDecoder
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class ImportException(val reason: Reason) : Exception(reason.name) {
  enum class Reason { NOT_SPRIG, EMPTY, NEW_ANKI, NO_COLLECTION, UNREADABLE, TOO_LARGE }
}

/**
 * Counts what really comes out of a packed file; what its header promises
 * proves nothing. A small file that unpacks without end is refused.
 */
class Unpacking(private var total: Long = MAX_TOTAL) {
  fun limit(input: InputStream, max: Long): InputStream = object : FilterInputStream(input) {
    private var left = max
    private fun took(n: Int) { if (n > 0) { left -= n; total -= n; if (left < 0 || total < 0) throw ImportException(ImportException.Reason.TOO_LARGE) } }
    override fun read(): Int = super.read().also { if (it >= 0) took(1) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also(::took)
    override fun skip(n: Long): Long = 0
    override fun markSupported() = false
  }
  fun bytes(input: InputStream, max: Long): ByteArray = limit(input, max).use { it.readBytes() }

  companion object {
    const val MAX_TOTAL = 1024L * 1024 * 1024
    const val MAX_TEXT = 32L * 1024 * 1024
    const val MAX_PICTURE = 64L * 1024 * 1024
    const val MAX_COLLECTION = 512L * 1024 * 1024
  }
}

private fun ZipFile.stream(name: String): InputStream? = getEntry(name)?.let(::getInputStream)
/** What can go wrong with one picture costs that picture; a file without end costs the import. */
private fun <T> orNull(work: () -> T?): T? = try { work() } catch (e: ImportException) { throw e } catch (_: Exception) { null }

/** `.sprig` deck file: ZIP with `deck.json` and `images/<file>`. */
object SprigDeckFile {
  private const val FORMAT = "sprig-deck"

  data class Contents(val name: String, val icon: String, val cards: List<CardPair>)

  /** Letters, digits and `_-. ` stay, spaces become `-`. */
  fun safeFileName(deckName: String): String {
    val s = deckName.replace(Regex("[^\\p{L}\\p{N}\\p{M}_\\-. ]"), "").trimStart('.').trim().replace(Regex("\\s+"), "-")
    return s.ifEmpty { "deck" } + ".sprig"
  }

  fun export(name: String, icon: String, cards: List<CardPair>, images: File, to: File) {
    val kept = cards.filter { it.question.isNotBlank() || it.answer.isNotBlank() }
    if (kept.isEmpty()) throw ImportException(ImportException.Reason.EMPTY)
    val manifest = buildJsonObject {
      put("format", FORMAT); put("version", 1); put("name", name); put("icon", DeckIcon.original(icon))
      put("cards", buildJsonArray { for (c in kept) add(buildJsonObject { put("question", c.question); put("answer", c.answer) }) })
    }
    ZipOutputStream(to.outputStream().buffered()).use { zip ->
      zip.putNextEntry(ZipEntry("deck.json"))
      zip.write(manifest.toString().toByteArray())
      for (file in kept.flatMap { CardText.imageFiles(it.question) + CardText.imageFiles(it.answer) }.distinct()) {
        val source = File(images, file)
        if (!FileStore.isPlainName(file) || !source.isFile) continue
        zip.putNextEntry(ZipEntry("images/$file"))
        source.inputStream().use { it.copyTo(zip) }
      }
    }
  }

  fun read(file: File, store: FileStore): Contents {
    val notSprig = ImportException(ImportException.Reason.NOT_SPRIG)
    val zip = try { ZipFile(file) } catch (e: Exception) { throw notSprig }
    val unpacking = Unpacking()
    val written = ArrayList<String>()
    try { zip.use {
      val manifest = orNull { Json.parseToJsonElement(unpacking.bytes(zip.stream("deck.json")!!, Unpacking.MAX_TEXT).decodeToString()) as JsonObject } ?: throw notSprig
      fun text(o: JsonObject, key: String) = (o[key] as? JsonPrimitive)?.contentOrNull ?: ""
      val raw = manifest["cards"] as? JsonArray
      if (text(manifest, "format") != FORMAT || raw == null) throw notSprig

      val renamed = HashMap<String, String?>()
      fun newName(old: String): String? {
        if (old in renamed) return renamed[old]
        val entry = if (FileStore.isPlainName(old)) zip.getEntry("images/$old") else null
        return (if (entry == null) null else orNull { store.addImage(unpacking.limit(zip.getInputStream(entry), Unpacking.MAX_PICTURE), old).also { written += it } }).also { renamed[old] = it }
      }
      fun convert(s: String): String = CardText.anyToken.replace(s) { m ->
        if (m.groupValues[4].isNotEmpty()) m.groupValues[4].takeIf(FileStore::isSound)?.let(::newName)?.let(CardText::soundCard) ?: ""
        else if (m.groupValues[1].isNotEmpty()) newName(m.groupValues[1])?.let { "![img](cardimg/$it)" } ?: ""
        else {
          val base = newName(m.groupValues[2])
          val mask = newName(m.groupValues[3])
          if (base == null) "" else if (mask == null) "![img](cardimg/$base)" else "![occl](cardimg/$base|cardimg/$mask)"
        }
      }.replace(Regex("\n{3,}"), "\n\n").trim()

      val cards = raw.mapNotNull { it as? JsonObject }.map { CardPair(convert(text(it, "question")), convert(text(it, "answer"))) }
        .filter { it.question.isNotEmpty() || it.answer.isNotEmpty() }
      if (cards.isEmpty()) throw ImportException(ImportException.Reason.EMPTY)
      return Contents(text(manifest, "name").trim().ifEmpty { "Imported Deck" }, DeckIcon.symbol(text(manifest, "icon")), cards)
    } } catch (e: Throwable) { written.forEach { File(store.images, it).delete() }; throw e }
  }
}

/** Anki `.apkg` / `.colpkg` import. Notes become cards; no scheduling history is imported. */
object AnkiImport {
  data class Result(val cards: List<CardPair>, val imageCount: Int)
  private data class Model(val name: String, val fields: List<String>)
  private class Note(val mid: String, val fields: List<String>, val tags: List<String>)

  /** Pictures are measured by the caller (Android's decoder isn't available in unit tests). */
  fun read(file: File, store: FileStore, sql: SqlOpener, imageSize: (File) -> Pair<Int, Int>?, temp: File, progress: (Int, Int) -> Unit = { _, _ -> }): Result {
    val none = ImportException(ImportException.Reason.NO_COLLECTION)
    val zip = try { ZipFile(file) } catch (e: Exception) { throw none }
    temp.mkdirs()
    val db = File.createTempFile("anki", ".sqlite", temp)
    val written = ArrayList<String>()
    val unpacking = Unpacking()
    var used: Set<String> = emptySet()
    try {
      zip.use {
        // Current exports hold a Zstd collection.anki21b (their collection.anki2 is only a placeholder)
        val packed = zip.getEntry("collection.anki21b")
        val plain = zip.getEntry("collection.anki21") ?: zip.getEntry("collection.anki2")
        when {
          packed != null -> try {
            unpacking.limit(ZstdInputStream(zip.getInputStream(packed)), Unpacking.MAX_COLLECTION).use { i -> db.outputStream().use { o -> i.copyTo(o) } }
          } catch (e: ImportException) { throw e } catch (e: Exception) { throw ImportException(ImportException.Reason.NEW_ANKI) }
          plain != null -> unpacking.limit(zip.getInputStream(plain), Unpacking.MAX_COLLECTION).use { i -> db.outputStream().use { o -> i.copyTo(o) } }
          else -> throw none
        }

        val zipNames = mediaNames(zip, unpacking)
        fun media(entry: String): ByteArray? = orNull {
          zip.stream(entry)?.let { unpacking.bytes(it, Unpacking.MAX_PICTURE) }?.let { data ->
            if (data.size > 4 && data[0] == 0x28.toByte() && data[1] == 0xB5.toByte() && data[2] == 0x2F.toByte() && data[3] == 0xFD.toByte())
              unpacking.bytes(ZstdInputStream(data.inputStream()), Unpacking.MAX_PICTURE) else data
          }
        }

        val (models, notes) = try { sql.open(db).use { loadCollection(it) } } catch (e: Exception) { throw none }
        if (notes.isEmpty()) throw ImportException(ImportException.Reason.EMPTY)

        val saved = HashMap<String, String?>()
        val pictures = HashSet<String>()
        fun savedFile(src: String, kinds: Set<String>): String? {
          var real = Html.decode(src)
          if (real !in zipNames) runCatching { URLDecoder.decode(real.replace("+", "%2B"), "UTF-8") }.getOrNull()?.let { if (it in zipNames) real = it }
          if (real in saved) return saved[real]
          val entry = zipNames[real]
          val name = if (entry == null || real.substringAfterLast('.', "").lowercase() !in kinds) null
            else media(entry)?.let { runCatching { store.addImage(it, real) }.getOrNull() }?.also { written += it; if (kinds === FileStore.imageExtensions) pictures += it }
          saved[real] = name
          return name
        }
        fun savedImage(src: String) = savedFile(src, FileStore.imageExtensions)
        fun fieldText(html: String): String {
          val sounds = ArrayList<String>()
          val (text, images) = clean(sound.replace(html) { m ->
            val file = savedFile(m.groupValues[1], FileStore.soundExtensions)
            if (file == null) "" else { sounds += file; "[[SND${sounds.size - 1}]]" }
          })
          var s = text
          sounds.forEachIndexed { i, file -> s = s.replace("[[SND$i]]", "\n${CardText.soundCard(file)}\n") }
          images.forEachIndexed { i, src -> s = s.replace("[[IMG$i]]", savedImage(src)?.let { "\n![img](cardimg/$it)\n" } ?: " ") }
          return collapse(s)
        }

        val cards = ArrayList<CardPair>()
        notes.forEachIndexed { i, note ->
          val model = models[note.mid]
          fun field(name: String): String? = model?.fields?.indexOfFirst { it.equals(name, true) }?.takeIf { it >= 0 }?.let { note.fields.getOrNull(it) }
          if (model != null && model.name.contains("image occlusion", true)) {
            occlusion(::field, ::savedImage, ::fieldText, store, imageSize) { written += it }?.let { cards += it.copy(tags = note.tags) }
          } else {
            val front = note.fields.getOrNull(0) ?: ""
            val back = note.fields.getOrNull(1) ?: ""
            val cloze = clozeStart.containsMatchIn(front)
            val q = fieldText(if (cloze) clozeQuestion(front) else front)
            val a = fieldText(if (cloze) clozeAnswer(front) else back)
            if (q.isNotEmpty() && a.isNotEmpty()) cards += CardPair(q, a, note.tags)
          }
          if (i % 10 == 0 || i == notes.size - 1) progress(i + 1, notes.size)
        }
        if (cards.isEmpty()) throw ImportException(ImportException.Reason.EMPTY)
        used = cards.flatMap { CardText.imageFiles(it.question) + CardText.imageFiles(it.answer) }.toSet()
        return Result(cards, pictures.count { it in used })
      }
    } finally {
      for (suffix in listOf("", "-wal", "-shm", "-journal")) File(db.path + suffix).delete()
      // Images of notes that became no card (or of a failed import) go again
      for (name in written) if (name !in used) File(store.images, name).delete()
    }
  }

  private fun loadCollection(db: Sql): Pair<Map<String, Model>, List<Note>> {
    val models = HashMap<String, Model>()
    runCatching {
      val json = db.query("SELECT models FROM col LIMIT 1") { it.stringOrNull(0) }.firstOrNull() ?: ""
      for ((id, v) in Json.parseToJsonElement(json) as JsonObject) {
        val m = v as? JsonObject ?: continue
        val fields = (m["flds"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
          .sortedBy { (it["ord"] as? JsonPrimitive)?.intOrNull ?: 0 }.map { (it["name"] as? JsonPrimitive)?.contentOrNull ?: "" }
        models[id] = Model((m["name"] as? JsonPrimitive)?.contentOrNull ?: "", fields)
      }
    }
    // Newer collections keep note types in their own tables
    if (models.isEmpty()) runCatching {
      val fields = db.query("SELECT ntid, ord, name FROM fields") { Triple(it.string(0), it.int(1), it.string(2)) }.groupBy { it.first }
      for ((id, name) in db.query("SELECT id, name FROM notetypes") { it.string(0) to (it.stringOrNull(1) ?: "") })
        models[id] = Model(name, fields[id].orEmpty().sortedBy { it.second }.map { it.third })
    }
    fun notes(tags: String) = db.query("SELECT mid, flds, $tags FROM notes ORDER BY id") { Note(it.string(0), (it.stringOrNull(1) ?: "").split('\u001f'), Tags.anki(it.stringOrNull(2) ?: "")) }
    return models to (runCatching { notes("tags") }.getOrNull() ?: notes("NULL"))
  }

  /** Real file names to zip entry names: JSON in older packages, a Zstd protobuf list (entry name = index) in new ones. */
  private fun mediaNames(zip: ZipFile, unpacking: Unpacking): Map<String, String> {
    val data = zip.stream("media")?.let { unpacking.bytes(it, Unpacking.MAX_TEXT) } ?: return emptyMap()
    val json = runCatching { Json.parseToJsonElement(data.decodeToString()) as JsonObject }.getOrNull()
    if (json != null) return json.entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { it to k } }.toMap()
    val raw = orNull { unpacking.bytes(ZstdInputStream(data.inputStream()), Unpacking.MAX_TEXT) } ?: return emptyMap()
    return mediaEntryNames(raw).withIndex().reversed().associate { it.value to it.index.toString() }
  }

  fun mediaEntryNames(data: ByteArray): List<String> {
    val out = ArrayList<String>()
    val reader = Proto(data)
    while (true) {
      val (field, wire) = reader.key() ?: break
      if (field == 1 && wire == 2) {
        val inner = Proto(reader.bytes() ?: break)
        var name = ""
        while (true) {
          val (f, w) = inner.key() ?: break
          if (f == 1 && w == 2) name = (inner.bytes() ?: break).decodeToString() else if (!inner.skip(w)) break
        }
        out += name
      } else if (!reader.skip(wire)) break
    }
    return out
  }

  private class Proto(val buf: ByteArray) {
    var i = 0
    fun varint(): Long? {
      var r = 0L
      var shift = 0
      while (i < buf.size && shift < 64) {
        val b = buf[i++].toLong()
        r = r or ((b and 0x7F) shl shift)
        if (b and 0x80 == 0L) return r
        shift += 7
      }
      return null
    }
    fun key(): Pair<Int, Int>? = if (i >= buf.size) null else varint()?.let { (it ushr 3).toInt() to (it and 7).toInt() }
    fun bytes(): ByteArray? {
      val n = varint() ?: return null
      if (n < 0 || n > buf.size - i) return null
      return buf.copyOfRange(i, i + n.toInt()).also { i += n.toInt() }
    }
    fun skip(wire: Int): Boolean = when (wire) {
      0 -> varint() != null
      1 -> { i += 8; i <= buf.size }
      2 -> bytes() != null
      5 -> { i += 4; i <= buf.size }
      else -> false
    }
  }

  // Image occlusion

  private fun occlusion(
    field: (String) -> String?, savedImage: (String) -> String?, fieldText: (String) -> String,
    store: FileStore, imageSize: (File) -> Pair<Int, Int>?, wrote: (String) -> Unit,
  ): CardPair? {
    fun image(html: String?): String? = html?.let { clean(it).second.firstOrNull() }?.let(savedImage)
    fun text(name: String) = field(name)?.let(fieldText) ?: ""
    fun join(vararg s: String) = s.filter { it.isNotEmpty() }.joinToString("\n")
    fun token(base: String, mask: String?) = if (mask != null) "![occl](cardimg/$base|cardimg/$mask)" else "![img](cardimg/$base)"
    val base = image(field("Image")) ?: return null
    val header = text("Header")
    val shapes = field("Occlusion")?.takeIf { "image-occlusion" in it }
    if (shapes == null) return CardPair(join(header, token(base, image(field("Question Mask")))),
      join(header, token(base, image(field("Answer Mask"))), text("Footer"), text("Remarks"), text("Sources")))
    // Anki's own occlusion: shapes in the text become an SVG mask
    val svg = occlusionSvg(shapes, imageSize(File(store.images, base)))
    val mask = svg?.let { store.addImage(it.toByteArray(), "occlusion.svg") }?.also(wrote)
    val extra = text("Back Extra").ifEmpty { text("Extra") }
    return CardPair(join(header, token(base, mask)), join(header, token(base, null), extra))
  }

  private val shape = Regex("image-occlusion:(rect|ellipse|polygon|text)([^}]*)")

  /** Shapes as an SVG over the picture; fractions of its size, or pixels in older notes. */
  fun occlusionSvg(text: String, size: Pair<Int, Int>?): String? {
    class Raw(val kind: String, val p: Map<String, String>) { fun n(k: String) = p[k]?.toDoubleOrNull() }
    val raw = shape.findAll(text).map { m ->
      Raw(m.groupValues[1], m.groupValues[2].split(':').mapNotNull { part -> part.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap())
    }.toList()
    val points = raw.map { r -> (r.p["points"] ?: "").trim().split(Regex("\\s+")).mapNotNull { xy -> xy.split(',').mapNotNull { it.toDoubleOrNull() }.takeIf { it.size == 2 } } }
    val pixels = raw.any { (it.n("left") ?: 0.0) > 1.5 || (it.n("top") ?: 0.0) > 1.5 || (it.n("width") ?: 0.0) > 1.5 } || points.flatten().any { it[0] > 1.5 || it[1] > 1.5 }
    val w = if (pixels) (size ?: return null).first.toDouble() else 1000.0
    val h = if (pixels) size!!.second.toDouble() else 1000.0
    val sx = if (pixels) 1.0 else w
    val sy = if (pixels) 1.0 else h
    fun f(v: Double) = "%.2f".format(Locale.ROOT, v)
    val out = raw.mapIndexedNotNull { i, r ->
      when (r.kind) {
        "polygon" -> points[i].takeIf { it.size >= 3 }?.let { p -> """<polygon points="${p.joinToString(" ") { "${f(it[0] * sx)},${f(it[1] * sy)}" }}"/>""" }
        "ellipse" -> {
          val l = r.n("left"); val t = r.n("top")
          val rx = r.n("rx") ?: r.n("width")?.let { it / 2 }
          val ry = r.n("ry") ?: r.n("height")?.let { it / 2 }
          if (l == null || t == null || rx == null || ry == null) null
          else """<ellipse cx="${f((l + rx) * sx)}" cy="${f((t + ry) * sy)}" rx="${f(rx * sx)}" ry="${f(ry * sy)}"/>"""
        }
        else -> {
          val l = r.n("left"); val t = r.n("top")
          val dw = if (pixels) w * 0.1 else 0.1
          val dh = if (pixels) h * 0.05 else 0.05
          if (l == null || t == null) null
          else """<rect x="${f(l * sx)}" y="${f(t * sy)}" width="${f((r.n("width") ?: dw) * sx)}" height="${f((r.n("height") ?: dh) * sy)}"/>"""
        }
      }
    }
    return if (out.isEmpty()) null else """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${f(w)} ${f(h)}">${out.joinToString("")}</svg>"""
  }

  // Cloze

  private val clozeStart = Regex("\\{\\{c\\d+::")

  /** `{{cN::answer::hint}}` becomes `[hint]`, or `____` without one. */
  fun clozeQuestion(text: String) = replaceClozes(text) { _, hint -> if (hint.isEmpty()) "____" else "[$hint]" }
  fun clozeAnswer(text: String): String = replaceClozes(text) { answer, _ -> answer }

  /** Finds each cloze by counting braces, so formulas and clozes inside clozes keep their ends. */
  private fun replaceClozes(text: String, show: (String, String) -> String): String {
    val out = StringBuilder()
    var at = 0
    while (true) {
      val start = clozeStart.find(text, at) ?: break
      out.append(text, at, start.range.first)
      val from = start.range.last + 1
      var depth = 0
      var end = -1
      for (i in from until text.length) {
        if (text[i] == '{') depth++
        else if (text[i] == '}') {
          if (depth == 0 && text.getOrNull(i + 1) == '}') { end = i; break }
          depth = maxOf(0, depth - 1)
        }
      }
      if (end < 0) return out.append(text, start.range.first, text.length).toString()
      val inner = text.substring(from, end)
      val split = if ("{{c" in inner) -1 else inner.indexOf("::")
      out.append(show(replaceClozes(if (split >= 0) inner.substring(0, split) else inner) { a, _ -> a }, if (split >= 0) inner.substring(split + 2) else ""))
      at = end + 2
    }
    return out.append(text, at, text.length).toString()
  }

  // HTML

  /** Anki's formula marks as Sprig writes them: `$…$` in the text, `$$…$$` on its own. */
  private fun formulas(html: String): String {
    if ('\\' !in html && "[$" !in html && "[latex]" !in html) return html
    return html.replace(Regex("\\\\\\(([\\s\\S]*?)\\\\\\)")) { "$" + it.groupValues[1].trim() + "$" }
      .replace(Regex("\\\\\\[([\\s\\S]*?)\\\\\\]")) { "$$" + it.groupValues[1].trim() + "$$" }
      .replace(Regex("\\[\\$\\$\\]([\\s\\S]*?)\\[/\\$\\$\\]")) { "$$" + it.groupValues[1].trim() + "$$" }
      .replace(Regex("\\[\\$\\]([\\s\\S]*?)\\[/\\$\\]")) { "$" + it.groupValues[1].trim() + "$" }
      .replace(Regex("\\[/?latex\\]"), "")
  }

  private val sound = Regex("\\[sound:([^\\]]*)\\]")
  private val img = Regex("<img\\b[^>]*?\\bsrc\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))[^>]*>", RegexOption.IGNORE_CASE)

  /** Field HTML to plain text; `<img>` tags become `[[IMG<n>]]`, second: their `src`. */
  fun clean(html: String): Pair<String, List<String>> {
    val images = ArrayList<String>()
    var s = formulas(html).replace(sound, "")
    s = img.replace(s) { m -> images += m.groupValues.drop(1).firstOrNull { it.isNotEmpty() } ?: ""; "[[IMG${images.size - 1}]]" }
    s = s.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n").replace(Regex("</(?:div|p|li|tr|h[1-6])\\s*>", RegexOption.IGNORE_CASE), "\n")
    s = Regex("<su([bp])[^>]*>([\\s\\S]*?)</su[bp]\\s*>", RegexOption.IGNORE_CASE).replace(s) { script(it.groupValues[2], it.groupValues[1].equals("p", true)) }
    s = s.replace(Regex("<[^>]*>"), "")
    return collapse(escapeMarkdown(Html.decode(s)).replace("\r", "")) to images
  }

  /** Small raised or lowered characters where Unicode has all of them, `^(…)` and `_(…)` where it hasn't. */
  private fun script(html: String, up: Boolean): String {
    val text = Html.decode(html.replace(Regex("<[^>]*>"), "")).trim()
    val from = "0123456789+-=()n"
    val to = if (up) "⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ⁿ" else "₀₁₂₃₄₅₆₇₈₉₊₋₌₍₎ₙ"
    if (text.all { it in from }) return text.map { to[from.indexOf(it)] }.joinToString("")
    return (if (up) "^" else "_") + if (text.length == 1) text else "($text)"
  }

  private val formula = Regex("\\$\\$[\\s\\S]+?\\$\\$|\\$[^\\s$](?:[^$\\n]*[^\\s$])?\\$(?!\\d)")
  private val paired = Regex("([*_`~])[^\\n]*?\\1")
  private val sign = Regex("_{4,}|[*_`~]")

  /** Anki text is no Markdown: `2*3*4` and `__init__` keep their signs. */
  private fun escapeMarkdown(text: String): String {
    if (text.none { it in "*_`~" }) return text
    fun escaped(s: String) = if (paired.containsMatchIn(s)) sign.replace(s) { if (it.value.length > 1) it.value else "\\" + it.value } else s
    val out = StringBuilder()
    var at = 0
    for (m in formula.findAll(text)) { out.append(escaped(text.substring(at, m.range.first))).append(m.value); at = m.range.last + 1 }
    return out.append(escaped(text.substring(at))).toString()
  }

  private fun collapse(text: String): String =
    text.replace(Regex("[ \\t]*\\n[ \\t]*"), "\n").replace(Regex("\\n{3,}"), "\n\n").replace(Regex("[ \\t]{2,}"), " ").trim()
}
