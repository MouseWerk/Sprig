package com.mousewerk.sprig.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.app.Haptics
import com.mousewerk.sprig.app.StudyRequest
import com.mousewerk.sprig.data.ShopResult
import com.mousewerk.sprig.data.examPlan
import com.mousewerk.sprig.domain.*
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant
import kotlin.math.min
import kotlin.math.roundToInt

/** The Grove: the decks as a living garden, with dew to collect, daily quests and a small shop. */
@Composable
fun GroveScreen() {
  val app = LocalApp.current
  val store = app.store
  val nav = LocalNav.current
  val toasts = remember { Toasts() }
  var selected by remember { mutableStateOf<String?>(null) }
  var collects by remember { mutableIntStateOf(0) }
  var last by remember { mutableIntStateOf(0) }
  var party by remember { mutableIntStateOf(0) }
  var grown by remember { mutableStateOf(emptySet<String>()) }
  // Dew and the shop's countdown move on while you look
  var minute by remember { mutableIntStateOf(0) }
  LaunchedEffect(Unit) { while (true) { delay(20_000); minute++ } }
  val plants = remember(store.version, store.grove) { store.plants() }
  val pending = remember(store.version, store.grove, minute) { store.pendingDew(plants) }
  LaunchedEffect(Unit) {
    val ups = store.detectStageUps()
    ups.firstOrNull()?.let {
      app.haptics.play(Haptics.Event.LEVEL_UP); party++
      grown = ups.map { p -> p.deckId }.toSet()
      toasts.say(L("swipeNowA", "name" to it.deckName, "stage" to L(it.stage.labelKey)))
    }
  }
  fun collect() {
    val n = store.collectDew()
    if (n > 0) { last = n; collects++; app.haptics.play(Haptics.Event.COLLECT) }
  }
  fun bought(r: ShopResult, ok: String?, other: String = "groveNotEnoughDew") = when (r) {
    ShopResult.OK -> { app.haptics.play(Haptics.Event.COLLECT); if (ok != null) toasts.say(L(ok)) else Unit }
    ShopResult.NOT_ENOUGH_DEW -> { app.haptics.play(Haptics.Event.WRONG); toasts.say(L("groveNotEnoughDew")) }
    else -> { app.haptics.play(Haptics.Event.SELECT); toasts.say(L(other)) }
  }
  Screen(L("homeGroveTitle"), back = { nav.popBackStack() }) { p ->
    Box(Modifier.fillMaxSize()) {
      Page(p, if (isWide()) Dim.grid else Dim.readable) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Dim.card)).background(C.surface)) {
          Garden(plants, pending, collects, last, grown, { app.haptics.play(Haptics.Event.SELECT); selected = it.deckId }, ::collect)
          CollectBar(pending, store.dewRate(plants), ::collect)
        }
        val quests: @Composable () -> Unit = { Quests(plants) { n -> party++; toasts.say(L("groveQuestClaimed", "n" to n)) } }
        val shop: @Composable () -> Unit = {
          Section(L("groveShop")) { Group {
            val sun = store.grove.boostActive()
            ShopRow(Icons.Rounded.WbSunny, C.streak, L("groveSunshine"), L("groveSunshineSub"), Grove.SUNSHINE_PRICE, store.grove.dew, if (sun) store.grove.boostUntil else null) {
              val r = store.buySunshine(); if (r == ShopResult.OK) party++; bought(r, "groveSunshineActivated", "groveSunshineAlreadyShining")
            }
            Line(74.dp)
            ShopRow(Icons.Rounded.AcUnit, C.info, L("groveStreakFreeze"), L("groveFreezeSub", "n" to store.stats.streakFreezes, "max" to UserStats.MAX_FREEZES), Grove.FREEZE_PRICE, store.grove.dew, null) { bought(store.buyFreeze(), "groveFreezeBanked", "groveFreezesFull") }
          } }
        }
        val decorations: @Composable () -> Unit = {
          Section(L("groveDecorations")) {
            val columns = if (hugeText()) 1 else 2
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
              for (row in Grove.Decoration.entries.chunked(columns)) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (d in row) DecorationTile(d, Modifier.weight(1f)) {
                  if (d.id in store.grove.ownedDecorations) { app.haptics.play(Haptics.Event.SELECT); store.toggleDecoration(d) }
                  else { val r = store.buyDecoration(d); if (r == ShopResult.OK) party++; bought(r, null) }
                }
              }
            }
          }
        }
        if (isWide()) Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) { Box(Modifier.weight(1f)) { quests() }; Column(Modifier.weight(1f), Arrangement.spacedBy(20.dp)) { shop(); decorations() } }
        else { quests(); shop(); decorations() }
        Text(L("groveFootnote", "idle" to Grove.MAX_IDLE_HOURS.toInt(), "burst" to Grove.DAILY_REVIEW_DEW_CAP), Modifier.padding(horizontal = 8.dp), style = T.foot, color = C.subtle)
      }
      key(party) { Confetti(party > 0) }
      Box(Modifier.fillMaxSize().padding(p)) { toasts.View(Modifier.align(Alignment.TopCenter)) }
    }
  }
  plants.firstOrNull { it.deckId == selected }?.let { PlantSheet(it) { selected = null } }
}

