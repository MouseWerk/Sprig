package com.mousewerk.sprig

import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import com.mousewerk.sprig.sync.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.time.Instant

/** What the iOS app 3.1.0 does with PDFs: the later file wins, and nothing is joined. */
internal class PlainPdfs(marks: MarkStore, memory: SyncMemory) : PdfSync(marks, memory) {
  override fun prepare(names: Collection<String>) {}
  override fun pending(names: Collection<String>) = 0
  override fun receive(peer: String, file: DeviceSync.SFile, temp: File, target: File) { if (!temp.renameTo(target)) throw IOException("Could not move into place") }
  override fun agreed(peer: String, files: Collection<DeviceSync.SFile>) {}
  override fun asHost(peer: String, mine: List<DeviceSync.SFile>, guest: List<DeviceSync.SFile>) = mine
  override fun asGuest(peer: String, mine: List<DeviceSync.SFile>) = mine
  override fun news(result: List<DeviceSync.SFile>) = emptySet<String>()
}

/** Marks in PDFs on their way between two devices, one of which may be an iPhone with 3.1.0 that replaces its file without looking. */
class MarksSyncTest {
  private fun pdf(trailer: String = ""): ByteArray {
    val objects = listOf("<</Type/Catalog/Pages 2 0 R>>", "<</Type/Pages/Count 2/MediaBox[0 0 600 800]/Kids[3 0 R 4 0 R]>>", "<</Type/Page/Parent 2 0 R>>", "<</Type/Page/Parent 2 0 R/Annots[<</Subtype/Highlight/C[1 1 0]/QuadPoints[10 20 90 20 10 10 90 10]>>]>>")
    val s = StringBuilder("%PDF-1.4\n"); val at = objects.mapIndexed { i, o -> s.length.also { s.append("${i + 1} 0 obj\n$o\nendobj\n") } }; val start = s.length
    s.append("xref\n0 5\n0000000000 65535 f \n"); at.forEach { s.append("%010d 00000 n \n".format(it)) }
    return s.append("trailer\n<</Size 5/Root 1 0 R$trailer>>\nstartxref\n$start\n%%EOF").toString().toByteArray(Charsets.ISO_8859_1)
  }
  private fun line(y: Float, kind: String = "pen") = Stroke(kind, "black", 0.005f, listOf(0.1f, y, 0.3f, y + 0.05f, 0.5f, y))
  private fun words(y: Float, note: String = "") = Stroke("rects", "green", 0f, listOf(0.1f, y, 0.6f, y + 0.03f, 0.1f, y + 0.04f, 0.4f, y + 0.07f), "Wörter", note)

  private open inner class Device(name: String, data: ByteArray? = null) {
    val t = TestStore(); val files = t.files; val memory = SyncMemory(File(t.root, "memory")); val marks = MarkStore(files)
    val pdf = File(files.library, NAME)
    open val session = SyncSession(t.store, memory, name, "3.1.2", PdfSync(marks, memory))
    init { files.library.mkdirs(); if (data != null) { pdf.writeBytes(data); pdf.setLastModified(1_700_000_000_000); t.store.addDocument("Skript", NAME, 2, null) } }
    open fun here(page: Int = 0): List<Stroke> = marks.get(NAME).pages[page].orEmpty()
    open fun set(list: List<Stroke>, page: Int = 0) { marks.update(NAME) { it.edit(page, it.pages[page].orEmpty(), list) }; marks.write(NAME) }
    fun add(s: Stroke) = set(here() + s)
    fun drop(kind: String, y: Float) = set(here().filterNot { it.kind == kind && kotlin.math.abs(it.points[1] - y) < 0.01f })
    fun note(y: Float, note: String) = set(here().map { if (it.isText && kotlin.math.abs(it.points[1] - y) < 0.01f) it.copy(note = note) else it })
    fun seen() = here().map { "${it.kind} ${"%.2f".format(java.util.Locale.ROOT, it.points[1])} ${it.note}".trim() }.sorted()
    fun sha() = FileStore.sha256(pdf)
  }

