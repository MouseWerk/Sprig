package com.mousewerk.sprig.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.app.StudyRequest
import com.mousewerk.sprig.data.Deck
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.data.examPlan
import com.mousewerk.sprig.domain.*
import java.time.LocalDate
import java.time.LocalTime

enum class HomeSection(val id: String, val titleKey: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
  TODAY("today", "homeSectionToday", Icons.Rounded.WbSunny), FOCUS("focus", "homeSectionFocus", Icons.Rounded.Eco), LEVEL("level", "homeSectionLevel", Icons.Rounded.Star),
  GROVE("grove", "homeGroveTitle", Icons.Rounded.Park), DECKS("decks", "homeSectionDecks", Icons.Rounded.Style), ACTIVITY("activity", "statsActivity", Icons.Rounded.CalendarMonth);

  companion object {
    /** The saved order, with sections added later at the end. */
    fun order(p: Prefs): List<HomeSection> = p.string(Prefs.HOME_ORDER).split(",").mapNotNull { id -> entries.firstOrNull { it.id == id } }.let { it + (entries - it.toSet()) }.distinct()
    fun hidden(p: Prefs): Set<HomeSection> = p.string(Prefs.HOME_HIDDEN).split(",").mapNotNull { id -> entries.firstOrNull { it.id == id && it != TODAY } }.toSet()
  }
}

private fun greeting() = L(LocalTime.now().hour.let { if (it < 5) "greetingLateNight" else if (it < 12) "greetingMorning" else if (it < 18) "greetingAfternoon" else "greetingEvening" })

@Composable
fun HomeScreen() {
  val app = LocalApp.current
  val nav = LocalNav.current
  val store = app.store
  var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
  val q = query.trim()
  val search: @Composable () -> Unit = { if (store.decks.isNotEmpty() || store.documents.isNotEmpty() || store.tracks.isNotEmpty()) SearchField(query, { query = it }, L("searchPrompt")) }
  androidx.activity.compose.BackHandler(query.isNotEmpty()) { query = "" }
  Screen(greeting(), large = true, actions = { IconBtn(Icons.Rounded.Settings, L("settings")) { nav.go("settings") } }) { p ->
    val columns = isWide() && !hugeText() && store.decks.isNotEmpty()
    // One page for all of it, so the field keeps the keyboard while what is below changes
    Page(p, if (columns) Dim.grid else Dim.readable) {
      search()
      if (q.isNotEmpty()) { SearchResults(q); return@Page }
      if (store.decks.isEmpty()) {
        SCard { Empty(Icons.Rounded.Eco, L("homePlantFirstDeckTitle"), L("homePlantFirstDeckText")) {
          PrimaryButton(L("homeCreateNewDeck"), Modifier.padding(top = 8.dp), Icons.Rounded.Add) { nav.home("decks"); app.newDeck = true }
          QuietButton(L("decksImportFile"), icon = Icons.Rounded.FileOpen) { app.pickFiles = true }
        } }
        FocusCard()
        return@Page
      }
      val shown = HomeSection.order(app.prefs) - HomeSection.hidden(app.prefs)
      val section: @Composable (HomeSection) -> Unit = { s ->
        when (s) {
          HomeSection.TODAY -> {
            TodayCard()
            for (e in store.examPlans()) if (e.date >= DayKey.of()) key(e.id) { PlanCard(e) }
          }
          HomeSection.FOCUS -> FocusCard()
          HomeSection.LEVEL -> LevelCard()
          HomeSection.GROVE -> GroveCard()
          HomeSection.DECKS -> HomeDecks()
          HomeSection.ACTIVITY -> Section(L("statsActivity")) { SCard { Heatmap(store.stats.dailyReviews) } }
        }
      }
      if (columns) {
        val right = setOf(HomeSection.GROVE, HomeSection.DECKS)
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
          Column(Modifier.weight(1f), Arrangement.spacedBy(20.dp)) { shown.filter { it !in right }.forEach { section(it) } }
          Column(Modifier.weight(1f), Arrangement.spacedBy(20.dp)) { shown.filter { it in right }.forEach { section(it) } }
        }
      } else shown.forEach { section(it) }
    }
  }
}

