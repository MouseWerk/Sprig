package com.mousewerk.sprig.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.drawBehind
import kotlin.math.roundToInt
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mousewerk.sprig.app.*
import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import kotlin.math.PI
import kotlin.math.sin

const val AUDIO_SORT = "pref.audioSort"

/** Audio files with folders; on wide screens the player stands beside them. */
@Composable
fun AudioScreen(folder: String?) {
  val app = LocalApp.current
  val store = app.store
  val nav = LocalNav.current
  var query by rememberSaveable { mutableStateOf("") }
  var mixer by remember { mutableStateOf(false) }
  val pick = remember { Picking() }
  var newFolder by remember { mutableStateOf(false) }
  val here = store.folders.firstOrNull { it.id == folder }
  if (folder != null && here == null) { Gone(); return }
  val sort = app.prefs.string(AUDIO_SORT)
  val q = query.trim()
  val tracks = sorted(store.tracks.filter { if (q.isEmpty()) it.folderId == folder else it.name.contains(q, true) }, sort, { it.name }, { it.createdAt })
  val folders = if (folder == null && q.isEmpty()) sorted(store.folders(FolderKind.AUDIO), sort, { it.name }, { it.createdAt }) else emptyList()
  Screen(here?.name ?: L("audioLibrary"), back = if (folder == null) null else ({ nav.popBackStack() }), large = folder == null && !isWide(), actions = {
    if (pick.on) TextButton({ pick.stop() }) { Text(L("swipeDone"), style = T.bodyBold, color = C.sprig) } else {
    SortButton(AUDIO_SORT)
    IconBtn(Icons.Rounded.Tune, L("a11yOpenSoundMixer")) { mixer = true }
    var menu by remember { mutableStateOf(false) }
    Box {
      IconBtn(Icons.Rounded.Add, L("a11yAddAudioFile")) { menu = true }
      Menu(menu, { menu = false }) {
        MenuItem(L("addAudio"), Icons.Rounded.AudioFile) { menu = false; app.pickInto(folder) }
        if (folder == null) MenuItem(L("newFolder"), Icons.Rounded.CreateNewFolder) { menu = false; newFolder = true }
        if (tracks.isNotEmpty()) MenuItem(L("select"), Icons.Rounded.Checklist) { menu = false; pick.start() }
        MenuItem(L("uploadTitle"), Icons.Rounded.Wifi) { menu = false; nav.go("upload") }
      }
    }
    }
  }, bottom = { PickingBar(pick, FolderKind.AUDIO, { ids, to -> ids.forEach { store.track(it)?.let { t -> store.save(t.copy(folderId = to)) } } }, { ids -> if (app.player.current?.id in ids) app.player.stop(); ids.forEach { store.track(it)?.let(store::delete) } }) }) { p ->
    Row(Modifier.fillMaxSize()) {
      LazyColumn(Modifier.weight(1f).fillMaxHeight().consumeWindowInsets(p).imePadding(), contentPadding = PaddingValues(Dim.gutter, p.calculateTopPadding() + 4.dp, Dim.gutter, p.calculateBottomPadding() + 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        val wide = Modifier.widthIn(max = Dim.readable)
        if (store.tracks.isNotEmpty()) item("search") { SearchField(query, { query = it }, L("audioSearchPrompt"), wide) }
        if (folders.isNotEmpty()) item("folders") {
          Group(wide, L("folders")) { folders.forEachIndexed { i, f -> if (i > 0) Line(76.dp); val n = store.tracks.count { it.folderId == f.id }; FolderRow(f, plural(n, "filesCountOne", "filesCountMany")) { nav.go("audio/${f.id}") } } }
        }
        if (tracks.isNotEmpty()) item("tracks") { Group(wide) { tracks.forEachIndexed { i, t -> if (i > 0) Line(76.dp); key(t.id) { TrackItem(t, pick) } } } }
        if (tracks.isEmpty() && folders.isEmpty()) item("empty") {
          if (q.isNotEmpty()) Empty(Icons.Rounded.SearchOff, L("decksNoResultsTitle"), L("decksNoResultsText", "query" to q), wide)
          else SCard(wide) { Empty(Icons.Rounded.Headphones, L("noAudioMessage"), L("audioEmptyText")) { PrimaryButton(L("addAudio"), Modifier.padding(top = 8.dp), Icons.Rounded.Add) { app.pickInto(folder) } } }
        }
      }
      if (isWide()) Box(Modifier.weight(1f).fillMaxHeight().padding(p).padding(end = Dim.gutter, bottom = 16.dp).clip(RoundedCornerShape(Dim.card)).background(C.surface), Alignment.Center) { NowPlaying {} }
    }
  }
  if (mixer) MixerSheet { mixer = false }
  if (newFolder) AskName(L("newFolder"), "", L("folderName"), L("create"), { newFolder = false }) { store.createFolder(it, FolderKind.AUDIO) }
}

@Composable
private fun TrackItem(t: Track, pick: Picking) {
  val app = LocalApp.current
  val store = app.store
  val current = app.player.current?.id == t.id
  var rename by remember { mutableStateOf(false) }
  var move by remember { mutableStateOf(false) }
  var delete by remember { mutableStateOf(false) }
  val failed = { app.notice = L("soundCouldNotPlay", "name" to trackName(t.name)) }
  val on = t.id in pick.ids
  ListRowFrame(Modifier.semantics { if (pick.on) selected = on }, onClick = { if (pick.on) pick.toggle(t.id) else if (!app.player.play(t, failed)) failed() }) {
    if (pick.on) PickMark(on)
    if (current && app.player.playing) Box(Modifier.size(44.dp).background(C.sprigFill, CircleShape), Alignment.Center) { Wave(Modifier.size(22.dp)) } else IconBadge(Icons.Rounded.MusicNote, 44.dp)
    Column(Modifier.weight(1f)) {
      Text(trackName(t.name), style = T.bodyBold, color = if (current) C.sprig else C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
      val at = if (current) app.player.position else t.position
      Text(if (t.duration <= 0) L("audioTrack") else if (at > 5) "${clock(at)} / ${clock(t.duration)}" else clock(t.duration), style = T.sub, color = C.subtle)
    }
    if (!pick.on) RowMenu { close ->
      MenuItem(L("edit"), Icons.Rounded.Edit) { close(); rename = true }
      MenuItem(L("moveToFolder"), Icons.AutoMirrored.Rounded.DriveFileMove) { close(); move = true }
      MenuItem(L("deleteAudio"), Icons.Rounded.Delete, danger = true) { close(); delete = true }
    }
  }
  if (rename) AskName(L("audioEditTitle"), t.name, L("audioName"), L("saveChanges"), { rename = false }) { store.track(t.id)?.let { now -> store.save(now.copy(name = it)) } }
  if (move) MoveSheet(store.folders(FolderKind.AUDIO), t.folderId, { move = false }) { store.track(t.id)?.let { now -> store.save(now.copy(folderId = it)) } }
  if (delete) Ask(L("deleteAudio"), trackName(t.name), L("delete"), true, { delete = false }) { if (current) app.player.stop(); app.haptics.play(Haptics.Event.DELETE); store.delete(t) }
}

/** Little bars that move while something plays. */
@Composable
fun Wave(modifier: Modifier, on: Boolean = true) {
  val tint = C.sprig
  val t = if (on && !reduceMotion) rememberInfiniteTransition(label = "wave").animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "wave").value else 0.6f
  Canvas(modifier) {
    val w = size.width / 9
    for (i in 0 until 5) { val h = size.height * (0.3f + 0.65f * ((sin(t + i * 1.3f) + 1) / 2)); drawRoundRect(tint, Offset(i * w * 2, (size.height - h) / 2), Size(w, h), CornerRadius(w / 2)) }
  }
}

@Composable
fun PlayerScreen() {
  val nav = LocalNav.current
  Screen(L("audioNowPlaying"), back = { nav.popBackStack() }, close = true) { p -> Box(Modifier.fillMaxSize().padding(p), Alignment.Center) { NowPlaying { nav.popBackStack() } } }
}

@Composable
private fun NowPlaying(closed: () -> Unit) {
  val app = LocalApp.current
  val player = app.player
  val t = player.track
  if (t == null) { Empty(Icons.Rounded.MusicNote, L("audioNowPlaying"), L(if (app.store.tracks.isEmpty()) "audioEmptyText" else "audioPickTrack")); return }
  Column(Modifier.widthIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(22.dp), Alignment.CenterHorizontally) {
    Box(Modifier.size(220.dp).background(C.sprigFill, RoundedCornerShape(40.dp)), Alignment.Center) { if (player.playing) Wave(Modifier.size(96.dp, 84.dp)) else Icon(Icons.Rounded.MusicNote, null, Modifier.size(84.dp), C.sprig) }
    Text(trackName(t.name), style = T.title2, color = C.text, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
    var scrub by remember { mutableStateOf<Float?>(null) }
    val length = player.length.toFloat().coerceAtLeast(1f)
    val label = L("a11ySeekPosition")
    Column {
      Slider(scrub ?: player.position.toFloat().coerceIn(0f, length), { scrub = it }, Modifier.semantics { contentDescription = label }, valueRange = 0f..length, onValueChangeFinished = { scrub?.let { player.seek(it.toDouble()) }; scrub = null })
      Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(clock((scrub ?: player.position.toFloat()).toDouble()), style = T.footBold, color = C.sprig); Text(clock(player.length), style = T.footBold, color = C.subtle) }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
      var open by remember { mutableStateOf(false) }
      val speed = L("a11yPlaybackSpeed", "n" to number(player.rate.toDouble()))
      Box(Modifier.width(64.dp)) {
        TextButton({ open = true }, Modifier.semantics { contentDescription = speed }, contentPadding = PaddingValues(6.dp)) { Text(number(player.rate.toDouble()) + "×", style = T.head) }
        Menu(open, { open = false }) { for (s in Player.SPEEDS) MenuItem(number(s.toDouble()) + "×", if (s == player.rate) Icons.Rounded.Check else null) { open = false; player.speed(s) } }
      }
      SkipButton(false) { player.back() }
      BigPlay(player.playing) { app.haptics.play(Haptics.Event.SELECT); player.toggle() }
      SkipButton(true) { player.on() }
      Spacer(Modifier.width(64.dp))
    }
    TextButton({ player.stop(); closed() }) { Icon(Icons.Rounded.Close, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)); Text(L("a11yClosePlayer"), style = T.subBold) }
  }
}

