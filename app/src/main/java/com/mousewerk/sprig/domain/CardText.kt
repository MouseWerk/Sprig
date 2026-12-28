package com.mousewerk.sprig.domain

import java.text.Normalizer

/** Named and numeric HTML entities. */
object Html {
  private val names: Map<String, String> by lazy {
    Html::class.java.getResourceAsStream("/entities.tsv")!!.bufferedReader().useLines { lines ->
      lines.filter { it.isNotEmpty() }.associate { line ->
        val (name, codes) = line.split('\t')
        name to codes.split(',').joinToString("") { String(Character.toChars(it.toInt())) }
      }
    }
  }
  private val entity = Regex("&(#[xX][0-9a-fA-F]{1,6}|#[0-9]{1,7}|[A-Za-z][A-Za-z0-9]*);")

  /** One pass, so `&amp;lt;` becomes `&lt;`. A no-break space becomes a plain one. */
  fun decode(text: String): String {
    if ('&' !in text) return text
    return entity.replace(text) { m ->
      val body = m.groupValues[1]
      val out = if (body.startsWith("#")) {
        val hex = body[1] == 'x' || body[1] == 'X'
        val code = body.drop(if (hex) 2 else 1).toIntOrNull(if (hex) 16 else 10)
        if (code != null && Character.isValidCodePoint(code) && code !in 0xD800..0xDFFF && code != 0) String(Character.toChars(code)) else null
      } else names[body] ?: names[body.lowercase()]
      (if (out == "\u00A0") " " else out) ?: m.value
    }
  }

  private val br = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
  private val blockEnd = Regex("</(?:div|p|li|tr|h[1-6])\\s*>", RegexOption.IGNORE_CASE)
  private val tag = Regex("<[^>]+>")

  fun toText(s: String): String =
    decode(s.replace(br, "\n").replace(blockEnd, "\n").replace(tag, "")).replace(Regex("\n{3,}"), "\n\n").trim()
}

/** Typed-answer checking, tolerant of case, accents, punctuation, articles and small typos. */
object Fuzzy {
  enum class Verdict { EXACT, CLOSE, WRONG }

