package com.mousewerk.sprig

import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import com.mousewerk.sprig.sync.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Sounds, pauses, new cards a day, tags and the adaptive plan. */
class CardsTest {
  private val t = TestStore()
  private val s = t.store
  private fun deck(n: Int, name: String = "D") = s.createDeck(name, cards = (0 until n).map { CardPair("q$it", "a$it") })
  private fun card(d: Deck, i: Int) = s.cards(d.id)[i]
  private fun schedule(d: Deck, i: Int, days: Long, interval: Double = 3.0, ease: Double = 2.5) { s.insertCard(card(d, i).copy(srs = SrsState(interval, 2, ease, t.now.plus(Duration.ofDays(days))))); s.reload() }
  private fun limit(n: Int) = s.prefs.set(Prefs.NEW_PER_DAY, n)

  // Adaptive plan

  @Test fun adaptivePlanAsOnIos() {
    val zero = LocalDateTime.of(2026, 3, 2, 14, 0).atZone(ZoneId.systemDefault()).toInstant()
    fun day(at: Instant) = DayKey.daysBetween(DayKey.of(zero), DayKey.of(at))
    val all = Json.parseToJsonElement(resource("fsrs.json").decodeToString()).jsonArray.map { it.jsonObject }
    assertEquals(8, all.size)
    var steps = 0
    for (c in all) {
      fun JsonObject.n(k: String) = getValue(k).jsonPrimitive.double
      var state = (c["start"] as? JsonObject)?.let { SrsState(it.n("interval"), it.n("repetition").toInt(), it.n("ease"), zero.plusLocalDays(it.n("due").toLong())) }
      for (e in c.getValue("steps").jsonArray.map { it.jsonObject }) {
        val now = zero.plusLocalDays(e.n("day").toLong())
        val got = Fsrs.next(e.n("grade").toInt(), state, now)
        val at = "${c["name"]} $e"
        assertEquals(at, e.n("interval"), got.interval, 1e-9); assertEquals(at, e.n("ease"), got.easeFactor, 1e-9)
        assertEquals(at, e.n("repetition").toInt(), got.repetition); assertEquals(at, e.n("due").toInt(), day(got.nextReview))
        state = got; steps++
      }
    }
    assertTrue(steps > 20)
  }

  @Test fun bothPlansShareTheRulesAroundThem() {
    val now = LocalDateTime.of(2026, 12, 1, 18, 0).atZone(ZoneId.systemDefault()).toInstant()
    val later = SrsState(6.0, 2, 2.5, now.plusLocalDays(5))
    for (p in StudyPlan.entries) {
      assertEquals(later, Srs.next(5, later, now, plan = p)); assertEquals(0, Srs.next(0, later, now, plan = p).repetition)
      val pulled = Srs.next(5, SrsState(60.0, 5, 2.5, now), now, "2026-12-21", 1, p)
      assertTrue(pulled.interval > 60); assertTrue(Srs.daysAway(pulled, now) in 15..19)
    }
    assertEquals(StudyPlan.ADAPTIVE, s.prefs.plan)
    val d = deck(2); s.swipe(card(d, 0), 5, 1); assertEquals(3.17, card(d, 0).srs!!.interval, 0.0)
    s.prefs.set(Prefs.PLAN, "classic"); s.swipe(card(d, 1), 5, 1); assertEquals(1.0, card(d, 1).srs!!.interval, 0.0); assertEquals(2.6, card(d, 1).srs!!.easeFactor, 1e-9)
  }

  // Pauses