@Composable
private fun SkipButton(on: Boolean, skip: () -> Unit) {
  val label = L(if (on) "a11yForward15" else "a11yBack15")
  Box(Modifier.size(56.dp).clip(CircleShape).clickable(role = Role.Button, onClick = skip).clearAndSetSemantics { contentDescription = label; role = Role.Button; onClick { skip(); true } }, Alignment.Center) {
    Icon(Icons.Rounded.Replay, null, Modifier.size(38.dp).graphicsLayer { if (on) scaleX = -1f }, C.sprig)
    Text("15", Modifier.padding(top = 3.dp), style = T.smallBold.copy(fontSize = 10.sp), color = C.sprig)
  }
}

@Composable
private fun BigPlay(playing: Boolean, toggle: () -> Unit) = Box(Modifier.size(72.dp).press(onClick = toggle).background(C.sprig, CircleShape), Alignment.Center) {
  Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, L(if (playing) "a11yPause" else "a11yPlay"), Modifier.size(38.dp), C.onSprig)
}

/** The bar above the tabs while a track is loaded. */
@Composable
fun MiniPlayer(open: () -> Unit) {
  val player = LocalApp.current.player
  val t = player.track ?: return
  Column(Modifier.background(C.surface)) {
    LinearProgressIndicator({ (player.position / player.length.coerceAtLeast(1.0)).toFloat().coerceIn(0f, 1f) }, Modifier.fillMaxWidth().height(2.dp), color = C.sprig, trackColor = C.fill, drawStopIndicator = {})
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = L("audioNowPlaying"), onClick = open).padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 2.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
      Box(Modifier.size(36.dp).background(C.sprigFill, RoundedCornerShape(10.dp)), Alignment.Center) { Wave(Modifier.size(18.dp), player.playing) }
      Text(trackName(t.name), Modifier.weight(1f), style = T.subBold, color = C.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
      IconBtn(if (player.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, L(if (player.playing) "a11yPause" else "a11yPlay"), tint = C.sprig) { player.toggle() }
      IconBtn(Icons.Rounded.Close, L("a11yClosePlayer"), tint = C.subtle) { player.stop() }
    }
  }
}

