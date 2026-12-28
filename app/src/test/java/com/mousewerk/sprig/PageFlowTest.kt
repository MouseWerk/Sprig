package com.mousewerk.sprig

import com.mousewerk.sprig.domain.PageFlow as F
import org.junit.Assert.*
import org.junit.Test

/** The same cases as PageFlowTests in the iOS app. */
class PageFlowTest {
  /** A line of 1.5 % height at row [n], two percent apart. */
  private fun line(text: String, n: Number, left: Double = 0.1, right: Double = 0.9, size: Double = 0.015) = (0.1 + n.toDouble() * 0.02).let { F.Line(text, F.Rect(left, it, right, it + size)) }
  private fun flow(vararg lines: F.Line, pictures: List<F.Rect> = emptyList()) = F.blocks(lines.toList(), 0, 0.015, pictures)
  private fun texts(vararg lines: F.Line) = flow(*lines).map { it.text }

  @Test fun linesBecomeAParagraph() = assertEquals(listOf("The heart pumps blood through the whole body."), texts(line("The heart pumps blood", 0), line("through the whole body.", 1)))

  @Test fun dividedWords() {
    assertEquals("Pharmakokinetik", F.join("Pharmako-", "kinetik"))
    assertEquals("Herz-Kreislauf", F.join("Herz-", "Kreislauf"))
    assertEquals("1990 - 2000", F.join("1990 -", "2000"))
    assertEquals("Pharmakologie", F.join("Pharma\u00ad", "kologie"))
  }

  @Test fun aGapAnIndentAndAShortLineStartParagraphs() {
    assertEquals(2, flow(line("One", 0), line("two.", 1), line("Three", 3), line("four", 4)).size)
    assertEquals(listOf("One two", "Three four"), texts(line("One", 0), line("two", 1), line("Three", 2, left = 0.13), line("four", 3)))
    assertEquals(2, flow(line("One", 0), line("two.", 1, right = 0.4), line("Three", 2)).size)
    assertEquals(1, flow(line("One", 0), line("two", 1, right = 0.4), line("Three", 2)).size)
  }

  @Test fun headingsAndLists() {
    val b = flow(line("The Heart", 0, right = 0.4, size = 0.022), line("It has", 2), line("• two atria that take", 3), line("blood in", 4, left = 0.13), line("• two ventricles", 5))
    assertEquals(listOf(F.Kind.HEADING, F.Kind.PARAGRAPH, F.Kind.ITEM, F.Kind.ITEM), b.map { it.kind })
    assertEquals("• two atria that take blood in", b[2].text)
    assertTrue(F.isItem("1. First") && F.isItem("a) first") && F.isItem("- first") && !F.isItem("1.5 mg") && !F.isItem("A normal line"))
  }

  @Test fun columnsAreReadOneAfterTheOther() {
    val lines = listOf(line("A heading over both columns of this page", 0)) + (0..4).flatMap { listOf(line("Left$it", 2 + it, right = 0.47), line("Right$it", 2 + it, left = 0.53)) }
    assertEquals(listOf("A heading over both columns of this page", "Left0 Left1 Left2 Left3 Left4", "Right0 Right1 Right2 Right3 Right4"), texts(*lines.toTypedArray()))
  }

  @Test fun aHeadingInTheMiddleSplitsTheColumns() {
    fun two(a: String, b: String, from: Int) = (0..3).flatMap { listOf(line("$a$it", from + it, right = 0.47), line("$b$it", from + it, left = 0.53)) }
    val lines = two("A", "B", 0) + line("Over both", 5) + two("C", "D", 7)
    assertEquals(listOf("A0 A1 A2 A3", "B0 B1 B2 B3", "Over both", "C0 C1 C2 C3", "D0 D1 D2 D3"), texts(*lines.toTypedArray()))
  }

  @Test fun aSentenceGoesOnInTheNextColumn() {
    val lines = (0..3).flatMap { listOf(line(if (it == 0) "Start of it" else "left$it", it, right = 0.47), line("right$it", it, left = 0.53)) }
    assertEquals(listOf("Start of it left1 left2 left3 right0 right1 right2 right3"), texts(*lines.toTypedArray()))
  }

  @Test fun aShortLineOverIndentedText() =
    assertEquals(listOf("NAME", "zsh is a shell with many features"), texts(line("NAME", 0, right = 0.17), line("zsh is a shell", 1, left = 0.2), line("with many features", 2, left = 0.2)))

  @Test fun aTableIsCutOut() {
    val lines = listOf(line("Doses are listed here.", 0)) + (0..3).flatMap { i -> (0..2).map { c -> line("x$i$c", 2 + i, 0.1 + c * 0.3, 0.25 + c * 0.3) } } + line("After the table.", 7)
    val b = flow(*lines.toTypedArray())
    assertEquals(listOf(F.Kind.PARAGRAPH, F.Kind.CUTOUT, F.Kind.PARAGRAPH), b.map { it.kind })
    assertEquals(0.1, b[1].rect.left, 0.001); assertEquals(0.85, b[1].rect.right, 0.001)
  }

  @Test fun picturesStandWhereTheyBelong() =
    assertEquals(listOf(F.Kind.PARAGRAPH, F.Kind.CUTOUT, F.Kind.PARAGRAPH), flow(line("Before.", 0), line("After.", 20), pictures = listOf(F.Rect(0.2, 0.15, 0.8, 0.45))).map { it.kind })

