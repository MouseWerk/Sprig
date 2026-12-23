package com.mousewerk.sprig.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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

// The garden as simple line drawings in Sprig's green, the same as on iOS:
// plants grow through six stages, shaded with one soft second tone, and sway.

private fun oval(x: Float, y: Float, w: Float, h: Float) = Path().apply { addOval(Rect(x, y, x + w, y + h)) }
private fun circle(x: Float, y: Float, r: Float) = oval(x - r, y - r, r * 2, r * 2)
private fun rounded(x: Float, y: Float, w: Float, h: Float, r: Float) = Path().apply { addRoundRect(RoundRect(Rect(x, y, x + w, y + h), CornerRadius(r))) }
private fun List<Path>.union() = reduce { a, b -> Path.combine(PathOperation.Union, a, b) }
private fun pen(w: Float) = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round)

/** One plant drawn for its stage. Thirsty plants lean and pale, resting ones go grey. */
@Composable
fun PlantArt(stage: Grove.Stage, species: Grove.Species, modifier: Modifier = Modifier, potted: Boolean = false, thirsty: Boolean = false, resting: Boolean = false, phase: Float = 0f, animated: Boolean = true) {
  val c = C
  val ink = if (resting) c.subtle.copy(alpha = 0.7f) else if (thirsty) c.deepPale else c.sprig
  val brush = Brushes(ink, if (resting) c.fill else c.sprigFill, if (resting) c.line else c.shade, if (resting) c.line else c.bloom, resting, thirsty, c)
  Box(modifier) {
    if (!potted) Canvas(Modifier.fillMaxSize()) { ground(ink) }
    val moving = animated && !resting && !reduceMotion
    val degrees = if (stage <= Grove.Stage.SAPLING) 3f else 1.2f
    val sway: State<Float>? = if (moving) {
      val offset = abs(phase % 1.3f)
      rememberInfiniteTransition("sway").animateFloat(-degrees, degrees, infiniteRepeatable(tween((2400 + offset * 1000).toInt(), easing = FastOutSlowInEasing), RepeatMode.Reverse, StartOffset((offset * 1000).toInt())), "sway")
    } else null
    Canvas(Modifier.fillMaxSize().graphicsLayer { transformOrigin = TransformOrigin(0.5f, 0.94f); rotationZ = sway?.value ?: 0f }) { plant(stage, species, brush) }
  }
}

private class Brushes(val ink: Color, val fill: Color, val shade: Color, val bloom: Color, val resting: Boolean, val thirsty: Boolean, val c: Palette)

private fun DrawScope.unit() = min(size.height / 108f, size.width / 92f)

private fun DrawScope.ground(ink: Color) {
  val u = unit(); val x = size.width / 2; val y = size.height - 6 * u
  val p = Path().apply {
    moveTo(x - 24 * u, y + u); quadraticTo(x, y - 2 * u, x + 24 * u, y + u)
    moveTo(x - 17 * u, y); lineTo(x - 19 * u, y - 5 * u); moveTo(x + 15 * u, y); lineTo(x + 17 * u, y - 5 * u)
  }
  drawPath(p, ink.copy(alpha = ink.alpha * 0.35f), style = pen(max(1.2.dp.toPx(), 2.2f * u)))
}

private fun DrawScope.plant(stage: Grove.Stage, species: Grove.Species, b: Brushes) {
  val u = unit()
  val w = max(1.4.dp.toPx(), 2.5f * u)
  withTransform({
    translate(size.width / 2, size.height - 6 * u)
    if (b.thirsty && !b.resting) rotate(if (stage <= Grove.Stage.SAPLING) 4f else 2f, Offset.Zero)
  }) {
    when (stage) {
      Grove.Stage.SEED -> {
        val seed = oval(-6 * u, -10 * u, 12 * u, 9 * u)
        drawPath(seed, b.fill); drawPath(seed, b.ink, style = pen(w))
        drawPath(Path().apply { moveTo(0f, -10 * u); quadraticTo(0f, -16 * u, 5 * u, -18 * u) }, b.ink, style = pen(w))
      }
      Grove.Stage.SPROUT -> {
        stem(-32 * u, w, b); leaf(0f, -30 * u, -35f, 18 * u, 7 * u, w, b); leaf(0f, -30 * u, -145f, 16 * u, 6.5f * u, w, b)
      }
      Grove.Stage.SAPLING -> {
        stem(-56 * u, w, b)
        listOf(-22f, -36f, -50f).forEachIndexed { i, y ->
          val len = (18 - i * 2.5f) * u
          leaf(0f, y * u, -32f, len, 6.5f * u, w, b); leaf(0f, (y + 5) * u, -148f, len, 6 * u, w, b)
        }
        leaf(0f, -56 * u, -90f, 11 * u, 5 * u, w, b)
      }
      else -> {
        grown(species, stage, u, w, b)
        if (stage == Grove.Stage.BLOSSOMING || species == Grove.Species.SAKURA && stage == Grove.Stage.FLOURISHING) blossoms(species, u, w, b)
      }
    }
  }
}