private fun soundIcon(id: String): ImageVector = when (id) {
  "rain" -> Icons.Rounded.WaterDrop; "forest" -> Icons.Rounded.Park; "waves" -> Icons.Rounded.Waves; "wind" -> Icons.Rounded.Air
  "fire" -> Icons.Rounded.LocalFireDepartment; "birds" -> Icons.Rounded.FlutterDash; "river" -> Icons.Rounded.Water; else -> Icons.Rounded.Thunderstorm
}

/** Ambient sounds to blend under studying. */
@Composable
fun MixerSheet(close: () -> Unit) {
  val app = LocalApp.current
  val mixer = app.mixer
  Sheet(close) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) { Text(L("soundMixerTitle"), style = T.title2, color = C.text); Text(if (mixer.playing.isEmpty()) L("soundMixerHint") else L("soundMixerPlaying", "n" to mixer.playing.size), style = T.sub, color = C.subtle) }
      IconBtn(Icons.Rounded.Close, L("close"), onClick = close)
    }
    for (row in Mixer.sounds.chunked(if (hugeText()) 1 else 2)) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      for (s in row) {
        val on = s.id in mixer.playing
        val name = L(s.key)
        val label = L(if (on) "a11yStopSound" else "a11yPlaySound", "name" to name)
        val volume = L("a11yVolume") + ", " + name
        Column(Modifier.weight(1f).clip(RoundedCornerShape(22.dp)).background(if (on) C.sprigFill else C.surface)) {
          Row(Modifier.fillMaxWidth().clickable { app.haptics.play(Haptics.Event.SELECT); if (!mixer.toggle(s.id)) app.toast(L("soundCouldNotPlay", "name" to name)) }.semantics(mergeDescendants = true) { contentDescription = label; role = Role.Button; toggleableState = ToggleableState(on) }.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            IconBadge(soundIcon(s.id), 40.dp, if (on) C.onSprig else C.sprig, if (on) C.sprig else C.sprigFill)
            Text(name, Modifier.weight(1f), style = T.bodyBold, color = C.text, maxLines = 2)
            if (on) Wave(Modifier.size(16.dp))
          }
          Slider(mixer.volume(s.id), { mixer.volume(s.id, it) }, Modifier.padding(horizontal = 14.dp).semantics { contentDescription = volume })
        }
      }
    }
    QuietButton(L("soundStopAll"), icon = Icons.Rounded.Stop, danger = true, enabled = mixer.playing.isNotEmpty()) { mixer.stopAll() }
  }
}

