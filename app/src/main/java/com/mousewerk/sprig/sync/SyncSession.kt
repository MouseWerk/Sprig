package com.mousewerk.sprig.sync

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mousewerk.sprig.data.MarkStore
import com.mousewerk.sprig.data.SprigJson
import com.mousewerk.sprig.data.Store
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/** One HTTP message over a plain connection: all the device sync needs. The bodies are sealed, so this layer only moves bytes. */
object SyncWire {
  const val BODY_LIMIT = 64 * 1024 * 1024
  class StatusException(val status: Int) : IOException("Status $status")
  class Message(val start: String, val headers: Map<String, String>, val body: ByteArray)

  fun read(input: InputStream): Message {
    val head = ByteArrayOutputStream()
    var ends = 0
    while (ends < 4) {
      val b = input.read()
      if (b < 0) throw EOFException()
      head.write(b)
      ends = if (b == "\r\n\r\n"[ends].code) ends + 1 else if (b == '\r'.code) 1 else 0
      if (head.size() > 64 * 1024) throw StatusException(400)
    }
    val lines = head.toByteArray().decodeToString().trimEnd().split("\r\n")
    val headers = lines.drop(1).mapNotNull { l -> l.indexOf(':').takeIf { it > 0 }?.let { l.take(it).trim().lowercase() to l.substring(it + 1).trim() } }.toMap()
    val length = (headers["content-length"] ?: "0").toLongOrNull()?.takeIf { it >= 0 } ?: throw StatusException(400)
    if (length > BODY_LIMIT) throw StatusException(413)
    val body = ByteArray(length.toInt())
    var at = 0
    while (at < body.size) { val n = input.read(body, at, body.size - at); if (n < 0) throw EOFException(); at += n }
    return Message(lines[0], headers, body)
  }

  fun respond(socket: Socket, status: Int, body: ByteArray = ByteArray(0)) {
    val reason = mapOf(200 to "OK", 400 to "Bad Request", 403 to "Forbidden", 404 to "Not Found", 409 to "Conflict", 413 to "Content Too Large", 507 to "Insufficient Storage")[status] ?: "Error"
    val out = socket.getOutputStream()
    out.write("HTTP/1.1 $status $reason\r\nContent-Type: application/octet-stream\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
    out.write(body)
    out.flush()
  }

  /** One sealed request to the host and its opened answer. */
  fun call(to: DeviceSync.Invitation, path: String, body: ByteArray, timeout: Int = 60_000, opened: (Socket) -> Unit = {}): ByteArray {
    val id = UUID.randomUUID().toString()
    val sealed = DeviceSync.seal(body, to.key, true, path, id)
    Socket().use { s ->
      opened(s)
      s.connect(InetSocketAddress(to.host, to.port), 10_000)
      s.soTimeout = timeout
      val out = s.getOutputStream()
      out.write(("POST $path HTTP/1.1\r\nHost: ${to.host}:${to.port}\r\nX-Sprig-Id: $id\r\nContent-Type: application/octet-stream\r\nContent-Length: ${sealed.size}\r\nConnection: close\r\n\r\n").toByteArray())
      out.write(sealed)
      out.flush()
      val answer = read(s.getInputStream().buffered())
      val status = answer.start.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
      if (status != 200) throw StatusException(status)
      return DeviceSync.unseal(answer.body, to.key, false, path, id)
    }
  }
}

/** The device sync, both ends of it: the host shows a code and answers, the guest scans it and leads through the steps of the protocol. */
class SyncSession(private val store: Store, private val memory: SyncMemory, private val deviceName: String, private val app: String, private val pdfs: PdfSync = PdfSync(MarkStore(store.files), memory), private val platform: String = "android", /** Runs database work where the store expects it. */ private val onStore: (() -> Unit) -> Unit = { it() }) {
  sealed interface Phase {
    data object Idle : Phase
    data object Waiting : Phase
    data class Working(val device: String, val files: Int, val total: Int) : Phase
    data class Done(val device: String, val summary: DeviceSync.Summary, /** PDFs with marks that go over with the next sync. */ val waiting: Int = 0) : Phase
    data class Failed(val problem: Problem) : Phase
  }
  enum class Problem { NO_WIFI, UNREACHABLE, WRONG_CODE, OTHER_VERSION, NO_SPACE, BROKEN }

