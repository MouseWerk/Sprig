package com.mousewerk.sprig.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.data.Card
import com.mousewerk.sprig.data.Document
import com.mousewerk.sprig.app.trackName
import com.mousewerk.sprig.domain.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private class Found(val query: String, val cards: List<Card>, val pages: Map<String, PageText.Hit>)

/** What the search on Home finds: decks, cards, documents and recordings. */
@Composable
fun SearchResults(q: String) {
  val app = LocalApp.current
  val nav = LocalNav.current
  val store = app.store
  var editing by remember { mutableStateOf<Card?>(null) }
  val found by produceState(Found("", emptyList(), emptyMap()), q, store.version, store.documents, app.texts.version) {
    // Waits for a pause in typing
    if (q != value.query) delay(250)
    value = if (q.length < 2) Found(q, emptyList(), emptyMap()) else Found(q, withContext(Dispatchers.IO) { store.searchCards(q, 60) }, app.texts.search(q, store.documents))
  }
  val decks = store.decks.filter { it.name.contains(q, true) }.sortedBy { it.name.lowercase() }
  // Those named like it first
  val documents = store.documents.sortedBy { it.name.lowercase() }.let { all -> all.filter { it.name.contains(q, true) }.let { named -> named + all.filter { it.id in found.pages && it !in named } } }
  val tracks = store.tracks.filter { it.name.contains(q, true) }.sortedBy { it.name.lowercase() }
  Results(q, "decks", decks) { DeckRow(it) { nav.go("deck/${it.id}") } }
  Results(q, "cards", found.cards) { c ->
    Column(Modifier.fillMaxWidth().clickable { editing = c }.padding(horizontal = 18.dp, vertical = 12.dp), Arrangement.spacedBy(3.dp)) {
      CardLine(c.question, T.bodyBold, C.text)
      CardLine(c.answer, T.sub, C.subtle)
      Text(store.deck(c.deckId)?.name ?: "", style = T.foot, color = C.sprig, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  }
  Results(q, "planDocuments", documents) { d ->
    val hit = found.pages[d.id]
    ListRowFrame(Modifier, {
      if (hit != null && d.page != hit.page) store.save(d.copy(page = hit.page))
      nav.go("reader/${d.id}")
    }) {
      Cover(d, 44.dp)
      Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        Text(d.name, style = T.bodyBold, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (hit != null) {
          Text(buildAnnotatedString { append(hit.snippet); addStyle(SpanStyle(C.text, fontWeight = FontWeight.SemiBold), hit.at.first, hit.at.last + 1) }, style = T.sub, color = C.subtle, maxLines = 3, overflow = TextOverflow.Ellipsis)
          Text(if (hit.pages > 1) L("searchPages", "page" to hit.page + 1, "n" to hit.pages) else L("explorePage", "page" to hit.page + 1), style = T.foot, color = C.sprig)
        } else if (d.totalPages > 0) Text(plural(d.totalPages, "pagesCountOne", "pagesCountMany"), style = T.sub, color = C.subtle)
      }
    }
  }
  Results(q, "audio", tracks) { t ->
    val failed = { app.notice = L("soundCouldNotPlay", "name" to trackName(t.name)) }
    ListRowFrame(Modifier, { if (!app.player.play(t, failed)) failed() }) {
      IconBadge(Icons.Rounded.MusicNote, 44.dp)
      Text(trackName(t.name), Modifier.weight(1f), style = T.bodyBold, color = if (app.player.current?.id == t.id) C.sprig else C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
  }
  if (found.query == q && decks.isEmpty() && documents.isEmpty() && tracks.isEmpty() && found.cards.isEmpty()) Empty(Icons.Rounded.SearchOff, L("decksNoResultsTitle"), L("decksNoResultsText", "query" to q))
  editing?.let { c -> store.deck(c.deckId)?.let { d -> key(c.uid) { CardEditor(d, c) { editing = null } } } }
}

private const val FIRST = 5

@Composable
private fun <T> Results(q: String, title: String, all: List<T>, row: @Composable (T) -> Unit) {
  if (all.isEmpty()) return
  var open by remember(q) { mutableStateOf(false) }
  Section(L(title), action = if (all.size > FIRST && !open) L("searchShowAll", "n" to all.size) else null, onAction = { open = true }) {
    Group { (if (open) all else all.take(FIRST)).forEachIndexed { i, x -> if (i > 0) Line(); row(x) } }
  }
}
