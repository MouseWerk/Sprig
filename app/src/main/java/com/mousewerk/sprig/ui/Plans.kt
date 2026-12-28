package com.mousewerk.sprig.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.app.StudyRequest
import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.UUID

/** Today's share of a study plan: pages to read, cards to study. */
@Composable
fun PlanCard(plan: ExamSchedule) {
  val app = LocalApp.current
  val nav = LocalNav.current
  val store = app.store
  var editing by remember { mutableStateOf(false) }
  val today = DayKey.of()
  val days = plan.daysLeft(today) ?: -1
  val cards = remember(store.version, store.decks, plan.decks, app.prefs.dailyGoal, app.prefs.int(Prefs.NEW_PER_DAY)) { store.todayPlan(only = plan.decks) }
  SCard(padding = 0.dp) {
    ListRowFrame(Modifier, { editing = true }) {
      Column(Modifier.weight(1f)) {
        Text(L("planTitle"), style = T.subBold, color = C.sprig)
        Text(plan.name, style = T.title3, color = C.text)
        Text(if (days < 0) L("planPast") else examText(days), style = T.sub, color = C.subtle)
      }
      Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = C.subtle)
    }
    if (days >= 0) Column(Modifier.padding(start = 18.dp, end = 18.dp, bottom = 16.dp), Arrangement.spacedBy(14.dp)) {
      if (plan.readings.isNotEmpty()) {
        val portions = plan.portions(today)
        if (portions.all { it.left == 0 && it.pages == 0 }) PlanRow(Icons.Rounded.Check, L("planReadAll"))
        else if (plan.studyDays(today).firstOrNull() != today) PlanRow(Icons.Rounded.Bedtime, L("planRest"))
        else for (p in portions) {
          val doc = store.document(p.doc)
          if (p.pages == 0 || doc == null) continue
          val done = p.done >= p.pages
          PlanRow(if (done) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.MenuBook, plural(p.pages, "planPagesOne", "planPages", "name" to doc.name),
            if (done) L("planPagesAll") else L("planPagesDone", "done" to p.done, "n" to p.pages, "page" to p.next), p.done.toFloat() / p.pages, if (p.left > 0) L("planOpen") else null) {
            if (doc.page != p.next - 1) store.save(doc.copy(page = p.next - 1))
            nav.go("reader/${doc.id}")
          }
        }
      }
      if (plan.decks.isNotEmpty()) PlanRow(Icons.Rounded.Style, if (cards.total > 0) plural(cards.total, "planCardsOne", "planCards") else L("planCardsNone"),
        if (cards.total > 0) cards.subtitle else null, null, if (cards.total > 0) L("planLearn") else null) { app.study = StudyRequest.plan(cards.entries) }
    }
  }
  if (editing) PlanEditor(plan) { editing = false }
}

@Composable
private fun PlanRow(icon: ImageVector, title: String, detail: String? = null, value: Float? = null, button: String? = null, action: () -> Unit = {}) =
  Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    IconBadge(icon, 38.dp)
    Column(Modifier.weight(1f).semantics(true) { }, Arrangement.spacedBy(4.dp)) {
      Text(title, style = T.bodyBold, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
      if (value != null) Bar(value, height = 4.dp)
      if (detail != null) Text(detail, style = T.foot, color = C.subtle)
    }
    if (button != null) SmallButton(button, onClick = action)
  }

/** All plans in Stats, and the way to a new one. */
@Composable
fun PlansSection() {
  val store = LocalApp.current.store
  var adding by remember { mutableStateOf(false) }
  val plans = store.examPlans()
  Section(L("planTitles"), action = if (plans.isEmpty()) null else L("planNew"), onAction = { adding = true }) {
    if (plans.isEmpty()) SCard(onClick = { adding = true }) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        IconBadge(Icons.Rounded.EditCalendar, 46.dp)
        Column(Modifier.weight(1f)) { Text(L("planNew"), style = T.head, color = C.text); Text(L("planIntro"), style = T.sub, color = C.subtle) }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = C.subtle)
      }
    } else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { for (p in plans) key(p.id) { PlanCard(p) } }
  }
  if (adding) PlanEditor(null) { adding = false }
}

/** The page numbers as they are typed. */
private data class Draft(val from: String, val to: String, val read: String)

