package com.mousewerk.sprig

import com.mousewerk.sprig.domain.PageCrop
import org.junit.Assert.*
import org.junit.Test

/** The same cases as PageCropTests in the iOS app. */
class PageCropTest {
  private fun page(vararg blocks: List<Int>, paper: Int = 0xFFFFFF, ink: Int = 0x202020): PageCrop.Scan {
    val w = 200; val h = 280
    val px = IntArray(w * h) { paper }
    for ((x0, y0, x1, y1) in blocks) for (y in y0 until y1) for (x in x0 until x1) px[y * w + x] = ink
    return PageCrop.scan(px, w, h)
  }
  private val text = listOf(30, 40, 170, 240)
  private fun near(a: Double, b: Double) = assertEquals(a, b, 0.006)

  @Test fun cropsToTheTextWithALittleAir() {
    val b = PageCrop.Group(listOf(page(text))).box!!
    near(0.13, b.left); near(0.87, b.right); near(40 / 280.0 - 0.0143, b.top); near(240 / 280.0 + 0.0143, b.bottom)
  }
  @Test fun darkPaperWorksToo() = near(0.13, PageCrop.Group(listOf(page(text, paper = 0x101010, ink = 0xE0E0E0))).box!!.left)
  @Test fun aSpeckIsNotContent() = near(0.13, PageCrop.Group(listOf(page(text, listOf(3, 270, 4, 271)))).box!!.left)
  @Test fun narrowMarginsStay() = assertNull(PageCrop.Group(listOf(page(listOf(4, 10, 196, 270)))).box)
  @Test fun aBlankPageHasNoBox() = assertNull(PageCrop.Group(listOf(page())).box)

  @Test fun repeatedPageNumbersAreLeftOut() {
    val number = listOf(96, 262, 104, 266)
    val g = PageCrop.Group(List(4) { page(text, number) })
    near(240 / 280.0 + 0.0143, g.box!!.bottom)
    assertEquals(g.box, g.box(page(text, number)))
  }
  @Test fun aHeadingThatAppearsOnceStays() {
    val g = PageCrop.Group(listOf(page(text, listOf(40, 12, 120, 17)), page(text), page(text), page(text)))
    assertTrue(g.box!!.top <= 12 / 280.0)
  }
  @Test fun aPageWithMoreContentGetsMoreRoom() {
    val g = PageCrop.Group(List(3) { page(text) })
    val wide = g.box(page(listOf(12, 40, 170, 240)))!!
    near(0.04, wide.left); near(0.87, wide.right)
    assertNull(g.box(page(listOf(2, 40, 198, 240))))
  }
  @Test fun neverLessThanHalf() {
    val b = PageCrop.Group(listOf(page(listOf(90, 20, 110, 40)))).box!!
    near(0.5, b.width); near(0.5, b.height); near(0.0, b.top)
  }
  @Test fun looksAtTwelvePagesAtMost() {
    val s = PageCrop.samplePages((0..99).toList())
    assertEquals(12, s.size); assertEquals(0, s.first()); assertEquals(99, s.last())
  }
}