/** A shape in two soft tones, lit from the upper left, with the line around it. */
private fun DrawScope.solid(p: Path, u: Float, w: Float, b: Brushes, light: Color = b.fill, dark: Color = b.shade) {
  drawPath(p, light)
  val lit = Path().apply { addPath(p, Offset(-4 * u, -3.5f * u)) }
  drawPath(Path.combine(PathOperation.Difference, p, lit), dark)
  drawPath(p, b.ink, style = pen(w))
}

private fun crown(blobs: List<Triple<Float, Float, Float>>, u: Float) = blobs.map { circle(it.first * u, it.second * u, it.third * u) }.union()
private fun t(a: Int, b: Int, c: Int) = Triple(a.toFloat(), b.toFloat(), c.toFloat())
private fun DrawScope.line(x0: Float, y0: Float, x1: Float, y1: Float, c: Color, w: Float) = drawLine(c, Offset(x0, y0), Offset(x1, y1), w, StrokeCap.Round)
private fun DrawScope.stem(y: Float, w: Float, b: Brushes) = drawPath(Path().apply { moveTo(0f, 0f); quadraticTo(w * 2, y / 2, 0f, y) }, b.ink, style = pen(w))

private fun DrawScope.trunk(h: Float, branch: Float, w: Float, b: Brushes) = drawPath(Path().apply {
  moveTo(0f, 0f); lineTo(0f, -h)
  moveTo(0f, -h * 0.62f); quadraticTo(-branch * 0.2f, -h * 0.8f, -branch, -h * 0.9f)
  moveTo(0f, -h * 0.7f); quadraticTo(branch * 0.2f, -h * 0.88f, branch, -h * 0.98f)
}, b.ink, style = pen(w))

private fun DrawScope.leaf(x: Float, y: Float, angle: Float, len: Float, width: Float, w: Float, b: Brushes) = withTransform({ translate(x, y); rotate(angle, Offset.Zero) }) {
  val p = Path().apply { moveTo(0f, 0f); quadraticTo(len * 0.5f, -width, len, 0f); quadraticTo(len * 0.5f, width, 0f, 0f) }
  drawPath(p, b.fill); drawPath(p, b.ink, style = pen(w)); line(0f, 0f, len * 0.7f, 0f, b.ink.copy(alpha = b.ink.alpha * 0.5f), w * 0.6f)
}

