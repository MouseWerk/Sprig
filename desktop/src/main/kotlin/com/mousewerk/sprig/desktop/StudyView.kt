package com.mousewerk.sprig.desktop

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.domain.*
import com.mousewerk.sprig.ui.C
import com.mousewerk.sprig.ui.Dim
import com.mousewerk.sprig.ui.T

@Composable
fun StudyView(place: Place.Study) {
  val app = LocalApp.current
  val request = place.rounds.first()
  val deck = app.store.deck(request.deckId)
  if (deck == null) { LaunchedEffect(Unit) { app.go(place.back) }; return }
  var attempt by remember(place) { mutableStateOf(request) }
  var times by remember(place) { mutableIntStateOf(0) }
  val round = remember(attempt, times) { Round(app.store, app.prefs, deck, attempt) }
  val focus = remember { FocusRequester() }
  fun close() = app.go(place.back)
  fun grade(g: Int) {
    if (!round.flipped) { round.flipped = true; return }
    val u = round.grade(g) ?: return
    if (u.leveledUp) app.say(L("focusLevelUp", "level" to u.newLevel, "rank" to L(Levels.rankKey(u.newLevel))))
    else if (u.freezeUsed) app.say(L("swipeFreezeUsed")) else if (u.freezeEarned) app.say(L("swipeFreezeEarned"))
  }
  LaunchedEffect(round) { runCatching { focus.requestFocus() } }

  Column(Modifier.fillMaxSize().focusRequester(focus).focusable().onPreviewKeyEvent { e ->
    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
    when (e.key) {
      Key.Escape -> { close(); true }
      Key.Z -> if (e.isCtrlPressed || e.isMetaPressed) { round.undo(); true } else false
      Key.Spacebar, Key.Enter -> if (round.item == null) false else { round.flipped = !round.flipped; true }
      Key.One, Key.NumPad1 -> { grade(Grade.AGAIN); true }
      Key.Two, Key.NumPad2 -> { grade(Grade.HARD); true }
      Key.Three, Key.NumPad3 -> { grade(Grade.GOOD); true }
      else -> false
    }
  }.padding(horizontal = 32.dp, vertical = 24.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
    Column(Modifier.widthIn(max = 780.dp).fillMaxSize(), Arrangement.spacedBy(16.dp)) {
      PageHead(deck.name, ::close) {
        if (round.item != null) Text(L("swipeProgress", "n" to round.position + 1, "total" to round.total), style = T.sub, color = C.subtle)
        IconBtn(AppIcons.Undo, L("a11yUndoLastSwipe"), enabled = round.canUndo) { round.undo(); focus.requestFocus() }
      }
      val item = round.item
      when {
        round.total == 0 -> Empty(AppIcons.Check, L("swipeAllCaughtUp"), L("swipeNoCardsDue")) { if (!request.all) PrimaryButton(L("swipeStudyAllCards")) { attempt = RoundRequest(deck.id, all = true) } }
        item == null -> Finished(round, place) { times++ }
        else -> {
          Bar(round.position.toFloat() / round.total)
          val (front, back) = round.sides(item)
          StudyCard(round, front, back, Modifier.weight(1f)) { round.flipped = !round.flipped; focus.requestFocus() }
          if (round.flipped) {
            val days = remember(round.position, item) { round.days(item) }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
              GradeButton(L("swipeAgain"), days[0], "1", C.danger, C.onDanger, Modifier.weight(1f)) { grade(Grade.AGAIN); focus.requestFocus() }
              GradeButton(L("swipeHard"), days[1], "2", C.hardSolid, C.onHard, Modifier.weight(1f)) { grade(Grade.HARD); focus.requestFocus() }
              GradeButton(L("swipeGood"), days[2], "3", C.sprig, C.onSprig, Modifier.weight(1f)) { grade(Grade.GOOD); focus.requestFocus() }
            }
          } else PrimaryButton(L("swipeShowAnswer"), Modifier.fillMaxWidth().height(56.dp)) { round.flipped = true; focus.requestFocus() }
          Text(L("swipeKeyboardHint").let { if (isMac) it else it.replace("⌘Z", D("Ctrl+Z", "Strg+Z")) }, Modifier.fillMaxWidth(), style = T.foot, color = C.subtle, textAlign = TextAlign.Center)
        }
      }
    }
  }
}

@Composable
private fun StudyCard(round: Round, front: String, back: String, modifier: Modifier, turn: () -> Unit) {
  val (large, small) = cardStyles()
  // A new card is there at once; only turning one moves
  key(round.position) {
    val angle by animateFloatAsState(if (round.flipped) 180f else 0f, tween(260))
    val behind = angle > 90f
    val shape = RoundedCornerShape(Dim.card)
    Box(modifier.fillMaxWidth().graphicsLayer { rotationY = angle; cameraDistance = 16 * density }.clip(shape).background(C.surface).border(1.dp, C.line, shape)
      .clickable(remember { MutableInteractionSource() }, null, onClick = turn)) {
      Column(Modifier.fillMaxSize().graphicsLayer { if (behind) rotationY = 180f }.verticalScroll(rememberScrollState()).padding(32.dp), Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        if (!behind) CardSide(front, large)
        else { CardSide(front, small, Modifier.graphicsLayer { alpha = 0.65f }); Line(); CardSide(back, large, revealed = remember(front) { masksOf(front) }) }
      }
    }
  }
}

@Composable
private fun GradeButton(text: String, days: Int, key: String, color: Color, on: Color, modifier: Modifier, onClick: () -> Unit) =
  Button(onClick, modifier.height(56.dp), colors = ButtonDefaults.buttonColors(color, on), shape = RoundedCornerShape(18.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(text, style = T.head); Text(L("swipeIntervalDays", "n" to days), style = T.foot); Text(key, Modifier.border(1.dp, on.copy(alpha = 0.5f), RoundedCornerShape(5.dp)).padding(horizontal = 6.dp), style = T.small)
    }
  }

@Composable
private fun Finished(round: Round, place: Place.Study, repeat: () -> Unit) {
  val app = LocalApp.current
  LaunchedEffect(round) { round.end().firstNotNullOfOrNull { id -> Achievement.all.firstOrNull { it.id == id } }?.let { app.say(L("focusAchievementUnlocked", "title" to L(it.titleKey))) } }
  Panel(padding = 32.dp) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
      Badge(AppIcons.Check, 72.dp, C.onSprig, C.sprig)
      Text(L("swipeSessionComplete"), style = T.title, color = C.text)
      Text(plural(round.reviewed, "swipeReviewedOne", "swipeReviewedMany"), style = T.sub, color = C.subtle)
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("${L("swipeGood")} ${round.good}"); Chip("${L("swipeHard")} ${round.hard}", C.hard, C.hardFill); Chip("${L("swipeAgain")} ${round.again}", C.danger, C.danger.copy(alpha = 0.12f)); Chip("+${round.xp} XP")
      }
      val rest = place.rounds.drop(1)
      Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        QuietButton(L("swipeStudyAgain"), icon = AppIcons.Refresh, onClick = repeat)
        val next = rest.firstOrNull()?.let { r -> app.store.deck(r.deckId)?.let { it to r } }
        if (next != null) PrimaryButton(L("swipeNext", "name" to next.first.name, "n" to (next.second.cards?.size ?: 0)), icon = AppIcons.Play) { app.go(place.copy(rounds = rest)) }
        else PrimaryButton(L("swipeDone"), icon = AppIcons.Check) { app.go(place.back) }
      }
    }
  }
}
