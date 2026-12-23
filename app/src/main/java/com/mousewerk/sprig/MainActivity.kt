package com.mousewerk.sprig

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.mousewerk.sprig.app.sprig
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.domain.Strings
import com.mousewerk.sprig.ui.LocalApp
import com.mousewerk.sprig.ui.Root
import com.mousewerk.sprig.ui.SprigTheme

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    installSplashScreen()
    super.onCreate(savedInstanceState)
    Strings.systemChanged(resources.configuration.locales[0])
    if (savedInstanceState == null) take(intent)
    val app = sprig
    if (BuildConfig.DEBUG) com.mousewerk.sprig.app.Demo.start(app, intent)
    setContent {
      val theme = app.prefs.string(Prefs.THEME)
      val dark = when (theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
      DisposableEffect(dark) {
        val clear = android.graphics.Color.TRANSPARENT
        val style = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
        enableEdgeToEdge(style, style)
        onDispose { }
      }
      CompositionLocalProvider(LocalApp provides app) { SprigTheme(theme) { Root(app) } }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    take(intent)
  }

  override fun onResume() {
    super.onResume()
    // A new day may have begun while Sprig was away
    sprig.store.dayMayHaveChanged()
    sprig.refreshOutside()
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
    // Only other apps' content, never a path into Sprig's own folder
    sprig.receive(files.filter { it.scheme == "content" && it.authority?.startsWith(packageName) != true }.distinct())
  }
}
