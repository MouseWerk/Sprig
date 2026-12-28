package com.mousewerk.sprig.domain

import java.text.BreakIterator

/** A page as it is read aloud: its blocks cut into sentences that know their place in them. */
class SpokenPage(all: List<PageFlow.Block>) {
  /** Characters [from] until [to] of the block's text. */
  data class Sentence(val block: Int, val from: Int, val to: Int)

  val blocks = all.filter { b -> b.kind != PageFlow.Kind.CUTOUT && b.text.any { it.isLetterOrDigit() } }
  val sentences: List<Sentence> = blocks.flatMapIndexed { n, b ->
    val cut = BreakIterator.getSentenceInstance().apply { setText(b.text) }
    generateSequence(cut.first() to cut.next()) { (_, z) -> z to cut.next() }.takeWhile { it.second != BreakIterator.DONE }
      .map { (a, z) -> Sentence(n, a, a + b.text.substring(a, z).trimEnd().length) }.filter { it.to > it.from }.toList()
  }
  fun text(s: Sentence) = blocks[s.block].text.substring(s.from, s.to)

  /** The sentence with the character [at] names in its block. */
  fun find(at: (PageFlow.Block) -> Int?): Int? {
    for ((n, b) in blocks.withIndex()) { val c = at(b) ?: continue; return sentences.indexOfLast { it.block == n && it.from <= c }.takeIf { it >= 0 } }
    return null
  }
}