  fun normalize(s: String): String {
    val cs = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).codePoints().toArray()
    fun digit(i: Int) = i in cs.indices && cs[i] in 48..57
    fun word(c: Int) = Character.isAlphabetic(c) || Character.isDigit(c) || Character.getType(c) == Character.OTHER_NUMBER.toInt()
    val out = StringBuilder()
    var space = true
    for ((i, c) in cs.withIndex()) {
      if (c in 0x300..0x36F) continue
      // Signs that change what is meant: 1,5 is not 5, -5 is not 5, C++ is not C
      when {
        c < 128 && c.toChar() in ",./:" && digit(i - 1) && digit(i + 1) -> out.append(if (c == '.'.code) ',' else c.toChar())
        (c == '-'.code || c == 0x2212 || c == 0x2013) && digit(i + 1) && (i == 0 || cs[i - 1] == ' '.code) -> { out.append('-'); space = false }
        (c == '+'.code || c == '#'.code) && !space && !(i + 1 in cs.indices && word(cs[i + 1])) -> out.append(c.toChar())
        word(c) -> { out.appendCodePoint(c); space = false }
        !space -> { out.append(' '); space = true }
      }
    }
    return out.toString().trim()
  }

  fun levenshtein(a: String, b: String): Int {
    if (a.isEmpty()) return b.length
    if (b.isEmpty()) return a.length
    var prev = IntArray(b.length + 1) { it }
    var cur = IntArray(b.length + 1)
    for (i in 1..a.length) {
      cur[0] = i
      for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
      val t = prev; prev = cur; cur = t
    }
    return prev[b.length]
  }

  private val leading = setOf("the", "a", "an", "to", "der", "die", "das", "den", "dem", "des", "ein", "eine", "einen", "einem",
    "einer", "eines", "el", "la", "los", "las", "un", "una", "le", "les", "l")

  fun stripLeadingWord(n: String): String {
    val space = n.indexOf(' ')
    return if (space > 0 && n.substring(0, space) in leading) n.substring(space + 1) else n
  }

  fun tolerance(expected: String): Int = when {
    expected.length <= 3 -> 0
    expected.length <= 8 -> 1
    expected.length <= 16 -> 2
    else -> 3
  }

  fun compare(t: String, e: String): Verdict {
    if (t.isEmpty() || e.isEmpty()) return Verdict.WRONG
    if (t == e) return Verdict.EXACT
    // A number is right or wrong: 1914 is not almost 1918
    if (numbers(t) != numbers(e)) return Verdict.WRONG
    val tol = tolerance(e)
    return if (tol > 0 && levenshtein(t, e) <= tol) Verdict.CLOSE else Verdict.WRONG
  }

  /** Small digits count too: a² + b² is not almost a² + b³. */
  private fun numbers(s: String) = s.split(Regex("[^0-9,./:⁰¹²³⁴⁵⁶⁷⁸⁹₀₁₂₃₄₅₆₇₈₉-]+")).filter { it.isNotEmpty() }

  /** Against a card's answer, as it is written (x^2) and as the card shows it (x²). */
  fun checkCard(typed: String, answer: String): Verdict {
    val written = check(typed, CardText.stripImages(answer))
    val shown = if (written == Verdict.EXACT) written else check(typed, CardText.display(CardText.stripImages(answer)))
    return if (shown == Verdict.EXACT || written == Verdict.WRONG) shown else written
  }

  /** Alternatives are separated by ; , / "or" "oder", but 1,5 and 3/4 stay whole. */
  private val separators = Regex(";|(?<!\\d)[,/]|[,/](?!\\d)|\\s+or\\s+|\\s+oder\\s+", RegexOption.IGNORE_CASE)

  fun check(typed: String, expected: String): Verdict {
    val rawTyped = typed.trim()
    if (rawTyped.isEmpty()) return Verdict.WRONG
    // Answers made of signs only ("+", "→") have no normal form
    fun raw(v: String) = v.trim().replace(Regex("\\s+"), " ").lowercase()
    if (raw(typed) == raw(expected)) return Verdict.EXACT
    val parts = expected.split(separators).map { it.trim() }.filter { it.isNotEmpty() }
    val t = normalize(rawTyped)
    if (t.isEmpty()) return Verdict.WRONG
    var best = Verdict.WRONG
    for (e in (listOf(expected) + parts).map(::normalize).filter { it.isNotEmpty() }) {
      for ((a, b) in listOf(t to e, stripLeadingWord(t) to stripLeadingWord(e))) when (compare(a, b)) {
        Verdict.EXACT -> return Verdict.EXACT
        Verdict.CLOSE -> best = Verdict.CLOSE
        Verdict.WRONG -> {}
      }
    }
    return best
  }
}

/**
 * Card markup: Markdown, `==highlight==`, `$math$`, and image tokens
 * `![img](cardimg/<file>)` / `![occl](cardimg/<base>|cardimg/<mask>)`, and
 * sounds `![snd](cardimg/<file>)`.
 */
