package com.mousewerk.sprig.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.domain.L

private val items = listOf(
  Icons.AutoMirrored.Rounded.VolumeUp to "newSound", Icons.Rounded.RecordVoiceOver to "newSpeech", Icons.Rounded.Draw to "newWrite", Icons.AutoMirrored.Rounded.Label to "newTags", Icons.Rounded.EventRepeat to "newPlan",
  Icons.Rounded.LibraryAdd to "newLimit", Icons.Rounded.PauseCircle to "newPause", Icons.Rounded.CloudSync to "newBackup",
)

/** What an update brought, shown once to people who already used Sprig, and again from Settings. */
@Composable
fun WhatsNew(done: () -> Unit) {
  BackHandler(onBack = done)
  Column(Modifier.fillMaxSize().background(C.screen).systemBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
      Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(), Arrangement.spacedBy(24.dp)) {
        Text(L("whatsNewTitle"), Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics { heading() }, style = T.large, color = C.text, textAlign = TextAlign.Center)
        for ((icon, key) in items) Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
          Box(Modifier.size(52.dp).background(C.sprigFill, CircleShape), Alignment.Center) { Icon(icon, null, Modifier.size(26.dp), C.sprig) }
          Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(L(key), style = T.subBold, color = C.text)
            Text(L(key + "Text"), style = T.sub, color = C.subtle)
          }
        }
      }
    }
    PrimaryButton(L("whatsNewContinue"), Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), onClick = done)
  }
}
