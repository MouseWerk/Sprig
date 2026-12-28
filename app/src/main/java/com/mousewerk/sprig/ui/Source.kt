package com.mousewerk.sprig.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.app.PdfDoc
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.data.Card
import com.mousewerk.sprig.domain.PagePlace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** The card's place in a PDF, if that is still there. */
@Composable
fun placeOf(card: Card): PagePlace? = card.place?.takeIf { !it.isRemoved && LocalApp.current.store.document(it.doc) != null }

/** Shows where a card comes from; nothing for cards without a PDF. */
@Composable
fun InPdfButton(card: Card, modifier: Modifier = Modifier) {
  val place = placeOf(card) ?: return
  var open by remember(card.uid) { mutableStateOf(false) }
  Box(modifier) { SmallButton(L("cardInPdf"), icon = Icons.AutoMirrored.Rounded.MenuBook) { open = true } }
  if (open) PlaceSheet(place) { open = false }
}

/** The page a card comes from, with its part marked. Closing goes back to the card. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlaceSheet(place: PagePlace, close: () -> Unit) {
  val app = LocalApp.current
  val d = app.store.document(place.doc) ?: return
  val density = LocalDensity.current
  Sheet(close) {
    Text(L("cardInPdf"), style = T.title2, color = C.text)
    Text(L("cardInPdfPage", "page" to place.page + 1, "name" to d.name), style = T.sub, color = C.subtle)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
      val area = place.area
      // Close enough to read a part that is narrower than the page
      val zoom = area?.let { (0.88 / it.width).toFloat().coerceIn(1f, 2f) } ?: 1f
      val wide = maxWidth * zoom
      val pixels = with(density) { wide.roundToPx() }
      // A picture, null while it is made, or false where the page can't be read
      val page by produceState<Any?>(null, place, pixels) {
        value = runCatching {
          val doc = PdfDoc.open(File(app.files.library, d.fileName))
          try { doc.render(place.page, pixels) } finally { withContext(Dispatchers.IO) { doc.close() } }
        }.getOrNull() ?: false
      }
      when (val b = page) {
        null -> Box(Modifier.fillMaxWidth().height(320.dp), Alignment.Center) { CircularProgressIndicator(color = C.sprig) }
        is android.graphics.Bitmap -> {
          val tall = wide * b.height / b.width
          val sideways = rememberScrollState()
          val there = remember { BringIntoViewRequester() }
          LaunchedEffect(b) {
            delay(80)
            if (area != null) { sideways.scrollTo((((area.left + area.right) / 2 * pixels) - with(density) { maxWidth.toPx() } / 2).toInt().coerceAtLeast(0)); there.bringIntoView() }
          }
          val label = L("cardInPdfPage", "page" to place.page + 1, "name" to d.name)
          Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).horizontalScroll(sideways)) {
            Box(Modifier.size(wide, tall)) {
              Image(b.asImageBitmap(), label, Modifier.fillMaxSize())
              if (area != null) Box(Modifier.offset(wide * area.left.toFloat() - 5.dp, tall * area.top.toFloat() - 5.dp).size(wide * area.width.toFloat() + 10.dp, tall * area.height.toFloat() + 10.dp)
                .bringIntoViewRequester(there).background(C.sprig.copy(alpha = 0.14f), RoundedCornerShape(6.dp)).border(2.dp, C.sprig, RoundedCornerShape(6.dp)))
            }
          }
        }
        else -> Text(L("cardInPdfFailed"), Modifier.padding(vertical = 24.dp), style = T.body, color = C.subtle)
      }
    }
  }
}
