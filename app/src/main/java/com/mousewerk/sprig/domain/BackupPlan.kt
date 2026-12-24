package com.mousewerk.sprig.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** When an automatic backup is due, what it is called and which ones go; the same rules as on iOS. */
object BackupPlan {
  const val KEPT = 3

  /** Leaving: when today has none yet. Returning: only when the last one is older than yesterday, so a day with work in it isn't used up early. */
  fun isDue(last: Instant?, now: Instant, leaving: Boolean, zone: ZoneId = ZoneId.systemDefault()): Boolean {
    if (last == null || last > now) return true
    return ChronoUnit.DAYS.between(last.atZone(zone).toLocalDate(), now.atZone(zone).toLocalDate()) >= if (leaving) 1 else 2
  }

  fun fileName(device: String, day: LocalDate) = "Sprig $device $day.json"

  /** This device's own automatic backups that are no longer kept. Others in the folder (made by hand, by another device) are never listed. */
  fun outdated(names: List<String>, device: String): List<String> {
    val own = Regex(Regex.escape("Sprig $device ") + "\\d{4}-\\d{2}-\\d{2}\\.json")
    return names.filter { own.matches(it) }.sortedDescending().drop(KEPT)
  }
}
