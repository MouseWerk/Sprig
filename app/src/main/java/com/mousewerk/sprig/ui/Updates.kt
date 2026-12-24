package com.mousewerk.sprig.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.app.Updater
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.Release
import com.mousewerk.sprig.domain.percentText
import kotlin.math.roundToInt

/** New versions of Sprig from GitHub: look, load, install. */
@Composable
fun UpdatesScreen() {
  val app = LocalApp.current
  val nav = LocalNav.current
  val up = app.updater
  LaunchedEffect(Unit) { if (up.state == Updater.State.Idle || up.state == Updater.State.Current) up.check() }
  Screen(L("updateTitle"), back = { nav.popBackStack() }) { p ->
    Page(p, spacing = 24.dp) {
      SCard {
        Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(14.dp)) {
          when (val s = up.state) {
            Updater.State.Idle, Updater.State.Checking -> Row(Modifier.heightIn(min = 56.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
              CircularProgressIndicator(Modifier.size(28.dp), color = C.sprig); Text(L("updateChecking"), style = T.head, color = C.text)
            }
            Updater.State.Current -> {
              Head(Icons.Rounded.CheckCircle, L("updateCurrent"), L("updateInstalled", "v" to app.version))
              QuietButton(L("updateCheckNow"), icon = Icons.Rounded.Refresh) { up.check() }
            }
            is Updater.State.Found -> { New(s.release, app.version); PrimaryButton(L("updateLoad"), icon = Icons.Rounded.Download) { up.load() } }
            is Updater.State.Loading -> {
              New(s.release, app.version)
              Bar(s.share, height = 8.dp)
              Text(L("updateLoading", "p" to percentText((s.share * 100).roundToInt())), style = T.sub, color = C.subtle)
              QuietButton(L("cancel")) { up.cancel() }
            }
            is Updater.State.Ready -> {
              New(s.release, app.version)
              PrimaryButton(L("updateInstall"), icon = Icons.Rounded.InstallMobile) { up.install() }
              Text(L("updateInstallHint"), style = T.foot, color = C.subtle)
            }
            is Updater.State.Failed -> {
              Head(Icons.Rounded.ErrorOutline, L(if (s.release == null) "updateCheckFailed" else "updateLoadFailed"), L(if (s.damaged) "updateDamaged" else "updateFailedHint"))
              PrimaryButton(L("syncTryAgain"), icon = Icons.Rounded.Refresh) { if (s.release == null) up.check() else up.load() }
            }
          }
        }
      }
      up.release?.notes?.takeIf { it.isNotEmpty() }?.let { SCard { Text(L("updateNotes"), Modifier.padding(bottom = 10.dp), style = T.head, color = C.text); Text(it, style = T.sub, color = C.text) } }
      Group(footer = L("updateAutoFooter")) { ToggleRow(L("updateAuto"), app.prefs.bool(Prefs.UPDATE_AUTO), Icons.Rounded.Autorenew) { app.prefs.set(Prefs.UPDATE_AUTO, it) } }
    }
  }
}

@Composable
private fun Head(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
  IconBadge(icon)
  Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) { Text(title, style = T.head, color = C.text); Text(text, style = T.sub, color = C.subtle) }
}

@Composable
private fun New(r: Release, installed: String) =
  Head(Icons.Rounded.SystemUpdate, L("updateFound", "v" to r.version), L("updateInstalled", "v" to installed) + " · " + L("updateSize", "n" to (r.size / 1_000_000f).roundToInt()))
