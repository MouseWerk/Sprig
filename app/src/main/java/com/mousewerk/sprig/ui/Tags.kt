package com.mousewerk.sprig.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.automirrored.rounded.LabelOff
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.app.Haptics
import com.mousewerk.sprig.app.StudyRequest
import com.mousewerk.sprig.data.Card
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.data.Store
import com.mousewerk.sprig.domain.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The tags in use, counted in the background. */
@Composable
fun tagsInUse(): List<Store.TagCount>? {
  val store = LocalApp.current.store
  val limit = store.prefs.int(Prefs.NEW_PER_DAY)
  val tags by produceState<List<Store.TagCount>?>(null, store.version, limit) { value = withContext(Dispatchers.IO) { store.tags() } }
  return tags
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagChips(tags: List<String>, icon: ImageVector, action: String, on: Boolean, tap: (String) -> Unit) = FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
  for (t in tags) {
    val spoken = "$t, ${L(action)}"
    Row(Modifier.heightIn(min = 40.dp).clip(CircleShape).background(if (on) C.sprigFill else C.surface).clickable(role = Role.Button) { tap(t) }.semantics(mergeDescendants = true) { contentDescription = spoken }.padding(start = 14.dp, end = 10.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
      Text(t, Modifier.weight(1f, false), style = T.subBold, color = if (on) C.sprig else C.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Icon(icon, null, Modifier.size(18.dp), C.sprig)
    }
  }
}

@Composable
private fun TagInput(text: String, change: (String) -> Unit, add: () -> Unit) =
  TextField(text, change, Modifier.fillMaxWidth(), label = { Text(L("tagAdd")) }, singleLine = true, shape = RoundedCornerShape(18.dp), textStyle = T.body,
    trailingIcon = if (Tags.clean(text) == null) null else ({ IconBtn(Icons.Rounded.Add, L("add"), tint = C.sprig, onClick = add) }),
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { if (Tags.clean(text) != null) add() else defaultKeyboardAction(ImeAction.Done) }),
    colors = TextFieldDefaults.colors(focusedContainerColor = C.surface, unfocusedContainerColor = C.surface, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, unfocusedLabelColor = C.subtle, focusedLabelColor = C.sprig))

/** The tags of one card in the editor. What is still in the field when saving counts too, so [text] lies with the caller. */
@Composable
fun TagFields(tags: List<String>, change: (List<String>) -> Unit, text: String, type: (String) -> Unit) {
  val known = tagsInUse().orEmpty().map { it.name }
  val typed = Tags.key(text.trim())
  val have = tags.map(Tags::key).toSet()
  val offers = known.filter { Tags.key(it) !in have && (typed.isEmpty() || typed in Tags.key(it)) }.take(8)
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    if (tags.isNotEmpty()) TagChips(tags, Icons.Rounded.Close, "tagRemove", true) { t -> change(tags - t) }
    TagInput(text, { if (',' in it) { change(Tags.normalize(tags + Tags.typed(it))); type("") } else type(it) }) { change(Tags.normalize(tags + Tags.typed(text))); type("") }
    if (offers.isNotEmpty()) TagChips(offers, Icons.Rounded.Add, "tagAdd", false) { t -> change(Tags.normalize(tags + t)); type("") }
  }
}

