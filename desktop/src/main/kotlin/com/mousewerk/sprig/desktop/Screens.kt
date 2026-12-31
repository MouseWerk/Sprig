package com.mousewerk.sprig.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import com.mousewerk.sprig.ui.C
import com.mousewerk.sprig.ui.T
import com.mousewerk.sprig.ui.symbol
import java.io.File
import java.time.LocalDate
import java.time.format.TextStyle

// Home

@Composable
fun HomeView() {
  val app = LocalApp.current
  val store = app.store
  val plan = remember(store.version, store.decks, app.prefs.dailyGoal) { store.todayPlan() }
  val rounds = plan.entries.map { RoundRequest(it.deckId, it.cards) }
  Page(L("homeToday"), actions = { NewDeckButtons() }) {
    if (store.decks.isEmpty()) { Panel { FirstDeck() }; return@Page }
    Panel(padding = 28.dp) {
      Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
        Badge(if (plan.total == 0) AppIcons.Check else AppIcons.Decks, 64.dp)
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
          Text(if (plan.total == 0) L("swipeAllCaughtUp") else L("homeTodayTitle", "n" to plan.total), style = T.title2, color = C.text)
          Text(plan.subtitle, style = T.sub, color = C.subtle)
        }
        if (rounds.isNotEmpty()) PrimaryButton(L("homeStartReview"), icon = AppIcons.Play) { app.go(Place.Study(rounds, Place.Home)) }
      }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
      val info = Levels.info(store.stats.totalXp)
      Fact(AppIcons.Flame, plural(store.stats.liveStreak(), "statsDayOne", "statsDayMany"), L("statsCurrentStreak"), Modifier.weight(1f))
      Fact(AppIcons.Check, number(store.stats.reviews()), L("statsToday"), Modifier.weight(1f))
      Fact(AppIcons.Eco, L("statsLvlRank", "n" to info.level, "rank" to L(info.rankKey)), L("statsLevelLabel"), Modifier.weight(1f))
    }
    SectionTitle(L("homeMyDecks"))
    DeckList(store.decks.sortedByDescending { store.summary(it.id).due }.take(6), Place.Home)
  }
}

@Composable
private fun Fact(icon: androidx.compose.ui.graphics.vector.ImageVector, value: String, label: String, modifier: Modifier) = Panel(modifier) {
  Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    Badge(icon)
    Column { Text(value, style = T.head, color = C.text, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(label, style = T.foot, color = C.subtle) }
  }
}

@Composable
private fun FirstDeck() {
  val app = LocalApp.current
  Empty(AppIcons.Eco, L("homePlantFirstDeckTitle"), D("Get your decks from your phone by QR code, import a file, or start a new deck. You can also drop files on this window.", "Hol dir deine Decks per QR-Code vom Handy, importiere eine Datei oder lege ein neues Deck an. Du kannst Dateien auch auf dieses Fenster ziehen.")) {
    PrimaryButton(L("syncTitle"), icon = AppIcons.Sync) { app.go(Place.Sync) }
  }
}

@Composable
private fun NewDeckButtons() {
  val app = LocalApp.current
  val frame = LocalFrame.current
  var new by remember { mutableStateOf(false) }
  QuietButton(L("decksImportFile"), icon = AppIcons.Import) { app.import(pickFiles(frame, L("decksImportFile"), cardFiles)) }
  PrimaryButton(L("createDeck"), icon = AppIcons.Add) { new = true }
  if (new) DeckDialog(null) { new = false }
}

/** Takes the keyboard when Ctrl+F or the menu asks for the search. */
@Composable
private fun Modifier.focusOnSearch(): Modifier {
  val app = LocalApp.current
  val focus = remember { FocusRequester() }
  // Asked for before this page opened counts too, but only once
  LaunchedEffect(app.searches) { if (app.searches > app.searched) { app.searched = app.searches; runCatching { focus.requestFocus() } } }
  return focusRequester(focus)
}

