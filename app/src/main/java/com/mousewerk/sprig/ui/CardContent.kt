package com.mousewerk.sprig.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.domain.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min

/** The three text sizes of a study card, shifted by the setting (and one step up on tablets). */
class CardType(step: Int) {
  private val scale = listOf(T.sub, T.body, T.title3, T.title2, T.title, T.large, T.hero).map { it.copy(fontWeight = FontWeight.Normal) }
  val prompt = scale[2 + step].copy(fontWeight = FontWeight.SemiBold)
  val answer = scale[1 + step]
  val body = scale[step]
}

val cardType: CardType @Composable get() {
  val step = listOf("small", "medium", "large", "extraLarge").indexOf(LocalApp.current.prefs.string(Prefs.CARD_TEXT_SIZE)).coerceAtLeast(0)
  return CardType(min(4, step + if (isWide()) 1 else 0))
}

/** Card text with its images: Markdown, highlights and formulas as text, image tokens as pictures. */
@Composable
fun CardContent(raw: String, style: TextStyle, modifier: Modifier = Modifier, center: Boolean = false, color: Color = C.text, zoom: Boolean = true, /** Pictures on which the asked part is framed, with their masks. */ revealed: Map<String, String> = emptyMap()) {
  val parts = remember(raw) { CardText.parts(raw) }
  // One button for all sounds of a side, where the first one is
  val sounds = remember(parts) { parts.filterIsInstance<CardText.Part.Sound>().map { it.file } }
  Column(modifier, Arrangement.spacedBy(12.dp), if (center) Alignment.CenterHorizontally else Alignment.Start) {
    for ((i, part) in parts.withIndex()) when (part) {
      is CardText.Part.Sound -> if (parts.indexOfFirst { it is CardText.Part.Sound } == i) SoundButton(sounds)
      is CardText.Part.Text -> RichText(part.text, style, center, color)
      is CardText.Part.Image -> CardImage(part.file, part.mask ?: revealed[part.file], zoom, framed = part.mask == null)
    }
  }
}

/** A side as lists show it: its text, or what it has instead. */
@Composable
fun listText(raw: String): String = remember(raw) { CardText.display(raw).trim().replace(Regex("\\s*\n\\s*"), "\n") }.ifBlank { L(if (CardText.isOnlySound(raw)) "cardSound" else "deckDetailsImagePlaceholder") }

/** One line (or a few) of card text for lists, without marks. */
@Composable
fun CardLine(raw: String, style: TextStyle = T.body, color: Color = C.text, lines: Int = 2, modifier: Modifier = Modifier) =
  Text(listText(raw), modifier, style = style, color = color, maxLines = lines, overflow = TextOverflow.Ellipsis)

// Images

/** Card images, decoded off the main thread at the size they are shown. */
object Images {
  private val cache = object : LruCache<String, Bitmap>(48 * 1024 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }
  private val sizes = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Int>>()

  private fun turn(file: File) = runCatching {
    when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 3 -> 180; 6 -> 90; 8 -> 270; else -> 0 }
  }.getOrDefault(0)

  /** Width and height as shown, from the file's header. */
  fun size(file: File): Pair<Int, Int>? = sizes[file.path] ?: run {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, o)
    if (o.outWidth <= 0 || o.outHeight <= 0) null
    else (if (turn(file) % 180 != 0) o.outHeight to o.outWidth else o.outWidth to o.outHeight).also { sizes[file.path] = it }
  }

  /** The picture with its longer side at about [pixels]. */
  fun load(file: File, pixels: Int): Bitmap? {
    val key = "${file.path}|$pixels"
    cache.get(key)?.let { return it }
    val (w, h) = size(file) ?: return null
    // Running out of memory costs this picture, not the app
    val b = runCatching {
      val o = BitmapFactory.Options().apply { inSampleSize = PictureSize.sample(w, h, pixels) }
      var b = BitmapFactory.decodeFile(file.path, o) ?: return null
      val t = turn(file)
      val scale = PictureSize.scale(b.width, b.height, pixels)
      if (t != 0 || scale < 1f) {
        val from = b
        b = Bitmap.createBitmap(from, 0, 0, from.width, from.height, Matrix().apply { postScale(scale, scale); postRotate(t.toFloat()) }, true)
        if (b !== from) from.recycle()
      }
      b
    }.getOrNull() ?: return null
    // One large picture would push out all the others
    if (b.byteCount < cache.maxSize() / 3) cache.put(key, b)
    return b
  }
}

/** A card's first picture, small, for lists. */
@Composable
fun CardThumb(file: String) {
  val f = File(LocalApp.current.files.images, file)
  val bitmap by produceState<Bitmap?>(null, file) { value = withContext(Dispatchers.IO) { Images.load(f, 160) } }
  bitmap?.let { Image(it.asImageBitmap(), null, Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(Color.White), contentScale = ContentScale.Crop) }
}

