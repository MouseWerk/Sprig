@file:OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)

package com.mousewerk.sprig.desktop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.MenuBar
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.ui.C
import com.mousewerk.sprig.ui.SprigTheme
import com.mousewerk.sprig.ui.T
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.awt.Dimension
import java.awt.Frame
import java.awt.datatransfer.DataFlavor
import java.io.File
import javax.swing.JOptionPane
import javax.swing.SwingUtilities

/** `--sync` opens the sync right away, for a shortcut. Files (a double-clicked `.sprig`) are imported. */
fun main(args: Array<String>) {
  val root = dataFolder()
  val lock = lockData(root)
  val inbox = Inbox(root)
  val given = args.filter { !it.startsWith("--") }.map(::File).filter { it.isFile }
  // Only one window has the data: the open one gets the files and comes to the front
  if (lock == null) { inbox.leave(given); return }
  inbox.take()
  val app = try { DesktopApp(root) } catch (e: Exception) {
    e.printStackTrace()
    JOptionPane.showMessageDialog(null, D("Sprig can't open its data in\n$root\n\n${e.message}", "Sprig kann seine Daten nicht öffnen:\n$root\n\n${e.message}"), "Sprig", JOptionPane.ERROR_MESSAGE); return
  }
  if ("--sync" in args) app.place = Place.Sync
  val icon = BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(DesktopApp::class.java.getResourceAsStream("/sprig-icon.png")!!.use { it.readBytes() }).toComposeImageBitmap())
  val state = WindowMemory.read(app.prefs.string(WindowMemory.KEY)) ?: WindowState(size = DpSize(1120.dp, 780.dp))
  fun end() { WindowMemory.text(state)?.let { app.prefs.set(WindowMemory.KEY, it) }; app.close() }
  if (given.isNotEmpty()) app.import(given)
  if (isMac) macHandlers(app, ::end)
  application {
    Window({ end(); exitApplication() }, state, title = "Sprig", icon = icon, onPreviewKeyEvent = { !isMac && shortcut(app, it) }) {
      if (isMac) MacMenu(app)
      LaunchedEffect(Unit) { window.minimumSize = Dimension(860, 600) }
      // A new day brings new cards, also in a window that stays open
      LaunchedEffect(Unit) { while (true) { app.updates.checkDaily(); delay(60_000); app.store.dayMayHaveChanged() } }
      LaunchedEffect(Unit) { while (true) {
        delay(700)
        // Waits while an import still runs
        val files = (if (app.busy == null) withContext(Dispatchers.IO) { runCatching { inbox.take() }.getOrNull() } else null) ?: continue
        state.isMinimized = false; window.toFront(); window.requestFocus()
        app.receive(files)
      } }
      Root(app, window)
    }
  }
}

/** Ctrl with a key, on Windows; a Mac has them in its menu. */
fun shortcut(app: DesktopApp, e: KeyEvent): Boolean {
  if (e.type != KeyEventType.KeyDown || !e.isCtrlPressed || e.isAltPressed || e.isShiftPressed || app.studying || app.busy != null) return false
  when (e.key) {
    Key.One -> app.go(Place.Home); Key.Two -> app.go(Place.Decks); Key.Three -> app.go(Place.Library); Key.Four -> app.go(Place.Stats)
    Key.Five -> app.go(Place.Sync); Key.Comma -> app.go(Place.Settings); Key.F -> app.search()
    else -> return false
  }
  return true
}

@Composable
private fun FrameWindowScope.MacMenu(app: DesktopApp) = MenuBar {
  val free = !app.studying && app.busy == null
  fun cmd(k: Key) = KeyShortcut(k, meta = true)
  Menu(D("File", "Ablage")) {
    Item(L("decksImportFile"), enabled = free, shortcut = cmd(Key.O)) { app.import(pickFiles(window, L("decksImportFile"), cardFiles + "pdf")) }
    Item(L("syncTitle"), enabled = free, shortcut = cmd(Key.Five)) { app.go(Place.Sync) }
  }
  Menu(D("Go", "Gehe zu")) {
    Item(L("home"), enabled = free, shortcut = cmd(Key.One)) { app.go(Place.Home) }
    Item(L("homeSectionDecks"), enabled = free, shortcut = cmd(Key.Two)) { app.go(Place.Decks) }
    Item(L("explore"), enabled = free, shortcut = cmd(Key.Three)) { app.go(Place.Library) }
    Item(L("stats"), enabled = free, shortcut = cmd(Key.Four)) { app.go(Place.Stats) }
    Separator()
    Item(D("Search", "Suchen"), enabled = free, shortcut = cmd(Key.F)) { app.search() }
  }
}

