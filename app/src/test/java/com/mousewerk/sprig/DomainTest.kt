package com.mousewerk.sprig

import com.mousewerk.sprig.data.SprigJson
import com.mousewerk.sprig.domain.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random

class SrsTest {
  private val now = Instant.ofEpochSecond(1_800_000_000)

  @Test fun newCardFirstSteps() {
    val again = Srs.next(0, null, now, plan = StudyPlan.CLASSIC); assertEquals(1.0, again.interval, 0.0); assertEquals(0, again.repetition); assertEquals(1.7, again.easeFactor, 1e-9)
    val hard = Srs.next(3, null, now, plan = StudyPlan.CLASSIC); assertEquals(1.0, hard.interval, 0.0); assertEquals(1, hard.repetition); assertEquals(2.36, hard.easeFactor, 1e-9)
    val good = Srs.next(5, null, now, plan = StudyPlan.CLASSIC); assertEquals(1.0, good.interval, 0.0); assertEquals(2.6, good.easeFactor, 1e-9)
  }

  @Test fun laterReviews() {
    val s1 = SrsState(1.0, 1, 2.6, now)
    assertEquals(6.0, Srs.sm2(5, s1, now).interval, 0.0); assertEquals(3.0, Srs.sm2(3, s1, now).interval, 0.0)
    val s2 = SrsState(6.0, 2, 2.5, now)
    assertEquals(15.0, Srs.sm2(5, s2, now).interval, 0.0); assertEquals(7.0, Srs.sm2(3, s2, now).interval, 0.0)
    assertEquals(1.3, Srs.sm2(0, SrsState(1.0, 0, 1.4, now), now).easeFactor, 0.0)
  }

  @Test fun earlyPassLeavesScheduleAlone() {
    val s = SrsState(6.0, 2, 2.5, now.plusLocalDays(5))
    assertEquals(s, Srs.next(5, s, now, plan = StudyPlan.CLASSIC)); assertEquals(0, Srs.next(0, s, now, plan = StudyPlan.CLASSIC).repetition)
  }

  @Test fun dueByLocalDay() {
    val start = LocalDate.of(2026, 12, 23).atStartOfDay(ZoneId.systemDefault()).toInstant()
    assertTrue(Srs.isDue(SrsState(1.0, 1, 2.5, start.plusSeconds(3600)), start)); assertTrue(Srs.isDue(null))
  }

  @Test fun examPullsLongIntervalsForward() {
    val at = LocalDateTime.of(2026, 12, 1, 18, 0).atZone(ZoneId.systemDefault()).toInstant()
    val prev = SrsState(40.0, 5, 2.5, at)
    val days = (0 until 20).map { seed -> val s = Srs.next(4, prev, at, "2026-12-21", seed, plan = StudyPlan.CLASSIC); assertTrue(s.interval > 40); Srs.daysAway(s, at) }
    assertTrue(days.toString(), days.all { it in 15..19 }); assertTrue(days.toSet().size > 1)
    val plain = Srs.next(4, prev, at, plan = StudyPlan.CLASSIC)
    assertEquals(plain, Srs.next(4, prev, at, "2026-11-01", plan = StudyPlan.CLASSIC)); assertEquals(plain, Srs.next(4, prev, at, "2028-11-01", plan = StudyPlan.CLASSIC))
    assertEquals(Srs.next(1, prev, at, plan = StudyPlan.CLASSIC), Srs.next(1, prev, at, "2026-12-21", plan = StudyPlan.CLASSIC))
  }
}

class ProgressTest {
  private fun day(n: Long) = Instant.ofEpochSecond(1_800_000_000).plusLocalDays(n)
  private fun UserStats.study(n: Long) = StatsEngine.apply(this, 1, 1, 5, now = day(n))

