package com.mousewerk.sprig.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.domain.Achievement
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.News
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.sin

private val pages = listOf("Welcome", "Study", "Library", "Focus", "Progress", "Discord")

/** The first minutes with Sprig, also replayed from Settings: every page shows a small living piece of the app. */
@Composable
fun Onboarding(done: (() -> Unit)? = null) {
  val app = LocalApp.current
  val pager = rememberPagerState { pages.size }
  val scope = rememberCoroutineScope()
  val still = reduceMotion
  val finish = { app.prefs.set(Prefs.NEWS_SEEN, News.EDITION); app.prefs.set(Prefs.ONBOARDED, true); done?.invoke(); Unit }
  val last = pager.currentPage == pages.lastIndex
  BackHandler(pager.currentPage > 0) { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }
  Column(Modifier.fillMaxSize().background(C.screen).systemBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
    Row(Modifier.widthIn(max = 720.dp).fillMaxWidth().height(56.dp).padding(horizontal = 16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
      Text("${pager.currentPage + 1} / ${pages.size}", Modifier.padding(start = 8.dp), style = T.footBold, color = C.subtle)
      if (!last) TextButton(finish) { Text(L("onboardSkip"), style = T.subBold, color = C.subtle) }
    }
    HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { i ->
      val active = pager.settledPage == i
      val scene: @Composable () -> Unit = { Box(Modifier.clearAndSetSemantics { }.graphicsLayer { val f = if (pager.currentPage == i) kotlin.math.abs(pager.currentPageOffsetFraction) else 1f; alpha = 1f - f * 0.6f }) { when (i) { 0 -> Welcome(); 1 -> Study(active && !still); 2 -> Library(active, active && !still); 3 -> Focus(active && !still); 4 -> Progress(active); else -> Community() } } }
      val words: @Composable () -> Unit = {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
          Text(L("onboard${pages[i]}Title"), Modifier.semantics { heading() }, style = T.large, color = C.text, textAlign = TextAlign.Center)
          Text(L("onboard${pages[i]}Body"), Modifier.widthIn(max = 440.dp), style = T.body, color = C.subtle, textAlign = TextAlign.Center)
          if (i == pages.lastIndex) { val c = LocalContext.current; QuietButton(L("onboardJoinDiscordButton"), icon = Icons.Rounded.Forum) { c.browse(Links.DISCORD) } }
        }
      }
      BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight * 1.2f) Row(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(32.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) { Box(Modifier.weight(1f), Alignment.Center) { scene() }; Box(Modifier.weight(1f)) { words() } }
        else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(horizontal = 28.dp, vertical = 16.dp), Arrangement.spacedBy(36.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) { scene(); words() }
      }
    }
    Row(Modifier.padding(vertical = 18.dp).clearAndSetSemantics { }, Arrangement.spacedBy(8.dp)) {
      for (i in pages.indices) {
        val on = pager.currentPage == i
        val w by animateDpAsState(if (on) 24.dp else 8.dp, label = "dot"); val color by animateColorAsState(if (on) C.sprig else C.track, label = "dot")
        Box(Modifier.size(w, 8.dp).background(color, CircleShape))
      }
    }
    PrimaryButton(L(if (last) "onboardGetStarted" else "onboardNext"), Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 20.dp)) {
      if (last) finish() else scope.launch { if (still) pager.scrollToPage(pager.currentPage + 1) else pager.animateScrollToPage(pager.currentPage + 1) }
    }
  }
}

