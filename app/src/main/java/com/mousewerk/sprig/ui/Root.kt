package com.mousewerk.sprig.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.LibraryBooks
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.mousewerk.sprig.app.AppModel
import com.mousewerk.sprig.app.StudyRequest
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.News

private class Tab(val route: String, val key: String, val icon: ImageVector)

private val tabs = listOf(Tab("home", "home", Icons.Rounded.Home), Tab("decks", "decks", Icons.Rounded.Style), Tab("library", "library", Icons.AutoMirrored.Rounded.LibraryBooks),
  Tab("audio", "audio", Icons.Rounded.Headphones), Tab("stats", "stats", Icons.Rounded.BarChart))

/** Goes to a screen once, even when tapped twice. */
fun NavController.go(route: String) { if (currentDestination?.route != route) navigate(route) { launchSingleTop = true } }

/** What a screen shows was deleted: leaves it, unless it's already on its way out. */
@Composable
fun Gone() {
  val nav = LocalNav.current
  val entry = androidx.lifecycle.compose.LocalLifecycleOwner.current
  LaunchedEffect(Unit) { if (nav.currentBackStackEntry === entry) nav.popBackStack() }
}

private fun NavController.tab(route: String) = navigate(route) { popUpTo(graph.findStartDestination().id) { saveState = true }; launchSingleTop = true; restoreState = true }

/** Closes everything that is open and shows a tab's first screen. */
fun NavController.home(route: String = "home") {
  popBackStack(graph.findStartDestination().id, false)
  if (route != "home") tab(route)
}

val LocalNav = staticCompositionLocalOf<NavHostController> { error("No navigation") }

@Composable
fun Root(app: AppModel) {
  Main(app)
  // Last, so its window lies above any screen, sheet or dialog
  if (app.notSaved) AlertDialog({ app.notSaved = false }, { TextButton({ app.notSaved = false }) { Text("OK") } }, title = { Text(L("saveFailedTitle"), style = T.title3) },
    text = { Text(L("saveFailedMessage"), style = T.body) }, containerColor = C.raised, titleContentColor = C.text, textContentColor = C.text)
}

