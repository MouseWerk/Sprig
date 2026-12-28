package com.mousewerk.sprig.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.app.StudyRequest
import com.mousewerk.sprig.domain.*
import com.mousewerk.sprig.domain.Achievement.Metric
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle

fun studyTime(seconds: Int): String {
  if (seconds < 60) return L("statsSeconds", "n" to seconds)
  val h = seconds / 3600; val m = seconds % 3600 / 60
  return if (h > 0) L("statsHoursMinutes", "h" to h, "m" to m) else L("statsMinutes", "n" to m)
}

@Composable
fun StatsScreen() {
  val nav = LocalNav.current
  Screen(L("stats"), large = !isWide()) { p ->
    if (isWide()) Page(p, Dim.grid) {
      Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(20.dp)) { LevelCard(); Week(); PlansSection(); ComingUp(); Activity() }
        Column(Modifier.weight(1f), Arrangement.spacedBy(20.dp)) { AchievementsLink { nav.go("achievements") }; Lifetime(); Topics(); Toughest(); Reflections() }
      }
    } else Page(p) { LevelCard(); Week(); PlansSection(); ComingUp(); Activity(); Topics(); Toughest(); Reflections(); Lifetime(); AchievementsLink { nav.go("achievements") } }
  }
}

/** Seven bars with their weekday below. */
@Composable
private fun Days(days: List<Pair<LocalDate, Int>>, best: Int, numbers: Boolean) {
  val grow = remember { Animatable(0f) }
  val still = reduceMotion
  LaunchedEffect(Unit) { if (still) grow.snapTo(1f) else grow.animateTo(1f, spring(0.75f, 130f)) }
  val top = maxOf(1, days.maxOfOrNull { it.second } ?: 1)
  Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
    for ((day, n) in days) Column(Modifier.weight(1f).semantics(true) { contentDescription = day.dayOfWeek.getDisplayName(TextStyle.FULL, Strings.locale) + ": " + number(n) }, horizontalAlignment = Alignment.CenterHorizontally) {
      Box(Modifier.height(104.dp).fillMaxWidth(), Alignment.BottomCenter) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          if (numbers && n > 0) Text(number(n), Modifier.clearAndSetSemantics { }, style = T.smallBold, color = C.subtle, maxLines = 1)
          Box(Modifier.padding(top = 3.dp).fillMaxWidth().height((3f + 78f * n / top * grow.value).coerceAtLeast(3f).dp).clip(RoundedCornerShape(5.dp))
            .background(if (n == 0) C.fill else if (n == best && !numbers) C.sprig else C.sprig.copy(alpha = if (numbers) 0.7f else 0.35f)))
        }
      }
      Text(day.dayOfWeek.getDisplayName(TextStyle.NARROW, Strings.locale), Modifier.padding(top = 6.dp).clearAndSetSemantics { }, style = T.small, color = C.subtle)
    }
  }
}

@Composable
private fun Week() {
  val r = WeekRecap.compute(LocalApp.current.store.stats.dailyReviews)
  Section(L("statsThisWeek")) {
    SCard {
      Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column {
          CountUp(r.thisWeek, style = T.large)
          Text(L("statsCardsLast7Days"), style = T.sub, color = C.subtle)
          r.deltaPercent?.let { d ->
            Text(if (d == 0) L("statsSameAsWeekBefore") else (if (d > 0) "▲ " else "▼ ") + L("statsVsWeekBefore", "n" to kotlin.math.abs(d)), Modifier.padding(top = 4.dp), style = T.footBold, color = if (d >= 0) C.sprig else C.danger)
          }
        }
        Days(r.perDay, r.bestCount, false)
        Text(plural(r.activeDays, "statsActiveDayOne", "statsActiveDayMany") + (r.bestDay?.let { L("statsBestDay", "day" to it.dayOfWeek.getDisplayName(TextStyle.FULL, Strings.locale), "n" to r.bestCount) } ?: ""), style = T.foot, color = C.subtle)
      }
    }
  }
}

@Composable
private fun ComingUp() {
  val store = LocalApp.current.store
  val list = remember(store.version) { store.upcomingReviews() }
  val total = list.sum()
  if (total == 0) return
  Section(L("statsComingUp")) {
    SCard {
      Text(plural(total, "statsComingUpOne", "statsComingUpMany"), Modifier.padding(bottom = 12.dp), style = T.sub, color = C.subtle)
      Days(list.mapIndexed { i, n -> DayKey.today().plusDays(i + 1L) to n }, 0, true)
    }
  }
}

@Composable
private fun Activity() = Section(L("statsActivity")) { SCard { Heatmap(LocalApp.current.store.stats.dailyReviews) } }

