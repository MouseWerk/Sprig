package com.mousewerk.sprig.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.mousewerk.sprig.app.FocusSession
import com.mousewerk.sprig.app.FocusSession.Phase
import com.mousewerk.sprig.app.Reminders
import com.mousewerk.sprig.domain.Grove
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.percentText

val focusOptions = listOf(15, 25, 45, 60)

/** A plant grows while you study away from the phone. */
@Composable
fun FocusScreen() {
  val app = LocalApp.current
  val f = app.focus
  val nav = LocalNav.current
  val toasts = remember { Toasts() }
  var mixer by remember { mutableStateOf(false) }
  var leave by remember { mutableStateOf(false) }
  val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
  LaunchedEffect(Unit) { if (f.phase == Phase.DONE || f.phase == Phase.WILTED) f.reset() }
  DisposableEffect(Unit) { f.onDone = { toasts.show(app, it) }; onDispose { f.onDone = {} } }
  LifecycleEventEffect(Lifecycle.Event.ON_STOP) { f.away() }
  LifecycleEventEffect(Lifecycle.Event.ON_START) { f.back() }
  if (f.phase == Phase.RUNNING || f.phase == Phase.BREAK) KeepAwake()
  val exit: () -> Unit = { if (f.active) leave = true else { f.reset(); nav.popBackStack() } }
  BackHandler(f.active) { leave = true }
  Screen(L("homeFocusSession"), back = exit, close = true, actions = { IconBtn(if (app.mixer.playing.isEmpty()) Icons.Rounded.MusicNote else Icons.AutoMirrored.Rounded.QueueMusic, L("a11yOpenSoundMixer")) { mixer = true } }) { p ->
    val scene: @Composable (Modifier) -> Unit = { m ->
      Column(m, Arrangement.spacedBy(14.dp)) {
        FocusScene(f, Modifier.fillMaxWidth().weight(1f))
        if (f.line != null) Bar(f.progress, height = 6.dp, color = if (f.phase == Phase.BREAK) C.info else C.sprig)
      }
    }
    val controls: @Composable ColumnScope.() -> Unit = {
      Text(when (f.phase) { Phase.SETUP -> L("focusSetupTitle"); Phase.RUNNING -> L("focusStayFocused"); Phase.PAUSED -> L("focusPaused"); Phase.DONE -> L("focusComplete", "xp" to f.xp); Phase.WILTED -> L("focusWilted"); Phase.BREAK -> L("liveBreakTitle") }, style = T.title2, color = C.text, textAlign = TextAlign.Center)
      f.line?.let { Text(it, style = TextStyle(fontSize = 56.sp, lineHeight = 62.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"), color = C.text, maxLines = 1) }
      when (f.phase) {
        Phase.SETUP -> Text(L("focusSetupSubtitle"), style = T.sub, color = C.subtle, textAlign = TextAlign.Center)
        Phase.DONE -> Text(L("focusBloomedSubtitle", "n" to f.minutes), style = T.sub, color = C.subtle, textAlign = TextAlign.Center)
        Phase.WILTED -> Text(L("focusWiltedSubtitle"), style = T.sub, color = C.subtle, textAlign = TextAlign.Center)
        else -> {}
      }
      if (f.phase == Phase.SETUP) Segments(focusOptions.map { it to L("settingsMinutesValue", "n" to it) }, f.minutes) { f.minutes = it }
      Spacer(Modifier.height(4.dp))
      when (f.phase) {
        Phase.SETUP -> PrimaryButton(L("focusStartFocusing")) {
          f.start()
          // The warning only helps if it can show, so the first session asks
          if (Build.VERSION.SDK_INT >= 33 && !Reminders.allowed(app.context)) runCatching { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
        Phase.RUNNING -> QuietButton(L("focusPause")) { f.pause() }
        Phase.PAUSED -> PrimaryButton(L("focusResume")) { f.resume() }
        Phase.DONE -> { PrimaryButton(L("focusTakeBreak", "n" to FocusSession.BREAK)) { f.rest() }; QuietButton(L("swipeDone")) { f.reset(); nav.popBackStack() } }
        Phase.WILTED -> PrimaryButton(L("focusTryAgain")) { f.reset() }
        Phase.BREAK -> QuietButton(L("focusSkipBreak")) { f.reset() }
      }
    }
    Box(Modifier.fillMaxSize().padding(p)) {
      BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp)) {
        if (maxWidth > maxHeight) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
          scene(Modifier.weight(1f).fillMaxHeight())
          Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally, controls)
        } else Column(Modifier.align(Alignment.TopCenter).widthIn(max = 640.dp).fillMaxSize(), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
          scene(Modifier.weight(1f))
          Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally, controls)
        }
      }
      Confetti(f.phase == Phase.DONE)
      toasts.View(Modifier.align(Alignment.TopCenter))
    }
  }
  if (mixer) MixerSheet { mixer = false }
  if (leave) Ask(L("focusGiveUpTitle"), L("focusGiveUpMessage"), L("focusGiveUp"), true, { leave = false }) { f.reset(); nav.popBackStack() }
}