  @Test fun levels() {
    assertEquals(listOf(0, 100, 4500), listOf(1, 2, 10).map(Levels::xpToReach))
    assertEquals(listOf(1, 2, 10), listOf(99, 100, 4500).map(Levels::level))
    assertEquals("rankScholar", Levels.info(5240).rankKey); assertEquals(260, Levels.info(5240).xpToNext)
    assertEquals(listOf(12, 8, 5), listOf(5, 3, 0).map(Levels::xpForGrade))
  }

  @Test fun streakGrowsAndBreaks() {
    var s = UserStats().study(0).first
    assertEquals(1, s.currentStreak); assertEquals(12, s.totalXp); assertEquals(1, s.reviews(day(0)))
    s = s.study(1).first; assertEquals(2, s.currentStreak)
    s = s.study(4).first; assertEquals(1, s.currentStreak); assertEquals(2, s.longestStreak)
  }

  @Test fun freezeEarnedAndUsed() {
    var s = UserStats()
    var earned = false
    for (d in 0L..6) { val r = s.study(d); s = r.first; earned = r.second.freezeEarned }
    assertTrue(earned); assertEquals(1, s.streakFreezes); assertEquals(7, s.liveStreak(day(8)))
    val r = s.study(8)
    assertTrue(r.second.freezeUsed); assertEquals(8, r.first.currentStreak); assertEquals(0, r.first.streakFreezes); assertEquals(1, r.first.freezesUsed); assertEquals(0, r.first.liveStreak(day(10)))
  }

  @Test fun clockRewindDoesNotInflateStreak() {
    var s = UserStats().study(0).first.study(1).first
    repeat(5) { s = s.study(0).first; assertEquals(2, s.currentStreak); assertEquals(DayKey.of(day(1)), s.lastStudyDate); s = s.study(1).first; assertEquals(2, s.currentStreak) }
    assertEquals(3, s.study(2).first.currentStreak)
  }

  @Test fun achievementsAndUndo() {
    val (s, r) = StatsEngine.apply(UserStats(), 1, 30, 5, now = day(0))
    assertEquals(listOf("first_steps"), r.newAchievements)
    val back = StatsEngine.revert(s, 30, r.xpGained, DayKey.of(day(0)))
    assertTrue(back.totalXp == 0 && back.totalCardsReviewed == 0 && back.dailyReviews.isEmpty() && back.currentStreak == 1)
    assertEquals(150, Achievement.all.size); assertEquals(150, Achievement.all.map { it.id }.toSet().size)
    for (a in Achievement.all) assertTrue(a.id, Strings.has(a.titleKey) && Strings.has(a.descriptionKey))
  }

  @Test fun oldStatsStillDecode() {
    val s = SprigJson.standard.decodeFromString(UserStats.serializer(), """{"totalCardsReviewed":5,"totalStudyTime":60,"lastStudyDate":"","currentStreak":1,"new":1}""")
    assertEquals(5, s.totalCardsReviewed); assertEquals(0, s.perfectSessions)
  }

  @Test fun weekRecap() {
    val today = LocalDate.of(2026, 12, 23)
    val r = WeekRecap.compute((0L until 14).associate { DayKey.of(today.minusDays(it)) to if (it < 7) 10 else 5 }, today)
    assertEquals(70, r.thisWeek); assertEquals(35, r.lastWeek); assertEquals(100, r.deltaPercent); assertEquals(7, r.activeDays); assertEquals(today, r.bestDay)
  }
}

class AnswerTest {
  private fun check(expected: Fuzzy.Verdict, typed: String, answer: String) = assertEquals("$typed / $answer", expected, Fuzzy.check(typed, answer))

  @Test fun words() {
    check(Fuzzy.Verdict.EXACT, "Femur", "femur"); check(Fuzzy.Verdict.CLOSE, "femr", "femur"); check(Fuzzy.Verdict.EXACT, "fur", "für")
    check(Fuzzy.Verdict.EXACT, "Gewohnheit", "die Gewohnheit"); check(Fuzzy.Verdict.EXACT, "calm", "composed, calm"); check(Fuzzy.Verdict.WRONG, "cat", "car"); check(Fuzzy.Verdict.WRONG, "", "x")
  }

