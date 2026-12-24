package com.mousewerk.sprig.data

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import com.mousewerk.sprig.domain.PracticeExam

/** Settings under the names the iOS app uses, so backups carry them over. Reading one makes a screen follow it. */
class Prefs(private val backend: Backend) {
  interface Backend {
    fun load(): Map<String, String>
    fun save(key: String, value: String?)
    fun clear()
  }

  /** Keeps nothing (tests). */
  class Memory : Backend {
    override fun load() = emptyMap<String, String>()
    override fun save(key: String, value: String?) {}
    override fun clear() {}
  }

  private val values = mutableStateMapOf<String, String>().apply { putAll(backend.load()) }

  /** What was really chosen, without defaults. */
  fun chosen(key: String): String? = values[key]
  fun string(key: String): String = values[key] ?: defaults[key] ?: ""
  fun int(key: String): Int = values[key]?.let { it.toDoubleOrNull()?.toInt() } ?: defaults[key]?.toIntOrNull() ?: 0
  fun float(key: String): Float = values[key]?.toFloatOrNull() ?: defaults[key]?.toFloatOrNull() ?: 0f
  fun bool(key: String): Boolean = when (values[key] ?: defaults[key]) { "true", "1" -> true; else -> false }
  fun set(key: String, value: Any?) {
    val text = value?.toString()
    if (text == null) values.remove(key) else values[key] = text
    backend.save(key, text)
  }
  fun clear() { values.clear(); backend.clear() }

  val dailyGoal get() = int(DAILY_GOAL).takeIf { it > 0 } ?: 20

  fun examResults(deck: String): List<PracticeExam.Result> = allExams()[deck].orEmpty()
  private fun allExams(): Map<String, List<PracticeExam.Result>> =
    runCatching { SprigJson.standard.decodeFromString(examType, string(EXAM_RESULTS)) }.getOrDefault(emptyMap())
  /** Keeps the last ten results of a deck, newest last. */
  fun addExam(deck: String, result: PracticeExam.Result) {
    val all = allExams()
    set(EXAM_RESULTS, SprigJson.standard.encodeToString(examType, all + (deck to (all[deck].orEmpty() + result).takeLast(PracticeExam.KEPT_RESULTS))))
  }

  private fun allTimes(): Map<String, Double> = runCatching { SprigJson.standard.decodeFromString(timeType, string(MATCH_BEST)) }.getOrDefault(emptyMap())
  fun matchBest(deck: String): Double? = allTimes()[deck]
  /** Keeps the time if it beats the old one; returns whether it did. */
  fun saveMatch(deck: String, seconds: Double): Boolean {
    val old = matchBest(deck)
    if (old != null && old <= seconds) return false
    set(MATCH_BEST, SprigJson.standard.encodeToString(timeType, allTimes() + (deck to seconds)))
    return true
  }

  companion object {
    const val THEME = "pref.theme"
    const val CARD_TEXT_SIZE = "pref.cardTextSize"
    const val DAILY_GOAL = "pref.dailyGoal"
    const val FOCUS_MINUTES = "pref.focusMinutes"
    const val SESSION_LENGTH = "pref.sessionLength"
    const val ROUND_SIZE = "pref.roundSize"
    const val REPEAT_MISSED = "pref.repeatMissed"
    const val LISTEN_PAUSE = "pref.listenPause"
    const val HAPTICS = "pref.haptics"
    const val REMINDER_ON = "pref.reminderOn"
    const val REMINDER_HOUR = "pref.reminderHour"
    const val ONBOARDED = "pref.onboarded"
    const val NEWS_SEEN = "pref.newsSeen"
    const val FOCUS_PLANT = "pref.focusPlant"
    const val AUDIO_RATE = "pref.audioRate"
    const val LANGUAGE = "pref.language"
    const val HOME_ORDER = "pref.homeOrder"
    const val HOME_HIDDEN = "pref.homeHidden"
    const val DECK_SORT = "pref.deckSort"
    const val LIBRARY_SORT = "pref.librarySort"
    const val SWIPE_HINT = "pref.swipeTutorialSeen"
    const val EXAM_RESULTS = "pref.examResults"
    const val MATCH_BEST = "pref.matchBest"
    const val READER_APPEARANCE = "pref.readerAppearance"
    /** Look for a new version once a day; when that was; which one was announced. */
    const val UPDATE_AUTO = "pref.updateAuto"
    const val UPDATE_CHECKED = "pref.updateChecked"
    const val UPDATE_TOLD = "pref.updateTold"
    /** Automatic backup: the folder (none = off), its name to show, when the last one was written, whether the last try failed, this device's name there, a file still being written. */
    const val AUTO_BACKUP_FOLDER = "pref.autoBackupFolder"
    const val AUTO_BACKUP_NAME = "pref.autoBackupName"
    const val AUTO_BACKUP_LAST = "pref.autoBackupLast"
    const val AUTO_BACKUP_FAILED = "pref.autoBackupFailed"
    const val AUTO_BACKUP_DEVICE = "pref.autoBackupDevice"
    const val AUTO_BACKUP_OPEN = "pref.autoBackupOpen"

    val defaults = mapOf(
      THEME to "system", CARD_TEXT_SIZE to "medium", DAILY_GOAL to "20", FOCUS_MINUTES to "25", SESSION_LENGTH to "20", ROUND_SIZE to "50",
      REPEAT_MISSED to "true", LISTEN_PAUSE to "4", HAPTICS to "true", REMINDER_ON to "true", REMINDER_HOUR to "19", FOCUS_PLANT to "true",
      AUDIO_RATE to "1", LANGUAGE to "system", DECK_SORT to "newest", LIBRARY_SORT to "newest", READER_APPEARANCE to "original", UPDATE_AUTO to "true",
    )

    /** What a backup carries; the same list as on iOS, so nothing is lost on the way through this device. */
    val backupKeys = listOf(THEME, CARD_TEXT_SIZE, DAILY_GOAL, FOCUS_MINUTES, SESSION_LENGTH, HAPTICS, REMINDER_ON, REMINDER_HOUR, ONBOARDED,
      LIBRARY_SORT, "pref.readerScroll", "pref.readerSpread", "pref.readerCover", READER_APPEARANCE, "pref.readerHighlight",
      "pref.readerCardSource", "pref.readerChapterProgress", "pref.readerSpeechRate", "pref.readerFullScreen", LANGUAGE, HOME_ORDER, HOME_HIDDEN,
      FOCUS_PLANT, AUDIO_RATE, DECK_SORT, ROUND_SIZE, REPEAT_MISSED, LISTEN_PAUSE)

    private val examType = MapSerializer(String.serializer(), ListSerializer(PracticeExam.Result.serializer()))
    private val timeType = MapSerializer(String.serializer(), Double.serializer())
  }
}