// Decks

@Composable
fun DecksView() {
  val app = LocalApp.current
  val store = app.store
  var query by remember { mutableStateOf("") }
  Page(L("homeMyDecks"), actions = { NewDeckButtons() }) {
    if (store.decks.isEmpty()) { Panel { FirstDeck() }; return@Page }
    SearchField(query, L("decksSearchShort"), Modifier.focusOnSearch()) { query = it }
    if (query.isBlank()) {
      val folders = store.folders(FolderKind.DECK)
      val known = folders.map { it.id }.toSet()
      val loose = store.decks.filter { it.folderId !in known }
      if (loose.isNotEmpty()) DeckList(loose, Place.Decks)
      for (f in folders.sortedBy { it.name.lowercase() }) {
        val inside = store.decks.filter { it.folderId == f.id }
        if (inside.isNotEmpty()) { SectionTitle(f.name); DeckList(inside, Place.Decks) }
      }
    } else {
      val decks = store.decks.filter { it.name.contains(query.trim(), true) }
      val cards = remember(query, store.version) { store.searchCards(query) }
      if (decks.isEmpty() && cards.isEmpty()) Panel { Empty(AppIcons.Search, L("decksNoResultsTitle"), L("decksNoResultsText", "query" to query)) }
      if (decks.isNotEmpty()) DeckList(decks, Place.Decks)
      if (cards.isNotEmpty()) Panel(padding = 8.dp) {
        for (c in cards) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable { app.go(Place.InDeck(c.deckId)) }.padding(12.dp)) {
          CardLine(c.question, style = T.bodyBold, lines = 1); CardLine(c.answer, style = T.sub, color = C.subtle, lines = 1)
          Text(store.deck(c.deckId)?.name.orEmpty(), style = T.small, color = C.sprig)
        }
      }
    }
  }
}

@Composable
private fun DeckList(decks: List<Deck>, back: Place) {
  val app = LocalApp.current
  Panel(padding = 8.dp) {
    Column { for (d in decks) {
      val s = app.store.summary(d.id)
      Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable { app.go(Place.InDeck(d.id)) }.padding(12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Badge(symbol(d.icon))
        Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(d.name, Modifier.weight(1f, false), style = T.bodyBold, color = C.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(L("deckDetailsCardsCount", "n" to s.total), style = T.foot, color = C.subtle)
          }
          Bar(s.mastery, height = 4.dp)
        }
        if (s.due > 0) { Chip(L("homeDueCount", "n" to s.due)); IconBtn(AppIcons.Play, L("homeStartReview"), tint = C.sprig) { app.go(Place.Study(listOf(RoundRequest(d.id)), back)) } }
      }
    } }
  }
}

