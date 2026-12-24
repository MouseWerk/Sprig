package com.mousewerk.sprig.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.mousewerk.sprig.app.*
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.domain.*
import kotlinx.coroutines.launch

object Links {
  const val DISCORD = "https://discord.gg/TS9BXaJe9f"
  const val GITHUB = "https://github.com/MouseWerk/Sprig"
  const val PRIVACY = "https://mousewerk.de/sprig/privacy"
  const val MAKER = "https://mousewerk.de"
}

fun Context.browse(url: String) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }

@Composable private fun Go() = Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = C.subtle)
@Composable private fun Out() = Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(18.dp), C.subtle)

/** Asks Android whether Sprig may remind you; [done] hears the answer. */
@Composable
fun rememberNotificationRequest(done: (Boolean) -> Unit): () -> Unit {
  val c = LocalContext.current
  val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { done(it) }
  return { if (Build.VERSION.SDK_INT >= 33 && !Reminders.allowed(c)) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else done(Reminders.allowed(c)) }
}

@Composable
fun SettingsScreen() {
  val app = LocalApp.current
  val nav = LocalNav.current
  val c = LocalContext.current
  val prefs = app.prefs
  var allowed by remember { mutableStateOf(Reminders.allowed(c)) }
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = Reminders.allowed(c) }
  val askNotifications = rememberNotificationRequest { allowed = it; app.refreshOutside() }
  var privacy by remember { mutableStateOf(false) }
  var delete by remember { mutableStateOf(false) }
  var deleteAgain by remember { mutableStateOf(false) }
  val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) { app.busy = L("settingsWorking"); app.scope.launch { val text = app.restoreBackup(uri); app.busy = null; app.notice = text } } }
  val auto = app.autoBackup
  val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null && !auto.choose(uri)) app.notice = L("autoBackupFolderFailed") }
  fun chooseFolder() { runCatching { pickFolder.launch(null) }.onFailure { app.notice = L("error") } }
  fun set(key: String, value: Any) { prefs.set(key, value); app.refreshOutside() }

  Screen(L("settings"), back = { nav.popBackStack() }) { p ->
    Page(p, spacing = 24.dp) {
      Group(header = L("settingsAppearance")) {
        ChoiceRow(L("theme"), listOf("system" to L("settingsThemeSystem"), "light" to L("settingsThemeLight"), "dark" to L("settingsThemeDark")), prefs.string(Prefs.THEME), Icons.Rounded.Contrast) { set(Prefs.THEME, it) }
        Line(56.dp)
        ChoiceRow(L("settingsCardTextSize"), listOf("small" to L("settingsTextSmall"), "medium" to L("settingsTextMedium"), "large" to L("settingsTextLarge"), "extraLarge" to L("settingsTextXLarge")), prefs.string(Prefs.CARD_TEXT_SIZE), Icons.Rounded.FormatSize) { set(Prefs.CARD_TEXT_SIZE, it) }
        Line(56.dp)
        ChoiceRow(L("language"), listOf("system" to L("languageSystem"), "en" to "English", "de" to "Deutsch"), prefs.string(Prefs.LANGUAGE), Icons.Rounded.Language) { prefs.set(Prefs.LANGUAGE, it); app.settingsChanged() }
        Line(56.dp)
        ListRow(L("settingsHomeLayout"), icon = Icons.Rounded.Dashboard, end = { Go() }) { nav.go("homeLayout") }
      }
      val cards = { n: Int -> n to L("settingsCardsValue", "n" to n) }
      Group(header = L("settingsStudy"), footer = L("settingsPlanFooter")) {
        ChoiceRow(L("settingsPlan"), listOf("adaptive" to L("settingsPlanAdaptive"), "classic" to L("settingsPlanClassic")), if (prefs.plan == StudyPlan.CLASSIC) "classic" else "adaptive", Icons.Rounded.EventRepeat) { set(Prefs.PLAN, it) }
        Line(56.dp)
        ChoiceRow(L("settingsNewPerDay"), listOf(5, 10, 20, 50, 100).map(cards) + (0 to L("settingsNoLimit")), prefs.int(Prefs.NEW_PER_DAY), Icons.Rounded.LibraryAdd) { set(Prefs.NEW_PER_DAY, it) }
      }
      Group(header = L("settingsStudyRounds"), footer = L("settingsStudyFooter")) {
        ChoiceRow(L("settingsDailyGoal"), listOf(10, 20, 30, 50).map(cards), prefs.dailyGoal, Icons.Rounded.TrackChanges) { set(Prefs.DAILY_GOAL, it) }
        Line(56.dp)
        ChoiceRow(L("settingsFocusLength"), focusOptions.map { it to L("settingsMinutesValue", "n" to it) }, prefs.int(Prefs.FOCUS_MINUTES), Icons.Rounded.Timer) { set(Prefs.FOCUS_MINUTES, it) }
        Line(56.dp)
        ChoiceRow(L("settingsSessionLength"), listOf(10, 20, 30, 50).map(cards), prefs.int(Prefs.SESSION_LENGTH), Icons.Rounded.Checklist) { set(Prefs.SESSION_LENGTH, it) }
        Line(56.dp)
        ChoiceRow(L("settingsRoundSize"), listOf(20, 50, 100).map(cards) + (0 to L("settingsRoundAll")), prefs.int(Prefs.ROUND_SIZE), Icons.Rounded.Style) { set(Prefs.ROUND_SIZE, it) }
        Line(56.dp)
        ToggleRow(L("settingsRepeatMissed"), prefs.bool(Prefs.REPEAT_MISSED), Icons.AutoMirrored.Rounded.Undo) { set(Prefs.REPEAT_MISSED, it) }
        Line(56.dp)
        ToggleRow(L("settingsPlaySounds"), prefs.bool(Prefs.PLAY_SOUNDS), Icons.AutoMirrored.Rounded.VolumeUp) { set(Prefs.PLAY_SOUNDS, it) }
        Line(56.dp)
        ToggleRow(L("settingsHapticFeedback"), prefs.bool(Prefs.HAPTICS), Icons.Rounded.Vibration) { set(Prefs.HAPTICS, it) }
        Line(56.dp)
        ListRow(L("speechTitle"), icon = Icons.Rounded.RecordVoiceOver, end = { Go() }) { nav.go("speech") }
        Line(56.dp)
        ListRow(L("settingsPdfReader"), icon = Icons.AutoMirrored.Rounded.MenuBook, end = { Go() }) { nav.go("readerSettings") }
      }
      val reminder = prefs.bool(Prefs.REMINDER_ON)
      Group(header = L("settingsReminders"), footer = if (reminder && !allowed) L("settingsNotificationsOff") else null) {
        ToggleRow(L("settingsStreakReminder"), reminder, Icons.Rounded.Notifications) { set(Prefs.REMINDER_ON, it); if (it) askNotifications() }
        if (reminder) {
          Line(56.dp)
          ChoiceRow(L("settingsReminderTime"), (5..23).map { it to "%02d:00".format(it) }, prefs.int(Prefs.REMINDER_HOUR), Icons.Rounded.Schedule) { set(Prefs.REMINDER_HOUR, it) }
          if (!allowed) {
            Line(56.dp)
            ListRow(L("settingsOpenNotifications"), icon = Icons.Rounded.Settings, end = { Out() }) { runCatching { c.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName)) } }
          }
        }
      }
      Group(header = L("connectHeader"), footer = L("syncFooter")) {
        ListRow(L("syncTitle"), icon = Icons.Rounded.Sync, end = { Go() }) { nav.go("sync") }
        Line(56.dp)
        ListRow(L("settingsUploadFromComputer"), icon = Icons.Rounded.Computer, end = { Go() }) { nav.go("upload") }
      }
      val lastBackup = auto.last?.let { L("autoBackupLast", "time" to java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM, java.time.format.FormatStyle.SHORT).withLocale(Strings.locale).withZone(java.time.ZoneId.systemDefault()).format(it)) }
        ?: if (auto.on && !auto.failed && !auto.running) L("autoBackupNone") else null
      Group(header = L("settingsBackupRestore"), footer = listOfNotNull(L("autoBackupHint"), lastBackup).joinToString("\n\n")) {
        ToggleRow(L("autoBackup"), auto.on, Icons.Rounded.CloudSync) { if (it) chooseFolder() else auto.turnOff() }
        Line(56.dp)
        if (auto.on) {
          ListRow(L("autoBackupFolder"), icon = Icons.Rounded.Folder, value = if (auto.running) L("settingsWorking") else auto.folderName) { chooseFolder() }
          if (auto.failed) Text(L("autoBackupFailed"), Modifier.padding(start = 56.dp, end = 18.dp, bottom = 12.dp), style = T.foot, color = C.danger)
          Line(56.dp)
        }
        ListRow(L("settingsBackUpEverything"), icon = Icons.Rounded.Archive) {
          app.busy = L("settingsPreparingBackup")
          app.scope.launch {
            val result = runCatching { app.writeBackup() }
            app.busy = null
            result.onSuccess { (file, skipped) -> c.shareFile(file, "application/json"); if (skipped.isNotEmpty()) app.notice = L("settingsBackupSkipped", "files" to skipped.joinToString(", ") { it.substringAfter('_') }) }
              .onFailure { app.notice = L("settingsBackupFailed") }
          }
        }
        Line(56.dp)
        ListRow(L("settingsRestoreFromBackup"), icon = Icons.Rounded.Unarchive) { runCatching { restore.launch(arrayOf("*/*")) }.onFailure { app.notice = L("error") } }
      }
      Group(header = L("settingsCommunity")) {
        ListRow(L("settingsShareWithFriends"), icon = Icons.Rounded.Share) {
          runCatching { c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, L("settingsShareMessage") + "\n" + Links.GITHUB), null)) }
        }
        Line(56.dp)
        ListRow(L("settingsJoinDiscord"), icon = Icons.Rounded.Forum, end = { Out() }) { c.browse(Links.DISCORD) }
        Line(56.dp)
        ListRow(L("settingsGithubRepo"), icon = Icons.Rounded.Code, end = { Out() }) { c.browse(Links.GITHUB) }
      }
      Group(header = L("settingsAbout")) {
        if (app.updater.offered) {
          val new = app.updater.release
          ListRow(L("updateTitle"), icon = Icons.Rounded.SystemUpdate, sub = new?.let { L("updateFound", "v" to it.version) }, value = if (new == null) app.version else null, end = { Go() }) { nav.go("updates") }
          Line(56.dp)
        }
        ListRow(L("whatsNewTitle"), icon = Icons.Rounded.CardGiftcard) { nav.go("news") }
        Line(56.dp)
        ListRow(L("settingsReplayIntro"), icon = Icons.Rounded.Replay) { nav.go("intro") }
        Line(56.dp)
        ListRow(L("settingsPrivacy"), icon = Icons.Rounded.PrivacyTip) { privacy = true }
        Line(56.dp)
        ListRow(L("settingsCreditsLicenses"), icon = Icons.Rounded.Favorite, end = { Go() }) { nav.go("credits") }
      }
      Group { ListRow(L("settingsDeleteAllData"), icon = Icons.Rounded.DeleteForever, tint = C.danger) { delete = true } }
      Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(L("settingsVersion") + " " + app.version, style = T.foot, color = C.subtle)
        TextButton({ c.browse(Links.MAKER) }) { Text(L("settingsMadeBy") + "Mousewerk", style = T.footBold, color = C.sprig) }
      }
    }
  }
  if (privacy) Ask(L("settingsPrivacyTitle"), L("settingsPrivacyMessage"), L("settingsPrivacyReadFull"), close = { privacy = false }) { c.browse(Links.PRIVACY) }
  if (delete) Ask(L("settingsDeleteAllTitle"), L("settingsDeleteAllMessage") + if (auto.on) "\n\n" + L("autoBackupStays") else "", L("settingsContinue"), true, { delete = false }) { deleteAgain = true }
  if (deleteAgain) Ask(L("settingsAbsolutelySure"), L("settingsNoUndo"), L("settingsDeleteEverything"), true, { deleteAgain = false }) { app.deleteEverything() }
}

