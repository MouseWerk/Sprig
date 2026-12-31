package com.mousewerk.sprig.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.mousewerk.sprig.data.Card
import com.mousewerk.sprig.domain.CardText
import com.mousewerk.sprig.domain.InlineText
import androidx.compose.ui.graphics.asAndroidPath
import com.mousewerk.sprig.ui.Images
import com.mousewerk.sprig.ui.MaskShapes
import com.mousewerk.sprig.ui.svgPath
import java.io.File
import java.util.Locale
import kotlin.math.min

/** Cards as a PDF to print double-sided and cut out: eight to a page, the backs mirrored so they line up. */
object CardPrinter {
  private const val MARGIN = 28f
  private const val COLUMNS = 2
  private const val ROWS = 4

  /** US letter where that paper is used, else A4 (points). */
  fun page(country: String): Pair<Int, Int> = if (country in setOf("US", "CA", "MX", "PH", "CL", "CO", "VE")) 612 to 792 else 595 to 842

  /** Column and row of a card on its page; the back's columns are swapped. */
  fun place(i: Int, back: Boolean): Pair<Int, Int> { val c = i % COLUMNS; return (if (back) COLUMNS - 1 - c else c) to i / COLUMNS }

  fun write(cards: List<Card>, images: File, to: File, country: String = Locale.getDefault().country) {
    val (w, h) = page(country)
    val doc = PdfDocument()
    try {
      var number = 0
      for (sheet in cards.chunked(COLUMNS * ROWS)) for (back in listOf(false, true)) {
        val page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, ++number).create())
        val cw = (w - 2 * MARGIN) / COLUMNS; val ch = (h - 2 * MARGIN) / ROWS
        sheet.forEachIndexed { i, c ->
          val (x, y) = place(i, back)
          side(page.canvas, if (back) c.answer else c.question, images, RectF(MARGIN + x * cw + 16, MARGIN + y * ch + 14, MARGIN + (x + 1) * cw - 16, MARGIN + (y + 1) * ch - 14))
        }
        if (!back) cuts(page.canvas, w.toFloat(), h.toFloat(), cw, ch)
        doc.finishPage(page)
      }
      to.outputStream().use { doc.writeTo(it) }
    } finally { doc.close() }
  }

  private fun cuts(c: Canvas, w: Float, h: Float, cw: Float, ch: Float) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFB0B5B2.toInt(); strokeWidth = 0.6f; style = Paint.Style.STROKE; pathEffect = DashPathEffect(floatArrayOf(4f, 4f), 0f) }
    for (i in 0..COLUMNS) c.drawLine(MARGIN + i * cw, MARGIN, MARGIN + i * cw, h - MARGIN, p)
    for (i in 0..ROWS) c.drawLine(MARGIN, MARGIN + i * ch, w - MARGIN, MARGIN + i * ch, p)
  }

  private fun side(c: Canvas, raw: String, images: File, box: RectF) {
    val file = CardText.pictures(raw).firstOrNull()?.let { File(images, it) }
    val picture: Bitmap? = file?.let { Images.load(it, 900) }
    val text = InlineText.parse(CardText.plainMath(CardText.stripImages(raw))).text.trim()
    var top = box.top
    if (picture != null) {
      val room = if (text.isEmpty()) box.height() else box.height() * 0.58f
      val s = min(box.width() / picture.width, room / picture.height)
      val iw = picture.width * s; val ih = picture.height * s
      val x = box.centerX() - iw / 2; val y = if (text.isEmpty()) box.centerY() - ih / 2 else box.top
      c.drawBitmap(picture, null, RectF(x, y, x + iw, y + ih), Paint(Paint.FILTER_BITMAP_FLAG))
      // The covered parts of a picture card: dark is asked, light only hidden
      CardText.occlusionToken.find(raw)?.takeIf { it.groupValues[1] == file.name }?.let { m ->
        val mask = MaskShapes.read(File(images, m.groupValues[2]), ::svgPath)
        c.save(); c.translate(x, y); c.scale(iw / mask.width, ih / mask.height)
        for (shape in mask.shapes.sortedBy { it.asked }) c.drawPath(shape.path.asAndroidPath(), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (shape.asked) 0xFF333333.toInt() else 0xFFBFBFBF.toInt() })
        c.restore()
      }
      top = y + ih + 6
    }
    if (text.isEmpty()) return
    val room = box.bottom - top
    fun layout(size: Float, lines: Int = Int.MAX_VALUE): StaticLayout {
      val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; color = Color.BLACK; typeface = Typeface.SANS_SERIF }
      return StaticLayout.Builder.obtain(text, 0, text.length, paint, box.width().toInt()).setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END).build()
    }
    var size = 18f
    var l = layout(size)
    while (l.height > room && size > 6f) { size -= 1f; l = layout(size) }
    // Even the smallest text can be too long for a card: it ends with dots
    if (l.height > room) l = layout(size, maxOf(1, (room / (l.height.toFloat() / l.lineCount)).toInt()))
    c.save(); c.translate(box.left, top + (room - l.height) / 2); l.draw(c); c.restore()
  }
}
