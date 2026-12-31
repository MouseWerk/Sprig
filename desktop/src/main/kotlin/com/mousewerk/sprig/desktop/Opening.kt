package com.mousewerk.sprig.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.io.File
import java.util.UUID

/** Files meant for the window that is already open. Sprig started a second time leaves them here and ends. */
class Inbox(root: File) {
  private val dir = File(root, "open")

  /** Also with nothing to open: then the window only comes to the front. */
  fun leave(files: List<File>) {
    dir.mkdirs()
    // Under its last name only when it is complete
    val part = File(dir, "${UUID.randomUUID()}.part")
    part.writeText(files.joinToString("\n") { it.absolutePath })
    part.renameTo(File(dir, part.nameWithoutExtension + ".txt"))
  }

  /** What was left since the last time, or null. */
  fun take(): List<File>? {
    val notes = dir.listFiles { f -> f.name.endsWith(".txt") }?.takeIf { it.isNotEmpty() } ?: return null
    return notes.flatMap { n -> n.readLines().also { n.delete() } }.filter { it.isNotBlank() }.map(::File).filter { it.isFile }
  }
}

/** Size and place of the window, kept between two starts. */
object WindowMemory {
  const val KEY = "desktop.window"

  fun text(s: WindowState): String? {
    val p = s.position
    if (s.isMinimized) return null
    val large = s.placement != WindowPlacement.Floating
    return listOf(s.size.width.value, s.size.height.value, p.x.value, p.y.value).takeIf { all -> all.all { it.isFinite() } }?.joinToString(" ") { it.toInt().toString() }?.plus(if (large) " max" else "")
  }

  /** Null for what can't be read. A place on a screen that is gone is left out. */
  fun read(text: String, screens: List<Rectangle> = screens()): WindowState? {
    val parts = text.split(' ')
    val n = parts.take(4).map { it.toIntOrNull() ?: return null }
    if (n.size < 4 || n[0] < 400 || n[1] < 300) return null
    // The title bar must be in reach
    val bar = Rectangle(n[2] + 40, n[3], (n[0] - 80).coerceAtLeast(1), 30)
    val seen = screens.any { it.intersection(bar).let { i -> i.width >= 80 && i.height >= 15 } }
    return WindowState(if (parts.getOrNull(4) == "max") WindowPlacement.Maximized else WindowPlacement.Floating, false, if (seen) WindowPosition(n[2].dp, n[3].dp) else WindowPosition.PlatformDefault, DpSize(n[0].dp, n[1].dp))
  }

  private fun screens() = runCatching { GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { it.defaultConfiguration.bounds } }.getOrDefault(emptyList())
}
