@file:OptIn(ExperimentalMaterial3Api::class)

package com.mousewerk.sprig.desktop

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.Strings
import com.mousewerk.sprig.ui.C
import com.mousewerk.sprig.ui.Dim
import com.mousewerk.sprig.ui.T
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

val LocalApp = staticCompositionLocalOf<DesktopApp> { error("No app") }
val LocalFrame = staticCompositionLocalOf<Frame?> { null }

fun dayText(at: LocalDate): String = at.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Strings.locale))

/** A page of the window: a title with its buttons, and content that scrolls. */
@Composable
fun Page(title: String, width: Dp = 880.dp, back: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
  val scroll = rememberScrollState()
  Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 32.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
      Column(Modifier.widthIn(max = width).fillMaxWidth(), Arrangement.spacedBy(18.dp)) {
        PageHead(title, back, actions)
        content()
      }
    }
    VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(2.dp))
  }
}

@Composable
fun PageHead(title: String, back: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) =
  Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    if (back != null) IconBtn(AppIcons.Back, L("back"), onClick = back)
    Text(title, Modifier.weight(1f).semantics { heading() }, style = T.title, color = C.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    actions()
  }

@Composable
fun Panel(modifier: Modifier = Modifier, padding: Dp = 20.dp, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
  val shape = RoundedCornerShape(Dim.card)
  Column(modifier.fillMaxWidth().clip(shape).background(C.surface).then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).padding(padding), Arrangement.spacedBy(12.dp), content = content)
}

@Composable
fun SectionTitle(text: String) = Text(text, Modifier.padding(top = 6.dp).semantics { heading() }, style = T.head, color = C.text)

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) =
  Button(onClick, modifier.heightIn(min = 44.dp), enabled) { icon?.let { Icon(it, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }; Text(text, style = T.subBold) }

@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) =
  FilledTonalButton(onClick, modifier.heightIn(min = 40.dp), enabled, colors = if (danger) ButtonDefaults.filledTonalButtonColors(C.danger.copy(alpha = 0.12f), C.danger) else ButtonDefaults.filledTonalButtonColors()) {
    icon?.let { Icon(it, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }; Text(text, style = T.subBold)
  }

@Composable
fun IconBtn(icon: ImageVector, label: String, modifier: Modifier = Modifier, tint: Color = C.text, enabled: Boolean = true, onClick: () -> Unit) =
  TooltipBox(TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below), { PlainTooltip { Text(label) } }, rememberTooltipState()) {
    IconButton(onClick, modifier, enabled) { Icon(icon, label, Modifier.size(22.dp), if (enabled) tint else C.subtle.copy(alpha = 0.4f)) }
  }

@Composable
fun Field(value: String, label: String, modifier: Modifier = Modifier, lines: Int = 1, placeholder: String? = null, change: (String) -> Unit) =
  OutlinedTextField(value, change, modifier.fillMaxWidth(), label = { Text(label) }, placeholder = placeholder?.let { { Text(it, color = C.subtle) } }, singleLine = lines == 1, minLines = lines, maxLines = maxOf(lines, 10), textStyle = T.body, shape = RoundedCornerShape(14.dp))

@Composable
fun SearchField(value: String, hint: String, modifier: Modifier = Modifier, change: (String) -> Unit) =
  OutlinedTextField(value, change, modifier.fillMaxWidth(), placeholder = { Text(hint, color = C.subtle) }, leadingIcon = { Icon(AppIcons.Search, null, tint = C.subtle) }, singleLine = true, textStyle = T.body, shape = CircleShape,
    trailingIcon = if (value.isEmpty()) null else ({ IconBtn(AppIcons.Close, L("close")) { change("") } }))

@Composable
fun Bar(progress: Float, modifier: Modifier = Modifier, height: Dp = 6.dp) =
  Box(modifier.fillMaxWidth().height(height).clip(CircleShape).background(C.fill)) { Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(C.sprig)) }

@Composable
fun Badge(icon: ImageVector, size: Dp = 44.dp, tint: Color = C.sprig, fill: Color = C.sprigFill) =
  Box(Modifier.size(size).background(fill, RoundedCornerShape(size * 0.3f)), Alignment.Center) { Icon(icon, null, Modifier.size(size * 0.52f), tint) }

@Composable
fun Chip(text: String, color: Color = C.sprig, fill: Color = C.sprigFill) = Text(text, Modifier.background(fill, CircleShape).padding(horizontal = 10.dp, vertical = 4.dp), style = T.smallBold, color = color)

@Composable
fun Empty(icon: ImageVector, title: String, text: String, actions: @Composable () -> Unit = {}) =
  Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
    Badge(icon, 72.dp)
    Text(title, style = T.title3, color = C.text, textAlign = TextAlign.Center)
    Text(text, Modifier.widthIn(max = 420.dp), style = T.sub, color = C.subtle, textAlign = TextAlign.Center)
    actions()
  }

/**
 * One of a few choices, side by side. The texts don't wrap, or the row would be only as wide as
 * the longest word needs. It is still a pixel or two short, so they may reach into the padding.
 */
@Composable
fun <V> Segments(options: List<Pair<V, String>>, selected: V, modifier: Modifier = Modifier, choose: (V) -> Unit) =
  SingleChoiceSegmentedButtonRow(modifier) {
    options.forEachIndexed { i, (v, name) -> SegmentedButton(v == selected, { choose(v) }, SegmentedButtonDefaults.itemShape(i, options.size), icon = {}) { Text(name, Modifier.wrapContentWidth(unbounded = true), style = T.subBold, maxLines = 1, softWrap = false) } }
  }

@Composable
fun SettingRow(title: String, hint: String? = null, control: @Composable () -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
  Column(Modifier.weight(1f)) { Text(title, style = T.body, color = C.text); if (hint != null) Text(hint, style = T.foot, color = C.subtle) }
  control()
}

@Composable fun Line() = HorizontalDivider(color = C.line)

@Composable
fun Ask(title: String, text: String, yes: String, danger: Boolean = false, close: () -> Unit, action: () -> Unit) = AlertDialog(close,
  { TextButton({ close(); action() }) { Text(yes, color = if (danger) C.danger else C.sprig) } }, dismissButton = { TextButton(close) { Text(L("cancel")) } }, title = { Text(title) }, text = { Text(text) })

@Composable
fun FormDialog(title: String, yes: String, enabled: Boolean, close: () -> Unit, action: () -> Unit, content: @Composable ColumnScope.() -> Unit) = AlertDialog(close,
  { TextButton({ action() }, enabled = enabled) { Text(yes) } }, dismissButton = { TextButton(close) { Text(L("cancel")) } }, title = { Text(title) },
  text = { Column(Modifier.widthIn(min = 420.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp), content = content) })

@Composable
fun Outlined(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) = Box(modifier.border(1.dp, C.line, RoundedCornerShape(18.dp)), content = content)

// The system's own file windows

fun pickFiles(frame: Frame?, title: String, endings: List<String>, many: Boolean = true): List<File> = FileDialog(frame, title, FileDialog.LOAD).run {
  isMultipleMode = many
  setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in endings }
  // Windows ignores the filter above and reads a pattern here instead
  if (isWindows) file = endings.joinToString(";") { "*.$it" }
  isVisible = true
  files.toList()
}

fun pickTarget(frame: Frame?, title: String, name: String): File? = FileDialog(frame, title, FileDialog.SAVE).run {
  file = name
  isVisible = true
  val chosen = file ?: return null
  // Windows doesn't add the ending by itself
  File(directory, if ('.' in chosen) chosen else "$chosen.${name.substringAfterLast('.')}")
}
