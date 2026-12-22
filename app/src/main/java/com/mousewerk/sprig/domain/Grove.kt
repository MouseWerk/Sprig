package com.mousewerk.sprig.domain

import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The Grove: every deck is a plant that grows as its cards mature. Plants make
 * dew while you're away; dew buys sunshine (2x XP) and streak freezes.
 */
object Grove {
  enum class Stage(val labelKey: String, val dewRate: Double, val growth: Float) {
    SEED("groveStageSeed", 0.0, 0f),
    SPROUT("groveStageSprout", 2.0, 0.24f),
    SAPLING("groveStageSapling", 4.0, 0.46f),
    YOUNG_TREE("groveStageYoungTree", 7.0, 0.68f),
    FLOURISHING("groveStageFlourishing", 10.0, 0.8f),
    BLOSSOMING("groveStageBlossoming", 12.0, 1f),
  }

  enum class Species(val nameKey: String) {
    ROUND("speciesRound"), PINE("speciesPine"), BIRCH("speciesBirch"), BUSH("speciesBush"), CACTUS("speciesCactus"), FLOWER("speciesFlower"),
    // Rare kinds, only grown from a harvested seed
    SAKURA("speciesSakura"), MAPLE("speciesMaple"), BONSAI("speciesBonsai");

    val isRare get() = ordinal >= 6
    companion object {
      val common = entries.filter { !it.isRare }
      val rare = entries.filter { it.isRare }
    }
  }

  /** A stable pick from the deck's id (the same on every device). */
  fun species(id: String): Species {
    var sum = 0L
    id.codePoints().forEach { sum = (sum * 31 + it) and 0x7fffffff }
    return Species.common[(sum % Species.common.size).toInt()]
  }

  enum class Planter(val price: Int, val nameKey: String) {
    TERRACOTTA(250, "planterTerracotta"), ROUND(300, "planterRound"), SQUARE(350, "planterSquare"), RIBBED(400, "planterRibbed"),
    BASKET(500, "planterBasket"), CRATE(600, "planterCrate"), BOWL(750, "planterBowl"), URN(1000, "planterUrn"),
  }

  enum class Decoration(val id: String, val price: Int, val nameKey: String) {
    STONES("stones", 300, "decorationStones"), PATHWAY("pathway", 500, "decorationPathway"), HEDGE("hedge", 600, "decorationHedge"),
    LANTERNS("lanterns", 800, "decorationLanterns"), TRELLIS("trellis", 900, "decorationTrellis"), FENCE("fence", 1200, "decorationFence"),
  }

  const val MATURE_INTERVAL = 21.0
  const val MAX_IDLE_HOURS = 12.0
  const val DAILY_REVIEW_DEW_CAP = 100
  const val SUNSHINE_PRICE = 400
  val SUNSHINE_DURATION: Duration = Duration.ofMinutes(30)
  const val FREEZE_PRICE = 1500
  val HARVEST_COOLDOWN: Duration = Duration.ofDays(30)

  fun stage(maturity: Double, reviewed: Int): Stage = when {
    reviewed == 0 -> Stage.SEED
    maturity >= 1 -> Stage.BLOSSOMING
    maturity >= 0.9 -> Stage.FLOURISHING
    maturity >= 0.6 -> Stage.YOUNG_TREE
    maturity >= 0.25 -> Stage.SAPLING
    else -> Stage.SPROUT
  }

  fun streakMultiplier(streak: Int): Double = if (streak >= 30) 1.5 else if (streak >= 7) 1.25 else 1.0

  fun pendingDew(rate: Double, lastCollected: Instant, now: Instant = nowMs()): Int {
    val hours = min(max(0.0, Duration.between(lastCollected, now).toMillis() / 3_600_000.0), MAX_IDLE_HOURS)
    return floor(hours * rate).toInt()
  }

  /** The garden's level from how far every plant has grown, plus harvests. */
  fun level(plants: List<Plant>, seeds: Int): Pair<Int, Float> {
    val score = plants.sumOf { it.stage.ordinal } + seeds * 3
    return 1 + score / 6 to (score % 6) / 6f
  }

  /** The maturity a plant needs for a stage. */
  fun threshold(stage: Stage): Double = when (stage) {
    Stage.SEED, Stage.SPROUT -> 0.0
    Stage.SAPLING -> 0.25
    Stage.YOUNG_TREE -> 0.6
    Stage.FLOURISHING -> 0.9
    Stage.BLOSSOMING -> 1.0
  }

