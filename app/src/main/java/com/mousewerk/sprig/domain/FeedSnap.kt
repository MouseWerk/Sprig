package com.mousewerk.sprig.domain

import kotlin.math.max
import kotlin.math.min

/** Which page of the feed comes to rest when the finger lets go. */
object FeedSnap {
  /**
   * [page] and [off] are where the feed stands (off from -0.5 to 0.5). [aim] is the page it rests on, or, while it is still
   * [moving] there, the one it is on its way to. Faster than [slow] the direction of the flick decides, otherwise that of the
   * finger's way, [moved] in pages: phones that can't keep up report no speed at all, and their swipes count too.
   */
  fun target(page: Int, off: Float, aim: Int, moving: Boolean, velocity: Float, slow: Float, moved: Float): Int {
    val forward = if (velocity >= slow) true else if (velocity <= -slow) false else if (moved > 0.05f) true else if (moved < -0.05f) false else null
    return when (forward) {
      true -> (if (off < -0.02f) page else page + 1).let { if (moving) max(it, aim + 1) else it }
      false -> (if (off > 0.02f) page else page - 1).let { if (moving) min(it, aim - 1) else it }
      // Hardly moved: stays, or if caught on the way, whichever is nearer
      null -> if (moving) page else aim
    }
  }
}
