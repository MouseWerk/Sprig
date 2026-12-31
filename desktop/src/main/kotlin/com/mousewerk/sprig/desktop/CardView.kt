package com.mousewerk.sprig.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.data.FileStore
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.domain.CardText
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.ui.C
import com.mousewerk.sprig.ui.MaskShapes
import com.mousewerk.sprig.ui.RichText
import com.mousewerk.sprig.ui.T
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Question and answer size, by the setting the phone apps share. */
@Composable
fun cardStyles(): Pair<TextStyle, TextStyle> {
  val step = listOf("small", "medium", "large", "extraLarge").indexOf(LocalApp.current.prefs.string(Prefs.CARD_TEXT_SIZE)).coerceAtLeast(0)
  val scale = listOf(T.body, T.title3, T.title2, T.title, T.large)
  return scale[step + 1].copy(fontWeight = FontWeight.SemiBold) to scale[step].copy(fontWeight = FontWeight.Normal)
}

/** One side of a card: Markdown, highlights, formulas, pictures and sounds. */
@Composable
fun CardSide(raw: String, style: TextStyle, modifier: Modifier = Modifier, /** Pictures on which the asked part is framed, with their masks. */ revealed: Map<String, String> = emptyMap()) {
  val parts = remember(raw) { CardText.parts(raw) }
  Column(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
    for (part in parts) when (part) {
      is CardText.Part.Text -> RichText(part.text, style, true, C.text)
      is CardText.Part.Image -> CardImage(part.file, part.mask ?: revealed[part.file], framed = part.mask == null)
      is CardText.Part.Sound -> SoundButton(part.file)
    }
  }
}

/** The masks of a question's pictures, to frame the asked part in the answer. */
fun masksOf(raw: String): Map<String, String> = CardText.parts(raw).filterIsInstance<CardText.Part.Image>().mapNotNull { p -> p.mask?.let { p.file to it } }.toMap()

@Composable
fun listText(raw: String): String = remember(raw) { CardText.display(raw).trim().replace(Regex("\\s*\n\\s*"), " ") }.ifBlank { L(if (CardText.isOnlySound(raw)) "cardSound" else "deckDetailsImagePlaceholder") }

@Composable
fun CardLine(raw: String, modifier: Modifier = Modifier, style: TextStyle = T.body, color: Color = C.text, lines: Int = 2) =
  Text(listText(raw), modifier, style = style, color = color, maxLines = lines, overflow = TextOverflow.Ellipsis)

/** Recordings are played by the computer's own player. */
@Composable
private fun SoundButton(file: String) {
  val app = LocalApp.current
  if (FileStore.isPlainName(file)) QuietButton(L("cardSound"), icon = AppIcons.Sound) { app.open(File(app.files.images, file)) }
}

/** A decoded picture, or that there is none. */
private class Picture(val bitmap: ImageBitmap?)

@Composable
fun CardImage(file: String, mask: String?, framed: Boolean = false) {
  val dir = LocalApp.current.files.images
  val picture by produceState<Picture?>(null, file) {
    value = withContext(Dispatchers.IO) { Picture(if (!FileStore.isPlainName(file)) null else runCatching { org.jetbrains.skia.Image.makeFromEncoded(File(dir, file).readBytes()).toComposeImageBitmap() }.getOrNull()) }
  }
  val p = picture ?: return
  val b = p.bitmap
  if (b == null) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { Icon(AppIcons.Broken, null, Modifier.size(18.dp), C.subtle); Text(L("cardImageMissing"), style = T.foot, color = C.subtle) }
    return
  }
  val ratio = b.width.toFloat() / b.height
  val label = L("cardImage")
  Box(Modifier.heightIn(max = 420.dp).aspectRatio(ratio, matchHeightConstraintsFirst = ratio < 1.2f).clip(RoundedCornerShape(12.dp)).background(Color.White).semantics { contentDescription = label }) {
    Image(b, null, Modifier.fillMaxSize())
    if (mask != null && FileStore.isPlainName(mask)) Mask(File(dir, mask), framed)
  }
}

@Composable
private fun Mask(file: File, framed: Boolean) {
  val m = remember(file) { MaskShapes.read(file) { d -> runCatching { PathParser().parsePathString(d).toPath(Path()) }.getOrNull() } }
  val color = C.sprig
  Canvas(Modifier.fillMaxSize()) {
    val sx = size.width / m.width; val sy = size.height / m.height
    if (!framed) scale(sx, sy, Offset.Zero) { m.shapes.sortedBy { it.asked }.forEach { drawPath(it.path, if (it.asked) color else Color(0xFF9DB8AE)) } }
    else for (s in m.shapes) if (s.asked) {
      val b = s.path.getBounds(); val gap = 3.dp.toPx()
      val at = Offset(b.left * sx - gap, b.top * sy - gap); val area = androidx.compose.ui.geometry.Size(b.width * sx + 2 * gap, b.height * sy + 2 * gap)
      for ((c, w) in listOf(Color.White to 7.dp, color to 3.dp)) drawRoundRect(c, at, area, androidx.compose.ui.geometry.CornerRadius(5.dp.toPx()), androidx.compose.ui.graphics.drawscope.Stroke(w.toPx()))
    }
  }
}