  @Test fun aPausedCardIsNowhereButInItsDeck() {
    val d = deck(6)
    schedule(d, 0, -1, ease = 1.5); schedule(d, 1, -1); schedule(d, 2, 2, ease = 1.4)
    repeat(2) { s.recordConfusion(d.id, card(d, 1), card(d, 2)) }
    val before = card(d, 0).srs
    assertEquals(5, s.summary(d.id).due); assertEquals(0, s.summary(d.id).paused); assertEquals(1, s.upcomingReviews(2)[1])
    s.setPaused(listOf(card(d, 0), card(d, 2), card(d, 3)), true)
    val sum = s.summary(d.id)
    assertEquals(3, sum.due); assertEquals(1, sum.reviewDue); assertEquals(6, sum.total); assertEquals(3, sum.paused); assertEquals(3, sum.reviewed)
    assertEquals(listOf(1, 4, 5), s.dueByPriority(d.id).map { it.index }); assertEquals(listOf(1, 4, 5), s.todayPlan().entries.single().cards); assertEquals(3, s.dueOn(t.now)[d.id])
    assertTrue(s.toughestCards().isEmpty()); assertTrue(s.confusionList(d.id).isEmpty()); assertEquals(0, s.upcomingReviews(7).sum()); assertEquals(1, s.plants().single().dueCount)
    assertEquals(listOf(1, 4, 5), s.studyCards(d.id).map { it.index }); assertEquals(6, s.cards(d.id).size); assertEquals(1, s.searchCards("q3").size); assertEquals(1, s.forecastInput(d.id).size)
    assertEquals(before, card(d, 0).srs)
    s.setPaused(listOf(card(d, 0)), false); assertEquals(before, card(d, 0).srs); assertEquals(listOf(0, 1, 4, 5), s.dueByPriority(d.id).map { it.index }); assertEquals(1, s.toughestCards().size)
  }

  @Test fun missesAreCountedOnlyWhereTheyTell() {
    val d = deck(2)
    val uid = card(d, 0).uid
    fun miss(): GradeResult { schedule(d, 0, 0); return s.swipe(card(d, 0), 0, 1) }
    s.roundStarts()
    s.swipe(card(d, 0), 0, 1); assertEquals("new", 0, s.prefs.misses(uid))
    schedule(d, 0, 4); s.swipe(card(d, 0), 0, 1); assertEquals("not due", 0, s.prefs.misses(uid))
    repeat(5) { miss() }; assertEquals(5, s.prefs.misses(uid)); assertTrue(s.slipping.isEmpty())
    val r = miss(); assertEquals(6, s.prefs.misses(uid)); assertEquals(listOf(uid), s.slipping)
    s.undo(card(d, 0), r); assertEquals(5, s.prefs.misses(uid)); assertTrue(s.slipping.isEmpty())
    miss(); s.roundStarts(); miss(); miss(); assertTrue(s.slipping.isEmpty()); miss(); assertEquals(9, s.prefs.misses(uid)); assertEquals(listOf(uid), s.slipping)
    // A card missed again later in the same round keeps its schedule and counts once
    s.swipe(card(d, 0), 0, 1, again = true); assertEquals(9, s.prefs.misses(uid))
    schedule(d, 0, 0, interval = 5.0); s.swipe(card(d, 0), 3, 1); assertEquals(9, s.prefs.misses(uid))
    schedule(d, 0, 0, interval = 30.0); s.swipe(card(d, 0), 5, 1); assertEquals("it sits", 0, s.prefs.misses(uid))
    miss(); s.setPaused(listOf(card(d, 0)), true); assertEquals(0, s.prefs.misses(uid))
    // Typed: a wrong answer that was right after all
    schedule(d, 1, 0); val (old, _) = s.typed(card(d, 1), 0, 1); assertEquals(1, s.prefs.misses(card(d, 1).uid))
    s.overrideTyped(card(d, 1), old); assertEquals(0, s.prefs.misses(card(d, 1).uid))
  }

  // New cards a day

  @Test fun onlySoManyNewCardsADay() {
    val d = deck(30); schedule(d, 0, -1); schedule(d, 1, -2)
    assertEquals(22, s.summary(d.id).due); assertEquals(8, s.summary(d.id).waiting)
    limit(5)
    assertEquals(7, s.summary(d.id).due); assertEquals(listOf(1, 0, 2, 3, 4, 5, 6), s.dueByPriority(d.id).map { it.index }); assertEquals(listOf(1, 0, 2), s.dueByPriority(d.id, 3).map { it.index })
    assertEquals(7, s.todayPlan().total); assertEquals(7, s.dueOn(t.now)[d.id])
    val r = s.swipe(card(d, 2), 5, 1); assertEquals(6, s.summary(d.id).due); assertEquals(1, s.prefs.newOn(DayKey.of(t.now), d.id))
    s.swipe(card(d, 0), 5, 1); assertEquals("a review doesn't count", 5, s.summary(d.id).due)
    s.undo(card(d, 2), r); assertEquals(6, s.summary(d.id).due); assertEquals(0, s.prefs.newOn(DayKey.of(t.now), d.id))
    for (i in 2..6) s.swipe(card(d, i), 0, 1)
    assertEquals(1, s.summary(d.id).due); assertEquals(23, s.summary(d.id).waiting)
    s.typed(card(d, 7), 5, 1); assertEquals("never below zero", 1, s.summary(d.id).due); assertEquals(30, s.studyCards(d.id).size)
    assertEquals("tomorrow", 5 + 1 + 5, s.dueOn(t.now.plus(Duration.ofDays(1)))[d.id])
    t.now = t.now.plus(Duration.ofDays(1)); s.dayMayHaveChanged(); assertEquals(5, s.summary(d.id).due - s.summary(d.id).reviewDue)
    limit(0); assertEquals(0, s.summary(d.id).waiting); assertEquals(22, s.summary(d.id).fresh)
  }