/** The deck read aloud, for the bus, a walk or the kitchen. */
@Composable
fun ListenStudy(deck: Deck, close: () -> Unit) {
  val app = LocalApp.current
  val l = app.listener
  var due by remember { mutableStateOf(false) }
  LaunchedEffect(due) { l.load(deck, due); l.play() }
  DisposableEffect(Unit) { onDispose { l.stop() } }
  Screen(L("listenTitle"), back = close, close = true, subtitle = deck.name, actions = {
    RowMenu { done ->
      Text(L("listenPause"), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = T.footBold, color = C.subtle)
      for (n in listOf(2, 4, 6, 10)) MenuItem(L("listenPauseSeconds", "n" to n), if (app.prefs.int(Prefs.LISTEN_PAUSE) == n) Icons.Rounded.Check else null) { done(); app.prefs.set(Prefs.LISTEN_PAUSE, n) }
      HorizontalDivider(color = C.line)
      MenuItem(L("listenOnlyDue"), if (due) Icons.Rounded.Check else null) { done(); due = !due }
    }
  }) { p ->
    val item = l.item
    if (item == null) { Box(Modifier.fillMaxSize().padding(p), Alignment.Center) { Empty(Icons.Rounded.Headphones, L("listenNothing"), L("listenNothingText")) }; return@Screen }
    Column(Modifier.fillMaxSize().padding(p).padding(horizontal = 20.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
      Column(Modifier.widthIn(max = 640.dp).weight(1f), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
        Bar((if (l.finished) l.items.size else l.index).toFloat() / l.items.size, height = 5.dp)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(C.surface)) {
          // Long cards don't fit: what is being said comes into view
          val scroll = rememberScrollState()
          var answerAt by remember { mutableIntStateOf(0) }
          val answers = l.phase == Listener.Phase.ANSWER
          LaunchedEffect(l.index) { scroll.scrollTo(0) }
          LaunchedEffect(answers) { scroll.animateScrollTo(if (answers) (answerAt - 40).coerceAtLeast(0) else 0) }
          Column(Modifier.fillMaxWidth().verticalScroll(scroll).heightIn(min = maxHeight).padding(28.dp), Arrangement.spacedBy(22.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            ListenBadge(l.finished, l.phase == Listener.Phase.THINKING, l.playing, app.prefs.int(Prefs.LISTEN_PAUSE).coerceAtLeast(1))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
              Text(sideName("deckDetailsQuestionLabel"), style = T.footBold, color = C.sprig)
              Text(item.question, style = cardType.prompt, color = C.text, textAlign = TextAlign.Center)
            }
            Box(Modifier.size(44.dp, 4.dp).background(C.sprigFill, CircleShape))
            // Keeps its room, so the card doesn't jump when the answer comes
            val open = l.phase == Listener.Phase.ANSWER || l.finished
            val a by animateFloatAsState(if (open) 1f else 0f, tween(260), label = "answer")
            Text(item.answer, Modifier.onPlaced { answerAt = it.positionInParent().y.roundToInt() }.graphicsLayer { alpha = a }.then(if (open) Modifier else Modifier.clearAndSetSemantics { }), style = cardType.answer.copy(fontWeight = FontWeight.SemiBold), color = C.sprig, textAlign = TextAlign.Center)
            Text(if (l.finished) L("listenDone") else if (l.phase == Listener.Phase.THINKING) L("listenThink") else " ", style = T.sub, color = C.subtle)
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(26.dp), verticalAlignment = Alignment.CenterVertically) {
          FilledTonalIconButton({ app.haptics.play(Haptics.Event.SELECT); l.back() }, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipPrevious, L("listenPrevious")) }
          BigPlay(l.playing) { app.haptics.play(Haptics.Event.SELECT); l.toggle() }
          FilledTonalIconButton({ app.haptics.play(Haptics.Event.SELECT); l.on() }, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipNext, L("listenNext")) }
        }
        Text(L("listenLockHint"), style = T.foot, color = C.subtle, textAlign = TextAlign.Center)
      }
    }
  }
}

