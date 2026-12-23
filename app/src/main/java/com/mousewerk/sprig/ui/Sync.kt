package com.mousewerk.sprig.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PersistableBundle
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.mousewerk.sprig.app.Haptics
import com.mousewerk.sprig.app.wifiAddress
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.number
import com.mousewerk.sprig.domain.plural
import com.mousewerk.sprig.sync.DeviceSync
import com.mousewerk.sprig.sync.SyncSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/** Both phones meet here: one shows a code, the other scans it. */
@Composable
fun SyncScreen() {
  val app = LocalApp.current
  val nav = LocalNav.current
  val c = LocalContext.current
  val sync = app.sync
  var scan by remember { mutableStateOf(false) }
  var wrong by remember { mutableStateOf(false) }
  val phase = sync.phase
  KeepAwake()
  fun host() = sync.host(wifiAddress(c))
  fun join(text: String?): Boolean {
    val i = text?.let { DeviceSync.Invitation.parse(it) }
    if (i == null) { wrong = true; return false }
    wrong = false
    app.haptics.play(Haptics.Event.CORRECT)
    app.scope.launch(Dispatchers.IO) { sync.join(i) }
    return true
  }
  DisposableEffect(Unit) { host(); onDispose { sync.stop() } }
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (!scan && (sync.phase == SyncSession.Phase.Waiting && sync.invitation?.host != wifiAddress(c) || sync.phase == SyncSession.Phase.Failed(SyncSession.Problem.NO_WIFI))) host() }
  LaunchedEffect(phase) { if (phase is SyncSession.Phase.Done) app.haptics.play(Haptics.Event.DONE) else if (phase is SyncSession.Phase.Failed) app.haptics.play(Haptics.Event.WRONG) }
  val again = { if (scan) sync.stop() else host() }
  // Only for protected or damaged PDFs; everything else goes along
  val stuck by produceState(false) { val names = app.store.documents.map { it.fileName }; value = withContext(Dispatchers.IO) { sync.stuckMarks(names) } }

  Screen(L("syncTitle"), back = { nav.popBackStack() }) { p ->
    Page(p, 520.dp) {
      when (phase) {
        is SyncSession.Phase.Idle, is SyncSession.Phase.Waiting -> {
          Segments(listOf(false to L("syncShow"), true to L("syncScan")), scan, Modifier.fillMaxWidth()) { scan = it; wrong = false; if (it) sync.stop() else host() }
          if (scan) Scanner(wrong) { join(it) } else sync.invitation?.let { ShowCode(it.text) }
          Text(L("syncSameWifi") + if (stuck) "\n" + L("syncMarksStay") else "", Modifier.fillMaxWidth(), style = T.foot, color = C.subtle, textAlign = TextAlign.Center)
        }
        is SyncSession.Phase.Working -> SCard {
          Column(Modifier.fillMaxWidth().padding(vertical = 20.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
            if (phase.total == 0) CircularProgressIndicator(color = C.sprig) else Bar(phase.files.toFloat() / phase.total)
            Text(if (phase.total == 0) L("syncConnecting", "name" to phase.device.ifEmpty { L("syncOtherDevice") }) else L("syncFiles", "n" to phase.files, "total" to phase.total), style = T.head, color = C.text, textAlign = TextAlign.Center)
            Text(L("syncStay"), style = T.sub, color = C.subtle, textAlign = TextAlign.Center)
            QuietButton(L("cancel"), onClick = again)
          }
        }
        is SyncSession.Phase.Done -> {
          val s = phase.summary
          SCard {
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
              IconBadge(Icons.Rounded.Check, 72.dp, C.onSprig, C.sprig)
              Text(L(if (phase.waiting > 0) "syncAlmost" else "syncDone"), style = T.title2, color = C.text, textAlign = TextAlign.Center)
              Text(if (s.isEmpty) L("syncNothing") else phase.device, style = T.sub, color = C.subtle, textAlign = TextAlign.Center)
              if (phase.waiting > 0) Text(plural(phase.waiting, "syncMarksWaitOne", "syncMarksWaitMany"), style = T.sub, color = C.text, textAlign = TextAlign.Center)
            }
          }
          val rows = listOf("syncAdded" to s.added, "syncChanged" to s.changed, "syncRemoved" to s.removed, "syncFilesMoved" to s.files).filter { it.second > 0 }
          if (rows.isNotEmpty()) Group { rows.forEachIndexed { i, (key, n) -> if (i > 0) Line(); ListRow(L(key), value = number(n)) } }
          QuietButton(L("syncAgain"), icon = Icons.Rounded.Sync, onClick = again)
        }
        is SyncSession.Phase.Failed -> {
          SCard {
            Empty(if (phase.problem == SyncSession.Problem.NO_WIFI) Icons.Rounded.WifiOff else Icons.Rounded.SyncProblem, L("syncFailed"), L(when (phase.problem) {
              SyncSession.Problem.NO_WIFI -> "syncErrNoWifi"; SyncSession.Problem.UNREACHABLE -> "syncErrUnreachable"; SyncSession.Problem.WRONG_CODE -> "syncErrWrongCode"
              SyncSession.Problem.OTHER_VERSION -> "syncErrVersion"; SyncSession.Problem.NO_SPACE -> "syncErrNoSpace"; SyncSession.Problem.BROKEN -> "syncErrBroken" })) {
              if (phase.problem != SyncSession.Problem.NO_WIFI) Text(L("syncSafe"), style = T.sub, color = C.subtle, textAlign = TextAlign.Center)
              PrimaryButton(L("syncTryAgain"), Modifier.padding(top = 8.dp), Icons.Rounded.Refresh, onClick = again)
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ShowCode(text: String) {
  val c = LocalContext.current
  val app = LocalApp.current
  val code = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.CHARACTER_SET to "UTF-8")) }
  val label = L("syncCodeLabel")
  SCard {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
      Canvas(Modifier.widthIn(max = 300.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(20.dp)).background(Color.White).semantics { contentDescription = label }) {
        val cell = size.width / code.width
        for (y in 0 until code.height) { var x = 0; while (x < code.width) { if (!code[x, y]) { x++; continue }; val from = x; while (x < code.width && code[x, y]) x++
          drawRect(Color(0xFF0C1814), Offset(from * cell, y * cell), androidx.compose.ui.geometry.Size((x - from) * cell + 0.6f, cell + 0.6f)) } }
      }
      Text(L("syncShowHint"), style = T.sub, color = C.subtle, textAlign = TextAlign.Center)
      QuietButton(L("syncCopyCode"), icon = Icons.Rounded.ContentCopy) {
        val clip = ClipData.newPlainText("Sprig", text)
        // The code holds the key: Android shouldn't show it in its clipboard preview
        clip.description.extras = PersistableBundle().apply { putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true) }
        c.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        app.toast(L("syncCopied"))
      }
    }
  }
}

@Composable
private fun Scanner(wrong: Boolean, found: (String?) -> Boolean) {
  val c = LocalContext.current
  var allowed by remember { mutableStateOf(ContextCompat.checkSelfPermission(c, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
  var broken by remember { mutableStateOf(!c.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) }
  val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
  LaunchedEffect(Unit) { if (!allowed && !broken) ask.launch(Manifest.permission.CAMERA) }
  SCard {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
      if (allowed && !broken) {
        Camera({ broken = true }, found)
        Text(L("syncScanHint"), style = T.sub, color = C.subtle, textAlign = TextAlign.Center)
      } else {
        IconBadge(Icons.Rounded.NoPhotography, 64.dp)
        Text(L("syncNoCamera"), style = T.sub, color = C.subtle, textAlign = TextAlign.Center)
      }
      if (wrong) Text(L("syncNoCode"), style = T.subBold, color = C.danger, textAlign = TextAlign.Center)
      QuietButton(L("syncPasteCode"), icon = Icons.Rounded.ContentPaste) { found(c.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(c)?.toString()) }
    }
  }
}

/** The camera picture; every readable QR code is offered to [found] until it takes one. */
@Composable
private fun Camera(failed: () -> Unit, found: (String?) -> Boolean) {
  val c = LocalContext.current
  val owner = LocalLifecycleOwner.current
  val take by rememberUpdatedState(found)
  val view = remember { PreviewView(c).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE; scaleType = PreviewView.ScaleType.FILL_CENTER } }
  DisposableEffect(owner) {
    val worker = Executors.newSingleThreadExecutor()
    val main = ContextCompat.getMainExecutor(c)
    var provider: ProcessCameraProvider? = null
    var gone = false
    var last = ""
    val future = ProcessCameraProvider.getInstance(c)
    future.addListener({
      if (gone) return@addListener
      try {
        val cameras = future.get().also { provider = it }
        val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
        val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
          .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()).build()
        val reader = QRCodeReader()
        analysis.setAnalyzer(worker) { image ->
          image.use {
            val plane = it.planes[0]
            val bytes = ByteArray(plane.buffer.remaining()).also { b -> plane.buffer.get(b) }
            val stride = plane.rowStride
            val source = PlanarYUVLuminanceSource(bytes, stride, bytes.size / stride, 0, 0, minOf(it.width, stride), minOf(it.height, bytes.size / stride), false)
            // Light on dark codes are read as well
            val text = listOf(source, source.invert()).firstNotNullOfOrNull { s -> runCatching { reader.decode(BinaryBitmap(HybridBinarizer(s)), mapOf(DecodeHintType.TRY_HARDER to true)).text }.getOrNull().also { reader.reset() } }
            if (text != null && text != last) { last = text; main.execute { if (!gone) take(text) } }
          }
        }
        cameras.unbindAll()
        cameras.bindToLifecycle(owner, if (cameras.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA, preview, analysis)
      } catch (_: Exception) { failed() }
    }, main)
    onDispose { gone = true; provider?.unbindAll(); worker.shutdown() }
  }
  AndroidView({ view }, Modifier.widthIn(max = 340.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(20.dp)))
}
