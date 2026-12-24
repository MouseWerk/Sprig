package com.mousewerk.sprig.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.mousewerk.sprig.app.CardRecorder
import com.mousewerk.sprig.app.Haptics
import com.mousewerk.sprig.data.FileStore
import com.mousewerk.sprig.domain.L
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The round button that plays a card's own sound, or stops it. */
@Composable
fun SoundButton(files: List<String>, size: Dp = 56.dp) {
  val app = LocalApp.current
  val on = app.cardSounds.playing == files
  Box(Modifier.size(size).clip(CircleShape).background(if (on) C.sprig else C.sprigFill).clickable(role = Role.Button) {
    app.haptics.play(Haptics.Event.SELECT)
    if (on) app.cardSounds.stop() else app.cardSounds.play(files) { if (!it) app.toast(L("cardSoundBroken")) }
  }, Alignment.Center) {
    Icon(if (on) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.VolumeUp, L(if (on) "cardSoundStop" else "cardSoundPlay"), Modifier.size(size * 0.46f), if (on) C.onSprig else C.sprig)
  }
}

private const val LARGEST = 25L * 1024 * 1024

/** What the editor offers for sounds on one side: record one, or take a file. [add] gets the name of the saved file. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SoundTools(side: String, recorder: CardRecorder, before: @Composable () -> Unit, add: (String) -> Unit) {
  val app = LocalApp.current
  val scope = rememberCoroutineScope()
  val give by rememberUpdatedState(add)
  var denied by remember { mutableStateOf(false) }
  fun record() { app.haptics.play(Haptics.Event.SELECT); if (!recorder.start(side) { give(it) }) app.notice = L("cardSoundFailed") }
  val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) record() else denied = true }
  val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
    if (uri != null) scope.launch {
      val name = withContext(Dispatchers.IO) { runCatching {
        val resolver = app.context.contentResolver
        val called = app.displayName(uri).let { if (FileStore.isSound(it)) it else "sound." + MimeTypeMap.getSingleton().getExtensionFromMimeType(resolver.getType(uri)) }
        val size = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1
        if (!FileStore.isSound(called) || size > LARGEST) null else app.files.addImage(resolver.openInputStream(uri)!!, called)
      }.getOrNull() }
      if (name == null) app.notice = L("cardSoundUnusable") else give(name)
    }
  }
  if (recorder.side == side) Row(Modifier.fillMaxWidth().background(C.surface, CircleShape).padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    Box(Modifier.size(10.dp).background(C.danger, CircleShape))
    Text(clock(recorder.seconds.toDouble()) + " / " + clock(CardRecorder.LONGEST.toDouble()), Modifier.weight(1f), style = T.subBold, color = C.text)
    SmallButton(L("cardSoundStopRecording"), icon = Icons.Rounded.Stop) { app.haptics.play(Haptics.Event.SELECT); recorder.finish() }
  }
  FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    before()
    ToolButton(L("cardSoundRecord"), Icons.Rounded.Mic, recorder.side == null) {
      if (ContextCompat.checkSelfPermission(app.context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) record()
      else runCatching { ask.launch(Manifest.permission.RECORD_AUDIO) }.onFailure { denied = true }
    }
    ToolButton(L("cardSoundChoose"), Icons.Rounded.AudioFile) { runCatching { pick.launch(arrayOf("audio/*", "application/ogg")) }.onFailure { app.notice = L("error") } }
  }
  if (denied) Ask(L("cardSoundDenied"), null, L("openSettings"), close = { denied = false }) {
    runCatching { app.context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
  }
}

@Composable
fun ToolButton(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean = true, onClick: () -> Unit) =
  TextButton(onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) { Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(text, style = T.subBold) }