  @Test fun numbersMustBeRight() {
    check(Fuzzy.Verdict.WRONG, "1914", "1918"); check(Fuzzy.Verdict.WRONG, "5", "1,5"); check(Fuzzy.Verdict.EXACT, "1.5", "1,5"); check(Fuzzy.Verdict.WRONG, "2", "1/2")
    check(Fuzzy.Verdict.EXACT, "1/2", "1/2"); check(Fuzzy.Verdict.WRONG, "5", "-5"); check(Fuzzy.Verdict.EXACT, "−500", "-500"); check(Fuzzy.Verdict.WRONG, "500", "-500")
    check(Fuzzy.Verdict.CLOSE, "Schlacht 1066 bei Hasting", "Schlacht 1066 bei Hastings")
  }

  @Test fun aFormulaCountsAsShownAndAsWritten() {
    fun card(expected: Fuzzy.Verdict, typed: String, answer: String) = assertEquals("$typed / $answer", expected, Fuzzy.checkCard(typed, answer))
    card(Fuzzy.Verdict.EXACT, "x²", "\$x^2\$"); card(Fuzzy.Verdict.EXACT, "x^2", "\$x^2\$"); card(Fuzzy.Verdict.WRONG, "x³", "\$x^2\$")
    card(Fuzzy.Verdict.EXACT, "1/2", "\$\\frac{1}{2}\$"); card(Fuzzy.Verdict.WRONG, "a² + b² = c³", "\$a^2 + b^2 = c^2\$"); card(Fuzzy.Verdict.EXACT, "a² + b² = c²", "\$a^2 + b^2 = c^2\$")
    card(Fuzzy.Verdict.CLOSE, "femr", "==Femur=="); card(Fuzzy.Verdict.EXACT, "–5", "-5")
  }

  @Test fun signsCount() {
    check(Fuzzy.Verdict.EXACT, "+", "+"); check(Fuzzy.Verdict.WRONG, "-", "+"); check(Fuzzy.Verdict.WRONG, "C", "C++"); check(Fuzzy.Verdict.EXACT, "c++", "C++"); check(Fuzzy.Verdict.EXACT, "rot", "rot, grün")
  }
}

class CardTextTest {
  private fun cards(vararg p: Pair<String, String>) = p.map { CardPair(it.first, it.second) }

  @Test fun importFormats() {
    assertEquals(cards("a, b" to "c", "d" to "e"), CardImport.parse("Question,Answer\n\"a, b\",c\nd,e"))
    assertEquals(cards("hund" to "dog", "katze" to "cat"), CardImport.parse("hund\tdog\nkatze\tcat"))
    assertEquals(CardPair("two", "zwei"), CardImport.parse("one -> eins\ntwo -> zwei").last())
    assertEquals(2, CardImport.parse("q1\na1\nq2\na2\nodd").size)
    assertEquals(CardPair("x\ny", "z"), CardImport.parse("#separator:semicolon\n#html:true\nx<br>y;z").first())
    assertTrue(CardImport.parse("   ").isEmpty())
  }

  @Test fun quotedSemicolonAndTabFiles() {
    assertEquals(cards("a; b" to "c", "d" to "sagt \"ja\""), CardImport.parse("\"a; b\";\"c\"\n\"d\";\"sagt \"\"ja\"\"\""))
    assertEquals(CardPair("eins", "zwei\nZeilen"), CardImport.parse("\"eins\"\t\"zwei\nZeilen\"\nx\ty").first())
    assertEquals(CardPair("5\" Rohr", "kurz"), CardImport.parse("5\" Rohr\tkurz\n6\" Rohr\tlang").first())
    assertEquals("\"a\"", CardImport.parse("\"a\";\"b\"\n\"c\";\"d\"", legacy = true).first().question)
  }

