package com.mousewerk.sprig

import com.mousewerk.sprig.domain.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.DeflaterOutputStream

class PdfTest {
  private fun file(bytes: ByteArray) = File.createTempFile("sprig", ".pdf").also { it.deleteOnExit(); it.writeBytes(bytes) }

  private fun plain(objects: List<String>, trailer: String): ByteArray {
    val s = StringBuilder("%PDF-1.4\n"); val at = objects.mapIndexed { i, o -> s.length.also { s.append("${i + 1} 0 obj\n$o\nendobj\n") } }
    val start = s.length
    s.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n"); at.forEach { s.append("%010d 00000 n \n".format(it)) }
    s.append("trailer\n<</Size ${objects.size + 1}/Root 1 0 R$trailer>>\nstartxref\n$start\n%%EOF")
    return s.toString().toByteArray(Charsets.ISO_8859_1)
  }

  private val body = listOf(
    "<</Type/Catalog/Pages 2 0 R/Outlines 6 0 R/Names<</Dests<</Names[(two) [5 0 R /Fit]]>>>>>>",
    "<</Type/Pages/Count 3/Kids[3 0 R 4 0 R]>>", "<</Type/Page/Parent 2 0 R>>", "<</Type/Pages/Parent 2 0 R/Count 2/Kids[5 0 R 9 0 R]>>", "<</Type/Page/Parent 4 0 R>>",
    "<</First 7 0 R/Last 8 0 R>>",
    "<</Title(Teil \\(1\\) \\344)/Dest[3 0 R/XYZ 0 0 0]/First 10 0 R/Next 8 0 R>>", "<</Title<FEFF00DC00620065>/A<</S/GoTo/D(two)>>/Next 7 0 R>>", "<</Type/Page/Parent 4 0 R>>",
    "<</Title(Unter)/Dest[9 0 R/Fit]>>")

  @Test fun theContentsOfAnOldStyleFile() {
    val want = listOf(OutlineEntry("Teil (1) \u00E4", 0, 0), OutlineEntry("Unter", 2, 1), OutlineEntry("\u00DCbe", 1, 0))
    assertEquals(want, PdfOutline.read(file(plain(body, ""))))
    assertEquals("a file that needs a password", emptyList<OutlineEntry>(), PdfOutline.read(file(plain(body, "/Encrypt<</V 1>>"))))
  }

  private fun packed(body: List<String>): ByteArray {
    val out = ByteArrayOutputStream(); out.write("%PDF-1.5\n".toByteArray())
    fun deflate(b: ByteArray) = ByteArrayOutputStream().also { o -> DeflaterOutputStream(o).use { it.write(b) } }.toByteArray()
    fun stream(n: Int, dict: String, data: ByteArray): Int { val at = out.size(); out.write("$n 0 obj\n<<$dict/Filter/FlateDecode/Length ${data.size}>>\nstream\n".toByteArray()); out.write(data); out.write("\nendstream\nendobj\n".toByteArray()); return at }
    val texts = body.map { it.toByteArray(Charsets.ISO_8859_1) }; var p = 0
    val head = texts.mapIndexed { i, t -> "${i + 1} $p ".also { p += t.size + 1 } }.joinToString("")
    val pack = stream(11, "/Type/ObjStm/N ${body.size}/First ${head.length}", deflate(head.toByteArray() + texts.flatMap { it.toList() + 32 }.toByteArray()))
    val at = out.size()
    val rows = listOf(listOf(0, 0, 0)) + body.indices.map { listOf(2, 11, it) } + listOf(listOf(1, pack, 0), listOf(1, at, 0))
    // Rows of 1, 2 and 1 bytes with PNG's "up" filter, as most writers do it
    val raw = rows.map { (a, b, c) -> byteArrayOf(a.toByte(), (b shr 8).toByte(), b.toByte(), c.toByte()) }
    val data = raw.flatMapIndexed { i, r -> listOf<Byte>(2) + r.mapIndexed { k, x -> (x - (if (i == 0) 0 else raw[i - 1][k])).toByte() } }.toByteArray()
    stream(12, "/Type/XRef/Size 13/W[1 2 1]/Root 1 0 R/DecodeParms<</Predictor 12/Columns 4>>", deflate(data)); out.write("startxref\n$at\n%%EOF".toByteArray())
    return out.toByteArray()
  }

  @Test fun theContentsOfAPackedFile() = assertEquals(listOf("Teil (1) \u00E4", "Unter", "\u00DCbe"), PdfOutline.read(file(packed(body))).map { it.title })

