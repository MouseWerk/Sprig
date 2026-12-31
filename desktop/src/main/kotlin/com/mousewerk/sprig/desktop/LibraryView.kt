package com.mousewerk.sprig.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.data.Document
import com.mousewerk.sprig.data.FileStore
import com.mousewerk.sprig.data.Track
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.nowMs
import com.mousewerk.sprig.ui.C
import com.mousewerk.sprig.ui.T
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.withContext
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import java.io.File
import kotlin.math.roundToInt

@Composable
fun LibraryView() {
  val app = LocalApp.current
  val store = app.store
  val frame = LocalFrame.current
  var dropDocument by remember { mutableStateOf<Document?>(null) }
  var dropTrack by remember { mutableStateOf<Track?>(null) }
  Page(L("explore"), actions = { PrimaryButton(L("addPdfDocument"), icon = AppIcons.Add) { app.import(pickFiles(frame, L("addPdfDocument"), listOf("pdf"))) } }) {
    if (store.documents.isEmpty() && store.tracks.isEmpty()) { Panel { Empty(AppIcons.Library, L("emptyLibrary"), L("emptyLibraryMessage")) }; return@Page }
    if (store.documents.isNotEmpty()) Panel(padding = 8.dp) { Column {
      for (d in store.documents.sortedByDescending { it.lastReadAt ?: it.createdAt }) Entry(AppIcons.Pdf, d.name, if (d.totalPages > 0) L("explorePageOf", "page" to d.page + 1, "total" to d.totalPages, "pct" to (d.progress * 100).roundToInt()) else "", { app.go(Place.Reader(d.id)) }) { dropDocument = d }
    } }
    // The computer's own player knows every format the phones record in
    if (store.tracks.isNotEmpty()) { SectionTitle("Audio"); Panel(padding = 8.dp) { Column { for (t in store.tracks) Entry(AppIcons.Audio, t.name, "", { if (FileStore.isPlainName(t.fileName)) app.open(File(app.files.audio, t.fileName)) }) { dropTrack = t } } } }
  }
  dropDocument?.let { d -> Ask(L("exploreDeleteDocument"), L("exploreDeleteDocumentMessage", "name" to d.name), L("delete"), true, { dropDocument = null }) { store.delete(d) } }
  dropTrack?.let { t -> Ask(L("deleteAudio"), t.name, L("delete"), true, { dropTrack = null }) { store.delete(t) } }
}

@Composable
private fun Entry(icon: androidx.compose.ui.graphics.vector.ImageVector, name: String, detail: String, open: () -> Unit, delete: () -> Unit) =
  Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(onClick = open).padding(12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Badge(icon)
    Column(Modifier.weight(1f)) { Text(name, style = T.bodyBold, color = C.text, maxLines = 1, overflow = TextOverflow.Ellipsis); if (detail.isNotEmpty()) Text(detail, style = T.foot, color = C.subtle) }
    IconBtn(AppIcons.Delete, L("delete"), tint = C.subtle, onClick = delete)
  }

/** An open PDF. Read into memory: a file held open couldn't be replaced by the sync. PDFBox draws one page at a time. */
private class OpenPdf(file: File) : AutoCloseable {
  private val doc: PDDocument = Loader.loadPDF(file.readBytes())
  private val renderer = PDFRenderer(doc).apply { isSubsamplingAllowed = true }
  private var closed = false
  /** Height by width of every page, as shown. */
  val ratios: List<Float> = doc.pages.map { p -> val b = p.cropBox; val r = if (b.width > 0 && b.height > 0) b.height / b.width else 1.414f; if (p.rotation % 180 != 0) 1 / r else r }
  @Synchronized fun page(i: Int, width: Int): ImageBitmap? {
    if (closed) return null
    val p = doc.getPage(i)
    val points = (if (p.rotation % 180 != 0) p.cropBox.height else p.cropBox.width).coerceAtLeast(1f)
    return renderer.renderImage(i, (width / points).coerceIn(0.1f, 6f), ImageType.RGB).toComposeImageBitmap()
  }
  @Synchronized override fun close() { closed = true; doc.close() }
}

@OptIn(FlowPreview::class)
@Composable
fun ReaderView(id: String) {
  val app = LocalApp.current
  val document = app.store.document(id)
  if (document == null) { LaunchedEffect(Unit) { app.go(Place.Library) }; return }
  val file = remember(document.fileName) { File(app.files.library, document.fileName) }
  var failed by remember(id) { mutableStateOf(false) }
  var pdf by remember(id) { mutableStateOf<OpenPdf?>(null) }
  LaunchedEffect(id) {
    val opened = withContext(Dispatchers.IO) { try { OpenPdf(file) } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null } }
    if (opened == null) failed = true else pdf = opened
  }
  DisposableEffect(id) { onDispose { pdf?.let { p -> Thread { p.close() }.start() } } }
  var zoom by remember { mutableFloatStateOf(1f) }
  val list = rememberLazyListState(document.page.coerceAtLeast(0))
  Column(Modifier.fillMaxSize()) {
    Box(Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) {
      PageHead(document.name, { app.go(Place.Library) }) {
        pdf?.let { Text(L("swipeProgress", "n" to list.firstVisibleItemIndex + 1, "total" to it.ratios.size), style = T.sub, color = C.subtle) }
        IconBtn(AppIcons.ZoomOut, D("Smaller", "Kleiner"), enabled = zoom > 0.6f) { zoom = (zoom - 0.2f).coerceAtLeast(0.6f) }
        IconBtn(AppIcons.ZoomIn, D("Larger", "Größer"), enabled = zoom < 2f) { zoom = (zoom + 0.2f).coerceAtMost(2f) }
        IconBtn(AppIcons.Open, D("Open in another app", "In einem anderen Programm öffnen")) { app.open(file) }
      }
    }
    val p = pdf
    if (failed) Empty(AppIcons.Broken, D("This PDF can't be shown here", "Diese PDF kann hier nicht angezeigt werden"), "") { QuietButton(D("Open in another app", "In einem anderen Programm öffnen"), icon = AppIcons.Open) { app.open(file) } }
    else if (p == null) Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = C.sprig) }
    else {
      // The place read to is kept, and goes to the phone with the next sync
      LaunchedEffect(p) {
        snapshotFlow { list.firstVisibleItemIndex }.debounce(600).collect { page ->
          app.store.document(id)?.let { d -> if (d.page != page || d.totalPages != p.ratios.size || d.lastReadAt == null) app.store.save(d.copy(page = page, totalPages = p.ratios.size, lastReadAt = nowMs())) }
          app.store.noteReading(page, id)
        }
      }
      BoxWithConstraints(Modifier.fillMaxSize().background(C.fill)) {
        val width = minOf(maxWidth - 48.dp, 860.dp * zoom)
        val pixels = with(LocalDensity.current) { width.roundToPx() }
        LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
          items(p.ratios.size) { i ->
            val picture by produceState<ImageBitmap?>(null, i, pixels) { value = withContext(Dispatchers.IO) { runCatching { p.page(i, pixels) }.getOrNull() } }
            Box(Modifier.width(width).aspectRatio(1 / p.ratios[i]).background(Color.White)) { picture?.let { Image(it, null, Modifier.fillMaxSize()) } }
          }
        }
        VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(2.dp))
      }
    }
  }
}
