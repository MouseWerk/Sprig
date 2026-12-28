package com.mousewerk.sprig.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.R
import com.mousewerk.sprig.domain.GardenMoment
import com.mousewerk.sprig.domain.Grove
import com.mousewerk.sprig.domain.Plant
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// The garden in flat shapes without outlines. Every drawing is a vector in
// res/drawable, made by scripts/garden_art.py of the iOS app for both apps.
// A plant stands at (60, 126) in a box of 104 x 120.

private fun oval(x: Float, y: Float, w: Float, h: Float) = Path().apply { addOval(Rect(x, y, x + w, y + h)) }
private fun circle(x: Float, y: Float, r: Float) = oval(x - r, y - r, r * 2, r * 2)
private fun rounded(x: Float, y: Float, w: Float, h: Float, r: Float) = Path().apply { addRoundRect(RoundRect(Rect(x, y, x + w, y + h), CornerRadius(r))) }
private fun List<Path>.union() = reduce { a, b -> Path.combine(PathOperation.Union, a, b) }
private fun pen(w: Float) = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun grown(stage: Grove.Stage, young: Int, full: Int, bloom: Int) = when (stage) { Grove.Stage.BLOSSOMING -> bloom; Grove.Stage.FLOURISHING -> full; else -> young }
private fun plant(stage: Grove.Stage, species: Grove.Species): Int = if (stage == Grove.Stage.SEED) R.drawable.garden_plant_seed else if (stage == Grove.Stage.SPROUT) R.drawable.garden_plant_sprout else if (stage == Grove.Stage.SAPLING) R.drawable.garden_plant_sapling else when (species) {
  Grove.Species.ROUND -> grown(stage, R.drawable.garden_plant_round_young, R.drawable.garden_plant_round_full, R.drawable.garden_plant_round_bloom)
  Grove.Species.PINE -> grown(stage, R.drawable.garden_plant_pine_young, R.drawable.garden_plant_pine_full, R.drawable.garden_plant_pine_bloom)
  Grove.Species.BIRCH -> grown(stage, R.drawable.garden_plant_birch_young, R.drawable.garden_plant_birch_full, R.drawable.garden_plant_birch_bloom)
  Grove.Species.BUSH -> grown(stage, R.drawable.garden_plant_bush_young, R.drawable.garden_plant_bush_full, R.drawable.garden_plant_bush_bloom)
  Grove.Species.CACTUS -> grown(stage, R.drawable.garden_plant_cactus_young, R.drawable.garden_plant_cactus_full, R.drawable.garden_plant_cactus_bloom)
  Grove.Species.FLOWER -> grown(stage, R.drawable.garden_plant_flower_young, R.drawable.garden_plant_flower_full, R.drawable.garden_plant_flower_bloom)
  Grove.Species.SAKURA -> grown(stage, R.drawable.garden_plant_sakura_young, R.drawable.garden_plant_sakura_full, R.drawable.garden_plant_sakura_bloom)
  Grove.Species.MAPLE -> grown(stage, R.drawable.garden_plant_maple_young, R.drawable.garden_plant_maple_full, R.drawable.garden_plant_maple_bloom)
  Grove.Species.BONSAI -> grown(stage, R.drawable.garden_plant_bonsai_young, R.drawable.garden_plant_bonsai_full, R.drawable.garden_plant_bonsai_bloom)
}
private fun pot(p: Grove.Planter) = when (p) {
  Grove.Planter.TERRACOTTA -> R.drawable.garden_pot_terracotta
  Grove.Planter.ROUND -> R.drawable.garden_pot_round
  Grove.Planter.SQUARE -> R.drawable.garden_pot_square
  Grove.Planter.RIBBED -> R.drawable.garden_pot_ribbed
  Grove.Planter.BASKET -> R.drawable.garden_pot_basket
  Grove.Planter.CRATE -> R.drawable.garden_pot_crate
  Grove.Planter.BOWL -> R.drawable.garden_pot_bowl
  Grove.Planter.URN -> R.drawable.garden_pot_urn
}
private fun decor(d: Grove.Decoration) = when (d) {
  Grove.Decoration.STONES -> R.drawable.garden_decor_stones
  Grove.Decoration.PATHWAY -> R.drawable.garden_decor_pathway
  Grove.Decoration.HEDGE -> R.drawable.garden_decor_hedge
  Grove.Decoration.LANTERNS -> R.drawable.garden_decor_lanterns
  Grove.Decoration.TRELLIS -> R.drawable.garden_decor_trellis
  Grove.Decoration.FENCE -> R.drawable.garden_decor_fence
}