object CardText {
  val imageToken = Regex("!\\[img\\]\\(cardimg/([^)\\s]+)\\)")
  val occlusionToken = Regex("!\\[occl\\]\\(cardimg/([^)\\s|]+)\\|cardimg/([^)\\s|]+)\\)")
  val anyToken = Regex("!\\[img\\]\\(cardimg/([^)\\s]+)\\)|!\\[occl\\]\\(cardimg/([^)\\s|]+)\\|cardimg/([^)\\s|]+)\\)|!\\[snd\\]\\(cardimg/([^)\\s]+)\\)")
  val soundToken = Regex("!\\[snd\\]\\(cardimg/([^)\\s]+)\\)")
  /** No space (or "=") right inside the marks, so "== and ===" is left alone. */
  val highlight = Regex("==([^\\s=](?:[\\s\\S]*?[^\\s=])?)==")
  /** Pandoc style, so "$5 or $10" stays text. */
  val inlineMath = Regex("\\$([^\\s$](?:[^$\\n]*[^\\s$])?)\\$(?!\\d)")
  private val blockMath = Regex("\\$\\$([\\s\\S]+?)\\$\\$")
  private val fence = Regex("(?m)^\\s*```.*$\\n?")
  private val imageFile = Regex("cardimg/([^)\\s|]+)")

  /** Markdown signs meant literally: \\*, \\_, \\` and \\~. */
  val escaped = Regex("\\\\([*_`~])")

  /** A side as the card widget can show it, or null when it takes more than text. */
  fun widget(raw: String): String? =
    if ("cardimg/" in raw || "```" in raw || "$$" in raw || "\n|" in raw || raw.length > 400 || inlineMath.containsMatchIn(raw)) null else display(raw).trim().ifEmpty { null }

  /** Plain text for search, lists and telling options apart. */
  fun display(raw: String): String {
    val s = withoutMedia(raw)
    return if ('\\' in s) s.replace(escaped) { it.groupValues[1] } else s
  }

  private fun withoutMedia(raw: String): String {
    var s = raw
    if ("![" in s) s = s.replace(Regex("\\n?(?:!\\[img\\]\\(cardimg/[^)\\s]+\\)|!\\[occl\\]\\(cardimg/[^)\\s|]+\\|cardimg/[^)\\s|]+\\)|!\\[snd\\]\\(cardimg/[^)\\s]+\\))"), "")
    s = s.trimStart('\n')
    return plainMath(s).replace(highlight) { it.groupValues[1] }
  }

  fun plainMath(s: String): String {
    if ('$' !in s && "```" !in s) return s
    return s.replace(fence, "").replace(blockMath) { MathText.plain(it.groupValues[1]) }
      .replace(inlineMath) { MathText.plain(it.groupValues[1]) }.trim()
  }

  fun stripImages(raw: String): String = raw.replace(anyToken, " ").replace(Regex("[ \\t]{2,}"), " ").trim()

  /** Text for read-aloud. */
  fun speakable(raw: String): String = raw.replace(Regex("!\\[[^\\]]*\\]\\([^)]*\\)"), " ")
    .replace(highlight) { it.groupValues[1] }
    .replace(blockMath) { MathText.spoken(it.groupValues[1]) }.replace(inlineMath) { MathText.spoken(it.groupValues[1]) }
    .replace(Regex("<[^>]+>"), " ").replace(escaped, " ")
    // A gap in a cloze card is a short silence, not nothing
    .replace(Regex("_{2,}"), "…").replace(Regex("[*_~#`$]"), "").trim()

  /** The sounds of a side in the order they play. */
  fun sounds(raw: String): List<String> = if ("![snd]" !in raw) emptyList() else soundToken.findAll(raw).map { it.groupValues[1] }.toList()
  fun withoutSounds(raw: String): String = if ("![snd]" !in raw) raw else raw.replace(soundToken, "").replace(Regex("\n{3,}"), "\n\n").trim()
  fun soundCard(file: String) = "![snd](cardimg/$file)"
  /** A side with a sound and nothing to see. */
  fun isOnlySound(raw: String) = "![snd]" in raw && withoutSounds(raw).isBlank()
  /** The pictures alone. */
  fun pictures(text: String): List<String> = imageFiles(withoutSounds(text))

  /** Every file a card's text refers to: pictures (both halves of occlusion tokens) and sounds. */
  fun imageFiles(text: String): List<String> =
    if ("cardimg/" !in text) emptyList() else imageFile.findAll(text).map { it.groupValues[1] }.toList()