private fun DrawScope.grown(species: Grove.Species, stage: Grove.Stage, u: Float, w: Float, b: Brushes) {
  val big = stage != Grove.Stage.YOUNG_TREE
  val k = if (big) 1f else 0.82f
  val f = u * k
  val thin = w * 0.65f
  fun faint(a: Float) = b.ink.copy(alpha = b.ink.alpha * a)
  when (species) {
    Grove.Species.ROUND -> {
      trunk(50 * f, 10 * f, w, b)
      solid(crown(if (big) listOf(t(0, -76, 22), t(-20, -62, 16), t(20, -62, 16), t(-9, -54, 14), t(10, -53, 14)) else listOf(t(0, -62, 18), t(-14, -52, 13), t(14, -52, 13)), u), u, w, b)
    }
    Grove.Species.PINE -> {
      line(0f, 0f, 0f, -18 * f, b.ink, w)
      for ((base, width) in listOf(-18f to 34f, -38f to 27f, -56f to 20f)) solid(Path().apply { moveTo(-width / 2 * f, base * f); lineTo(0f, (base - 28) * f); lineTo(width / 2 * f, base * f); close() }, u, w, b)
    }
    Grove.Species.BIRCH -> {
      line(0f, 0f, 0f, -40 * f, b.ink, w)
      for (y in listOf(-12f, -22f, -32f)) line(-2 * u, y * f, 1.5f * u, (y - 1) * f, faint(0.6f), thin)
      solid(listOf(oval(-14 * f, -80 * f, 28 * f, 34 * f), oval(-16 * f, -64 * f, 32 * f, 30 * f), oval(-12 * f, -94 * f, 24 * f, 26 * f)).union(), u, w, b)
    }
    Grove.Species.BUSH -> solid(crown(if (big) listOf(t(0, -24, 20), t(-22, -16, 15), t(22, -16, 15), t(-10, -12, 13), t(12, -11, 13)) else listOf(t(0, -20, 16), t(-16, -13, 12), t(16, -13, 12)), u), u, w, b)
    Grove.Species.CACTUS -> {
      solid(listOf(rounded(-9 * f, -62 * f, 18 * f, 62 * f, 9 * f), rounded(-24 * f, -44 * f, 10 * f, 22 * f, 5 * f), rounded(14 * f, -52 * f, 10 * f, 24 * f, 5 * f),
        rounded(-18 * f, -29 * f, 12 * f, 7 * f, 3 * f), rounded(6 * f, -35 * f, 12 * f, 7 * f, 3 * f)).union(), u, w, b)
      line(-u, -10 * f, -u, -52 * f, faint(0.4f), thin)
    }
    Grove.Species.SAKURA -> {
      trunk(48 * f, 12 * f, w, b)
      solid(crown(listOf(t(0, -70, 20), t(-18, -60, 15), t(18, -60, 15), t(-6, -52, 13), t(8, -51, 13)), f), u, w, b, if (b.resting) b.fill else b.c.bloomPale, if (b.resting) b.shade else b.c.bloom.copy(alpha = 0.45f))
    }
    Grove.Species.MAPLE -> {
      line(0f, 0f, 0f, -40 * f, b.ink, w)
      for ((cx, cy, r) in listOf(t(-16, -54, 13), t(16, -54, 13), t(0, -66, 18))) {
        val p = Path()
        for (i in 0..60) {
          val a = i / 60f * 2 * PI.toFloat() - PI.toFloat() / 2
          val rr = r * (0.72f + 0.28f * cos(5 * a))
          val x = (cx + cos(a) * rr) * f; val y = (cy + sin(a) * rr) * f
          if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
        solid(p, u, w, b, if (b.resting) b.fill else b.c.emberPale, if (b.resting) b.shade else b.c.streak.copy(alpha = 0.22f))
      }
    }
    Grove.Species.BONSAI -> {
      drawPath(Path().apply { moveTo(0f, 0f); cubicTo(-14 * f, -12 * f, 18 * f, -24 * f, 6 * f, -40 * f) }, b.ink, style = pen(w * 1.8f))
      drawPath(Path().apply { moveTo(2 * f, -22 * f); quadraticTo(-8 * f, -22 * f, -18 * f, -30 * f) }, b.ink, style = pen(w))
      solid(oval(-30 * f, -38 * f, 26 * f, 12 * f), u * 0.6f, w, b); solid(oval(-6 * f, -54 * f, 30 * f, 14 * f), u * 0.6f, w, b); solid(oval(-2 * f, -34 * f, 22 * f, 10 * f), u * 0.6f, w, b)
    }
    Grove.Species.FLOWER -> {
      stem(-52 * f, w, b); leaf(0f, -20 * f, -30f, 16 * f, 6 * u, w, b); leaf(0f, -30 * f, -150f, 15 * f, 6 * u, w, b)
      val r = 7 * f; val cy = -60 * f
      val petal = if (stage == Grove.Stage.BLOSSOMING && !b.resting) b.c.bloomPale else b.fill
      for (i in 0 until 6) { val a = i / 6f * 2 * PI.toFloat(); val p = circle(cos(a) * r * 1.5f, cy + sin(a) * r * 1.5f, r); drawPath(p, petal); drawPath(p, b.ink, style = pen(w)) }
      val mid = circle(0f, cy, r)
      drawPath(mid, if (stage == Grove.Stage.BLOSSOMING) b.bloom else b.shade); drawPath(mid, b.ink, style = pen(w))
    }
  }
}

private val spots: Map<Grove.Species, List<Pair<Int, Int>>> = mapOf(
  Grove.Species.ROUND to listOf(-10 to -80, 9 to -84, 19 to -66, -21 to -64, 0 to -64, -8 to -56, 11 to -56),
  Grove.Species.PINE to listOf(-8 to -34, 9 to -40, -5 to -56, 6 to -62, 0 to -76),
  Grove.Species.BIRCH to listOf(-6 to -76, 7 to -66, -4 to -54, 5 to -48, 2 to -88),
  Grove.Species.BUSH to listOf(-14 to -24, 6 to -32, 18 to -18, -2 to -16),
  Grove.Species.CACTUS to listOf(0 to -66, -19 to -46, 19 to -54),
  Grove.Species.SAKURA to listOf(-10 to -74, 9 to -78, 16 to -62, -18 to -60, 0 to -60, -6 to -52, 10 to -52, -14 to -68, 4 to -68),
  Grove.Species.MAPLE to listOf(-4 to -70, 6 to -62, -16 to -54, 16 to -56),
)

private fun DrawScope.blossoms(species: Grove.Species, u: Float, w: Float, b: Brushes) = spots[species].orEmpty().forEachIndexed { i, (x, y) ->
  val p = circle(x * u, y * u, (if (i % 2 == 0) 2.9f else 2.4f) * u)
  drawPath(p, b.bloom); drawPath(p, b.ink, style = pen(w * 0.6f))
}

/** A plant, standing in its pot when it has one; it grows a little with every card that matures. */
@Composable
fun PlantInPot(plant: Plant, species: Grove.Species, planter: Grove.Planter?, modifier: Modifier = Modifier, phase: Float = 0f, animated: Boolean = true) {
  val grow = 0.9f + 0.1f * Grove.stageProgress(plant.maturity, plant.stage).toFloat()
  BoxWithConstraints(modifier, Alignment.BottomCenter) {
    val pot = maxHeight * 0.2f
    PlantArt(plant.stage, species, Modifier.padding(bottom = if (planter == null) 0.dp else pot * 0.55f).fillMaxSize().graphicsLayer { transformOrigin = TransformOrigin(0.5f, 0.94f); scaleX = grow; scaleY = grow },
      planter != null, plant.dueCount > 0, plant.resting, phase, animated)
    if (planter != null) PlanterArt(planter, Modifier.width(maxWidth * 0.6f).height(pot))
  }
}

@Composable
fun PlanterArt(planter: Grove.Planter, modifier: Modifier = Modifier) {
  val c = C
  Canvas(modifier) {
    val w = size.width; val h = size.height
    val lw = max(1.4.dp.toPx(), h / 14)
    val faint = c.sprig.copy(alpha = 0.5f)
    fun shape(p: Path) {
      drawPath(p, c.surface); drawPath(p, c.sprigFill)
      clipPath(p) { drawRect(c.shade, Offset(w * 0.6f, 0f), Size(w * 0.4f, h)) }
      drawPath(p, c.sprig, style = pen(lw))
    }
    when (planter) {
      Grove.Planter.TERRACOTTA -> { shape(Path().apply { moveTo(w * 0.18f, h * 0.25f); lineTo(w * 0.82f, h * 0.25f); lineTo(w * 0.72f, h * 0.96f); lineTo(w * 0.28f, h * 0.96f); close() }); shape(rounded(w * 0.12f, h * 0.06f, w * 0.76f, h * 0.24f, 2.dp.toPx())) }
      Grove.Planter.ROUND -> shape(oval(w * 0.2f, h * 0.1f, w * 0.6f, h * 0.86f))
      Grove.Planter.SQUARE -> shape(rounded(w * 0.24f, h * 0.1f, w * 0.52f, h * 0.86f, 3.dp.toPx()))
      Grove.Planter.RIBBED -> { shape(rounded(w * 0.22f, h * 0.1f, w * 0.56f, h * 0.86f, h * 0.2f)); for (i in 1..4) { val x = w * (0.22f + 0.56f * i / 5); line(x, h * 0.2f, x, h * 0.88f, faint, lw * 0.6f) } }
      Grove.Planter.BASKET -> { shape(rounded(w * 0.16f, h * 0.2f, w * 0.68f, h * 0.76f, h * 0.3f)); for (i in 1..3) { val y = h * (0.2f + 0.76f * i / 4); line(w * 0.2f, y, w * 0.8f, y, faint, lw * 0.6f) } }
      Grove.Planter.CRATE -> { shape(rounded(w * 0.14f, h * 0.14f, w * 0.72f, h * 0.82f, 1.5.dp.toPx())); line(w * 0.14f, h * 0.55f, w * 0.86f, h * 0.55f, faint, lw * 0.6f); line(w * 0.14f, h * 0.14f, w * 0.86f, h * 0.96f, faint, lw * 0.6f) }
      Grove.Planter.BOWL -> shape(Path().apply { moveTo(w * 0.06f, h * 0.2f); quadraticTo(w * 0.5f, h * 1.5f, w * 0.94f, h * 0.2f); close() })
      Grove.Planter.URN -> shape(Path().apply {
        moveTo(w * 0.3f, h * 0.08f); lineTo(w * 0.7f, h * 0.08f); quadraticTo(w * 0.95f, h * 0.45f, w * 0.62f, h * 0.8f); lineTo(w * 0.68f, h * 0.96f)
        lineTo(w * 0.32f, h * 0.96f); lineTo(w * 0.38f, h * 0.8f); quadraticTo(w * 0.05f, h * 0.45f, w * 0.3f, h * 0.08f); close()
      })
    }
  }
}

@Composable
fun DecorationIcon(d: Grove.Decoration, modifier: Modifier = Modifier) {
  val c = C
  Canvas(modifier) {
    val w = size.width; val h = size.height; val lw = 1.8.dp.toPx()
    val p = Path()
    when (d) {
      Grove.Decoration.STONES -> for (r in listOf(Rect(w * 0.1f, h * 0.55f, w * 0.46f, h * 0.81f), Rect(w * 0.5f, h * 0.48f, w * 0.9f, h * 0.8f), Rect(w * 0.34f, h * 0.3f, w * 0.6f, h * 0.5f))) { drawOval(c.shade, r.topLeft, r.size); p.addOval(r) }
      Grove.Decoration.PATHWAY -> listOf(0.15f, 0.4f, 0.62f).forEachIndexed { i, x -> val y = h * (0.7f - i * 0.22f); p.addOval(Rect(w * x, y, w * (x + 0.26f), y + h * 0.14f)) }
      Grove.Decoration.HEDGE -> { for (x in listOf(0.1f, 0.36f, 0.62f)) p.arcTo(Rect(w * x, h * 0.62f - w * 0.14f, w * (x + 0.28f), h * 0.62f + w * 0.14f), 180f, 180f, true); p.moveTo(w * 0.08f, h * 0.62f); p.lineTo(w * 0.92f, h * 0.62f) }
      Grove.Decoration.LANTERNS -> { p.moveTo(w * 0.5f, h * 0.92f); p.lineTo(w * 0.5f, h * 0.5f); val lamp = rounded(w * 0.36f, h * 0.14f, w * 0.28f, h * 0.34f, 3.dp.toPx()); drawPath(lamp, c.streak.copy(alpha = 0.3f)); p.addPath(lamp) }
      Grove.Decoration.TRELLIS -> {
        p.moveTo(w * 0.22f, h * 0.9f); p.lineTo(w * 0.22f, h * 0.45f); p.arcTo(Rect(w * 0.22f, h * 0.45f - w * 0.28f, w * 0.78f, h * 0.45f + w * 0.28f), 180f, 180f, false); p.lineTo(w * 0.78f, h * 0.9f)
        for (y in listOf(0.78f, 0.62f)) { p.moveTo(w * 0.22f, h * y); p.lineTo(w * 0.32f, h * (y - 0.08f)); p.moveTo(w * 0.78f, h * y); p.lineTo(w * 0.68f, h * (y - 0.08f)) }
      }
      Grove.Decoration.FENCE -> {
        for (x in listOf(0.18f, 0.44f, 0.7f)) { p.moveTo(w * x, h * 0.9f); p.lineTo(w * x, h * 0.3f); p.lineTo(w * (x + 0.06f), h * 0.2f); p.lineTo(w * (x + 0.12f), h * 0.3f); p.lineTo(w * (x + 0.12f), h * 0.9f) }
        for (y in listOf(0.48f, 0.72f)) { p.moveTo(w * 0.08f, h * y); p.lineTo(w * 0.92f, h * y) }
      }
    }
    drawPath(p, c.sprig, style = pen(lw))
  }
}

/** Small deterministic random numbers, so stars stay in place between frames. */
private class Seeded(seed: Long) {
  private var s = seed * 6364136223846793005 + 1442695040888963407
  fun next(): Float { s = s * 6364136223846793005 + 1442695040888963407; return ((s ushr 11).toDouble() / (1L shl 53)).toFloat() }
}

/** The garden behind the plants: a sky for the hour, sun or moon, hills, the ground, the season, and decorations. */
@Composable
fun GardenBackdrop(modifier: Modifier = Modifier, sunshine: Boolean = false, decorations: Set<String> = emptySet(), ground: Dp = 60.dp, scale: Float = 1f, skyInset: Dp = 0.dp, ambient: Boolean = false, moment: GardenMoment = remember { GardenMoment.now() }) {
  val c = C
  Box(modifier.clipToBounds()) {
    Canvas(Modifier.fillMaxSize()) {
      val s = scale * 1.dp.toPx(); val g = ground.toPx(); val inset = skyInset.toPx()
      val (top, bottom) = sky(moment, c.dark)
      drawRect(Brush.verticalGradient(listOf(top, bottom)))
      if (sunshine && !moment.isDark) { val at = celestial(s, g, inset, moment); drawCircle(Brush.radialGradient(listOf(c.streak.copy(alpha = 0.2f), c.streak.copy(alpha = 0f)), at, 80 * s), 80 * s, at) }
      sunOrMoon(s, g, inset, moment, sunshine, c)
      land(s, g, moment, c)
      decorations(decorations, s, g, moment, c)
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
  val at = celestial(s, ground, inset, m); val r = 11 * s; val lw = max(1.2.dp.toPx(), 1.8f * s)
  if (m.isDark) {
    val moon = Path.combine(PathOperation.Difference, circle(at.x, at.y, r), oval(at.x - r * 0.45f, at.y - r * 1.25f, r * 2, r * 2))
    drawPath(moon, c.snow); drawPath(moon, c.sprig.copy(alpha = 0.6f), style = pen(lw))
  } else {
    val ink = if (sunshine) c.streak else c.sprig.copy(alpha = 0.55f)
    drawCircle(if (c.dark) Color(0xFF30453C) else Color.White, r, at)
    if (sunshine) drawCircle(c.streak.copy(alpha = 0.25f), r, at)
    drawCircle(ink, r, at, style = pen(lw))
    for (i in 0 until 8) { val a = i / 8f * 2 * PI.toFloat(); val f = r + 4 * s; val e = r + (if (sunshine) 10f else 7.5f) * s; line(at.x + cos(a) * f, at.y + sin(a) * f, at.x + cos(a) * e, at.y + sin(a) * e, ink, lw) }
  }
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
  val horizon = Path().apply { moveTo(0f, gy); quadraticTo(w / 2, gy - 9 * s, w, gy) }
  val land = Path().apply { moveTo(0f, gy); quadraticTo(w / 2, gy - 9 * s, w, gy); lineTo(w, size.height); lineTo(0f, size.height); close() }
  val top = if (winter) (if (c.dark) Color(0xFF2B3237) else Color(0xFFF3F7F9)) else c.sprigFill
  drawPath(land, c.surface)
  drawPath(land, Brush.verticalGradient(listOf(top, top.copy(alpha = 0f)), gy, size.height))
  drawPath(horizon, c.sprig.copy(alpha = 0.28f), style = pen(max(1.dp.toPx(), 1.6f * s)))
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

private fun DrawScope.decorations(set: Set<String>, s: Float, ground: Float, m: GardenMoment, c: Palette) {
  if (set.isEmpty()) return
  val ink = c.sprig.copy(alpha = 0.55f); val lw = max(1.1.dp.toPx(), 1.8f * s); val gy = size.height - ground
  if ("hedge" in set) {
    val p = Path(); var x = -8 * s
    p.moveTo(x, gy + 1)
    while (x < size.width + 12 * s) { p.arcTo(Rect(x, gy - 25 * s, x + 26 * s, gy + s), 180f, 180f, false); x += 26 * s }
    p.lineTo(x, gy + 1); p.close()
    drawPath(p, c.sprigFill); drawPath(p, c.sprig.copy(alpha = 0.38f), style = pen(lw))
  }
  if ("fence" in set) {
    val p = Path(); var x = 10 * s
    while (x < size.width) { p.moveTo(x, gy + 3 * s); p.lineTo(x, gy - 24 * s); p.lineTo(x + 3.5f * s, gy - 29 * s); p.lineTo(x + 7 * s, gy - 24 * s); p.lineTo(x + 7 * s, gy + 3 * s); x += 24 * s }
    for (y in listOf(17, 6)) { p.moveTo(0f, gy - y * s); p.lineTo(size.width, gy - y * s) }
    drawPath(p, ink, style = pen(lw))
  }
  if ("trellis" in set) {
    val cx = size.width - 44 * s; val foot = gy + 4 * s; val r = 22 * s; val shoulder = gy - 40 * s
    val p = Path().apply { moveTo(cx - r, foot); lineTo(cx - r, shoulder); arcTo(Rect(cx - r, shoulder - r, cx + r, shoulder + r), 180f, 180f, false); lineTo(cx + r, foot) }
    var y = foot - 10 * s
    while (y > shoulder) { p.moveTo(cx - r, y); p.lineTo(cx - r + 7 * s, y - 5 * s); p.moveTo(cx + r, y); p.lineTo(cx + r - 7 * s, y - 5 * s); y -= 12 * s }
    drawPath(p, ink, style = pen(lw))
  }
  if ("lanterns" in set) {
    val lit = m.phase == Grove.DayPhase.NIGHT || m.phase == Grove.DayPhase.DUSK
    for (x in listOf(20 * s, size.width - 20 * s)) {
      line(x, gy + 5 * s, x, gy - 40 * s, ink, lw)
      val at = Offset(x, gy - 49 * s)
      if (lit) drawCircle(Brush.radialGradient(listOf(c.streak.copy(alpha = 0.3f), c.streak.copy(alpha = 0f)), at, 34 * s), 34 * s, at)
      val lamp = rounded(x - 7 * s, gy - 58 * s, 14 * s, 18 * s, 4 * s)
      drawPath(lamp, c.surface); drawPath(lamp, c.streak.copy(alpha = if (lit) 0.55f else 0.16f)); drawPath(lamp, ink, style = pen(lw))
    }
  }
  if ("pathway" in set) {
    val step = 34 * s; var i = 0; var x = step * 0.6f
    while (x < size.width) { val y = gy + 7 * s + sin(i * 0.9f) * 1.5f * s; val p = oval(x - 8 * s, y - 2.5f * s, 16 * s, 5 * s); drawPath(p, c.surface.copy(alpha = 0.8f)); drawPath(p, c.sprig.copy(alpha = 0.25f), style = pen(max(1.dp.toPx(), 1.4f * s))); x += step; i++ }
  }
  if ("stones" in set) for ((fx, width) in listOf(0.16f to 18f, 0.215f to 11f, 0.6f to 14f, 0.82f to 20f, 0.875f to 10f)) {
    val w = width * s; val p = oval(size.width * fx, gy - w * 0.5f + 2 * s, w, w * 0.62f)
    drawPath(p, c.surface); drawPath(p, c.fill); drawPath(p, ink, style = pen(lw))
  }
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
    withTransform({ translate(x, y); scale(k, k, Offset.Zero) }) { drawPath(cloudPath, c.cloud); drawPath(cloudPath, c.sprig.copy(alpha = 0.28f), style = pen(1.4f * s / k)) }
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