/** Which sections Home shows, and in which order. */
@Composable
fun HomeLayoutScreen() {
  val app = LocalApp.current
  val nav = LocalNav.current
  val order = HomeSection.order(app.prefs)
  val hidden = HomeSection.hidden(app.prefs)
  fun save(o: List<HomeSection>) = app.prefs.set(Prefs.HOME_ORDER, o.joinToString(",") { it.id })
  Screen(L("settingsHomeLayout"), back = { nav.popBackStack() }) { p ->
    Page(p) {
      Group(footer = L("homeLayoutHint")) {
        order.forEachIndexed { i, s ->
          if (i > 0) Line(56.dp)
          Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 18.dp, end = 10.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Icon(s.icon, null, Modifier.size(24.dp), C.sprig)
            Text(L(s.titleKey), Modifier.weight(1f).padding(start = 10.dp), style = T.body, color = C.text)
            IconBtn(Icons.Rounded.KeyboardArrowUp, L("moveUp", "name" to L(s.titleKey)), enabled = i > 0, tint = if (i > 0) C.sprig else C.line) { app.haptics.play(Haptics.Event.SELECT); save(order.toMutableList().apply { add(i - 1, removeAt(i)) }) }
            IconBtn(Icons.Rounded.KeyboardArrowDown, L("moveDown", "name" to L(s.titleKey)), enabled = i < order.lastIndex, tint = if (i < order.lastIndex) C.sprig else C.line) { app.haptics.play(Haptics.Event.SELECT); save(order.toMutableList().apply { add(i + 1, removeAt(i)) }) }
            val name = L(s.titleKey)
            Switch(s !in hidden, { on -> app.prefs.set(Prefs.HOME_HIDDEN, (if (on) hidden - s else hidden + s).joinToString(",") { it.id }) }, Modifier.semantics { contentDescription = name }, enabled = s != HomeSection.TODAY)
          }
        }
      }
      QuietButton(L("settingsHomeLayoutReset"), icon = Icons.Rounded.RestartAlt) { app.prefs.set(Prefs.HOME_ORDER, null); app.prefs.set(Prefs.HOME_HIDDEN, null) }
    }
  }
}