  sealed interface Part {
    data class Text(val text: String) : Part
    data class Image(val file: String, val mask: String?) : Part
    data class Sound(val file: String) : Part
  }

  /** Text runs, images and sounds, in order. */
  fun parts(raw: String): List<Part> {
    val out = ArrayList<Part>()
    var at = 0
    for (m in anyToken.findAll(raw)) {
      raw.substring(at, m.range.first).trim().let { if (it.isNotEmpty()) out += Part.Text(it) }
      out += if (m.groupValues[4].isNotEmpty()) Part.Sound(m.groupValues[4]) else if (m.groupValues[1].isNotEmpty()) Part.Image(m.groupValues[1], null) else Part.Image(m.groupValues[2], m.groupValues[3])
      at = m.range.last + 1
    }
    raw.substring(at).trim().let { if (it.isNotEmpty()) out += Part.Text(it) }
    return out
  }
}

/** Inline Markdown: bold, italic, strike, code, links and ==highlights== as spans over plain text. */
data class InlineText(val text: String, val spans: List<Span>) {
  enum class Style { BOLD, ITALIC, STRIKE, CODE, MARK }
  data class Span(val start: Int, val end: Int, val style: Style)

  companion object {
    private val rules = listOf(
      Regex("`([^`\\n]+)`") to Style.CODE,
      CardText.highlight to Style.MARK,
      Regex("\\*\\*(?=\\S)([\\s\\S]+?)(?<=\\S)\\*\\*") to Style.BOLD,
      Regex("(?<![\\w_])__(?=\\S)([\\s\\S]+?)(?<=\\S)__(?![\\w_])") to Style.BOLD,
      Regex("~~(?=\\S)([\\s\\S]+?)(?<=\\S)~~") to Style.STRIKE,
      Regex("(?<![*\\w])\\*(?=[^\\s*])([^*\\n]*?)(?<=[^\\s*])\\*(?![*\\w])") to Style.ITALIC,
      Regex("(?<![\\w_])_(?=[^\\s_])([^_\\n]*?)(?<=[^\\s_])_(?![\\w_])") to Style.ITALIC,
    )
    private val link = Regex("(?<!!)\\[([^\\]\\n]+)\\]\\((?:https?://|mailto:)[^)\\s]+\\)")

    fun parse(raw: String): InlineText {
      val out = StringBuilder()
      val spans = ArrayList<Span>()
      fun walk(s: String) {
        var rest = s
        while (rest.isNotEmpty()) {
          val hits = rules.mapNotNull { (r, st) -> r.find(rest)?.let { it to (st as Style?) } } + listOfNotNull(link.find(rest)?.let { it to null })
          val (m, style) = hits.minByOrNull { it.first.range.first } ?: break
          out.append(rest, 0, m.range.first)
          val start = out.length
          if (style == Style.CODE) out.append(m.groupValues[1]) else walk(m.groupValues[1])
          if (style != null) spans += Span(start, out.length, style)
          rest = rest.substring(m.range.last + 1)
        }
        out.append(rest)
      }
      // Escaped signs wait outside the reach of the rules
      walk(if ('\\' in raw) raw.replace(CardText.escaped) { (ESCAPED + SIGNS.indexOf(it.groupValues[1])).toString() } else raw)
      for (i in out.indices) if (out[i] in ESCAPED..ESCAPED + 3) out.setCharAt(i, SIGNS[out[i] - ESCAPED])
      return InlineText(out.toString(), spans)
    }

    private const val ESCAPED = '\uE100'
    private const val SIGNS = "*_`~"
  }
}

/** One block of card text. */
sealed interface CardBlock {
  data class Paragraph(val text: String) : CardBlock
  data class Heading(val level: Int, val text: String) : CardBlock
  data class Bullet(val text: String) : CardBlock
  data class Numbered(val n: Int, val text: String) : CardBlock
  data class Quote(val text: String) : CardBlock
  data class Code(val text: String) : CardBlock
  data class Math(val tex: String) : CardBlock