  fun nextStage(after: Stage): Pair<Stage, Double>? = Stage.entries.getOrNull(after.ordinal + 1)?.let { it to threshold(it) }

  /** How far a plant is through its current stage, 0..1. */
  fun stageProgress(maturity: Double, stage: Stage): Double {
    if (stage == Stage.SEED) return 0.0
    val next = nextStage(stage) ?: return 1.0
    val from = threshold(stage)
    val span = next.second - from
    return if (span <= 0) 1.0 else ((maturity - from) / span).coerceIn(0.0, 1.0)
  }

  enum class Season(val rise: Double, val set: Double) {
    SPRING(6.5, 19.5), SUMMER(5.5, 21.0), AUTUMN(7.0, 18.5), WINTER(8.0, 16.5);
    companion object {
      fun of(month: Int) = when (month) { in 3..5 -> SPRING; in 6..8 -> SUMMER; in 9..11 -> AUTUMN; else -> WINTER }
    }
  }

  enum class DayPhase { DAWN, DAY, DUSK, NIGHT }
}

/** The season and time of day the garden is drawn in. */
data class GardenMoment(val season: Grove.Season, val phase: Grove.DayPhase, val arc: Double) {
  val isDark get() = phase == Grove.DayPhase.NIGHT

  companion object {
    fun of(month: Int, hour: Double): GardenMoment {
      val season = Grove.Season.of(month)
      val twilight = 0.75
      val start = season.rise - twilight
      val end = season.set + twilight
      if (hour >= start && hour < end) {
        val phase = if (hour < season.rise + twilight) Grove.DayPhase.DAWN else if (hour >= season.set - twilight) Grove.DayPhase.DUSK else Grove.DayPhase.DAY
        return GardenMoment(season, phase, (hour - start) / (end - start))
      }
      val since = if (hour >= end) hour - end else hour + 24 - end
      return GardenMoment(season, Grove.DayPhase.NIGHT, (since / (24 - (end - start))).coerceIn(0.0, 1.0))
    }

    fun now(at: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): GardenMoment {
      val t = at.atZone(zone)
      return of(t.monthValue, t.hour + t.minute / 60.0)
    }
  }
}

/** One deck seen as a plant. */
data class Plant(val deckId: String, val deckName: String, val total: Int, val reviewed: Int, val mature: Int, val dueCount: Int) {
  val maturity: Double get() = if (total == 0) 0.0 else mature.toDouble() / total
  val stage: Grove.Stage get() = Grove.stage(maturity, reviewed)
  /** Too many overdue cards: the plant rests and makes no dew. */
  val resting: Boolean get() = dueCount >= 10 && dueCount.toDouble() / max(1, reviewed) >= 0.5
}

/** What the Grove keeps between launches (stored as JSON in the shape both apps share). */
@Serializable
data class GroveEconomy(
  val dew: Int = 0,
  val lastCollectedAt: @Contextual Instant = nowMs(),
  /** The day dew was last actually collected (for the daily quest). */
  val collectedDay: String = "",
  val burstDate: String = "",
  val burstDewToday: Int = 0,
  val boostUntil: @Contextual Instant = DISTANT_PAST,
  val seeds: Int = 0,
  val harvests: Map<String, @Contextual Instant> = emptyMap(),
  val lastStages: Map<String, Int> = emptyMap(),
  val questDay: String = "",
  val questsClaimed: List<String> = emptyList(),
  val planters: Map<String, Int> = emptyMap(),
  val ownedPlanters: Map<String, List<Int>> = emptyMap(),
  val speciesOverrides: Map<String, Int> = emptyMap(),
  val ownedDecorations: List<String> = emptyList(),
  val shownDecorations: List<String> = emptyList(),
) {
  fun boostActive(now: Instant = Instant.now()) = now < boostUntil

  /** Without anything that belongs to a deleted deck's plant. */
  fun withoutPlant(id: String) = copy(harvests = harvests - id, lastStages = lastStages - id, planters = planters - id,
    ownedPlanters = ownedPlanters - id, speciesOverrides = speciesOverrides - id)
}

/** A daily goal in the Grove that pays dew when claimed. */
data class GroveQuest(val id: String, val title: String, val progress: Int, val goal: Int, val reward: Int, val claimed: Boolean) {
  val done get() = progress >= goal
}
