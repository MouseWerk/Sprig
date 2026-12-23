package com.mousewerk.sprig.ui

import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.app.Haptics
import com.mousewerk.sprig.domain.CardPair
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.NoteCards
import com.mousewerk.sprig.domain.plural
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Turns notes into cards: text above, what it gives below, live. */
@Composable
fun NoteCardsScreen(deckId: String, notes: Boolean) {
  val app = LocalApp.current
  val nav = LocalNav.current
  val context = LocalContext.current
  val deck = app.store.deck(deckId) ?: run { LaunchedEffect(Unit) { nav.popBackStack() }; return }
  val start = rememberSaveable { if (notes) deck.notes else "" }
  var text by rememberSaveable { mutableStateOf(start) }
  var found by remember { mutableStateOf<List<CardPair>?>(null) }
  // Cards the deck has already
  var known by remember { mutableIntStateOf(0) }
  // Left out by hand, so a card stays out while the text changes
  var off by remember { mutableStateOf(emptySet<CardPair>()) }
  var discard by remember { mutableStateOf(false) }
  val list = found.orEmpty()
  val chosen = list.filter { it !in off }
  LaunchedEffect(text) {
    // Long notes aren't read again on every key
    if (found != null) delay(200)
    val (all, have) = withContext(Dispatchers.Default) { NoteCards.find(text) to app.store.cards(deckId).mapTo(HashSet()) { CardPair(it.question, it.answer) } }
    val new = all.filter { it !in have }
    known = all.size - new.size
    // The question tells the rows apart
    found = new.distinctBy { it.question }
  }
  BackHandler(text != start) { discard = true }
  Screen(L("noteCardsTitle"), back = { if (text == start) nav.popBackStack() else discard = true }, close = true, subtitle = deck.name, bottom = {
    Box(Modifier.fillMaxWidth().background(C.screen).navigationBarsPadding().imePadding().padding(20.dp, 10.dp), Alignment.Center) {
      PrimaryButton(L("noteCardsAdd"), Modifier.widthIn(max = 600.dp), enabled = chosen.isNotEmpty()) {
        app.store.append(chosen, deck.id)
        app.haptics.play(Haptics.Event.CORRECT)
        app.toast(plural(chosen.size, "readerCardsAddedOne", "readerCardsAdded"))
        nav.popBackStack()
      }
    }
  }) { p ->
    LazyColumn(Modifier.fillMaxSize().consumeWindowInsets(p), contentPadding = PaddingValues(Dim.gutter, p.calculateTopPadding() + 8.dp, Dim.gutter, p.calculateBottomPadding() + 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
      val wide = Modifier.widthIn(max = Dim.readable).fillMaxWidth()
      item("text") {
        Column(wide, Arrangement.spacedBy(10.dp)) {
          Field(text, { text = it }, L("noteCardsText"), Modifier.heightIn(max = 340.dp), lines = 5, hint = L("noteCardsPlaceholder"))
          SmallButton(L("paste"), icon = Icons.Rounded.ContentPaste) {
            val pasted = context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
            if (pasted.isNotBlank()) text += (if (text.isEmpty()) "" else "\n") + pasted
          }
          Text(L("noteCardsHint"), Modifier.padding(horizontal = 18.dp), style = T.foot, color = C.subtle)
        }
      }
      if (text.isBlank() || found == null) return@LazyColumn
      item("count") { Text(plural(chosen.size, "cardsCountOne", "deckDetailsCardsCount"), wide.padding(start = 18.dp, top = 22.dp, bottom = 8.dp).semantics { heading() }, style = T.subBold, color = C.subtle) }
      if (list.isEmpty()) item("none") { SCard(wide) { Text(L("noteCardsNone"), style = T.body, color = C.subtle) } }
      itemsIndexed(list, key = { _, c -> c.question }) { i, card ->
        val on = card !in off
        val top = if (i == 0) Dim.card else 0.dp; val end = if (i == list.lastIndex) Dim.card else 0.dp
        Column(wide.clip(RoundedCornerShape(top, top, end, end)).background(C.surface)) {
          if (i > 0) Line(54.dp)
          Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { app.haptics.play(Haptics.Event.SELECT); off = if (it) off - card else off + card }.padding(18.dp, 12.dp).graphicsLayer { alpha = if (on) 1f else 0.55f }, Arrangement.spacedBy(12.dp)) {
            Icon(if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null, tint = if (on) C.sprig else C.subtle)
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) { Text(card.question, style = T.head, color = C.text); Text(card.answer, style = T.sub, color = C.subtle) }
          }
        }
      }
      if (known > 0) item("known") { Text(L("noteCardsKnown", "n" to known), wide.padding(horizontal = 18.dp, vertical = 8.dp), style = T.foot, color = C.subtle) }
    }
  }
  if (discard) Ask(L("noteCardsDiscard"), null, L("occlusionDiscardButton"), true, { discard = false }) { nav.popBackStack() }
}
