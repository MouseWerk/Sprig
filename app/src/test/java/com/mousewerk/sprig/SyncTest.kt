package com.mousewerk.sprig

import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import com.mousewerk.sprig.sync.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Base64

class SyncTest {
  private fun shared(name: String) {
    val raw = JdbcSql::class.java.getResourceAsStream("/$name.json")?.use { it.readBytes().decodeToString() }
    assumeTrue("no fixture $name yet", raw != null)
    val o = Json.parseToJsonElement(raw!!) as JsonObject
    fun snap(k: String) = o[k]?.takeIf { it !is JsonNull }?.let { SprigJson.standard.decodeFromJsonElement(DeviceSync.Snapshot.serializer(), it) }
    val want = snap("result")!!
    val m = DeviceSync.merge(snap("base"), snap("host")!!, snap("guest")!!)
    assertEquals(want.decks.sortedBy { it.id }, m.decks.sortedBy { it.id }); assertEquals(want.cards.sortedBy { it.uid }, m.cards.sortedBy { it.uid })
    assertEquals(want.folders.toSet(), m.folders.toSet()); assertEquals(want.documents.toSet(), m.documents.toSet()); assertEquals(want.tracks.toSet(), m.tracks.toSet()); assertEquals(want.confusions.toSet(), m.confusions.toSet())
    assertEquals(want.reflections.toSet(), m.reflections.toSet()); assertEquals(want.files.toSet(), m.files.toSet()); assertEquals(want.stats, m.stats); assertEquals(want.grove, m.grove)
    assertEquals(DeviceSync.Summary(), DeviceSync.Summary.of(m, DeviceSync.merge(m, m, m)))
  }
  @Test fun sharedFirstSync() = shared("merge-first")
  @Test fun sharedLaterSync() = shared("merge-later")
  @Test fun sharedCardsWithTagsAndPauses() = shared("merge-cards")

  /** A guest that didn't know pausing and tags is updated: they must not be gone on the other device after the next sync. */
  @Test fun anUpdatedGuestTakesNothingAway() {
    val o = Json.parseToJsonElement(JdbcSql::class.java.getResourceAsStream("/merge-first.json")!!.use { it.readBytes().decodeToString() }).jsonObject
    val from = SprigJson.standard.decodeFromJsonElement(DeviceSync.Snapshot.serializer(), o["result"]!!)
    fun with(paused: Boolean?, tags: List<String>?) = from.copy(cards = from.cards.map { it.copy(paused = paused, tags = tags) })
    assertTrue(from.cards.isNotEmpty())
    val first = DeviceSync.merge(null, with(true, listOf("Exam")), with(null, null))
    assertTrue(first.cards.all { it.paused == true && it.tags == listOf("Exam") })
    for ((app, kept) in listOf("3.2.0" to true, "3.1.1" to true, "" to true, "3.3.0" to false, "3.10" to false, "4.0" to false)) {
      val next = DeviceSync.merge(DeviceSync.shared(first, app), first, with(false, emptyList()))
      assertEquals(from.cards.size, next.cards.size)
      assertTrue(app, next.cards.all { it.paused == kept && it.tags == if (kept) listOf("Exam") else emptyList<String>() })
    }
  }

  @Test fun sharedSeal() {
    val c = Json.parseToJsonElement(resource("crypto.json").decodeToString()).jsonObject.mapValues { it.value.jsonPrimitive.content }
    val key = Base64.getUrlDecoder().decode(c["key"]); val id = "6f1c2c0e-0f0a-4b7e-9d57-2f3f5c3f1a11"; val path = "/sync/v1/exchange"
    val sealed = Base64.getDecoder().decode(c["sealed"])
    assertEquals(c["aad"], DeviceSync.context(true, path, id).decodeToString()); assertEquals(c["plain"], DeviceSync.unseal(sealed, key, true, path, id).decodeToString())
    assertArrayEquals(sealed, DeviceSync.seal(c["plain"]!!.toByteArray(), key, true, path, id, sealed.copyOf(12)))
    assertThrows(Exception::class.java) { DeviceSync.unseal(sealed, key, false, path, id) }
  }

  @Test fun dates() {
    assertEquals("\"0001-01-01T00:00:00.000Z\"", SprigJson.standard.encodeToString(IsoDate.MILLIS, DISTANT_PAST)); assertEquals(DISTANT_PAST, IsoDate.parse("0001-01-01T00:00:00.000Z"))
    assertEquals(IsoDate.parse("2026-12-23T01:02:03.000Z"), IsoDate.parse("2026-12-23T01:02:03Z"))
  }