  private val pen = PdfMark("pen", 0x14201B, 0.01f, listOf(0.1f, 0.1f, 0.2f, 0.3f, 0.4f, 0.2f))
  private val text = PdfMark("rects", 0x3FA37C, 0f, listOf(0.1f, 0.5f, 0.6f, 0.55f), "Größe (α)")

  /** The annotations of a page of a marked copy, read back. */
  private fun marked(b: ByteArray, marks: Map<Int, List<PdfMark>>, page: Int): List<Map<String, Any?>> {
    val to = file(ByteArray(0))
    assertTrue(PdfMarks.write(file(b), marks, to))
    val new = to.readBytes()
    assertArrayEquals("the old file stays as it is", b, new.copyOf(b.size))
    val pdf = PdfFile(java.nio.ByteBuffer.wrap(new)).also { it.references(it.start()) }
    assertEquals(PdfOutline.read(file(b)), PdfOutline.read(to))
    return pdf.list(pdf.dict(PdfRef(page))!!["Annots"])!!.map { pdf.dict(it)!! }
  }
  private fun rect(a: Map<String, Any?>) = (a["Rect"] as List<*>).map { (it as Double).toInt() }

  @Test fun marksGoIntoACopy() {
    val pages = body.toMutableList().also { it[1] = "<</Type/Pages/Count 3/MediaBox[0 0 200 300]/Kids[3 0 R 4 0 R]>>"; it[2] = "<</Type/Page/Annots[ <</Subtype/Link>> ]/Parent 2 0 R>>" }
    for (b in listOf(plain(pages, ""), packed(pages))) {
      val a = marked(b, mapOf(0 to listOf(pen, text)), 3)
      assertEquals("what was there stays", listOf("Link", "Ink", "Highlight"), a.map { (it["Subtype"] as PdfName).value })
      assertEquals(listOf(18, 238, 82, 282), rect(a[1])); assertEquals(listOf(20, 190, 120, 200), rect(a[2]))
      assertEquals("Größe (α)", String((a[2]["Contents"] as PdfText).bytes, Charsets.UTF_16))
      // Marking the marked copy again keeps the first marks
      val once = file(ByteArray(0)); assertTrue(PdfMarks.write(file(b), mapOf(0 to listOf(pen)), once))
      assertEquals(3, marked(once.readBytes(), mapOf(0 to listOf(text)), 3).size)
    }
  }

  @Test fun marksOnPagesThatLieOnTheirSide() {
    fun at(turn: Int) = rect(marked(plain(body.toMutableList().also { it[2] = "<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 300]/CropBox[10 20 500 220]/Rotate $turn>>" }, ""), mapOf(0 to listOf(PdfMark("rects", 0, 0f, listOf(0f, 0f, 0.5f, 0.1f)))), 3).single())
    // The visible part is 190 x 200; its shown top left corner wanders around the page
    assertEquals(listOf(10, 201, 105, 220), at(0)); assertEquals(listOf(10, 20, 30, 120), at(90))
    assertEquals(listOf(105, 20, 200, 39), at(180)); assertEquals(listOf(180, 120, 200, 220), at(270))
  }

  @Test fun linesInAFileAreFoundAgain() {
    for (turn in listOf(0, 90, 180, 270)) {
      val b = plain(body.toMutableList().also { it[2] = "<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 300]/Rotate $turn/Annots[<</Subtype/Ink/F 2/InkList[[1 1 2 2]]>> <</Subtype/Ink/InkList 5>>]>>" }, "")
      val to = file(ByteArray(0)); assertTrue(PdfMarks.write(file(b), mapOf(0 to listOf(pen, text)), to))
      val all = PdfMarks.read(to, true)
      assertEquals(setOf(0), all.keys); assertEquals(listOf("pen", "rects"), all[0]!!.map { it.kind }); assertEquals(listOf(0x14201B, 0x3FA37C), all[0]!!.map { it.color })
      assertArrayEquals(pen.points.toFloatArray(), all[0]!![0].points.toFloatArray(), 0.001f); assertEquals(0.01f, all[0]!![0].width, 0.001f)
      assertArrayEquals(text.points.toFloatArray(), all[0]!![1].points.toFloatArray(), 0.001f)
      assertEquals(1, PdfMarks.read(to, false)[0]!!.size)
    }
    assertEquals(emptyMap<Int, Any>(), PdfMarks.read(file("%PDF".toByteArray()), true))
  }

  @Test fun filesThatTakeNoMarks() {
    val to = file(ByteArray(0)); val marks = mapOf(0 to listOf(pen))
    assertFalse(PdfMarks.write(file(plain(body, "/Encrypt<</V 1>>")), marks, to)); assertFalse(PdfMarks.write(file("%PDF-1.4".toByteArray()), marks, to))
    assertFalse("a page that isn't there", PdfMarks.write(file(plain(body, "")), mapOf(9 to listOf(pen)), to))
    val good = packed(body); val random = java.util.Random(3)
    repeat(300) { val b = good.copyOf(); repeat(6) { b[random.nextInt(b.size)] = random.nextInt(256).toByte() }; PdfMarks.write(file(b), marks, to) }
  }