  var phase by mutableStateOf<Phase>(Phase.Idle); private set
  var invitation by mutableStateOf<DeviceSync.Invitation?>(null); private set

  /** A host that hears nothing for this long (ms) during a sync gives up; the guest leads, so only its silence tells that it is gone. */
  var silence = 120_000L

  /** Everything of one run; a stopped run changes nothing any more. */
  private inner class Run {
    @Volatile var live = true
    var server: ServerSocket? = null
    val sockets: MutableSet<Socket> = Collections.synchronizedSet(HashSet())
    val seen = HashSet<String>()
    var wrong = 0
    var guest = ""
    var summary: DeviceSync.Summary? = null
    var peer = ""
    /** What the host held before the first round, and the files both have at the end. */
    var before: DeviceSync.Snapshot? = null
    var result: List<DeviceSync.SFile> = emptyList()
    fun offers(k: DeviceSync.FileKey) = result.any { it.key == k }
    val expected = HashMap<DeviceSync.FileKey, DeviceSync.SFile>()
    var total = 0
    var received = 0
    var waiting = 0
    @Volatile var heard = System.nanoTime()
    @Volatile var busy = false
    fun show(p: Phase) { if (live) phase = p }
    fun close() { live = false; runCatching { server?.close() }; synchronized(sockets) { sockets.toList() }.forEach { runCatching { it.close() } } }
  }
  private var run: Run? = null

  private val device get() = DeviceSync.Device(memory.deviceId, deviceName, platform, app)

  /** After everything was deleted: the next sync is a first one, from a new device. */
  fun forget() = memory.belongTo(store.installation)

  fun stop() { run?.close(); run = null; invitation = null; phase = Phase.Idle }

  // Host