/** The garden with the growing plant; it leans over and greys out when the session wilts. */
@Composable
private fun FocusScene(f: FocusSession, modifier: Modifier) {
  val still = reduceMotion
  val wilted = f.phase == Phase.WILTED
  val stage = when (f.phase) { Phase.SETUP -> Grove.Stage.SEED; Phase.DONE, Phase.BREAK -> Grove.Stage.BLOSSOMING; else -> plantStage(f.progress) }
  val name = L(when (f.phase) {
    Phase.WILTED -> "focusWilted"; Phase.DONE, Phase.BREAK -> "focusBloomed"
    else -> when (stage) { Grove.Stage.SEED, Grove.Stage.SPROUT -> "focusPlantSeedling"; Grove.Stage.SAPLING -> "focusPlantSprouting"; Grove.Stage.YOUNG_TREE -> "focusPlantGrowing"; else -> "focusPlantFlourishing" }
  })
  val percent = percentText((f.progress * 100).toInt())
  // Between two stages the plant keeps growing a little, so a long stage doesn't look frozen
  val limits = listOf(0f, 0.05f, 0.25f, 0.5f, 0.75f, 1f)
  val i = limits.indexOfLast { f.progress >= it }.coerceIn(0, 4)
  val within = ((f.progress - limits[i]) / (limits[i + 1] - limits[i])).coerceIn(0f, 1f)
  val grow by animateFloatAsState(if (f.phase == Phase.RUNNING || f.phase == Phase.PAUSED || wilted) 0.86f + 0.14f * within else 1f, tween(1000), label = "grow")
  val lean by animateFloatAsState(if (wilted) -8f else 0f, tween(if (still) 0 else 1400), label = "lean")
  Box(modifier.clip(RoundedCornerShape(Dim.card)).clearAndSetSemantics { contentDescription = name; stateDescription = percent }) {
    GardenBackdrop(Modifier.fillMaxSize(), ground = 56.dp, scale = 0.85f, skyInset = 36.dp, ambient = f.phase == Phase.RUNNING || f.phase == Phase.BREAK)
    if (wilted) Box(Modifier.fillMaxSize().background(C.screen.copy(alpha = 0.45f)))
    BoxWithConstraints(Modifier.fillMaxSize(), Alignment.BottomCenter) {
      val h = minOf(maxHeight * 0.72f, 300.dp)
      AnimatedContent(stage, Modifier.padding(bottom = 26.dp), transitionSpec = { (if (still) fadeIn() else scaleIn(tween(900), 0.82f, TransformOrigin(0.5f, 1f)) + fadeIn(tween(700))) togetherWith fadeOut(tween(500)) }, label = "stage") { s ->
        PlantArt(s, f.species, Modifier.size(h * 0.86f, h).graphicsLayer { transformOrigin = TransformOrigin(0.5f, 0.94f); scaleX = grow; scaleY = grow; rotationZ = lean }, resting = wilted, phase = 0.6f, animated = !wilted)
      }
    }
    Text(name, Modifier.padding(14.dp).background(C.surface.copy(alpha = 0.9f), CircleShape).padding(horizontal = 12.dp, vertical = 6.dp), style = T.subBold, color = if (wilted) C.subtle else C.sprig)
  }
}

/** The growing plant on its own, for the introduction. */
@Composable
fun FocusGarden(progress: Float, modifier: Modifier) = Box(modifier) {
  GardenBackdrop(Modifier.fillMaxSize(), ground = 44.dp, scale = 0.7f, skyInset = 0.dp)
  PlantArt(plantStage(progress), Grove.Species.entries.first(), Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp).size(138.dp, 160.dp), animated = true)
}