/** What is going on right now: moving sound bars while a voice speaks, and a ring that shows how much of the pause to think is left. */
@Composable
private fun ListenBadge(done: Boolean, thinking: Boolean, moving: Boolean, pause: Int) {
  val filled = remember { Animatable(0f) }
  val running = thinking && moving && !done
  LaunchedEffect(running) { filled.snapTo(0f); if (running) filled.animateTo(1f, tween(pause * 1000, easing = LinearEasing)) }
  val track = C.sprigFill; val tint = C.sprig
  Box(Modifier.size(128.dp).drawBehind {
    val w = 5.dp.toPx(); val at = Offset(w / 2, w / 2); val s = Size(size.width - w, size.height - w)
    drawCircle(track, size.minDimension / 2 - 9.dp.toPx())
    drawArc(track, 0f, 360f, false, at, s, style = Stroke(w))
    if (running && filled.value > 0.004f) drawArc(tint, -90f, 360 * filled.value, false, at, s, style = Stroke(w, cap = StrokeCap.Round))
  }, Alignment.Center) {
    if (done) Icon(Icons.Rounded.Check, null, Modifier.size(52.dp), tint)
    else if (thinking) Icon(Icons.Rounded.QuestionMark, null, Modifier.size(48.dp), tint)
    else Wave(Modifier.size(58.dp, 46.dp), moving)
  }
}
