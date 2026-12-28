package com.mousewerk.sprig.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mousewerk.sprig.app.AppModel
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.Strings
import com.mousewerk.sprig.domain.number
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt
import kotlin.random.Random

val LocalApp = staticCompositionLocalOf<AppModel> { error("No app") }

/** Animations off (accessibility or battery saver): things change without moving. */
val reduceMotion: Boolean @Composable get() {
  val c = LocalContext.current
  return remember { Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

@Composable fun windowWidth(): Dp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
@Composable fun isWide() = windowWidth() >= Dim.wide
/** Text so large that rows should stack. */
@Composable fun hugeText() = LocalDensity.current.fontScale >= 1.5f

// Dates and numbers follow the language chosen in the app

fun dayText(at: Instant, style: FormatStyle = FormatStyle.MEDIUM): String = dayText(at.atZone(ZoneId.systemDefault()).toLocalDate(), style)
fun dayText(at: LocalDate, style: FormatStyle = FormatStyle.MEDIUM): String = at.format(DateTimeFormatter.ofLocalizedDate(style).withLocale(Strings.locale))
fun clock(seconds: Double): String {
  val s = seconds.toInt().coerceAtLeast(0)
  return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

// Surfaces

@Composable
fun SCard(modifier: Modifier = Modifier, padding: Dp = 18.dp, onClick: (() -> Unit)? = null, color: Color = C.surface, content: @Composable ColumnScope.() -> Unit) {
  val shape = RoundedCornerShape(Dim.card)
  Column(modifier.fillMaxWidth().clip(shape).background(color).then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).padding(padding), content = content)
}

/** A quiet heading above a card, with an optional action at its end. */
@Composable
fun Section(title: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}, content: @Composable () -> Unit) {
  Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(Modifier.fillMaxWidth().heightIn(min = 32.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(title, Modifier.weight(1f).semantics { heading() }, style = T.head, color = C.text)
      if (action != null) TextButton(onAction, contentPadding = PaddingValues(horizontal = 10.dp)) { Text(action, style = T.subBold) }
    }
    content()
  }
}

@Composable fun Line(start: Dp = 18.dp) = Box(Modifier.fillMaxWidth().padding(start = start).height(1.dp).background(C.line))

/** Rows in one rounded card, divided by fine lines. */
@Composable
fun Group(modifier: Modifier = Modifier, header: String? = null, footer: String? = null, content: @Composable ColumnScope.() -> Unit) {
  Column(modifier.fillMaxWidth()) {
    if (header != null) Text(header, Modifier.padding(start = 18.dp, bottom = 8.dp).semantics { heading() }, style = T.subBold, color = C.subtle)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Dim.card)).background(C.surface), content = content)
    if (footer != null) Text(footer, Modifier.padding(start = 18.dp, end = 18.dp, top = 8.dp), style = T.foot, color = C.subtle)
  }
}

@Composable
fun IconBadge(icon: ImageVector, size: Dp = 40.dp, tint: Color = C.sprig, fill: Color = C.sprigFill) =
  Box(Modifier.size(size).background(fill, CircleShape), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(size * 0.52f), tint) }

@Composable
fun ListRow(
  title: String, modifier: Modifier = Modifier, icon: ImageVector? = null, sub: String? = null, value: String? = null, tint: Color = C.text, enabled: Boolean = true,
  end: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null,
) {
  Row(modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(enabled, role = Role.Button, onClick = onClick) else Modifier).heightIn(min = 56.dp).padding(horizontal = 18.dp, vertical = 10.dp).graphicsLayer { alpha = if (enabled) 1f else 0.45f },
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
    if (icon != null) Icon(icon, null, Modifier.size(24.dp), if (tint == C.text) C.sprig else tint)
    Column(Modifier.weight(1f)) {
      Text(title, style = T.body, color = tint)
      if (sub != null) Text(sub, style = T.foot, color = C.subtle)
    }
    if (value != null) Text(value, Modifier.widthIn(max = 160.dp), style = T.sub, color = C.subtle, textAlign = TextAlign.End)
    end?.invoke()
  }
}