/** Tags for several cards at once: a tap puts one on all of them or takes it off. */
@Composable
fun TagSheet(ids: Set<String>, close: () -> Unit) {
  val app = LocalApp.current
  val store = app.store
  var text by remember { mutableStateOf("") }
  val cards = remember(ids, store.version) { ids.mapNotNull(store::card) }
  val tags = tagsInUse().orEmpty()
  fun add() { val new = Tags.typed(text); text = ""; if (new.isNotEmpty()) store.changeTags(cards, new) }
  Sheet({ add(); close() }) {
    Column { Text(L("tagsTitle"), style = T.title2, color = C.text); Text(plural(cards.size, "tagForOne", "tagForMany"), style = T.sub, color = C.subtle) }
    TagInput(text, { text = it; if (',' in it) add() }, ::add)
    if (tags.isNotEmpty()) Group {
      tags.forEachIndexed { i, t ->
        if (i > 0) Line(56.dp)
        val n = cards.count { c -> c.tags.any { Tags.key(it) == Tags.key(t.name) } }
        ListRow(t.name, value = if (n in 1 until cards.size) "$n/${cards.size}" else null,
          icon = if (n == cards.size) Icons.Rounded.CheckCircle else if (n > 0) Icons.Rounded.RemoveCircle else Icons.Rounded.RadioButtonUnchecked) {
          app.haptics.play(Haptics.Event.SELECT)
          if (n == cards.size) store.changeTags(cards, emptyList(), listOf(t.name)) else store.changeTags(cards, listOf(t.name))
        }
      }
    }
    PrimaryButton(L("swipeDone")) { add(); close() }
  }
}

/** Marks a paused card in lists. */
@Composable
fun PauseMark() = Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
  Icon(Icons.Rounded.PauseCircle, null, Modifier.size(16.dp), C.info); Text(L("cardPaused"), style = T.smallBold, color = C.info)
}

/** Every tag in use. */
@Composable
fun TagsScreen() {
  val nav = LocalNav.current
  val tags = tagsInUse()
  Screen(L("tagsTitle"), back = { nav.popBackStack() }) { p ->
    if (tags != null && tags.isEmpty()) Box(Modifier.fillMaxSize().padding(p), Alignment.Center) { Empty(Icons.AutoMirrored.Rounded.Label, L("tagsNone"), L("tagsNoneText")) }
    else Page(p) {
      if (tags != null) Group {
        tags.forEachIndexed { i, t ->
          if (i > 0) Line(76.dp)
          ListRowFrame(Modifier, { nav.go("tag/" + android.net.Uri.encode(t.name)) }) {
            IconBadge(Icons.AutoMirrored.Rounded.Label, 44.dp)
            Column(Modifier.weight(1f)) { Text(t.name, style = T.bodyBold, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(plural(t.cards, "cardsCountOne", "deckDetailsCardsCount"), style = T.sub, color = C.subtle) }
            if (t.due > 0) Pill(L("homeDueCount", "n" to t.due), C.sprig, C.sprigFill)
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = C.subtle)
          }
        }
      }
    }
  }
}

private class Tagged(val cards: List<Card>, val due: List<TodayPlan.Entry>, val all: List<TodayPlan.Entry>)