@Composable
private fun Main(app: AppModel) {
  if (!app.prefs.bool(Prefs.ONBOARDED)) { Onboarding(); return }
  if (News.due(true, app.prefs.int(Prefs.NEWS_SEEN))) { WhatsNew { app.prefs.set(Prefs.NEWS_SEEN, News.EDITION) }; return }
  val nav = rememberNavController()
  val entry by nav.currentBackStackEntryAsState()
  val route = entry?.destination?.route ?: "home"
  val showTabs = tabs.any { it.route == route } || (isWide() && (route == "deck/{id}" || route.startsWith("folder")))
  // A new study round comes to the front, over whatever is open
  LaunchedEffect(app.study) { if (app.study != null) nav.go("study") }
  LaunchedEffect(app.link) {
    val link = app.link ?: return@LaunchedEffect
    app.link = null
    // These come from a running timer or player: just bring it to the front, don't end the round
    if (link.host == "listen" && app.study != null || link.host == "focus" && nav.currentDestination?.route == "focus") return@LaunchedEffect
    // Only one open round, focus or document is kept in front; nothing opens hidden behind it
    app.study = null
    when (link.host) {
      "study" -> {
        val deck = app.store.deck(link.getQueryParameter("deckId"))
        nav.home()
        app.study = if (deck != null) StudyRequest(StudyRequest.Kind.SWIPE, deck.id, false) else StudyRequest.plan(app.store.todayPlan().entries)
      }
      "focus" -> { nav.home(); nav.go("focus") }
      "import" -> { nav.home("decks"); app.pickFiles = true }
      "deck" -> { nav.home("decks"); link.getQueryParameter("id")?.let { if (app.store.deck(it) != null) nav.go("deck/$it") } }
      "audio" -> { nav.home("audio"); if (app.player.track != null) nav.go("player") }
      "read" -> {
        nav.home("library")
        (app.store.document(link.getQueryParameter("id")) ?: app.store.documents.filter { it.lastReadAt != null }.maxByOrNull { it.lastReadAt!! })?.let { nav.go("reader/${it.id}") }
      }
      else -> nav.home()
    }
  }
  CompositionLocalProvider(LocalNav provides nav) {
    val activity = LocalActivity.current
    val drop = remember(activity) { DropTarget(app, activity) }
    Box(Modifier.dragAndDropTarget({ true }, drop)) {
    Row(Modifier.fillMaxSize().background(C.screen)) {
      if (showTabs && isWide()) NavigationRail(containerColor = C.screen) {
        Spacer(Modifier.weight(1f))
        for (t in tabs) NavigationRailItem(selected(t, route), { if (route != t.route) nav.tab(t.route) }, { Icon(t.icon, null) }, label = { Text(L(t.key), style = T.smallBold) },
          colors = NavigationRailItemDefaults.colors(selectedIconColor = C.sprig, selectedTextColor = C.sprig, indicatorColor = C.sprigFill, unselectedIconColor = C.subtle, unselectedTextColor = C.subtle))
        Spacer(Modifier.weight(1f))
      }
      Column(Modifier.weight(1f)) {
        Box(Modifier.weight(1f)) {
          Screens(nav, app)
          SnackbarHost(app.snackbar, Modifier.align(Alignment.BottomCenter).then(if (showTabs && !isWide()) Modifier else Modifier.navigationBarsPadding().padding(bottom = if (route?.startsWith("reader/") == true) 60.dp else 0.dp))) { Snackbar(it, shape = RoundedCornerShape(18.dp), containerColor = C.raised, contentColor = C.text, actionColor = C.sprig, dismissActionContentColor = C.subtle) }
        }
        if (showTabs && !isWide()) {
          if (app.player.track != null) MiniPlayer { nav.go("player") }
          NavigationBar(containerColor = C.surface, tonalElevation = 0.dp) {
            for (t in tabs) NavigationBarItem(selected(t, route), { if (route != t.route) nav.tab(t.route) }, { Icon(t.icon, null) },
              label = { Text(L(t.key), style = T.smallBold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
              colors = NavigationBarItemDefaults.colors(selectedIconColor = C.sprig, selectedTextColor = C.sprig, indicatorColor = C.sprigFill, unselectedIconColor = C.subtle, unselectedTextColor = C.subtle))
          }
        }
      }
    }
      if (drop.over) DropHint()
    }
    IncomingSheets()
    FilePicker()
    app.notice?.let { n -> AlertDialog({ app.notice = null }, { TextButton({ app.notice = null }) { Text("OK") } }, text = { Text(n, style = T.body, color = C.text) }, containerColor = C.raised) }
    app.busy?.let { b -> AlertDialog({}, {}, containerColor = C.raised, text = { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) { CircularProgressIndicator(Modifier.size(28.dp)); Text(b, style = T.body, color = C.text) } }) }
  }
}

/** Instead of the app when storage is so full that the data can't be opened. */
@Composable
fun NoSpace(again: () -> Unit) = Box(Modifier.fillMaxSize().background(C.screen).safeDrawingPadding().verticalScroll(rememberScrollState()), Alignment.Center) {
  Empty(Icons.Rounded.SdStorage, L("noSpaceTitle"), L("noSpaceText"), Modifier.widthIn(max = 460.dp)) { PrimaryButton(L("syncTryAgain"), Modifier.padding(top = 8.dp), onClick = again) }
}

/** Files dragged in from another app, side by side on a tablet for instance, are imported like picked ones. */
private class DropTarget(private val app: AppModel, private val activity: android.app.Activity?) : DragAndDropTarget {
  var over by mutableStateOf(false)
  override fun onEntered(event: DragAndDropEvent) { over = true }
  override fun onExited(event: DragAndDropEvent) { over = false }
  override fun onEnded(event: DragAndDropEvent) { over = false }
  override fun onDrop(event: DragAndDropEvent): Boolean {
    over = false
    val e = event.toAndroidDragEvent()
    val clip = e.clipData ?: return false
    val uris = (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
    // Dragged text becomes cards, like shared text
    if (uris.isEmpty()) return (0 until clip.itemCount).firstNotNullOfOrNull { clip.getItemAt(it).text?.toString()?.takeIf(String::isNotBlank) }?.let { app.receiveText(it); true } ?: false
    // The right to read the files; it lasts as long as the activity
    activity?.requestDragAndDropPermissions(e)
    return app.receiveForeign(uris)
  }
}

@Composable
private fun DropHint() = Box(Modifier.fillMaxSize().padding(8.dp).border(3.dp, C.sprig, RoundedCornerShape(28.dp)).background(C.screen.copy(alpha = 0.7f), RoundedCornerShape(28.dp)), Alignment.Center) {
  Row(Modifier.background(C.raised, RoundedCornerShape(24.dp)).padding(24.dp, 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Icon(Icons.Rounded.FileOpen, null, tint = C.sprig); Text(L("dropToImport"), style = T.head, color = C.text)
  }
}

private fun selected(t: Tab, route: String) = route == t.route || t.route == "decks" && (route == "deck/{id}" || route.startsWith("folder"))

@Composable
private fun Screens(nav: NavHostController, app: AppModel) {
  val still = reduceMotion
  val tabRoutes = remember { tabs.map { it.route } }
  NavHost(nav, "home", Modifier.fillMaxSize(),
    enterTransition = { if (still || targetState.destination.route in tabRoutes) fadeIn(tween(180)) else slideIntoContainer(SlideDirection.Start, tween(280)) { it / 5 } + fadeIn(tween(220)) },
    exitTransition = { fadeOut(tween(160)) },
    popEnterTransition = { fadeIn(tween(200)) },
    popExitTransition = { if (still || initialState.destination.route in tabRoutes) fadeOut(tween(160)) else scaleOut(tween(240), 0.94f) + fadeOut(tween(200)) }) {
    val back: () -> Unit = { nav.popBackStack() }
    composable("home") { HomeScreen() }
    composable("decks") { DecksScreen(null) }
    composable("folder/{id}") { DecksScreen(it.arguments?.getString("id")) }
    composable("deck/{id}") { DeckScreen(it.arguments?.getString("id") ?: "") }
    composable("pictureCards/{id}") { OcclusionScreen(it.arguments?.getString("id") ?: "") }
    composable("notebook/{id}") { NotebookScreen(it.arguments?.getString("id") ?: "") }
    composable("noteCards/{id}") { NoteCardsScreen(it.arguments?.getString("id") ?: "", false) }
    composable("noteCards/{id}/notes") { NoteCardsScreen(it.arguments?.getString("id") ?: "", true) }
    composable("library") { LibraryScreen(null) }
    composable("library/{id}") { LibraryScreen(it.arguments?.getString("id")) }
    composable("reader/{id}") { ReaderScreen(it.arguments?.getString("id") ?: "") }
    composable("audio") { AudioScreen(null) }
    composable("audio/{id}") { AudioScreen(it.arguments?.getString("id")) }
    composable("player") { PlayerScreen() }
    composable("stats") { StatsScreen() }
    composable("achievements") { AchievementsScreen() }
    composable("settings") { SettingsScreen() }
    composable("homeLayout") { HomeLayoutScreen() }
    composable("intro") { Onboarding(back) }
    composable("news") { WhatsNew(back) }
    composable("readerSettings") { ReaderSettingsScreen() }
    composable("credits") { CreditsScreen() }
    composable("sync") { SyncScreen() }
    composable("upload") { UploadScreen() }
    composable("grove") { GroveScreen() }
    composable("focus", enterTransition = { fadeIn(tween(240)) + scaleIn(tween(240), 0.96f) }) { FocusScreen() }
    composable("study", enterTransition = { fadeIn(tween(240)) + scaleIn(tween(240), 0.96f) }) {
      val request = app.study
      DisposableEffect(Unit) { onDispose { if (nav.currentDestination?.route != "study") app.study = null } }
      if (request == null) LaunchedEffect(Unit) { nav.popBackStack("study", true) } else key(request) { StudyScreen(request, back) }
    }
  }
}