  /** Like the iOS app 3.1.0: the marks are only in the PDF, the later file wins, and nothing is joined. */
  private inner class Phone(data: ByteArray? = null) : Device("Phone", data) {
    override val session = SyncSession(t.store, memory, "Phone", "3.1.0", PlainPdfs(marks, memory))
    override fun here(page: Int) = PdfMarks.content(pdf)!!.own[page].orEmpty().map(Marks::stroke)
    /** A page's lines are made anew when one changes; their names are lost. */
    override fun set(list: List<Stroke>, page: Int) {
      val temp = File(t.root, "new.pdf"); val later = maxOf(System.currentTimeMillis(), pdf.lastModified() + 1000)
      assertTrue(PdfMarks.change(pdf, mapOf(page to PdfMarks.content(pdf)!!.own[page].orEmpty().flatMap { it.at }.toSet()), if (list.isEmpty()) emptyMap() else mapOf(page to list.map { it.pdf() }), temp))
      temp.writeBytes(temp.readBytes().toString(Charsets.ISO_8859_1).replace("/NM<", "/XX<").toByteArray(Charsets.ISO_8859_1))
      temp.copyTo(pdf, true); pdf.setLastModified(later)
    }
  }

  private fun sync(host: Device, guest: Device): SyncSession.Phase.Done {
    host.session.host("127.0.0.1"); guest.session.join(host.session.invitation!!)
    val end = System.currentTimeMillis() + 5000
    while (host.session.phase !is SyncSession.Phase.Done && System.currentTimeMillis() < end) Thread.sleep(10)
    val h = host.session.phase; val g = guest.session.phase
    host.session.stop()
    assertTrue("host $h, guest $g", h is SyncSession.Phase.Done && g is SyncSession.Phase.Done)
    return g as SyncSession.Phase.Done
  }

  /** Both have the same, and two more rounds move nothing. */
  private fun settled(a: Device, b: Device, want: List<String>) {
    assertEquals(want.sorted(), a.seen()); assertEquals(want.sorted(), b.seen()); assertEquals(a.sha(), b.sha())
    val before = a.sha(); val times = a.pdf.lastModified() to b.pdf.lastModified()
    for ((x, y) in listOf(a to b, b to a)) { val d = sync(x, y); assertTrue("${d.summary}", d.summary.isEmpty); assertEquals(0, d.waiting); assertEquals(before, a.sha()); assertEquals(before, b.sha()); assertEquals(times, a.pdf.lastModified() to b.pdf.lastModified()) }
    assertEquals(want.sorted(), a.seen()); assertEquals(want.sorted(), b.seen())
  }

  /** Every pair of devices, and both ways round. */
  private fun each(test: (a: Device, b: Device, sync: () -> SyncSession.Phase.Done) -> Unit) {
    for (phone in listOf(true, false)) for (hosts in listOf(true, false)) {
      val a = Device("A", pdf()); val b = if (phone) Phone() else Device("B")
      try { test(a, b) { if (hosts) sync(a, b) else sync(b, a) } } catch (e: Throwable) { throw AssertionError("phone $phone, Android hosts $hosts: ${e.message}", e) }
    }
  }

  @Test fun marksReachTheOtherDevice() = each { a, b, sync ->
    a.add(line(0.1f)); a.add(line(0.3f, "marker")); a.add(words(0.5f, "Größe (α)"))
    sync()
    assertArrayEquals("the pages stay as they are", pdf(), b.pdf.readBytes().copyOf(pdf().size))
    settled(a, b, listOf("pen 0.10", "marker 0.30", "rects 0.50 Größe (α)"))
    assertEquals("the words stay known here", "Wörter", a.here().first { it.isText }.text)
    assertEquals("marks of other apps are nobody's", 1, PdfMarks.content(b.pdf)!!.others[1]!!.size)
  }

  @Test fun marksFromTheOtherDeviceStayAndCanBeChanged() = each { a, b, sync ->
    sync(); b.add(line(0.1f)); b.add(words(0.5f, "x")); sync()
    settled(a, b, listOf("pen 0.10", "rects 0.50 x"))
    a.note(0.5f, "y"); a.drop("pen", 0.1f); sync()
    settled(a, b, listOf("rects 0.50 y"))
  }

  @Test fun marksMadeOnBothDevicesBetweenTwoSyncs() = each { a, b, sync ->
    a.add(line(0.1f)); sync()
    a.add(line(0.2f)); a.add(words(0.5f)); b.add(line(0.3f)); b.add(words(0.6f))
    val all = listOf("pen 0.10", "pen 0.20", "pen 0.30", "rects 0.50", "rects 0.60")
    sync(); assertEquals("nothing made here is lost", all, a.seen())
    sync(); settled(a, b, all)
  }

  @Test fun bothMarkedBeforeTheFirstSync() = each { a, b, sync ->
    b.files.library.mkdirs(); b.pdf.writeBytes(pdf()); b.pdf.setLastModified(1_700_000_000_000)
    b.t.store.applySync(a.t.store.deviceSnapshot(), b.t.store.deviceSnapshot())
    a.add(line(0.1f)); b.add(line(0.4f)); sync(); sync()
    settled(a, b, listOf("pen 0.10", "pen 0.40"))
  }