private val foot = TransformOrigin(0.5f, 0.95f)
private val calm = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.15f) })
private val dry = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.6f) })

/** One plant drawn for its stage. Thirsty plants lean and pale, resting ones go grey. */
@Composable
fun PlantArt(stage: Grove.Stage, species: Grove.Species, modifier: Modifier = Modifier, potted: Boolean = false, thirsty: Boolean = false, resting: Boolean = false, phase: Float = 0f, animated: Boolean = true) {
  val small = stage <= Grove.Stage.SAPLING
  val filter = if (resting) calm else if (thirsty) dry else null
  // Thirsty plants lean: clearly while small, only a touch once they are trees
  val lean = if (thirsty && !resting) (if (small) 4f else 2f) else 0f
  Box(modifier.graphicsLayer { alpha = if (resting) 0.55f else 1f }) {
    if (!potted) Image(painterResource(R.drawable.garden_plant_ground), null, Modifier.fillMaxSize(), Alignment.BottomCenter, colorFilter = filter)
    val degrees = if (small) 3f else 1.2f
    val sway: State<Float>? = if (animated && !resting && !reduceMotion) {
      val offset = abs(phase % 1.3f)
      rememberInfiniteTransition("sway").animateFloat(-degrees, degrees, infiniteRepeatable(tween((2400 + offset * 1000).toInt(), easing = FastOutSlowInEasing), RepeatMode.Reverse, StartOffset((offset * 1000).toInt())), "sway")
    } else null
    Image(painterResource(plant(stage, species)), null, Modifier.fillMaxSize().graphicsLayer { transformOrigin = foot; rotationZ = lean + (sway?.value ?: 0f) }, Alignment.BottomCenter, colorFilter = filter)
  }
}

/** A plant, standing in its pot when it has one; it grows a little with every card that matures. */
@Composable
fun PlantInPot(plant: Plant, species: Grove.Species, planter: Grove.Planter?, modifier: Modifier = Modifier, phase: Float = 0f, animated: Boolean = true) {
  val grow = 0.9f + 0.1f * Grove.stageProgress(plant.maturity, plant.stage).toFloat()
  BoxWithConstraints(modifier, Alignment.BottomCenter) {
    // Pots are drawn a little smaller than the plants, which start at the soil
    val high = 51 * 0.85f
    val below = if (planter == null) 0f else high - 4.5f * 0.85f - 6
    val u = minOf(maxWidth / 104f, maxHeight / (120f + below))
    if (planter != null) PlanterArt(planter, Modifier.size(u * (84 * 0.85f), u * high))
    PlantArt(plant.stage, species, Modifier.padding(bottom = u * below).size(u * 104f, u * 120f).graphicsLayer { transformOrigin = foot; scaleX = grow; scaleY = grow },
      planter != null, plant.dueCount > 0, plant.resting, phase, animated)
  }
}

/** A pot, seen a little from above so the soil shows. */
@Composable
fun PlanterArt(planter: Grove.Planter, modifier: Modifier = Modifier) = Image(painterResource(pot(planter)), null, modifier)

@Composable
fun DecorationIcon(d: Grove.Decoration, modifier: Modifier = Modifier) = Image(painterResource(decor(d)), null, modifier)

/** Small deterministic random numbers, so stars stay in place between frames. */
private class Seeded(seed: Long) {
  private var s = seed * 6364136223846793005 + 1442695040888963407
  fun next(): Float { s = s * 6364136223846793005 + 1442695040888963407; return ((s ushr 11).toDouble() / (1L shl 53)).toFloat() }
}