/** Text in the garden scene stops growing where it would crowd the plants. */
@Composable
private fun CalmText(content: @Composable () -> Unit) {
  val d = LocalDensity.current
  CompositionLocalProvider(LocalDensity provides Density(d.density, min(d.fontScale, 1.35f)), content = content)
}

@Composable
private fun Garden(plants: List<Plant>, pending: Int, collects: Int, last: Int, grown: Set<String>, tap: (Plant) -> Unit, collect: () -> Unit) = CalmText {
  val store = LocalApp.current.store
  val g = store.grove
  Box(Modifier.fillMaxWidth().height(if (isWide()) 380.dp else 330.dp).clipToBounds()) {
    GardenBackdrop(Modifier.fillMaxSize(), g.boostActive(), g.shownDecorations.toSet(), 76.dp, skyInset = 58.dp, ambient = true)
    if (plants.isEmpty()) Column(Modifier.align(Alignment.BottomCenter).padding(24.dp).background(C.surface.copy(alpha = 0.9f), RoundedCornerShape(22.dp)).padding(16.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
      PlantArt(Grove.Stage.SEED, Grove.Species.ROUND, Modifier.size(80.dp))
      Text(L("groveEmptyTitle"), style = T.head, color = C.text); Text(L("groveEmptyText"), style = T.foot, color = C.subtle, textAlign = TextAlign.Center)
    } else BoxWithConstraints(Modifier.fillMaxSize()) {
      val width = maxWidth
      LazyRow(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = if (width > 124.dp * plants.size + 24.dp) Arrangement.Center else Arrangement.Start) {
        itemsIndexed(plants, key = { _, p -> p.deckId }) { i, p -> PlantSpot(p, i, pending, collects + if (p.deckId in grown) 1 else 0, { tap(p) }, collect) }
      }
    }
    // A planted rare seed still counts: the level never drops for using one
    val (level, progress) = Grove.level(plants, g.seeds + g.speciesOverrides.size)
    Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
      val name = L("groveLevel", "n" to level)
      Row(Modifier.background(C.surface.copy(alpha = 0.88f), CircleShape).padding(start = 5.dp, end = 14.dp, top = 5.dp, bottom = 5.dp).clearAndSetSemantics { contentDescription = name }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Ring(progress, 32.dp, 3.5.dp) { Text("$level", style = T.footBold, color = C.text) }
        Text(name, style = T.subBold, color = C.text)
      }
      Row(Modifier.background(C.surface.copy(alpha = 0.88f), CircleShape).padding(horizontal = 14.dp, vertical = 9.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        val shown by animateIntAsState(g.dew, tween(600), label = "dew")
        Icon(Icons.Rounded.WaterDrop, null, Modifier.size(20.dp), C.info); Text(number(shown), style = T.head, color = C.text)
      }
    }
    if (collects > 0) key(collects) {
      val a = remember { Animatable(0f) }
      LaunchedEffect(Unit) { a.animateTo(1f, tween(1300)) }
      if (a.value < 1f) Row(Modifier.align(Alignment.Center).graphicsLayer { translationY = (20 - 100 * a.value) * density; alpha = ((1 - a.value) * 2.5f).coerceIn(0f, 1f) }.clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.WaterDrop, null, tint = C.info); Text("+$last", style = T.title2, color = C.info)
      }
    }
  }
}

