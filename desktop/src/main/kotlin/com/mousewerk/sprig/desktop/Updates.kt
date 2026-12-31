package com.mousewerk.sprig.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.Release
import com.mousewerk.sprig.domain.Releases
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/** Finds new versions among Sprig's releases on GitHub. The browser loads them, the system installs them. */
class Updates(private val app: DesktopApp) {
  sealed interface State {
    data object Idle : State
    data object Checking : State
    data object Current : State
    data class Found(val release: Release) : State
    data object Failed : State
  }
  var state by mutableStateOf<State>(State.Idle); private set

  /** Once a day, if you want that. A new version is announced once. */
  fun checkDaily() {
    if (ending == null || !app.prefs.bool(Prefs.UPDATE_AUTO)) return
    val last = app.prefs.string(Prefs.UPDATE_CHECKED).toLongOrNull() ?: 0
    if (System.currentTimeMillis() - last !in 0 until DAY) check(quiet = true)
  }

  fun check(quiet: Boolean = false) {
    if (state == State.Checking) return
    val before = state
    state = State.Checking
    app.scope.launch {
      state = try {
        val found = withContext(Dispatchers.IO) { ending?.let { Releases.read(latest(), it) } }
        app.prefs.set(Prefs.UPDATE_CHECKED, System.currentTimeMillis())
        if (found == null || !Releases.newer(found.version, app.version)) State.Current else {
          if (quiet && app.prefs.string(Prefs.UPDATE_TOLD) != found.version) { app.prefs.set(Prefs.UPDATE_TOLD, found.version); app.say(L("updateFound", "v" to found.version)) }
          State.Found(found)
        }
      } catch (e: CancellationException) { throw e } catch (_: Exception) {
        // A check nobody asked for fails silently and is tried again later
        if (quiet) before else State.Failed
      }
    }
  }

  private fun latest(): String {
    val c = URI(Releases.LATEST).toURL().openConnection() as HttpURLConnection
    c.connectTimeout = 15_000; c.readTimeout = 15_000
    c.setRequestProperty("User-Agent", "Sprig"); c.setRequestProperty("Accept", "application/vnd.github+json")
    try {
      if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
      return c.inputStream.bufferedReader().use { it.readText() }
    } finally { c.disconnect() }
  }

  companion object {
    private const val DAY = 86_400_000L
    /** How the installer for a computer ends; the workflow "Desktop" names them so. */
    fun ending(mac: Boolean, windows: Boolean, arch: String): String? = when {
      windows -> "-Windows.msi"
      mac -> if (arch == "aarch64" || arch == "arm64") "-Mac-AppleSilicon.dmg" else "-Mac-Intel.dmg"
      else -> null
    }
    val ending = ending(isMac, isWindows, System.getProperty("os.arch"))
  }
}