/** The Mac's own app menu: Settings, About and Quit, and files opened in the Finder. */
private fun macHandlers(app: DesktopApp, end: () -> Unit) {
  val d = runCatching { Desktop.getDesktop() }.getOrNull() ?: return
  fun later(work: () -> Unit) = SwingUtilities.invokeLater(work)
  runCatching { d.setPreferencesHandler { later { if (!app.studying) app.go(Place.Settings) } } }
  runCatching { d.setAboutHandler { later { app.notice = "Sprig ${app.version}\n© Mousewerk · GPL-3.0" } } }
  // Quitting from the menu closes no window, so it has to save by itself
  runCatching { d.setQuitHandler { _, answer -> runCatching(end); answer.performQuit() } }
  runCatching { d.setOpenFileHandler { e -> later { app.receive(e.files) } } }
}

@Composable
fun Root(app: DesktopApp, frame: Frame?) = CompositionLocalProvider(LocalApp provides app, LocalFrame provides frame) {
  SprigTheme(app.prefs.string(Prefs.THEME)) {
    val drop = remember { object : DragAndDropTarget {
      override fun onDrop(event: DragAndDropEvent): Boolean {
        val files = runCatching { (event.awtTransferable.getTransferData(DataFlavor.javaFileListFlavor) as List<*>).filterIsInstance<File>().filter { it.isFile } }.getOrDefault(emptyList())
        if (files.isEmpty() || app.studying) return false
        app.import(files); return true
      }
    } }
    Row(Modifier.fillMaxSize().background(C.screen).dragAndDropTarget({ true }, drop)) {
      Sidebar(app)
      Box(Modifier.weight(1f).fillMaxHeight()) {
        when (val p = app.place) {
          Place.Home -> HomeView(); Place.Decks -> DecksView(); is Place.InDeck -> DeckView(p.id); is Place.Study -> key(p) { StudyView(p) }; is Place.Practice -> key(p) { PracticeView(p) }
          Place.Library -> LibraryView(); is Place.Reader -> ReaderView(p.document); Place.Stats -> StatsView(); Place.Sync -> SyncView(); Place.Settings -> SettingsView()
        }
        app.message?.let { m ->
          // In a round the main button is at the bottom
          Row(Modifier.align(if (app.studying) Alignment.TopCenter else Alignment.BottomCenter).padding(24.dp).background(C.text, RoundedCornerShape(16.dp)).padding(start = 18.dp, end = if (m.undo == null) 18.dp else 6.dp).heightIn(min = 46.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(m.text, style = T.sub, color = C.screen); if (m.undo != null) TextButton(app::undoMessage) { Text(L("undo"), style = T.subBold, color = C.leafPale) }
          }
        }
        app.busy?.let { Box(Modifier.fillMaxSize().background(C.screen.copy(alpha = 0.8f)).clickable(enabled = false) {}, Alignment.Center) { Column(verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator(color = C.sprig); Text(it, style = T.head, color = C.text) } } }
      }
    }
    app.notice?.let { AlertDialog({ app.notice = null }, { TextButton({ app.notice = null }) { Text("OK") } }, text = { Text(it) }) }
    if (app.notSaved) AlertDialog({ app.notSaved = false }, { TextButton({ app.notSaved = false; app.store.db.saveAgain() }) { Text(L("syncTryAgain")) } }, title = { Text(L("saveFailedTitle")) }, text = { Text(D("There is no room on the disk. Free some space; Sprig keeps your changes until then.", "Auf dem Datenträger ist kein Platz. Schaffe etwas Platz; Sprig behält deine Änderungen so lange.")) })
  }
}

@Composable
private fun Sidebar(app: DesktopApp) = Column(Modifier.width(212.dp).fillMaxHeight().background(C.surface).padding(horizontal = 12.dp, vertical = 20.dp), Arrangement.spacedBy(4.dp)) {
  Row(Modifier.padding(start = 10.dp, bottom = 18.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { androidx.compose.material3.Icon(AppIcons.Eco, null, Modifier.size(26.dp), C.sprig); Text("Sprig", style = T.title3, color = C.text) }
  val now = app.place
  SideItem(AppIcons.Home, L("home"), now == Place.Home) { app.go(Place.Home) }
  SideItem(AppIcons.Decks, L("homeSectionDecks"), now == Place.Decks || now is Place.InDeck) { app.go(Place.Decks) }
  SideItem(AppIcons.Library, L("explore"), now == Place.Library || now is Place.Reader) { app.go(Place.Library) }
  SideItem(AppIcons.Stats, L("stats"), now == Place.Stats) { app.go(Place.Stats) }
  Spacer(Modifier.weight(1f))
  SideItem(AppIcons.Sync, D("Sync", "Abgleichen"), now == Place.Sync) { app.go(Place.Sync) }
  SideItem(AppIcons.Settings, L("tabSettings"), now == Place.Settings) { app.go(Place.Settings) }
}

@Composable
private fun SideItem(icon: ImageVector, name: String, on: Boolean, open: () -> Unit) =
  Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (on) C.sprigFill else C.surface).clickable(role = Role.Tab, onClick = open).padding(horizontal = 12.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Icon(icon, null, Modifier.size(21.dp), if (on) C.sprig else C.subtle); Text(name, style = if (on) T.subBold else T.sub, color = if (on) C.sprig else C.text)
  }