@Composable
private fun DeckDialog(deck: Deck?, close: () -> Unit) {
  val app = LocalApp.current
  var name by remember { mutableStateOf(deck?.name.orEmpty()) }
  var icon by remember { mutableStateOf(deck?.icon ?: DeckIcon.DEFAULT) }
  var direction by remember { mutableStateOf(deck?.direction ?: StudyDirection.NORMAL) }
  var exam by remember { mutableStateOf(deck?.examDate.orEmpty()) }
  val examGood = exam.isBlank() || DayKey.parse(exam.trim()) != null
  FormDialog(L(if (deck == null) "decksNewDeckTitle" else "decksEditDeckTitle"), L(if (deck == null) "create" else "save"), name.isNotBlank() && examGood, close, {
    if (deck == null) app.go(Place.InDeck(app.store.createDeck(name.trim(), icon).id))
    // Only these fields: a sync may have changed others meanwhile
    else app.store.deck(deck.id)?.let { app.store.update(it.copy(name = name.trim(), icon = icon, direction = direction, examDate = exam.trim().ifEmpty { null })) }
    close()
  }) {
    Field(name, L("decksDeckName"), placeholder = L("decksDeckNamePlaceholder")) { name = it }
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(Modifier.widthIn(max = 440.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      for (i in DeckIcon.all) Box(Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(if (i == icon) C.sprig else C.fill).clickable { icon = i }, Alignment.Center) { Icon(symbol(i), i, Modifier.size(20.dp), if (i == icon) C.onSprig else C.text) }
    }
    if (deck != null) {
      Text(L("deckDetailsDirection"), style = T.subBold, color = C.text)
      Segments(StudyDirection.entries.map { it to L(it.labelKey) }, direction, Modifier.fillMaxWidth()) { direction = it }
      Field(exam, L("deckDetailsExamDate"), placeholder = "${LocalDate.now().year + 1}-02-15") { exam = it }
      if (!examGood) Text(D("Write the date as year-month-day.", "Schreibe das Datum als Jahr-Monat-Tag."), style = T.foot, color = C.danger)
    }
  }
}

@Composable
fun DeckView(id: String) {
  val app = LocalApp.current
  val store = app.store
  val frame = LocalFrame.current
  val deck = store.deck(id)
  if (deck == null) { LaunchedEffect(Unit) { app.go(Place.Decks) }; return }
  val cards = remember(id, store.version, store.decks) { store.cards(id) }
  val s = store.summary(id)
  var query by remember(id) { mutableStateOf("") }
  var editDeck by remember { mutableStateOf(false) }
  var editCard by remember { mutableStateOf<Card?>(null) }
  var newCard by remember { mutableStateOf(false) }
  var remove by remember { mutableStateOf<Card?>(null) }
  var shown by remember(id, query) { mutableIntStateOf(100) }
  val here = Place.InDeck(id)
  Page(deck.name, back = { app.go(Place.Decks) }, actions = {
    IconBtn(AppIcons.Import, L("deckDetailsImportCsv")) { app.import(pickFiles(frame, L("deckDetailsImportCsv"), cardFiles), deck) }
    IconBtn(AppIcons.Export, L("deckDetailsExportDialog", "name" to deck.name)) { pickTarget(frame, L("deckDetailsExportDialog", "name" to deck.name), SprigDeckFile.safeFileName(deck.name))?.let { app.exportDeck(deck, it) } }
    IconBtn(AppIcons.Edit, L("decksEditDeckTitle")) { editDeck = true }
    IconBtn(AppIcons.Delete, L("deleteDeck"), tint = C.danger) { app.deleteDeck(deck) }
  }) {
    Panel {
      Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Badge(symbol(deck.icon), 52.dp)
        Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
          Text(listOfNotNull(L("deckDetailsCardsCount", "n" to s.total), if (s.due > 0) L("homeDueCount", "n" to s.due) else null, deck.examPlan(s)?.let { L("decksExamDaysLeft", "n" to it.daysLeft) }).joinToString(" · "), style = T.sub, color = C.subtle)
          Bar(s.mastery)
        }
        QuietButton(L("deckDetailsStudyAll"), enabled = s.total > s.paused) { app.go(Place.Study(listOf(RoundRequest(id, all = true)), here)) }
        PrimaryButton(L("homeStartReview"), icon = AppIcons.Play, enabled = s.due > 0) { app.go(Place.Study(listOf(RoundRequest(id)), here)) }
      }
      if (s.total > s.paused) {
        Line()
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          for (m in Mode.entries) QuietButton(L(m.titleKey), icon = m.icon) { app.go(Place.Practice(m, id)) }
        }
      }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
      SearchField(query, L("deckDetailsSearchCards"), Modifier.weight(1f).focusOnSearch()) { query = it }
      PrimaryButton(L("deckDetailsAddCard"), icon = AppIcons.Add) { newCard = true }
    }
    val found = remember(cards, query) { if (query.isBlank()) cards else cards.filter { CardText.display(it.question).contains(query.trim(), true) || CardText.display(it.answer).contains(query.trim(), true) } }
    if (found.isEmpty()) Panel { Empty(AppIcons.Decks, L(if (cards.isEmpty()) "deckDetailsNoCardsYet" else "deckDetailsNoMatches"), "") }
    else Panel(padding = 8.dp) { Column {
      for (c in found.take(shown)) key(c.uid) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { editCard = c }.padding(horizontal = 12.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
          Box(Modifier.size(9.dp).background(when { c.paused -> C.track; c.status == CardStatus.LEARNED -> C.sprig; c.status == CardStatus.UNSURE -> C.hardSolid; else -> C.fill }, CircleShape))
          CardLine(c.question, Modifier.weight(1f), T.bodyBold); CardLine(c.answer, Modifier.weight(1f), T.body, C.subtle)
          IconBtn(if (c.paused) AppIcons.Play else AppIcons.Pause, L(if (c.paused) "cardResume" else "cardPause"), tint = C.subtle) { store.setPaused(listOf(c), !c.paused) }
          IconBtn(AppIcons.Delete, L("deckDetailsDeleteCard"), tint = C.subtle) { remove = c }
        }
      }
      if (found.size > shown) QuietButton(L("deckDetailsShowMore"), Modifier.fillMaxWidth().padding(8.dp)) { shown += 200 }
    } }
  }
  if (editDeck) DeckDialog(deck) { editDeck = false }
  if (newCard) CardDialog(deck, null) { newCard = false }
  editCard?.let { CardDialog(deck, it) { editCard = null } }
  remove?.let { c -> Ask(L("deckDetailsDeleteFlashcard"), L("deckDetailsDeleteFlashcardMessage"), L("delete"), true, { remove = null }) { store.delete(c) } }
}

