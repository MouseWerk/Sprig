package com.mousewerk.sprig

import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class ImportTest {
  private val dir = tempDir()
  private val store = FileStore(File(dir, "store"))
  private fun zip(name: String, vararg entries: Pair<String, ByteArray>) = File(dir, name).also { f -> ZipOutputStream(f.outputStream()).use { z -> for ((n, d) in entries) { z.putNextEntry(ZipEntry(n)); z.write(d) } } }
  private fun fails(reason: ImportException.Reason, body: () -> Unit) = assertEquals(reason, assertThrows(ImportException::class.java) { body() }.reason)
  private fun anki(f: File) = AnkiImport.read(f, store, { JdbcSql(it.path) }, { 100 to 100 }, File(dir, "tmp"))

  @Test fun sprigRoundTrip() {
    val src = File(dir, "src").apply { mkdirs() }
    File(src, "1_1.png").writeBytes(byteArrayOf(1, 2, 3)); File(src, "1_2.svg").writeText("<svg/>")
    val f = File(dir, SprigDeckFile.safeFileName("My Deck!"))
    assertEquals("My-Deck.sprig", f.name)
    SprigDeckFile.export("My Deck", "character.book.closed", listOf(CardPair("What?\n![img](cardimg/1_1.png)", "This"), CardPair("Occl", "![occl](cardimg/1_1.png|cardimg/1_2.svg)"),
      CardPair("Missing", "A\n\n\n\n![img](cardimg/gone.png)"), CardPair("  ", "")), src, f)
    ZipFile(f).use { z ->
      assertEquals(setOf("deck.json", "images/1_1.png", "images/1_2.svg"), z.entries().toList().map { it.name }.toSet())
      assertEquals(JsonPrimitive("Languages"), (Json.parseToJsonElement(z.getInputStream(z.getEntry("deck.json")).readBytes().decodeToString()) as JsonObject)["icon"])
    }
    val r = SprigDeckFile.read(f, store)
    assertEquals("My Deck", r.name); assertEquals("character.book.closed", r.icon); assertEquals(3, r.cards.size); assertEquals("A", r.cards[2].answer)
    val png = CardText.imageToken.find(r.cards[0].question)!!.groupValues[1]
    val occl = CardText.occlusionToken.find(r.cards[1].answer)!!
    assertEquals(png, occl.groupValues[1]); assertTrue(occl.groupValues[2].endsWith(".svg")); assertArrayEquals(byteArrayOf(1, 2, 3), File(store.images, png).readBytes())
  }

  @Test fun sprigErrors() {
    fails(ImportException.Reason.EMPTY) { SprigDeckFile.export("x", "book", listOf(CardPair("", "")), dir, File(dir, "x.sprig")) }
    fails(ImportException.Reason.NOT_SPRIG) { SprigDeckFile.read(zip("bad", "deck.json" to """{"format":"other","cards":[]}""".toByteArray()), store) }
    fails(ImportException.Reason.NOT_SPRIG) { SprigDeckFile.read(File(dir, "text").apply { writeText("no zip") }, store) }
    fails(ImportException.Reason.EMPTY) { SprigDeckFile.read(zip("empty", "deck.json" to """{"format":"sprig-deck","cards":[{"question":" ","answer":""}]}""".toByteArray()), store) }
    val r = SprigDeckFile.read(zip("ok", "deck.json" to """{"format":"sprig-deck","name":"  ","icon":"Nope","cards":[{"question":"q","answer":1}]}""".toByteArray()), store)
    assertEquals(SprigDeckFile.Contents("Imported Deck", "book", listOf(CardPair("q", "1"))), r)
    assertEquals(20, DeckIcon.all.size); assertEquals("deck.sprig", SprigDeckFile.safeFileName("  ")); assertEquals("Bio-Exam2.sprig", SprigDeckFile.safeFileName("Bio  Exam/2"))
    // A path in the file can't reach outside the image folder
    val evil = SprigDeckFile.read(zip("evil", "deck.json" to """{"format":"sprig-deck","cards":[{"question":"q ![img](cardimg/../../x.png)","answer":"a"}]}""".toByteArray(), "images/../../x.png" to byteArrayOf(1)), store)
    assertEquals("q", evil.cards[0].question)
  }

  @Test fun ankiHtml() {
    fun clean(s: String) = AnkiImport.clean(s).first
    assertEquals("a\nb\nc", clean("a<br>b<br/>c")); assertEquals("one\ntwo", clean("<div>one</div><div>two</div>"))
    assertEquals("<tag> &amp; \"x\" 'y' AB", clean("&lt;tag&gt; &amp;amp; &quot;x&quot; &apos;y&apos; &#65;&#x42;"))
    assertEquals("Hello", clean("Hello [sound:hello.mp3]")); assertEquals("a\n\nb", clean("a<br><br><br><br>b")); assertEquals("a\nb", clean("  a  <br>  b \r "))
    assertEquals("Pic: [[IMG0]] and [[IMG1]]" to listOf("cat.png", "dog.jpg"), AnkiImport.clean("Pic: <img src=\"cat.png\"> and <IMG class=\"x\" src='dog.jpg' />"))
    assertEquals("H₂O x²", clean("H<sub>2</sub>O x<sup>2</sup>")); assertEquals("über → Ü", clean("&uuml;ber &rarr; &Uuml;"))
    assertEquals("\$a_1*b*c\$ und \$\$x^2\$\$", clean("\\(a_1*b*c\\) und \\[x^2\\]"))
    assertEquals("2*3*4 __init__", CardText.display(clean("2*3*4 __init__")))
  }

  @Test fun cloze() {
    val t = "{{c1::Paris}} is the capital of {{c2::France::country}}."
    assertEquals("____ is the capital of [country].", AnkiImport.clozeQuestion(t)); assertEquals("Paris is the capital of France.", AnkiImport.clozeAnswer(t))
    assertEquals("\\(\\frac{a}{b}\\) ist ein Bruch", AnkiImport.clozeAnswer("{{c1::\\(\\frac{a}{b}\\)}} ist {{c2::ein Bruch::was?}}")); assertEquals("____ x", AnkiImport.clozeQuestion("{{c1::außen {{c2::innen}}}} x"))
  }

  private fun apkg(notes: List<Pair<Int, String>>, models: String, media: List<Pair<String, ByteArray>> = emptyList()): File {
    val db = File(dir, "c${notes.hashCode()}.anki2").also { it.delete() }
    JdbcSql(db.path).use { s ->
      s.exec("CREATE TABLE notes (id INTEGER PRIMARY KEY, mid INTEGER, flds TEXT)"); s.exec("CREATE TABLE col (models TEXT)"); s.exec("INSERT INTO col VALUES (?)", models)
      notes.forEachIndexed { i, (mid, f) -> s.exec("INSERT INTO notes VALUES (?,?,?)", i + 1, mid, f.replace('|', '\u001f')) }
    }
    val map = JsonObject(media.mapIndexed { i, m -> "$i" to JsonPrimitive(m.first) }.toMap()).toString()
    return zip("deck${notes.hashCode()}.apkg", "collection.anki2" to db.readBytes(), "media" to map.toByteArray(), *media.mapIndexed { i, m -> "$i" to m.second }.toTypedArray())
  }

  @Test fun ankiBasicClozeAndImages() {
    val models = """{"1":{"name":"Basic","flds":[{"name":"Front","ord":0},{"name":"Back","ord":1}]},"2":{"name":"Cloze","flds":[{"name":"Text","ord":0},{"name":"Back Extra","ord":1}]}}"""
    val r = anki(apkg(listOf(1 to "Hund<br>dog|<div>Dog</div>", 2 to "{{c1::Berlin}} is in {{c2::Germany::country}}|extra", 1 to "Pic <img src=\"cat.png\">|A cat [sound:meow.mp3]",
      1 to "Same <img src=\"my%20pic.jpg\">|<img src=\"missing.png\">B", 1 to "only front|", 1 to "<img src=\"a&amp;b.png\">|"), models, listOf("cat.png" to byteArrayOf(9), "my pic.jpg" to byteArrayOf(8), "a&b.png" to byteArrayOf(7))))
    assertEquals(4, r.cards.size); assertEquals(2, r.imageCount)
    assertEquals(CardPair("Hund\ndog", "Dog"), r.cards[0]); assertEquals(CardPair("____ is in [country]", "Berlin is in Germany"), r.cards[1])
    val saved = CardText.imageFiles(r.cards[2].question).single()
    assertEquals("Pic\n![img](cardimg/$saved)", r.cards[2].question); assertArrayEquals(byteArrayOf(9), File(store.images, saved).readBytes())
    assertTrue("cardimg/" in r.cards[3].question); assertEquals("B", r.cards[3].answer)
    // The picture of the note that became no card is gone again
    assertEquals(2, store.images.list()!!.size)
  }

  @Test fun currentAnkiExport() {
    val r = anki(File(dir, "new.apkg").apply { writeBytes(resource("anki-new.apkg")) })
    assertEquals(3, r.cards.size); assertEquals(2, r.imageCount)
    assertTrue(r.cards[0].question.startsWith("What colour is this?")); assertEquals("Red", r.cards[0].answer); assertEquals("The ____ pumps ____", r.cards[1].question)
    val io = r.cards[2]
    val svg = File(store.images, CardText.occlusionToken.find(io.question)!!.groupValues[2]).readText()
    assertEquals(3, Regex("<(rect|ellipse|polygon)").findAll(svg).count()); assertTrue("From the textbook" in io.answer); assertFalse("occl" in io.answer)
  }

  @Test fun occlusionKeepsRealShapes() {
    val svg = AnkiImport.occlusionSvg("{{c1::image-occlusion:rect:left=.1:top=.2:width=.3:height=.25:oi=1}} {{c2::image-occlusion:polygon:points=.7,.1 .9,.1 .8,.3:oi=1}} {{c3::image-occlusion:ellipse:left=.1:top=.1:rx=.05:ry=.1}}", null)!!
    assertTrue("<rect x=\"100.00\" y=\"200.00\" width=\"300.00\" height=\"250.00\"/>" in svg); assertTrue("points=\"700.00,100.00 900.00,100.00 800.00,300.00\"" in svg); assertTrue("<ellipse cx=\"150.00\" cy=\"200.00\"" in svg)
  }

  @Test fun ankiErrors() {
    fails(ImportException.Reason.NEW_ANKI) { anki(zip("n", "collection.anki21b" to byteArrayOf(1, 2, 3))) }
    fails(ImportException.Reason.NO_COLLECTION) { anki(zip("m", "media" to "{}".toByteArray())) }
    fails(ImportException.Reason.EMPTY) { anki(apkg(emptyList(), "{}")) }
  }

  @Test fun filesWithoutEndAreRefused() {
    val store = FileStore(File(dir, "bomb"))
    fun zeros(n: Long) = object : java.io.InputStream() { var left = n; override fun read() = if (left-- > 0) 0 else -1
      override fun read(b: ByteArray, off: Int, len: Int): Int { if (left <= 0) return -1; val k = minOf(left, len.toLong()).toInt(); left -= k; return k } }
    fun packed(name: String, vararg entries: Pair<String, java.io.InputStream>) = File(dir, name).also { f -> ZipOutputStream(f.outputStream()).use { z -> for ((n, i) in entries) { z.putNextEntry(ZipEntry(n)); i.copyTo(z) } } }
    fails(ImportException.Reason.TOO_LARGE) { SprigDeckFile.read(packed("t.sprig", "deck.json" to zeros(Unpacking.MAX_TEXT + 1)), store) }
    val deck = """{"format":"sprig-deck","cards":[{"question":"![img](cardimg/a.png) ![img](cardimg/b.png)","answer":"a"}]}"""
    fails(ImportException.Reason.TOO_LARGE) { SprigDeckFile.read(packed("p.sprig", "deck.json" to deck.byteInputStream(), "images/a.png" to zeros(10), "images/b.png" to zeros(Unpacking.MAX_PICTURE + 1)), store) }
    assertTrue("nothing stays behind", store.images.listFiles().orEmpty().isEmpty())
    fails(ImportException.Reason.TOO_LARGE) { anki(packed("m.apkg", "collection.anki2" to zeros(10), "media" to zeros(Unpacking.MAX_TEXT + 1))) }
    // The sum counts, not only each one
    val u = Unpacking(100); u.bytes(zeros(60), 80); fails(ImportException.Reason.TOO_LARGE) { u.bytes(zeros(60), 80) }
  }

  @Test fun largePicturesFitInMemory() {
    assertEquals(1f, PictureSize.scale(4000, 3000, 4096)); assertEquals(1, PictureSize.sample(4000, 3000, 4096))
    for ((w, h) in listOf(12000 to 9000, 8191 to 8191, 4096 to 4096, 30000 to 500, 1 to 50000, 6000 to 4000)) for (p in listOf(900, 1600, 2400, 4096)) {
      val n = PictureSize.sample(w, h, p); val a = maxOf(1, w / n); val b = maxOf(1, h / n); val s = PictureSize.scale(a, b, p)
      assertTrue("$w x $h read", a.toLong() * b <= 24_100_000); assertTrue("$w x $h shown", maxOf(a, b) * s <= p + 1 && a * s * b * s <= 12_100_000)
      assertTrue("$w x $h sharp enough", maxOf(a, b) * s >= minOf(maxOf(w, h), p) * 0.49)
    }
  }
}