  @Test fun invitationsOnlyPointInsideTheHome() {
    val i = DeviceSync.Invitation("192.168.1.20", 8766, ByteArray(32) { -6 }, "0e785860-d6e3-4567-bc8d-c448d05edc74", "Müllers Pixel & Co + 1")
    assertEquals(i, DeviceSync.Invitation.parse(" ${i.text}\n")); assertEquals(i.name, DeviceSync.Invitation.parse(i.text)!!.name)
    // Copied only in part
    assertNull(DeviceSync.Invitation.parse(i.text.substringBefore("448d05edc74"))); assertNull(DeviceSync.Invitation.parse(i.text.substringBefore("&d=")))
    for (h in listOf("93.184.216.34", "example.com", "192.168.1", "192.168.1.300", "172.32.0.1", "192.168.1.1.1")) assertNull(h, DeviceSync.Invitation.parse(i.text.replace("192.168.1.20", h)))
    assertNotNull(DeviceSync.Invitation.parse(i.text.replace("192.168.1.20", "172.16.0.1"))); assertNull(DeviceSync.Invitation.parse("https://example.com"))
  }

  private class Device(name: String) {
    val t = TestStore(); val s = t.store
    val session = SyncSession(s, SyncMemory(File(t.root, "memory")), name, "3.1.0")
    fun texts() = s.decks.sortedBy { it.name }.map { d -> d.name + ": " + s.cards(d.id).joinToString(" ") { "${it.index}${it.question}" } }
    fun put(kind: String, name: String, data: ByteArray) = t.files.folder(kind)!!.let { it.mkdirs(); File(it, name).writeBytes(data) }
  }

  private fun sync(host: Device, guest: Device): DeviceSync.Summary {
    host.session.host("127.0.0.1")
    guest.session.join(DeviceSync.Invitation.parse(host.session.invitation!!.text)!!)
    val end = System.currentTimeMillis() + 3000
    while (host.session.phase !is SyncSession.Phase.Done && System.currentTimeMillis() < end) Thread.sleep(10)
    assertTrue("host ${host.session.phase}", host.session.phase is SyncSession.Phase.Done)
    host.session.stop()
    return (guest.session.phase as? SyncSession.Phase.Done ?: throw AssertionError("guest ${guest.session.phase}")).summary
  }

  @Test fun bothEndUpTheSame() {
    val a = Device("A"); val b = Device("B")
    val da = a.s.createDeck("Host", cards = listOf(CardPair("x", "1"), CardPair("y", "2 ![img](cardimg/p.png)")))
    b.s.createDeck("Guest", cards = listOf(CardPair("z", "3")))
    a.put("images", "p.png", "bild".toByteArray())
    // Larger than one part, so it takes several requests
    val pdf = ByteArray(DeviceSync.CHUNK + 100_000) { (it * 31).toByte() }
    b.put("library", "l.pdf", pdf); b.s.addDocument("Skript", "l.pdf", 3, null)
    a.s.swipe(a.s.cards(da.id)[0], 5, 3)
    sync(a, b)
    assertEquals(listOf("Guest: 0z", "Host: 0x 1y"), a.texts()); assertEquals(a.texts(), b.texts()); assertEquals(a.s.cards(da.id), b.s.cards(da.id))
    assertEquals("bild", File(b.t.files.images, "p.png").readText()); assertArrayEquals(pdf, File(a.t.files.library, "l.pdf").readBytes()); assertEquals(a.s.stats, b.s.stats); assertEquals(a.s.grove, b.s.grove)

    // Second time: a deletion here, a new card and more study there, and the roles change
    a.s.delete(a.s.cards(da.id)[1])
    b.s.append(listOf(CardPair("neu", "4")), da.id)
    b.s.swipe(b.s.cards(da.id)[0], 5, 3); a.s.swipe(a.s.cards(da.id)[0], 5, 3)
    sync(b, a)
    assertEquals(listOf("Guest: 0z", "Host: 0x 1neu"), a.texts()); assertEquals(a.texts(), b.texts()); assertEquals(3, a.s.stats.totalCardsReviewed); assertEquals(3, b.s.stats.totalCardsReviewed)
    assertFalse(File(a.t.files.images, "p.png").exists()); assertFalse(File(b.t.files.images, "p.png").exists())

    assertTrue(sync(a, b).isEmpty)
    // A whole deck deleted on one side goes on the other
    b.s.delete(b.s.deck(da.id)!!); sync(a, b); assertEquals(listOf("Guest: 0z"), a.texts())
  }

  private fun request(d: Device, base: String?) = SprigJson.standard.encodeToString(DeviceSync.Exchange.serializer(), DeviceSync.Exchange(DeviceSync.VERSION, DeviceSync.Device(SyncMemory(File(d.t.root, "memory")).deviceId, "g", "android", ""), base, d.s.deviceSnapshot())).toByteArray()