/** The garden behind the plants: a sky for the hour, sun or moon, hills, the ground, the season, and decorations. */
@Composable
fun GardenBackdrop(modifier: Modifier = Modifier, sunshine: Boolean = false, decorations: Set<String> = emptySet(), ground: Dp = 60.dp, scale: Float = 1f, skyInset: Dp = 0.dp, ambient: Boolean = false, moment: GardenMoment = remember { GardenMoment.now() }) {
  val c = C
  val placed = Grove.Decoration.entries.filter { it.id in decorations }.associateWith { painterResource(decor(it)) }
  Box(modifier.clipToBounds()) {
    Canvas(Modifier.fillMaxSize()) {
      val s = scale * 1.dp.toPx(); val g = ground.toPx(); val inset = skyInset.toPx()
      val (top, bottom) = sky(moment, c.dark)
      drawRect(Brush.verticalGradient(listOf(top, bottom)))
      if (sunshine && !moment.isDark) { val at = celestial(s, g, inset, moment); drawCircle(Brush.radialGradient(listOf(c.streak.copy(alpha = 0.2f), c.streak.copy(alpha = 0f)), at, 80 * s), 80 * s, at) }
      sunOrMoon(s, g, inset, moment, sunshine, c)
      land(s, g, moment, c)
      decorations(placed, s, g, moment)
    }
    if (ambient && !reduceMotion) {
      val time = remember { mutableFloatStateOf(0f) }
      LaunchedEffect(Unit) { val t0 = withFrameNanos { it }; while (true) { withFrameNanos { time.floatValue = (it - t0) / 1e9f }; kotlinx.coroutines.delay(33) } }
      Canvas(Modifier.fillMaxSize()) { air(time.floatValue + 100, scale * 1.dp.toPx(), ground.toPx(), skyInset.toPx(), moment, true, c) }
    } else Canvas(Modifier.fillMaxSize()) { air(0f, scale * 1.dp.toPx(), ground.toPx(), skyInset.toPx(), moment, false, c) }
  }
}

private fun sky(m: GardenMoment, dark: Boolean): Pair<Color, Color> {
  fun c(l: Long, d: Long) = Color((if (dark) d else l) or 0xFF000000)
  return when (m.phase) {
    Grove.DayPhase.DAY -> if (m.season == Grove.Season.WINTER) c(0xCCDFE3, 0x13212A) to c(0xEEF4F5, 0x1B2529) else c(0xD6EAE2, 0x13231D) to c(0xF3F8F5, 0x1B2622)
    Grove.DayPhase.DAWN -> c(0xE1E0F0, 0x1E1D2C) to c(0xF8ECE9, 0x2C2326)
    Grove.DayPhase.DUSK -> c(0xD8DCF0, 0x191C30) to c(0xF7E5E0, 0x30232A)
    Grove.DayPhase.NIGHT -> c(0xCBD5E4, 0x0C1420) to c(0xE8EDF3, 0x17212B)
  }
}

private fun DrawScope.celestial(s: Float, ground: Float, inset: Float, m: GardenMoment): Offset {
  val top = inset + 20 * s
  val room = max(0f, min(40 * s, size.height - ground - 70 * s - top))
  return Offset(size.width * (0.2f + 0.6f * m.arc.toFloat()), top + (1 - sin(m.arc * PI).toFloat()) * room)
}

private fun DrawScope.sunOrMoon(s: Float, ground: Float, inset: Float, m: GardenMoment, sunshine: Boolean, c: Palette) {
  val at = celestial(s, ground, inset, m); val r = 11 * s
  val light = if (m.isDark) c.snow else if (sunshine) Color(0xFFF6C98A) else if (c.dark) Color(0xFF4A6157) else Color.White
  // A soft halo, wider while the sun shines
  drawCircle(light.copy(alpha = if (m.isDark) 0.08f else 0.25f), r + (if (sunshine) 14f else 9f) * s, at)
  drawCircle(light.copy(alpha = if (m.isDark) 0.12f else 0.4f), r + (if (sunshine) 7f else 4.5f) * s, at)
  if (m.isDark) drawPath(Path.combine(PathOperation.Difference, circle(at.x, at.y, r), oval(at.x - r * 0.45f, at.y - r * 1.25f, r * 2, r * 2)), light) else drawCircle(light, r, at)
}