  @Test fun display() {
    assertEquals("a b c", CardText.display("a ==b== c\n![img](cardimg/1.png)"))
    assertEquals("x y", CardText.stripImages("x ![img](cardimg/1.png)  y"))
    val op = "Difference between == and ===?"
    assertEquals(op, CardText.display(op)); assertEquals(op, InlineText.parse(op).text)
    val price = "It costs \$5 or \$10"
    assertEquals(price, CardText.display(price)); assertEquals("x²", CardText.display("\$x^2\$")); assertEquals("Area: x² units", CardText.display("Area: \$x^2\$ units"))
    assertEquals("2*3*4 __init__", CardText.display("2\\*3\\*4 \\_\\_init\\_\\_")); assertEquals("2*3*4 __init__", InlineText.parse("2\\*3\\*4 \\_\\_init\\_\\_").text)
    assertEquals(listOf(InlineText.Style.BOLD, InlineText.Style.MARK), InlineText.parse("**fett** und ==so==").spans.map { it.style })
  }

  @Test fun highlightRoundTrip() {
    val marked = Highlighter.toggle("the cat and the dog", 3)
    assertEquals("the cat and ==the== dog", marked); assertEquals("the cat and the dog", Highlighter.toggle(marked, 3))
    assertEquals("a == b", Highlighter.toggle("a == b", 1))
    assertEquals("the cat and ==the== dogs", EditableSide.of(marked).typed("the cat and the dogs").raw)
    assertEquals("==Paris==, France!", EditableSide.of("==Paris==, France").typed("Paris, France!").raw)
    assertEquals("a ==big fat cat== b", EditableSide.of("a ==big cat== b").typed("a big fat cat b").raw)
  }

  @Test fun imagesKeepTheirPlace() {
    val raw = "![img](cardimg/a.png)\nWhat is this?"
    assertEquals(raw, EditableSide.of(raw).raw); assertEquals("![img](cardimg/a.png)\nWhat's this?", EditableSide.of(raw).typed("What's this?").raw)
    assertEquals("Label it\n![img](cardimg/b.png)", EditableSide.of("Label it\n![img](cardimg/b.png)").raw)
  }

  @Test fun languages() {
    assertEquals("de", LanguageGuess.of(listOf("Was ist die Hauptstadt von Frankreich?"))); assertEquals("en", LanguageGuess.of(listOf("What is the capital of France?")))
    assertEquals("es", LanguageGuess.of(listOf("¿Dónde está la casa?"))); assertEquals("ru", LanguageGuess.of(listOf("Привет"))); assertNull(LanguageGuess.of(listOf("42")))
  }
}

class ModesTest {
  private val words = listOf("rot", "blau", "gelbgrün", "violett", "schwarz", "weiß", "grau", "rosa")
  private fun cards(n: Int) = (0 until n).map { CardSource(it, "Frage $it", "Antwort ${words[it % 8]} $it") }

  @Test fun examBuildsEveryKindAndMarksIt() {
    val questions = PracticeExam.build(cards(12), 12, PracticeExam.Kind.entries.toSet(), Random(4))
    assertEquals(12, questions.size); assertEquals(12, questions.map { it.card.index }.toSet().size); assertEquals(3, questions.map { it.task::class }.toSet().size)
    for (q in questions) {
      assertFalse(PracticeExam.isRight(q, null))
      when (val t = q.task) {
        is PracticeExam.Task.Choice -> {
          assertEquals(4, t.options.map { it.text }.toSet().size)
          for (o in t.options) assertEquals(o.text == q.correct, PracticeExam.isRight(q, PracticeExam.Response.Picked(o)))
        }
        is PracticeExam.Task.Statement -> { assertTrue(PracticeExam.isRight(q, PracticeExam.Response.Verdict(t.shown == q.correct))); assertFalse(PracticeExam.isRight(q, PracticeExam.Response.Verdict(t.shown != q.correct))) }
        PracticeExam.Task.Typed -> { assertTrue(PracticeExam.isRight(q, PracticeExam.Response.Text(q.correct.uppercase()))); assertFalse(PracticeExam.isRight(q, PracticeExam.Response.Text("falsch"))) }
      }
    }
    assertTrue(PracticeExam.possibleKinds(emptyList()).isEmpty()); assertEquals(setOf(PracticeExam.Kind.TYPED), PracticeExam.possibleKinds(cards(1)))
    assertEquals(setOf(PracticeExam.Kind.STATEMENT, PracticeExam.Kind.TYPED), PracticeExam.possibleKinds(cards(3)))
  }

