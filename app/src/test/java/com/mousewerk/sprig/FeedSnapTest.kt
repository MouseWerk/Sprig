package com.mousewerk.sprig

import com.mousewerk.sprig.domain.FeedSnap
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedSnapTest {
  private fun t(page: Int, off: Float, aim: Int, v: Float, moving: Boolean = false, moved: Float = page - aim + off) = FeedSnap.target(page, off, aim, moving, v, 300f, moved)

  @Test fun aFlickMovesOnePage() {
    assertEquals(4, t(3, 0.05f, 3, 900f)); assertEquals(2, t(3, -0.05f, 3, -900f))
    // Already past the middle: still only one page
    assertEquals(4, t(4, -0.3f, 3, 4000f)); assertEquals(2, t(2, 0.3f, 3, -4000f))
  }

  @Test fun withoutSpeedTheWayCounts() {
    assertEquals(3, t(3, 0.03f, 3, 50f)); assertEquals(4, t(3, 0.2f, 3, 0f))
    assertEquals(4, t(4, -0.4f, 3, 0f)); assertEquals(2, t(3, -0.1f, 3, 0f))
  }

  @Test fun flickingBackReturns() { assertEquals(3, t(3, 0.4f, 3, -900f)); assertEquals(3, t(4, -0.4f, 3, -900f)) }

  @Test fun aTapWhileThePageStillMovesGoesToTheNearest() {
    assertEquals(4, t(4, -0.4f, 4, 0f, true, 0f)); assertEquals(3, t(3, 0.3f, 4, 0f, true, 0f))
  }

  @Test fun noFlickIsLostWhileThePageStillMoves() {
    assertEquals(5, t(4, -0.2f, 4, 900f, true, 0.2f)); assertEquals(5, t(3, 0.4f, 4, 0f, true, 0.2f))
    assertEquals(3, t(3, 0.4f, 4, -900f, true, -0.1f)); assertEquals(1, t(2, 0.2f, 2, 0f, true, -0.2f))
  }
}