@Composable
private fun Tag(icon: ImageVector, text: String, modifier: Modifier = Modifier) = Row(modifier.background(C.sprigFill, CircleShape).padding(horizontal = 14.dp, vertical = 9.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
  Icon(icon, null, Modifier.size(18.dp), C.sprig); Text(text, style = T.subBold, color = C.text, maxLines = 1)
}
@Composable private fun Strip(width: Dp) = Box(Modifier.size(width, 9.dp).background(C.fill, CircleShape))
@Composable
private fun Panel(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
  Box(modifier.shadow(14.dp, RoundedCornerShape(24.dp), ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.25f)).background(C.surface, RoundedCornerShape(24.dp))) { content() }

@Composable
private fun Welcome() {
  val still = reduceMotion
  val grow = remember { Animatable(if (still) 1f else 0.1f) }
  LaunchedEffect(Unit) { delay(250); grow.animateTo(1f, spring(0.6f, 40f)) }
  Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(28.dp)) {
    Box(Modifier.shadow(22.dp, RoundedCornerShape(31.dp), ambientColor = Color(0xFF2E5C4E), spotColor = Color(0xFF2E5C4E))) { SprigMark(136.dp, grow.value) }
    val tags = listOf(Icons.Rounded.Style to L("cards"), Icons.Rounded.PictureAsPdf to L("pdfs"), Icons.Rounded.MusicNote to L("audio"), Icons.Rounded.Eco to L("onboardFocus"))
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
      tags.chunked(2).forEachIndexed { r, row -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { row.forEachIndexed { i, (icon, text) ->
        val a = remember { Animatable(if (still) 1f else 0f) }
        LaunchedEffect(Unit) { delay(700L + (r * 2 + i) * 90); a.animateTo(1f, spring(0.7f, 200f)) }
        Tag(icon, text, Modifier.graphicsLayer { alpha = a.value; translationY = (1 - a.value) * 12.dp.toPx() })
      } } }
    }
  }
}

@Composable
private fun Study(moves: Boolean) {
  val side = remember { Animatable(0f) }
  LaunchedEffect(moves) { side.snapTo(0f); if (moves) while (true) { for (to in listOf(1f, 0f, -1f, 0f)) { delay(if (to == 0f) 550 else 900); side.animateTo(to, tween(if (to == 0f) 500 else 800, easing = FastOutSlowInEasing)) } } }
  Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(30.dp)) {
    Box(contentAlignment = Alignment.Center) {
      Panel(Modifier.graphicsLayer { rotationZ = 5f; translationX = 8.dp.toPx(); alpha = 0.55f }) { Spacer(Modifier.size(240.dp, 180.dp)) }
      Panel(Modifier.graphicsLayer { rotationZ = side.value * 8; translationX = side.value * 52.dp.toPx() }) {
        Column(Modifier.clip(RoundedCornerShape(24.dp)).background((if (side.value > 0) C.sprig else C.danger).copy(alpha = kotlin.math.abs(side.value) * 0.12f)).size(240.dp, 180.dp).padding(18.dp), Arrangement.SpaceEvenly, Alignment.CenterHorizontally) {
          Text(L("onboardQuestion"), style = T.smallBold, color = C.subtle)
          Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) { Strip(150.dp); Strip(96.dp) }
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Pill(L("onboardAgain"), C.danger, icon = Icons.Rounded.Close, modifier = Modifier.graphicsLayer { val s = 1 + 0.14f * (-side.value).coerceAtLeast(0f); scaleX = s; scaleY = s })
            Pill(L("onboardGotIt"), C.sprig, icon = Icons.Rounded.Check, modifier = Modifier.graphicsLayer { val s = 1 + 0.14f * side.value.coerceAtLeast(0f); scaleX = s; scaleY = s })
          }
        }
      }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Tag(Icons.Rounded.Quiz, L("onboardQuiz")); Tag(Icons.Rounded.Keyboard, L("onboardType")); Tag(Icons.Rounded.SwipeVertical, L("onboardFeed")) }
  }
}