  companion object {
    private val heading = Regex("^(#{1,3})\\s+(.+)$")
    private val bullet = Regex("^[-*•+]\\s+(.+)$")
    private val numbered = Regex("^(\\d{1,3})[.)]\\s+(.+)$")
    private val quote = Regex("^>\\s?(.*)$")

    private fun isPoint(b: CardBlock?) = b is Bullet || b is Numbered

    /** The blocks with the points of each list kept together. */
    fun groups(blocks: List<CardBlock>): List<List<CardBlock>> = blocks.fold(ArrayList<ArrayList<CardBlock>>()) { out, b ->
      if (isPoint(b) && isPoint(out.lastOrNull()?.last())) out.last().add(b) else out.add(arrayListOf(b))
      out
    }

    /** Splits card text into blocks; plain text stays one paragraph. */
    fun parse(text: String): List<CardBlock> {
      val out = ArrayList<CardBlock>()
      val paragraph = ArrayList<String>()
      var code: ArrayList<String>? = null
      var math: ArrayList<String>? = null
      fun flush() { if (paragraph.isNotEmpty()) { out += Paragraph(paragraph.joinToString("\n")); paragraph.clear() } }
      for (line in text.split("\n")) {
        val t = line.trim()
        val c = code
        if (c != null) { if (t.startsWith("```")) { out += Code(c.joinToString("\n")); code = null } else c += line; continue }
        val m = math
        if (m != null) {
          if (t.endsWith("$$")) { m += t.dropLast(2); out += Math(m.joinToString(" ").trim()); math = null } else m += t
          continue
        }
        if (t.startsWith("```")) { flush(); code = ArrayList(); continue }
        if (t.startsWith("$$")) {
          flush()
          val rest = t.drop(2)
          if (rest.endsWith("$$")) out += Math(rest.dropLast(2).trim()) else math = arrayListOf(rest)
          continue
        }
        val h = heading.find(t); val b = bullet.find(t); val n = numbered.find(t); val q = quote.find(t)
        when {
          h != null -> { flush(); out += Heading(h.groupValues[1].length, h.groupValues[2]) }
          b != null -> { flush(); out += Bullet(b.groupValues[1]) }
          n != null -> { flush(); out += Numbered(n.groupValues[1].toInt(), n.groupValues[2]) }
          q != null -> { flush(); out += Quote(q.groupValues[1]) }
          t.isEmpty() -> flush()
          else -> paragraph += line
        }
      }
      code?.let { out += Code(it.joinToString("\n")) }
      math?.let { out += Math(it.joinToString(" ")) }
      flush()
      return out
    }
  }
}

/** A small LaTeX subset as a tree. */
sealed interface MathNode {
  data class Text(val s: String) : MathNode
  data class Row(val items: List<MathNode>) : MathNode
  data class Frac(val top: MathNode, val bottom: MathNode) : MathNode
  data class Sqrt(val x: MathNode, val index: MathNode?) : MathNode
  data class Scripts(val base: MathNode, val sup: MathNode?, val sub: MathNode?) : MathNode
}