  /** Marks real files for a look with other PDF programs. */
  @Test fun markRealFiles() {
    val dir = System.getenv("SPRIG_PDFS"); assumeTrue(dir != null)
    File(dir!!, "packed.pdf").writeBytes(packed(body.toMutableList().also { it[1] = "<</Type/Pages/Count 3/MediaBox[0 0 200 300]/Kids[3 0 R 4 0 R]>>"; it[2] = "<</Type/Page/Rotate 90/Parent 2 0 R>>" }))
    for (f in File(dir).listFiles()!!.filter { it.name.endsWith(".pdf") && !it.name.startsWith("marked-") }) {
      val ok = PdfMarks.write(f, mapOf(0 to listOf(pen, text, PdfMark("marker", 0xF2C200, 0.026f, listOf(0.1f, 0.7f, 0.5f, 0.72f, 0.9f, 0.7f)))), File(dir, "marked-${f.name}"))
      println("${f.name} $ok")
      if (!ok) File(dir, "marked-${f.name}").delete()
    }
  }

  @Test fun brokenFilesHaveNoContents() {
    val good = plain(body, ""); val random = java.util.Random(7)
    assertEquals(emptyList<OutlineEntry>(), PdfOutline.read(file(ByteArray(0)))); assertEquals(emptyList<OutlineEntry>(), PdfOutline.read(file("%PDF-1.4 hello".toByteArray())))
    repeat(400) { val b = good.copyOf(); repeat(6) { b[random.nextInt(b.size)] = random.nextInt(256).toByte() }; PdfOutline.read(file(b)) }
  }

  @Test fun aRealFile() { val path = System.getenv("SPRIG_PDF"); assumeTrue(path != null); val l = PdfOutline.read(File(path!!)); File(System.getenv("SPRIG_OUT")!!).writeText(l.take(60).joinToString("\n")); assertTrue(l.isNotEmpty()) }

  @Test fun pagesLeftInTheChapter() {
    val l = listOf(OutlineEntry("a", 2, 0), OutlineEntry("b", 5, 0), OutlineEntry("c", 5, 1), OutlineEntry("d", -1, 0))
    assertEquals(listOf(null, null, 2, 1, 0, 4, 0), (0..5).map { PdfOutline.pagesLeft(l, it, 10) } + PdfOutline.pagesLeft(l, 9, 10)); assertNull(PdfOutline.pagesLeft(l.take(1), 3, 10))
  }

  @Test fun marksBecomeCardsAndText() {
    assertEquals("pharmacology Anti-Inflammatory fine\n\nnext", PdfNotes.clean("phar-\nmacology Anti-\nInflammatory \uFB01ne\n\n next "))
    val l = listOf(PdfNotes.Item(0, 0, "Aorta", "gross", "green"), PdfNotes.Item(0, -1, "", "", "black", 3), PdfNotes.Item(4, 1, "Vene", "", "green"))
    assertEquals(listOf(CardPair("Aorta", "gross\n\nS. 1"), CardPair("Vene", "S. 5")), PdfNotes.pairs(l, true) { "S. ${it + 1}" })
    assertEquals(listOf("gross", "S. 5"), PdfNotes.pairs(l, false) { "S. ${it + 1}" }.map { it.answer })
    assertEquals("# T\n\n## S. 1\n\n- Aorta\n  > gross\n- _Zeichnung_\n\n## S. 5\n\n- Vene\n", PdfNotes.markdown(l, "T", { "S. $it" }, "Zeichnung"))
  }

  @Test fun photosBecomeAPdf() {
    val out = ByteArrayOutputStream(); PhotoPdf(out).apply { add(ByteArray(500) { it.toByte() }, 300, 400); add(ByteArray(90), 400, 300); finish() }
    val s = out.toString("ISO-8859-1"); val start = s.substringAfterLast("startxref\n").substringBefore("\n").toInt(); assertTrue(s.startsWith("xref", start))
    val rows = s.substring(start).lines().drop(3).takeWhile { it.endsWith(" n ") }; assertEquals(8, rows.size)
    rows.forEachIndexed { i, r -> assertTrue(s.startsWith("${i + 1} 0 obj", r.take(10).toInt())) }
    assertTrue("/Count 2/Kids[3 0 R 6 0 R]" in s && "/MediaBox[0 0 595 793]" in s)
  }
}