@Composable
fun ToggleRow(title: String, on: Boolean, icon: ImageVector? = null, sub: String? = null, change: (Boolean) -> Unit) {
  Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = change).heightIn(min = 56.dp).padding(horizontal = 18.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
    if (icon != null) Icon(icon, null, Modifier.size(24.dp), C.sprig)
    Column(Modifier.weight(1f)) { Text(title, style = T.body, color = C.text); if (sub != null) Text(sub, style = T.foot, color = C.subtle) }
    Switch(on, null)
  }
}

/** A row that opens a small menu of choices. */
@Composable
fun <V> ChoiceRow(title: String, options: List<Pair<V, String>>, chosen: V, icon: ImageVector? = null, pick: (V) -> Unit) {
  var open by remember { mutableStateOf(false) }
  Box {
    ListRow(title, icon = icon, value = options.firstOrNull { it.first == chosen }?.second ?: "", end = { Icon(Icons.Rounded.UnfoldMore, null, Modifier.size(18.dp), C.subtle) }) { open = true }
    Box(Modifier.align(Alignment.BottomEnd)) {
      Menu(open, { open = false }) { for ((v, name) in options) MenuItem(name, if (v == chosen) Icons.Rounded.Check else null) { open = false; pick(v) } }
    }
  }
}

@Composable
fun Menu(open: Boolean, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
  DropdownMenu(open, close, shape = RoundedCornerShape(18.dp), containerColor = C.raised, content = content)

@Composable
fun MenuItem(text: String, icon: ImageVector? = null, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
  val color = if (danger) C.danger else C.text
  DropdownMenuItem({ Text(text, style = T.body, color = if (enabled) color else C.subtle) }, onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 16.dp),
    // Without one (what isn't chosen) the text still lines up with the others
    leadingIcon = { if (icon == null) Spacer(Modifier.size(24.dp)) else Icon(icon, null, tint = if (danger) C.danger else C.sprig) })
}

// Buttons

/** The icon belongs to the first word, so it stays there when large text needs a second line. */
@Composable
private fun ButtonLabel(text: String, icon: ImageVector?) {
  if (icon == null) { Text(text, style = T.head, textAlign = TextAlign.Center); return }
  val (wide, high) = with(LocalDensity.current) { 30.dp.toSp() to 22.dp.toSp() }
  val label = remember(text) { buildAnnotatedString { appendInlineContent("icon", " "); append(text) } }
  Text(label, style = T.head, textAlign = TextAlign.Center, inlineContent = mapOf("icon" to InlineTextContent(Placeholder(wide, high, PlaceholderVerticalAlign.TextCenter)) { Icon(icon, null, Modifier.size(22.dp)) }))
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, color: Color = C.sprig, onColor: Color = C.onSprig, onClick: () -> Unit) =
  Button(onClick, modifier.fillMaxWidth().heightIn(min = 54.dp), enabled, RoundedCornerShape(27.dp),
    ButtonDefaults.buttonColors(color, onColor, C.fill, C.subtle), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
    ButtonLabel(text, icon)
  }

@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) =
  Button(onClick, modifier.fillMaxWidth().heightIn(min = 54.dp), enabled, RoundedCornerShape(27.dp),
    ButtonDefaults.buttonColors(if (danger) C.danger.copy(alpha = 0.12f) else C.sprigFill, if (danger) C.danger else C.sprig, C.fill, C.subtle), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
    ButtonLabel(text, icon)
  }

@Composable
fun SmallButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) =
  FilledTonalButton(onClick, modifier.heightIn(min = 40.dp), enabled, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
    if (icon != null) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
    Text(text, style = T.subBold)
  }

@Composable
fun IconBtn(icon: ImageVector, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, tint: Color = Color.Unspecified, onClick: () -> Unit) =
  IconButton(onClick, modifier.size(48.dp), enabled) { Icon(icon, label, tint = if (tint == Color.Unspecified) LocalContentColor.current else tint) }

/** Shrinks a little while pressed. */
fun Modifier.press(enabled: Boolean = true, label: String? = null, onClick: () -> Unit) = composed {
  val source = remember { MutableInteractionSource() }
  val pressed by source.collectIsPressedAsState()
  val s by animateFloatAsState(if (pressed) 0.96f else 1f, tween(120), label = "press")
  scale(s).clickable(source, LocalIndication.current, enabled, label, Role.Button, onClick)
}

