package com.mousewerk.sprig

import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration

class StoreTest {
  private val t = TestStore()
  private val s = t.store
  private fun deck(n: Int, name: String = "D", store: Store = s) = store.createDeck(name, cards = (0 until n).map { CardPair("q$it", "a$it") })
  private fun card(d: Deck, i: Int) = s.cards(d.id)[i]
  private fun schedule(d: Deck, i: Int, days: Long, interval: Double = 3.0, ease: Double = 2.5) { s.insertCard(card(d, i).copy(srs = SrsState(interval, 2, ease, t.now.plus(Duration.ofDays(days))))); s.reload() }

  @Test fun swipeThenUndoRestoresEverything() {
    val d = deck(3)
    val before = s.stats
    val r = s.swipe(card(d, 1), 5, 4)
    assertTrue(card(d, 1).learned && card(d, 1).srs != null); assertEquals(before.totalXp + r.update.xpGained, s.stats.totalXp); assertEquals(1, r.dew); assertEquals(1, s.grove.dew); assertEquals(2, s.summary(d.id).due)
    s.undo(card(d, 1), r)
    assertEquals(CardStatus.NEW, card(d, 1).status); assertNull(card(d, 1).srs); assertEquals(before.totalXp, s.stats.totalXp); assertEquals(0, s.grove.dew); assertEquals(0, s.grove.burstDewToday); assertEquals(3, s.summary(d.id).due)
  }

  @Test fun gradesMoveCardsBetweenLists() {
    val d = deck(2)
    s.swipe(card(d, 0), 5, 1); assertEquals(CardStatus.LEARNED, card(d, 0).status)
    s.swipe(card(d, 0), 3, 1); assertEquals(CardStatus.UNSURE, card(d, 0).status)
    s.swipe(card(d, 0), 0, 1); assertEquals(CardStatus.NEW, card(d, 0).status)
    val missed = card(d, 0).srs
    s.swipe(card(d, 0), 5, 1, again = true)
    assertEquals(CardStatus.UNSURE, card(d, 0).status); assertEquals(missed, card(d, 0).srs)
  }

  @Test fun typedSchedulesWithoutTouchingTheLists() {
    val d = deck(2)
    val (prev, _) = s.typed(card(d, 0), 1, 3)
    assertNull(prev); assertEquals(0, s.stats.typedCorrect); assertEquals(CardStatus.NEW, card(d, 0).status)
    s.overrideTyped(card(d, 0), prev); assertEquals(1, card(d, 0).srs!!.repetition)
    s.typed(card(d, 1), 5, 2); assertEquals(1, s.stats.typedCorrect)
  }

  @Test fun deletingACardClosesTheGap() {
    val d = deck(5)
    s.recordConfusion(d.id, card(d, 1), card(d, 2)); s.recordConfusion(d.id, card(d, 2), card(d, 4)); repeat(2) { s.recordConfusion(d.id, card(d, 3), card(d, 0)) }
    s.delete(card(d, 1))
    assertEquals(listOf(0, 1, 2, 3), s.cards(d.id).map { it.index }); assertEquals(listOf("q0", "q2", "q3", "q4"), s.cards(d.id).map { it.question })
    assertEquals(listOf(ConfusionPair(0, 2, 2), ConfusionPair(1, 3, 1)), s.confusionList(d.id)); assertEquals(4, s.summary(d.id).total)
    s.append(listOf(CardPair("new", "x")), d.id); assertEquals(4, s.cards(d.id).last().index)
  }

  @Test fun deckDeleteUndoAndImages() {
    t.files.images.mkdirs()
    for (f in listOf("own.png", "shared.png")) File(t.files.images, f).writeText("x")
    val a = s.createDeck("A", cards = listOf(CardPair("![img](cardimg/own.png)", "x"), CardPair("p", "![img](cardimg/shared.png)")))
    val b = s.createDeck("B", cards = listOf(CardPair("q", "![img](cardimg/shared.png)")))
    s.updateGrove(s.grove.copy(planters = mapOf(a.id to 1, b.id to 2)))
    val cards = s.cards(a.id)
    val gone = s.remove(a)
    assertEquals(listOf("B"), s.decks.map { it.name }); assertEquals(setOf(b.id), s.grove.planters.keys)
    s.restore(gone)
    assertEquals(cards, s.cards(a.id)); assertEquals(2, s.summary(a.id).total); assertEquals(1, s.grove.planters[a.id])
    s.finish(gone); assertTrue(File(t.files.images, "own.png").exists())
    s.delete(a)
    assertFalse(File(t.files.images, "own.png").exists()); assertTrue(File(t.files.images, "shared.png").exists())
  }

