package com.mousewerk.sprig.domain

import kotlin.math.min

/** A badge, earned when its counter reaches the threshold. */
class Achievement(val id: String, private val key: String, val symbol: String, val metric: Metric, val threshold: Int) {
  enum class Metric {
    CARDS, STREAK, TIME, FOCUS, QUIZ, LEVEL, XP, BEST_DAY, ACTIVE_DAYS, PERFECT, EARLY, LATE,
    QUESTS, HARVESTS, SUNSHINE, FREEZES, DECKS, CARDS_ADDED, HIGHLIGHTS, READ_ALOUDS, TYPED
  }

  val titleKey get() = key + "Title"
  val descriptionKey get() = key + "Desc"

  fun value(s: UserStats): Int = when (metric) {
    Metric.CARDS -> s.totalCardsReviewed
    Metric.STREAK -> maxOf(s.longestStreak, s.currentStreak)
    Metric.TIME -> s.totalStudyTime
    Metric.FOCUS -> s.focusSessions
    Metric.QUIZ -> s.quizzesCompleted
    Metric.LEVEL -> Levels.level(s.totalXp)
    Metric.XP -> s.totalXp
    Metric.BEST_DAY -> s.bestDay
    Metric.ACTIVE_DAYS -> s.activeDays
    Metric.PERFECT -> s.perfectSessions
    Metric.EARLY -> s.earlySessions
    Metric.LATE -> s.lateSessions
    Metric.QUESTS -> s.questsClaimed
    Metric.HARVESTS -> s.harvests
    Metric.SUNSHINE -> s.sunshineBought
    Metric.FREEZES -> s.freezesUsed
    Metric.DECKS -> s.decksCreated
    Metric.CARDS_ADDED -> s.cardsAdded
    Metric.HIGHLIGHTS -> s.highlights
    Metric.READ_ALOUDS -> s.readAlouds
    Metric.TYPED -> s.typedCorrect
  }

  fun isUnlocked(s: UserStats) = value(s) >= threshold
  fun progress(s: UserStats): Float = min(1f, value(s).toFloat() / threshold)

  /** "1h", "2.5h" or "40m" for time goals, "12 / 100" otherwise. */
  fun progressText(s: UserStats): String {
    val v = min(value(s), threshold)
    if (metric != Metric.TIME) return "${number(v)} / ${number(threshold)}"
    fun fmt(secs: Int): String {
      val h = secs / 3600.0
      return if (h >= 1) (if (h == Math.floor(h)) "${number(h.toInt())}h" else "%.1fh".format(Strings.locale, h)) else "${secs / 60}m"
    }
    return "${fmt(v)} / ${fmt(threshold)}"
  }

