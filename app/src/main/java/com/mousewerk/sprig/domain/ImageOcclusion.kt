package com.mousewerk.sprig.domain

import java.util.Locale
import java.util.UUID

/**
 * Cards from one picture: every covered area asks what is under it. The masks
 * are SVG files in the form Anki's add-on uses, so cards from Anki, from iOS
 * and from here look the same.
 */
object ImageOcclusion {
  /** In shares of the picture, 0 to 1. */
  data class Area(val x: Float, val y: Float, val w: Float, val h: Float) {
    fun contains(px: Float, py: Float, slack: Float = 0f) = px >= x - slack && px <= x + w + slack && py >= y - slack && py <= y + h + slack
  }
  data class Box(val area: Area, val label: String = "", val id: String = UUID.randomUUID().toString())

  /** Smaller areas are slips of the finger. */
  const val MIN_SIDE = 0.02f

  fun area(ax: Float, ay: Float, bx: Float, by: Float): Area {
    fun c(v: Float) = v.coerceIn(0f, 1f)
    val x = c(minOf(ax, bx)); val y = c(minOf(ay, by))
    return Area(x, y, c(maxOf(ax, bx)) - x, c(maxOf(ay, by)) - y)
  }

  fun moved(a: Area, dx: Float, dy: Float) = a.copy(x = (a.x + dx).coerceIn(0f, 1 - a.w), y = (a.y + dy).coerceIn(0f, 1 - a.h))

  /** The smallest box under a point, so a small one on a big one can be picked. */
  fun at(x: Float, y: Float, boxes: List<Box>): Box? = boxes.filter { it.area.contains(x, y, 0.012f) }.minByOrNull { it.area.w * it.area.h }

  /** The mask of one card. With [all], the other areas stay covered too. */
  fun svg(asked: Box, boxes: List<Box>, all: Boolean, width: Int, height: Int): String {
    fun n(v: Float) = "%.2f".format(Locale.ROOT, v)
    val shown = if (all) boxes.filter { it.id != asked.id } + asked else listOf(asked)
    val rects = shown.joinToString("") { b ->
      val q = b.id == asked.id
      "<rect${if (q) " class=\"qshape\"" else ""} x=\"${n(b.area.x * width)}\" y=\"${n(b.area.y * height)}\" width=\"${n(b.area.w * width)}\" height=\"${n(b.area.h * height)}\" fill=\"${if (q) "#2D5A4C" else "#9DB8AE"}\"/>"
    }
    return "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 $width $height\">$rects</svg>"
  }

  fun card(title: String, label: String, picture: String, mask: String) = CardPair(
    listOf(title.trim(), "![occl](cardimg/$picture|cardimg/$mask)").filter { it.isNotEmpty() }.joinToString("\n"),
    listOf(label.trim(), "![img](cardimg/$picture)").filter { it.isNotEmpty() }.joinToString("\n"))
}