  @Test fun todayPlan() {
    val d = deck(6)
    schedule(d, 0, -1); schedule(d, 1, 0); schedule(d, 2, 1); for (i in 3..5) schedule(d, i, 5)
    assertEquals(listOf(listOf(0, 1)), s.todayPlan().entries.map { it.cards }); assertEquals(2, s.todayPlan().total)
    val busy = deck(30, "Busy")
    repeat(2) { s.recordConfusion(d.id, card(d, 3), card(d, 5)) }
    s.prefs.set(Prefs.DAILY_GOAL, 5)
    assertEquals(5, s.todayPlan().total); assertEquals(busy.id, s.todayPlan().entries.first().deckId); assertEquals(listOf(0, 1, 2, 3, 4), s.todayPlan().entries.first().cards)
    s.delete(busy); s.prefs.set(Prefs.DAILY_GOAL, 20)
    assertEquals(listOf(0, 1, 3, 5), s.todayPlan().entries.single().cards)
  }

  @Test fun reviewsComeBeforeNewCards() {
    val d = deck(5)
    schedule(d, 3, -1); schedule(d, 4, -9)
    assertEquals(listOf(4, 3, 0, 1), s.dueByPriority(d.id, 4).map { it.index })
    assertEquals(1, s.toughestCards().size.also { schedule(d, 0, 2, ease = 1.5) }.let { s.toughestCards().size })
    assertEquals(listOf(0, 1, 0), s.upcomingReviews(3))
  }

  @Test fun countsFollowTheDay() {
    val d = deck(2)
    s.prefs.set(Prefs.PLAN, "classic")
    s.swipe(card(d, 0), 5, 1); assertEquals(1, s.summary(d.id).due)
    t.now = t.now.plus(Duration.ofDays(1)); s.dayMayHaveChanged(); assertEquals(2, s.summary(d.id).due)
  }

  @Test fun groveEconomy() {
    val d = deck(1); schedule(d, 0, 30, interval = 30.0)
    s.updateGrove(s.grove.copy(lastCollectedAt = t.now.minus(Duration.ofHours(5)), dew = 0))
    assertEquals(0, s.claimQuest("collect"))
    val got = s.collectDew()
    assertTrue(got > 0); assertEquals(got, s.grove.dew); assertEquals(0, s.collectDew())
    assertEquals(20, s.claimQuest("collect")); assertEquals(0, s.claimQuest("collect")); assertTrue(s.quests().first { it.id == "water" }.done)
    val p = s.plants().single(); assertEquals(Grove.Stage.BLOSSOMING, p.stage)
    assertTrue(s.canHarvest(p)); s.harvest(p); assertFalse(s.canHarvest(p)); assertEquals(30, s.daysUntilHarvest(p)); assertEquals(1, s.grove.seeds)
    assertFalse(s.plantRareSeed(Grove.Species.common.first(), d.id)); assertTrue(s.plantRareSeed(Grove.Species.rare.first(), d.id)); assertEquals(Grove.Species.rare.first(), s.species(d.id))
    s.updateGrove(s.grove.copy(dew = Grove.SUNSHINE_PRICE)); assertEquals(ShopResult.OK, s.buySunshine()); assertEquals(ShopResult.ALREADY_ACTIVE, s.buySunshine())
    assertEquals(24, s.swipe(card(d, 0), 5, 1).update.xpGained)
    s.updateGrove(s.grove.copy(dew = 700))
    assertEquals(ShopResult.OK, s.choosePlanter(Grove.Planter.entries.first { it.price == 500 }, d.id)); assertEquals(200, s.grove.dew)
    s.choosePlanter(null, d.id); assertEquals(ShopResult.OK, s.choosePlanter(Grove.Planter.entries.first { it.price == 500 }, d.id)); assertEquals(200, s.grove.dew)
    assertEquals(ShopResult.NOT_ENOUGH_DEW, s.buyFreeze())
  }

