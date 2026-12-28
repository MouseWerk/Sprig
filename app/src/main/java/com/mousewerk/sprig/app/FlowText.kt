package com.mousewerk.sprig.app

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.models.selection.SelectionBoundary
import androidx.annotation.RequiresApi
import com.mousewerk.sprig.domain.PageCrop
import com.mousewerk.sprig.domain.PageFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The text of a PDF as blocks that flow, page by page, for the reading mode. */
@RequiresApi(35)
class FlowText(private val doc: PdfDoc) {
  private val lock = Mutex()
  private val lines = HashMap<Int, List<PageFlow.Line>>()
  private val pages = HashMap<Int, List<PageFlow.Block>>()
  private var usual: Double? = null

  /** Whether any of a few pages has text to flow. */
  suspend fun hasText() = PageCrop.samplePages((0 until doc.pages).toList()).any { doc.text(it).isNotBlank() }

  /** The blocks of a page. Text that goes on over the page stands with its beginning; the next page starts after it. */
  suspend fun blocks(index: Int): List<PageFlow.Block> = withContext(Dispatchers.Default) {
    lock.withLock {
      val own = plain(index).toMutableList()
      val first = own.firstOrNull()
      if (first != null && index > 0) plain(index - 1).lastOrNull { it.kind != PageFlow.Kind.CUTOUT }?.let { if (PageFlow.goesOn(it, first)) own.removeAt(0) }
      val at = own.indexOfLast { it.kind != PageFlow.Kind.CUTOUT }
      if (at >= 0 && index + 1 < doc.pages) plain(index + 1).firstOrNull()?.let { if (PageFlow.goesOn(own[at], it)) own[at] = PageFlow.joined(own[at], it) }
      own
    }
  }

  /** The page's columns, for zooming in on one. */
  suspend fun areas(i: Int): List<PageFlow.Rect> = withContext(Dispatchers.Default) { lock.withLock {
    val near = (i - 2..i + 2).filter { it in 0 until doc.pages }.associateWith { read(it) }
    PageFlow.areas(PageFlow.body(i) { near[it].orEmpty() })
  } }

  private suspend fun read(i: Int): List<PageFlow.Line> = lines[i] ?: doc.lines(i).also { lines[i] = it }

  private suspend fun plain(i: Int): List<PageFlow.Block> = pages[i] ?: run {
    val near = (i - 2..i + 2).filter { it in 0 until doc.pages }.associateWith { read(it) }
    val body = PageFlow.body(i) { near[it].orEmpty() }
    if (body.isEmpty()) {
      // A scan or a full-page figure: the page itself, unless it is blank
      pictures(doc.picture(i, emptyList())).reduceOrNull(PageFlow.Rect::union)?.let { listOf(PageFlow.Block(PageFlow.Kind.CUTOUT, i, it)) }.orEmpty()
    } else PageFlow.blocks(body, i, usualSize(), pictures(doc.picture(i, near.getValue(i).map { it.rect })))
  }.also { pages[i] = it }

  /** Places without text that show something bigger than a rule or an ornament. */
  private fun pictures(scan: PageCrop.Scan) = scan.bands.filter { it.right - it.left >= 0.12 && it.height >= 0.05 }.map {
    PageFlow.Rect(maxOf(0.0, it.left - 0.01), maxOf(0.0, it.top - 0.008), minOf(1.0, it.right + 0.01), minOf(1.0, it.bottom + 0.008))
  }

  private suspend fun usualSize(): Double = usual ?: PageFlow.usualSize(PageCrop.samplePages((0 until doc.pages).toList()).flatMap { read(it) }).also { usual = it }

  companion object {
    /** A page's lines, each cut where a gap is wider than 2 % of the page, as between columns. */
    fun lines(p: PdfRenderer.Page): List<PageFlow.Line> {
      val text = p.textContents.joinToString("") { it.text }
      val w = p.width.toDouble(); val h = p.height.toDouble()
      fun rect(from: Int, to: Int): PageFlow.Rect? = runCatching { p.selectContent(SelectionBoundary(from), SelectionBoundary(to)) }.getOrNull()?.selectedTextContents?.flatMap { it.bounds }
        ?.filter { it.width() > 0 && it.height() > 0 }?.map { PageFlow.Rect(it.left / w, it.top / h, it.right / w, it.bottom / h) }?.reduceOrNull(PageFlow.Rect::union)
      val out = ArrayList<PageFlow.Line>()
      var start = 0
      while (start < text.length) {
        if (text[start].isWhitespace()) { start++; continue }
        var end = start
        while (end < text.length && text[end] != '\n' && text[end] != '\r') end++
        val whole = rect(start, end)?.let { PageFlow.fullHeight(text.substring(start, end), it, 1 / h) }
        if (whole != null) {
          val words = Regex("\\S+").findAll(text.substring(start, end)).map { start + it.range.first to start + it.range.last + 1 }.toList()
          // A part begins after a wide gap. Most lines have none, which the words' own places tell.
          val parts = ArrayList<Triple<Int, Int, PageFlow.Rect>>()
          for ((a, z) in words) {
            val r = rect(a, z) ?: continue
            val last = parts.lastOrNull()
            if (last != null && r.left - last.third.right <= 0.02) parts[parts.lastIndex] = Triple(last.first, z, last.third.union(r)) else parts += Triple(a, z, r)
          }
          // One height for all parts: a part without tall letters isn't smaller print
          for ((a, z, r) in parts) out += PageFlow.Line(text.substring(a, z), PageFlow.Rect(r.left, whole.top, r.right, whole.bottom), a)
        }
        start = end
      }
      return out
    }
  }
}