private fun DrawScope.land(s: Float, ground: Float, m: GardenMoment, c: Palette) {
  val w = size.width; val gy = size.height - ground; val winter = m.season == Grove.Season.WINTER
  val count = max(2, (w / (190 * s)).roundToInt()); val span = w / count
  val hills = Path().apply {
    moveTo(0f, gy + 2); lineTo(0f, gy - 10 * s)
    for (i in 0 until count) { val peak = (46 + 14 * sin(i * 2.1f + 0.6f)) * s; quadraticTo((i + 0.5f) * span, gy - peak * 1.35f, (i + 1) * span, gy - 10 * s) }
    lineTo(w, gy + 2); close()
  }
  drawPath(hills, if (winter) (if (c.dark) Color(0xFF2A3338) else Color(0xFFDCE6EA)).copy(alpha = 0.8f) else c.shade.copy(alpha = 0.5f))
  val land = Path().apply { moveTo(0f, gy); quadraticTo(w / 2, gy - 9 * s, w, gy); lineTo(w, size.height); lineTo(0f, size.height); close() }
  val top = if (winter) (if (c.dark) Color(0xFF2B3237) else Color(0xFFF3F7F9)) else c.sprigFill
  drawPath(land, c.surface)
  drawPath(land, Brush.verticalGradient(listOf(top, top.copy(alpha = 0f)), gy, size.height))
  if (!winter) {
    val rng = Seeded(11)
    val tufts = Path()
    repeat(max(3, (w / (90 * s)).toInt())) {
      val x = rng.next() * w; val y = gy + 4 * s + rng.next() * max(4 * s, ground * 0.35f)
      tufts.moveTo(x - 2.5f * s, y - 3 * s); tufts.lineTo(x - s, y); tufts.moveTo(x + s, y); tufts.lineTo(x + 1.5f * s, y - 4.5f * s); tufts.moveTo(x + 3 * s, y); tufts.lineTo(x + 5 * s, y - 2.5f * s)
    }
    drawPath(tufts, c.sprig.copy(alpha = 0.22f), style = pen(max(1.dp.toPx(), 1.4f * s)))
  }
}

private fun DrawScope.decorations(set: Map<Grove.Decoration, Painter>, s: Float, ground: Float, m: GardenMoment) {
  val gy = size.height - ground
  /** Draws one, standing on [foot], [height] tall. */
  fun put(d: Grove.Decoration, x: Float, foot: Float, height: Float) = set[d]?.let { p ->
    val w = height * p.intrinsicSize.width / p.intrinsicSize.height
    translate(x - w / 2, foot - height) { with(p) { draw(Size(w, height)) } }
  }
  fun row(d: Grove.Decoration, from: Float, step: Float, foot: Float, height: Float) { if (d in set) { var x = from * s; while (x < size.width + step * s) { put(d, x, foot, height * s); x += step * s } } }
  row(Grove.Decoration.HEDGE, 20f, 50f, gy + 2 * s, 30f)
  // Rail meets rail
  row(Grove.Decoration.FENCE, 24f, 53f, gy + 4 * s, 32.1f)
  put(Grove.Decoration.TRELLIS, size.width - 44 * s, gy + 6 * s, 72 * s)
  if (Grove.Decoration.LANTERNS in set) for (x in listOf(20 * s, size.width - 20 * s)) {
    val at = Offset(x, gy - 36 * s); val glow = Color(0xFFF6C98A)
    if (m.phase == Grove.DayPhase.NIGHT || m.phase == Grove.DayPhase.DUSK) drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = 0.5f), glow.copy(alpha = 0f)), at, 34 * s), 34 * s, at)
    put(Grove.Decoration.LANTERNS, x, gy + 6 * s, 60 * s)
  }
  if (Grove.Decoration.PATHWAY in set) {
    val step = 34 * s; var i = 0; var x = step * 0.6f
    while (x < size.width) { val y = gy + 7 * s + sin(i * 0.9f) * 1.5f * s; for ((dy, tone) in listOf(1.6f to Color(0xFFB7AC9B), 0f to Color(0xFFE4DCCD))) drawOval(tone, Offset(x - 9 * s, y - 3 * s + dy * s), Size(18 * s, 6 * s)); x += step; i++ }
  }
  for ((fx, h) in listOf(0.18f to 15f, 0.61f to 11f, 0.84f to 16f)) put(Grove.Decoration.STONES, size.width * fx, gy + 4 * s, h * s)
}

private val cloudPath by lazy { listOf(rounded(0f, 10f, 44f, 10f, 5f), oval(4f, 6f, 13f, 13f), oval(12f, 0f, 19f, 19f), oval(26f, 5f, 14f, 14f)).union() }