private fun drop(r: Rect) = Path().apply {
  val w = r.width; val h = r.height; val mx = r.center.x
  moveTo(mx, r.top)
  cubicTo(mx + w * 0.12f, r.top + h * 0.2f, r.right, r.top + h * 0.42f, r.right, r.top + h * 0.66f)
  arcTo(Rect(r.left, r.top + h * 0.66f - w / 2, r.right, r.top + h * 0.66f + w / 2), 0f, 180f, false)
  cubicTo(r.left, r.top + h * 0.42f, mx - w * 0.12f, r.top + h * 0.2f, mx, r.top)
  close()
}

@Composable
private fun Drop(modifier: Modifier, full: Boolean) {
  val tint = C.info
  // Flat and in two tones, like the plants; a pale one is thirst
  Canvas(modifier) {
    val p = drop(Rect(2f, 2f, size.width - 2, size.height * 0.94f))
    drawPath(p, tint.copy(alpha = if (full) 0.85f else 0.35f))
    if (full) {
      clipRect(left = size.width / 2) { drawPath(p, Color.Black.copy(alpha = 0.14f)) }
      drawRoundRect(Color.White.copy(alpha = 0.65f), Offset(size.width * 0.26f, size.height * 0.46f), Size(size.width * 0.13f, size.height * 0.24f), CornerRadius(size.width * 0.07f))
    }
  }
}

