package com.mousewerk.sprig.domain

import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Now, in the millisecond precision everything is stored and synced in. */
fun nowMs(): Instant = Instant.now().truncatedTo(ChronoUnit.MILLIS)

/** "Never" in saved dates (Swift's `Date.distantPast`). */
val DISTANT_PAST: Instant = Instant.parse("0001-01-01T00:00:00Z")

/**
 * "YYYY-MM-DD" in the device's local calendar. Streaks, daily counts and due
 * dates are all keyed by local day, never UTC.
 */
object DayKey {
  private val pattern = Regex("(\\d{4})-(\\d{1,2})-(\\d{1,2})")

  fun of(at: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String = of(at.atZone(zone).toLocalDate())
  fun of(day: LocalDate): String = "%04d-%02d-%02d".format(java.util.Locale.ROOT, day.year, day.monthValue, day.dayOfMonth)

  fun parse(key: String): LocalDate? {
    val m = pattern.matchEntire(key.take(10)) ?: return null
    return runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull()
  }

  /** Whole calendar days from [a] to [b]; null if either key can't be read. */
  fun daysBetween(a: String, b: String): Int? {
    val da = parse(a) ?: return null
    val db = parse(b) ?: return null
    return ChronoUnit.DAYS.between(da, db).toInt()
  }

  fun today(): LocalDate = LocalDate.now()

  /** Start of tomorrow: a card is due when its next review falls before it. */
  fun dueCutoff(now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): Instant =
    now.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()
}

fun Instant.plusLocalDays(days: Long, zone: ZoneId = ZoneId.systemDefault()): Instant = atZone(zone).plusDays(days).toInstant()

/** Scheduling state of one card. A card without state is new and always due. */
@Serializable
data class SrsState(
  val interval: Double,
  val repetition: Int,
  val easeFactor: Double,
  val nextReview: @Contextual Instant,
) {
  companion object {
    fun initial(now: Instant) = SrsState(0.0, 0, 2.5, now)
  }
}

/** Grades: Again 0, Hard 3, Good 5 (swipe); Type uses 4 for a close answer. */
object Grade {
  const val AGAIN = 0
  const val HARD = 3
  const val CLOSE = 4
  const val GOOD = 5
}

/** How the next review of a card is planned. */
enum class StudyPlan(val raw: String) {
  ADAPTIVE("adaptive"), CLASSIC("classic");
  companion object { fun of(raw: String?) = entries.firstOrNull { it.raw == raw } ?: ADAPTIVE }
}

/**
 * FSRS-5 with its published weights, aiming at 90 % remembered. It keeps its
 * state in the same fields as the classic plan: the interval holds the
 * stability, the ease the difficulty.
 */
object Fsrs {
  private val w = doubleArrayOf(0.40255, 1.18385, 3.173, 15.69105, 7.1949, 0.5345, 1.4604, 0.0046, 1.54575, 0.1192, 1.01925, 1.9395, 0.11, 0.29605, 2.2698, 0.2315, 2.9898, 0.51655, 0.6621)

  private fun round2(x: Double) = floor(x * 100 + 0.5) / 100
  private fun clampD(x: Double) = min(10.0, max(1.0, x))
  private fun firstDifficulty(g: Int) = w[4] - exp(w[5] * (g - 1)) + 1
  private fun ease(d: Double) = round2(2.5 + (5.2824 - d) * 0.2543)
  private fun difficulty(ease: Double) = clampD(5.2824 - (ease - 2.5) / 0.2543)
  private fun days(s: Double) = max(1.0, floor(s + 0.5)).toLong()

