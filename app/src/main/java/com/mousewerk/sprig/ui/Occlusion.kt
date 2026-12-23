package com.mousewerk.sprig.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.app.AppModel
import com.mousewerk.sprig.app.Haptics
import com.mousewerk.sprig.data.FileStore
import com.mousewerk.sprig.domain.CardPair
import com.mousewerk.sprig.domain.ImageOcclusion
import com.mousewerk.sprig.domain.ImageOcclusion.Box as Field2
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.plural
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/** Makes cards from one picture: drag to cover parts, one card for each. */
@Composable
fun OcclusionScreen(deckId: String) {
  val app = LocalApp.current
  val nav = LocalNav.current
  val scope = rememberCoroutineScope()
  val deck = app.store.deck(deckId) ?: run { LaunchedEffect(Unit) { nav.popBackStack() }; return }
  var picture by remember { mutableStateOf<Bitmap?>(null) }
  var loading by remember { mutableStateOf(false) }
  var boxes by remember { mutableStateOf<List<Field2>>(emptyList()) }
  var chosen by remember { mutableStateOf<String?>(null) }
  var title by remember { mutableStateOf("") }
  var all by remember { mutableStateOf(true) }
  var discard by remember { mutableStateOf(false) }
  var saving by remember { mutableStateOf(false) }
  val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
    if (uri == null) return@rememberLauncherForActivityResult
    loading = true
    scope.launch { picture = app.preparedPicture(uri); loading = false; if (picture == null) app.notice = L("occlusionBadPicture") }
  }
  val leave = { if (boxes.isEmpty()) { nav.popBackStack(); Unit } else discard = true }
  BackHandler(boxes.isNotEmpty()) { discard = true }
  fun remove(id: String) { boxes = boxes.filter { it.id != id }; if (chosen == id) chosen = null }

  Screen(L("occlusionTitle"), back = leave, close = true, actions = {
    if (picture != null) IconBtn(Icons.AutoMirrored.Rounded.Undo, L("undo"), enabled = boxes.isNotEmpty(), tint = if (boxes.isEmpty()) C.track else C.sprig) { remove(boxes.last().id) }
  }, bottom = {
    if (picture != null) Box(Modifier.fillMaxWidth().background(C.screen).navigationBarsPadding().padding(20.dp, 10.dp), Alignment.Center) {
      PrimaryButton(plural(boxes.size, "occlusionCreateOne", "occlusionCreateMany"), Modifier.widthIn(max = 600.dp).fillMaxWidth(), enabled = boxes.isNotEmpty() && !saving) {
        saving = true
        scope.launch {
          val pairs = app.occlusionCards(picture!!, boxes, all, title)
          saving = false
          if (pairs == null) app.notice = L("occlusionFailed")
          else { app.store.append(pairs, deck.id); app.haptics.play(Haptics.Event.CORRECT); app.toast(plural(pairs.size, "readerCardsAddedOne", "readerCardsAdded")); nav.popBackStack() }
        }
      }
    }
  }) { p ->
    val b = picture
    if (b == null) Box(Modifier.fillMaxSize().padding(p), Alignment.Center) {
      Empty(Icons.Rounded.AddPhotoAlternate, L("occlusionTitle"), L("occlusionIntro"), Modifier.widthIn(max = 460.dp)) {
        if (loading) CircularProgressIndicator(color = C.sprig) else PrimaryButton(L("occlusionChoose"), Modifier.padding(top = 8.dp), Icons.Rounded.Image) { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
      }
    } else Page(p, 760.dp, 16.dp) {
      var drawing by remember { mutableStateOf<ImageOcclusion.Area?>(null) }
      BoxWithConstraints(Modifier.fillMaxWidth(), Alignment.Center) {
        val ratio = b.width.toFloat() / b.height
        val w = minOf(maxWidth, 520.dp * ratio); val h = w / ratio
        Box(Modifier.size(w, h).clip(RoundedCornerShape(16.dp))
          .pointerInput(Unit) {
            var from = Offset.Zero
            var moving: Field2? = null
            detectDragGestures({ from = it; moving = boxes.firstOrNull { x -> x.id == chosen }?.takeIf { x -> x.area.contains(it.x / size.width, it.y / size.height) } }, {
              drawing?.let { a -> if (moving == null && a.w >= ImageOcclusion.MIN_SIDE && a.h >= ImageOcclusion.MIN_SIDE) { val new = Field2(a); boxes = boxes + new; chosen = new.id; app.haptics.play(Haptics.Event.SELECT) } }
              drawing = null; moving = null
            }, { drawing = null; moving = null }) { change, _ ->
              change.consume()
              val at = change.position
              val m = moving
              if (m != null) boxes = boxes.map { if (it.id == m.id) it.copy(area = ImageOcclusion.moved(m.area, (at.x - from.x) / size.width, (at.y - from.y) / size.height)) else it }
              else drawing = ImageOcclusion.area(from.x / size.width, from.y / size.height, at.x / size.width, at.y / size.height)
            }
          }
          .pointerInput(Unit) { detectTapGestures { val hit = ImageOcclusion.at(it.x / size.width, it.y / size.height, boxes)?.id; chosen = if (hit == chosen) null else hit; if (hit != null) app.haptics.play(Haptics.Event.SELECT) } }) {
          Image(b.asImageBitmap(), null, Modifier.fillMaxSize())
          @Composable
          fun cover(a: ImageOcclusion.Area, on: Boolean, number: Int?, modifier: Modifier = Modifier) =
            Box(modifier.offset(w * a.x, h * a.y).size(w * a.w, h * a.h).background(C.sprig.copy(alpha = if (on) 0.55f else 0.88f), RoundedCornerShape(5.dp)).border(if (on) 2.dp else 1.dp, C.onSprig.copy(alpha = if (on) 1f else 0.4f), RoundedCornerShape(5.dp)), Alignment.Center) {
              if (number != null && h * a.h > 16.dp) Text("$number", style = T.smallBold, color = C.onSprig)
            }
          boxes.forEachIndexed { i, x ->
            val name = x.label.ifBlank { L("occlusionField", "n" to i + 1) }
            val delete = L("delete")
            cover(x.area, x.id == chosen, i + 1, Modifier.clearAndSetSemantics { contentDescription = name; role = Role.Button; selected = x.id == chosen; onClick { chosen = x.id; true }; customActions = listOf(CustomAccessibilityAction(delete) { remove(x.id); true }) })
          }
          drawing?.let { cover(it, true, null) }
        }
      }
      Text(L("occlusionHint"), style = T.foot, color = C.subtle)
      boxes.firstOrNull { it.id == chosen }?.let { x ->
        Row(verticalAlignment = Alignment.CenterVertically) {
          Field(x.label, { t -> boxes = boxes.map { if (it.id == x.id) it.copy(label = t) else it } }, L("occlusionLabel"), Modifier.weight(1f), single = true)
          IconBtn(Icons.Rounded.Delete, L("delete"), tint = C.danger) { remove(x.id) }
        }
      }
      Field(title, { title = it }, L("occlusionQuestion"), single = true)
      Group(footer = L("occlusionHideAllHint")) { ToggleRow(L("occlusionHideAll"), all, Icons.Rounded.Layers) { all = it } }
    }
  }
  if (discard) Ask(L("occlusionDiscard"), null, L("occlusionDiscardButton"), true, { discard = false }) { nav.popBackStack() }
}

