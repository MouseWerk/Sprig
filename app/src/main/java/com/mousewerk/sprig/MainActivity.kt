package com.mousewerk.sprig

import android.app.UiModeManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.mousewerk.sprig.app.sprig
import com.mousewerk.sprig.app.sprigReady
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.domain.Strings
import com.mousewerk.sprig.ui.LocalApp
import com.mousewerk.sprig.ui.NoSpace
import com.mousewerk.sprig.ui.Root
import com.mousewerk.sprig.ui.SprigTheme

class MainActivity : ComponentActivity() {
  /** Opened while there was no space for the database. */
  private var waiting = false

  override fun onCreate(savedInstanceState: Bundle?) {
    installSplashScreen()
    super.onCreate(savedInstanceState)
    Strings.systemChanged(resources.configuration.locales[0])
    if (!sprigReady) {
      enableEdgeToEdge()
      setContent { SprigTheme("system") { NoSpace { if (sprigReady) recreate() } } }
      waiting = true
      return
    }
    if (savedInstanceState == null || savedInstanceState.getBoolean("waiting")) take(intent)
    val app = sprig
    setContent {
      val theme = app.prefs.string(Prefs.THEME)
      val dark = when (theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
      // A theme chosen in Sprig also holds for the start screen, which Android draws before the app runs
      LaunchedEffect(theme) {
        if (Build.VERSION.SDK_INT >= 31) getSystemService(UiModeManager::class.java)?.setApplicationNightMode(when (theme) { "dark" -> UiModeManager.MODE_NIGHT_YES; "light" -> UiModeManager.MODE_NIGHT_NO; else -> UiModeManager.MODE_NIGHT_AUTO })
      }
      DisposableEffect(dark) {
        val clear = android.graphics.Color.TRANSPARENT
        val style = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
        enableEdgeToEdge(style, style)
        onDispose { }
      }
      CompositionLocalProvider(LocalApp provides app) { SprigTheme(theme) { Root(app) } }
    }
  }

  override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
    outState.putBoolean("waiting", waiting)
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    if (sprigReady) take(intent)
  }

  override fun onResume() {
    super.onResume()
    if (!sprigReady) return
    if (waiting) { recreate(); return }
    sprig.saveAgain()
    sprig.voicesMayHaveChanged()
    // A new day may have begun while Sprig was away
    sprig.store.dayMayHaveChanged()
    sprig.refreshOutside()
    sprig.updater.checkDaily()
    sprig.texts.refresh()
    sprig.tellWidgetAnswers()
    // Made up for here only when leaving didn't work
    sprig.autoBackup.check(leaving = false)
  }

  /** Once a day on leaving, with that day's work in it. */
  override fun onStop() {
    super.onStop()
    if (sprigReady && !isChangingConfigurations) sprig.autoBackup.check(leaving = true)
  }

  /** Links from the widget and shortcuts, and files other apps hand over. */
  private fun take(intent: Intent) {
    if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
    val files = ArrayList<Uri>()
    when (intent.action) {
      Intent.ACTION_VIEW -> intent.data?.let { if (it.scheme == "sprig") sprig.link = it else files += it }
      Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
        IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { files += it }
          ?: IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { files += it }
        if (files.isEmpty()) intent.getStringExtra(Intent.EXTRA_TEXT)?.let { sprig.receiveText(it) }
      }
    }
    sprig.receiveForeign(files)
  }
}