private class Credit(val name: String, val detail: String, val license: String, val url: String)

@Composable
fun CreditsScreen() {
  val nav = LocalNav.current
  val c = LocalContext.current
  val sounds = listOf(Credit("Ambient sounds", L("creditsMoodistDetail"), "Pixabay Content License / CC0", "https://github.com/remvze/moodist"))
  val software = listOf(
    Credit("Kotlin, kotlinx", L("creditsKotlinDetail"), "Apache License 2.0", "https://github.com/JetBrains/kotlin"),
    Credit("Jetpack Compose, AndroidX, CameraX", L("creditsFrameworkDetail"), "Apache License 2.0", "https://github.com/androidx/androidx"),
    Credit("Material Symbols", L("creditsSymbolsDetail"), "Apache License 2.0", "https://github.com/google/material-design-icons"),
    Credit("ZXing", L("creditsZxingDetail"), "Apache License 2.0", "https://github.com/zxing/zxing"),
    Credit("zstd-jni, Zstandard", L("creditsZstdJniDetail"), "BSD 2-Clause / BSD 3-Clause", "https://github.com/luben/zstd-jni"))
  Screen(L("settingsCreditsLicenses"), back = { nav.popBackStack() }) { p ->
    Page(p) {
      Text(L("creditsIntro"), style = T.body, color = C.subtle)
      for ((title, list) in listOf(L("creditsSounds") to sounds, L("creditsSoftware") to software)) Group(header = title.lowercase(Strings.locale).replaceFirstChar { it.titlecase(Strings.locale) }) {
        list.forEachIndexed { i, x ->
          if (i > 0) Line()
          ListRowFrame(Modifier, { c.browse(x.url) }) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) { Text(x.name, style = T.head, color = C.text); Text(x.detail, style = T.sub, color = C.subtle); Text(x.license, style = T.smallBold, color = C.sprig) }
            Out()
          }
        }
      }
    }
  }
}

