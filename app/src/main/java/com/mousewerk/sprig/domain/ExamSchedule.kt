package com.mousewerk.sprig.domain

import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import kotlin.math.max
import kotlin.math.min

/**
 * A plan up to an exam: which decks and which pages, on which weekdays.
 * Every day the pages left are spread over the study days that remain, so
 * nothing is ever "late". The iOS app's docs/PLAN_FORMAT.md has the rules.
 */
@Serializable
data class ExamSchedule(
  val id: String, val name: String, /** A local day key. */ val date: String, /** 1 = Monday to 7 = Sunday. */ val weekdays: List<Int> = emptyList(),
  val decks: List<String> = emptyList(), val readings: List<Reading> = emptyList(), val createdAt: @Contextual Instant,
) {
  /**
   * Pages of a document, counted from 1, both ends included. [read] is the last
   * one read, `from - 1` when nothing is; [start] is what it was when [day] began.
   */
  @Serializable
  data class Reading(val doc: String, val from: Int, val to: Int, val read: Int, val day: String, val start: Int) {
    companion object {
      fun of(doc: String, from: Int, to: Int, read: Int = from - 1, day: String = ""): Reading { val r = min(to, max(from - 1, read)); return Reading(doc, from, to, r, day, r) }

      /** From typed numbers, kept within the document. Unchanged, [old] goes on as it is, with what was read today. */
      fun typed(doc: String, from: String, to: String, read: String, pages: Int, old: Reading?, today: String): Reading {
        val last = max(1, pages); val a = min(last, max(1, from.toIntOrNull() ?: 1)); val b = min(last, max(a, to.toIntOrNull() ?: last))
        val r = of(doc, a, b, read.toIntOrNull() ?: 0, today)
        return if (old != null && old.from == r.from && old.to == r.to && old.read == r.read) old else r
      }
    }
  }

  fun daysLeft(today: String): Int? = DayKey.daysBetween(today, date)

  /**
   * Chosen weekdays from today on, without the days kept for reviews; without
   * any left, those up to the exam; without those either, today.
   */
  fun studyDays(today: String): List<String> {
    val left = daysLeft(today) ?: return emptyList()
    val start = DayKey.parse(today)
    if (left <= 0 || start == null) return emptyList()
    val all = (0 until min(left, 730)).map { start.plusDays(it.toLong()) }
    fun chosen(days: List<LocalDate>) = days.filter { it.dayOfWeek.value in weekdays }.map { DayKey.of(it) }
    return chosen(all.dropLast(REVIEW_DAYS)).ifEmpty { chosen(all) }.ifEmpty { listOf(today) }
  }

  /** Pages for today and how many of them are read, the page to go on with (from 1), and the pages left altogether. */
  data class Portion(val doc: String, val pages: Int, val done: Int, val next: Int, val left: Int)

  /** What to read today: each document's share of what was left when the day began. */
  fun portions(today: String): List<Portion> {
    val days = studyDays(today)
    return readings.map { r ->
      val start = if (r.day == today) r.start else r.read
      val share = if (days.firstOrNull() == today) (max(0, r.to - start) + days.size - 1) / days.size else 0
      Portion(r.doc, share, min(share, max(0, r.read - start)), min(r.to, r.read + 1), max(0, r.to - r.read))
    }
  }

  /** The plan after [page] (from 1) was read, or null when that changes nothing. */
  fun note(page: Int, doc: String, today: String): ExamSchedule? {
    val r = readings.firstOrNull { it.doc == doc } ?: return null
    val p = min(page, r.to)
    if (p <= r.read || p - r.read > STRIDE) return null
    val new = r.copy(read = p, day = today, start = if (r.day == today) r.start else r.read)
    return copy(readings = readings.map { if (it === r) new else it })
  }

  private val pagesRead get() = readings.sumOf { it.read - it.from + 1 }

  companion object {
    /** The days before the exam that belong to reviews. */
    const val REVIEW_DAYS = 3
    /** Pages further on than this were jumped to, not read. */
    const val STRIDE = 10
    /** Of two versions of a plan the one that has read more; the first if neither has. */
    fun further(a: ExamSchedule, b: ExamSchedule) = if (b.pagesRead > a.pagesRead) b else a
  }
}