/** Clouds by day, stars at night, and what the season sends through the air. */
private fun DrawScope.air(t: Float, s: Float, ground: Float, inset: Float, m: GardenMoment, ambient: Boolean, c: Palette) {
  val w = size.width; val gy = size.height - ground
  val skyBottom = max(inset + 30 * s, gy - 74 * s)
  val rng = Seeded(5)
  if (m.isDark) repeat(max(8, (w / (26 * s)).toInt())) {
    val x = rng.next() * w; val y = 6 * s + rng.next() * (skyBottom - 6 * s); val r = (0.7f + rng.next() * 0.8f) * s
    val twinkle = 0.55f + 0.45f * sin(t * (0.6f + rng.next()) + rng.next() * 6)
    drawCircle(c.sprig.copy(alpha = 0.75f * twinkle), r, Offset(x, y))
  } else repeat(max(2, (w / (170 * s)).toInt())) {
    val k = (0.8f + rng.next() * 0.6f) * s; val lane = w + 80 * s
    val x = (rng.next() * lane + t * (3 + rng.next() * 3) * s) % lane - 60 * s
    val y = inset + 4 * s + rng.next() * max(0f, skyBottom - inset - 28 * s)
    withTransform({ translate(x, y); scale(k, k, Offset.Zero) }) { drawPath(cloudPath, c.cloud) }
  }
  if (!ambient) return
  val fall = gy + ground * 0.4f
  fun fade(y: Float) = min(1f, min(y / (24 * s), (fall - y) / (28 * s))).coerceAtLeast(0f)
  when (m.season) {
    Grove.Season.WINTER -> repeat(max(8, (w / (26 * s)).toInt())) {
      val speed = (9 + rng.next() * 12) * s; val drift = rng.next() * 6; val r = (0.9f + rng.next() * 1.1f) * s
      val y = (rng.next() * fall + t * speed) % fall
      drawCircle(c.snow.copy(alpha = fade(y)), r, Offset(rng.next() * w + sin(t * 0.5f + drift) * 7 * s, y))
    }
    Grove.Season.AUTUMN, Grove.Season.SPRING -> repeat(max(4, (w / (60 * s)).toInt())) { i ->
      val speed = (14 + rng.next() * 12) * s; val drift = rng.next() * 6
      val y = (rng.next() * fall + t * speed) % fall; val x = rng.next() * w + sin(t * 0.7f + drift) * 14 * s
      val autumn = m.season == Grove.Season.AUTUMN
      val color = if (autumn && i % 2 == 0) c.streak.copy(alpha = 0.6f) else c.bloom
      rotate(Math.toDegrees((t * (0.8f + drift * 0.2f) + drift).toDouble()).toFloat(), Offset(x, y)) {
        val a = (if (autumn) 3.4f else 2.6f) * s; val b = (if (autumn) 1.9f else 1.6f) * s
        drawOval(color.copy(alpha = color.alpha * fade(y) * 0.85f), Offset(x - a, y - b), Size(a * 2, b * 2))
      }
    }
    Grove.Season.SUMMER -> if (m.isDark) repeat(max(4, (w / (70 * s)).toInt())) {
      val a = rng.next() * 6; val b = rng.next() * 6
      val at = Offset(rng.next() * w + sin(t * 0.35f + a) * 22 * s, gy - (10 + rng.next() * 70) * s + cos(t * 0.45f + b) * 9 * s)
      val glow = 0.5f + 0.5f * sin(t * 1.3f + a)
      drawCircle(c.leaf.copy(alpha = 0.16f * glow), 5 * s, at); drawCircle(c.leaf.copy(alpha = 0.9f * glow), 1.7f * s, at)
    }
  }
}

/** The app icon's seedling on its pale tile. */
@Composable
fun SprigMark(size: Dp, growth: Float = 1f) = Canvas(Modifier.size(size)) {
  val w = this.size.width
  drawPath(rounded(0f, 0f, w, w, w * 0.225f), Color(0xFFEAF1EC))
  val box = w * 0.72f; val o = (w - box) / 2
  fun shard(color: Long, px: Float, py: Float, sx: Float, sy: Float, vararg pts: Pair<Int, Int>) = translate(o, o) {
    scale(sx, sy, Offset(box * px, box * py)) {
      val p = Path().apply { pts.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * box / 100, y * box / 100) else lineTo(x * box / 100, y * box / 100) }; close() }
      drawPath(p, Color(color)); drawPath(p, Color(color), style = Stroke(w * 0.0144f, join = StrokeJoin.Round))
    }
  }
  shard(0xFF0C1814, 0.5f, 0.9f, 1f, 0.4f + 0.6f * growth, 46 to 20, 54 to 20, 50 to 90)
  shard(0xFF2E5C4E, 0.42f, 0.75f, growth, growth, 42 to 45, 42 to 75, 15 to 25)
  shard(0xFF526B63, 0.58f, 0.6f, growth, growth, 58 to 30, 58 to 60, 85 to 10)
}