/** The day at a glance and the one thing to do next, on soft green with a faint leaf. */
@Composable
private fun TodayCard() {
  val app = LocalApp.current
  val plan = remember(app.store.version, app.store.decks, app.prefs.dailyGoal, app.prefs.int(Prefs.NEW_PER_DAY)) { app.store.todayPlan() }
  Hero(Icons.Rounded.Eco) {
    Text(L("homeToday"), style = T.subBold, color = C.sprig)
    if (plan.total > 0) {
      Text(L("homeTodayTitle", "n" to plan.total), Modifier.padding(top = 2.dp), style = T.title, color = C.text)
      Text(plan.subtitle, style = T.sub, color = C.subtle)
      PrimaryButton(L("homeStartReview"), Modifier.padding(top = 18.dp), Icons.Rounded.PlayArrow) { app.study = StudyRequest.plan(plan.entries) }
    } else {
      Text(L("swipeAllCaughtUp"), Modifier.padding(top = 2.dp), style = T.title, color = C.text)
      Text(plan.subtitle, style = T.sub, color = C.subtle)
    }
  }
}

@Composable
fun Hero(icon: androidx.compose.ui.graphics.vector.ImageVector, content: @Composable ColumnScope.() -> Unit) {
  val from = C.sprigFill
  Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(Dim.card)).background(C.surface).background(Brush.linearGradient(listOf(from, from.copy(alpha = 0f)), Offset(Float.POSITIVE_INFINITY, 0f), Offset(0f, Float.POSITIVE_INFINITY)))) {
    Icon(icon, null, Modifier.align(Alignment.TopEnd).offset(18.dp, (-10).dp).size(130.dp).rotate(-12f), C.sprig.copy(alpha = 0.08f))
    Column(Modifier.fillMaxWidth().padding(20.dp), content = content)
  }
}

@Composable
private fun FocusCard() {
  val nav = LocalNav.current
  val app = LocalApp.current
  SCard(padding = 14.dp, onClick = { nav.go("focus") }) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
      IconBadge(Icons.Rounded.Eco, 46.dp)
      Column(Modifier.weight(1f)) {
        Text(L("homeFocusSession"), style = T.head, color = C.text)
        Text(app.focus.line ?: L("homeFocusSub"), style = T.sub, color = C.subtle)
      }
      Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = C.subtle)
    }
  }
}

@Composable
fun LevelCard() {
  val app = LocalApp.current
  val s = app.store.stats
  val info = Levels.info(s.totalXp)
  val goal = app.prefs.dailyGoal
  val today = s.reviews()
  SCard {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
      Ring(info.progress.toFloat(), 64.dp, 6.dp) { Text("${info.level}", style = T.title2.copy(fontSize = with(androidx.compose.ui.platform.LocalDensity.current) { 22.dp.toSp() }), color = C.sprig) }
      Column(Modifier.weight(1f)) {
        Text(L(info.rankKey), style = T.title3, color = C.text)
        Text(L("levelCardXpToNext", "xp" to info.xpToNext, "level" to info.level + 1), style = T.sub, color = C.subtle)
      }
    }
    Box(Modifier.padding(vertical = 16.dp)) { Line(0.dp) }
    Adaptive(16.dp) { m ->
      Row(m, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        val streak = s.liveStreak()
        Icon(Icons.Rounded.LocalFireDepartment, null, Modifier.size(28.dp), if (streak > 0) C.streak else C.subtle)
        Column {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(plural(streak, "statsDayOne", "statsDayMany"), style = T.head, color = C.text)
            if (s.streakFreezes > 0) { Icon(Icons.Rounded.AcUnit, L("statsStreakFreezes"), Modifier.size(15.dp), C.info); Text("${s.streakFreezes}", style = T.footBold, color = C.info) }
          }
          Text(L("levelCardDayStreak"), style = T.foot, color = C.subtle)
        }
      }
      Row(m, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Ring(today.toFloat() / goal, 30.dp, 4.dp) { if (today >= goal) Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), C.sprig) }
        Column {
          Text("${number(today)} / ${number(goal)}", style = T.head, color = C.text)
          Text(L(if (today >= goal) "levelCardGoalReached" else "levelCardDailyGoal"), style = T.foot, color = C.subtle)
        }
      }
    }
  }
}