  @Test fun matchPairsAreComplete() {
    val tiles = MatchGame.tiles(cards(20), 6, Random(1))
    assertEquals(12, tiles.size); assertTrue(tiles.groupBy { it.card }.values.all { it.size == 2 && it[0].isQuestion != it[1].isQuestion })
    assertTrue(MatchGame.tiles(cards(2), 6).isEmpty())
  }

  @Test fun gaps() {
    val g = GapText.of("Q", "Das ==Mitochondrium== ist das Kraftwerk")!!
    assertFalse(g.inQuestion); assertEquals(1, g.gapCount); assertEquals(GapText.Piece.Gap("Mitochondrium"), g.pieces[1])
    val a = GapText.of("Wer?", "Die Zelle ist die kleinste Einheit des Lebens.")!!
    assertEquals(1, a.gapCount); assertTrue(GapText.Piece.Gap("kleinste") in a.pieces)
    assertNull(GapText.of("dog", "Hund")); assertNull(GapText.of("a", "Es gilt immer \$a^2 + b^2\$ oder nicht"))
  }

  @Test fun gapsLeaveTheTextAsItIs() {
    fun text(g: GapText) = buildString { var joined = true; for (p in g.pieces) when (p) { GapText.Piece.Joint -> joined = true; GapText.Piece.LineBreak -> { append('\n'); joined = true }
      is GapText.Piece.Word -> { if (!joined) append(' '); append(p.text); joined = false }; is GapText.Piece.Gap -> { if (!joined) append(' '); append("[${p.text}]"); joined = false } } }
    assertEquals("C# und my_var sind 3 * 4 [Programmiersprachen]", text(GapText.of("Q", "C# und my_var sind 3 * 4 Programmiersprachen")!!))
    assertEquals("Es ist ein ([Mitochondrium]).", text(GapText.of("Q", "Es ist ein (Mitochondrium).")!!))
    assertEquals("Das Herz[klappen]system, ([Aorta]).", text(GapText.of("Q", "Das Herz==klappen==system, (==Aorta==).")!!))
    assertEquals("fett kursiv code snake_case_name [Zwischenüberschriften]", text(GapText.of("Q", "# **fett** _kursiv_ `code` snake_case_name Zwischenüberschriften")!!))
  }

  @Test fun pointsOfAListStayTogether() {
    val groups = CardBlock.groups(CardBlock.parse("Newton\n1. Trägheit\n2. \$F = ma\$\n3. Actio\n\nDazu:\n- a\n- b"))
    assertEquals(listOf(1, 3, 1, 2), groups.map { it.size }); assertEquals(1, CardBlock.groups(CardBlock.parse("Text")).size)
  }

  @Test fun forecast() {
    val now = Instant.now()
    val f = MemoryForecast.make((0L until 10).map { MemoryForecast.Schedule(now.plus(Duration.ofDays(it)), 10.0) }, 30, now)!!
    assertEquals(31, f.points.size); assertTrue(f.points.last().reviewing > f.points.last().resting + 0.1); assertTrue(f.today in 0.9..1.0)
    assertTrue(f.points.zipWithNext().all { it.first.resting >= it.second.resting }); assertNull(MemoryForecast.make(emptyList(), 30))
    assertEquals(0.9, MemoryForecast.recall(12.0, 12.0), 0.001); assertEquals(1.0, MemoryForecast.recall(0.0, 5.0), 0.0)
  }