  @Test fun runningHeadsGo() {
    val pages = (0..4).map { listOf(F.Line("Pharmacology ${it + 1}", F.Rect(0.1, 0.04, 0.4, 0.055)), line("Text of page $it", 3), F.Line("${it + 1}", F.Rect(0.48, 0.95, 0.52, 0.965))) }
    assertEquals(listOf("Text of page 2"), F.body(2) { pages.getOrElse(it) { emptyList() } }.map { it.text })
    assertEquals(listOf("Text of page 0"), F.body(0) { pages.getOrElse(it) { emptyList() } }.map { it.text })
    assertEquals(3, F.body(0) { if (it == 0) pages[0] else emptyList() }.size)
  }

  @Test fun textGoesOnOverThePage() {
    val a = flow(line("The liver breaks down", 0), line("many medi-", 1))[0]
    val b = F.blocks(listOf(line("cines slowly.", 0)), 1, 0.015)[0]
    assertTrue(F.goesOn(a, b))
    val both = F.joined(a, b)
    assertEquals("The liver breaks down many medicines slowly.", both.text)
    val places = F.places(both, 27, both.text.length)
    assertEquals(listOf(0, 1), places.map { it.page })
    assertEquals(0 to 13, places[1].from to places[1].to)
    assertFalse(F.goesOn(flow(line("Done.", 0))[0], b))
  }

  @Test fun charactersKeepTheirPlace() =
    assertEquals(listOf("beta", "gamma"), F.places(flow(line("Alpha beta", 0), line("gamma delta", 1))[0], 6, 16).map { it.line.text.substring(it.from, it.to) })

  @Test fun aMarkCoversWholeWords() {
    val l = F.Line("alpha beta gamma delta", F.Rect(0.1, 0.2, 0.9, 0.22))
    assertEquals(0 to l.text.length, l.covered(F.Rect(0.1, 0.2, 0.9, 0.22)))
    assertEquals("beta gamma", l.covered(F.Rect(0.33, 0.2, 0.66, 0.22))!!.let { (a, z) -> l.text.substring(a, z) })
    assertNull(l.covered(F.Rect(0.1, 0.3, 0.9, 0.32)))
  }

  @Test fun aDoubleTapFindsItsColumn() {
    val areas = F.areas((0 until 8).flatMap { listOf(line("Left text here", it, 0.1, 0.46), line("Right text here", it, 0.54, 0.9)) })
    assertEquals(2, areas.size)
    assertEquals(0, F.area(0.3, 0.15, areas)); assertEquals(1, F.area(0.7, 0.15, areas)); assertNull(F.area(0.3, 0.8, areas))
  }

  @Test fun aPageIsReadInSentences() {
    val s = com.mousewerk.sprig.domain.SpokenPage(flow(line("The Heart", 0, right = 0.3, size = 0.022), line("It pumps blood. It never", 3), line("rests. Not once.", 4, right = 0.5)) + F.Block(F.Kind.CUTOUT, 0, F.Rect(0.0, 0.5, 1.0, 0.9)))
    assertEquals(listOf("The Heart", "It pumps blood.", "It never rests.", "Not once."), s.sentences.map(s::text))
    assertEquals(2, s.find { if (it.kind == F.Kind.HEADING) null else 20 })
    assertTrue(com.mousewerk.sprig.domain.SpokenPage(emptyList()).sentences.isEmpty())
  }

  @Test fun aHeadingThatRepeatsIsNoRunningHead() {
    val page = listOf(F.Line("3. Effects", F.Rect(0.1, 0.05, 0.5, 0.075)), F.Line("My Script", F.Rect(0.1, 0.02, 0.3, 0.035))) + (2..8).map { line("Some text on the page", it) }
    assertEquals(listOf("3. Effects"), F.body(3) { page }.take(1).map { it.text })
  }

  @Test fun aNumberedHeadingIsNoList() {
    val b = flow(line("3. Effects", 0, right = 0.4, size = 0.022), line("Most drugs act on receptors.", 3), line("1. First", 5, right = 0.3), line("2. Second", 6, right = 0.3))
    assertEquals(listOf(F.Kind.HEADING, F.Kind.PARAGRAPH, F.Kind.ITEM, F.Kind.ITEM), b.map { it.kind })
  }

  @Test fun linesWithoutTallLettersAreNoSmallerPrint() {
    // Print of 0.01 per em on one baseline, as high as its letters
    fun tight(top: Double, bottom: Double) = F.Rect(0.1, 0.5 - top * 0.01, 0.9, 0.5 + bottom * 0.01)
    val full = tight(0.7, 0.21)
    for ((text, r) in listOf("Das Herz pumpt" to full, "zusammen." to tight(0.46, 0.0), "Kammern" to tight(0.7, 0.0), "genug" to tight(0.46, 0.21))) {
      val it = F.fullHeight(text, r)
      assertEquals(text, full.top, it.top, 1e-9); assertEquals(text, full.bottom, it.bottom, 1e-9)
    }
    assertEquals(tight(0.3, 0.0), F.fullHeight("—", tight(0.3, 0.0)))
  }

  /** As measured: text of 10 points on a page of 842, in whole points. */
  @Test fun roundedBoundsAreNoOtherPrint() {
    fun measured(text: String, points: Int) = F.fullHeight(text, F.Rect(0.1, 0.2, 0.9, 0.2 + points / 842.0), 1 / 842.0).height * 842
    val usual = measured("Das Herz pumpt", 10)
    for (h in listOf(measured("zusammen.", 6), measured("sich über die Vorhöfe aus.", 8), measured("genug", 8))) assertEquals(usual, h, usual * 0.12)
    assertTrue(measured("Das Herz und seine Erregung", 17) > usual * 1.15)
  }
}
