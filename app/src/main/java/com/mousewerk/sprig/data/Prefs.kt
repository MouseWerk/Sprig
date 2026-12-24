package com.mousewerk.sprig.data

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.Serializable
import com.mousewerk.sprig.domain.PracticeExam
import com.mousewerk.sprig.domain.StudyPlan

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

  val plan get() = StudyPlan.of(string(PLAN))

  @Serializable private data class NewToday(val day: String = "", val decks: Map<String, Int> = emptyMap())
  private fun newToday(): NewToday = runCatching { SprigJson.standard.decodeFromString(NewToday.serializer(), string(NEW_TODAY)) }.getOrDefault(NewToday())
  /** How many cards of a deck got their first schedule on this day. */
  fun newOn(day: String, deck: String): Int = newToday().let { if (it.day == day) it.decks[deck] ?: 0 else 0 }
  fun countNew(day: String, deck: String, change: Int) {
    val now = newToday().let { if (it.day == day) it else if (change > 0) NewToday(day) else return }
    val n = (now.decks[deck] ?: 0) + change
    set(NEW_TODAY, SprigJson.standard.encodeToString(NewToday.serializer(), now.copy(decks = if (n > 0) now.decks + (deck to n) else now.decks - deck)))
  }

  private fun allMisses(): Map<String, Int> = runCatching { SprigJson.standard.decodeFromString(missType, string(MISSES)) }.getOrDefault(emptyMap())
  /** How often a card was missed since it last went well. */
  fun misses(uid: String): Int = allMisses()[uid] ?: 0
  fun setMisses(uids: Collection<String>, n: Int) {
    val all = allMisses()
    if (uids.all { (all[it] ?: 0) == n }) return
    set(MISSES, SprigJson.standard.encodeToString(missType, if (n > 0) all + uids.associateWith { n } else all - uids.toSet()))
  }

  private fun texts(key: String): Map<String, String> = runCatching { SprigJson.standard.decodeFromString(textType, string(key)) }.getOrDefault(emptyMap())
  /** The voice chosen for a language ("de"), by the system's name. */
  fun voice(language: String): String? = texts(VOICES)[language]
  fun setVoice(language: String, id: String?) = set(VOICES, SprigJson.standard.encodeToString(textType, if (id == null) texts(VOICES) - language else texts(VOICES) + (language to id)))

  @Serializable private data class Languages(val q: String? = null, val a: String? = null)
  private fun allLanguages(): Map<String, Languages> = runCatching { SprigJson.standard.decodeFromString(languageType, string(DECK_LANGUAGES)) }.getOrDefault(emptyMap())
  /** The languages set by hand for a deck's questions and answers; null is automatic. */
  fun deckLanguages(deck: String): Pair<String?, String?> = allLanguages()[deck].let { it?.q to it?.a }
  fun setDeckLanguages(deck: String, q: String?, a: String?) =
    set(DECK_LANGUAGES, SprigJson.standard.encodeToString(languageType, if (q == null && a == null) allLanguages() - deck else allLanguages() + (deck to Languages(q, a))))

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
    /** Card sounds play by themselves. */
    const val PLAY_SOUNDS = "pref.playSounds"
    /** New cards a day and deck, 0 without a limit; how many it were today. */
    const val NEW_PER_DAY = "pref.newPerDay"
    const val NEW_TODAY = "pref.newToday"
    /** [StudyPlan]. */
    const val PLAN = "pref.plan"
    const val MISSES = "pref.misses"
    /** Reading cards aloud: speed, each side by itself, the voice per language (this device only), a deck's languages. */
    const val SPEECH_RATE = "pref.speechRate"
    const val AUTO_SPEAK = "pref.autoSpeak"
    const val VOICES = "pref.voices"
    const val DECK_LANGUAGES = "pref.deckLanguages"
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
      PLAY_SOUNDS to "true", NEW_PER_DAY to "20", PLAN to "adaptive", SPEECH_RATE to "1", AUTO_SPEAK to "false",
    )

    /** What a backup carries; the same list as on iOS, so nothing is lost on the way through this device. */
    val backupKeys = listOf(THEME, CARD_TEXT_SIZE, DAILY_GOAL, FOCUS_MINUTES, SESSION_LENGTH, HAPTICS, REMINDER_ON, REMINDER_HOUR, ONBOARDED,
      LIBRARY_SORT, "pref.readerScroll", "pref.readerSpread", "pref.readerCover", READER_APPEARANCE, "pref.readerHighlight",
      "pref.readerCardSource", "pref.readerChapterProgress", "pref.readerSpeechRate", "pref.readerFullScreen", LANGUAGE, HOME_ORDER, HOME_HIDDEN,
      FOCUS_PLANT, AUDIO_RATE, DECK_SORT, ROUND_SIZE, REPEAT_MISSED, LISTEN_PAUSE, PLAY_SOUNDS, NEW_PER_DAY, PLAN, SPEECH_RATE, AUTO_SPEAK, DECK_LANGUAGES)

    private val examType = MapSerializer(String.serializer(), ListSerializer(PracticeExam.Result.serializer()))
    private val missType = MapSerializer(String.serializer(), Int.serializer())
    private val textType = MapSerializer(String.serializer(), String.serializer())
    private val languageType = MapSerializer(String.serializer(), Languages.serializer())
    private val timeType = MapSerializer(String.serializer(), Double.serializer())
  }
}