/** What you would know least of, by tag. */
@Composable
private fun Topics() {
  val app = LocalApp.current
  val store = app.store
  var topics by remember { mutableStateOf(emptyList<WeakTopics.Topic>()) }
  LaunchedEffect(store.version) { topics = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { store.weakTopics() } }
  if (topics.isEmpty()) return
  Section(L("topicsTitle")) {
    Group(footer = L("topicsFooter")) {
      topics.forEachIndexed { i, t ->
        if (i > 0) Line()
        Row(Modifier.fillMaxWidth().padding(18.dp, 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
          Column(Modifier.weight(1f).semantics(true) { }, Arrangement.spacedBy(5.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Text(t.tag, Modifier.weight(1f), style = T.bodyBold, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
              Text(percentText(Math.round(t.known * 100).toInt()), style = T.subBold, color = C.text)
            }
            Bar(t.known.toFloat(), height = 5.dp)
            Text(plural(t.cards, "cardsCountOne", "deckDetailsCardsCount"), style = T.foot, color = C.subtle)
          }
          SmallButton(L("topicsPractise"), Modifier.semantics { contentDescription = L("topicsPractise") + ": " + t.tag }) {
            app.study = StudyRequest.plan(t.weakest.groupBy { it.deckId }.mapNotNull { (id, refs) -> store.deck(id)?.let { TodayPlan.Entry(id, it.name, refs.map { r -> r.index }.sorted()) } })
          }
        }
      }
    }
  }
}

@Composable
private fun Toughest() {
  val app = LocalApp.current
  val nav = LocalNav.current
  val store = app.store
  val cards = remember(store.version, store.decks) { store.toughestCards().filter { store.deck(it.deckId) != null } }
  if (cards.isEmpty()) return
  Section(L("statsToughestCards"), action = L("statsDrill"), onAction = {
    app.study = StudyRequest.plan(cards.groupBy { it.deckId }.map { (id, l) -> TodayPlan.Entry(id, store.deck(id)!!.name, l.map { it.index }) })
  }) {
    Group {
      cards.forEachIndexed { i, c ->
        if (i > 0) Line()
        ListRowFrame(Modifier, { nav.go("deck/${c.deckId}") }) {
          Column(Modifier.weight(1f)) {
            CardLine(c.question, T.bodyBold, C.text, 2)
            Text(store.deck(c.deckId)?.name ?: "", style = T.foot, color = C.subtle, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = C.subtle)
        }
      }
    }
  }
}

@Composable
private fun Reflections() {
  val store = LocalApp.current.store
  val list = remember(store.version, store.stats) { store.reflections().take(5) }
  if (list.isEmpty()) return
  Section(L("statsReflectionsTitle")) {
    Group {
      list.forEachIndexed { i, r ->
        if (i > 0) Line()
        Column(Modifier.fillMaxWidth().padding(18.dp, 14.dp), Arrangement.spacedBy(4.dp)) {
          val day = r.createdAt.atZone(ZoneId.systemDefault()).toLocalDate()
          Text(r.note, style = T.body, color = C.text)
          Text("${r.deckName} · ${percentText(r.accuracy)} · " + when (day) { LocalDate.now() -> L("statsToday"); LocalDate.now().minusDays(1) -> L("statsYesterday"); else -> dayText(day) }, style = T.foot, color = C.subtle)
        }
      }
    }
  }
}

@Composable
private fun Lifetime() {
  val store = LocalApp.current.store
  val s = store.stats
  val info = Levels.info(s.totalXp)
  val rows = listOf(
    Triple(Icons.Rounded.Bolt, L("statsLevelLabel"), L("statsLvlRank", "n" to info.level, "rank" to L(info.rankKey))),
    Triple(Icons.Rounded.AutoAwesome, L("statsTotalXp"), number(s.totalXp) + " XP"),
    Triple(Icons.Rounded.Book, L("statsCardsReviewed"), number(s.totalCardsReviewed)),
    Triple(Icons.Rounded.Schedule, L("statsStudyTime"), studyTime(s.totalStudyTime)),
    Triple(Icons.Rounded.LocalFireDepartment, L("statsCurrentStreak"), plural(s.liveStreak(), "statsDayOne", "statsDayMany")),
    Triple(Icons.AutoMirrored.Rounded.TrendingUp, L("statsLongestStreak"), plural(s.longestStreak, "statsDayOne", "statsDayMany")),
    Triple(Icons.Rounded.AcUnit, L("statsStreakFreezes"), number(s.streakFreezes)),
    Triple(Icons.Rounded.Style, L("decks"), number(store.decks.size)))
  Section(L("statsLifetime")) {
    Group {
      rows.forEachIndexed { i, (icon, name, value) ->
        if (i > 0) Line(56.dp)
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 18.dp, vertical = 10.dp).semantics(true) { }, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
          Icon(icon, null, Modifier.size(22.dp), C.sprig)
          if (hugeText()) Column { Text(name, style = T.body, color = C.text); Text(value, style = T.bodyBold, color = C.subtle) }
          else { Text(name, Modifier.weight(1f), style = T.body, color = C.text); Text(value, style = T.bodyBold, color = C.subtle) }
        }
      }
    }
  }
}

@Composable
private fun AchievementsLink(open: () -> Unit) {
  val s = LocalApp.current.store.stats
  val n = Achievement.all.count { it.id in s.achievements }
  Section(L("statsAchievementsTitle")) {
    SCard(onClick = open) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        IconBadge(Icons.Rounded.EmojiEvents, 46.dp)
        Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
          Text(L("achvUnlockedCount", "n" to n, "total" to Achievement.all.size), style = T.head, color = C.text)
          Bar(n.toFloat() / Achievement.all.size)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = C.subtle)
      }
    }
  }
}