@Composable
private fun CardDialog(deck: Deck, card: Card?, close: () -> Unit) {
  val app = LocalApp.current
  var q by remember(card) { mutableStateOf(EditableSide.of(card?.question.orEmpty())) }
  var a by remember(card) { mutableStateOf(EditableSide.of(card?.answer.orEmpty())) }
  // Pictures copied in for a card that is then not saved
  val added = remember(card) { ArrayList<String>() }
  fun leave(saved: Boolean) { if (!saved) app.store.dropImages(added); close() }
  FormDialog(L(if (card == null) "deckDetailsAddFlashcard" else "deckDetailsEditFlashcard"), L(if (card == null) "add" else "saveChanges"), q.raw.isNotBlank() && a.raw.isNotBlank(), { leave(false) }, {
    if (card == null) {
      app.store.append(listOf(CardPair(q.raw, a.raw)), deck.id)
      // Stays open for the next one
      app.say(L("deckDetailsCardAdded")); added.clear(); q = EditableSide.of(""); a = EditableSide.of("")
    } else { app.store.card(card.uid)?.let { app.store.saveCard(it, q.raw, a.raw) }; app.store.dropImages(added); leave(true) }
  }) {
    SideField(q, L("swipeQuestion"), L("deckDetailsQuestionPlaceholder"), added) { q = it }
    SideField(a, L("swipeAnswer"), L("deckDetailsAnswerPlaceholder"), added) { a = it }
  }
}

@Composable
private fun SideField(side: EditableSide, label: String, hint: String, added: MutableList<String>, change: (EditableSide) -> Unit) {
  val app = LocalApp.current
  val frame = LocalFrame.current
  Field(side.text, label, lines = 3, placeholder = hint) { change(side.typed(it)) }
  for (i in side.images) Row(verticalAlignment = Alignment.CenterVertically) {
    CardSide(i, T.body, Modifier.weight(1f).heightIn(max = 160.dp))
    IconBtn(AppIcons.Close, L("delete")) { change(side.removing(i)) }
  }
  QuietButton(D("Add Picture", "Bild hinzufügen"), icon = AppIcons.Image) {
    var now = side
    for (f in pickFiles(frame, D("Add Picture", "Bild hinzufügen"), FileStore.imageExtensions.toList() - "svg")) runCatching { app.files.addImage(f.inputStream(), f.name) }
      .onSuccess { added += it; now = now.adding("![img](cardimg/$it)") }.onFailure { app.notice = L("deckDetailsImportFailed") }
    change(now)
  }
}