/** Upright and at most 2400 pixels long. */
private suspend fun AppModel.preparedPicture(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
  val temp = File(context.cacheDir, "picture-${UUID.randomUUID()}")
  try {
    FileStore.write(temp, context.contentResolver.openInputStream(uri)!!)
    Images.load(temp, 2400)?.let { b -> val long = maxOf(b.width, b.height); if (long <= 2400) b else Bitmap.createScaledBitmap(b, b.width * 2400 / long, b.height * 2400 / long, true) }
  } catch (_: Exception) { null } finally { temp.delete() }
}

/** The picture once and one mask for each card; all or nothing. */
private suspend fun AppModel.occlusionCards(picture: Bitmap, boxes: List<Field2>, all: Boolean, title: String): List<CardPair>? = withContext(Dispatchers.IO) {
  val written = ArrayList<String>()
  try {
    val out = ByteArrayOutputStream()
    picture.compress(Bitmap.CompressFormat.JPEG, 85, out)
    val name = files.addImage(out.toByteArray(), "picture.jpg").also { written += it }
    boxes.map { b ->
      val mask = files.addImage(ImageOcclusion.svg(b, boxes, all, picture.width, picture.height).toByteArray(), "mask.svg").also { written += it }
      ImageOcclusion.card(title, b.label, name, mask)
    }
  } catch (_: Exception) { written.forEach { File(files.images, it).delete() }; null }
}