@Composable
fun CardImage(file: String, mask: String?, zoom: Boolean = true, maxHeight: Int = 360, framed: Boolean = false) {
  val dir = LocalApp.current.files.images
  val f = remember(file) { File(dir, file) }
  val size = remember(file) { Images.size(f) }
  var full by remember { mutableStateOf(false) }
  if (size == null) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.BrokenImage, null, Modifier.size(18.dp), C.subtle); Text(L("cardImageMissing"), style = T.foot, color = C.subtle) }
    return
  }
  val bitmap by produceState<Bitmap?>(null, file) { value = withContext(Dispatchers.IO) { Images.load(f, 1600) } }
  val ratio = size.first.toFloat() / size.second
  val label = L("cardImage")
  Box(Modifier.heightIn(max = maxHeight.dp).aspectRatio(ratio, matchHeightConstraintsFirst = ratio < 0.8f).clip(RoundedCornerShape(12.dp)).background(C.fill)
    .then(if (zoom) Modifier.clickable(role = Role.Button) { full = true } else Modifier).semantics { contentDescription = label }) {
    bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
    if (mask != null) Mask(File(dir, mask), framed)
  }
  if (full) ImageViewer(f, mask?.let { File(dir, it) }, framed) { full = false }
}

/** Covers the areas, the asked one in green; or, [framed], shows what was under it inside a green line with a white edge. */
@Composable
private fun Mask(file: File, framed: Boolean) {
  val m = remember(file) { MaskShapes.read(file, ::svgPath) }
  val color = C.sprig
  Canvas(Modifier.fillMaxSize()) {
    val sx = size.width / m.width; val sy = size.height / m.height
    if (!framed) scale(sx, sy, Offset.Zero) { m.shapes.sortedBy { it.asked }.forEach { drawPath(it.path, if (it.asked) color else Color(0xFF9DB8AE)) } }
    else for (s in m.shapes) if (s.asked) {
      val b = s.path.getBounds(); val gap = 3.dp.toPx(); val round = CornerRadius(5.dp.toPx())
      val at = Offset(b.left * sx - gap, b.top * sy - gap); val area = androidx.compose.ui.geometry.Size(b.width * sx + 2 * gap, b.height * sy + 2 * gap)
      for ((c, w) in listOf(Color.White to 7.dp, color to 3.dp)) drawRoundRect(c, at, area, round, androidx.compose.ui.graphics.drawscope.Stroke(w.toPx()))
    }
  }
}

/** A card image over the whole screen: pinch or double-tap to zoom, drag to look around. */
@Composable
fun ImageViewer(file: File, mask: File?, framed: Boolean = false, close: () -> Unit) = Dialog(close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
  val bitmap by produceState<Bitmap?>(null, file) { value = withContext(Dispatchers.IO) { Images.load(file, 4096) } }
  var zoom by remember { mutableFloatStateOf(1f) }
  var at by remember { mutableStateOf(Offset.Zero) }
  val label = L("cardImage")
  Box(Modifier.fillMaxSize().background(Color.Black)
    .pointerInput(Unit) { detectTapGestures(onDoubleTap = { if (zoom > 1) { zoom = 1f; at = Offset.Zero } else zoom = 2.5f }, onTap = { if (zoom == 1f) close() }) }
    .pointerInput(Unit) { detectTransformGestures { _, pan, z, _ -> zoom = (zoom * z).coerceIn(1f, 6f); val mx = size.width * (zoom - 1) / 2; val my = size.height * (zoom - 1) / 2; at = Offset((at.x + pan.x).coerceIn(-mx, mx), (at.y + pan.y).coerceIn(-my, my)) } },
    contentAlignment = Alignment.Center) {
    val b = bitmap
    if (b == null) CircularProgressIndicator(color = Color.White)
    else Box(Modifier.graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = at.x; translationY = at.y }.aspectRatio(b.width.toFloat() / b.height).semantics { contentDescription = label }) {
      Image(b.asImageBitmap(), null, Modifier.fillMaxSize())
      if (mask != null) Mask(mask, framed)
    }
    Box(Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(8.dp).background(Color.White.copy(alpha = 0.18f), RoundedCornerShape(24.dp))) { IconBtn(Icons.Rounded.Close, L("close"), tint = Color.White, onClick = close) }
  }
}

/** The path of an SVG mask, by Android's own reader. */
fun svgPath(d: String): Path? = runCatching { androidx.core.graphics.PathParser.createPathFromPathData(d).asComposePath() }.getOrNull()