/** One plant with a bubble over it: dew to tap, water it needs, or sleep while it rests. */
@Composable
private fun PlantSpot(p: Plant, i: Int, pending: Int, hop: Int, tap: () -> Unit, collect: () -> Unit) {
  val store = LocalApp.current.store
  val still = reduceMotion
  val dewy = !p.resting && p.stage > Grove.Stage.SEED
  val species = store.species(p.deckId)
  val rise = remember { Animatable(if (still) 1f else 0f) }
  LaunchedEffect(Unit) { delay(120L + min(i, 8) * 70); rise.animateTo(1f, spring(0.65f, 220f)) }
  val jump = remember { Animatable(1f) }
  LaunchedEffect(hop) { if (hop > 0 && dewy && !still) { jump.animateTo(0.93f, tween(110)); jump.animateTo(1f, spring(0.4f, 420f)) } }
  val bob = if (still) 0f else rememberInfiniteTransition(label = "bob").animateFloat(1f, -4f, infiniteRepeatable(tween(1300, i % 4 * 200, FastOutSlowInEasing), RepeatMode.Reverse), label = "bob").value
  val spoken = "${p.deckName}, ${L(if (p.resting) "groveResting" else p.stage.labelKey)}" + if (p.dueCount > 0) ", " + L("groveDueToWater", "n" to p.dueCount) else ""
  Column(Modifier.width(124.dp).clickable(remember { MutableInteractionSource() }, null, onClick = tap).clearAndSetSemantics { contentDescription = spoken; role = Role.Button; onClick { tap(); true } }.padding(bottom = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Box(Modifier.size(124.dp, 158.dp), Alignment.TopCenter) {
      PlantInPot(p, species, store.planter(p.deckId), Modifier.fillMaxSize().padding(top = 22.dp).graphicsLayer {
        transformOrigin = TransformOrigin(0.5f, 1f)
        val r = 0.5f + 0.5f * rise.value
        scaleX = r * (2 - jump.value); scaleY = r * jump.value; alpha = rise.value.coerceIn(0f, 1f)
      }, i * 1.7f)
      val (x, y) = if (p.stage < Grove.Stage.YOUNG_TREE) 30 to 4 else when (species) { Grove.Species.BUSH -> 46 to 70; Grove.Species.CACTUS, Grove.Species.FLOWER -> 44 to 40; else -> 48 to 6 }
      Box(Modifier.offset(x.dp, (y + bob).dp)) {
        if (p.resting) Text("z z", style = T.smallBold.copy(fontStyle = FontStyle.Italic), color = C.subtle)
        else if (p.dueCount > 0 && !(dewy && pending > 0)) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) { Drop(Modifier.size(11.dp, 15.dp), false); Text("${p.dueCount}", style = T.smallBold, color = C.info) }
        androidx.compose.animation.AnimatedVisibility(dewy && pending > 0, enter = scaleIn() + fadeIn(), exit = slideOutVertically(tween(350)) { -it * 2 } + scaleOut(tween(350), 0.4f) + fadeOut(tween(350))) {
          Box(Modifier.size(48.dp).clickable(remember { MutableInteractionSource() }, null, onClick = collect), Alignment.TopCenter) { Drop(Modifier.size(20.dp, 27.dp), true) }
        }
      }
    }
    Text(p.deckName, Modifier.padding(top = 4.dp, start = 6.dp, end = 6.dp).background(C.surface.copy(alpha = 0.72f), CircleShape).padding(horizontal = 8.dp, vertical = 2.dp), style = T.smallBold, color = C.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Bar(p.maturity.toFloat(), Modifier.padding(top = 5.dp).width(54.dp), 4.dp, if (p.resting) C.subtle else C.sprig)
  }
}

@Composable
private fun CollectBar(pending: Int, rate: Double, collect: () -> Unit) {
  val store = LocalApp.current.store
  val g = store.grove
  var line = L("groveRatePerHour", "n" to rate.roundToInt())
  val streak = Grove.streakMultiplier(store.stats.liveStreak())
  if (streak > 1) line += L("groveStreakMultiplier", "n" to number(streak))
  if (g.boostActive()) line += L("groveSunMinutesLeft", "n" to Duration.between(Instant.now(), g.boostUntil).toMinutes() + 1)
  if (g.seeds > 0) line += plural(g.seeds, "groveSeedCountOne", "groveSeedCountMany")
  RowOrColumn(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) { m ->
    Column(m) { Text(if (pending > 0) L("groveDewReady", "n" to pending) else L("groveNothingToCollect"), style = T.head, color = C.text); Text(line, style = T.sub, color = C.subtle) }
    if (pending > 0) DewButton("+$pending", L("groveCollectAll", "n" to pending), collect)
  }
}

/** The button beside the text, or under it when the text is very large. */
@Composable
private fun RowOrColumn(modifier: Modifier = Modifier, content: @Composable (Modifier) -> Unit) {
  if (hugeText()) Column(modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) { content(Modifier.fillMaxWidth()) }
  else Row(modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { content(Modifier.weight(1f)) }
}

@Composable
private fun DewButton(text: String, label: String, onClick: () -> Unit) =
  Button(onClick, Modifier.heightIn(min = 48.dp).semantics { contentDescription = label }, colors = ButtonDefaults.buttonColors(C.info, if (C.dark) Color(0xFF00222E) else Color.White), contentPadding = PaddingValues(horizontal = 16.dp)) {
    Icon(Icons.Rounded.WaterDrop, null, Modifier.size(18.dp)); Spacer(Modifier.width(5.dp)); Text(text, style = T.head)
  }

@Composable
private fun Quests(plants: List<Plant>, claimed: (Int) -> Unit) {
  val app = LocalApp.current
  val quests = app.store.quests(plants)
  Section(L("groveQuests")) {
    Group(footer = if (quests.all { it.claimed }) L("groveQuestsTomorrow") else null) {
      quests.forEachIndexed { i, q ->
        if (i > 0) Line(74.dp)
        RowOrColumn(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) { m ->
          Row(m, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Box(Modifier.graphicsLayer { alpha = if (q.claimed) 0.5f else 1f }) { IconBadge(when (q.id) { "review" -> Icons.Rounded.Style; "water" -> Icons.Rounded.Yard; else -> Icons.Rounded.WaterDrop }, 42.dp) }
            Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
              Text(q.title, style = T.bodyBold, color = if (q.claimed) C.subtle else C.text)
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Bar(q.progress.toFloat() / q.goal.coerceAtLeast(1), Modifier.weight(1f), 6.dp); Text("${q.progress}/${q.goal}", style = T.smallBold, color = C.subtle) }
            }
          }
          when {
            q.claimed -> Icon(Icons.Rounded.CheckCircle, null, Modifier.size(28.dp), C.sprig)
            q.done -> DewButton("${q.reward}", "${L("groveClaim")} ${q.reward}") { val n = app.store.claimQuest(q.id); if (n > 0) { app.haptics.play(Haptics.Event.COLLECT); claimed(n) } }
            else -> Pill("${q.reward}", C.info, icon = Icons.Rounded.WaterDrop)
          }
        }
      }
    }
  }
}