/** One tag: its cards by deck, studied across decks. */
@Composable
fun TagScreen(start: String) {
  val app = LocalApp.current
  val store = app.store
  val nav = LocalNav.current
  var name by rememberSaveable { mutableStateOf(start) }
  var rename by remember { mutableStateOf(false) }
  var remove by remember { mutableStateOf(false) }
  var editing by remember { mutableStateOf<Card?>(null) }
  val limit = store.prefs.int(Prefs.NEW_PER_DAY)
  val tagged by produceState<Tagged?>(null, name, store.version, limit) { value = withContext(Dispatchers.IO) { Tagged(store.cardsTagged(name), store.tagPlan(name, false), store.tagPlan(name, true)) } }
  /** Deck after deck, a big one in several rounds. */
  fun study(plan: List<TodayPlan.Entry>) {
    val size = store.prefs.int(Prefs.ROUND_SIZE)
    app.study = StudyRequest.plan(if (size <= 0) plan else plan.flatMap { e -> e.cards.chunked(size).map { e.copy(cards = it) } })
  }
  Screen(name, back = { nav.popBackStack() }, actions = {
    RowMenu { close ->
      MenuItem(L("tagRename"), Icons.Rounded.Edit) { close(); rename = true }
      MenuItem(L("tagRemove"), Icons.Rounded.Delete, danger = true) { close(); remove = true }
    }
  }) { p ->
    val t = tagged ?: return@Screen
    val groups = remember(t) { t.cards.groupBy { it.deckId }.toList() }
    val due = t.due.sumOf { it.cards.size }
    LazyColumn(Modifier.fillMaxSize().consumeWindowInsets(p), contentPadding = PaddingValues(Dim.gutter, p.calculateTopPadding() + 4.dp, Dim.gutter, p.calculateBottomPadding() + 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
      val wide = Modifier.widthIn(max = Dim.readable)
      item("head") {
        SCard(wide) {
          Text(plural(t.cards.size, "cardsCountOne", "deckDetailsCardsCount") + " · " + plural(groups.size, "tagInDeckOne", "tagInDeckMany"), Modifier.padding(bottom = 16.dp), style = T.sub, color = C.subtle)
          PrimaryButton(if (due > 0) L("deckDetailsReviewDueCount", "n" to due) else L("deckDetailsAllClear"), icon = if (due > 0) Icons.Rounded.PlayArrow else Icons.Rounded.Check, enabled = due > 0) { study(t.due) }
          QuietButton(L("deckDetailsStudyAll"), Modifier.padding(top = 10.dp), enabled = t.all.isNotEmpty()) { study(t.all) }
        }
      }
      for ((deck, cards) in groups) {
        item("deck-$deck") { Text(store.deck(deck)?.name ?: "", wide.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 24.dp, bottom = 8.dp), style = T.footBold, color = C.subtle) }
        itemsIndexed(cards, key = { _, c -> c.uid }) { i, c ->
          val top = if (i == 0) Dim.card else 0.dp
          val bottom = if (i == cards.lastIndex) Dim.card else 0.dp
          Column(wide.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(C.surface)) {
            if (i > 0) Line()
            ListRowFrame(Modifier, { editing = c }) {
              Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) { CardLine(c.question); CardLine(c.answer, T.sub, C.subtle); if (c.paused) PauseMark() }
              RowMenu { close ->
                MenuItem(L("edit"), Icons.Rounded.Edit) { close(); editing = c }
                MenuItem(L(if (c.paused) "cardResume" else "cardPause"), if (c.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause) { close(); store.setPaused(listOf(c), !c.paused) }
                MenuItem(L("tagRemove"), Icons.AutoMirrored.Rounded.LabelOff) { close(); store.changeTags(listOf(c), emptyList(), listOf(name)) }
              }
            }
          }
        }
      }
    }
  }
  editing?.let { c -> store.deck(c.deckId)?.let { d -> key(c.uid) { CardEditor(d, c) { editing = null } } } }
  if (rename) AskName(L("tagRename"), name, L("tagsTitle"), L("saveChanges"), { rename = false }) { new -> Tags.clean(new)?.let { store.renameTag(name, it); name = store.cardsTagged(it).firstOrNull()?.tags?.firstOrNull { t -> Tags.key(t) == Tags.key(it) } ?: it } }
  if (remove) Ask(L("tagRemoveTitle", "name" to name), L("tagRemoveText"), L("tagRemove"), true, { remove = false }) { store.renameTag(name, null); nav.popBackStack() }
}

/** Cards that keep being forgotten in this round, with the offer to pause them. */
@Composable
fun SlippingCards(modifier: Modifier = Modifier) {
  val app = LocalApp.current
  val store = app.store
  // Kept as they were at the round's end: a card that is paused here can be taken back in
  val ids = remember { store.slipping }
  val cards = remember(ids, store.version) { ids.mapNotNull(store::card) }
  if (cards.isEmpty()) return
  SCard(modifier) {
    Text(L("slippingTitle"), style = T.head, color = C.text)
    Text(L("slippingText"), Modifier.padding(top = 2.dp), style = T.sub, color = C.subtle)
    for (c in cards.take(6)) Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) { CardLine(c.question); CardLine(c.answer, T.sub, C.subtle, 1) }
      SmallButton(L(if (c.paused) "cardResume" else "cardPause"), icon = if (c.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause) { app.haptics.play(Haptics.Event.SELECT); store.setPaused(listOf(c), !c.paused) }
    }
  }
}
