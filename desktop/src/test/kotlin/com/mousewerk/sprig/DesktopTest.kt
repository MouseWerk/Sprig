package com.mousewerk.sprig

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.desktop.*
import com.mousewerk.sprig.domain.CardPair
import com.mousewerk.sprig.domain.Grade
import com.mousewerk.sprig.sync.DeviceSync
import com.mousewerk.sprig.sync.SyncMemory
import com.mousewerk.sprig.sync.SyncSession
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** What only the desktop has: its database, settings and QR code, and the sync between it and a phone. */
class DesktopTest {
  /** The computer: a database file on disk, reached the way the app does. */
  private class Computer(val root: File = tempDir()) {
    val files = FileStore(root)
    val prefs = Prefs(FilePrefs(File(root, "settings.json")))
    val store = Store(SavingSql(DesktopSql.open(File(root, "sprig.db")), DesktopSql::isStorage) {}, files, prefs)
    val session = SyncSession(store, SyncMemory(File(root, "sync")), "Büro & PC", "3.4.0", platform = "windows") { DesktopApp.onMain(it) }
  }
  private class Phone {
    val t = TestStore(); val store = t.store
    val session = SyncSession(store, SyncMemory(File(t.root, "memory")), "Phone", "3.4.0")
  }

  /** Draws the code as the window does and reads it from the picture, like a camera. */
  private fun scan(text: String): String {
    val code = qrCode(text); val cell = 6; val side = code.width * cell
    val pixels = IntArray(side * side) { i -> if (code[i % side / cell, i / side / cell]) 0xFF0C1814.toInt() else -1 }
    return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(side, side, pixels)))).text
  }

  private fun sync(host: SyncSession, guest: SyncSession): DeviceSync.Summary {
    host.host("127.0.0.1")
    guest.join(DeviceSync.Invitation.parse(scan(host.invitation!!.text))!!)
    val end = System.currentTimeMillis() + 5000
    while (host.phase !is SyncSession.Phase.Done && System.currentTimeMillis() < end) Thread.sleep(10)
    assertTrue("host ${host.phase}, guest ${guest.phase}", host.phase is SyncSession.Phase.Done && guest.phase is SyncSession.Phase.Done)
    host.stop()
    return (guest.phase as SyncSession.Phase.Done).summary
  }

  private fun texts(s: Store) = s.decks.sortedBy { it.name }.map { d -> d.name to s.cards(d.id).map { listOf(it.question, it.answer, it.srs, it.learned) } }

  @Test fun phoneAndComputerEndUpTheSame() {
    val pc = Computer(); val phone = Phone()
    val deck = phone.store.createDeck("Biologie", cards = listOf(CardPair("Zelle ![img](cardimg/a.png)", "1"), CardPair("Kern", "2")))
    File(phone.t.files.images.apply { mkdirs() }, "a.png").writeText("one")
    pc.store.createDeck("History", cards = listOf(CardPair("1789", "Revolution")))
    sync(pc.session, phone.session)
    assertEquals(listOf("Biologie", "History"), pc.store.decks.map { it.name }.sorted()); assertEquals(texts(phone.store), texts(pc.store))
    assertEquals("one", File(pc.files.images, "a.png").readText())

    // The second time everything exists already and is replaced: studied on both, a picture changed, a deck deleted
    pc.store.swipe(pc.store.cards(deck.id)[0], Grade.GOOD, 3); phone.store.swipe(phone.store.cards(deck.id)[1], Grade.GOOD, 3)
    File(phone.t.files.images, "a.png").apply { writeText("two"); setLastModified(System.currentTimeMillis() + 60_000) }
    pc.store.delete(pc.store.decks.first { it.name == "History" })
    sync(pc.session, phone.session)
    assertEquals(listOf("Biologie"), phone.store.decks.map { it.name }); assertEquals(texts(phone.store), texts(pc.store))
    assertTrue(pc.store.cards(deck.id).all { it.srs != null }); assertEquals("two", File(pc.files.images, "a.png").readText())

    // The other way round, with a pasted code; nothing is left to do
    assertTrue(sync(phone.session, pc.session).isEmpty)
  }

  @Test fun everythingIsThereAfterAClosedWindow() {
    val a = Computer(); val deck = a.store.createDeck("Deck", cards = listOf(CardPair("q", "a")))
    a.store.swipe(a.store.cards(deck.id)[0], Grade.GOOD, 5); a.prefs.set(Prefs.THEME, "dark"); a.prefs.set(Prefs.THEME, "light")
    a.store.db.close()
    val b = Computer(a.root)
    assertEquals("light", b.prefs.string(Prefs.THEME)); assertEquals(1, b.store.stats.totalCardsReviewed); assertNotNull(b.store.cards(deck.id)[0].srs)
    b.store.db.close()
  }

  @Test fun aDamagedDatabaseIsSetAside() {
    val root = tempDir(); File(root, "sprig.db").writeText("this is no database, but somebody's data ".repeat(200))
    val c = Computer(root); assertTrue(c.store.decks.isEmpty()); c.store.db.close()
    assertTrue(root.list()!!.any { it.startsWith("sprig.db.damaged-") })
  }

  @Test fun onlyOneWindowHasTheData() {
    val root = tempDir(); val lock = lockData(root)
    assertNotNull(lock); assertNull(runCatching { lockData(root) }.getOrNull()); lock!!.release(); lock.channel().close()
  }

  @Test fun aRoundRepeatsMissedCardsAndCanBeTakenBack() {
    val c = Computer(); val deck = c.store.createDeck("Deck", cards = List(6) { CardPair("q$it", "a$it") })
    val r = Round(c.store, c.prefs, deck, RoundRequest(deck.id, all = true)); val first = r.item!!.card.uid
    r.grade(Grade.AGAIN); assertEquals(7, r.total); assertEquals(1, r.again); assertNotNull(c.store.card(first)!!.srs)
    r.undo(); assertEquals(6, r.total); assertEquals(first, r.item!!.card.uid); assertNull(c.store.card(first)!!.srs); assertEquals(0, r.reviewed)
    repeat(6) { r.grade(Grade.GOOD) }; assertTrue(r.finished); assertEquals(100, r.accuracy); assertEquals(6, c.store.stats.totalCardsReviewed)
    c.store.db.close()
  }

  @Test fun adaptersThatDontLeadToThePhone() {
    for (n in listOf("Hyper-V Virtual Ethernet Adapter", "VirtualBox Host-Only Ethernet Adapter", "WireGuard Tunnel", "TAP-Windows Adapter V9")) assertTrue(n, Network.isVirtual("eth1", n))
    for (n in listOf("Intel(R) Wi-Fi 6 AX200 160MHz", "Realtek PCIe GbE Family Controller")) assertFalse(n, Network.isVirtual("eth0", n))
    assertFalse(Network.isVirtual("en0", "en0")); assertTrue(Network.isVirtual("utun3", "utun3"))
  }
}
