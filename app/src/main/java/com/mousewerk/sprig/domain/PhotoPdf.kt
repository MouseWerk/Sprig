package com.mousewerk.sprig.domain

import java.io.OutputStream

/** A PDF with one JPEG photo on each page, as small as the photos themselves. */
class PhotoPdf(private val out: OutputStream) {
  private var at = 0L
  private val offsets = ArrayList<Long>()
  private var pages = 0

  init { write("%PDF-1.4\n%\u00E2\u00E3\u00CF\u00D3\n") }

  private fun write(s: String) = write(s.toByteArray(Charsets.ISO_8859_1))
  private fun write(b: ByteArray) { out.write(b); at += b.size }

  /** Objects 1 and 2 are the catalog and the page tree; every page takes three. */
  private fun begin(number: Int) { while (offsets.size < number) offsets += 0L; offsets[number - 1] = at; write("$number 0 obj\n") }

  fun add(jpeg: ByteArray, width: Int, height: Int) {
    val first = 3 + pages * 3
    val w = 595; val h = (595L * height / width).toInt().coerceAtLeast(1)
    begin(first); write("<</Type/Page/Parent 2 0 R/MediaBox[0 0 $w $h]/Resources<</XObject<</P ${first + 1} 0 R>>>>/Contents ${first + 2} 0 R>>\nendobj\n")
    begin(first + 1); write("<</Type/XObject/Subtype/Image/Width $width/Height $height/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/DCTDecode/Length ${jpeg.size}>>\nstream\n"); write(jpeg); write("\nendstream\nendobj\n")
    val draw = "q $w 0 0 $h 0 0 cm /P Do Q"
    begin(first + 2); write("<</Length ${draw.length}>>\nstream\n$draw\nendstream\nendobj\n")
    pages++
  }

  fun finish() {
    begin(1); write("<</Type/Catalog/Pages 2 0 R>>\nendobj\n")
    begin(2); write("<</Type/Pages/Count $pages/Kids[" + (0 until pages).joinToString(" ") { "${3 + it * 3} 0 R" } + "]>>\nendobj\n")
    val start = at
    write("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n" + offsets.joinToString("") { "%010d 00000 n \n".format(java.util.Locale.ROOT, it) })
    write("trailer\n<</Size ${offsets.size + 1}/Root 1 0 R>>\nstartxref\n$start\n%%EOF\n")
    out.flush()
  }
}
