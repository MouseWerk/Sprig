package com.mousewerk.sprig

import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.CardPair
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

  @Test fun syncWithTheApp() {
    val screen = System.getenv("SPRIG_SCREEN"); val port = System.getenv("SPRIG_PORT")?.toIntOrNull(); assumeTrue(screen != null && port != null)
    val i = DeviceSync.Invitation.parse(codeOnScreen(File(screen!!).readBytes()))!!
    val home = File(System.getenv("SPRIG_HOME")!!).also { it.mkdirs() }
    val files = FileStore(home); val store = Store(JdbcSql(File(home, "peer.db").path), files, Prefs(Prefs.Memory()))
    if (store.decks.isEmpty()) { files.images.mkdirs(); File(files.images, "peer.png").writeBytes(ByteArray(900_000) { (it * 31).toByte() }); store.createDeck("From the other device", cards = listOf(CardPair("Hello ![img](cardimg/peer.png)", "there"))) }
    val s = SyncSession(store, SyncMemory(File(home, "memory")), "Test peer", "3.1.0")
    s.join(i.copy(host = "127.0.0.1", port = port!!))
    File(System.getenv("SPRIG_OUT")!!).writeText("${s.phase}\n" + store.decks.joinToString("\n") { "${it.name}: ${store.cards(it.id).size}" } + "\n" + store.documents.joinToString("\n") { "${it.name} ${File(files.library, it.fileName).length()}" } + "\n" + store.tracks.joinToString("\n") { "${it.name} ${File(files.audio, it.fileName).length()}" })
    assertTrue("${s.phase}", s.phase is SyncSession.Phase.Done)
  }

  /** The other way round: this side shows the code (written to SPRIG_CODE), the app on the emulator pastes it. */
  @Test fun hostForTheApp() {
    val code = System.getenv("SPRIG_CODE"); assumeTrue(code != null)
    val home = File(System.getenv("SPRIG_HOME")!!).also { it.mkdirs() }
    val files = FileStore(home); val store = Store(JdbcSql(File(home, "peer.db").path), files, Prefs(Prefs.Memory()))
    if (store.decks.isEmpty()) store.createDeck("From the hosting peer", cards = listOf(CardPair("Hello", "there")))
    val s = SyncSession(store, SyncMemory(File(home, "memory")), "Hosting peer", "3.1.0")
    // How the emulator reaches the Mac
    s.host("10.0.2.2"); File(code!!).writeText(s.invitation!!.text)
    val end = System.currentTimeMillis() + 150_000
    while (s.phase !is SyncSession.Phase.Done && s.phase !is SyncSession.Phase.Failed && System.currentTimeMillis() < end) Thread.sleep(100)
    File(System.getenv("SPRIG_OUT")!!).writeText("${s.phase}\n" + store.decks.joinToString("\n") { "${it.name}: ${store.cards(it.id).size}" })
    assertTrue("${s.phase}", s.phase is SyncSession.Phase.Done); s.stop()
  }
}