  /** Opens the server and makes a new code. */
  fun host(address: String?) {
    stop()
    try { memory.belongTo(store.installation); memory.deviceId } catch (e: Exception) { phase = Phase.Failed(problem(e)); return }
    if (address == null) { phase = Phase.Failed(Problem.NO_WIFI); return }
    val r = Run()
    run = r
    val server = listOf(PORT, 0).firstNotNullOfOrNull { port -> runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(port)) } }.getOrNull() }
    if (server == null) { phase = Phase.Failed(Problem.BROKEN); return }
    r.server = server
    val key = DeviceSync.newKey()
    invitation = DeviceSync.Invitation(address, server.localPort, key, memory.deviceId, deviceName)
    phase = Phase.Waiting
    thread(name = "sync-watch", isDaemon = true) {
      while (r.live) {
        Thread.sleep(minOf(1000L, silence / 4))
        if (!r.busy && phase is Phase.Working && System.nanoTime() - r.heard > silence * 1_000_000) { r.show(Phase.Failed(Problem.UNREACHABLE)); r.close() }
      }
    }
    val pool = Executors.newFixedThreadPool(4)
    thread(name = "sync-host", isDaemon = true) {
      while (r.live) {
        val s = try { server.accept() } catch (e: IOException) { break }
        r.sockets += s
        pool.execute {
          try {
            s.soTimeout = 60_000
            answer(r, s, key)
          } catch (_: Exception) { /* the other side hung up */ } finally { r.sockets -= s; runCatching { s.close() } }
        }
      }
      pool.shutdown()
    }
  }

  private fun answer(r: Run, s: Socket, key: ByteArray) {
    val m = try { SyncWire.read(s.getInputStream().buffered()) } catch (e: SyncWire.StatusException) { return SyncWire.respond(s, e.status) }
    val parts = m.start.split(' ')
    val id = m.headers["x-sprig-id"]
    if (parts.size != 3 || parts[0] != "POST" || id.isNullOrEmpty()) return SyncWire.respond(s, 400)
    val path = parts[1]
    if (path !in PATHS) return SyncWire.respond(s, 404)
    // One request at a time: the steps build on each other
    synchronized(r) {
      if (!r.live) return
      val body = if (r.seen.add(id)) runCatching { DeviceSync.unseal(m.body, key, true, path, id) }.getOrNull() else null
      if (body == null) {
        r.wrong++
        SyncWire.respond(s, 403)
        if (r.wrong >= WRONG_LIMIT) { r.show(Phase.Failed(Problem.WRONG_CODE)); r.close() }
        return
      }
      r.busy = true
      val result = try {
        when (path) {
          PATHS[0] -> exchange(r, body)
          PATHS[1] -> {
            val get = SprigJson.standard.decodeFromString(DeviceSync.Get.serializer(), body.decodeToString())
            val k = DeviceSync.FileKey(get.kind, get.name)
            // Only files of this sync, never anything else from the app's folders
            if (!r.offers(k)) throw SyncWire.StatusException(404)
            DeviceSync.read(store.files, k, get.offset)
          }
          PATHS[2] -> takeFile(r, body)
          else -> { finish(r); OK }
        }
      } catch (e: SyncWire.StatusException) { return SyncWire.respond(s, e.status)
      } catch (e: Exception) {
        if (phase is Phase.Working) r.show(Phase.Failed(if (isFull(e)) Problem.NO_SPACE else Problem.BROKEN))
        return SyncWire.respond(s, if (isFull(e)) 507 else 400)
      } finally { r.heard = System.nanoTime(); r.busy = false }
      SyncWire.respond(s, 200, DeviceSync.seal(result, key, false, path, id))
      if (path == PATHS[3]) r.show(Phase.Done(r.guest, r.summary ?: DeviceSync.Summary(), r.waiting))
    }
  }

  /** Only the rows are read where the store lives; the files are hashed on this thread. */
  private fun snapshot(): DeviceSync.Snapshot {
    lateinit var rows: Pair<DeviceSync.Snapshot, Set<DeviceSync.FileKey>>
    onStoreOrThrow { rows = store.deviceRows() }
    pdfs.prepare(rows.second.filter { it.kind == "library" }.map { it.name })
    return rows.first.copy(files = DeviceSync.describe(store.files, rows.second, pdfs::sha))
  }

  /** Marks that can't go into their PDF stay on this device; the screen names it. Not for the main thread. */
  fun stuckMarks(names: Collection<String>): Boolean = runCatching { pdfs.stuck(names).isNotEmpty() }.getOrDefault(false)

  /** Puts a part of a file in its place; a PDF's marks are joined with the ones made here. */
  private fun take(peer: String, part: ByteArray, from: Int, f: DeviceSync.SFile, offset: Long) =
    DeviceSync.write(store.files, part, from, f, offset, if (f.kind == "library") { temp, target -> pdfs.receive(peer, f, temp, target) } else null)

  /** Both devices hold [files] now. What can't be noted down only means that nothing counts as deleted next time. */
  private fun agree(peer: String, files: List<DeviceSync.SFile>): Int {
    val names = files.filter { it.kind == "library" }.map { it.name }
    runCatching { pdfs.agreed(peer, files); memory.keepShared(peer, names) }
    return runCatching { pdfs.pending(names) }.getOrDefault(0)
  }

  /** The guest has fetched everything. */
  private fun finish(r: Run) { if (r.peer.isNotEmpty()) r.waiting = agree(r.peer, r.result.filter { it.key !in r.expected }) }

  private fun onStoreOrThrow(work: () -> Unit) {
    var failure: Throwable? = null
    onStore { runCatching(work).onFailure { failure = it } }
    failure?.let { throw it }
  }

  private fun exchange(r: Run, body: ByteArray): ByteArray {
    val request = SprigJson.standard.decodeFromString(DeviceSync.Exchange.serializer(), body.decodeToString())
    if (request.protocol != DeviceSync.VERSION) throw SyncWire.StatusException(409)
    r.guest = request.device.name
    r.show(Phase.Working(r.guest, 0, 0))
    val again = r.before != null && r.peer == request.device.id
    if (!again) pdfs.begin()
    val mine = snapshot().let { it.copy(files = pdfs.asHost(request.device.id, it.files, request.snapshot.files)) }
    if (!again) { memory.keepBefore(mine); r.before = mine }
    r.peer = request.device.id
    val result = DeviceSync.merge(memory.base(request.device.id)?.common(request.baseId), mine, request.snapshot)
    // What was done since [mine] was read stays: applying touches only what differs from it
    onStoreOrThrow { if (!r.live) throw IOException("Stopped"); store.applySync(result, mine) }
    val syncId = UUID.randomUUID().toString()
    memory.remember(DeviceSync.Base(syncId, DeviceSync.shared(result, request.device.app), request.snapshot, request.baseId), request.device.id)
    val have = mine.files.associate { it.key to it.sha256 }
    val missing = result.files.filter { have[it.key] != it.sha256 }
    r.expected.clear()
    missing.associateByTo(r.expected) { it.key }
    r.result = result.files
    r.received = 0
    r.total = missing.size
    r.summary = DeviceSync.Summary.of(r.before!!, result, if (again) r.summary?.files ?: 0 else 0)
    r.show(Phase.Working(r.guest, 0, r.total))
    return SprigJson.standard.encodeToString(DeviceSync.Merged.serializer(), DeviceSync.Merged(DeviceSync.VERSION, device, syncId, result, missing.map { it.key })).toByteArray()
  }

  private fun takeFile(r: Run, body: ByteArray): ByteArray {
    if (body.size < 5) throw SyncWire.StatusException(400)
    val length = (0..3).fold(0) { n, i -> (n shl 8) or (body[i].toInt() and 0xFF) }
    if (length !in 1..16_384 || body.size < 4 + length) throw SyncWire.StatusException(400)
    val put = SprigJson.standard.decodeFromString(DeviceSync.Put.serializer(), body.decodeToString(4, 4 + length))
    val k = DeviceSync.FileKey(put.kind, put.name)
    val file = r.expected[k]?.takeIf { it.sha256 == put.sha256 && it.size == put.total } ?: throw SyncWire.StatusException(400)
    take(r.peer, body, 4 + length, file, put.offset)
    if (put.offset + body.size - 4 - length == put.total) {
      r.expected -= k
      r.received++
      r.summary = r.summary?.let { it.copy(files = it.files + 1) }
      r.show(Phase.Working(r.guest, r.received, r.total))
    }
    return OK
  }

  // Guest

  /** Runs the whole sync; call it off the main thread. */
  fun join(to: DeviceSync.Invitation) {
    stop()
    val r = Run()
    run = r
    r.show(Phase.Working(to.name, 0, 0))
    fun call(path: String, body: ByteArray, timeout: Int = 60_000) = SyncWire.call(to, path, body, timeout) { r.sockets.clear(); r.sockets += it; if (!r.live) throw IOException("Stopped") }
    try {
      memory.belongTo(store.installation)
      pdfs.begin()
      var total = 0
      var moved = 0
      var files = 0
      fun show(name: String) = r.show(Phase.Working(name, moved, total))

      /** One exchange with its files. [told] is what the host hears of ours, which isn't always what is there. */
      fun round(mine: DeviceSync.Snapshot, told: List<DeviceSync.SFile>): DeviceSync.Merged {
        val request = DeviceSync.Exchange(DeviceSync.VERSION, device, memory.base(to.device)?.syncId, mine.copy(files = told))
        val merged = SprigJson.standard.decodeFromString(DeviceSync.Merged.serializer(),
          call(PATHS[0], SprigJson.standard.encodeToString(DeviceSync.Exchange.serializer(), request).toByteArray(), 180_000).decodeToString())
        if (merged.protocol != DeviceSync.VERSION) throw SyncWire.StatusException(409)
        val have = mine.files.associate { it.key to it.sha256 }
        val said = told.associateBy { it.key }
        val sending = merged.wanted.mapNotNull { k -> said[k]?.takeIf { it.sha256 == have[k] } }
        val fetching = merged.result.files.filter { it.sha256 != have[it.key] && it.sha256 != said[it.key]?.sha256 }
        total += sending.size + fetching.size
        show(merged.device.name)
        for (f in sending) {
          var offset = 0L
          do {
            val part = DeviceSync.read(store.files, f.key, offset)
            if (part.isEmpty() && f.size > 0) throw IOException("File changed")
            val head = SprigJson.standard.encodeToString(DeviceSync.Put.serializer(), DeviceSync.Put(f.kind, f.name, offset, f.size, f.sha256, f.modifiedAt)).toByteArray()
            call(PATHS[2], byteArrayOf((head.size shr 24).toByte(), (head.size shr 16).toByte(), (head.size shr 8).toByte(), head.size.toByte()) + head + part)
            offset += part.size
          } while (offset < f.size)
          runCatching { pdfs.agreed(to.device, listOf(f)) }
          moved++
          show(merged.device.name)
        }
        // A cancelled run applies nothing any more, even if its answer still came
        onStoreOrThrow { if (!r.live) throw IOException("Stopped"); store.applySync(merged.result, mine) }
        memory.remember(DeviceSync.Base(merged.syncId, merged.result), merged.device.id)
        for (f in fetching) {
          var offset = 0L
          do {
            val part = call(PATHS[1], SprigJson.standard.encodeToString(DeviceSync.Get.serializer(), DeviceSync.Get(f.kind, f.name, offset)).toByteArray())
            if (part.isEmpty() && f.size > 0) throw IOException("File changed")
            take(to.device, part, 0, f, offset)
            offset += part.size
          } while (offset < f.size)
          moved++
          files++
          show(merged.device.name)
        }
        return merged
      }

      val mine = snapshot()
      memory.keepBefore(mine)
      var merged = round(mine, pdfs.asGuest(to.device, mine.files))
      // Whatever the host had changed is here now; PDFs with marks from this device follow
      val news = pdfs.news(merged.result.files)
      if (news.isNotEmpty()) { val now = snapshot(); merged = round(now, pdfs.again(now.files, merged.result.files, news)) }
      val waiting = agree(to.device, merged.result.files)
      runCatching { call(PATHS[3], "{}".toByteArray(), 15_000) }
      r.show(Phase.Done(merged.device.name, DeviceSync.Summary.of(mine, merged.result, files), waiting))
    } catch (e: Exception) { r.show(Phase.Failed(problem(e))) }
  }

  private fun isFull(e: Throwable): Boolean = generateSequence(e) { it.cause }.any { "ENOSPC" in it.message.orEmpty() || "No space left" in it.message.orEmpty() || "database or disk is full" in it.message.orEmpty() || "disk I/O error" in it.message.orEmpty() }

  private fun problem(e: Exception): Problem = when {
    isFull(e) -> Problem.NO_SPACE
    e is SyncWire.StatusException -> when (e.status) { 403 -> Problem.WRONG_CODE; 409 -> Problem.OTHER_VERSION; 507 -> Problem.NO_SPACE; else -> Problem.BROKEN }
    e is java.net.SocketException || e is java.net.SocketTimeoutException || e is EOFException -> Problem.UNREACHABLE
    else -> Problem.BROKEN
  }

  companion object {
    const val PORT = 8766
    private const val WRONG_LIMIT = 20
    private val OK = """{"ok":true}""".toByteArray()
    val PATHS = listOf("/sync/v1/exchange", "/sync/v1/file/get", "/sync/v1/file/put", "/sync/v1/done")
  }
}