  @Test fun foldersEmptyToTheTop() {
    val f = s.createFolder("F", FolderKind.DECK)!!
    val d = s.createDeck("In", folderId = f.id)
    s.delete(f); assertNull(s.deck(d.id)!!.folderId); assertNull(s.createFolder("  ", FolderKind.PDF))
  }

  @Test fun resultsAndTimes() {
    repeat(12) { s.prefs.addExam("d", PracticeExam.Result(t.now, it, 20)) }
    assertEquals(10, s.prefs.examResults("d").size); assertEquals(55, s.prefs.examResults("d").last().percent)
    assertTrue(s.prefs.saveMatch("d", 20.0)); assertFalse(s.prefs.saveMatch("d", 25.0)); assertTrue(s.prefs.saveMatch("d", 18.0)); assertEquals(18.0, s.prefs.matchBest("d")!!, 0.0)
  }

  @Test fun deleteEverything() {
    val d = deck(3); s.swipe(card(d, 0), 5, 2); s.addReflection(d, "n", 3, 100); s.deleteEverything()
    assertTrue(s.decks.isEmpty() && s.allCards().isEmpty() && s.reflections().isEmpty() && s.stats == UserStats() && s.grove.dew == 0 && s.plants().isEmpty())
  }

  // Backup

  private fun roundTrip(from: Store): BackupFile {
    val (b, refs) = from.backupSnapshot()
    val out = ByteArrayOutputStream()
    Backup.write(b, refs, from.files, out)
    return Backup.read(out.toByteArray().inputStream(), File(from.files.root, "spill"))
  }

  @Test fun backupMergesIntoAnotherDevice() {
    t.files.images.mkdirs(); File(t.files.images, "p.png").writeText("bild"); t.files.library.mkdirs(); File(t.files.library, "x.pdf").writeText("pdf \"quoted\"")
    val f = s.createFolder("F", FolderKind.DECK)!!
    val d = s.createDeck("Ü \"x\"", cards = listOf(CardPair("q ![img](cardimg/p.png)", "a"), CardPair("r", "b")), folderId = f.id)
    s.update(s.deck(d.id)!!.copy(examDate = "2027-01-15", notes = "n", direction = StudyDirection.MIXED)); s.swipe(card(d, 0), 5, 2); s.addReflection(d, "gut", 1, 100)
    s.save(s.addDocument("Doc", "x.pdf", 9, null).copy(page = 4, bookmarks = listOf(1, 3))); s.prefs.set(Prefs.DAILY_GOAL, 30)
    val b = roundTrip(s)
    val o = TestStore()
    assertEquals(RestoreResult(1, 0, 1, emptyList()), o.store.mergeBackup(b))
    assertEquals(s.deck(d.id), o.store.deck(d.id)); assertEquals(s.cards(d.id).map { it.copy(srs = null) }, o.store.cards(d.id).map { it.copy(srs = null) })
    assertEquals(card(d, 0).srs!!.nextReview.epochSecond, o.store.cards(d.id)[0].srs!!.nextReview.epochSecond)
    assertEquals("bild", File(o.files.images, "p.png").readText()); assertEquals("pdf \"quoted\"", File(o.files.library, "x.pdf").readText())
    assertEquals(4, o.store.documents.single().page); assertEquals(listOf(1, 3), o.store.documents.single().bookmarks); assertEquals(30, o.store.prefs.dailyGoal); assertEquals(1, o.store.stats.totalCardsReviewed); assertEquals(1, o.store.reflections().size)
    // Again: nothing doubles
    assertEquals(RestoreResult(0, 0, 0, emptyList()), o.store.mergeBackup(b)); assertEquals(1, o.store.reflections().size); assertEquals(1, o.store.grove.dew)
  }