object MathText {
  val symbols: Map<String, String> = mapOf(
    "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε", "varepsilon" to "ε", "zeta" to "ζ", "eta" to "η",
    "theta" to "θ", "vartheta" to "ϑ", "iota" to "ι", "kappa" to "κ", "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ", "pi" to "π",
    "rho" to "ρ", "sigma" to "σ", "tau" to "τ", "upsilon" to "υ", "phi" to "φ", "varphi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω",
    "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Xi" to "Ξ", "Pi" to "Π", "Sigma" to "Σ", "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω",
    "cdot" to "·", "times" to "×", "div" to "÷", "pm" to "±", "mp" to "∓", "ast" to "∗", "circ" to "∘", "bullet" to "•",
    "le" to "≤", "leq" to "≤", "ge" to "≥", "geq" to "≥", "ne" to "≠", "neq" to "≠", "approx" to "≈", "sim" to "∼", "equiv" to "≡", "propto" to "∝",
    "ll" to "≪", "gg" to "≫", "in" to "∈", "notin" to "∉", "subset" to "⊂", "subseteq" to "⊆", "supset" to "⊃", "cup" to "∪", "cap" to "∩",
    "emptyset" to "∅", "infty" to "∞", "partial" to "∂", "nabla" to "∇", "forall" to "∀", "exists" to "∃", "neg" to "¬", "land" to "∧", "lor" to "∨",
    "to" to "→", "rightarrow" to "→", "leftarrow" to "←", "Rightarrow" to "⇒", "Leftarrow" to "⇐", "leftrightarrow" to "↔", "Leftrightarrow" to "⇔",
    "mapsto" to "↦", "uparrow" to "↑", "downarrow" to "↓", "rightleftharpoons" to "⇌", "longrightarrow" to "⟶",
    "sum" to "∑", "prod" to "∏", "int" to "∫", "oint" to "∮", "iint" to "∬", "lim" to "lim\u2009", "log" to "log\u2009", "ln" to "ln\u2009", "exp" to "exp\u2009",
    "sin" to "sin\u2009", "cos" to "cos\u2009", "tan" to "tan\u2009", "min" to "min\u2009", "max" to "max\u2009", "deg" to "°", "degree" to "°", "angle" to "∠",
    "ldots" to "…", "cdots" to "⋯", "dots" to "…", "prime" to "′", "hbar" to "ℏ", "ell" to "ℓ", "Re" to "ℜ", "Im" to "ℑ", "perp" to "⊥", "parallel" to "∥",
    "langle" to "⟨", "rangle" to "⟩", "lfloor" to "⌊", "rfloor" to "⌋", "lceil" to "⌈", "rceil" to "⌉", "{" to "{", "}" to "}", "%" to "%", "$" to "$", "&" to "&",
    "," to "\u2009", ";" to "\u2005", ":" to "\u2005", "!" to "", " " to " ", "quad" to "\u2003", "qquad" to "\u2003\u2003",
    "left" to "", "right" to "", "big" to "", "Big" to "", "displaystyle" to "",
  )
  private val spaced = setOf("cdot", "times", "div", "pm", "mp", "le", "leq", "ge", "geq", "ne", "neq", "approx", "sim", "equiv", "propto",
    "in", "notin", "subset", "subseteq", "to", "rightarrow", "leftarrow", "Rightarrow", "Leftarrow", "leftrightarrow", "Leftrightarrow",
    "mapsto", "rightleftharpoons", "longrightarrow", "cup", "cap")
  private val superscripts = "0123456789+-−ni".zip("⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁻ⁿⁱ").toMap()
  private val subscripts = "0123456789+-−".zip("₀₁₂₃₄₅₆₇₈₉₊₋₋").toMap()

  fun parse(tex: String): MathNode = Parser(tex).row(null)

  /** One-line text for previews: x² stays x², fractions become a/b. */
  fun plain(tex: String): String = linear(parse(tex))

  /** The formula in words of the app's language, for voices and TalkBack. */
  fun spoken(tex: String): String = say(parse(tex)).replace(Regex("\\s{2,}"), " ").trim()

  private fun say(n: MathNode): String = when (n) {
    is MathNode.Text -> n.s
    is MathNode.Row -> n.items.joinToString(" ") { say(it) }
    is MathNode.Frac -> L("mathOver", "a" to say(n.top), "b" to say(n.bottom))
    is MathNode.Sqrt -> if (n.index == null) L("mathRoot", "a" to say(n.x)) else L("mathRootN", "n" to say(n.index), "a" to say(n.x))
    is MathNode.Scripts -> say(n.base) + (n.sub?.let { " " + L("mathSub", "a" to say(it)) } ?: "") +
      (n.sup?.let { " " + if (it == MathNode.Text("2")) L("mathSquared") else L("mathPower", "a" to say(it)) } ?: "")
  }