  @Test fun anExamRaisesTheLimitToItsPace() {
    val d = deck(40); limit(5)
    fun exam(days: Long?) = s.update(s.deck(d.id)!!.copy(examDate = days?.let { DayKey.of(t.now.plusLocalDays(it)) }))
    exam(4); assertEquals(10, s.summary(d.id).due); exam(-1); assertEquals(5, s.summary(d.id).due); exam(0); assertEquals(40, s.summary(d.id).due); exam(20); assertEquals(5, s.summary(d.id).due)
    // Paused and learned cards need no pace
    exam(4); s.setPaused(s.cards(d.id).takeLast(20), true); assertEquals(5, s.summary(d.id).due); assertEquals(5, s.deck(d.id)!!.examPlan(s.summary(d.id), t.now)!!.cardsPerDay)
  }

  @Test fun todaysPlanAddsNoNewCardsPastTheLimit() {
    val d = deck(40); limit(5)
    for (i in 30..34) schedule(d, i, 6)
    repeat(3) { s.recordConfusion(d.id, card(d, 35), card(d, 34)) }
    assertEquals(listOf(0, 1, 2, 3, 4, 34), s.todayPlan().entries.single().cards)
    s.update(s.deck(d.id)!!.copy(examDate = DayKey.of(t.now.plusLocalDays(5))))
    val p = s.todayPlan(); assertEquals(8, p.dueCount); assertEquals(0, p.examCount); assertEquals(1, p.trickyCount)
    for (i in 0..7) s.swipe(card(d, i), 0, 1)
    val q = s.todayPlan(); assertEquals(0, q.dueCount); assertTrue(q.examCount > 0); assertTrue(q.entries.single().cards.all { card(d, it).srs != null })
  }

  // Tags

  @Test fun tagRules() {
    assertEquals("Klausur 2", Tags.clean("  Klausur \n\t 2 ")); assertEquals("a b", Tags.clean("a, b")); assertNull(Tags.clean(" ,\n")); assertEquals(40, Tags.clean("x".repeat(90))!!.length)
    assertEquals(listOf("a", "B", "Klausur 2", "Ärzte"), Tags.normalize(listOf("Klausur 2", "B", "b", "a", "Ärzte", "KLAUSUR 2", "")))
    for (l in listOf(emptyList(), listOf("a"), listOf("a", "b c"))) assertEquals(l, Tags.read(Tags.stored(l)))
    assertEquals("\na\nb c\n", Tags.stored(listOf("a", "b c"))); assertEquals("", Tags.stored(emptyList()))
    assertEquals(listOf("anatomie::herz", "bio_1"), Tags.anki(" bio_1 leech Marked anatomie::herz "))
  }

  @Test fun tagsAcrossDecks() {
    limit(5)
    val a = deck(8, "A"); val b = deck(3, "B")
    s.changeTags(listOf(card(a, 0), card(a, 6), card(b, 1), card(b, 2)), listOf("Klausur 2")); s.setTags(card(a, 1), listOf("herz", "Herz", "KLAUSUR 2"))
    assertEquals("the spelling in use stays", listOf("herz", "Klausur 2"), card(a, 1).tags)
    assertEquals(listOf(Store.TagCount("herz", 1, 1), Store.TagCount("Klausur 2", 5, 4)), s.tags())
    s.setPaused(listOf(card(b, 2)), true)
    fun plan(all: Boolean) = s.tagPlan("Klausur 2", all).associate { it.deckName to it.cards.sorted() }
    assertEquals(mapOf("A" to listOf(0, 1), "B" to listOf(1)), plan(false)); assertEquals(mapOf("A" to listOf(0, 1, 6), "B" to listOf(1)), plan(true))
    s.renameTag("herz", "klausur 2"); assertEquals(listOf("Klausur 2"), card(a, 1).tags); assertEquals(listOf("Klausur 2"), s.tags().map { it.name })
    s.renameTag("klausur 2", "Klausur 3"); assertEquals(5, s.cardsTagged("Klausur 3").size)
    s.changeTags(listOf(card(a, 0)), listOf("neu"), listOf("klausur 3")); assertEquals(listOf("neu"), card(a, 0).tags)
    s.renameTag("Klausur 3", null); assertEquals(listOf("neu"), s.tags().map { it.name })
  }