  /** Follows every card day by day with the real scheduler and compares. */
  @Test fun forecastCountsTheReviewsPlannedBeforeAnExam() {
    val now = DayKey.dueCutoff(Instant.ofEpochSecond(1_800_000_000)).plus(Duration.ofHours(12))
    fun day(n: Int) = now.plusLocalDays(n.toLong())
    for (left in listOf(6, 14, 40)) {
      val exam = DayKey.of(day(left))
      val states = List(20) { Srs.next(5, SrsState(30.0, 4, 2.2, now), now, exam, it, plan = StudyPlan.CLASSIC) }
      assertTrue(states.all { it.interval == 66.0 && it.nextReview < day(left) })
      val f = MemoryForecast.make(states.mapIndexed { i, s -> MemoryForecast.Schedule(s.nextReview, s.interval, i) }, left, now, untilExam = true)!!
      val known = states.mapIndexed { i, start ->
        var state = start; var last = 0
        for (d in 1 until left) if (Srs.isDue(state, day(d))) { state = Srs.next(5, state, day(d), exam, i, plan = StudyPlan.CLASSIC); last = d }
        MemoryForecast.recall((left - last).toDouble(), state.interval)
      }.average()
      assertEquals(known, f.points.last().reviewing, 0.005); assertTrue(f.today > 0.94)
    }
  }

  @Test fun focusWiltsOnlyWhenLeavingCosts() {
    val end = Instant.ofEpochSecond(10_000)
    fun at(left: Long?, now: Long) = FocusRule.outcome(left?.let(end::plusSeconds), end, end.plusSeconds(now))
    assertEquals(FocusRule.Outcome.RUNNING, at(null, -1)); assertEquals(FocusRule.Outcome.DONE, at(null, 0)); assertEquals(FocusRule.Outcome.RUNNING, at(-100, -95))
    assertEquals(FocusRule.Outcome.WILTED, at(-100, -80)); assertEquals(FocusRule.Outcome.WILTED, at(-100, 500)); assertEquals(FocusRule.Outcome.DONE, at(-6, 500))
  }

  @Test fun swipeDecisions() {
    val l = SwipeDecision.limits(400f, 800f, 360f, 1f)
    assertEquals(Grade.GOOD, SwipeDecision.grade(l.x + 1, 0f, l)); assertEquals(Grade.AGAIN, SwipeDecision.grade(-l.x - 1, 0f, l)); assertEquals(Grade.HARD, SwipeDecision.grade(10f, -l.y - 1, l)); assertNull(SwipeDecision.grade(20f, 10f, l))
    assertEquals(Grade.GOOD, SwipeDecision.grade(l.x * 0.5f, 0f, 900f, 0f, l, 1f)); assertNull(SwipeDecision.grade(l.x * 0.5f, 0f, -900f, 0f, l, 1f)); assertEquals(Grade.HARD, SwipeDecision.grade(0f, -l.y * 0.5f, 0f, -900f, l, 1f))
  }

  @Test fun missedCardsReturn() {
    val q = SwipeQueue((0..9).map { it to false })
    assertEquals(5, q.requeue(0)); assertEquals(0, q.items[5].card); assertEquals(1, q.items[5].misses)
    assertEquals(10, q.requeue(5)); assertNull(q.requeue(10)); assertEquals(12, q.items.size)
  }
}

class GroveTest {
  @Test fun stages() {
    assertEquals(listOf("SEED", "SPROUT", "SAPLING", "YOUNG_TREE", "FLOURISHING", "BLOSSOMING"), listOf(0.0 to 0, 0.1 to 3, 0.25 to 3, 0.6 to 3, 0.9 to 3, 1.0 to 3).map { Grove.stage(it.first, it.second).name })
    assertNull(Grove.nextStage(Grove.Stage.BLOSSOMING)); assertEquals(0.6, Grove.nextStage(Grove.Stage.SAPLING)!!.second, 0.0)
    for (s in Grove.Stage.entries.drop(1)) assertEquals(s, Grove.stage(Grove.threshold(s), 1))
    assertEquals(0.5, Grove.stageProgress(0.425, Grove.Stage.SAPLING), 0.001); assertEquals(1.0, Grove.stageProgress(2.0, Grove.Stage.SPROUT), 0.0)
  }

