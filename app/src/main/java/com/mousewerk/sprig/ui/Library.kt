package com.mousewerk.sprig.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.app.Covers
import com.mousewerk.sprig.app.Imported
import com.mousewerk.sprig.app.PdfDoc
import com.mousewerk.sprig.app.photosToPdf
import com.mousewerk.sprig.app.pickInto
import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.PdfMarks
import com.mousewerk.sprig.domain.plural
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** The first page of a PDF as a small sheet of paper. */
@Composable
fun Cover(d: Document, width: Dp, modifier: Modifier = Modifier) {
  val app = LocalApp.current
  val c = LocalContext.current
  val file = File(app.files.library, d.fileName)
  val picture by produceState(Covers.ready(file), d.fileName) { if (value == null) value = Covers.of(c, file) }
  Box(modifier.size(width, width * 1.35f).clip(RoundedCornerShape(8.dp)).background(if (picture == null) C.sprigFill else Color.White).border(1.dp, C.line, RoundedCornerShape(8.dp)), Alignment.Center) {
    picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), Alignment.TopCenter, ContentScale.Crop) } ?: Icon(Icons.Rounded.PictureAsPdf, null, tint = C.sprig)
  }
}

private fun place(d: Document) = if (d.totalPages > 0) L("explorePageOf", "page" to d.page + 1, "total" to d.totalPages, "pct" to (d.progress * 100).toInt()) else L("pdfDocument")

@Composable
fun LibraryScreen(folder: String?) {
  val app = LocalApp.current
  val nav = LocalNav.current
  val store = app.store
  var query by rememberSaveable { mutableStateOf("") }
  val pick = remember { Picking() }
  val photos = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia(100)) { uris ->
    if (uris.isNotEmpty()) app.scope.launch {
      app.busy = L("settingsWorking")
      val r = app.photosToPdf(uris, folder)
      app.busy = null
      if (r is Imported.Pdf) nav.go("reader/${r.document.id}") else if (r is Imported.Failed) app.notice = r.message
    }
  }
  var newFolder by remember { mutableStateOf(false) }
  val here = store.folders.firstOrNull { it.id == folder }
  if (folder != null && here == null) { Gone(); return }
  val sort = app.prefs.string(Prefs.LIBRARY_SORT)
  val q = query.trim()
  val docs = sorted(store.documents.filter { if (q.isEmpty()) it.folderId == folder else it.name.contains(q, true) }, sort, { it.name }, { it.createdAt })
  val folders = if (folder == null && q.isEmpty()) sorted(store.folders(FolderKind.PDF), sort, { it.name }, { it.createdAt }) else emptyList()
  val reading = if (folder == null && q.isEmpty()) store.documents.filter { it.lastReadAt != null }.maxByOrNull { it.lastReadAt!! } else null
  Screen(here?.name ?: L("library"), back = if (folder == null) null else ({ nav.popBackStack() }), large = folder == null && !isWide(), actions = {
    if (pick.on) TextButton({ pick.stop() }) { Text(L("swipeDone"), style = T.bodyBold, color = C.sprig) } else {
    SortButton(Prefs.LIBRARY_SORT)
    var menu by remember { mutableStateOf(false) }
    Box {
      IconBtn(Icons.Rounded.Add, L("a11yAddPdfDocument")) { menu = true }
      Menu(menu, { menu = false }) {
        MenuItem(L("addPdfDocument"), Icons.Rounded.NoteAdd) { menu = false; app.pickInto(folder) }
        MenuItem(L("photosPdf"), Icons.Rounded.AddPhotoAlternate) { menu = false; photos.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        if (folder == null) MenuItem(L("newFolder"), Icons.Rounded.CreateNewFolder) { menu = false; newFolder = true }
        if (docs.isNotEmpty()) MenuItem(L("select"), Icons.Rounded.Checklist) { menu = false; pick.start() }
        MenuItem(L("uploadTitle"), Icons.Rounded.Wifi) { menu = false; nav.go("upload") }
      }
    }
    }
  }, bottom = { PickingBar(pick, FolderKind.PDF, { ids, to -> ids.forEach { store.document(it)?.let { d -> store.save(d.copy(folderId = to)) } } }, { ids -> ids.forEach { store.document(it)?.let(store::delete) } }) }) { p ->
    LazyColumn(Modifier.fillMaxSize().consumeWindowInsets(p).imePadding(), contentPadding = PaddingValues(Dim.gutter, p.calculateTopPadding() + 4.dp, Dim.gutter, p.calculateBottomPadding() + 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
      val wide = Modifier.widthIn(max = Dim.readable)
      if (store.documents.isNotEmpty()) item("search") { SearchField(query, { query = it }, L("librarySearchPrompt"), wide) }
      if (reading != null) item("reading") {
        SCard(wide, onClick = { nav.go("reader/${reading.id}") }) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Cover(reading, 68.dp)
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
              Text(L("continueReading"), style = T.footBold, color = C.sprig)
              Text(reading.name, style = T.title3, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
              Text(place(reading), style = T.sub, color = C.subtle)
              Bar(reading.progress, Modifier.padding(top = 6.dp), 6.dp)
            }
          }
        }
      }
      if (folders.isNotEmpty()) item("folders") {
        Group(wide, L("folders")) { folders.forEachIndexed { i, f -> if (i > 0) Line(76.dp); val n = store.documents.count { it.folderId == f.id }; FolderRow(f, plural(n, "filesCountOne", "filesCountMany")) { nav.go("library/${f.id}") } } }
      }
      if (docs.isNotEmpty()) item("docs") { Group(wide) { docs.forEachIndexed { i, d -> if (i > 0) Line(76.dp); key(d.id) { DocumentRow(d, pick) } } } }
      if (docs.isEmpty() && folders.isEmpty()) item("empty") {
        if (q.isNotEmpty()) Empty(Icons.Rounded.SearchOff, L("decksNoResultsTitle"), L("decksNoResultsText", "query" to q), wide)
        else SCard(wide) { Empty(Icons.Rounded.PictureAsPdf, L("libraryEmptyTitle"), L("libraryEmptyText")) { PrimaryButton(L("addPdfDocument"), Modifier.padding(top = 8.dp), Icons.Rounded.Add) { app.pickInto(folder) } } }
      }
    }
  }
  if (newFolder) AskName(L("newFolder"), "", L("folderName"), L("create"), { newFolder = false }) { store.createFolder(it, FolderKind.PDF) }
}

