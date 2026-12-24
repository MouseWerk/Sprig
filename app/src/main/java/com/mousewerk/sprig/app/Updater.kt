package com.mousewerk.sprig.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.domain.Release
import com.mousewerk.sprig.domain.Releases
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Finds, loads and installs new versions from Sprig's releases on GitHub.
 * Nothing about you or your data is sent. A file is only offered to Android
 * when size, checksum, app and signature are right.
 */
class Updater(private val app: AppModel) {
  sealed interface State {
    data object Idle : State
    data object Checking : State
    data object Current : State
    data class Found(val release: Release) : State
    data class Loading(val release: Release, val share: Float) : State
    data class Ready(val release: Release, val file: File) : State
    /** [release] is known when the download failed, not the check. */
    data class Failed(val release: Release?, val damaged: Boolean = false) : State
  }

  var state by mutableStateOf<State>(State.Idle); private set
  private val context get() = app.context
  private val dir = File(context.cacheDir, "updates")
  private var job: Job? = null

  /** A store that installed Sprig also updates it. */
  val offered: Boolean = installer(context) != "com.android.vending"

  /** The new version, as soon as one is known. */
  val release: Release? get() = when (val s = state) { is State.Found -> s.release; is State.Loading -> s.release; is State.Ready -> s.release; is State.Failed -> s.release; else -> null }

  /** Once a day when Sprig opens, if you want that. A new version is announced once. */
  fun checkDaily() {
    if (!offered || !app.prefs.bool(Prefs.UPDATE_AUTO) || !app.prefs.bool(Prefs.ONBOARDED) || state != State.Idle) return
    val now = System.currentTimeMillis()
    val last = app.prefs.string(Prefs.UPDATE_CHECKED).toLongOrNull() ?: 0
    if (now - last in 0 until DAY) return
    check(quiet = true)
  }

  fun check(quiet: Boolean = false) {
    if (job?.isActive == true) return
    state = State.Checking
    job = app.scope.launch {
      try {
        val found = withContext(Dispatchers.IO) { Releases.read(latest()) }
        app.prefs.set(Prefs.UPDATE_CHECKED, System.currentTimeMillis())
        if (found == null || !Releases.newer(found.version, app.version)) { state = State.Current; withContext(Dispatchers.IO) { dir.deleteRecursively() }; return@launch }
        val file = File(dir, found.file)
        val there = withContext(Dispatchers.IO) { good(file, found) }
        state = if (there) State.Ready(found, file) else State.Found(found)
        if (quiet && app.prefs.string(Prefs.UPDATE_TOLD) != found.version) { app.prefs.set(Prefs.UPDATE_TOLD, found.version); app.updateFound(found.version) }
      } catch (e: CancellationException) { throw e } catch (_: Exception) {
        // A check nobody asked for fails silently and is tried again next time
        state = if (quiet) State.Idle else State.Failed(null)
      }
    }
  }

  fun load() {
    val r = release ?: return
    if (job?.isActive == true) return
    state = State.Loading(r, 0f)
    val before = job
    job = app.scope.launch {
      before?.join() // a stopped download still tidies up
      val file = File(dir, r.file)
      try {
        withContext(Dispatchers.IO) {
          dir.deleteRecursively()
          if (!dir.mkdirs()) throw IOException("no folder")
          val part = File(dir, "part")
          download(r, part) { share -> app.scope.launch { if (state is State.Loading) state = State.Loading(r, share) } }
          if (!good(part, r)) throw Damaged()
          if (!part.renameTo(file)) throw IOException("not renamed")
        }
        state = State.Ready(r, file)
        install()
      } catch (e: CancellationException) { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { dir.deleteRecursively() }; throw e } catch (e: Exception) {
        withContext(Dispatchers.IO) { dir.deleteRecursively() }
        state = State.Failed(r, e is Damaged)
      }
    }
  }

  fun cancel() {
    val r = (state as? State.Loading)?.release ?: return
    job?.cancel()
    state = State.Found(r)
  }

  /** Hands the file to Android, which asks before it installs and checks the signature again. */
  fun install() {
    val s = state as? State.Ready ?: return
    if (!s.file.isFile) { state = State.Found(s.release); return }
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", s.file)
    val opened = runCatching {
      context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
    if (!opened) state = State.Failed(s.release)
  }

  private class Damaged : Exception()

  private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
    connectTimeout = 15_000; readTimeout = 20_000
    setRequestProperty("User-Agent", "Sprig")
  }

  private fun latest(): String {
    val c = open(Releases.LATEST).apply { setRequestProperty("Accept", "application/vnd.github+json") }
    try {
      if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
      return c.inputStream.bufferedReader().use { it.readText() }
    } finally { c.disconnect() }
  }

  private suspend fun download(r: Release, to: File, progress: (Float) -> Unit) {
    val c = open(r.url)
    try {
      if (c.responseCode != 200 || c.url.protocol != "https") throw IOException("HTTP ${c.responseCode}")
      var done = 0L; var shown = 0
      c.inputStream.use { from -> to.outputStream().use { out ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
          kotlinx.coroutines.currentCoroutineContext().ensureActive()
          val n = from.read(buffer); if (n < 0) break
          done += n
          if (done > r.size) throw Damaged()
          out.write(buffer, 0, n)
          val percent = (done * 100 / r.size).toInt()
          if (percent > shown) { shown = percent; progress(percent / 100f) }
        }
      } }
    } finally { c.disconnect() }
  }

  /** The file is complete, unchanged, newer than this Sprig, and signed with the same key. */
  private fun good(file: File, r: Release): Boolean {
    if (!file.isFile || file.length() != r.size) return false
    val sum = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { s -> val b = ByteArray(64 * 1024); while (true) { val n = s.read(b); if (n < 0) break; sum.update(b, 0, n) } }
    if (sum.digest().joinToString("") { "%02x".format(it) } != r.sha256) return false
    val pm = context.packageManager
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
    val new = pm.getPackageArchiveInfo(file.path, flags) ?: return false
    val own = pm.getPackageInfo(context.packageName, flags)
    if (new.packageName != own.packageName || PackageInfoCompat.getLongVersionCode(new) <= PackageInfoCompat.getLongVersionCode(own)) return false
    // Some Androids don't report the signature of a file; the installer checks it in any case
    val key = signers(new)
    return key.isEmpty() || key == signers(own)
  }

  private fun signers(p: PackageInfo): Set<String> =
    ((if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else @Suppress("DEPRECATION") p.signatures) ?: emptyArray()).map { it.toCharsString() }.toSet()

  private companion object {
    const val DAY = 24 * 3600 * 1000L
    fun installer(c: Context): String? = runCatching {
      if (Build.VERSION.SDK_INT >= 30) c.packageManager.getInstallSourceInfo(c.packageName).installingPackageName
      else @Suppress("DEPRECATION") c.packageManager.getInstallerPackageName(c.packageName)
    }.getOrNull()
  }
}
