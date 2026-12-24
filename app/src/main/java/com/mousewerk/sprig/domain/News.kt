package com.mousewerk.sprig.domain

object News {
  /** Goes up with each release that has something to tell. */
  const val EDITION = 32

  /** Someone new sees the intro instead and starts at the current edition. */
  fun due(onboarded: Boolean, seen: Int) = onboarded && seen < EDITION
}