@Composable
private fun ShopRow(icon: ImageVector, tint: Color, title: String, sub: String, price: Int, dew: Int, until: Instant?, buy: () -> Unit) {
  RowOrColumn(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) { m ->
    Row(m, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
      IconBadge(icon, 42.dp, tint, tint.copy(alpha = 0.14f))
      Column(Modifier.weight(1f)) { Text(title, style = T.bodyBold, color = C.text); Text(sub, style = T.foot, color = C.subtle) }
    }
    if (until != null) {
      var left by remember(until) { mutableLongStateOf(Duration.between(Instant.now(), until).seconds) }
      LaunchedEffect(until) { while (left > 0) { delay(1000); left = Duration.between(Instant.now(), until).seconds } }
      Pill(clock(left.toDouble()), tint, icon = Icons.Rounded.Schedule, style = T.subBold)
    } else FilledTonalButton(buy, Modifier.heightIn(min = 48.dp).semantics { contentDescription = "$title, ${number(price)}" }, colors = ButtonDefaults.filledTonalButtonColors(if (dew >= price) C.info.copy(alpha = 0.14f) else C.fill, if (dew >= price) C.info else C.subtle), contentPadding = PaddingValues(horizontal = 14.dp)) {
      Icon(Icons.Rounded.WaterDrop, null, Modifier.size(17.dp)); Spacer(Modifier.width(4.dp)); Text(number(price), style = T.subBold)
    }
  }
}