  @Test fun dew() {
    val now = Instant.ofEpochSecond(1_800_000_000)
    assertEquals(30, Grove.pendingDew(10.0, now.minusSeconds(3 * 3600), now)); assertEquals(120, Grove.pendingDew(10.0, now.minusSeconds(48 * 3600), now))
    assertEquals(listOf(1.0, 1.25, 1.5), listOf(6, 7, 30).map(Grove::streakMultiplier))
    for (i in 0 until 200) assertFalse(Grove.species("deck-$i").isRare)
  }

  @Test fun gardenFollowsHourAndSeason() {
    assertEquals(Grove.Season.WINTER, GardenMoment.of(12, 12.0).season)
    assertEquals(listOf("DAY", "DAWN", "DUSK", "NIGHT"), listOf(13.0, 5.5, 21.0, 23.5).map { GardenMoment.of(7, it).phase.name })
    assertEquals(Grove.DayPhase.NIGHT, GardenMoment.of(12, 18.0).phase)
    for (m in 1..12) for (h in 0 until 48) assertTrue(GardenMoment.of(m, h / 2.0).arc in 0.0..1.0)
  }
}

/** The cases of the iOS app, word for word. */
class NoteCardsTest {
  private fun cards(s: String) = NoteCards.find(s).map { it.question + " | " + it.answer.replace("\n", "/") }

  @Test fun definitionsInAllTheirForms() {
    assertEquals(listOf("Mitose | Teilung des Zellkerns", "Meiose | Reifeteilung: zwei Schritte", "ATP | Energieträger", "la casa | das Haus", "Osmose | Diffusion durch eine Membran", "Zelle | kleinste Einheit", "H2O | Wasser"), cards("Mitose: Teilung des Zellkerns\n- Meiose – Reifeteilung: zwei Schritte\n* ATP = Energieträger\n1. la casa -> das Haus\n**Osmose** Diffusion durch eine Membran\n**Zelle:** kleinste Einheit\nH2O\tWasser"))
  }

  @Test fun questionsWithTheirAnswers() {
    assertEquals(listOf("Wer schrieb Faust? | Goethe,/in zwei Teilen", "What is a cell? | The smallest unit/of life", "Hauptstadt? | Paris"), cards("Wer schrieb Faust?\nGoethe,\nin zwei Teilen\n\nQ: What is a cell?\nA: The smallest unit\nof life\nFrage: Hauptstadt?\nAntwort: Paris\nOhne Antwort?\n\nText danach"))
  }

  @Test fun listsAndMarks() {
    assertEquals(listOf("Organellen | • Zellkern/• Mitochondrium", "Phasen | • Prophase/• Metaphase", "Das […] pumpt […]. | Herz, Blut", "dog | Hund", "cat | Katze"), cards("# Organellen\n- Zellkern\n- Mitochondrium\n\nPhasen:\n1. Prophase\n2. Metaphase\nDas ==Herz== pumpt ==Blut==.\n## Vokabeln\n- dog: Hund\n- cat: Katze"))
  }

  @Test fun proseAndLinksGiveNothing() {
    assertEquals(emptyList<String>(), cards("Das ist ein ganz normaler Satz über Zellen.\nhttps://example.com/a\nUm 12:30 geht es weiter\nWir haben heute sehr viel gelernt und auch gelacht - dann kam der Bus.\n---"))
    assertEquals(listOf("x | y"), cards("x: y\r\nx: y"))
    // Copied text separates with narrow spaces
    assertEquals(listOf("x | y"), cards("x\u00A0–\u00A0y"))
  }

  @Test fun newsOnlyAfterAnUpdateAndOnce() {
    assertTrue(News.due(true, 0)); assertFalse(News.due(true, News.EDITION)); assertFalse(News.due(false, 0))
  }
}

