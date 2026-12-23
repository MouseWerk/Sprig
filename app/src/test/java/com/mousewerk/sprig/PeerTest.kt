package com.mousewerk.sprig

import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import com.mousewerk.sprig.sync.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The other device in a real sync with an app on an emulator. Runs only by
 * hand: SPRIG_SCREEN is a raw `adb exec-out screencap` of the shown code,
 * SPRIG_PORT a port forwarded to the one in the code.
 */
class PeerTest {
  private fun codeOnScreen(raw: ByteArray): String {
    val b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN); val w = b.getInt(0); val h = b.getInt(4); val head = raw.size - w * h * 4
    val pixels = IntArray(w * h) { i -> val at = head + i * 4; (0xFF shl 24) or ((raw[at].toInt() and 255) shl 16) or ((raw[at + 1].toInt() and 255) shl 8) or (raw[at + 2].toInt() and 255) }
    return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, h, pixels))), mapOf(DecodeHintType.TRY_HARDER to true)).text
  }

  @Test fun readTheCode() {
    val screen = System.getenv("SPRIG_SCREEN"); assumeTrue(screen != null)
    val i = DeviceSync.Invitation.parse(codeOnScreen(File(screen!!).readBytes()))!!
    File(System.getenv("SPRIG_OUT")!!).writeText("${i.host} ${i.port}")
  }

  /** What the PDFs of this side hold; SPRIG_MARK first deletes the pen lines on the first page and draws one with a marker, as if done here. */
  /** SPRIG_PHONE: this side handles PDFs like the iOS app 3.1.0. */
  private val phone = System.getenv("SPRIG_PHONE") != null
  private fun mark(files: FileStore, store: Store, marks: MarkStore) {
    if (System.getenv("SPRIG_MARK") == null) return
    if (phone) {
      for (d in store.documents) { val f = File(files.library, d.fileName); val to = File(files.root, "new.pdf"); assertTrue(PdfMarks.write(f, mapOf(0 to listOf(PdfMark("pen", 0x3B82D6, 0.01f, listOf(0.1f, 1.2f, 0.9f, 1.25f)))), to)); to.copyTo(f, true); f.setLastModified(System.currentTimeMillis()); to.delete() }
      return
    }
    for (d in store.documents) marks.update(d.fileName) { m -> val old = m.pages[0].orEmpty(); m.edit(0, old, old.filter { it.kind != "pen" } + Stroke("marker", "#0000FF", 0.02f, listOf(0.1f, 1f, 0.5f, 1.1f, 0.9f, 1f)) + Stroke("underline", "#2E7D5B", 0f, listOf(0.1f, 0.4f, 0.6f, 0.43f), "", "from the peer")) }
  }
  private fun told(files: FileStore, store: Store) = store.documents.joinToString("\n") { d -> val f = File(files.library, d.fileName); "${FileStore.sha256(f).take(12)} ${PdfMarks.content(f)?.own?.map { (p, l) -> l.map { "$p ${it.kind} ${Marks.hex(it.color)} ${it.note}" } }}" }

  @Test fun syncWithTheApp() {
    val screen = System.getenv("SPRIG_SCREEN"); val port = System.getenv("SPRIG_PORT")?.toIntOrNull(); assumeTrue(screen != null && port != null)
    val i = DeviceSync.Invitation.parse(codeOnScreen(File(screen!!).readBytes()))!!
    val home = File(System.getenv("SPRIG_HOME")!!).also { it.mkdirs() }
    val files = FileStore(home); val store = Store(JdbcSql(File(home, "peer.db").path), files, Prefs(Prefs.Memory()))
    if (store.decks.isEmpty()) { files.images.mkdirs(); File(files.images, "peer.png").writeBytes(ByteArray(900_000) { (it * 31).toByte() }); store.createDeck("From the other device", cards = listOf(CardPair("Hello ![img](cardimg/peer.png)", "there"))) }
    val marks = MarkStore(files); mark(files, store, marks); val memory = SyncMemory(File(home, "memory"))
    val s = SyncSession(store, memory, "Test peer", "3.1.0", if (phone) PlainPdfs(marks, memory) else PdfSync(marks, memory))
    s.join(i.copy(host = "127.0.0.1", port = port!!))
    File(System.getenv("SPRIG_OUT")!!).writeText("${s.phase}\n${told(files, store)}\n" + store.decks.joinToString("\n") { "${it.name}: ${store.cards(it.id).size}" } + "\n" + store.documents.joinToString("\n") { "${it.name} ${File(files.library, it.fileName).length()}" } + "\n" + store.tracks.joinToString("\n") { "${it.name} ${File(files.audio, it.fileName).length()}" })
    assertTrue("${s.phase}", s.phase is SyncSession.Phase.Done)
  }

  /** The other way round: this side shows the code (written to SPRIG_CODE), the app on the emulator pastes it. */
  @Test fun hostForTheApp() {
    val code = System.getenv("SPRIG_CODE"); assumeTrue(code != null)
    val home = File(System.getenv("SPRIG_HOME")!!).also { it.mkdirs() }
    val files = FileStore(home); val store = Store(JdbcSql(File(home, "peer.db").path), files, Prefs(Prefs.Memory()))
    if (store.decks.isEmpty()) store.createDeck("From the hosting peer", cards = listOf(CardPair("Hello", "there")))
    val marks = MarkStore(files); mark(files, store, marks); val memory = SyncMemory(File(home, "memory"))
    val s = SyncSession(store, memory, "Hosting peer", "3.1.0", if (phone) PlainPdfs(marks, memory) else PdfSync(marks, memory))
    // How the emulator reaches the Mac
    s.host("10.0.2.2"); File(code!!).writeText(s.invitation!!.text)
    val end = System.currentTimeMillis() + 150_000
    while (s.phase !is SyncSession.Phase.Done && s.phase !is SyncSession.Phase.Failed && System.currentTimeMillis() < end) Thread.sleep(100)
    File(System.getenv("SPRIG_OUT")!!).writeText("${s.phase}\n${told(files, store)}\n" + store.decks.joinToString("\n") { "${it.name}: ${store.cards(it.id).size}" })
    assertTrue("${s.phase}", s.phase is SyncSession.Phase.Done); s.stop()
  }
}