@Composable
private fun DecorationTile(d: Grove.Decoration, modifier: Modifier, tap: () -> Unit) {
  val g = LocalApp.current.store.grove
  val owned = d.id in g.ownedDecorations; val shown = d.id in g.shownDecorations
  Row(modifier.clip(RoundedCornerShape(20.dp)).press(onClick = tap).background(C.surface).semantics { selected = owned && shown }.padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    Box(Modifier.size(46.dp).background(C.sprigFill, RoundedCornerShape(14.dp)).padding(6.dp).graphicsLayer { alpha = if (owned && !shown) 0.5f else 1f }) { DecorationIcon(d, Modifier.fillMaxSize()) }
    Column(Modifier.weight(1f)) {
      Text(L(d.nameKey), style = T.subBold, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
      if (owned) Text(L(if (shown) "groveShown" else "groveHidden"), style = T.small, color = if (shown) C.sprig else C.subtle)
      else Row(verticalAlignment = Alignment.CenterVertically) { val tint = if (g.dew >= d.price) C.info else C.subtle; Icon(Icons.Rounded.WaterDrop, null, Modifier.size(14.dp), tint); Text(number(d.price), style = T.smallBold, color = tint) }
    }
    if (owned) Icon(if (shown) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null, Modifier.size(20.dp), if (shown) C.sprig else C.subtle)
  }
}

/** One plant close up: how it has grown, what comes next, its pot, and the way to its deck. */
@Composable
private fun PlantSheet(p: Plant, close: () -> Unit) {
  val app = LocalApp.current
  val store = app.store
  val nav = LocalNav.current
  var message by remember { mutableStateOf<String?>(null) }
  var changes by remember { mutableIntStateOf(0) }
  val species = store.species(p.deckId)
  val deck = store.deck(p.deckId) ?: return
  Sheet(close) {
    Text(p.deckName, Modifier.fillMaxWidth(), style = T.title2, color = C.text, textAlign = TextAlign.Center)
    val bounce = remember { Animatable(1f) }
    val still = reduceMotion
    LaunchedEffect(changes) { if (changes > 0 && !still) { bounce.animateTo(0.9f, tween(100)); bounce.animateTo(1f, spring(0.4f, 400f)) } }
    Box(Modifier.fillMaxWidth().height(230.dp).clip(RoundedCornerShape(Dim.card)), Alignment.BottomCenter) {
      GardenBackdrop(Modifier.fillMaxSize(), store.grove.boostActive(), store.grove.shownDecorations.toSet(), 36.dp, ambient = true)
      PlantInPot(p, species, store.planter(p.deckId), Modifier.padding(bottom = 14.dp).size(170.dp, 196.dp).graphicsLayer { transformOrigin = TransformOrigin(0.5f, 1f); scaleX = bounce.value; scaleY = bounce.value })
    }
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
      Text(L(if (p.resting) "groveResting" else p.stage.labelKey), style = T.title2, color = C.text)
      val next = Grove.nextStage(p.stage)
      Text(when { p.resting -> L("groveRestingHint"); p.stage == Grove.Stage.SEED -> L("groveNextStageSeed"); next == null -> L("groveFullyMatureHint"); else -> L("groveNextStage", "stage" to L(next.first.labelKey), "pct" to (next.second * 100).toInt()) }, style = T.sub, color = C.subtle, textAlign = TextAlign.Center)
    }
    val stageName = L(p.stage.labelKey)
    Row(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = stageName }, Arrangement.spacedBy(4.dp)) {
      for (s in Grove.Stage.entries) {
        val now = s == p.stage
        PlantArt(s, species, Modifier.weight(1f).height(66.dp).then(if (now) Modifier.background(C.surface, RoundedCornerShape(14.dp)).border(1.5.dp, C.sprig.copy(alpha = 0.35f), RoundedCornerShape(14.dp)) else Modifier).padding(4.dp), true, resting = s > p.stage, animated = false)
      }
    }
    if (p.dueCount > 0) PrimaryButton(L("groveWaterIt", "n" to p.dueCount), icon = Icons.Rounded.WaterDrop) { close(); app.study = StudyRequest(StudyRequest.Kind.SWIPE, p.deckId, false) }
    else QuietButton(L("groveStudy"), icon = Icons.Rounded.Style) { close(); app.study = StudyRequest(StudyRequest.Kind.SWIPE, p.deckId) }
    Group {
      ListRow(L("groveMaturity"), value = L("groveMaturityValue", "pct" to (p.maturity * 100).toInt(), "mature" to p.mature, "total" to p.total)); Line()
      ListRow(L("groveReviewed"), value = L("groveCardsOfTotal", "n" to p.reviewed, "total" to p.total)); Line()
      ListRow(L("groveDueNow"), value = "${p.dueCount}")
      deck.examPlan(store.summary(deck.id))?.daysLeft?.takeIf { it >= 0 }?.let { Line(); ListRow(L("groveExam"), value = if (it == 0) L("groveToday") else plural(it, "groveInDaysOne", "groveInDays")) }
      Line(); ListRow(L("groveKind"), value = L(species.nameKey), end = if (species.isRare) ({ Pill(L("groveRare"), if (species == Grove.Species.MAPLE) C.streak else C.sprig) }) else null)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(L("grovePlanters"), Modifier.padding(start = 18.dp), style = T.subBold, color = C.subtle)
      val owned = store.grove.ownedPlanters[p.deckId].orEmpty()
      Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(Dim.card)).background(C.surface).horizontalScroll(rememberScrollState()).padding(12.dp), Arrangement.spacedBy(10.dp)) {
        for (pot in listOf<Grove.Planter?>(null) + Grove.Planter.entries) {
          val on = store.planter(p.deckId) == pot; val mine = pot == null || pot.ordinal in owned
          Column(Modifier.press { if (store.choosePlanter(pot, p.deckId) == ShopResult.OK) { app.haptics.play(if (mine) Haptics.Event.SELECT else Haptics.Event.COLLECT); message = null; changes++ } else { app.haptics.play(Haptics.Event.WRONG); message = L("groveNotEnoughDew") } }
            .background(if (on) C.sprigFill else C.fill.copy(alpha = 0.5f), RoundedCornerShape(16.dp)).border(1.5.dp, if (on) C.sprig.copy(alpha = 0.35f) else Color.Transparent, RoundedCornerShape(16.dp)).semantics(mergeDescendants = true) { selected = on }.widthIn(min = 84.dp).padding(horizontal = 8.dp, vertical = 12.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
            Box(Modifier.size(52.dp, 30.dp), Alignment.Center) { if (pot != null) PlanterArt(pot, Modifier.fillMaxSize()) else Icon(Icons.Rounded.Block, null, tint = C.subtle) }
            Text(if (pot == null) L("groveNoPot") else L(pot.nameKey), style = T.smallBold, color = C.text)
            if (mine) Icon(if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null, Modifier.size(16.dp), if (on) C.sprig else C.subtle)
            else Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.WaterDrop, null, Modifier.size(13.dp), C.info); Text(number(pot!!.price), style = T.smallBold, color = C.info) }
          }
        }
      }
      message?.let { Text(it, Modifier.padding(start = 18.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = T.foot, color = C.danger) }
    }
    if (store.grove.seeds > 0 && !species.isRare) Group(header = L("grovePlantASeed", "n" to store.grove.seeds), footer = L("grovePlantRareFooter")) {
      Grove.Species.rare.forEachIndexed { i, s ->
        if (i > 0) Line(74.dp)
        ListRowFrame(onClick = { if (store.plantRareSeed(s, p.deckId)) { app.haptics.play(Haptics.Event.LEVEL_UP); changes++ } }) { PlantArt(Grove.Stage.FLOURISHING, s, Modifier.size(42.dp, 50.dp), true, animated = false); Text(L("grovePlantRare", "name" to L(s.nameKey)), Modifier.weight(1f), style = T.body, color = C.text) }
      }
    }
    if (p.stage == Grove.Stage.BLOSSOMING) {
      val days = store.daysUntilHarvest(p)
      QuietButton(L("groveHarvestSeed"), icon = Icons.Rounded.Spa, enabled = store.canHarvest(p)) { store.harvest(p); app.haptics.play(Haptics.Event.ACHIEVEMENT); close() }
      if (days != null) Text(plural(days, "groveNextHarvestOne", "groveNextHarvest"), Modifier.fillMaxWidth(), style = T.foot, color = C.subtle, textAlign = TextAlign.Center)
    }
    QuietButton(L("groveOpenDeck"), icon = Icons.Rounded.CollectionsBookmark) { close(); nav.go("deck/${p.deckId}") }
  }
}