  /** The guest sends its data and never hears back: the host has merged, the guest has not. */
  private fun breakOff(host: Device, guest: Device) {
    host.session.host("127.0.0.1")
    val base = SyncMemory(File(guest.t.root, "memory")).base(SyncMemory(File(host.t.root, "memory")).deviceId)?.syncId
    SyncWire.call(host.session.invitation!!, SyncSession.PATHS[0], request(guest, base))
    host.session.stop()
  }

  @Test fun aBrokenSyncCountsNothingTwice() {
    // The first sync of all may break off as well as a later one
    for (first in listOf(true, false)) {
      val a = Device("A"); val b = Device("B")
      val d = a.s.createDeck("Host", cards = listOf(CardPair("x", "1"), CardPair("y", "2")))
      if (!first) { sync(a, b); a.s.delete(a.s.cards(d.id)[1]) } else b.s.createDeck("Guest", cards = listOf(CardPair("z", "3")))
      fun own() = b.s.cards(b.s.decks.first { first || it.id == d.id }.id)[0]
      val start = a.s.grove.dew
      repeat(2) { b.s.swipe(own(), 5, 1); breakOff(a, b) }
      b.s.swipe(own(), 5, 1)
      val xp = b.s.stats.totalXp; val dew = b.s.grove.dew
      sync(a, b)
      assertEquals(3, a.s.stats.totalCardsReviewed); assertEquals(3, b.s.stats.totalCardsReviewed); assertEquals(a.s.stats, b.s.stats); assertEquals(a.s.grove, b.s.grove)
      if (!first) { assertEquals(xp, a.s.stats.totalXp); assertEquals(dew, a.s.grove.dew); assertEquals(listOf("Host: 0x"), a.texts()) }
      assertTrue(a.s.grove.dew >= start); assertEquals(a.texts(), b.texts())
    }
  }

  @Test fun workDuringASyncStays() {
    val a = Device("A"); val d = a.s.createDeck("D", cards = listOf(CardPair("x", "1"))); val doc = a.s.addDocument("S", "l.pdf", 9, null)
    val old = a.s.deviceSnapshot()
    val new = old.copy(stats = old.stats.copy(totalCardsReviewed = old.stats.totalCardsReviewed + 5), cards = old.cards.map { it.copy(answer = "neu") }, documents = old.documents.map { it.copy(name = "T") })
    a.s.swipe(a.s.cards(d.id)[0], 5, 2)
    a.s.save(a.s.document(doc.id)!!.copy(page = 7, lastReadAt = java.time.Instant.now(), bookmarks = listOf(3)))
    a.s.applySync(new, old)
    assertEquals(6, a.s.stats.totalCardsReviewed)
    val c = a.s.cards(d.id)[0]; assertNotNull(c.srs); assertEquals("neu", c.answer)
    val now = a.s.document(doc.id)!!; assertEquals(7, now.page); assertEquals(listOf(3), now.bookmarks); assertEquals("T", now.name)
  }

  @Test fun workOnTheHostWhileItMergesStays() {
    val a = Device("A"); val b = Device("B")
    val d = a.s.createDeck("D", cards = listOf(CardPair("x", "1"), CardPair("y", "2"))); b.s.createDeck("Guest", cards = listOf(CardPair("z", "3")))
    var step = 0
    val host = SyncSession(a.s, SyncMemory(File(a.t.root, "memory")), "A", "3.1.0") { work ->
      // Between reading the rows and applying the result the main thread is free
      if (++step == 2) { a.s.swipe(a.s.cards(d.id)[0], 5, 2); a.s.createDeck("Meanwhile", cards = listOf(CardPair("m", "4"))) }
      work()
    }
    host.host("127.0.0.1"); b.session.join(host.invitation!!)
    assertTrue("${b.session.phase}", b.session.phase is SyncSession.Phase.Done); assertEquals(2, step)
    assertEquals(setOf("D", "Guest", "Meanwhile"), a.s.decks.map { it.name }.toSet()); assertNotNull(a.s.cards(d.id)[0].srs); assertEquals(1, a.s.stats.totalCardsReviewed)
    host.stop(); sync(a, b)
    assertEquals(a.texts(), b.texts()); assertNotNull(b.s.cards(d.id)[0].srs); assertEquals(1, b.s.stats.totalCardsReviewed)
  }

  @Test fun theHostNoticesASilentGuest() {
    val a = Device("A"); val b = Device("B")
    a.session.silence = 300
    a.session.host("127.0.0.1")
    SyncWire.call(a.session.invitation!!, SyncSession.PATHS[0], request(b, null))
    assertTrue(a.session.phase is SyncSession.Phase.Working)
    val end = System.currentTimeMillis() + 3000
    while (a.session.phase is SyncSession.Phase.Working && System.currentTimeMillis() < end) Thread.sleep(20)
    assertEquals(SyncSession.Phase.Failed(SyncSession.Problem.UNREACHABLE), a.session.phase)
  }

