package com.mousewerk.sprig.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mousewerk.sprig.data.FileStore
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.Strings
import kotlinx.coroutines.launch
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.Collections
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * A small web server in the own Wi-Fi: a computer opens the page, types the
 * code shown here and drops files. It runs only while its screen is open.
 */
class WebUpload(private val m: AppModel) {
  class Received(val name: String, val message: String, val ok: Boolean)

  var address by mutableStateOf<String?>(null); private set
  var code by mutableStateOf(""); private set
  val received = mutableStateListOf<Received>()

  /** Closed because nobody came for a while. */
  var resting by mutableStateOf(false); private set
  private var server: ServerSocket? = null
  private val sockets: MutableSet<Socket> = Collections.synchronizedSet(HashSet())
  private var wrong = 0
  private var lockedUntil = 0L

  fun start(): Boolean {
    stop()
    val host = wifiAddress(m.context) ?: return false
    val s = listOf(PORT, 0).firstNotNullOfOrNull { port -> runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(InetAddress.getByName(host), port)) } }.getOrNull() } ?: return false
    server = s
    resting = false
    synchronized(this) { newCode(); lockedUntil = 0 }
    received.clear()
    address = "http://$host:${s.localPort}"
    val pool = Executors.newFixedThreadPool(4)
    thread(name = "web-upload", isDaemon = true) {
      s.soTimeout = 15_000
      var visited = System.nanoTime()
      while (!s.isClosed) {
        val c = try { s.accept() } catch (_: java.net.SocketTimeoutException) {
          // Nobody leaves the door open for long
          if (sockets.isNotEmpty()) visited = System.nanoTime()
          if (System.nanoTime() - visited > IDLE_MINUTES * 60_000_000_000L) { m.scope.launch { if (server === s) { stop(); resting = true } }; break }
          continue
        } catch (_: Exception) { break }
        visited = System.nanoTime()
        sockets += c
        pool.execute { try { c.use(::answer) } catch (_: Throwable) { /* gone, or a file too large for the memory */ } finally { sockets -= c } }
      }
      pool.shutdown()
    }
    return true
  }

  fun stop() {
    runCatching { server?.close() }
    server = null
    synchronized(sockets) { sockets.toList() }.forEach { runCatching { it.close() } }
    address = null
  }

  private fun newCode() { code = "%06d".format(java.util.Locale.ROOT, SecureRandom().nextInt(1_000_000)); wrong = 0 }

  /** 200, 403 or 429. Five wrong codes make a new one and half a minute's wait. */
  @Synchronized private fun check(given: String?): Int {
    val now = System.currentTimeMillis()
    if (now < lockedUntil) return 429
    if (given == code) { wrong = 0; return 200 }
    if (++wrong >= 5) { newCode(); lockedUntil = now + 30_000; return 429 }
    return 403
  }

  private fun answer(s: Socket) {
    s.soTimeout = 30_000
    val input = s.getInputStream().buffered()
    val lines = head(input) ?: return reply(s, 400, "Bad request")
    val (method, path) = lines.first().split(' ').let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "").substringBefore('?') }
    val headers = lines.drop(1).associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':', "").trim() }
    val length = headers["content-length"]?.toLongOrNull() ?: 0
    when {
      method == "GET" && (path == "/" || path == "/index.html") -> {
        val page = WebUpload::class.java.getResource("/upload.html")!!.readText().replace("{{lang}}", Strings.locale.language)
        reply(s, 200, page, "text/html; charset=utf-8")
      }
      method == "POST" && path == "/code" -> check(headers["x-code"]).let { reply(s, it, refusal(it)) }
      method == "POST" && path == "/upload" -> {
        val ok = check(headers["x-code"])
        if (ok != 200) return refuse(s, input, ok, refusal(ok))
        val name = runCatching { URLDecoder.decode((headers["x-filename"] ?: "").replace("+", "%2B"), "UTF-8") }.getOrDefault("").substringAfterLast('/').substringAfterLast('\\')
        if (fileKind(name) == FileKind.UNKNOWN) return refuse(s, input, 415, "Sprig takes decks (.sprig, CSV, Anki), PDFs and audio files")
        if (length <= 0) return refuse(s, input, 400, "The file is empty")
        if (length > MAX) return refuse(s, input, 413, "File too large (300 MB max)")
        if (m.context.cacheDir.usableSpace < length * 2 + 20_000_000) return refuse(s, input, 507, "Not enough space on the device")
        val file = File(m.context.cacheDir, "upload-${UUID.randomUUID()}")
        try {
          var left = length
          file.outputStream().use { out ->
            val buffer = ByteArray(64 * 1024)
            while (left > 0) { val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt()); if (n < 0) break; out.write(buffer, 0, n); left -= n }
          }
          if (left > 0) return // The computer went away; half a file is no file
          val (text, good) = when (val r = m.importFile(file, FileStore.safeName(name, "file"))) {
            is Imported.NewDeck -> L("decksCreatedWithCards", "name" to r.deck.name, "cards" to r.cards) to true
            is Imported.Pdf -> L("uploadAddedToLibrary") to true
            is Imported.Sound -> L("uploadAddedToAudio") to true
            is Imported.Failed -> r.message to false
          }
          m.scope.launch { received.add(0, Received(name, text, good)); if (good) m.haptics.play(Haptics.Event.CORRECT) }
          reply(s, if (good) 200 else 422, text)
        } finally { file.delete() }
      }
      else -> reply(s, 404, "Not found")
    }
  }

  private fun refusal(status: Int) = when (status) { 200 -> "OK"; 403 -> "Wrong code"; else -> "Too many wrong codes, wait a moment" }

  /** Answers first, then drains a little, so the browser sees the reason instead of a broken connection. */
  private fun refuse(s: Socket, input: InputStream, status: Int, text: String) {
    reply(s, status, text)
    runCatching {
      s.shutdownOutput(); s.soTimeout = 2000
      val buffer = ByteArray(64 * 1024)
      var n = 0L
      while (n < 20_000_000) { val got = input.read(buffer); if (got < 0) break; n += got }
    }
  }

  private fun head(input: InputStream): List<String>? {
    val out = java.io.ByteArrayOutputStream()
    var end = 0
    while (end < 4) {
      val b = input.read()
      if (b < 0 || out.size() > 16_384) return null
      out.write(b)
      end = if (b == (if (end % 2 == 0) '\r'.code else '\n'.code)) end + 1 else if (b == '\r'.code) 1 else 0
    }
    return out.toString("UTF-8").trimEnd().split("\r\n").takeIf { it.isNotEmpty() && it[0].isNotEmpty() }
  }

  private fun reply(s: Socket, status: Int, text: String, type: String = "text/plain; charset=utf-8") {
    val body = text.toByteArray()
    s.getOutputStream().run {
      write("HTTP/1.1 $status ${if (status == 200) "OK" else "Error"}\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\nConnection: close\r\n\r\n".toByteArray())
      write(body); flush()
    }
  }

  companion object { const val IDLE_MINUTES = 10L; private const val PORT = 8765; private const val MAX = 300L * 1024 * 1024 }
}
