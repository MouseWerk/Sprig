package com.mousewerk.sprig

import com.mousewerk.sprig.data.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class OldAppTest {
  /** The tables and folders as Sprig 2.2.0 writes them. */
  private fun oldApp(root: File, withNewColumns: Boolean = true): JdbcSql {
    File(root, "SQLite").mkdirs(); File(root, "decks").mkdirs(); File(root, "audio").mkdirs(); File(root, "cardimg").mkdirs()
    val db = JdbcSql(File(root, "SQLite/sprig.db").path)
    val more = if (withNewColumns) ", exam_date TEXT, notes TEXT" else ""
    db.exec("CREATE TABLE decks (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, uri TEXT NOT NULL, icon TEXT NOT NULL DEFAULT 'Book', type TEXT NOT NULL DEFAULT 'csv', total_cards INTEGER NOT NULL DEFAULT 0, folder_id TEXT, study_direction TEXT, learned_indices TEXT NOT NULL DEFAULT '[]', unsure_indices TEXT NOT NULL DEFAULT '[]', created_at INTEGER$more)")
    db.exec("CREATE TABLE folders (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, parent_id TEXT, created_at INTEGER, kind TEXT)")
    db.exec("CREATE TABLE srs (deck_id TEXT NOT NULL, card_index INTEGER NOT NULL, interval REAL NOT NULL, repetition INTEGER NOT NULL, ease_factor REAL NOT NULL, next_review TEXT NOT NULL, PRIMARY KEY (deck_id, card_index))")
    db.exec("CREATE TABLE audio_files (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, uri TEXT NOT NULL, duration REAL, folder_id TEXT, position REAL)")
    db.exec("CREATE TABLE pdf_progress (deck_id TEXT PRIMARY KEY NOT NULL, page INTEGER NOT NULL, total INTEGER, last_read_at INTEGER)")
    db.exec("CREATE TABLE kv (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)")
    val base = "file:///data/user/0/com.mousewerk.sprig/files/"
    db.exec("INSERT INTO folders VALUES('f1','Uni',NULL,1700000000000,'deck')")
    val tail = if (withNewColumns) ",'2027-01-10','Notiz'" else ""
    db.exec("INSERT INTO decks VALUES('1764000000001','Herz','${base}decks/1764000000001.csv','Book','csv',2,'f1',NULL,'[0]','[]',1764000000001$tail)")
    db.exec("INSERT INTO decks VALUES('1764000000002','Skript','${base}decks/1764000000002.pdf','Book','pdf',0,NULL,NULL,'[]','[]',1764000000002${if (withNewColumns) ",NULL,NULL" else ""})")
    File(root, "decks/1764000000001.csv").writeText("question,answer\n\"Was? ![img](cardimg/1764_1.png)\",Aorta\nq2,a2\n"); File(root, "decks/1764000000002.pdf").writeText("%PDF-1.4")
    File(root, "cardimg/1764_1.png").writeText("bild"); File(root, "audio/1764000000003_Meine Datei.mp3").writeText("ton")
    db.exec("INSERT INTO srs VALUES('1764000000001',0,6.0,2,2.6,'2027-01-01T08:00:00.000Z')")
    db.exec("INSERT INTO audio_files VALUES('1764000000003','Meine Datei.mp3','${base}audio/1764000000003_Meine%20Datei.mp3',61.5,NULL,12.5)")
    db.exec("INSERT INTO pdf_progress VALUES('1764000000002',3,10,1765000000000)")
    db.exec("INSERT INTO kv VALUES('stats','{\"totalCardsReviewed\":120,\"currentStreak\":4,\"longestStreak\":9,\"lastStudyDate\":\"2026-12-22\",\"dailyReviews\":{\"2026-12-22\":12},\"totalXp\":900}')")
    db.exec("INSERT INTO kv VALUES('reflections','[{\"id\":\"1\",\"deckId\":\"1764000000001\",\"deckName\":\"Herz\",\"note\":\"Klappen wiederholen\",\"cardsReviewed\":12,\"accuracy\":80,\"createdAt\":1765000000000}]')")
    return db
  }

  @Test fun anUpdateKeepsEverythingOfTheOldApp() {
    val t = TestStore(); val root = t.root; val old = OldApp(root)
    assertFalse(old.present); val db = oldApp(root); assertTrue(old.present)
    val b = old.read(db, mapOf("sprig_prefs" to "{\"dailyGoal\":40}", "sprig_onboarded" to "true"), File(root, "links")) { 10 }; db.close()
    val r = t.store.mergeBackup(b)
    assertEquals(RestoreResult(1, 1, 1, emptyList()), r); assertEquals(emptyList<String>(), b.skipped)
    val d = t.store.decks.single(); val cards = t.store.cards(d.id)
    assertEquals("Herz", d.name); assertEquals("2027-01-10", d.examDate); assertEquals("Notiz", d.notes); assertEquals("f1", d.folderId)
    assertEquals(listOf("Aorta", "a2"), cards.map { it.answer }); assertEquals(6.0, cards[0].srs!!.interval, 0.0); assertTrue(cards[0].learned)
    assertEquals(4, t.store.stats.currentStreak); assertEquals(120, t.store.stats.totalCardsReviewed); assertEquals("Klappen wiederholen", t.store.reflections().single().note)
    assertEquals(40, t.store.prefs.int(Prefs.DAILY_GOAL)); assertEquals("true", t.store.prefs.string(Prefs.ONBOARDED))
    old.clear(t.store)
    val doc = t.store.documents.single(); assertEquals(2, doc.page); assertEquals(1765000000000, doc.lastReadAt!!.toEpochMilli())
    assertEquals("%PDF-1.4", File(t.files.library, doc.fileName).readText()); assertFalse(java.nio.file.Files.isSymbolicLink(File(t.files.library, doc.fileName).toPath()))
    val track = t.store.tracks.single(); assertEquals("ton", File(t.files.audio, track.fileName).readText()); assertEquals(12.5, track.position, 0.0)
    assertEquals("bild", File(t.files.images, "1764_1.png").readText()); assertEquals(1, t.files.audio.listFiles()!!.size)
    assertFalse(old.present); assertFalse(File(root, "decks").exists())
  }

  @Test fun aMissingFileIsNamedAndNothingIsDeleted() {
    val t = TestStore(); val db = oldApp(t.root, withNewColumns = false); File(t.root, "decks/1764000000002.pdf").delete()
    val old = OldApp(t.root); val b = old.read(db, emptyMap(), File(t.root, "links")); db.close()
    assertEquals(listOf("Skript"), b.skipped); assertEquals(1, t.store.mergeBackup(b).decks); old.setAside()
    assertFalse(old.present); assertTrue(File(t.root, "SQLite-2.x/sprig.db").exists() && File(t.root, "decks/1764000000001.csv").exists())
  }

  @Test fun aFailedTakeOverIsRepeated() {
    val t = TestStore(); val old = OldApp(t.root); oldApp(t.root).close()
    assertTrue(OldApp.mayPass(IllegalStateException(java.io.IOException("write failed: ENOSPC")))); assertTrue(OldApp.mayPass(OutOfMemoryError())); assertFalse(OldApp.mayPass(IllegalStateException("no such column")))
    repeat(OldApp.MAX_TRIES - 1) { assertTrue(old.again()); assertTrue(old.present) }
    assertFalse(old.again()); old.setAside(); assertFalse(old.present); assertTrue(File(t.root, "SQLite-2.x/sprig.db").isFile); assertFalse(File(t.root, "old-data-tries").exists())
  }
}
