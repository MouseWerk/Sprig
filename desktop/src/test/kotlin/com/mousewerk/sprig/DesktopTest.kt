package com.mousewerk.sprig

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.desktop.*
import com.mousewerk.sprig.domain.CardPair
import com.mousewerk.sprig.domain.Grade
import com.mousewerk.sprig.domain.PracticeExam
import com.mousewerk.sprig.domain.Releases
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

  private fun deck(c: Computer, n: Int = 8) = c.store.createDeck("Deck", cards = List(n) { CardPair("Question $it", "answer number ${'a' + it}") })

  @Test fun aQuizCountsAndRemembersMixUps() {
    val c = Computer(); val d = deck(c)
    val r = QuizRound(c.store, c.prefs, d); assertEquals(8, r.questions.size); assertEquals(4, r.options.size)
    assertNull(r.next())
    val wrong = r.options.first { it.text != r.question!!.correct }
    r.choose(wrong); assertNull(r.choose(wrong)); assertEquals(0, r.score); assertEquals(1, c.store.confusionList(d.id).size); r.next()
    while (!r.finished) { r.choose(r.options.first { it.text == r.question!!.correct }); r.next() }
    assertEquals(7, r.score); assertEquals(8, c.store.stats.totalCardsReviewed); assertEquals(1, c.store.stats.quizzesCompleted)
    assertTrue(QuizRound(c.store, c.prefs, deck(c, 3)).questions.isEmpty())
    c.store.db.close()
  }

  @Test fun aTypedAnswerCanBeCountedAfterAll() {
    val c = Computer(); val r = TypeRound(c.store, c.prefs, deck(c, 2))
    assertNull(r.check()); r.typed = "something else"; r.check()
    assertEquals(false, r.right); r.count(); r.count(); assertEquals(true, r.right); assertEquals(1, r.score)
    r.next(); r.typed = r.card!!.answer.uppercase(); r.check(); assertEquals(2, r.score); assertEquals(2, r.run); r.next()
    assertTrue(r.finished); assertEquals(2, c.store.stats.totalCardsReviewed)
    c.store.db.close()
  }

  @Test fun gapsAreOpenedBeforeTheyAreGraded() {
    val c = Computer(); val d = c.store.createDeck("Deck", cards = listOf(CardPair("Cell", "The ==nucleus== holds the ==genes==, always.")))
    val r = GapRound(c.store, c.prefs, d); val i = r.item!!
    assertEquals(2, i.gaps.size); assertEquals(1, gapLines(i.text).size)
    // The comma stays at its word
    assertTrue(gapLines(i.text).single().any { it.size == 2 })
    assertNull(r.grade(true)); r.reveal(i.gaps[0]); assertFalse(r.allOpen); r.revealAll(); assertTrue(r.allOpen)
    r.grade(true); assertTrue(r.finished); assertEquals(1, r.known); assertNotNull(c.store.cards(d.id)[0].srs)
    c.store.db.close()
  }

  @Test fun matchingAllPairsStopsTheClock() {
    val c = Computer(); val d = deck(c); val r = MatchRound(c.store, c.prefs, d); assertEquals(12, r.tiles.size)
    val q = r.tiles.filter { it.isQuestion }
    r.pick(q[0]); r.pick(r.tiles.first { !it.isQuestion && it.card != q[0].card }); assertEquals(1, r.misses); assertEquals(2, r.wrong.size); r.forgive()
    for (x in q) { r.pick(x); r.pick(r.tiles.first { !it.isQuestion && it.card == x.card }) }
    assertTrue(r.time!! >= 1.0); assertTrue(r.record); assertEquals(r.time, c.prefs.matchBest(d.id))
    c.store.db.close()
  }

  @Test fun anExamIsMarkedWhenItIsHandedIn() {
    val c = Computer(); val d = deck(c); val r = ExamRound(c.store, c.prefs, d)
    r.set(PracticeExam.Kind.STATEMENT, false); r.set(PracticeExam.Kind.TYPED, false); r.set(PracticeExam.Kind.CHOICE, false); assertEquals(setOf(PracticeExam.Kind.CHOICE), r.chosen)
    r.begin(); assertEquals(8, r.questions.size); assertEquals(8, r.open)
    for (n in 0 until 7) { val q = r.question!!; r.answer(PracticeExam.Response.Picked((q.task as PracticeExam.Task.Choice).options.first { (it.text == q.correct) == (n > 0) })); r.move(1) }
    assertTrue(r.last); assertEquals(1, r.open); assertEquals(0, c.store.stats.totalCardsReviewed)
    r.handIn(); assertEquals(ExamRound.Stage.DONE, r.stage); assertEquals(2, r.wrong.size); assertEquals(6, c.prefs.examResults(d.id).single().right); assertEquals(7, c.store.stats.totalCardsReviewed)
    assertTrue(r.handIn().isEmpty()); assertEquals(1, c.prefs.examResults(d.id).size)
    c.store.db.close()
  }

  @Test fun everyComputerFindsItsOwnInstaller() {
    val sum = "a".repeat(64)
    fun asset(name: String) = """{"name":"$name","size":1000,"digest":"sha256:$sum","browser_download_url":"https://github.com/MouseWerk/Sprig/releases/download/v9.0.0/$name"}"""
    val names = listOf("Sprig-v9.0.0-Windows.msi", "Sprig-v9.0.0-Mac-AppleSilicon.dmg", "Sprig-v9.0.0-Mac-Intel.dmg")
    val json = """{"tag_name":"v9.0.0","assets":[${(names + "Sprig-v9.0.0.apk").joinToString(",") { asset(it) }}]}"""
    val endings = listOf(Updates.ending(false, true, "amd64"), Updates.ending(true, false, "aarch64"), Updates.ending(true, false, "x86_64"))
    assertEquals(names, endings.map { Releases.read(json, it!!)!!.url.substringAfterLast('/') }); assertNull(Updates.ending(false, false, "amd64"))
    // The phone still gets its own file, wherever it stands in the list
    assertEquals("Sprig-v9.0.0.apk", Releases.read(json)!!.url.substringAfterLast('/'))
    assertNull(Releases.read("""{"tag_name":"v9.0.0","assets":[${asset("Sprig-v9.0.0.apk")}]}""", endings[0]!!))
  }

  @Test fun aSecondStartHandsItsFilesOver() {
    val root = tempDir(); val file = File(root, "Büro & Bio.sprig").apply { writeText("x") }; val inbox = Inbox(root)
    assertNull(inbox.take()); inbox.leave(listOf(file, File(root, "gone.sprig"))); assertEquals(listOf(file.absoluteFile), inbox.take()); assertNull(inbox.take())
    inbox.leave(emptyList()); assertEquals(emptyList<File>(), inbox.take())
  }

  @Test fun theWindowComesBackWhereItWas() {
    val screen = listOf(java.awt.Rectangle(0, 0, 1920, 1080)); fun read(s: String) = WindowMemory.read(s, screen)
    val w = read("1000 700 50 60")!!; assertEquals("1000 700 50 60", WindowMemory.text(w)); assertTrue(w.position.isSpecified)
    assertEquals(androidx.compose.ui.window.WindowPlacement.Maximized, read("1000 700 50 60 max")!!.placement)
    // The second screen is gone
    assertFalse(read("1000 700 2500 60")!!.position.isSpecified)
    for (bad in listOf("", "x", "1 2 3 4", "1000 700")) assertNull(bad, read(bad))
  }

  @Test fun adaptersThatDontLeadToThePhone() {
    for (n in listOf("Hyper-V Virtual Ethernet Adapter", "VirtualBox Host-Only Ethernet Adapter", "WireGuard Tunnel", "TAP-Windows Adapter V9")) assertTrue(n, Network.isVirtual("eth1", n))
    for (n in listOf("Intel(R) Wi-Fi 6 AX200 160MHz", "Realtek PCIe GbE Family Controller")) assertFalse(n, Network.isVirtual("eth0", n))
    assertFalse(Network.isVirtual("en0", "en0")); assertTrue(Network.isVirtual("utun3", "utun3"))
  }
}