  fun next(grade: Int, prev: SrsState?, now: Instant = nowMs()): SrsState {
    val g = if (grade < Grade.HARD) 1 else if (grade == Grade.HARD) 2 else 3
    val stability: Double
    val hard: Double
    if (prev == null) { stability = w[g - 1]; hard = clampD(firstDifficulty(g)) }
    else {
      val s = max(0.1, prev.interval)
      val d = difficulty(prev.easeFactor)
      val zone = ZoneId.systemDefault()
      val last = prev.nextReview.plusLocalDays(-days(s))
      val t = max(0, ChronoUnit.DAYS.between(last.atZone(zone).toLocalDate(), now.atZone(zone).toLocalDate()))
      val r = (1 + 19.0 / 81.0 * t / s).pow(-0.5)
      hard = clampD(w[7] * firstDifficulty(4) + (1 - w[7]) * (d - w[6] * (g - 3) * (10 - d) / 9))
      stability = if (g == 1) min(s, w[11] * d.pow(-w[12]) * ((s + 1).pow(w[13]) - 1) * exp(w[14] * (1 - r)))
      else s * (1 + exp(w[8]) * (11 - d) * s.pow(-w[9]) * (exp(w[10] * (1 - r)) - 1) * (if (g == 2) w[15] else 1.0))
    }
    val interval = round2(min(36_500.0, max(0.1, stability)))
    return SrsState(interval, if (g == 1) 0 else (prev?.repetition ?: 0) + 1, ease(hard), now.plusLocalDays(days(interval)))
  }
}

/** Planning: Sprig's SM-2 variant (the classic plan) or [Fsrs], and what both have in common. */
object Srs {
  fun sm2(grade: Int, prev: SrsState, now: Instant = nowMs()): SrsState {
    val interval: Double
    val repetition: Int
    when {
      grade == 3 -> {
        interval = when (prev.repetition) {
          0 -> 1.0
          1 -> 3.0
          else -> max(prev.interval + 1, jsRound(prev.interval * 1.2))
        }
        repetition = prev.repetition + 1
      }
      grade > 3 -> {
        interval = when (prev.repetition) {
          0 -> 1.0
          1 -> 6.0
          else -> jsRound(prev.interval * prev.easeFactor)
        }
        repetition = prev.repetition + 1
      }
      else -> { repetition = 0; interval = 1.0 }
    }
    val g = (5 - grade).toDouble()
    val ease = max(1.3, prev.easeFactor + (0.1 - g * (0.08 + g * 0.02)))
    return SrsState(interval, repetition, ease, now.plusLocalDays(min(interval, 36_500.0).toLong()))
  }

  /**
   * Applies a grade. A pass on a card that isn't due yet leaves its schedule
   * alone, so "Study All" and drills don't inflate intervals.
   *
   * For a deck with an [exam], a card that would only come back after the
   * exam comes back shortly before it instead, spread over the last days (by
   * [seed]). The interval itself stays, so the progress isn't lost.
   */
  fun next(grade: Int, prev: SrsState?, now: Instant = nowMs(), exam: String? = null, seed: Int = 0, plan: StudyPlan): SrsState {
    val state = if (prev != null && grade >= 3 && !isDue(prev, now)) prev
      else if (plan == StudyPlan.ADAPTIVE) Fsrs.next(grade, prev, now) else sm2(grade, prev ?: SrsState.initial(now), now)
    if (exam == null) return state
    val today = DayKey.of(now)
    val left = DayKey.daysBetween(today, exam) ?: return state
    if (left < 2) return state
    val due = DayKey.daysBetween(today, DayKey.of(state.nextReview)) ?: return state
    if (due < left) return state
    val window = max(1, min(5, left / 3))
    val days = left - 1 - (abs(seed) % window)
    return state.copy(nextReview = now.plusLocalDays(days.toLong()))
  }

  /** Days until a card with this schedule comes back. */
  fun daysAway(state: SrsState, now: Instant = nowMs()): Int =
    max(1, DayKey.daysBetween(DayKey.of(now), DayKey.of(state.nextReview)) ?: state.interval.toInt())

  /** Due from 00:00 of the local day the interval lands on. */
  fun isDue(state: SrsState?, now: Instant = nowMs()): Boolean = state == null || state.nextReview < DayKey.dueCutoff(now)

  /** JavaScript's Math.round (halves round up). */
  fun jsRound(x: Double): Double = floor(x + 0.5)
}

object Levels {
  fun xpToReach(level: Int): Int { val l = max(1, level); return 50 * l * (l - 1) }