/** A row of a few choices, one of them on. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <V> Segments(options: List<Pair<V, String>>, chosen: V, modifier: Modifier = Modifier, pick: (V) -> Unit) =
  SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
    options.forEachIndexed { i, (v, name) ->
      SegmentedButton(v == chosen, { pick(v) }, SegmentedButtonDefaults.itemShape(i, options.size), icon = {},
        colors = SegmentedButtonDefaults.colors(activeContainerColor = C.sprigFill, activeContentColor = C.sprig, inactiveContainerColor = C.surface, inactiveContentColor = C.text, activeBorderColor = C.line, inactiveBorderColor = C.line)) {
        Text(name, style = T.subBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
    }
  }

// Figures

@Composable
fun Bar(value: Float, modifier: Modifier = Modifier, height: Dp = 8.dp, color: Color = C.sprig) {
  val v by animateFloatAsState(value.coerceIn(0f, 1f), tween(450), label = "bar")
  val track = C.fill
  Canvas(modifier.fillMaxWidth().height(height)) {
    val r = size.height / 2
    drawRoundRect(track, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r))
    if (v > 0) drawRoundRect(color, size = Size(maxOf(size.height, size.width * v), size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(r))
  }
}

@Composable
fun Ring(value: Float, size: Dp, stroke: Dp = 5.dp, color: Color = C.sprig, track: Color = C.fill, content: @Composable () -> Unit) {
  val v by animateFloatAsState(value.coerceIn(0f, 1f), tween(700, easing = FastOutSlowInEasing), label = "ring")
  Box(Modifier.size(size), contentAlignment = Alignment.Center) {
    Canvas(Modifier.fillMaxSize()) {
      val w = stroke.toPx()
      val at = Offset(w / 2, w / 2)
      val s = Size(this.size.width - w, this.size.height - w)
      drawArc(track, 0f, 360f, false, at, s, style = Stroke(w))
      if (v > 0.004f) drawArc(color, -90f, 360 * v, false, at, s, style = Stroke(w, cap = StrokeCap.Round))
    }
    content()
  }
}

@Composable
fun Mastery(value: Float, size: Dp = 44.dp) {
  val n = (value * 100).roundToInt()
  val label = L("a11yMastery", "n" to n)
  // Scales with the ring, not the text setting: it has to fit inside
  val fixed = with(LocalDensity.current) { (size * 0.29f).toSp() }
  Box(Modifier.clearAndSetSemantics { contentDescription = label }) {
    Ring(value, size, size * 0.1f) { Text("$n", fontSize = fixed, fontWeight = FontWeight.Bold, color = if (n == 0) C.subtle else C.sprig) }
  }
}

@Composable
fun Pill(text: String, color: Color, fill: Color = color.copy(alpha = 0.12f), icon: ImageVector? = null, style: TextStyle = T.footBold, modifier: Modifier = Modifier) =
  Row(modifier.background(fill, CircleShape).padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
    if (icon != null) Icon(icon, null, Modifier.size(16.dp), color)
    Text(text, style = style, color = color)
  }

/** A number that counts up when it appears. */
@Composable
fun CountUp(value: Int, suffix: String = "", style: TextStyle = T.hero) {
  val still = reduceMotion
  val a = remember { Animatable(if (still) value.toFloat() else 0f) }
  LaunchedEffect(value) { if (still) a.snapTo(value.toFloat()) else a.animateTo(value.toFloat(), tween(900, easing = FastOutSlowInEasing)) }
  Text(number(a.value.roundToInt()) + suffix, Modifier.clearAndSetSemantics { contentDescription = number(value) + suffix }, style = style, color = C.text)
}

