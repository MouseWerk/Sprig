package com.mousewerk.sprig.ui

import androidx.activity.BackEventCompat
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.mousewerk.sprig.data.bringBack
import com.mousewerk.sprig.app.AppModel
import com.mousewerk.sprig.app.StudyRequest
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.News

private class Tab(val route: String, val key: String, val icon: ImageVector)

private val Glide = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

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
      "updates" -> { nav.home(); nav.go("settings"); nav.go("updates") }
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
    val wide = isWide()
    val inset = WindowInsets.navigationBars.getBottom(LocalDensity.current)
    val dense = LocalDensity.current
    // The bar lies over the screens, which keep its place free: when it comes or goes, nothing below moves
    var bar by remember { mutableIntStateOf(with(dense) { 80.dp.roundToPx() } + inset) }
    CompositionLocalProvider(LocalBar provides if (wide) PaddingValues(start = RAIL) else PaddingValues(bottom = with(dense) { bar.toDp() })) {
      Box(Modifier.fillMaxSize().background(C.screen)) {
        Screens(nav, app)
        AnimatedVisibility(showTabs && wide, enter = slideInHorizontally(tween(220)) { -it }, exit = slideOutHorizontally(tween(220)) { -it }) {
          NavigationRail(Modifier.width(RAIL).fillMaxHeight(), containerColor = C.screen) {
            Spacer(Modifier.weight(1f))
            for (t in tabs) NavigationRailItem(selected(t, route), { if (route != t.route) nav.tab(t.route) }, { Icon(t.icon, null) }, label = { Text(L(t.key), style = T.smallBold) },
              colors = NavigationRailItemDefaults.colors(selectedIconColor = C.sprig, selectedTextColor = C.sprig, indicatorColor = C.sprigFill, unselectedIconColor = C.subtle, unselectedTextColor = C.subtle))
            Spacer(Modifier.weight(1f))
          }
        }
        AnimatedVisibility(showTabs && !wide, Modifier.align(Alignment.BottomCenter), enter = slideInVertically(tween(220)) { it }, exit = slideOutVertically(tween(200)) { it }) {
          Column(Modifier.onSizeChanged { bar = it.height }) {
            if (app.player.track != null) MiniPlayer { nav.go("player") }
            NavigationBar(containerColor = C.surface, tonalElevation = 0.dp) {
              for (t in tabs) NavigationBarItem(selected(t, route), { if (route != t.route) nav.tab(t.route) }, { Icon(t.icon, null) },
                label = { Text(L(t.key), style = T.smallBold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                colors = NavigationBarItemDefaults.colors(selectedIconColor = C.sprig, selectedTextColor = C.sprig, indicatorColor = C.sprigFill, unselectedIconColor = C.subtle, unselectedTextColor = C.subtle))
            }
          }
        }
        SnackbarHost(app.snackbar, Modifier.align(Alignment.BottomCenter).then(if (showTabs && !wide) Modifier.padding(bottom = with(dense) { bar.toDp() }) else Modifier.navigationBarsPadding().padding(bottom = if (route.startsWith("reader/")) 60.dp else 0.dp))) { Snackbar(it, shape = RoundedCornerShape(18.dp), containerColor = C.raised, contentColor = C.text, actionColor = C.sprig, dismissActionContentColor = C.subtle) }
      }
    }
      if (drop.over) DropHint()
    }
    IncomingSheets()
    FilePicker()
    val gone = app.missingCards
    val shut = { app.notice = null; app.missingCards = emptyList() }
    app.notice?.let { n -> AlertDialog(shut, {
      if (gone.isEmpty()) TextButton(shut) { Text("OK") }
      else TextButton({ shut(); app.store.bringBack(gone); app.haptics.play(com.mousewerk.sprig.app.Haptics.Event.CORRECT) }) { Text(L("restoreBringBack")) }
    }, dismissButton = if (gone.isEmpty()) null else ({ TextButton(shut) { Text(L("restoreLeaveOut")) } }), text = { Text(n, style = T.body, color = C.text) }, containerColor = C.raised) }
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

private val RAIL = 80.dp
/** The room the tabs take, for the screens that show them. */
private val LocalBar = staticCompositionLocalOf { PaddingValues() }

/** One screen as a sheet of its own: with room for the tabs, and a soft shadow at its sides that shows while it slides over another. */
@Composable
private fun Sheet(tabbed: Boolean, content: @Composable () -> Unit) {
  val dark = C.text.copy(alpha = 0.10f)
  Box(Modifier.fillMaxSize().drawBehind {
    val w = 22.dp.toPx()
    drawRect(Brush.horizontalGradient(listOf(Color.Transparent, dark), -w, 0f), Offset(-w, 0f), Size(w, size.height))
    drawRect(Brush.horizontalGradient(listOf(dark, Color.Transparent), size.width, size.width + w), Offset(size.width, 0f), Size(w, size.height))
  }.background(C.screen).then(if (tabbed) Modifier.padding(LocalBar.current) else Modifier)) { content() }
}

private fun NavGraphBuilder.screen(route: String, content: @Composable (NavBackStackEntry) -> Unit) = composable(route) { e ->
  Sheet(tabs.any { it.route == route } || isWide() && (route == "deck/{id}" || route.startsWith("folder"))) { content(e) }
}

@Composable
private fun Screens(nav: NavHostController, app: AppModel) {
  val still = reduceMotion
  val tabRoutes = remember { tabs.map { it.route } }
  fun fades(a: NavBackStackEntry, b: NavBackStackEntry) = still || a.destination.route in tabRoutes && b.destination.route in tabRoutes
  // Forward a screen slides over the last one, back it slides off again and follows the finger; neither turns see-through
  NavHost(nav, "home", Modifier.fillMaxSize(),
    enterTransition = { if (fades(initialState, targetState)) fadeIn(tween(180)) else slideInHorizontally(tween(320, easing = Glide)) { it } },
    exitTransition = { if (fades(initialState, targetState)) fadeOut(tween(160)) else slideOutHorizontally(tween(320, easing = Glide)) { -it / 4 } },
    popEnterTransition = { if (fades(initialState, targetState)) fadeIn(tween(180)) else slideInHorizontally(tween(300, easing = Glide)) { -it / 4 } },
    popExitTransition = { if (fades(initialState, targetState)) fadeOut(tween(160)) else slideOutHorizontally(tween(300, easing = Glide)) { it } },
    predictivePopEnterTransition = { edge -> if (fades(initialState, targetState)) fadeIn(tween(180)) else slideInHorizontally(tween(300, easing = LinearEasing)) { if (edge == BackEventCompat.EDGE_RIGHT) it / 4 else -it / 4 } },
    predictivePopExitTransition = { edge -> if (fades(initialState, targetState)) fadeOut(tween(160)) else slideOutHorizontally(tween(300, easing = LinearEasing)) { if (edge == BackEventCompat.EDGE_RIGHT) -it else it } }) {
    val back: () -> Unit = { nav.popBackStack() }
    screen("home") { HomeScreen() }
    screen("decks") { DecksScreen(null) }
    screen("tags") { TagsScreen() }
    screen("tag/{name}") { TagScreen(it.arguments?.getString("name") ?: "") }
    screen("folder/{id}") { DecksScreen(it.arguments?.getString("id")) }
    screen("deck/{id}") { DeckScreen(it.arguments?.getString("id") ?: "") }
    screen("pictureCards/{id}") { OcclusionScreen(it.arguments?.getString("id") ?: "") }
    screen("notebook/{id}") { NotebookScreen(it.arguments?.getString("id") ?: "") }
    screen("noteCards/{id}") { NoteCardsScreen(it.arguments?.getString("id") ?: "", false) }
    screen("noteCards/{id}/notes") { NoteCardsScreen(it.arguments?.getString("id") ?: "", true) }
    screen("library") { LibraryScreen(null) }
    screen("library/{id}") { LibraryScreen(it.arguments?.getString("id")) }
    screen("reader/{id}") { ReaderScreen(it.arguments?.getString("id") ?: "") }
    screen("audio") { AudioScreen(null) }
    screen("audio/{id}") { AudioScreen(it.arguments?.getString("id")) }
    screen("player") { PlayerScreen() }
    screen("stats") { StatsScreen() }
    screen("achievements") { AchievementsScreen() }
    screen("settings") { SettingsScreen() }
    screen("homeLayout") { HomeLayoutScreen() }
    screen("intro") { Onboarding(back) }
    screen("news") { WhatsNew(back) }
    screen("speech") { SpeechScreen() }
    screen("voices/{language}") { VoicesScreen(it.arguments?.getString("language") ?: "en") }
    screen("readerSettings") { ReaderSettingsScreen() }
    screen("updates") { UpdatesScreen() }
    screen("credits") { CreditsScreen() }
    screen("sync") { SyncScreen() }
    screen("upload") { UploadScreen() }
    screen("grove") { GroveScreen() }
    screen("focus") { FocusScreen() }
    screen("study") {
      val request = app.study
      DisposableEffect(Unit) { onDispose { if (nav.currentDestination?.route != "study") app.study = null } }
      if (request == null) LaunchedEffect(Unit) { nav.popBackStack("study", true) } else key(request) { StudyScreen(request, back) }
    }
  }
}