  @Test fun aCancelledSyncAppliesNothing() {
    val a = Device("A"); val b = Device("B")
    a.s.createDeck("Host", cards = listOf(CardPair("x", "1")))
    var step = 0
    lateinit var guest: SyncSession
    // The answer is there and about to be applied when the user cancels
    guest = SyncSession(b.s, SyncMemory(File(b.t.root, "memory")), "B", "3.1.0") { work -> if (++step == 2) guest.stop(); work() }
    a.session.host("127.0.0.1"); guest.join(a.session.invitation!!)
    assertEquals(2, step); assertTrue(b.s.decks.isEmpty()); assertEquals(SyncSession.Phase.Idle, guest.phase)
    assertNull(SyncMemory(File(b.t.root, "memory")).base(SyncMemory(File(a.t.root, "memory")).deviceId))
    a.session.stop()
  }

  @Test fun beforeAnExamTheRepetitionsTellWhoStudiedLater() {
    val a = Device("A"); val d = a.s.createDeck("D", cards = listOf(CardPair("x", "1"))); val s = a.s.deviceSnapshot()
    fun side(exam: String?, due: String, interval: Double, n: Int) = s.copy(decks = s.decks.map { it.copy(examDate = exam) }, cards = s.cards.map { it.copy(srs = SrsState(interval, n, 2.5, java.time.Instant.parse(due))) })
    fun kept(exam: String?, due: String = "2027-01-09T08:00:00Z") = DeviceSync.merge(null, side(exam, due, 1.0, 2), side(exam, due, 20.0, 5)).cards.single().srs!!.repetition
    assertEquals(5, kept("2027-01-10")); assertEquals("no exam: the later last review", 2, kept(null)); assertEquals("due long before the exam", 2, kept("2027-06-01"))
    assertEquals(5, kept("2027-01-10", "2027-01-04T00:00:00Z")); assertEquals(2, kept("2027-01-10", "2027-01-03T23:59:59Z")); assertEquals(2, kept("2027-01-10", "2027-01-11T00:00:00Z"))
  }

  @Test fun anEmptiedDeviceDeletesNothing() {
    for (emptiedHosts in listOf(true, false)) {
      val a = Device("A"); val b = Device("B")
      a.s.createDeck("Host", cards = listOf(CardPair("x", "1"))); b.s.createDeck("Guest", cards = listOf(CardPair("z", "3")))
      sync(a, b)
      val memory = SyncMemory(File(b.t.root, "memory")); val before = memory.deviceId
      b.s.deleteEverything()
      assertTrue(b.s.decks.isEmpty())
      if (emptiedHosts) sync(b, a) else sync(a, b)
      assertEquals(listOf("Guest: 0z", "Host: 0x"), a.texts()); assertEquals(a.texts(), b.texts())
      assertNotEquals(before, SyncMemory(File(b.t.root, "memory")).deviceId)
      // From here on deletions count again
      b.s.delete(b.s.decks.first { it.name == "Host" }); sync(a, b); assertEquals(listOf("Guest: 0z"), a.texts())
    }
  }

  @Test fun aFullStorageEndsTheSyncWithoutACrash() {
    val root = File(tempDir(), "file").also { it.writeText("no folder can be made here") }
    val s = SyncSession(TestStore().store, SyncMemory(File(root, "memory")), "A", "3.1.1")
    s.host("127.0.0.1"); assertTrue(s.phase is SyncSession.Phase.Failed); assertNull(s.invitation)
    s.join(DeviceSync.Invitation("127.0.0.1", 1, DeviceSync.newKey(), java.util.UUID.randomUUID().toString(), "B")); assertTrue(s.phase is SyncSession.Phase.Failed)
  }

  @Test fun aWrongKeyGetsNothing() {
    val a = Device("A"); val b = Device("B")
    a.session.host("127.0.0.1")
    val wrong = a.session.invitation!!.copy(key = ByteArray(32))
    b.session.join(wrong)
    assertEquals(SyncSession.Phase.Failed(SyncSession.Problem.WRONG_CODE), b.session.phase); assertEquals(SyncSession.Phase.Waiting, a.session.phase)
    repeat(19) { b.session.join(wrong) }
    assertEquals(SyncSession.Phase.Failed(SyncSession.Problem.WRONG_CODE), a.session.phase)
    b.session.join(wrong); assertEquals(SyncSession.Phase.Failed(SyncSession.Problem.UNREACHABLE), b.session.phase)
  }
}