@Composable
private fun GroveCard() {
  val app = LocalApp.current
  val store = app.store
  val nav = LocalNav.current
  val plants = remember(store.version, store.decks) { store.plants() }
  val dew = store.pendingDew(plants)
  val water = plants.sumOf { it.dueCount }
  SCard(padding = 0.dp, onClick = { nav.go("grove") }) {
    Box(Modifier.fillMaxWidth().height(132.dp)) {
      GardenBackdrop(Modifier.fillMaxSize(), store.grove.boostActive(), store.grove.shownDecorations.toSet(), 34.dp, 0.75f)
      Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 14.dp), Arrangement.SpaceEvenly, Alignment.Bottom) {
        plants.sortedByDescending { it.stage.ordinal }.take(5).forEachIndexed { i, plant -> PlantInPot(plant, store.species(plant.deckId), store.planter(plant.deckId), Modifier.size(52.dp, 68.dp), i * 0.37f) }
      }
    }
    Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(L("homeGroveTitle"), style = T.head, color = C.text)
        Text("${number(plants.size)} ${L(if (plants.size == 1) "homePlant" else "homePlants")}" + (if (dew > 0) L("homeDewToCollect", "n" to dew) else "") +
          if (water == 0) L("homeAllWatered") else plural(water, "homeCardsToWaterOne", "homeCardsToWater"), style = T.sub, color = C.subtle)
      }
      Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = C.subtle)
    }
  }
}

@Composable
private fun HomeDecks() {
  val store = LocalApp.current.store
  val nav = LocalNav.current
  Section(L("homeMyDecks"), action = L("homeSeeAll"), onAction = { nav.home("decks") }) {
    Group {
      val decks = store.decks.sortedByDescending { store.summary(it.id).due }.take(5)
      decks.forEachIndexed { i, d -> if (i > 0) Line(76.dp); DeckRow(d) { nav.go("deck/${d.id}") } }
    }
  }
}

fun examText(days: Int) = when (days) { 0 -> L("decksExamToday"); 1 -> L("decksExamTomorrow"); else -> L("decksExamDaysLeft", "n" to days) }

@Composable
fun DeckRow(deck: Deck, modifier: Modifier = Modifier, end: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
  val s = LocalApp.current.store.summary(deck.id)
  val exam = deck.examPlan(s)?.takeIf { it.daysLeft >= 0 }
  ListRowFrame(modifier, onClick) {
    Mastery(s.mastery)
    Column(Modifier.weight(1f)) {
      Text(deck.name, style = T.bodyBold, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
      Text(plural(s.total, "cardsCountOne", "deckDetailsCardsCount") + (exam?.let { " · " + examText(it.daysLeft) } ?: ""), style = T.sub, color = C.subtle)
    }
    if (s.due > 0) Pill(L("homeDueCount", "n" to s.due), C.sprig, C.sprigFill)
    end?.invoke()
  }
}

/** Cards a day over the last weeks, Monday first. */
@Composable
fun Heatmap(reviews: Map<String, Int>) {
  val heat = C.heat
  val today = LocalDate.now()
  val week = (0..6).map { reviews[DayKey.of(today.minusDays(it.toLong()))] ?: 0 }
  val spoken = L("heatmapSpoken", "cards" to plural(week.sum(), "cardsCountOne", "deckDetailsCardsCount"), "days" to week.count { it > 0 })
  BoxWithConstraints(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken }) {
    val weeks = ((maxWidth + 3.dp) / 18.dp).toInt().coerceIn(8, 53)
    val cell = (maxWidth + 3.dp) / weeks - 3.dp
    Canvas(Modifier.fillMaxWidth().height((cell + 3.dp) * 7 - 3.dp)) {
      val c = cell.toPx(); val step = c + 3.dp.toPx()
      val monday = today.minusDays(today.dayOfWeek.value - 1L)
      for (w in 0 until weeks) for (d in 0 until 7) {
        val day = monday.minusWeeks((weeks - 1 - w).toLong()).plusDays(d.toLong())
        if (day.isAfter(today)) continue
        val n = reviews[DayKey.of(day)] ?: 0
        drawRoundRect(heat[if (n == 0) 0 else if (n < 3) 1 else if (n < 10) 2 else if (n < 25) 3 else 4], Offset(w * step, d * step), Size(c, c), CornerRadius(3.5.dp.toPx()))
      }
    }
  }
  Row(Modifier.fillMaxWidth().padding(top = 12.dp).clearAndSetSemantics { }, Arrangement.spacedBy(4.dp, Alignment.End), Alignment.CenterVertically) {
    Text(L("heatmapLess"), Modifier.padding(end = 4.dp), style = T.small, color = C.subtle)
    heat.forEach { Box(Modifier.size(12.dp).background(it, RoundedCornerShape(3.dp))) }
    Text(L("heatmapMore"), Modifier.padding(start = 4.dp), style = T.small, color = C.subtle)
  }
}
