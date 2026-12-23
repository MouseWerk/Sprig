package com.mousewerk.sprig

import com.mousewerk.sprig.domain.*
import com.mousewerk.sprig.domain.ImageOcclusion.Area
import com.mousewerk.sprig.domain.ImageOcclusion.Box
import org.junit.Assert.*
import org.junit.Test

class OcclusionTest {
  private val a = Box(Area(0.1f, 0.2f, 0.3f, 0.1f), " Aorta "); private val b = Box(Area(0.5f, 0.5f, 0.25f, 0.25f))

  @Test fun masksHaveAnkisForm() {
    val one = ImageOcclusion.svg(a, listOf(a, b), false, 1000, 800)
    assertTrue(one, "viewBox=\"0 0 1000 800\"" in one && "class=\"qshape\" x=\"100.00\" y=\"160.00\" width=\"300.00\" height=\"80.00\"" in one)
    val all = ImageOcclusion.svg(a, listOf(a, b), true, 1000, 800)
    assertEquals(2, Regex("<rect").findAll(all).count()); assertEquals(1, Regex("qshape").findAll(all).count())
  }

  @Test fun fieldsStayInsideThePicture() {
    val r = ImageOcclusion.area(0.9f, 0.5f, 1.4f, -0.2f); assertEquals(1f, r.x + r.w, 1e-5f); assertEquals(0f, r.y, 0f)
    assertEquals(Area(0.75f, 0f, 0.25f, 0.25f), ImageOcclusion.moved(b.area, 9f, -9f))
    val small = Box(Area(0.55f, 0.55f, 0.05f, 0.05f)); assertEquals(small, ImageOcclusion.at(0.57f, 0.57f, listOf(b, small))); assertNull(ImageOcclusion.at(0.05f, 0.95f, listOf(b, small)))
  }

  @Test fun cardsNameEveryFile() {
    val c = ImageOcclusion.card("Herz", a.label, "p.jpg", "m.svg")
    assertEquals("Herz\n![occl](cardimg/p.jpg|cardimg/m.svg)", c.question); assertEquals("Aorta\n![img](cardimg/p.jpg)", c.answer)
    assertEquals(setOf("p.jpg", "m.svg"), CardText.imageFiles(c.question + c.answer).toSet())
  }

  @Test fun theBackShowsTheSharedPictureOnce() {
    val own = ImageOcclusion.revealed("Name it\n![occl](cardimg/a.jpg|cardimg/m.svg)", "Leaf\n![img](cardimg/a.jpg)")
    assertEquals(ImageOcclusion.Revealed("Name it", mapOf("a.jpg" to "m.svg")), own)
    assertEquals("", ImageOcclusion.revealed("![occl](cardimg/a.jpg|cardimg/m.svg)", "![img](cardimg/a.jpg)")?.front)
    assertNull(ImageOcclusion.revealed("![occl](cardimg/a.jpg|cardimg/m.svg)", "![img](cardimg/b.jpg)")); assertNull(ImageOcclusion.revealed("a", "b"))
  }

  @Test fun withoutAMarkEveryAreaIsAsked() {
    assertEquals(listOf(false, true), ImageOcclusion.asked(listOf("<rect x=\"1\"/>", "<ellipse class='a qshape'/>"))); assertEquals(listOf(true, true), ImageOcclusion.asked(listOf("<rect/>", "<circle/>")))
  }

  @Test fun formulasAreSpokenInTheAppsLanguage() {
    val old = Strings.choice
    Strings.choice = "de"; assertEquals("a durch b zum Quadrat", MathText.spoken("\\frac{a}{b^2}")); Strings.choice = "en"; assertEquals("square root of x", CardText.speakable("$\\sqrt{x}$")); Strings.choice = old
  }
}
