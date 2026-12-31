package com.mousewerk.sprig.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.number
import com.mousewerk.sprig.domain.plural
import com.mousewerk.sprig.sync.DeviceSync
import com.mousewerk.sprig.sync.SyncSession
import com.mousewerk.sprig.ui.C
import com.mousewerk.sprig.ui.T
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection

fun qrCode(text: String): BitMatrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.CHARACTER_SET to "UTF-8"))

/** This computer shows a code for the phone to scan, or takes one that was copied on another computer. */
@Composable
fun SyncView() {
  val app = LocalApp.current
  val sync = app.sync
  var paste by remember { mutableStateOf(false) }
  var text by remember { mutableStateOf("") }
  var wrong by remember { mutableStateOf(false) }
  var addresses by remember { mutableStateOf(emptyList<Network.Address>()) }
  var chosen by remember { mutableStateOf<String?>(null) }
  suspend fun host() {
    addresses = withContext(Dispatchers.IO) { Network.addresses() }
    if (addresses.none { it.ip == chosen }) chosen = addresses.firstOrNull()?.ip
    sync.host(chosen)
  }
  fun join(code: String) {
    val i = DeviceSync.Invitation.parse(code)
    if (i == null) { wrong = true; return }
    wrong = false; text = ""
    app.scope.launch(Dispatchers.IO) { sync.join(i) }
  }
  LaunchedEffect(paste) { if (paste) sync.stop() else host() }
  DisposableEffect(Unit) { onDispose { sync.stop() } }
  // The network may come, go or change while the code is on screen
  LaunchedEffect(paste) {
    while (!paste) {
      delay(4000)
      val waiting = sync.phase == SyncSession.Phase.Waiting || sync.phase == SyncSession.Phase.Failed(SyncSession.Problem.NO_WIFI)
      if (waiting && withContext(Dispatchers.IO) { Network.addresses() } != addresses && (sync.phase == SyncSession.Phase.Waiting || sync.phase is SyncSession.Phase.Failed)) host()
    }
  }
  val again: () -> Unit = { if (paste) sync.stop() else app.scope.launch { host() } }

  Page(L("syncTitle"), 560.dp) {
    when (val phase = sync.phase) {
      is SyncSession.Phase.Idle, is SyncSession.Phase.Waiting -> {
        Segments(listOf(false to L("syncShow"), true to L("syncPasteCode")), paste, Modifier.fillMaxWidth()) { paste = it; wrong = false }
        if (paste) Panel {
          Text(D("On the other device, open Sync with Another Device and choose Copy Code. Then paste it here.", "Öffne auf dem anderen Gerät „Mit anderem Gerät abgleichen“ und kopiere dort den Code. Füge ihn dann hier ein."), style = T.sub, color = C.subtle)
          Field(text, L("syncCodeLabel"), placeholder = "sprig-sync://…") { text = it; wrong = false }
          if (wrong) Text(L("syncNoCode"), style = T.subBold, color = C.danger)
          Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            QuietButton(L("syncPasteCode"), icon = AppIcons.Paste) { runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as String }.getOrNull()?.let { text = it.trim(); join(it) } }
            PrimaryButton(D("Sync", "Abgleichen"), icon = AppIcons.Sync, enabled = text.isNotBlank()) { join(text) }
          }
        } else sync.invitation?.let { invitation ->
          Panel(padding = 28.dp) {
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
              Code(invitation.text)
              Text(D("Open Sprig on your phone, go to Sync with Another Device and scan this code.", "Öffne Sprig auf dem Handy, gehe zu „Mit anderem Gerät abgleichen“ und scanne diesen Code."), style = T.body, color = C.text, textAlign = TextAlign.Center)
              QuietButton(L("syncCopyCode"), icon = AppIcons.Copy) { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(invitation.text), null); app.say(L("syncCopied")) }
              if (addresses.size > 1) AddressMenu(addresses, invitation.host) { chosen = it; again() }
            }
          }
        }
        Text(L("syncSameWifi") + if (paste) "" else "\n" + if (isWindows) D("If Windows asks, allow Sprig on private networks.", "Falls Windows fragt, erlaube Sprig in privaten Netzwerken.") else if (isMac) D("If macOS asks, allow Sprig to accept connections.", "Falls macOS fragt, erlaube Sprig eingehende Verbindungen.") else "",
          Modifier.fillMaxWidth(), style = T.foot, color = C.subtle, textAlign = TextAlign.Center)
      }
      is SyncSession.Phase.Working -> Panel(padding = 32.dp) {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
          if (phase.total == 0) CircularProgressIndicator(color = C.sprig) else Bar(phase.files.toFloat() / phase.total)
          Text(if (phase.total == 0) L("syncConnecting", "name" to phase.device.ifEmpty { L("syncOtherDevice") }) else L("syncFiles", "n" to phase.files, "total" to phase.total), style = T.head, color = C.text)
          Text(L("syncStay"), style = T.sub, color = C.subtle)
          QuietButton(L("cancel"), onClick = again)
        }
      }
      is SyncSession.Phase.Done -> Panel(padding = 32.dp) {
        val s = phase.summary
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
          Badge(AppIcons.Check, 72.dp, C.onSprig, C.sprig)
          Text(L(if (phase.waiting > 0) "syncAlmost" else "syncDone"), style = T.title2, color = C.text)
          Text(if (s.isEmpty) L("syncNothing") else phase.device, style = T.sub, color = C.subtle)
          if (phase.waiting > 0) Text(plural(phase.waiting, "syncMarksWaitOne", "syncMarksWaitMany"), style = T.sub, color = C.text, textAlign = TextAlign.Center)
          for ((key, n) in listOf("syncAdded" to s.added, "syncChanged" to s.changed, "syncRemoved" to s.removed, "syncFilesMoved" to s.files)) if (n > 0) Row(Modifier.fillMaxWidth()) { Text(L(key), Modifier.weight(1f), style = T.body, color = C.text); Text(number(n), style = T.bodyBold, color = C.text) }
          QuietButton(L("syncAgain"), icon = AppIcons.Sync, onClick = again)
        }
      }
      is SyncSession.Phase.Failed -> Panel {
        val none = phase.problem == SyncSession.Problem.NO_WIFI
        Empty(if (none) AppIcons.NoWifi else AppIcons.SyncProblem, L("syncFailed"), when (phase.problem) {
          SyncSession.Problem.NO_WIFI -> D("Connect this computer to your home network first.", "Verbinde diesen Computer zuerst mit deinem Heimnetz.")
          SyncSession.Problem.UNREACHABLE -> L("syncErrUnreachable"); SyncSession.Problem.WRONG_CODE -> L("syncErrWrongCode"); SyncSession.Problem.OTHER_VERSION -> L("syncErrVersion")
          SyncSession.Problem.NO_SPACE -> L("syncErrNoSpace"); SyncSession.Problem.BROKEN -> L("syncErrBroken")
        }) {
          if (!none) Text(L("syncSafe"), style = T.sub, color = C.subtle, textAlign = TextAlign.Center)
          PrimaryButton(L("syncTryAgain"), icon = AppIcons.Refresh, onClick = again)
        }
      }
    }
  }
}

@Composable
private fun Code(text: String) {
  val code = remember(text) { qrCode(text) }
  val label = L("syncCodeLabel")
  // Always dark on white, so every camera reads it
  Canvas(Modifier.size(300.dp).clip(RoundedCornerShape(20.dp)).background(Color.White).semantics { contentDescription = label }) {
    val cell = size.width / code.width
    for (y in 0 until code.height) for (x in 0 until code.width) if (code[x, y]) drawRect(Color(0xFF0C1814), Offset(x * cell, y * cell), Size(cell + 0.6f, cell + 0.6f))
  }
}

/** With several networks (cable and Wi-Fi, a VPN) the right one can be picked by hand. */
@Composable
private fun AddressMenu(all: List<Network.Address>, now: String, choose: (String) -> Unit) = Box {
  var open by remember { mutableStateOf(false) }
  TextButton({ open = true }) { Text(D("Network: ", "Netzwerk: ") + now, style = T.sub); Icon(AppIcons.Expand, null, Modifier.size(16.dp)) }
  DropdownMenu(open, { open = false }) { for (a in all) DropdownMenuItem({ Text("${a.ip}  ·  ${a.label}") }, { open = false; choose(a.ip) }) }
}