  @Test fun marksInPdfsAreInTheBackup() {
    t.files.library.mkdirs(); File(t.files.library, "x.pdf").writeText("pdf"); File(t.files.library, "x.pdf.ink").writeText("marks ä")
    val doc = s.addDocument("Doc", "x.pdf", 9, null)
    val b = roundTrip(s)
    val o = TestStore(); assertTrue(o.store.mergeBackup(b).missing.isEmpty()); assertEquals("marks ä", File(o.files.library, "x.pdf.ink").readText())
    // Marks made since then are not replaced
    File(o.files.library, "x.pdf.ink").writeText("newer"); o.store.mergeBackup(b); assertEquals("newer", File(o.files.library, "x.pdf.ink").readText())
    // Nothing for a PDF this device doesn't have
    val c = TestStore(); c.store.mergeBackup(b.copy(documents = emptyList())); assertFalse(File(c.files.library, "x.pdf.ink").exists())
    // One PDF goes with all that belongs to it
    t.files.covers = File(t.root, "covers").apply { mkdirs() }; File(t.root, "covers/x.pdf.webp").writeText("c"); s.delete(doc)
    assertTrue(t.files.library.listFiles()!!.isEmpty()); assertTrue(File(t.root, "covers").listFiles()!!.isEmpty())
  }

  @Test fun whatTheBackupLacksIsNamed() {
    t.files.images.mkdirs(); File(t.files.images, "p.png").writeText("bild"); t.files.library.mkdirs(); File(t.files.library, "x.pdf").writeText("pdf")
    s.createDeck("Herz", cards = listOf(CardPair("![img](cardimg/p.png)", "a"))); s.addDocument("Doc", "x.pdf", 9, null)
    val b = roundTrip(s)
    val o = TestStore(); val r = o.store.mergeBackup(b.copy(files = emptyMap()))
    assertEquals(listOf("Herz", "Doc"), r.missing); assertTrue(r.failed.isEmpty()); assertEquals(0, r.documents)
    // A second attempt adds what the first one couldn't
    val again = o.store.mergeBackup(b); assertEquals(RestoreResult(0, 0, 1, emptyList()), again); assertEquals("bild", File(o.files.images, "p.png").readText())
  }

  @Test fun endlessTextIsCut() {
    val d = s.createDeck("D", cards = listOf(CardPair("q".repeat(5_000_000), "a"))); assertEquals(Store.MAX_TEXT, s.cards(d.id)[0].question.length)
    s.saveCard(card(d, 0), "x", "\uD83C\uDF31".repeat(400_000)); assertTrue(card(d, 0).answer.length in Store.MAX_TEXT - 1..Store.MAX_TEXT); assertFalse(card(d, 0).answer.last().isHighSurrogate())
    assertEquals("a".repeat(Store.MAX_TEXT - 1), Store.capped("a".repeat(Store.MAX_TEXT - 1) + "\uD83C\uDF31"))
    s.delete(d); assertTrue(s.decks.isEmpty())
  }

  @Test fun failedFilesAreCounted() {
    t.files.images.mkdirs(); File(t.files.images, "p.png").writeText("bild"); s.createDeck("D", cards = listOf(CardPair("![img](cardimg/p.png)", "a")))
    val b = roundTrip(s)
    val o = TestStore(); o.files.root.mkdirs(); o.files.images.writeText("a file where the folder should be")
    assertEquals(1, o.store.mergeBackup(b).failed.size)
  }