  private fun linear(n: MathNode): String = when (n) {
    is MathNode.Text -> n.s.replace('\u2009', ' ')
    is MathNode.Row -> n.items.joinToString("") { linear(it) }
    is MathNode.Frac -> "${wrap(linear(n.top))}/${wrap(linear(n.bottom))}"
    is MathNode.Sqrt -> "√${wrap(linear(n.x))}"
    is MathNode.Scripts -> linear(n.base) + (n.sub?.let { script(linear(it), subscripts, "_") } ?: "") + (n.sup?.let { script(linear(it), superscripts, "^") } ?: "")
  }

  private fun wrap(s: String) = if (s.length <= 1 || s.none { it in " +−-" }) s else "($s)"
  private fun script(s: String, map: Map<Char, Char>, mark: String): String {
    val t = s.trim()
    return if (t.all { it in map }) t.map { map.getValue(it) }.joinToString("") else mark + if (t.length == 1) t else "($t)"
  }

  private class Parser(val c: String) {
    var i = 0

    fun row(close: Char?): MathNode {
      val items = ArrayList<MathNode>()
      while (i < c.length) {
        val ch = c[i]
        if (close != null && ch == close) { i++; break }
        if (ch == '^' || ch == '_') {
          i++
          val arg = atom()
          val base = items.removeLastOrNull2() ?: MathNode.Text("")
          val s = base as? MathNode.Scripts ?: MathNode.Scripts(base, null, null)
          items += if (ch == '^') s.copy(sup = arg) else s.copy(sub = arg)
          continue
        }
        items += atom()
      }
      return if (items.size == 1) items[0] else MathNode.Row(items)
    }

    private fun <T> ArrayList<T>.removeLastOrNull2(): T? = if (isEmpty()) null else removeAt(size - 1)

    fun atom(): MathNode {
      if (i >= c.length) return MathNode.Text("")
      val ch = c[i]
      if (ch == '{') { i++; return row('}') }
      if (ch == '\\') {
        i++
        var name = ""
        if (i < c.length && !c[i].isLetter()) { name = c[i].toString(); i++ } else while (i < c.length && c[i].isLetter()) { name += c[i]; i++ }
        when (name) {
          "frac", "dfrac", "tfrac" -> { val a = atom(); return MathNode.Frac(a, atom()) }
          "sqrt" -> {
            var index: MathNode? = null
            if (i < c.length && c[i] == '[') { i++; index = row(']') }
            return MathNode.Sqrt(atom(), index)
          }
          "text", "mathrm", "textrm", "mathbf", "textbf", "mathit", "operatorname" -> {
            if (i < c.length && c[i] == '{') {
              val end = c.indexOf('}', i).let { if (it < 0) c.length else it }
              val s = c.substring(i + 1, end)
              i = end + 1
              return MathNode.Text(s)
            }
            return atom()
          }
        }
        val symbol = symbols[name] ?: name
        return MathNode.Text(if (name in spaced) "\u2009$symbol\u2009" else symbol)
      }
      i++
      if (ch == ' ') return MathNode.Text("")
      if (ch in "+-=<>") return MathNode.Text("\u2009${if (ch == '-') '−' else ch}\u2009")
      if (ch.isHighSurrogate() && i < c.length) return MathNode.Text("$ch${c[i++]}")
      return MathNode.Text(ch.toString())
    }
  }
}

/** Tap-to-highlight: words by number. */
object Highlighter {
  private val token = Regex("\\S+|\\s+")