/** Name, day, study days, decks and reading of a plan. A new one can start with a [deck] and its exam day. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlanEditor(plan: ExamSchedule?, deck: Deck? = null, close: () -> Unit) {
  val app = LocalApp.current
  val store = app.store
  val documents = store.documents.filter { it.totalPages > 0 }
  var name by remember { mutableStateOf(plan?.name ?: deck?.name ?: "") }
  var date by remember { mutableStateOf((plan?.date ?: deck?.examDate)?.let { DayKey.parse(it) } ?: LocalDate.now().plusDays(21)) }
  var weekdays by remember { mutableStateOf(plan?.weekdays?.toSet() ?: (1..7).toSet()) }
  var decks by remember { mutableStateOf(plan?.decks?.filter { store.deck(it) != null }?.toSet() ?: setOfNotNull(deck?.id)) }
  var readings by remember { mutableStateOf(plan?.readings.orEmpty().filter { r -> documents.any { it.id == r.doc } }.associate { it.doc to Draft("${it.from}", "${it.to}", if (it.read < it.from) "0" else "${it.read}") }) }
  var picking by remember { mutableStateOf(false) }
  var deleting by remember { mutableStateOf(false) }
  Sheet(close) {
    Text(L(if (plan == null) "planNew" else "planEdit"), style = T.title2, color = C.text)
    Field(name, { name = it }, L("planName"), single = true)
    Group { ListRow(L("planDate"), value = dayText(date, FormatStyle.MEDIUM)) { picking = true } }
    Section(L("planWeekdays")) {
      Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
        for (day in DayOfWeek.entries) {
          val on = day.value in weekdays
          Box(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(22.dp)).background(if (on) C.sprig else C.surface)
            .toggleable(on, role = Role.Checkbox) { app.haptics.play(com.mousewerk.sprig.app.Haptics.Event.SELECT); weekdays = if (on) weekdays - day.value else weekdays + day.value }
            .semantics { contentDescription = day.getDisplayName(TextStyle.FULL_STANDALONE, Strings.locale) }, Alignment.Center) {
            FitText(day.getDisplayName(TextStyle.SHORT_STANDALONE, Strings.locale).removeSuffix("."), T.subBold, if (on) C.onSprig else C.text, Modifier.clearAndSetSemantics { })
          }
        }
      }
      Text(L("planFooter"), Modifier.padding(horizontal = 6.dp), style = T.foot, color = C.subtle)
    }
    if (store.decks.isNotEmpty()) Section(L("planDecks")) {
      Group { store.decks.forEachIndexed { i, d -> if (i > 0) Line(); Choice(d.name, d.id in decks) { decks = if (it) decks + d.id else decks - d.id } } }
    }
    if (documents.isNotEmpty()) Section(L("planDocuments")) {
      Group {
        documents.forEachIndexed { i, d ->
          if (i > 0) Line()
          val r = readings[d.id]
          Choice(d.name, r != null) { on -> readings = if (on) readings + (d.id to Draft("1", "${d.totalPages}", "${if (d.lastReadAt == null) 0 else d.page}")) else readings - d.id }
          if (r != null) {
            Number(L("planFrom"), r.from) { readings = readings + (d.id to r.copy(from = it)) }
            Number(L("planTo"), r.to) { readings = readings + (d.id to r.copy(to = it)) }
            Number(L("planRead"), r.read) { readings = readings + (d.id to r.copy(read = it)) }
          }
        }
      }
    }
    PrimaryButton(L("save"), enabled = name.isNotBlank() && weekdays.isNotEmpty() && (decks.isNotEmpty() || readings.isNotEmpty())) {
      val today = DayKey.of()
      store.save(ExamSchedule(plan?.id ?: UUID.randomUUID().toString().uppercase(), name.trim(), DayKey.of(date), weekdays.sorted(), store.decks.map { it.id }.filter { it in decks },
        documents.mapNotNull { d -> readings[d.id]?.let { ExamSchedule.Reading.typed(d.id, it.from, it.to, it.read, d.totalPages, plan?.readings?.firstOrNull { r -> r.doc == d.id }, today) } }, plan?.createdAt ?: Instant.now()))
      close()
    }
    if (plan != null) QuietButton(L("planDelete"), icon = Icons.Rounded.Delete) { deleting = true }
  }
  if (deleting && plan != null) Ask(L("planDelete"), L("planDeleteText"), L("planDelete"), true, { deleting = false }) { deleting = false; store.deletePlan(plan.id); close() }
  if (picking) {
    fun millis(d: LocalDate) = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val first = millis(LocalDate.now())
    val state = rememberDatePickerState(millis(date), selectableDates = object : SelectableDates { override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= first })
    DatePickerDialog({ picking = false }, { TextButton({ picking = false; state.selectedDateMillis?.let { date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() } }) { Text("OK") } },
      dismissButton = { TextButton({ picking = false }) { Text(L("cancel")) } }, colors = DatePickerDefaults.colors(containerColor = C.raised)) { DatePicker(state, colors = DatePickerDefaults.colors(containerColor = C.raised)) }
  }
}

@Composable
private fun Choice(title: String, on: Boolean, change: (Boolean) -> Unit) =
  Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox, onValueChange = change).heightIn(min = 54.dp).padding(horizontal = 18.dp, vertical = 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Icon(if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null, Modifier.size(24.dp), if (on) C.sprig else C.subtle)
    Text(title, Modifier.weight(1f), style = T.body, color = C.text)
  }

@Composable
private fun Number(title: String, value: String, change: (String) -> Unit) =
  Row(Modifier.fillMaxWidth().padding(start = 56.dp, end = 18.dp, bottom = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Text(title, Modifier.weight(1f), style = T.sub, color = C.subtle)
    OutlinedTextField(value, { change(it.filter(Char::isDigit).take(5)) }, Modifier.width(96.dp).semantics { contentDescription = title }, singleLine = true, textStyle = T.body.copy(textAlign = TextAlign.End, color = C.text),
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
  }