  companion object {
    val byId: Map<String, Achievement> by lazy { all.associateBy { it.id } }

    val all: List<Achievement> = listOf(
      Achievement("first_steps", "achvFirstSteps", "figure.walk", Metric.CARDS, 1),
      Achievement("warming_up", "achvWarmingUp", "sparkles", Metric.CARDS, 10),
      Achievement("century", "achvCentury", "rosette", Metric.CARDS, 100),
      Achievement("scholar", "achvScholar", "graduationcap", Metric.CARDS, 500),
      Achievement("millennial_mind", "achvMillennialMind", "brain.head.profile", Metric.CARDS, 1000),
      Achievement("grandmaster", "achvGrandmaster", "crown", Metric.CARDS, 5000),
      Achievement("consistent", "achvConsistent", "flame", Metric.STREAK, 3),
      Achievement("week_warrior", "achvWeekWarrior", "calendar.badge.checkmark", Metric.STREAK, 7),
      Achievement("fortnight", "achvFortnight", "calendar", Metric.STREAK, 14),
      Achievement("monthly_master", "achvMonthlyMaster", "trophy", Metric.STREAK, 30),
      Achievement("unstoppable", "achvUnstoppable", "bolt", Metric.STREAK, 100),
      Achievement("focused", "achvFocused", "clock", Metric.TIME, 3600),
      Achievement("dedicated", "achvDedicated", "hourglass", Metric.TIME, 36000),
      Achievement("marathoner", "achvMarathoner", "timer", Metric.TIME, 180000),
      Achievement("first_sprout", "achvFirstSprout", "leaf", Metric.FOCUS, 1),
      Achievement("green_thumb", "achvGreenThumb", "leaf.fill", Metric.FOCUS, 10),
      Achievement("forest_keeper", "achvForestKeeper", "tree", Metric.FOCUS, 50),
      Achievement("quiz_rookie", "achvQuizRookie", "questionmark.circle", Metric.QUIZ, 1),
      Achievement("quiz_whiz", "achvQuizWhiz", "lightbulb", Metric.QUIZ, 10),
      Achievement("quiz_master", "achvQuizMaster", "checkmark.seal", Metric.QUIZ, 50),
      Achievement("level_5", "achvLevel5", "star", Metric.LEVEL, 5),
      Achievement("level_10", "achvLevel10", "sparkles", Metric.LEVEL, 10),
      Achievement("level_25", "achvLevel25", "sun.max", Metric.LEVEL, 25),
      Achievement("cards_25", "achvCards_25", "square.stack", Metric.CARDS, 25),
      Achievement("cards_50", "achvCards_50", "square.stack.fill", Metric.CARDS, 50),
      Achievement("cards_250", "achvCards_250", "rectangle.stack", Metric.CARDS, 250),
      Achievement("cards_750", "achvCards_750", "books.vertical", Metric.CARDS, 750),
      Achievement("cards_2000", "achvCards_2000", "books.vertical.fill", Metric.CARDS, 2000),
      Achievement("cards_2500", "achvCards_2500", "text.book.closed", Metric.CARDS, 2500),
      Achievement("cards_3000", "achvCards_3000", "book", Metric.CARDS, 3000),
      Achievement("cards_4000", "achvCards_4000", "book.fill", Metric.CARDS, 4000),
      Achievement("cards_7500", "achvCards_7500", "character.book.closed", Metric.CARDS, 7500),
      Achievement("cards_10000", "achvCards_10000", "brain", Metric.CARDS, 10000),
      Achievement("cards_15000", "achvCards_15000", "brain.fill", Metric.CARDS, 15000),
      Achievement("cards_20000", "achvCards_20000", "atom", Metric.CARDS, 20000),
      Achievement("cards_25000", "achvCards_25000", "globe.europe.africa", Metric.CARDS, 25000),
      Achievement("cards_50000", "achvCards_50000", "infinity", Metric.CARDS, 50000),
      Achievement("streak_5", "achvStreak_5", "flame", Metric.STREAK, 5),
      Achievement("streak_10", "achvStreak_10", "flame.fill", Metric.STREAK, 10),
      Achievement("streak_21", "achvStreak_21", "calendar", Metric.STREAK, 21),
      Achievement("streak_45", "achvStreak_45", "calendar.badge.clock", Metric.STREAK, 45),
      Achievement("streak_60", "achvStreak_60", "sun.max", Metric.STREAK, 60),
      Achievement("streak_75", "achvStreak_75", "sun.max.fill", Metric.STREAK, 75),
      Achievement("streak_150", "achvStreak_150", "moon.stars", Metric.STREAK, 150),
      Achievement("streak_200", "achvStreak_200", "sparkle", Metric.STREAK, 200),
      Achievement("streak_250", "achvStreak_250", "star.circle", Metric.STREAK, 250),
      Achievement("streak_365", "achvStreak_365", "calendar.circle", Metric.STREAK, 365),
      Achievement("streak_500", "achvStreak_500", "laurel.leading", Metric.STREAK, 500),
      Achievement("streak_730", "achvStreak_730", "crown.fill", Metric.STREAK, 730),
      Achievement("streak_1000", "achvStreak_1000", "mountain.2", Metric.STREAK, 1000),
      Achievement("time_900", "achvTime_900", "clock", Metric.TIME, 900),
      Achievement("time_1800", "achvTime_1800", "clock.fill", Metric.TIME, 1800),
      Achievement("time_7200", "achvTime_7200", "stopwatch", Metric.TIME, 7200),
      Achievement("time_18000", "achvTime_18000", "hourglass.bottomhalf.filled", Metric.TIME, 18000),
      Achievement("time_90000", "achvTime_90000", "hourglass.tophalf.filled", Metric.TIME, 90000),
      Achievement("time_360000", "achvTime_360000", "timer.circle", Metric.TIME, 360000),
      Achievement("time_900000", "achvTime_900000", "clock.badge.checkmark", Metric.TIME, 900000),
      Achievement("time_1800000", "achvTime_1800000", "sun.horizon", Metric.TIME, 1800000),
      Achievement("focus_3", "achvFocus_3", "leaf", Metric.FOCUS, 3),
      Achievement("focus_5", "achvFocus_5", "leaf.circle", Metric.FOCUS, 5),
      Achievement("focus_25", "achvFocus_25", "tree", Metric.FOCUS, 25),
      Achievement("focus_75", "achvFocus_75", "tree.fill", Metric.FOCUS, 75),
      Achievement("focus_100", "achvFocus_100", "tree.circle", Metric.FOCUS, 100),
      Achievement("focus_150", "achvFocus_150", "camera.macro", Metric.FOCUS, 150),
      Achievement("focus_250", "achvFocus_250", "laurel.trailing", Metric.FOCUS, 250),
      Achievement("focus_500", "achvFocus_500", "mountain.2.fill", Metric.FOCUS, 500),
      Achievement("quiz_3", "achvQuiz_3", "questionmark.bubble", Metric.QUIZ, 3),
      Achievement("quiz_5", "achvQuiz_5", "checklist", Metric.QUIZ, 5),
      Achievement("quiz_25", "achvQuiz_25", "list.bullet.clipboard", Metric.QUIZ, 25),
      Achievement("quiz_75", "achvQuiz_75", "lightbulb.max", Metric.QUIZ, 75),
      Achievement("quiz_100", "achvQuiz_100", "target", Metric.QUIZ, 100),
      Achievement("quiz_200", "achvQuiz_200", "medal", Metric.QUIZ, 200),
      Achievement("level_2", "achvLevel_2", "star", Metric.LEVEL, 2),
      Achievement("level_3", "achvLevel_3", "star.fill", Metric.LEVEL, 3),
      Achievement("level_15", "achvLevel_15", "star.leadinghalf.filled", Metric.LEVEL, 15),
      Achievement("level_20", "achvLevel_20", "star.square", Metric.LEVEL, 20),
      Achievement("level_30", "achvLevel_30", "star.circle.fill", Metric.LEVEL, 30),
      Achievement("level_40", "achvLevel_40", "sparkles", Metric.LEVEL, 40),
      Achievement("level_50", "achvLevel_50", "rays", Metric.LEVEL, 50),
      Achievement("level_75", "achvLevel_75", "sun.max.trianglebadge.exclamationmark", Metric.LEVEL, 75),
      Achievement("level_100", "achvLevel_100", "crown", Metric.LEVEL, 100),
      Achievement("xp_100", "achvXp_100", "bolt", Metric.XP, 100),
      Achievement("xp_500", "achvXp_500", "bolt.fill", Metric.XP, 500),
      Achievement("xp_1000", "achvXp_1000", "bolt.circle", Metric.XP, 1000),
      Achievement("xp_2500", "achvXp_2500", "bolt.circle.fill", Metric.XP, 2500),
      Achievement("xp_5000", "achvXp_5000", "bolt.horizontal", Metric.XP, 5000),
      Achievement("xp_10000", "achvXp_10000", "bolt.horizontal.fill", Metric.XP, 10000),
      Achievement("xp_25000", "achvXp_25000", "bolt.shield", Metric.XP, 25000),
      Achievement("xp_50000", "achvXp_50000", "bolt.shield.fill", Metric.XP, 50000),
      Achievement("xp_100000", "achvXp_100000", "bolt.heart", Metric.XP, 100000),
      Achievement("bestDay_20", "achvBestDay_20", "chart.bar", Metric.BEST_DAY, 20),
      Achievement("bestDay_50", "achvBestDay_50", "chart.bar.fill", Metric.BEST_DAY, 50),
      Achievement("bestDay_100", "achvBestDay_100", "chart.line.uptrend.xyaxis", Metric.BEST_DAY, 100),
      Achievement("bestDay_200", "achvBestDay_200", "flame.circle", Metric.BEST_DAY, 200),
      Achievement("bestDay_300", "achvBestDay_300", "bolt.badge.clock", Metric.BEST_DAY, 300),
      Achievement("bestDay_500", "achvBestDay_500", "figure.run", Metric.BEST_DAY, 500),
      Achievement("activeDays_10", "achvActiveDays_10", "calendar.badge.plus", Metric.ACTIVE_DAYS, 10),
      Achievement("activeDays_30", "achvActiveDays_30", "calendar.day.timeline.left", Metric.ACTIVE_DAYS, 30),
      Achievement("activeDays_60", "achvActiveDays_60", "calendar.badge.checkmark", Metric.ACTIVE_DAYS, 60),
      Achievement("activeDays_100", "achvActiveDays_100", "checkmark.circle", Metric.ACTIVE_DAYS, 100),
      Achievement("activeDays_200", "achvActiveDays_200", "checkmark.circle.fill", Metric.ACTIVE_DAYS, 200),
      Achievement("activeDays_300", "achvActiveDays_300", "checkmark.seal", Metric.ACTIVE_DAYS, 300),
      Achievement("activeDays_365", "achvActiveDays_365", "checkmark.seal.fill", Metric.ACTIVE_DAYS, 365),
      Achievement("perfect_1", "achvPerfect_1", "target", Metric.PERFECT, 1),
      Achievement("perfect_5", "achvPerfect_5", "scope", Metric.PERFECT, 5),
      Achievement("perfect_10", "achvPerfect_10", "seal", Metric.PERFECT, 10),
      Achievement("perfect_25", "achvPerfect_25", "seal.fill", Metric.PERFECT, 25),
      Achievement("perfect_50", "achvPerfect_50", "rosette", Metric.PERFECT, 50),
      Achievement("perfect_100", "achvPerfect_100", "trophy.circle", Metric.PERFECT, 100),
      Achievement("early_1", "achvEarly_1", "sunrise", Metric.EARLY, 1),
      Achievement("early_10", "achvEarly_10", "sunrise.fill", Metric.EARLY, 10),
      Achievement("early_50", "achvEarly_50", "sun.and.horizon", Metric.EARLY, 50),
      Achievement("late_1", "achvLate_1", "moon", Metric.LATE, 1),
      Achievement("late_10", "achvLate_10", "moon.fill", Metric.LATE, 10),
      Achievement("late_50", "achvLate_50", "moon.stars.fill", Metric.LATE, 50),
      Achievement("quests_1", "achvQuests_1", "flag", Metric.QUESTS, 1),
      Achievement("quests_10", "achvQuests_10", "flag.fill", Metric.QUESTS, 10),
      Achievement("quests_50", "achvQuests_50", "flag.checkered", Metric.QUESTS, 50),
      Achievement("quests_100", "achvQuests_100", "flag.2.crossed", Metric.QUESTS, 100),
      Achievement("quests_250", "achvQuests_250", "map", Metric.QUESTS, 250),
      Achievement("harvests_1", "achvHarvests_1", "leaf.arrow.triangle.circlepath", Metric.HARVESTS, 1),
      Achievement("harvests_3", "achvHarvests_3", "basket", Metric.HARVESTS, 3),
      Achievement("harvests_10", "achvHarvests_10", "basket.fill", Metric.HARVESTS, 10),
      Achievement("harvests_25", "achvHarvests_25", "gift", Metric.HARVESTS, 25),
      Achievement("sunshine_1", "achvSunshine_1", "sun.min", Metric.SUNSHINE, 1),
      Achievement("sunshine_10", "achvSunshine_10", "sun.max.circle", Metric.SUNSHINE, 10),
      Achievement("sunshine_50", "achvSunshine_50", "sun.max.circle.fill", Metric.SUNSHINE, 50),
      Achievement("freezes_1", "achvFreezes_1", "snowflake", Metric.FREEZES, 1),
      Achievement("freezes_5", "achvFreezes_5", "snowflake.circle", Metric.FREEZES, 5),
      Achievement("decks_1", "achvDecks_1", "plus.rectangle.on.rectangle", Metric.DECKS, 1),
      Achievement("decks_5", "achvDecks_5", "rectangle.stack.badge.plus", Metric.DECKS, 5),
      Achievement("decks_10", "achvDecks_10", "folder.badge.plus", Metric.DECKS, 10),
      Achievement("decks_25", "achvDecks_25", "square.grid.2x2", Metric.DECKS, 25),
      Achievement("decks_50", "achvDecks_50", "square.grid.3x3", Metric.DECKS, 50),
      Achievement("cardsAdded_10", "achvCardsAdded_10", "pencil", Metric.CARDS_ADDED, 10),
      Achievement("cardsAdded_50", "achvCardsAdded_50", "pencil.line", Metric.CARDS_ADDED, 50),
      Achievement("cardsAdded_100", "achvCardsAdded_100", "square.and.pencil", Metric.CARDS_ADDED, 100),
      Achievement("cardsAdded_500", "achvCardsAdded_500", "doc.text", Metric.CARDS_ADDED, 500),
      Achievement("cardsAdded_1000", "achvCardsAdded_1000", "doc.richtext", Metric.CARDS_ADDED, 1000),
      Achievement("highlights_1", "achvHighlights_1", "highlighter", Metric.HIGHLIGHTS, 1),
      Achievement("highlights_25", "achvHighlights_25", "pencil.tip", Metric.HIGHLIGHTS, 25),
      Achievement("highlights_100", "achvHighlights_100", "pencil.tip.crop.circle", Metric.HIGHLIGHTS, 100),
      Achievement("readAlouds_1", "achvReadAlouds_1", "speaker.wave.1", Metric.READ_ALOUDS, 1),
      Achievement("readAlouds_25", "achvReadAlouds_25", "speaker.wave.2", Metric.READ_ALOUDS, 25),
      Achievement("readAlouds_100", "achvReadAlouds_100", "speaker.wave.3", Metric.READ_ALOUDS, 100),
      Achievement("typed_10", "achvTyped_10", "keyboard", Metric.TYPED, 10),
      Achievement("typed_50", "achvTyped_50", "keyboard.fill", Metric.TYPED, 50),
      Achievement("typed_100", "achvTyped_100", "character.cursor.ibeam", Metric.TYPED, 100),
      Achievement("typed_500", "achvTyped_500", "textformat.abc", Metric.TYPED, 500),
      Achievement("typed_1000", "achvTyped_1000", "text.cursor", Metric.TYPED, 1000),
    )
  }
}
