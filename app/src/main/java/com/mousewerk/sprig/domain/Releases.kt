package com.mousewerk.sprig.domain

import com.mousewerk.sprig.data.SprigJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName

/** A version of Sprig on GitHub, with the file that installs it. */
data class Release(val version: String, val notes: String, val file: String, val url: String, val size: Long, val sha256: String)

/** Reads GitHub's answer. Pure, so the rules can be tested. */
object Releases {
  const val LATEST = "https://api.github.com/repos/MouseWerk/Sprig/releases/latest"
  private const val FILES = "https://github.com/MouseWerk/Sprig/releases/download/"
  /** More than any Sprig will ever be; a wrong size must not fill the device. */
  private const val MOST = 300_000_000L

  @Serializable private data class Asset(val name: String = "", val size: Long = 0, val digest: String? = null, @SerialName("browser_download_url") val url: String = "")
  @Serializable private data class Answer(@SerialName("tag_name") val tag: String = "", val body: String? = null, val draft: Boolean = false, val prerelease: Boolean = false, val assets: List<Asset> = emptyList())

  /** Null when the release has no file with this [ending] that can be checked. A release also holds the installers for Windows and Mac. */
  fun read(json: String, ending: String = ".apk"): Release? {
    val a = SprigJson.standard.decodeFromString(Answer.serializer(), json)
    val version = a.tag.removePrefix("v")
    if (a.draft || a.prerelease || numbers(version) == null) return null
    val f = a.assets.firstOrNull { it.name.endsWith(ending, true) } ?: return null
    val sum = f.digest?.removePrefix("sha256:")?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{64}")) } ?: return null
    if (!f.url.startsWith(FILES) || f.size !in 1..MOST) return null
    return Release(version, notes(a.body.orEmpty()), "Sprig-v$version$ending", f.url, f.size, sum)
  }

  private fun numbers(v: String): List<Int>? = v.split('.').map { it.toIntOrNull() ?: return null }

  /** Compared number by number: 3.1.10 comes after 3.1.9. */
  fun newer(version: String, than: String): Boolean {
    val a = numbers(version) ?: return false
    val b = numbers(than.substringBefore('-')) ?: return false
    for (i in 0 until maxOf(a.size, b.size)) { val d = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 }); if (d != 0) return d > 0 }
    return false
  }

  /** The release text without its Markdown signs. */
  fun notes(markdown: String): String = markdown.replace("\r", "").lines().joinToString("\n") { line ->
    line.replace(Regex("^\\s*#{1,6}\\s+"), "").replace(Regex("^(\\s*)[-*]\\s+"), "$1• ")
      .replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1").replace(Regex("\\*\\*|__|`"), "")
  }.replace(Regex("\n{3,}"), "\n\n").trim()
}