private val groups = listOf(
  "achvGroupReviewing" to setOf(Metric.CARDS, Metric.BEST_DAY), "achvGroupStreaks" to setOf(Metric.STREAK, Metric.ACTIVE_DAYS, Metric.FREEZES), "achvGroupTime" to setOf(Metric.TIME, Metric.EARLY, Metric.LATE),
  "achvGroupMastery" to setOf(Metric.PERFECT, Metric.QUIZ, Metric.TYPED), "achvGroupLevels" to setOf(Metric.LEVEL, Metric.XP), "achvGroupFocusGarden" to setOf(Metric.FOCUS, Metric.QUESTS, Metric.HARVESTS, Metric.SUNSHINE),
  "achvGroupCreating" to setOf(Metric.DECKS, Metric.CARDS_ADDED, Metric.HIGHLIGHTS, Metric.READ_ALOUDS))

fun metricIcon(m: Metric) = when (m) {
  Metric.CARDS, Metric.CARDS_ADDED -> Icons.Rounded.Style; Metric.BEST_DAY -> Icons.Rounded.WbSunny; Metric.STREAK -> Icons.Rounded.LocalFireDepartment; Metric.ACTIVE_DAYS -> Icons.Rounded.CalendarMonth
  Metric.FREEZES -> Icons.Rounded.AcUnit; Metric.TIME -> Icons.Rounded.Schedule; Metric.EARLY -> Icons.Rounded.WbTwilight; Metric.LATE -> Icons.Rounded.Bedtime; Metric.PERFECT -> Icons.Rounded.Verified
  Metric.QUIZ -> Icons.Rounded.Quiz; Metric.TYPED -> Icons.Rounded.Keyboard; Metric.LEVEL -> Icons.Rounded.Star; Metric.XP -> Icons.Rounded.Bolt; Metric.FOCUS -> Icons.Rounded.Eco; Metric.QUESTS -> Icons.Rounded.TaskAlt
  Metric.HARVESTS -> Icons.Rounded.LocalFlorist; Metric.SUNSHINE -> Icons.Rounded.LightMode; Metric.DECKS -> Icons.Rounded.Layers; Metric.HIGHLIGHTS -> Icons.Rounded.BorderColor; Metric.READ_ALOUDS -> Icons.Rounded.RecordVoiceOver
}

@Composable
fun AchievementsScreen() {
  val nav = LocalNav.current
  val s = LocalApp.current.store.stats
  val have = s.achievements.toSet()
  val n = Achievement.all.count { it.id in have }
  Screen(L("statsAchievements"), back = { nav.popBackStack() }) { p ->
    Page(p, if (isWide()) Dim.grid else Dim.readable) {
      SCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(L("achvUnlockedCount", "n" to n, "total" to Achievement.all.size), style = T.title2, color = C.text)
          Bar(n.toFloat() / Achievement.all.size, height = 10.dp)
          Text(L(if (n == Achievement.all.size) "achvAllCollected" else "achvKeepGoing"), style = T.sub, color = C.subtle)
        }
      }
      for ((title, metrics) in groups) {
        val all = Achievement.all.filter { it.metric in metrics }.sortedWith(compareBy({ it.id !in have }, { it.threshold }))
        Section(L(title), action = null) {
          val columns = if (isWide() && !hugeText()) 2 else 1
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            all.chunked(columns).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { row.forEach { a -> Badge(a, a.id in have, s, Modifier.weight(1f)) }; if (row.size < columns) Spacer(Modifier.weight(1f)) } }
          }
        }
      }
    }
  }
}

@Composable
private fun Badge(a: Achievement, open: Boolean, s: UserStats, modifier: Modifier) = SCard(modifier.semantics(true) { }, padding = 14.dp) {
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
    IconBadge(if (open) metricIcon(a.metric) else Icons.Rounded.Lock, 46.dp, if (open) C.onSprig else C.subtle, if (open) C.sprig else C.fill)
    Column(Modifier.weight(1f)) {
      Text(L(a.titleKey), style = T.head, color = C.text)
      Text(L(a.descriptionKey), style = T.sub, color = C.subtle)
      if (!open) {
        Bar(a.progress(s), Modifier.padding(top = 8.dp), 5.dp)
        Text(a.progressText(s), Modifier.padding(top = 4.dp), style = T.small, color = C.subtle)
      }
    }
    if (open) Icon(Icons.Rounded.CheckCircle, L("achvUnlocked"), Modifier.size(22.dp), C.sprig)
  }
}