  // Sounds

  @Test fun soundsAreHeardNotRead() {
    val raw = "Hund\n![snd](cardimg/a.m4a) ![snd](cardimg/b.mp3)"
    assertEquals(listOf("a.m4a", "b.mp3"), CardText.sounds(raw)); assertEquals("Hund", CardText.display(raw).trim()); assertEquals("Hund", CardText.stripImages(raw)); assertEquals("Hund", CardText.speakable(raw)); assertEquals(listOf("a.m4a", "b.mp3"), CardText.imageFiles(raw))
    assertTrue(CardText.pictures(raw).isEmpty()); assertEquals(listOf(CardText.Part.Text("Hund"), CardText.Part.Sound("a.m4a"), CardText.Part.Sound("b.mp3")), CardText.parts(raw)); assertEquals("Hund", CardText.withoutSounds(raw))
    val only = "![snd](cardimg/a.m4a)"
    assertTrue(CardText.isOnlySound(only)); assertFalse(CardText.isOnlySound(raw)); assertFalse(CardText.isOnlySound("![img](cardimg/a.png)\n$only"))
    assertTrue(PracticeExam.usable(listOf(CardSource(0, "q", only))).isEmpty()); assertTrue(MatchGame.tiles((0..5).map { CardSource(it, "q$it", only) }, 6).isEmpty()); assertNull(GapText.of("q", only)); assertEquals(Fuzzy.Verdict.EXACT, Fuzzy.checkCard("Hund", raw))
    assertEquals(raw.replace(" !", "\n!"), EditableSide.of(raw).raw)
  }

  @Test fun cardsThatDifferInTheirSoundAreNoDuplicates() {
    val d = s.createDeck("D", cards = listOf(CardPair("Hör zu\n![snd](cardimg/a.m4a)", "x"), CardPair("Hör zu\n![snd](cardimg/b.m4a)", "x"), CardPair("Hör zu\n![snd](cardimg/a.m4a)", "x")))
    assertEquals(listOf(2), s.duplicates(d.id).map { it.index }); assertEquals(3, s.searchCards("hör").size); assertTrue(s.searchCards("snd").isEmpty() && s.searchCards("cardimg").isEmpty())
  }

  @Test fun aSoundNoCardUsesIsDeleted() {
    t.files.images.mkdirs(); for (f in listOf("a.m4a", "b.m4a")) File(t.files.images, f).writeText(f)
    val d = s.createDeck("D", cards = listOf(CardPair("x\n![snd](cardimg/a.m4a)", "y\n![snd](cardimg/b.m4a)")))
    s.saveCard(card(d, 0), "x", card(d, 0).answer); assertEquals(listOf("b.m4a"), t.files.images.list()!!.toList())
    s.delete(card(d, 0)); assertTrue(t.files.images.list()!!.isEmpty())
    assertTrue(t.files.addImage(byteArrayOf(1), "x.OPUS").endsWith(".opus")); assertTrue(t.files.addImage(byteArrayOf(1), "x.exe").endsWith(".jpg"))
  }

  @Test fun deckFilesCarrySoundsButNoTags() {
    t.files.images.mkdirs(); File(t.files.images, "a.m4a").writeText("ton")
    val f = File(t.root, "d.sprig"); SprigDeckFile.export("D", DeckIcon.DEFAULT, listOf(CardPair("Hund ![snd](cardimg/a.m4a)", "dog ![snd](cardimg/gone.mp3)", listOf("tag"))), t.files.images, f)
    assertFalse("tag" in ZipFile(f).use { z -> z.getInputStream(z.getEntry("deck.json")).readBytes().decodeToString() })
    val to = FileStore(tempDir()); val c = SprigDeckFile.read(f, to).cards.single()
    assertEquals("ton", File(to.images, CardText.sounds(c.question).single()).readText()); assertEquals("dog", c.answer); assertTrue(c.tags.isEmpty())
  }