  @Test fun originalAppBackup() {
    val data = resource("legacy-backup.json")
    assertTrue(LegacyBackup.looksLegacy(data)); assertFalse(LegacyBackup.looksLegacy(SprigJson.backup.encodeToString(BackupFile.serializer(), BackupFile()).toByteArray()))
    val b = LegacyBackup.read(data, { 10 })
    val d = b.decks.single()
    assertEquals(listOf("Spanish", "character.book.closed", "reversed", "2027-01-15", "ser vs estar", "f1"), listOf(d.name, d.icon, d.direction, d.examDate, d.notes, d.folderID))
    assertEquals(1_764_000_000, d.createdAt.epochSecond); assertEquals(listOf(0), d.learned); assertEquals(listOf(1), d.unsure); assertEquals(listOf("hola", "gato", "perro"), d.cards.map { it.question })
    assertEquals(1_796_376_600, d.cards[0].srs!!.nextReview.epochSecond); assertEquals(1.7, d.cards[1].srs!!.easeFactor, 0.0); assertNull(d.cards[2].srs)
    assertEquals(2, b.documents.single().page); assertEquals("%PDF-1.4", b.files["library"]!!.values.single().bytes().decodeToString()); assertEquals(42.5, b.tracks.single().position, 0.0); assertEquals(setOf("1764_1.png"), b.files["images"]!!.keys)
    assertEquals(3600, b.stats!!.totalStudyTime); assertEquals("2026-11-30", b.stats!!.lastStudyDate); assertEquals(2, b.grove!!.seeds)
    assertEquals(mapOf(Prefs.LIBRARY_SORT to "nameAsc", Prefs.ONBOARDED to "true", Prefs.DAILY_GOAL to "30", Prefs.HAPTICS to "false", Prefs.CARD_TEXT_SIZE to "large", Prefs.REMINDER_HOUR to "5"), b.prefs)
    assertEquals(RestoreResult(1, 1, 1, emptyList()), s.mergeBackup(b))
    assertThrows(Exception::class.java) { Backup.read("""{"app":"Other","data":{}}""".byteInputStream(), java.nio.file.Files.createTempDirectory("sprig").toFile()) }
  }

  @Test fun largeFilesOfABackupNeverMeetInMemory() {
    val from = TestStore(); val big = ByteArray(3_000_000) { (it * 7).toByte() }
    from.files.library.mkdirs(); File(from.files.library, "b.pdf").writeBytes(big); from.store.addDocument("B", "b.pdf", 1, null)
    from.store.createDeck("Lang", cards = listOf(CardPair("n".repeat(5000), "\"files\": {\"a\": 1}")))
    val temp = File(from.root, "spill"); val (b, refs) = from.store.backupSnapshot(); val out = java.io.ByteArrayOutputStream(); Backup.write(b, refs, from.files, out)
    // Swift writes slashes with a backslash
    val text = out.toString("UTF-8").replace("/", "\\/")
    assertTrue(Spill.slim(text.byteInputStream(), File(from.root, "s2")).size < 40_000)
    val to = TestStore(); val r = to.store.mergeBackup(Backup.read(text.byteInputStream(), temp))
    assertEquals(emptyList<String>(), r.failed); assertArrayEquals(big, File(to.files.library, "b.pdf").readBytes()); assertEquals(5000, to.store.cards(to.store.decks.single().id).single().question.length)
    val half = text.dropLast(text.length / 2); assertThrows(Exception::class.java) { Backup.read(half.byteInputStream(), File(from.root, "s3")) }
  }

  @Test fun theBestKnownCopyOfADuplicateStays() {
    val s = TestStore().store
    val d = s.createDeck("D", cards = listOf("a" to "1", "b" to "2", "a " to " 1", "a" to "other", "A" to "1", "b" to "2").map { CardPair(it.first, it.second) }).id
    val known = s.cards(d)[2]; s.swipe(known, 5, 1); val second = s.cards(d)[1]
    assertEquals(setOf(0, 5), s.duplicates(d).map { it.index }.toSet())
    s.delete(s.duplicates(d), d)
    assertEquals(listOf(0, 1, 2, 3), s.cards(d).map { it.index }); assertEquals(listOf(second.uid, known.uid), s.cards(d).map { it.uid }.take(2))
    assertNotNull(s.card(known.uid)!!.srs); assertTrue(s.duplicates(d).isEmpty()); assertEquals(4, s.summary(d).total)
  }

  @Test fun searchFindsCardsInEveryDeckButNotImageNames() {
    val s = TestStore().store
    val a = s.createDeck("A", cards = listOf(CardPair("Photosynthese", "Licht"), CardPair("x", "![img](cardimg/licht.jpg)")))
    val b = s.createDeck("B", cards = listOf(CardPair("W\u00e4rme", "Lichtstrahlen"), CardPair("y", "z")))
    assertEquals(setOf(a.id, b.id), s.searchCards("licht").map { it.deckId }.toSet()); assertEquals(2, s.searchCards("licht").size)
    assertEquals(1, s.searchCards("warme").size); assertTrue(s.searchCards("nothing").isEmpty()); assertEquals(1, s.searchCards("licht", 1).size)
  }
}