@Composable
private fun Library(active: Boolean, moves: Boolean) {
  val read by animateFloatAsState(if (active) 0.62f else 0.12f, tween(1400, 300), label = "read")
  Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
    Column(Modifier.width(290.dp), Arrangement.spacedBy(12.dp)) {
      Panel { Row(Modifier.fillMaxWidth().padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { IconBadge(Icons.Rounded.Description, 44.dp); Column(verticalArrangement = Arrangement.spacedBy(9.dp)) { Strip(120.dp); Bar(read) } } }
      Panel { Row(Modifier.fillMaxWidth().padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        IconBadge(Icons.Rounded.MusicNote, 44.dp)
        val time = seconds(moves); val on = C.sprig; val off = C.track
        Canvas(Modifier.weight(1f).height(30.dp)) { val step = size.width / 18; for (i in 0 until 18) { val rest = 0.5f + 0.5f * sin(i * 1.7f); val h = size.height * (0.2f + 0.8f * rest * (if (moves) 0.6f + 0.4f * sin(time.floatValue * 4 + i * 0.9f) else 1f)); drawRoundRect(if (i < 11) on else off, Offset(i * step, (size.height - h) / 2), Size(step * 0.5f, h), CornerRadius(step)) } }
        Box(Modifier.size(34.dp).background(C.sprig, CircleShape), Alignment.Center) { Icon(Icons.Rounded.Pause, null, Modifier.size(20.dp), C.onSprig) }
      } }
    }
    Tag(Icons.Rounded.Wifi, L("onboardDropFiles"))
  }
}

/** Seconds since the scene became visible, for drawing. */
@Composable
private fun seconds(runs: Boolean): MutableFloatState {
  val t = remember { mutableFloatStateOf(0f) }
  LaunchedEffect(runs) { if (runs) { val from = withFrameNanos { it }; while (true) withFrameNanos { t.floatValue = (it - from) / 1e9f } } }
  return t
}

@Composable
private fun Focus(moves: Boolean) {
  val t = seconds(moves)
  val progress by remember(moves) { derivedStateOf { if (moves) ((t.floatValue % 12.6f) / 10f).coerceAtMost(1f) else 0.8f } }
  Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
    Box {
      FocusGarden(progress, Modifier.size(290.dp, 210.dp).clip(RoundedCornerShape(28.dp)))
      val left = (1500 * (1 - progress)).toInt()
      Text("%d:%02d".format(java.util.Locale.ROOT, left / 60, left % 60), Modifier.align(Alignment.TopEnd).padding(12.dp).background(C.surface.copy(alpha = 0.9f), CircleShape).padding(horizontal = 12.dp, vertical = 6.dp), style = T.subBold, color = C.text)
    }
    Tag(Icons.Rounded.Headphones, L("onboardAmbientSounds"))
  }
}

@Composable
private fun Progress(active: Boolean) {
  val xp by animateFloatAsState(if (active) 0.68f else 0.05f, tween(1200, 250), label = "xp")
  val days by animateFloatAsState(if (active) 14f else 0f, tween(1100, 300, LinearEasing), label = "days")
  Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
    Panel(Modifier.width(290.dp)) {
      Column(Modifier.padding(18.dp), Arrangement.spacedBy(15.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.LocalFireDepartment, null, tint = C.streak); Text(L("onboardDayStreakSample"), Modifier.weight(1f), style = T.head, color = C.text); Icon(Icons.Rounded.AcUnit, null, Modifier.size(18.dp), C.info); Text("2", style = T.sub, color = C.subtle) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.Bolt, null, tint = C.sprig); Text(L("onboardLevelSample"), style = T.head, color = C.text); Text(L("onboardScholarSample"), style = T.sub, color = C.subtle) }
        Bar(xp)
        val heat = C.heat
        Canvas(Modifier.fillMaxWidth().height(72.dp)) { val c = (size.width + 4.dp.toPx()) / 14 - 4.dp.toPx(); val step = c + 4.dp.toPx()
          for (w in 0 until 14) for (d in 0 until 4) { val level = ((w * 5 + (w * 7 + d * 11) % 23) / 17).coerceIn(0, 4); drawRoundRect(heat[if (w < days) level else 0], Offset(w * step, d * step), Size(c, c), CornerRadius(3.5.dp.toPx())) } }
      }
    }
    Tag(Icons.Rounded.EmojiEvents, L("onboardAchievementsSample", "n" to Achievement.all.size))
  }
}

@Composable
private fun Community() = Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
  Panel { Box(Modifier.padding(horizontal = 64.dp, vertical = 36.dp)) { IconBadge(Icons.Rounded.Forum, 84.dp) } }
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Tag(Icons.Rounded.Group, L("onboardStudyTogether")); Tag(Icons.Rounded.BugReport, L("onboardGetHelp")) }
}