  @Test fun aDeletedMarkStaysAway() = each { a, b, sync ->
    a.add(line(0.1f)); a.add(line(0.2f)); a.add(words(0.5f)); a.add(words(0.6f)); sync()
    // Each deletes some of what the other one made or kept, and marks something new
    a.drop("pen", 0.1f); a.drop("rects", 0.5f); a.add(line(0.7f))
    b.drop("pen", 0.2f); b.drop("rects", 0.6f); b.add(line(0.8f))
    sync(); assertEquals(listOf("pen 0.70", "pen 0.80"), a.seen())
    sync(); settled(a, b, listOf("pen 0.70", "pen 0.80"))
    // The last ones too
    a.set(emptyList()); sync(); settled(a, b, emptyList())
  }

  @Test fun aNoteIsWorthMoreThanADeletion() = each { a, b, sync ->
    a.add(words(0.5f)); a.add(words(0.6f, "alt")); sync()
    a.note(0.5f, "neu"); b.drop("rects", 0.5f); a.drop("rects", 0.6f); b.note(0.6f, "anders")
    sync(); sync(); settled(a, b, listOf("rects 0.50 neu", "rects 0.60 anders"))
    a.note(0.5f, "von A"); b.note(0.5f, "von B"); sync(); sync()
    val n = a.here().first { it.points[1] < 0.55f }.note; assertTrue(n, "von A" in n && "von B" in n)
  }

  /** The host answers the first step, then the connection is gone. */
  private fun breakOff(host: Device, guest: Device) {
    host.session.host("127.0.0.1")
    val base = guest.memory.base(host.memory.deviceId)?.syncId
    val snap = guest.t.store.deviceSnapshot()
    val body = SprigJson.standard.encodeToString(DeviceSync.Exchange.serializer(), DeviceSync.Exchange(DeviceSync.VERSION, DeviceSync.Device(guest.memory.deviceId, "g", "ios", ""), base, snap))
    SyncWire.call(host.session.invitation!!, SyncSession.PATHS[0], body.toByteArray())
    host.session.stop()
  }

  @Test fun aBrokenTransferLosesNothing() {
    for (phone in listOf(true, false)) {
      val a = Device("A", pdf()); val b = if (phone) Phone() else Device("B")
      sync(a, b)
      // The host has decided for the guest's file, which never comes, and for its own, which nobody fetches
      a.add(line(0.1f)); breakOff(a, b)
      b.add(line(0.3f)); breakOff(a, b); breakOff(a, b)
      a.add(line(0.2f))
      assertEquals(listOf("pen 0.10", "pen 0.20"), a.seen())
      sync(a, b); assertEquals("phone $phone", listOf("pen 0.10", "pen 0.20", "pen 0.30"), a.seen()); sync(a, b)
      settled(a, b, listOf("pen 0.10", "pen 0.20", "pen 0.30"))
    }
  }

  @Test fun anInterruptedReplacementIsFinishedOrDropped() {
    val a = Device("A", pdf()); a.add(line(0.1f))
    val new = File(a.t.root, "new.pdf"); assertTrue(PdfMarks.write(a.pdf, mapOf(0 to listOf(line(0.4f).pdf())), new)); val sha = FileStore.sha256(new)
    val next = File(a.files.library, "$NAME.ink.next")
    fun wait() = next.writeText(SprigJson.standard.encodeToString(Marks.serializer(), Marks(pages = mapOf(0 to listOf(line(0.1f), line(0.4f))), of = sha)))
    // Stopped before the PDF was exchanged
    wait(); assertEquals(1, MarkStore(a.files).get(NAME).pages[0]!!.size); assertFalse(next.exists())
    // Stopped right after
    wait(); new.copyTo(a.pdf, true); val m = MarkStore(a.files).get(NAME); assertEquals(2, m.pages[0]!!.size); assertEquals("", m.of); assertFalse(next.exists())
  }