  /** Every word and space run; words carry their number, spaces -1. */
  fun tokens(text: String): List<Pair<Int, String>> {
    var id = 0
    return token.findAll(text).map { if (it.value[0].isWhitespace()) -1 to it.value else id++ to it.value }.toList()
  }

  fun isMarked(word: String) = CardText.highlight.matches(word)

  /** The text with word number [word] highlighted or un-highlighted. */
  fun toggle(text: String, word: Int): String = tokens(text).joinToString("") { (id, s) ->
    when {
      id != word || s.startsWith("![") -> s
      isMarked(s) -> s.substring(2, s.length - 2)
      s.first() == '=' || s.last() == '=' -> s
      else -> "==$s=="
    }
  }
}

/** One side of a card in the editor: text and images apart, marks kept while typing. */
data class EditableSide(val marked: String, val images: List<String>, val leadingImages: Set<String>) {
  /** The text without marks, as the text field shows it. */
  val text: String get() = marked.replace(CardText.highlight) { it.groupValues[1] }

  /** Back to stored card text, one image per line. */
  val raw: String get() = (images.filter { it in leadingImages } + marked.trim() + images.filter { it !in leadingImages })
    .filter { it.isNotEmpty() }.joinToString("\n")

  /** Typing keeps the marks on the text that didn't change. */
  fun typed(new: String) = copy(marked = remark(marked, new))
  fun adding(image: String) = copy(images = images + image)
  fun removing(image: String) = copy(images = images - image, leadingImages = leadingImages - image)

  companion object {
    fun of(raw: String): EditableSide {
      val images = ArrayList<String>()
      val leading = HashSet<String>()
      val body = StringBuilder()
      var at = 0
      for (m in CardText.anyToken.findAll(raw)) {
        body.append(raw, at, m.range.first)
        images += m.value
        if (body.isBlank()) leading += m.value
        at = m.range.last + 1
      }
      body.append(raw, at, raw.length)
      return EditableSide(body.toString().trim(), images, leading)
    }

    private fun characters(marked: String): List<Pair<Char, Boolean>> {
      val out = ArrayList<Pair<Char, Boolean>>()
      var at = 0
      for (m in CardText.highlight.findAll(marked)) {
        for (c in marked.substring(at, m.range.first)) out += c to false
        for (c in m.groupValues[1]) out += c to true
        at = m.range.last + 1
      }
      for (c in marked.substring(at)) out += c to false
      return out
    }

    /** Unchanged text at both ends keeps its marks; text typed inside a highlight joins it. */
    fun remark(marked: String, new: String): String {
      val old = characters(marked)
      var prefix = 0
      while (prefix < old.size && prefix < new.length && old[prefix].first == new[prefix]) prefix++
      var suffix = 0
      while (suffix < old.size - prefix && suffix < new.length - prefix && old[old.size - 1 - suffix].first == new[new.length - 1 - suffix]) suffix++
      val marks = BooleanArray(new.length)
      for (i in 0 until prefix) marks[i] = old[i].second
      for (i in 0 until suffix) marks[new.length - 1 - i] = old[old.size - 1 - i].second
      if (prefix > 0 && suffix > 0 && old[prefix - 1].second && old[old.size - suffix].second) for (i in prefix until new.length - suffix) marks[i] = true
      return build(new, marks)
    }

    private fun build(s: String, marks: BooleanArray): String {
      val out = StringBuilder()
      var i = 0
      while (i < s.length) {
        if (!marks[i]) { out.append(s[i++]); continue }
        var j = i
        while (j < s.length && marks[j]) j++
        var lo = i
        var hi = j
        while (lo < hi && (s[lo].isWhitespace() || s[lo] == '=')) lo++
        while (hi > lo && (s[hi - 1].isWhitespace() || s[hi - 1] == '=')) hi--
        out.append(s, i, lo)
        if (lo < hi) out.append("==").append(s, lo, hi).append("==")
        out.append(s, hi, j)
        i = j
      }
      return out.toString()
    }
  }
}