class ReleasesTest {
  private val sum = "c2c22cee2f73a6d4104e6cd6293f909221d98ac78ddd9ea248db63186180189c"
  private fun answer(tag: String = "v3.2.0", url: String = "https://github.com/MouseWerk/Sprig/releases/download/v3.2.0/Sprig-v3.2.0.apk", digest: String? = "\"sha256:$sum\"", extra: String = "") =
    """{"tag_name":"$tag","body":"## New\r\n\r\n- **Fast** swipes\n- See [the page](https://example.com)","draft":false,"prerelease":false,$extra"unknown":1,"assets":[{"name":"notes.txt","size":3,"browser_download_url":"x"},{"name":"Sprig-v3.2.0.apk","size":25769634,"digest":$digest,"browser_download_url":"$url"}]}"""

  @Test fun readsARelease() {
    val r = com.mousewerk.sprig.domain.Releases.read(answer())!!
    assertEquals("3.2.0", r.version); assertEquals(25769634L, r.size); assertEquals(sum, r.sha256); assertEquals("Sprig-v3.2.0.apk", r.file)
    assertEquals("New\n\n• Fast swipes\n• See the page", r.notes)
  }

  @Test fun refusesWhatItCannotCheck() {
    fun read(s: String) = com.mousewerk.sprig.domain.Releases.read(s)
    assertNull(read(answer(digest = null))); assertNull(read(answer(digest = "\"md5:1\""))); assertNull(read(answer(url = "https://example.com/Sprig.apk")))
    assertNull(read(answer(tag = "nightly"))); assertNull(read(answer(tag = "v../../x"))); assertNull(read("""{"tag_name":"v9.0.0","assets":[]}"""))
    assertNull(read(answer().replace("\"prerelease\":false", "\"prerelease\":true")))
  }

  @Test fun comparesVersionsByNumber() {
    fun newer(a: String, b: String) = com.mousewerk.sprig.domain.Releases.newer(a, b)
    assertTrue(newer("3.1.10", "3.1.9")); assertTrue(newer("3.2", "3.1.9")); assertTrue(newer("4.0.0", "3.9.9"))
    assertFalse(newer("3.1.3", "3.1.3")); assertFalse(newer("3.1", "3.1.0")); assertFalse(newer("3.0.9", "3.1.0")); assertFalse(newer("x", "1.0"))
  }

  @Test fun automaticBackupOnceADay() {
    val zone = java.time.ZoneId.of("Europe/Berlin")
    fun at(s: String) = java.time.LocalDateTime.parse(s).atZone(zone).toInstant()
    val now = at("2026-03-10T20:00")
    fun due(last: String?, leaving: Boolean) = BackupPlan.isDue(last?.let(::at), now, leaving, zone)
    assertTrue(due(null, true)); assertTrue(due(null, false))
    assertFalse(due("2026-03-10T00:01", true))
    assertTrue(due("2026-03-09T23:59", true)); assertFalse(due("2026-03-09T23:59", false))
    assertTrue(due("2026-03-08T23:59", false))
    assertTrue(due("2026-03-11T09:00", true))
  }

  @Test fun automaticBackupOnlyRemovesItsOwn() {
    val own = listOf("01", "05", "02", "04").map { BackupPlan.fileName("Pixel 9 3F2A", java.time.LocalDate.parse("2026-03-$it")) }
    val others = listOf("Sprig iPad 11AA 2026-01-01.json", "Sprig-Backup-2025-01-01.json", "Sprig Pixel 9 3F2A mine.json", "notes.json")
    assertEquals(listOf("Sprig Pixel 9 3F2A 2026-03-01.json"), BackupPlan.outdated(own + others, "Pixel 9 3F2A"))
    assertEquals(emptyList<String>(), BackupPlan.outdated(own.take(3) + others, "Pixel 9 3F2A"))
  }
}