/** The web page for a computer in the same Wi-Fi; closed as soon as this screen is left. */
@Composable
fun UploadScreen() {
  val app = LocalApp.current
  val nav = LocalNav.current
  val up = app.upload
  if (up.address != null) KeepAwake()
  DisposableEffect(Unit) { up.start(); onDispose { up.stop() } }
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (up.address == null) up.start() }
  Screen(L("settingsWebUpload"), back = { nav.popBackStack() }) { p ->
    Page(p) {
      val address = up.address
      if (address == null) SCard { Empty(if (up.resting) Icons.Rounded.Computer else Icons.Rounded.WifiOff, L(if (up.resting) "uploadResting" else "settingsConnectWifiFirst")) { PrimaryButton(L(if (up.resting) "uploadStartAgain" else "syncTryAgain"), icon = Icons.Rounded.Refresh) { if (!up.start()) app.haptics.play(Haptics.Event.WRONG) } } }
      else {
        SCard {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { IconBadge(Icons.Rounded.Computer); Text(address, style = T.title3, color = C.sprig) }
            Text(L("settingsWebUploadHint"), style = T.sub, color = C.subtle)
          }
        }
        SCard {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(up.code.chunked(3).joinToString(" "), Modifier.semantics { contentDescription = up.code.toList().joinToString(" ") }, style = T.hero.copy(fontFamily = FontFamily.Monospace), color = C.text)
            Text(L("settingsWebUploadCodeHint"), style = T.sub, color = C.subtle)
          }
        }
        if (up.received.isNotEmpty()) Group {
          up.received.forEachIndexed { i, r ->
            if (i > 0) Line(56.dp)
            ListRow(if (r.ok) L("settingsReceived", "name" to r.name) else r.name, icon = if (r.ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, sub = r.message, tint = if (r.ok) C.text else C.danger)
          }
        }
      }
    }
  }
}