  @Test fun ankiSoundsAndTags() {
    val dir = tempDir(); val db = File(dir, "c.anki2")
    JdbcSql(db.path).use { q ->
      q.exec("CREATE TABLE notes (id INTEGER PRIMARY KEY, mid INTEGER, flds TEXT, tags TEXT)"); q.exec("CREATE TABLE col (models TEXT)"); q.exec("INSERT INTO col VALUES ('{}')")
      for ((f, tags) in listOf("Hund [sound:hund.mp3]|dog [sound:gone.mp3]" to " Tiere leech anatomie::herz ", "[sound:a &amp; b.ogg]|[sound:virus.exe]cat" to "", "[sound:hund.mp3][sound:a &amp; b.ogg]|x" to "marked")) q.exec("INSERT INTO notes(mid, flds, tags) VALUES (1,?,?)", f.replace('|', '\u001f'), tags)
    }
    val media = listOf("hund.mp3", "a & b.ogg", "virus.exe")
    val pack = File(dir, "d.apkg"); ZipOutputStream(pack.outputStream()).use { z ->
      fun put(n: String, b: ByteArray) { z.putNextEntry(ZipEntry(n)); z.write(b) }
      put("collection.anki2", db.readBytes()); put("media", JsonObject(media.mapIndexed { i, m -> "$i" to JsonPrimitive(m) }.toMap()).toString().toByteArray()); media.forEachIndexed { i, m -> put("$i", m.toByteArray()) }
    }
    val r = AnkiImport.read(pack, t.files, { JdbcSql(it.path) }, { null }, File(dir, "tmp"))
    assertEquals(3, r.cards.size); assertEquals(0, r.imageCount)
    val hund = CardText.sounds(r.cards[0].question).single(); assertEquals("Hund\n![snd](cardimg/$hund)", r.cards[0].question); assertEquals("hund.mp3", File(t.files.images, hund).readText()); assertEquals("dog", r.cards[0].answer)
    assertTrue(CardText.isOnlySound(r.cards[1].question)); assertEquals("cat", r.cards[1].answer); assertEquals(2, CardText.sounds(r.cards[2].question).size); assertEquals(2, t.files.images.list()!!.size)
    assertEquals(listOf(listOf("anatomie::herz", "Tiere"), emptyList(), emptyList()), r.cards.map { it.tags })
    val d = s.createDeck("Anki", cards = r.cards); assertEquals(listOf("anatomie::herz", "Tiere"), card(d, 0).tags)
  }

  // Data that is there already, and other devices

  @Test fun anOlderDatabaseKeepsEverything() {
    val dir = tempDir(); val file = File(dir, "sprig.db")
    JdbcSql(file.path).use { q ->
      q.exec("CREATE TABLE deck(id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, icon TEXT NOT NULL, created_at INTEGER NOT NULL, direction TEXT NOT NULL, exam_date TEXT, notes TEXT NOT NULL, folder_id TEXT)")
      q.exec("CREATE TABLE card(uid TEXT PRIMARY KEY NOT NULL, deck_id TEXT NOT NULL, idx INTEGER NOT NULL, question TEXT NOT NULL, answer TEXT NOT NULL, interval REAL NOT NULL DEFAULT 0, repetition INTEGER NOT NULL DEFAULT 0, ease REAL NOT NULL DEFAULT 2.5, due_at INTEGER, learned INTEGER NOT NULL DEFAULT 0, unsure INTEGER NOT NULL DEFAULT 0)")
      q.exec("INSERT INTO deck VALUES('D','Alt','book',1,'normal',NULL,'n',NULL)")
      q.exec("INSERT INTO card VALUES('C1','D',0,'q','a',12.0,3,2.6,1780000000000,1,0)"); q.exec("INSERT INTO card VALUES('C2','D',1,'r','b',0,0,2.5,NULL,0,1)")
    }
    val want = listOf(Card("C1", "D", 0, "q", "a", SrsState(12.0, 3, 2.6, Instant.ofEpochMilli(1_780_000_000_000)), true), Card("C2", "D", 1, "r", "b", unsure = true))
    // The second start finds the columns there
    repeat(2) { n ->
      JdbcSql(file.path).use { q ->
        val old = Store(q, FileStore(dir), Prefs(Prefs.Memory())) { t.now }
        if (n == 0) { assertEquals(want, old.cards("D")); old.setPaused(listOf(want[1]), true); old.setTags(want[0], listOf("x")) }
        assertEquals(listOf(want[0].copy(tags = listOf("x")), want[1].copy(paused = true)), old.cards("D")); assertEquals("Alt", old.decks.single().name)
      }
    }
  }