/** Paper leaves raining down once. */
@Composable
fun Confetti(show: Boolean) {
  if (!show || reduceMotion) return
  val colors = listOf(C.sprig, C.leaf, C.leafPale, C.bloom, C.shade)
  val pieces = remember { List(70) { floatArrayOf(Random.nextFloat(), Random.nextFloat() * 0.35f, 0.7f + Random.nextFloat() * 0.6f, Random.nextFloat() * 360, (Random.nextFloat() - 0.5f) * 0.25f, Random.nextInt(5).toFloat()) } }
  val t = remember { Animatable(0f) }
  LaunchedEffect(Unit) { t.animateTo(1f, tween(2600, easing = LinearEasing)) }
  if (t.value < 1f) Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) {
    for (p in pieces) {
      val y = ((t.value * 1.5f - p[1]) * p[2]) * size.height
      if (y < 0) continue
      val x = (p[0] + p[4] * t.value) * size.width
      rotate(p[3] + t.value * 540 * p[2], Offset(x, y)) {
        drawOval(colors[p[5].toInt()].copy(alpha = (1.6f - t.value * 1.6f).coerceIn(0f, 1f)), Offset(x - 5.dp.toPx(), y - 3.dp.toPx()), Size(11.dp.toPx(), 6.dp.toPx()))
      }
    }
  }
}

// Screens

/** A screen with a title bar. [large]: the tabs' big title that shrinks while scrolling. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Screen(title: String, back: (() -> Unit)? = null, large: Boolean = false, close: Boolean = false, subtitle: String? = null, /** The content shows through behind the title. */ clear: Boolean = false, actions: @Composable RowScope.() -> Unit = {}, bottom: @Composable () -> Unit = {}, fab: @Composable () -> Unit = {}, content: @Composable (PaddingValues) -> Unit) {
  val behavior = TopAppBarDefaults.pinnedScrollBehavior()
  val colors = TopAppBarDefaults.topAppBarColors(containerColor = if (clear) Color.Transparent else C.screen, scrolledContainerColor = if (clear) Color.Transparent else C.screen, titleContentColor = C.text, actionIconContentColor = C.sprig, navigationIconContentColor = C.text)
  val nav: @Composable () -> Unit = { if (back != null) IconBtn(if (close) Icons.Rounded.Close else Icons.AutoMirrored.Rounded.ArrowBack, L(if (close) "close" else "back"), onClick = back) }
  Scaffold(Modifier.nestedScroll(behavior.nestedScrollConnection), containerColor = C.screen, contentColor = C.text, floatingActionButton = fab, bottomBar = bottom, topBar = {
    // A tab's own title: one bold line next to the buttons, or two when text is very large
    if (large) {
      val lines = if (hugeText()) 2 else 1
      val style = if (lines == 1) T.title else T.title2
      val height = with(LocalDensity.current) { style.lineHeight.toDp() } * lines + 20.dp
      TopAppBar({ Text(title, Modifier.padding(start = 4.dp), style = style, maxLines = lines, overflow = TextOverflow.Ellipsis) }, actions = actions, expandedHeight = maxOf(68.dp, height), colors = colors, scrollBehavior = behavior)
    }
    else TopAppBar({
      Column {
        Text(title, style = T.title3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle != null) Text(subtitle, style = T.foot, color = C.subtle, maxLines = 1)
      }
    }, navigationIcon = nav, actions = actions, colors = colors, scrollBehavior = behavior)
  }, content = content)
}