// Stats

@Composable
fun StatsView() {
  val app = LocalApp.current
  val store = app.store
  val s = store.stats
  Page(L("stats")) {
    val info = Levels.info(s.totalXp)
    Panel {
      Row { Text(L("statsLvlRank", "n" to info.level, "rank" to L(info.rankKey)), Modifier.weight(1f), style = T.head, color = C.text); Text("${number(s.totalXp)} XP", style = T.sub, color = C.subtle) }
      Bar(info.progress.toFloat(), height = 8.dp)
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
      Fact(AppIcons.Flame, plural(s.liveStreak(), "statsDayOne", "statsDayMany"), L("statsCurrentStreak"), Modifier.weight(1f))
      Fact(AppIcons.Flame, plural(s.longestStreak, "statsDayOne", "statsDayMany"), L("statsLongestStreak"), Modifier.weight(1f))
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
      Fact(AppIcons.Decks, number(s.totalCardsReviewed), L("statsCardsReviewed"), Modifier.weight(1f))
      Fact(AppIcons.Check, L("statsHoursMinutes", "h" to s.totalStudyTime / 3600, "m" to s.totalStudyTime / 60 % 60), L("statsStudyTime"), Modifier.weight(1f))
    }
    val today = LocalDate.now()
    SectionTitle(L("statsThisWeek"))
    Bars((6L downTo 0).map { today.minusDays(it) }.map { it to (s.dailyReviews[DayKey.of(it)] ?: 0) })
    SectionTitle(L("statsComingUp"))
    val next = remember(store.version) { store.upcomingReviews() }
    Bars(next.mapIndexed { i, n -> today.plusDays(i + 1L) to n })
  }
}

@Composable
private fun Bars(days: List<Pair<LocalDate, Int>>) = Panel {
  val most = days.maxOf { it.second }.coerceAtLeast(1)
  Row(Modifier.fillMaxWidth().height(170.dp), Arrangement.spacedBy(12.dp), Alignment.Bottom) {
    for ((day, n) in days) Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(6.dp, Alignment.Bottom), Alignment.CenterHorizontally) {
      Text(number(n), style = T.footBold, color = if (n == 0) C.subtle else C.text)
      Box(Modifier.widthIn(max = 44.dp).fillMaxWidth().height((110 * n / most).coerceAtLeast(3).dp).background(if (n == 0) C.fill else C.sprig, RoundedCornerShape(8.dp)))
      Text(day.dayOfWeek.getDisplayName(TextStyle.SHORT, Strings.locale), style = T.small, color = C.subtle)
    }
  }
}

// Settings

