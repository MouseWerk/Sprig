package com.mousewerk.sprig.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import java.text.Collator
import java.time.Instant

/** Newest, oldest or by name in the app's language. */
fun <X> sorted(list: List<X>, by: String, name: (X) -> String, date: (X) -> Instant): List<X> = when (by) {
  "oldest" -> list.sortedBy(date)
  "nameAsc" -> list.sortedWith(compareBy(Collator.getInstance(Strings.locale), name))
  "nameDesc" -> list.sortedWith(compareBy(Collator.getInstance(Strings.locale), name)).reversed()
  else -> list.sortedByDescending(date)
}

val sortOptions get() = listOf("newest" to L("sortNewest"), "oldest" to L("sortOldest"), "nameAsc" to L("sortNameAsc"), "nameDesc" to L("sortNameDesc"))

@Composable
fun SortButton(key: String) {
  val prefs = LocalApp.current.prefs
  var open by remember { mutableStateOf(false) }
  Box {
    IconBtn(Icons.AutoMirrored.Rounded.Sort, L("sortBy")) { open = true }
    Menu(open, { open = false }) { for ((v, name) in sortOptions) MenuItem(name, if (prefs.string(key) == v) Icons.Rounded.Check else null) { open = false; prefs.set(key, v) } }
  }
}

/** The spoken name of a row's menu button. */
@Composable
fun RowMenu(content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
  var open by remember { mutableStateOf(false) }
  Box {
    IconBtn(Icons.Rounded.MoreVert, L("more"), Modifier.offset(x = 10.dp), tint = C.subtle) { open = true }
    Menu(open, { open = false }) { content { open = false } }
  }
}

/** Where something can be moved: the top level or any folder of its kind. */
@Composable
fun MoveSheet(folders: List<Folder>, now: String?, close: () -> Unit, pick: (String?) -> Unit) = Sheet(close) {
  Text(L("moveToFolder"), style = T.title2, color = C.text)
  Group {
    ListRow(L("moveToRoot"), icon = Icons.Rounded.Home, end = { if (now == null) Icon(Icons.Rounded.Check, null, tint = C.sprig) }) { close(); pick(null) }
    for (f in folders) { Line(56.dp); ListRow(path(f, folders), icon = Icons.Rounded.Folder, end = { if (now == f.id) Icon(Icons.Rounded.Check, null, tint = C.sprig) }) { close(); pick(f.id) } }
  }
}

private fun path(f: Folder, all: List<Folder>): String {
  val names = ArrayList<String>()
  var at: Folder? = f
  val seen = HashSet<String>()
  while (at != null && seen.add(at.id)) { names.add(0, at.name); at = all.firstOrNull { it.id == at!!.parentId } }
  return names.joinToString(" / ")
}

