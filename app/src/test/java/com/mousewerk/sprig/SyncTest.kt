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
    val i = DeviceSync.Invitation("192.168.1.20", 8766, ByteArray(32) { -6 }, "d", "Müllers Pixel & Co + 1")
    assertEquals(i, DeviceSync.Invitation.parse(" ${i.text}\n")); assertEquals(i.name, DeviceSync.Invitation.parse(i.text)!!.name)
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