@Composable
fun SettingsView() {
  val app = LocalApp.current
  val p = app.prefs
  val frame = LocalFrame.current
  Page(L("tabSettings"), 680.dp) {
    Panel {
      SettingRow(L("theme")) { Segments(listOf("system" to L("settingsThemeSystem"), "light" to L("settingsThemeLight"), "dark" to L("settingsThemeDark")), p.string(Prefs.THEME)) { p.set(Prefs.THEME, it) } }
      Line()
      SettingRow(L("language")) { Segments(listOf("system" to L("languageSystem"), "en" to "English", "de" to "Deutsch"), p.string(Prefs.LANGUAGE)) { p.set(Prefs.LANGUAGE, it); Strings.choice = it } }
      Line()
      SettingRow(D("Card Text Size", "Textgröße der Karten")) { Segments(listOf("small" to L("settingsTextSmall"), "medium" to L("settingsTextMedium"), "large" to L("settingsTextLarge"), "extraLarge" to L("settingsTextXLarge")), p.string(Prefs.CARD_TEXT_SIZE)) { p.set(Prefs.CARD_TEXT_SIZE, it) } }
    }
    Panel {
      SettingRow(L("settingsDailyGoal")) { Segments(listOf(10, 20, 30, 50, 100).map { it to "$it" }, p.dailyGoal) { p.set(Prefs.DAILY_GOAL, it) } }
      Line()
      SettingRow(D("New Cards per Day and Deck", "Neue Karten pro Tag und Deck")) { Segments(listOf(5, 10, 20, 50, 0).map { it to if (it == 0) "∞" else "$it" }, p.int(Prefs.NEW_PER_DAY)) { p.set(Prefs.NEW_PER_DAY, it); app.store.reload() } }
      Line()
      SettingRow(L("settingsRoundSize")) { Segments(listOf(20, 50, 100, 0).map { it to if (it == 0) L("settingsRoundAll") else "$it" }, p.int(Prefs.ROUND_SIZE)) { p.set(Prefs.ROUND_SIZE, it) } }
      Line()
      SettingRow(L("settingsSessionLength")) { Segments(listOf(10, 20, 30, 50).map { it to "$it" }, p.int(Prefs.SESSION_LENGTH)) { p.set(Prefs.SESSION_LENGTH, it) } }
      Line()
      SettingRow(L("settingsRepeatMissed")) { Switch(p.bool(Prefs.REPEAT_MISSED), { p.set(Prefs.REPEAT_MISSED, it) }) }
    }
    Panel {
      SettingRow(L("settingsBackUpEverything"), D("One file with all decks, files and progress. The phone apps read it too.", "Eine Datei mit allen Decks, Dateien und dem Fortschritt. Auch die Handy-Apps lesen sie.")) { QuietButton(L("save"), icon = AppIcons.Export) { pickTarget(frame, L("settingsBackUpEverything"), DesktopApp.backupName())?.let(app::backup) } }
      Line()
      SettingRow(L("settingsRestoreFromBackup"), D("Adds what is missing. Nothing here is replaced.", "Ergänzt, was fehlt. Nichts hier wird ersetzt.")) { QuietButton(L("settingsRestore"), icon = AppIcons.Import) { pickFiles(frame, L("settingsRestoreFromBackup"), listOf("json"), false).firstOrNull()?.let(app::restore) } }
      Line()
      SettingRow(D("Data Folder", "Datenordner"), app.root.path) { QuietButton(D("Open", "Öffnen"), icon = AppIcons.Folder) { app.open(app.root) } }
    }
    if (Updates.ending != null) Panel {
      val up = app.updates
      when (val s = up.state) {
        is Updates.State.Found -> {
          SettingRow(L("updateFound", "v" to s.release.version), L("updateInstalled", "v" to app.version) + " · " + L("updateSize", "n" to (s.release.size + 500_000) / 1_000_000)) { PrimaryButton(D("Download", "Laden"), icon = AppIcons.Download) { app.browse(s.release.url) } }
          Text(D("Close Sprig, then open the downloaded file. Your data stays.", "Schließe Sprig und öffne dann die geladene Datei. Deine Daten bleiben."), style = T.foot, color = C.subtle)
        }
        else -> SettingRow(when (s) { Updates.State.Checking -> L("updateChecking"); Updates.State.Current -> L("updateCurrent"); Updates.State.Failed -> L("updateCheckFailed"); else -> L("updateTitle") }, if (s == Updates.State.Failed) L("updateFailedHint") else L("updateInstalled", "v" to app.version)) {
          QuietButton(D("Check Now", "Jetzt suchen"), icon = AppIcons.Refresh, enabled = s != Updates.State.Checking) { up.check() }
        }
      }
      Line()
      SettingRow(L("updateAuto"), L("updateAutoFooter")) { Switch(p.bool(Prefs.UPDATE_AUTO), { p.set(Prefs.UPDATE_AUTO, it) }) }
    }
    Text("Sprig ${app.version} · © Mousewerk · GPL-3.0", style = T.foot, color = C.subtle)
  }
}
