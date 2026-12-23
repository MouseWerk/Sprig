package com.mousewerk.sprig.domain

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** How large a picture may be in memory: its longer side, and about 12 million pixels in all. */
object PictureSize {
  const val AREA = 12_000_000.0

  /** What to multiply both sides with, 1 for a picture that fits. */
  fun scale(w: Int, h: Int, pixels: Int): Float =
    min(1.0, min(pixels.toDouble() / max(1, max(w, h)), sqrt(AREA / max(1.0, w.toDouble() * h)))).toFloat()

  /** Every how many pixels to read (a power of two): enough for the target, never much more than twice its area. */
  fun sample(w: Int, h: Int, pixels: Int): Int {
    var n = Integer.highestOneBit(max(1, (1 / scale(w, h, pixels)).toInt()))
    while (w.toDouble() / n * (h.toDouble() / n) > 2 * AREA) n *= 2
    return n
  }
}