@Composable
private fun DocumentRow(d: Document, pick: Picking) {
  val app = LocalApp.current
  val nav = LocalNav.current
  val c = LocalContext.current
  var rename by remember { mutableStateOf(false) }
  var move by remember { mutableStateOf(false) }
  var delete by remember { mutableStateOf(false) }
  val on = d.id in pick.ids
  ListRowFrame(Modifier.semantics { if (pick.on) selected = on }, { if (pick.on) pick.toggle(d.id) else nav.go("reader/${d.id}") }) {
    if (pick.on) PickMark(on)
    Cover(d, 44.dp)
    Column(Modifier.weight(1f)) {
      Text(d.name, style = T.bodyBold, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
      Text(if (d.lastReadAt == null && d.totalPages > 0) plural(d.totalPages, "pagesCountOne", "pagesCountMany") else place(d), style = T.sub, color = C.subtle)
    }
    if (!pick.on) RowMenu { close ->
      MenuItem(L("libraryRename"), Icons.Rounded.Edit) { close(); rename = true }
      MenuItem(L("moveToFolder"), Icons.AutoMirrored.Rounded.DriveFileMove) { close(); move = true }
      MenuItem(L("libraryShare"), Icons.Rounded.Share) { close(); app.sharePdf(c, d) }
      if (remember { File(app.files.library, d.fileName + ".ink").isFile }) MenuItem(L("readerShareMarked"), Icons.Rounded.BorderColor) { close(); app.sharePdf(c, d, true) }
      MenuItem(L("delete"), Icons.Rounded.Delete, danger = true) { close(); delete = true }
    }
  }
  if (rename) AskName(L("exploreEditDocument"), d.name, L("exploreDocumentName"), L("saveChanges"), { rename = false }) { app.store.save((app.store.document(d.id) ?: d).copy(name = it)) }
  if (move) MoveSheet(app.store.folders(FolderKind.PDF), d.folderId, { move = false }) { app.store.save((app.store.document(d.id) ?: d).copy(folderId = it)) }
  if (delete) Ask(L("exploreDeleteDocument"), L("exploreDeleteDocumentMessage", "name" to d.name), L("delete"), true, { delete = false }) { app.store.delete(d); app.toast(L("exploreItemDeleted", "name" to d.name)) }
}

/** Shares a copy under the document's own name, with all marks in it or with none. */
fun com.mousewerk.sprig.app.AppModel.sharePdf(c: android.content.Context, d: Document, marked: Boolean = false) {
  scope.launch {
    if (marked) busy = L("settingsWorking")
    var clean = true
    val copy = withContext(Dispatchers.IO) { runCatching {
      val dir = File(context.cacheDir, "share/pdf").apply { deleteRecursively(); mkdirs() }
      val from = File(files.library, d.fileName)
      val to = File(dir, FileStore.safeName(d.name.removeSuffix(".pdf"), "document") + ".pdf")
      val inside = PdfMarks.content(from)
      if (inside == null) { check(!marked); from.copyTo(to, true) }
      else {
        // Marks that went through a sync are in the file already, removed ones perhaps in its older parts
        val all = marks.get(d.fileName).adopt(inside).named()
        // Marks nobody has looked at yet came with the file and belong to it
        val with = marked || !File(files.library, "${d.fileName}.ink").isFile
        val want = if (with) all else all.copy(pages = emptyMap(), gone = (all.pages.keys + all.gone.keys).associateWith { all.pages[it].orEmpty() + all.gone[it].orEmpty() })
        val change = want.change(inside)
        clean = PdfMarks.clean(from, want.pages.mapValues { (_, l) -> l.map { it.pdf() } }, change.remove, change.add, to)
        if (!clean && (change.isEmpty || !PdfMarks.change(from, change.remove, change.add, to))) { check(!marked || change.isEmpty); from.copyTo(to, true) }
        // Never hand over a copy that doesn't open
        val pages = PdfDoc.open(from).let { p -> p.pages.also { p.close() } }
        check(PdfDoc.open(to).let { p -> p.pages.also { p.close() } } == pages)
        to
      }
    }.getOrNull() }
    if (marked) busy = null
    if (copy == null) notice = L(if (marked) "readerShareMarkedFailed" else "pdfShareFailed") else { if (!clean) notice = L("pdfShareNotClean"); c.shareFile(copy, "application/pdf") }
  }
}