  @Test fun aFullStorageKeepsTheMarks() {
    val a = Device("A", pdf()); a.add(line(0.1f)); val b = Device("B"); sync(a, b)
    a.add(line(0.2f)); b.add(line(0.3f))
    // Stands for a storage without room: nothing new can be made in the folder
    assertTrue(a.files.library.setWritable(false))
    try {
      val before = a.sha()
      a.marks.update(NAME) { it.edit(0, it.pages[0]!!, it.pages[0]!! + line(0.6f)) }
      assertThrows(Exception::class.java) { a.marks.write(NAME) }
      assertEquals(listOf(NAME), a.marks.waiting)
      a.session.host("127.0.0.1"); b.session.join(a.session.invitation!!); a.session.stop()
      assertTrue(b.session.phase is SyncSession.Phase.Failed)
      assertEquals(before, a.sha()); assertEquals(listOf("pen 0.10", "pen 0.20", "pen 0.60"), a.seen())
    } finally { a.files.library.setWritable(true) }
    a.marks.write(NAME); assertEquals(emptyList<String>(), a.marks.waiting)
    sync(a, b); sync(a, b); settled(a, b, listOf("pen 0.10", "pen 0.20", "pen 0.30", "pen 0.60"))
  }

  @Test fun protectedAndDamagedFilesStayAsTheyAre() {
    for (data in listOf(pdf("/Encrypt<</V 1>>"), "%PDF-1.4 broken".toByteArray())) {
      val a = Device("A", data); val b = Phone(); a.add(line(0.1f))
      assertTrue(a.session.stuckMarks(listOf(NAME)))
      assertEquals(0, sync(a, b).waiting); assertArrayEquals(data, a.pdf.readBytes()); assertArrayEquals(data, b.pdf.readBytes()); assertEquals(listOf("pen 0.10"), a.seen())
      assertTrue(sync(b, a).summary.isEmpty); assertEquals(listOf("pen 0.10"), a.seen())
      // As before: the later file wins, on either side
      b.pdf.writeBytes(data + 10); sync(a, b); assertArrayEquals(data + 10, a.pdf.readBytes()); assertEquals(listOf("pen 0.10"), a.seen())
    }
    val good = Device("A", pdf()); good.add(line(0.1f)); assertFalse(good.session.stuckMarks(listOf(NAME)))
  }

  @Test fun aFileWithoutMarksKeepsItsBytes() = each { a, b, sync ->
    val sha = a.sha(); val time = a.pdf.lastModified()
    sync(); settled(a, b, emptyList()); assertEquals(sha, a.sha()); assertEquals(time, a.pdf.lastModified()); assertFalse(File(a.files.library, "$NAME.ink").exists())
  }

  @Test fun theFirstSyncAfterAnUpdate() {
    val a = Device("A", pdf()); val b = Phone(); sync(a, b)
    b.add(line(0.1f)); b.add(words(0.5f)); sync(a, b)
    // Version 3.1.1 left no word on the PDFs, and marks without names
    a.t.root.resolve("memory").listFiles()!!.filter { it.name.startsWith("marks-") || it.name.startsWith("tracks-") }.forEach { it.delete() }
    val old = """{"version":1,"pages":{"0":[{"kind":"pen","color":"black","width":0.005,"points":[0.1,0.7,0.2,0.8]}]}}"""
    File(a.files.library, "$NAME.ink").writeText(old)
    b.drop("pen", 0.1f)
    sync(a, b); assertEquals(listOf("pen 0.70", "rects 0.50"), a.seen()); sync(a, b)
    settled(a, b, listOf("pen 0.70", "rects 0.50"))
  }

  @Test fun anUpdateAfterABrokenSync() {
    val a = Device("A", pdf()); val b = Phone(); sync(a, b)
    // The old version noted the guest's file as the outcome, but it never came
    b.add(line(0.3f)); breakOff(a, b)
    a.t.root.resolve("memory").listFiles()!!.filter { it.name.startsWith("marks-") || it.name.startsWith("tracks-") }.forEach { it.delete() }
    a.add(line(0.1f)); sync(a, b); assertEquals(listOf("pen 0.10", "pen 0.30"), a.seen()); sync(a, b)
    settled(a, b, listOf("pen 0.10", "pen 0.30"))
  }

  @Test fun aDeletedMarkCanBeTakenBack() {
    val a = Device("A", pdf()); a.add(line(0.1f)); val b = Device("B"); sync(a, b)
    val before = a.here(); a.set(emptyList()); assertEquals(1, a.marks.get(NAME).gone[0]!!.size)
    a.set(before); assertTrue(a.marks.get(NAME).gone.isEmpty()); settled(a, b, listOf("pen 0.10"))
    // The reader still shows a mark as it was before a sync named it
    a.marks.update(NAME) { it.edit(0, before.map { s -> s.copy(id = "") }, emptyList()) }; assertEquals(emptyList<String>(), a.seen())
    sync(a, b); settled(a, b, emptyList())
  }

  private companion object { const val NAME = "l.pdf" }
}
