package com.mousewerk.sprig.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64

/** The content of a file inside a backup: in memory when small, else still in its text form in a temporary file. */
class Blob(private val text: String?, private val file: File?, private val base64: Boolean) {
  fun open(): InputStream {
    val raw = file?.inputStream()?.buffered() ?: text!!.byteInputStream()
    return if (base64) Base64.getMimeDecoder().wrap(raw) else raw
  }
  fun bytes() = open().use { it.readBytes() }

  companion object {
    fun of(value: String, base64: Boolean) = Spill.file(value).let { Blob(if (it == null) value else null, it, base64) }
  }
}

/** File contents inside a backup: base64, as Swift writes `Data`. */
object Base64Bytes : KSerializer<Blob> {
  override val descriptor = PrimitiveSerialDescriptor("Base64Bytes", PrimitiveKind.STRING)
  override fun serialize(encoder: Encoder, value: Blob) = encoder.encodeString(Base64.getEncoder().encodeToString(value.bytes()))
  override fun deserialize(decoder: Decoder): Blob = Blob.of(decoder.decodeString(), true)
}

/**
 * Backups may be several hundred megabytes, more than an app may hold in
 * memory. This copies the JSON without the long texts under "files": each of
 * those goes into a file of its own and leaves only a short mark.
 */
object Spill {
  private const val LIMIT = 1024
  private val folder = ThreadLocal<File?>()
  private val mark = Regex("spill:(\\d+)")

  internal fun file(value: String): File? = folder.get()?.let { d -> mark.matchEntire(value)?.let { File(d, it.groupValues[1]) } }?.takeIf { it.isFile }

  /** Runs [work] with the marks of [dir] readable. */
  fun <T> reading(dir: File, work: () -> T): T { folder.set(dir); try { return work() } finally { folder.remove() } }

  fun slim(input: InputStream, dir: File): ByteArray {
    dir.mkdirs()
    val out = ByteArrayOutputStream()
    val s = input.buffered(256 * 1024)
    var depth = 0; var top = ""; var last = ""; var value = false; var count = 0
    while (true) {
      val b = s.read()
      if (b < 0) break
      when (b.toChar()) {
        '{', '[' -> { depth++; value = false; out.write(b) }
        '}', ']' -> { depth--; value = false; out.write(b) }
        ':' -> { if (depth == 1) top = last; value = true; out.write(b) }
        ',' -> { value = false; out.write(b) }
        '"' -> {
          val text = LongText(if (value && depth > 1 && top == "files") File(dir, "$count") else null)
          text.use { readString(s, it) }
          if (text.spilled) out.write("\"spill:${count++}\"".toByteArray())
          else { out.write('"'.code); text.raw.writeTo(out); out.write('"'.code); if (depth == 1) last = text.raw.toString("UTF-8") }
        }
        else -> out.write(b)
      }
    }
    return out.toByteArray()
  }

  /** Collects a text as written and as meant; past the limit only what is meant goes on, into the file. */
  private class LongText(private val file: File?) : AutoCloseable {
    val raw = ByteArrayOutputStream()
    private var meant: OutputStream = ByteArrayOutputStream()
    private var size = 0
    val spilled get() = meant !is ByteArrayOutputStream
    fun raw(b: Int) { if (!spilled) raw.write(b) }
    fun meant(b: Int) {
      if (file == null) return
      meant.write(b)
      if (++size == LIMIT) { val small = meant as ByteArrayOutputStream; meant = file.outputStream().buffered(256 * 1024).also { small.writeTo(it) } }
    }
    fun meant(text: String) = text.toByteArray().forEach { meant(it.toInt()) }
    override fun close() = meant.close()
  }

  private fun readString(s: InputStream, to: LongText) {
    fun next(): Int { val b = s.read(); if (b < 0) throw java.io.EOFException("The backup ends in the middle"); return b }
    fun unit(): Char { var v = 0; repeat(4) { val h = next(); to.raw(h); v = v * 16 + Character.digit(h, 16) }; return v.toChar() }
    var high: Char? = null
    while (true) {
      val b = next()
      if (b == '"'.code) return
      to.raw(b)
      if (b != '\\'.code) { to.meant(b); continue }
      val e = next(); to.raw(e)
      when (e.toChar()) {
        'n' -> to.meant('\n'.code); 't' -> to.meant('\t'.code); 'r' -> to.meant('\r'.code); 'b' -> to.meant(8); 'f' -> to.meant(12)
        'u' -> { val c = unit(); if (c.isHighSurrogate()) high = c else { to.meant(if (c.isLowSurrogate() && high != null) "$high$c" else "$c"); high = null } }
        else -> to.meant(e)
      }
    }
  }
}