  @Test fun backupsCarryPausesTagsAndTheNewSettings() {
    val d = deck(3); s.setPaused(listOf(card(d, 1)), true); s.setTags(card(d, 2), listOf("b", "A")); s.prefs.set(Prefs.PLAN, "classic"); s.prefs.set(Prefs.PLAY_SOUNDS, false); limit(50); s.swipe(card(d, 0), 5, 1)
    val (b, refs) = s.backupSnapshot(); val out = ByteArrayOutputStream(); Backup.write(b, refs, t.files, out)
    val o = TestStore(); o.store.mergeBackup(Backup.read(out.toByteArray().inputStream(), File(t.root, "spill")))
    assertEquals(listOf(false, true, false), o.store.cards(d.id).map { it.paused }); assertEquals(listOf("A", "b"), o.store.cards(d.id)[2].tags)
    assertEquals(StudyPlan.CLASSIC, o.store.prefs.plan); assertFalse(o.store.prefs.bool(Prefs.PLAY_SOUNDS)); assertEquals(50, o.store.prefs.int(Prefs.NEW_PER_DAY)); assertNull(o.store.prefs.chosen(Prefs.NEW_TODAY)); assertNull(o.store.prefs.chosen(Prefs.MISSES))
    // A backup from before
    val old = SprigJson.backup.encodeToString(BackupFile.serializer(), b.copy(decks = b.decks.map { x -> x.copy(id = "OLD", cards = x.cards.map { it.copy(uid = null, paused = null, tags = null) }) }))
    assertFalse("paused" in old); o.store.mergeBackup(Backup.read(old.byteInputStream(), File(t.root, "spill2"))); assertTrue(o.store.cards("OLD").none { it.paused || it.tags.isNotEmpty() })
  }

  @Test fun anAppThatDoesNotKnowPausesChangesNone() {
    val d = deck(2); s.setPaused(listOf(card(d, 0)), true); s.setTags(card(d, 0), listOf("x"))
    val mine = s.deviceSnapshot(); val theirs = mine.copy(cards = mine.cards.map { it.copy(paused = null, tags = null) })
    val m = DeviceSync.merge(theirs, mine, theirs.copy(cards = theirs.cards.map { it.copy(answer = "neu") }))
    assertEquals(listOf(true, false), m.cards.map { it.paused }); assertEquals(listOf("x"), m.cards[0].tags); assertEquals("neu", m.cards[0].answer)
    // An older host's answer lacks both
    s.applySync(theirs.copy(cards = theirs.cards.map { it.copy(answer = "neu") }), mine)
    assertTrue(card(d, 0).paused); assertEquals(listOf("x"), card(d, 0).tags); assertEquals("neu", card(d, 0).answer)
    assertTrue(DeviceSync.Summary.of(mine, theirs).isEmpty)
    // Paused while the sync ran
    val now = s.deviceSnapshot(); s.setPaused(listOf(card(d, 1)), true); s.applySync(now.copy(cards = now.cards.map { it.copy(answer = "z") }), now); assertTrue(card(d, 1).paused); assertEquals("z", card(d, 1).answer)
  }

  @Test fun aPauseIsNotLostAtTheFirstSyncAfterTheUpdate() {
    deck(1); val now = s.deviceSnapshot()
    fun side(p: Boolean?) = now.copy(cards = now.cards.map { it.copy(paused = p) })
    fun merged(base: Boolean?, h: Boolean, g: Boolean) = DeviceSync.merge(side(base), side(h), side(g)).cards.single().paused
    assertEquals(true, merged(null, false, true)); assertEquals(true, merged(null, true, false)); assertEquals(false, merged(null, false, false))
    assertEquals("resumed on the guest", false, merged(true, true, false)); assertEquals("resumed on the host", false, merged(true, false, true))
  }
}
