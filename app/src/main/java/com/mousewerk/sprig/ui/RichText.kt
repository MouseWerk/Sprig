package com.mousewerk.sprig.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.mousewerk.sprig.domain.*
import java.io.File
import kotlin.math.max

/*
 * What a card shows, apart from pictures and sounds. Without Android classes:
 * Sprig for Windows and Mac (desktop/) uses this file as well.
 */

@Composable
internal fun RichText(raw: String, style: TextStyle, center: Boolean, color: Color) {
  val blocks = remember(raw) { CardBlock.groups(CardBlock.parse(raw)) }
  val align = if (center) TextAlign.Center else TextAlign.Start
  Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = if (center) Alignment.CenterHorizontally else Alignment.Start) {
    for (group in blocks) if (group.size > 1) {
      // A centred card centres the list as a whole; its points line up
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { for (b in group) if (b is CardBlock.Numbered) ListPoint("${b.n}.", b.text, style, color) else if (b is CardBlock.Bullet) ListPoint("•", b.text, style, color) }
    } else when (val b = group[0]) {
      is CardBlock.Paragraph -> Text(inline(b.text), style = style, color = color, textAlign = align)
      is CardBlock.Heading -> Text(inline(b.text), style = style.copy(fontWeight = FontWeight.Bold, fontSize = style.fontSize * (1.25f - 0.08f * b.level), lineHeight = 1.3.em), color = color, textAlign = align)
      is CardBlock.Bullet -> ListPoint("•", b.text, style, color)
      is CardBlock.Numbered -> ListPoint("${b.n}.", b.text, style, color)
      is CardBlock.Quote -> Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(C.leafPale, RoundedCornerShape(2.dp)))
        Text(inline(b.text), style = style.copy(fontStyle = FontStyle.Italic), color = color)
      }
      is CardBlock.Code -> Box(Modifier.clip(RoundedCornerShape(12.dp)).background(C.fill).horizontalScroll(rememberScrollState()).padding(12.dp)) {
        Text(b.text, style = style.copy(fontFamily = FontFamily.Monospace, fontSize = style.fontSize * 0.85f, fontWeight = FontWeight.Normal), color = color, softWrap = false)
      }
      is CardBlock.Math -> {
        val node = remember(b.tex) { MathText.parse(b.tex) }
        val spoken = remember(b.tex) { MathText.spoken(b.tex) }
        Box(Modifier.shrinkToFit().clearAndSetSemantics { contentDescription = spoken }) { MathView(node, style, color) }
      }
    }
  }
}

@Composable
private fun ListPoint(mark: String, text: String, style: TextStyle, color: Color) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text(mark, style = style, color = C.sprig); Text(inline(text), style = style, color = color) }

@Composable
private fun inline(raw: String): AnnotatedString {
  val mark = C.highlight
  val code = C.fill
  return remember(raw, mark) {
    val t = InlineText.parse(CardText.plainMath(raw))
    buildAnnotatedString {
      append(t.text)
      for (s in t.spans) addStyle(when (s.style) {
        InlineText.Style.BOLD -> SpanStyle(fontWeight = FontWeight.Bold)
        InlineText.Style.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
        InlineText.Style.STRIKE -> SpanStyle(textDecoration = TextDecoration.LineThrough)
        InlineText.Style.CODE -> SpanStyle(fontFamily = FontFamily.Monospace, background = code)
        InlineText.Style.MARK -> SpanStyle(background = mark, fontWeight = FontWeight.SemiBold)
      }, s.start, s.end)
    }
  }
}

/** A formula with real fractions, roots and scripts. */
/** Smaller until it fits; sideways scrolling would fight with the card swipe. */
private fun Modifier.shrinkToFit() = layout { m, k ->
  val p = m.measure(androidx.compose.ui.unit.Constraints())
  val f = if (k.hasBoundedWidth && p.width > k.maxWidth) max(0.4f, k.maxWidth.toFloat() / p.width) else 1f
  layout((p.width * f).toInt(), (p.height * f).toInt()) { p.placeWithLayer(0, 0) { scaleX = f; scaleY = f; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f) } }
}