/** A scrolling column, centred and no wider than reads well. */
@Composable
fun Page(p: PaddingValues, width: Dp = Dim.readable, spacing: Dp = 20.dp, content: @Composable ColumnScope.() -> Unit) =
  Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(p).consumeWindowInsets(p).imePadding(), contentAlignment = Alignment.TopCenter) {
    Column(Modifier.widthIn(max = width).fillMaxWidth().padding(start = Dim.gutter, end = Dim.gutter, top = 8.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(spacing), content = content)
  }

@Composable
fun Empty(icon: ImageVector, title: String, text: String? = null, modifier: Modifier = Modifier, action: @Composable ColumnScope.() -> Unit = {}) =
  Column(modifier.fillMaxWidth().padding(28.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    IconBadge(icon, 72.dp)
    Text(title, style = T.title3, color = C.text, textAlign = TextAlign.Center)
    if (text != null) Text(text, style = T.sub, color = C.subtle, textAlign = TextAlign.Center)
    action()
  }

@Composable
fun Ask(title: String, text: String? = null, yes: String, danger: Boolean = false, close: () -> Unit, content: (@Composable () -> Unit)? = null, enabled: Boolean = true, action: () -> Unit) =
  AlertDialog(close, containerColor = C.raised, titleContentColor = C.text, textContentColor = C.subtle,
    title = { Text(title, style = T.title3) },
    text = if (text == null && content == null) null else ({ Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { if (text != null) Text(text, style = T.sub); content?.invoke() } }),
    confirmButton = { TextButton({ close(); action() }, enabled = enabled) { Text(yes, style = T.subBold, color = if (danger) C.danger else if (enabled) C.sprig else C.subtle) } },
    dismissButton = { TextButton(close) { Text(L("cancel"), style = T.subBold, color = C.subtle) } })

@Composable
fun AskName(title: String, value: String, label: String, yes: String, close: () -> Unit, done: (String) -> Unit) {
  var text by remember { mutableStateOf(value) }
  Ask(title, null, yes, close = close, enabled = text.isNotBlank(), content = { Field(text, { text = it }, label, single = true) }) { done(text.trim()) }
}

@Composable
fun Field(value: String, change: (String) -> Unit, label: String, modifier: Modifier = Modifier, single: Boolean = false, lines: Int = 1, hint: String? = null, options: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences)) =
  TextField(value, change, modifier.fillMaxWidth(), label = { Text(label) }, placeholder = hint?.let { { Text(it, color = C.subtle) } }, singleLine = single, minLines = lines, shape = RoundedCornerShape(18.dp), textStyle = T.body, keyboardOptions = options,
    colors = TextFieldDefaults.colors(focusedContainerColor = C.surface, unfocusedContainerColor = C.surface, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, unfocusedLabelColor = C.subtle, focusedLabelColor = C.sprig))

/** The quiet search field above lists. */
@Composable
fun SearchField(value: String, change: (String) -> Unit, hint: String, modifier: Modifier = Modifier) =
  TextField(value, change, modifier.fillMaxWidth(), placeholder = { Text(hint, style = T.body, color = C.subtle, maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true, shape = CircleShape, textStyle = T.body,
    leadingIcon = { Icon(Icons.Rounded.Search, null, tint = C.subtle) }, trailingIcon = if (value.isEmpty()) null else ({ IconBtn(Icons.Rounded.Close, L("a11yClearSearch"), tint = C.subtle) { change("") } }),
    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(autoCorrectEnabled = false),
    colors = TextFieldDefaults.colors(focusedContainerColor = C.surface, unfocusedContainerColor = C.surface, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))

/** A sheet from the bottom, its content scrolling and clear of the keyboard. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(close: () -> Unit, scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit) =
  ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = C.screen, contentColor = C.text) {
    Column(Modifier.fillMaxWidth().then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(start = 20.dp, end = 20.dp, bottom = 28.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
  }

/** Side by side, or stacked when text is very large. */
@Composable
fun Adaptive(spacing: Dp = 14.dp, modifier: Modifier = Modifier, content: @Composable (Modifier) -> Unit) {
  if (hugeText()) Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing)) { content(Modifier.fillMaxWidth()) }
  else Row(modifier.fillMaxWidth(), Arrangement.spacedBy(spacing), Alignment.CenterVertically) { content(Modifier.weight(1f)) }
}

@Composable
fun Chip(text: String, on: Boolean, icon: ImageVector? = null, onClick: () -> Unit) =
  FilterChip(on, onClick, { Text(text, style = T.subBold) }, Modifier.heightIn(min = 40.dp), leadingIcon = icon?.let { { Icon(it, null, Modifier.size(18.dp)) } }, shape = CircleShape,
    colors = FilterChipDefaults.filterChipColors(containerColor = C.surface, labelColor = C.text, iconColor = C.sprig, selectedContainerColor = C.sprig, selectedLabelColor = C.onSprig, selectedLeadingIconColor = C.onSprig), border = null)

fun Context.shareFile(file: java.io.File, mime: String) {
  val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", file)
  val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType(mime).putExtra(android.content.Intent.EXTRA_STREAM, uri).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
  send.clipData = android.content.ClipData.newRawUri(null, uri)
  // Sprig itself takes such files too, but not from itself
  startActivity(android.content.Intent.createChooser(send, null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    .putExtra(android.content.Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(this, com.mousewerk.sprig.MainActivity::class.java))))
}


/** The shape every tappable list row shares. */
@Composable
fun ListRowFrame(modifier: Modifier = Modifier, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) =
  Row(modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 64.dp).padding(horizontal = 18.dp, vertical = 11.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically, content)
