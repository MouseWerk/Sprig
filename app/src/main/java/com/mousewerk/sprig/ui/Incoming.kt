package com.mousewerk.sprig.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.app.*
import com.mousewerk.sprig.data.FolderKind
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.plural
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Android's own file picker, for decks, PDFs and audio alike. */
@Composable
fun FilePicker() {
  val app = LocalApp.current
  val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
    val folder = app.pickFolder
    if (app.pickStraight) app.importStraight(uris, folder) else app.receive(uris)
    app.pickFolder = null; app.pickStraight = false
  }
  LaunchedEffect(app.pickFiles) {
    if (!app.pickFiles) return@LaunchedEffect
    app.pickFiles = false
    runCatching { picker.launch(arrayOf("*/*")) }.onFailure { app.notice = L("error") }
  }
}

/** One sheet for each file that came in, one after another. */
@Composable
fun IncomingSheets() {
  val app = LocalApp.current
  val nav = LocalNav.current
  val item = app.incoming.firstOrNull() ?: return
  if (app.busy != null) return
  key(item) {
    val kind = remember { fileKind(item.name, item.file) }
    var name by remember { mutableStateOf(trackName(item.name).let { if (kind == FileKind.AUDIO) it else item.name.substringBeforeLast('.') }) }
    var folder by remember { mutableStateOf<String?>(null) }
    val close = { app.incoming.remove(item); item.file.parentFile?.deleteRecursively(); Unit }
    Sheet(close) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        IconBadge(when (kind) { FileKind.DECK, FileKind.ANKI -> Icons.Rounded.Style; FileKind.PDF -> Icons.Rounded.PictureAsPdf; FileKind.AUDIO -> Icons.Rounded.Headphones; FileKind.UNKNOWN -> Icons.Rounded.ErrorOutline }, 52.dp)
        Column(Modifier.weight(1f)) {
          Text(L(when (kind) { FileKind.DECK -> "incomingDeck"; FileKind.ANKI -> "incomingAnki"; FileKind.PDF -> "incomingPDF"; FileKind.AUDIO -> "incomingAudio"; FileKind.UNKNOWN -> "incomingUnknown" }), style = T.title3, color = C.text)
          Text(item.name + if (app.incoming.size > 1) " (1/${app.incoming.size})" else "", style = T.sub, color = C.subtle, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
      }
      if (kind == FileKind.UNKNOWN) {
        Text(L("incomingUnsupported"), style = T.body, color = C.subtle)
        PrimaryButton("OK", onClick = close)
        return@Sheet
      }
      Field(name, { name = it }, L("incomingName"), single = true)
      val folders = app.store.folders(when (kind) { FileKind.PDF -> FolderKind.PDF; FileKind.AUDIO -> FolderKind.AUDIO; else -> FolderKind.DECK })
      if (folders.isNotEmpty()) Group { ChoiceRow(L("incomingFolder"), listOf<Pair<String?, String>>(null to L("incomingNoFolder")) + folders.map { it.id to it.name }, folder, Icons.Rounded.Folder) { folder = it } }
      PrimaryButton(L("incomingImport"), icon = Icons.Rounded.Download, enabled = name.isNotBlank()) {
        app.busy = L("settingsWorking")
        app.scope.launch {
          val r = withContext(Dispatchers.IO) { app.importFile(item.file, item.name, name, folder) { n, all -> app.scope.launch { if (app.busy != null) app.busy = L("settingsWorking") + " $n/$all" } } }
          app.busy = null
          close()
          val last = app.incoming.isEmpty()
          when (r) {
            is Imported.Failed -> app.notice = r.message
            is Imported.NewDeck -> { app.haptics.play(Haptics.Event.CORRECT); app.toast(L("decksCreatedWithCards", "name" to r.deck.name, "cards" to r.cards)); if (last) { nav.home("decks"); nav.go("deck/${r.deck.id}") } }
            is Imported.Pdf -> { app.haptics.play(Haptics.Event.CORRECT); app.toast(plural(1, "explorePdfsImportedOne", "explorePdfsImported")); if (last) nav.home("library") }
            is Imported.Sound -> { app.haptics.play(Haptics.Event.CORRECT); app.toast(L("uploadAddedToAudio")); if (last) nav.home("audio") }
          }
        }
      }
    }
  }
}