/** Folder rows shared by decks, library and audio. */
@Composable
fun FolderRow(f: Folder, count: String, open: () -> Unit) {
  val store = LocalApp.current.store
  val app = LocalApp.current
  var rename by remember { mutableStateOf(false) }
  var delete by remember { mutableStateOf(false) }
  ListRowFrame(Modifier, open) {
    IconBadge(Icons.Rounded.Folder, 44.dp)
    Column(Modifier.weight(1f)) { Text(f.name, style = T.bodyBold, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(count, style = T.sub, color = C.subtle) }
    RowMenu { close ->
      MenuItem(L("renameFolder"), Icons.Rounded.Edit) { close(); rename = true }
      MenuItem(L("deleteFolder"), Icons.Rounded.Delete, danger = true) { close(); delete = true }
    }
  }
  if (rename) AskName(L("renameFolderTitle"), f.name, L("folderName"), L("saveChanges"), { rename = false }) { store.save(f.copy(name = it)) }
  if (delete) Ask(L("deleteFolder"), L(when (f.kind) { FolderKind.DECK -> "decksDeleteFolderMessage"; FolderKind.PDF -> "libraryDeleteFolderMessage"; FolderKind.AUDIO -> "audioDeleteFolderMessage" }, "name" to f.name), L("delete"), true, { delete = false }) {
    store.delete(f); app.toast(L("folderDeleted", "name" to f.name))
  }
}

@Composable
fun DecksScreen(folder: String?) {
  val app = LocalApp.current
  val store = app.store
  val nav = LocalNav.current
  var query by rememberSaveable { mutableStateOf("") }
  var menu by remember { mutableStateOf(false) }
  var newFolder by remember { mutableStateOf(false) }
  val here = store.folders.firstOrNull { it.id == folder }
  if (folder != null && here == null) { Gone(); return }
  val sort = app.prefs.string(Prefs.DECK_SORT)
  val all = store.folders(FolderKind.DECK)
  val q = query.trim()
  val decks = sorted(store.decks.filter { if (q.isEmpty()) it.folderId == folder else it.name.contains(q, true) }, sort, { it.name }, { it.createdAt })
  val folders = sorted(all.filter { if (q.isEmpty()) it.parentId == folder else it.name.contains(q, true) }, sort, { it.name }, { it.createdAt })
  val tags = tagsInUse()
  var editing by remember { mutableStateOf<Card?>(null) }
  // Waits for a pause in typing
  val cards by produceState(emptyList<Card>(), q, store.version) {
    if (q.length < 2) { value = emptyList(); return@produceState }
    kotlinx.coroutines.delay(200)
    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { store.searchCards(q) }
  }
  Screen(here?.name ?: L("decks"), back = if (folder == null) null else ({ nav.popBackStack() }), large = folder == null, actions = {
    SortButton(Prefs.DECK_SORT)
    Box {
      IconBtn(Icons.Rounded.Add, L("a11yCreateNewDeck")) { menu = true }
      Menu(menu, { menu = false }) {
        MenuItem(L("decksNewDeckTitle"), Icons.Rounded.LibraryAdd) { menu = false; app.newDeck = true }
        MenuItem(L("newFolder"), Icons.Rounded.CreateNewFolder) { menu = false; newFolder = true }
        MenuItem(L("decksImportFile"), Icons.Rounded.FileOpen) { menu = false; app.pickFiles = true }
        MenuItem(L("decksImportAnki"), Icons.Rounded.MoveToInbox) { menu = false; app.pickFiles = true }
      }
    }
  }) { p ->
    LazyColumn(Modifier.fillMaxSize().consumeWindowInsets(p).imePadding(), contentPadding = PaddingValues(Dim.gutter, p.calculateTopPadding() + 4.dp, Dim.gutter, p.calculateBottomPadding() + 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
      val wide = Modifier.widthIn(max = Dim.readable)
      if (store.decks.isNotEmpty() || all.isNotEmpty()) item("search") { SearchField(query, { query = it }, L("decksSearchShort"), wide) }
      val tagged = tags
      if (folder == null && q.isEmpty() && !tagged.isNullOrEmpty()) item("tags") {
        Group(wide) { ListRow(L("tagsTitle"), icon = Icons.AutoMirrored.Rounded.Label, value = number(tagged.size), end = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = C.subtle) }) { nav.go("tags") } }
      }
      if (folders.isNotEmpty()) item("folders") {
        Group(wide, L("folders")) {
          folders.forEachIndexed { i, f ->
            if (i > 0) Line(76.dp)
            val n = store.decks.count { it.folderId == f.id }
            FolderRow(f, plural(n, "decksInFolderOne", "decksInFolderMany")) { nav.go("folder/${f.id}") }
          }
        }
      }
      if (decks.isNotEmpty()) item("decks") {
        Group(wide, if (folders.isNotEmpty()) L("decks") else null) { decks.forEachIndexed { i, d -> if (i > 0) Line(76.dp); key(d.id) { DeckItem(d) } } }
      }
      if (cards.isNotEmpty()) item("cards") {
        Group(wide, L("cards")) {
          cards.forEachIndexed { i, c ->
            if (i > 0) Line()
            Column(Modifier.fillMaxWidth().clickable { editing = c }.padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(3.dp)) {
              CardLine(c.question, T.bodyBold, C.text)
              CardLine(c.answer, T.sub, C.subtle)
              if (c.paused) PauseMark()
              Text(store.deck(c.deckId)?.name ?: "", style = T.foot, color = C.sprig, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
        }
      }
      if (decks.isEmpty() && folders.isEmpty() && cards.isEmpty()) item("empty") {
        when {
          q.isNotEmpty() -> Empty(Icons.Rounded.SearchOff, L("decksNoResultsTitle"), L("decksNoResultsText", "query" to q), wide)
          folder != null -> Empty(Icons.Rounded.FolderOpen, L("decksFolderEmptyTitle"), L("decksFolderEmptyText"), wide) { PrimaryButton(L("homeCreateNewDeck"), icon = Icons.Rounded.Add) { app.newDeck = true } }
          else -> SCard(wide) { Empty(Icons.Rounded.Style, L("decksStartBuilding"), L("decksImportCsvText")) {
            PrimaryButton(L("homeCreateNewDeck"), Modifier.padding(top = 8.dp), Icons.Rounded.Add) { app.newDeck = true }
            QuietButton(L("decksImportFile"), icon = Icons.Rounded.FileOpen) { app.pickFiles = true }
          } }
        }
      }
    }
  }
  editing?.let { c -> store.deck(c.deckId)?.let { d -> key(c.uid) { CardEditor(d, c) { editing = null } } } }
  if (newFolder) AskName(L("newFolder"), "", L("folderName"), L("create"), { newFolder = false }) { store.createFolder(it, FolderKind.DECK, folder) }
  if (app.newDeck) DeckSheet(null, folder) { app.newDeck = false }
}

@Composable
private fun DeckItem(d: Deck) {
  val app = LocalApp.current
  val nav = LocalNav.current
  var edit by remember { mutableStateOf(false) }
  var move by remember { mutableStateOf(false) }
  DeckRow(d, end = {
    RowMenu { close ->
      MenuItem(L("edit"), Icons.Rounded.Edit) { close(); edit = true }
      MenuItem(L("moveToFolder"), Icons.AutoMirrored.Rounded.DriveFileMove) { close(); move = true }
      MenuItem(L("delete"), Icons.Rounded.Delete, danger = true) { close(); app.deleteDeck(d) }
    }
  }) { nav.go("deck/${d.id}") }
  if (edit) DeckSheet(d, null) { edit = false }
  if (move) MoveSheet(app.store.folders(FolderKind.DECK), d.folderId, { move = false }) { app.store.update(d.copy(folderId = it)) }
}

/** Creates a deck (empty or from pasted text), or renames one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeckSheet(deck: Deck?, folder: String?, close: () -> Unit) {
  val app = LocalApp.current
  val nav = LocalNav.current
  var name by rememberSaveable { mutableStateOf(deck?.name ?: "") }
  var icon by rememberSaveable { mutableStateOf(deck?.icon ?: DeckIcon.DEFAULT) }
  var text by rememberSaveable { mutableStateOf("") }
  val pairs = remember(text) { if (text.isBlank()) emptyList() else CardImport.parse(text) }
  val ready = name.isNotBlank() && (text.isBlank() || pairs.isNotEmpty())
  fun save() {
    close()
    if (deck != null) app.store.update(deck.copy(name = name.trim(), icon = icon))
    else nav.go("deck/${app.store.createDeck(name.trim(), icon, pairs, folder).id}")
  }
  Sheet(close) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(L(if (deck == null) "decksNewDeckTitle" else "decksEditDeckTitle"), Modifier.weight(1f), style = T.title2, color = C.text)
      // In reach while the keyboard covers the large button
      if (WindowInsets.isImeVisible) TextButton(::save, enabled = ready) { Text(L("save"), style = T.head) }
    }
    Field(name, { name = it }, L("decksDeckName"), single = true, hint = L("decksDeckNamePlaceholder"))
    Text(L("selectIcon"), style = T.subBold, color = C.subtle)
    FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
      for ((s, original) in DeckIcon.map) {
        val on = s == icon
        Box(Modifier.size(48.dp).clip(CircleShape).background(if (on) C.sprig else C.surface).selectable(on, role = Role.RadioButton) { icon = s }.semantics { contentDescription = L("a11yIconOption", "name" to L("deckIcon$original")) }, Alignment.Center) {
          Icon(symbol(s), null, Modifier.size(24.dp), if (on) C.onSprig else C.sprig)
        }
      }
    }
    if (deck == null) {
      Field(text, { text = it }, L("decksPasteCards"), lines = 4, hint = L("decksPasteCardsSub"))
      if (text.isNotBlank()) Text(if (pairs.isEmpty()) L("decksNoPastedPairs") else plural(pairs.size, "cardsCountOne", "deckDetailsCardsCount"), style = T.subBold, color = if (pairs.isEmpty()) C.danger else C.sprig)
    }
    PrimaryButton(L(if (deck == null) "createDeck" else "saveChanges"), enabled = ready, onClick = ::save)
  }
}

/** Choosing several rows of a list to move or delete them together. */
@Stable
class Picking {
  var on by mutableStateOf(false); private set
  val ids = mutableStateListOf<String>()
  fun start(id: String? = null) { ids.clear(); on = true; if (id != null) ids += id }
  fun stop() { on = false; ids.clear() }
  fun toggle(id: String) { if (!ids.remove(id)) ids += id }
}

@Composable
fun PickingBar(p: Picking, kind: FolderKind, move: (Set<String>, String?) -> Unit, delete: (Set<String>) -> Unit) {
  if (!p.on) return
  val app = LocalApp.current
  var moving by remember { mutableStateOf(false) }
  var deleting by remember { mutableStateOf(false) }
  androidx.activity.compose.BackHandler { p.stop() }
  Box(Modifier.fillMaxWidth().background(C.surface), Alignment.Center) {
    Row(Modifier.widthIn(max = Dim.readable).fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
      val some = p.ids.isNotEmpty()
      IconBtn(Icons.AutoMirrored.Rounded.DriveFileMove, L("moveToFolder"), enabled = some, tint = if (some) C.sprig else C.track) { moving = true }
      Text(L("selectedCount", "n" to p.ids.size), style = T.subBold, color = C.text)
      IconBtn(Icons.Rounded.Delete, L("delete"), enabled = some, tint = if (some) C.danger else C.track) { deleting = true }
    }
  }
  if (moving) MoveSheet(app.store.folders(kind), "", { moving = false }) { move(p.ids.toSet(), it); p.stop() }
  if (deleting) Ask(L("deleteSelectedTitle", "n" to p.ids.size), null, L("delete"), true, { deleting = false }) { delete(p.ids.toSet()); p.stop() }
}

@Composable
fun PickMark(on: Boolean) = Icon(if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null, Modifier.size(26.dp), if (on) C.sprig else C.subtle)
