package com.mousewerk.sprig.data

import com.mousewerk.sprig.domain.CardText
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Where imported files live. The database keeps plain file names, relative to these folders. */
class FileStore(val root: File) {
  val library = File(root, "library")
  val audio = File(root, "audio")
  val images = File(root, "cardimg")

  /** Where the library keeps its small first pages; set by the app. */
  var covers: File? = null

  /** Everything that belongs to one PDF: itself, the marks on it and its cover. */
  fun ofDocument(name: String): List<File> = if (!isPlainName(name)) emptyList()
    else listOfNotNull(File(library, name), File(library, "$name.ink"), File(library, "$name.ink.next"), File(library, "$name.ink.damaged"), covers?.let { File(it, "$name.webp") })

  /** The folder of a sync or backup kind. */
  fun folder(kind: String): File? = when (kind) { "images" -> images; "library" -> library; "audio" -> audio; else -> null }

  private val sequence = AtomicInteger()

  /** Copies a stream into [folder] under a fresh name; returns it. */
  fun add(input: InputStream, name: String, folder: File, fallback: String): String {
    val file = "${UUID.randomUUID().toString().take(8).uppercase()}_${safeName(name, fallback)}"
    write(File(folder, file), input)
    return file
  }

  /** Saves a card's picture or sound under a fresh name; returns it. */
  fun addImage(data: ByteArray, originalName: String): String = addImage(data.inputStream(), originalName)

  fun addImage(input: InputStream, originalName: String): String {
    images.mkdirs()
    val ext = originalName.substringAfterLast('.', "").lowercase().takeIf { it in imageExtensions || it in soundExtensions } ?: "jpg"
    var file: File
    do { file = File(images, "${System.currentTimeMillis()}_${sequence.incrementAndGet()}.$ext") } while (file.exists())
    write(file, input)
    return file.name
  }

  /** Moves a finished recording to the card pictures; returns its name. */
  fun addRecording(from: File): String {
    val name = "${UUID.randomUUID()}.m4a"
    write(File(images, name), from.inputStream())
    return name
  }

  companion object {
    fun sha256(file: File): String {
      val d = java.security.MessageDigest.getInstance("SHA-256")
      file.inputStream().use { i -> val buf = ByteArray(1 shl 16); while (true) { val n = i.read(buf); if (n < 0) break; d.update(buf, 0, n) } }
      return d.digest().joinToString("") { "%02x".format(it) }
    }

    val imageExtensions = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "svg")

    val soundExtensions = setOf("m4a", "mp3", "wav", "aac", "flac", "ogg", "oga", "opus")
    fun isSound(name: String) = name.substringAfterLast('.', "").lowercase() in soundExtensions

    /** Writes next to the target and moves into place, so a full disk or a crash never leaves half a file. */
    fun write(target: File, input: InputStream) {
      target.parentFile?.mkdirs()
      val part = File(target.parentFile, ".${UUID.randomUUID()}.part")
      try {
        input.use { i -> part.outputStream().use { o -> i.copyTo(o); o.fd.sync() } }
        move(part, target)
      } finally { part.delete() }
    }

    /**
     * Puts a file in the place of another one, or fails and leaves both as they
     * were. (File.renameTo doesn't replace anything on Windows.)
     */
    fun move(from: File, to: File) {
      var tries = if (File.separatorChar == '\\') 6 else 1
      while (true) try {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        return
      } catch (e: IOException) {
        // On Windows a virus scanner may hold a new file for a moment
        if (--tries == 0) throw e
        Thread.sleep(50)
      }
    }

    /** Replaces characters file systems reject; at most 120 characters. */
    fun safeName(name: String, fallback: String): String =
      name.replace(Regex("[/\\\\:*?\"<>|\\p{Cntrl}]"), "_").trimStart('.').let { if (it.length > 120) it.take(100) + it.takeLast(20) else it }.trim().ifEmpty { fallback }

    fun isPlainName(name: String) = name.isNotEmpty() && '/' !in name && '\\' !in name && !name.startsWith(".") && '\u0000' !in name
  }
}

fun Card.imageFiles(): List<String> = CardText.imageFiles(question) + CardText.imageFiles(answer)