  fun level(xp: Int): Int {
    var level = 1
    while (xpToReach(level + 1) <= max(0, xp)) level++
    return level
  }

  data class Info(val level: Int, val xpToNext: Int, val progress: Double, val rankKey: String)

  fun info(xp: Int): Info {
    val level = level(xp)
    val from = xpToReach(level)
    val to = xpToReach(level + 1)
    return Info(level, max(0, to - xp), min(1.0, (xp - from).toDouble() / (to - from)), rankKey(level))
  }

  fun rankKey(level: Int): String = "rank" + when {
    level >= 75 -> "Sage"
    level >= 50 -> "Grandmaster"
    level >= 35 -> "Master"
    level >= 20 -> "Expert"
    level >= 10 -> "Scholar"
    level >= 5 -> "Apprentice"
    else -> "Novice"
  }

  fun xpForGrade(g: Int): Int = if (g >= 4) 12 else if (g == 3) 8 else 5
}

/** Lifetime statistics, stored as JSON in the shape both apps share. */
@Serializable
data class UserStats(
  val totalCardsReviewed: Int = 0,
  val totalStudyTime: Int = 0,
  val lastStudyDate: String = "",
  val currentStreak: Int = 0,
  val longestStreak: Int = 0,
  val achievements: List<String> = emptyList(),
  val dailyReviews: Map<String, Int> = emptyMap(),
  val totalXp: Int = 0,
  val streakFreezes: Int = 0,
  val focusSessions: Int = 0,
  val quizzesCompleted: Int = 0,
  val perfectSessions: Int = 0,
  val earlySessions: Int = 0,
  val lateSessions: Int = 0,
  val questsClaimed: Int = 0,
  val harvests: Int = 0,
  val sunshineBought: Int = 0,
  val freezesUsed: Int = 0,
  val decksCreated: Int = 0,
  val cardsAdded: Int = 0,
  val highlights: Int = 0,
  val readAlouds: Int = 0,
  val typedCorrect: Int = 0,
) {
  val bestDay: Int get() = dailyReviews.values.maxOrNull() ?: 0
  val activeDays: Int get() = dailyReviews.values.count { it > 0 }

  /** The streak every screen shows: the stored one goes stale after a gap. */
  fun liveStreak(now: Instant = Instant.now()): Int {
    if (lastStudyDate.isEmpty()) return 0
    val gap = DayKey.daysBetween(lastStudyDate, DayKey.of(now)) ?: return 0
    return if (gap <= 1 || (gap == 2 && streakFreezes > 0)) currentStreak else 0
  }

  fun reviews(on: Instant = Instant.now()): Int = dailyReviews[DayKey.of(on)] ?: 0

  /** Every achievement now earned, added to the list; second: the new ones. */
  fun unlocked(): Pair<UserStats, List<String>> {
    val have = achievements.toSet()
    val fresh = Achievement.all.filter { it.id !in have && it.isUnlocked(this) }.map { it.id }
    return if (fresh.isEmpty()) this to fresh else copy(achievements = achievements + fresh) to fresh
  }

  companion object { const val MAX_FREEZES = 3 }
}

/** What one study action did, for messages and the session summary. */
data class StatsUpdate(
  val xpGained: Int = 0,
  val leveledUp: Boolean = false,
  val newLevel: Int = 1,
  val freezeUsed: Boolean = false,
  val freezeEarned: Boolean = false,
  val newAchievements: List<String> = emptyList(),
)

object StatsEngine {
  /** The one entry point for every study action. */
  fun apply(
    stats: UserStats, cardsReviewed: Int, seconds: Int, grade: Int?,
    bonusXp: Int = 0, boost: Boolean = false, now: Instant = nowMs(),
  ): Pair<UserStats, StatsUpdate> {
    val base = (grade?.let { Levels.xpForGrade(it) * max(1, cardsReviewed) } ?: 0) + max(0, bonusXp)
    val gained = if (boost) base * 2 else base
    val today = DayKey.of(now)
    var daily = stats.dailyReviews
    if (cardsReviewed > 0) {
      daily = daily + (today to (daily[today] ?: 0) + cardsReviewed)
      if (daily.size > 370) {
        val cutoff = DayKey.of(now.plusLocalDays(-370))
        daily = daily.filterKeys { it >= cutoff }
      }
    }
    var streak = stats.currentStreak
    var freezes = stats.streakFreezes
    var lastDate = stats.lastStudyDate
    var used = false
    var earned = false
    val last = stats.lastStudyDate.take(10)
    if (last != today) {
      var moved = true
      val gap = if (last.isEmpty()) null else DayKey.daysBetween(last, today)
      when {
        gap == null -> streak = 1
        gap <= 0 -> moved = false // clock went back: no change, and no freeze
        gap == 1 -> streak += 1
        gap == 2 && freezes > 0 -> { freezes -= 1; streak += 1; used = true }
        else -> streak = 1
      }
      if (moved && streak > 0 && streak % 7 == 0 && freezes < UserStats.MAX_FREEZES) { freezes += 1; earned = true }
      if (moved) lastDate = today
    }
    val (next, fresh) = stats.copy(
      totalCardsReviewed = stats.totalCardsReviewed + cardsReviewed,
      totalStudyTime = stats.totalStudyTime + max(0, seconds),
      totalXp = stats.totalXp + gained,
      dailyReviews = daily, currentStreak = streak, longestStreak = max(stats.longestStreak, streak),
      streakFreezes = freezes, lastStudyDate = lastDate,
      freezesUsed = stats.freezesUsed + if (used) 1 else 0,
    ).unlocked()
    val level = Levels.level(next.totalXp)
    return next to StatsUpdate(gained, level > Levels.level(stats.totalXp), level, used, earned, fresh)
  }