@Composable
private fun MathView(n: MathNode, style: TextStyle, color: Color) {
  val small = style.copy(fontSize = style.fontSize * 0.7f, lineHeight = 1.2.em)
  when (n) {
    is MathNode.Text -> Text(n.s, style = style, color = color, softWrap = false)
    is MathNode.Row -> Row(verticalAlignment = Alignment.CenterVertically) { n.items.forEach { MathView(it, style, color) } }
    is MathNode.Frac -> Column(Modifier.width(IntrinsicSize.Max).padding(horizontal = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
      val inner = style.copy(fontSize = style.fontSize * 0.85f, lineHeight = 1.25.em)
      MathView(n.top, inner, color)
      Box(Modifier.fillMaxWidth().height(1.5.dp).background(color))
      MathView(n.bottom, inner, color)
    }
    is MathNode.Sqrt -> Row(Modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
      n.index?.let { Box(Modifier.align(Alignment.Top)) { MathView(it, small, color) } }
      Text("√", style = style, color = color)
      Column(Modifier.width(IntrinsicSize.Max)) { Box(Modifier.fillMaxWidth().height(1.5.dp).background(color)); MathView(n.x, style, color) }
    }
    is MathNode.Scripts -> Row(Modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
      MathView(n.base, style, color)
      Column(Modifier.fillMaxHeight(), Arrangement.SpaceBetween) {
        Box { n.sup?.let { MathView(it, small, color) } }
        Box { n.sub?.let { MathView(it, small, color) } }
      }
    }
  }
}

/** The covered areas of an Anki image occlusion: rectangles, ellipses, polygons and paths. */
class MaskShapes(val width: Float, val height: Float, val shapes: List<Shape>) {
  class Shape(val path: Path, val asked: Boolean)

  companion object {
    private val tag = Regex("<(rect|ellipse|circle|polygon|path)\\b[^>]*>", RegexOption.IGNORE_CASE)

    /** [line] turns the data of an SVG path into one to draw; each system has its own way. */
    fun read(file: File, line: (String) -> Path?): MaskShapes = parse(runCatching { file.readText() }.getOrDefault(""), line)

    private fun attr(t: String, name: String) = Regex("(?<![\\w-])$name\\s*=\\s*[\"']([^\"']*)[\"']").find(t)?.groupValues?.get(1)
    private fun num(t: String, name: String): Float? = attr(t, name)?.trim()?.removeSuffix("px")?.toFloatOrNull()

    fun parse(svg: String, line: (String) -> Path?): MaskShapes {
      val head = Regex("<svg[^>]*>", RegexOption.IGNORE_CASE).find(svg)?.value ?: ""
      val box = attr(head, "viewBox")?.trim()?.split(Regex("[\\s,]+"))?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 4 }
      val tags = tag.findAll(svg).toList()
      val asked = ImageOcclusion.asked(tags.map { it.value })
      val shapes = tags.mapIndexedNotNull { i, m ->
        val t = m.value
        val path = when (m.groupValues[1].lowercase()) {
          "rect" -> {
            val x = num(t, "x") ?: 0f; val y = num(t, "y") ?: 0f
            val w = num(t, "width"); val h = num(t, "height")
            if (w == null || h == null) null else Path().apply { addRoundRect(RoundRect(Rect(x, y, x + w, y + h), CornerRadius(num(t, "rx") ?: 0f))) }
          }
          "ellipse", "circle" -> {
            val rx = num(t, "rx") ?: num(t, "r"); val ry = num(t, "ry") ?: num(t, "r")
            val cx = num(t, "cx") ?: 0f; val cy = num(t, "cy") ?: 0f
            if (rx == null || ry == null) null else Path().apply { addOval(Rect(cx - rx, cy - ry, cx + rx, cy + ry)) }
          }
          "polygon" -> attr(t, "points")?.trim()?.split(Regex("[\\s,]+"))?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size >= 6 }?.let { p ->
            Path().apply { moveTo(p[0], p[1]); for (i in 2 until p.size - 1 step 2) lineTo(p[i], p[i + 1]); close() }
          }
          else -> attr(t, "d")?.let { d -> line(d) }
        }
        path?.let { Shape(it, asked[i]) }
      }
      return MaskShapes(box?.get(2) ?: num(head, "width") ?: 1f, box?.get(3) ?: num(head, "height") ?: 1f, shapes)
    }
  }
}