  /** Takes back one swiped card (undo). Streak, freezes and achievements stay. */
  fun revert(stats: UserStats, seconds: Int, xp: Int, dayKey: String): UserStats {
    val left = (stats.dailyReviews[dayKey] ?: 0) - 1
    return stats.copy(
      totalCardsReviewed = max(0, stats.totalCardsReviewed - 1),
      totalStudyTime = max(0, stats.totalStudyTime - seconds),
      totalXp = max(0, stats.totalXp - xp),
      dailyReviews = if (left > 0) stats.dailyReviews + (dayKey to left) else stats.dailyReviews - dayKey,
    )
  }
}

/** Last seven days against the seven before. */
data class WeekRecap(
  val thisWeek: Int, val lastWeek: Int, val activeDays: Int, val bestCount: Int,
  val bestDay: LocalDate?, val perDay: List<Pair<LocalDate, Int>>,
) {
  val deltaPercent: Int? get() = if (lastWeek > 0) Srs.jsRound((thisWeek - lastWeek).toDouble() / lastWeek * 100).toInt() else null

  companion object {
    fun compute(reviews: Map<String, Int>, today: LocalDate = DayKey.today()): WeekRecap {
      val days = (0..13).map { today.minusDays(it.toLong()) }.map { it to (reviews[DayKey.of(it)] ?: 0) }
      val week = days.take(7)
      val best = week.filter { it.second > 0 }.maxByOrNull { it.second } // a tie keeps the most recent day
      return WeekRecap(week.sumOf { it.second }, days.drop(7).sumOf { it.second }, week.count { it.second > 0 },
        best?.second ?: 0, best?.first, week.reversed())
    }
  }
}

/** Exam pacing of a deck. */
data class ExamPlan(val daysLeft: Int, val remainingCards: Int, val cardsPerDay: Int) {
  val onTrack: Boolean get() = remainingCards == 0

  companion object {
    fun make(examDate: String?, total: Int, learned: Int, now: Instant = Instant.now()): ExamPlan? {
      val days = DayKey.daysBetween(DayKey.of(now), examDate ?: return null) ?: return null
      val remaining = max(0, total - learned)
      return ExamPlan(days, remaining, if (days > 0) ceil(remaining.toDouble() / days).toInt() else remaining)
    }
  }
}
