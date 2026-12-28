package com.mousewerk.sprig.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Sprig's palette: calm neutrals with Sprig green as the only accent. */
@Immutable
class Palette(val dark: Boolean) {
  private fun c(light: Long, night: Long) = Color((if (dark) night else light) or 0xFF000000)

  val sprig = c(0x2E5C4E, 0x7CC4A8)
  val onSprig = c(0xFFFFFF, 0x00140D)
  val sprigFill = c(0xE3EEE9, 0x1E3029)
  val leaf = c(0x5E9A82, 0x4E8C74)
  val leafPale = c(0x9CC4B3, 0x3C6656)
  val deepPale = c(0x5F8A7B, 0x5E9883)
  val shade = c(0xC7DDD3, 0x2B473C)
  val bloom = c(0xE2A0B1, 0xD893A6)
  val bloomPale = c(0xF7DFE5, 0x4B3139)
  val emberPale = c(0xF6DDD3, 0x4C3027)
  val cloud = if (dark) Color.White.copy(alpha = 0.07f) else Color.White.copy(alpha = 0.8f)
  val snow = c(0xFFFFFF, 0xE6ECF0)
  /** The feed's pages, top to bottom: each its own quiet tone, so a swipe is seen to move. */
  val feed = listOf(
    listOf(c(0xE3EEE9, 0x182822), c(0xCCE1D8, 0x0C1512)), listOf(c(0xE3EBF3, 0x18222D), c(0xCEDCEA, 0x0C1218)),
    listOf(c(0xF6E7EB, 0x2C1D22), c(0xEBD2DA, 0x170F12)), listOf(c(0xE0EEF0, 0x14272A), c(0xC8DFE3, 0x0A1517)),
    listOf(c(0xEBE8F4, 0x221F2F), c(0xD9D4EA, 0x121019)))
  val screen = c(0xF2F4F3, 0x000000)
  val surface = c(0xFFFFFF, 0x1A1D1B)
  val raised = c(0xFFFFFF, 0x252927)
  val fill = c(0xE7EAE8, 0x2C302E)
  val track = c(0xC5CCC8, 0x444A47)
  val line = c(0xE1E5E3, 0x303532)
  val text = c(0x111513, 0xF1F4F2)
  val subtle = c(0x565B58, 0xB0B5B2)
  val highlight = c(0xCDE9DD, 0x2F5E4E)
  val danger = c(0xC00014, 0xFF7A73)
  val onDanger = c(0xFFFFFF, 0x2A0003)
  val streak = c(0xC93400, 0xFF8F5A)
  val info = c(0x0063CC, 0x64D2FF)
  /** The Hard grade, the only yellow in the app. */
  val hard = c(0x8F6200, 0xFFD60A)
  val hardSolid = c(0xFFCC00, 0xFFD60A)
  val onHard = c(0x332700, 0x332700)
  val hardFill = c(0xFFEDA3, 0x3F3500)
  val heat = listOf(fill, c(0xCFE3DA, 0x1E3029), c(0x9CC7B5, 0x2F5546), c(0x5E9C86, 0x4E8A74), c(0x2E5C4E, 0x7CC4A8))
}

val LightPalette = Palette(false)
val DarkPalette = Palette(true)
private val LocalPalette = staticCompositionLocalOf { LightPalette }

/** The palette of the current theme. */
val C: Palette @Composable get() = LocalPalette.current

/** Text styles, one scale for the whole app. */
object T {
  private fun s(size: Int, line: Int, w: FontWeight = FontWeight.Normal) = TextStyle(fontSize = size.sp, lineHeight = line.sp, fontWeight = w)
  val hero = s(34, 40, FontWeight.Bold)
  val large = s(30, 37, FontWeight.Bold)
  val title = s(26, 33, FontWeight.Bold)
  val title2 = s(22, 29, FontWeight.Bold)
  val title3 = s(19, 26, FontWeight.SemiBold)
  val head = s(17, 23, FontWeight.SemiBold)
  val body = s(16, 23)
  val bodyBold = s(16, 23, FontWeight.SemiBold)
  val sub = s(14, 20)
  val subBold = s(14, 20, FontWeight.SemiBold)
  val foot = s(13, 18)
  val footBold = s(13, 18, FontWeight.SemiBold)
  val small = s(12, 16)
  val smallBold = s(12, 16, FontWeight.SemiBold)
}

object Dim {
  val card = 26.dp
  val gutter = 16.dp
  val readable = 720.dp
  val grid = 1120.dp
  /** From this width on, screens may show two columns. */
  val wide = 700.dp
}

@Composable
fun SprigTheme(theme: String, content: @Composable () -> Unit) {
  val dark = when (theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
  val p = if (dark) DarkPalette else LightPalette
  val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
    primary = p.sprig, onPrimary = p.onSprig, primaryContainer = p.sprigFill, onPrimaryContainer = p.sprig, inversePrimary = p.leafPale,
    secondary = p.sprig, onSecondary = p.onSprig, secondaryContainer = p.sprigFill, onSecondaryContainer = p.sprig,
    tertiary = p.sprig, onTertiary = p.onSprig, tertiaryContainer = p.sprigFill, onTertiaryContainer = p.sprig,
    background = p.screen, onBackground = p.text, surface = p.screen, onSurface = p.text, surfaceVariant = p.fill, onSurfaceVariant = p.subtle, surfaceTint = p.sprig,
    error = p.danger, onError = p.onDanger, errorContainer = p.danger.copy(alpha = 0.12f), onErrorContainer = p.danger,
    outline = p.subtle.copy(alpha = 0.55f), outlineVariant = p.line,
    surfaceBright = p.surface, surfaceDim = p.screen, surfaceContainerLowest = p.surface, surfaceContainerLow = p.surface, surfaceContainer = p.surface,
    surfaceContainerHigh = p.raised, surfaceContainerHighest = p.fill,
  )
  val type = Typography(headlineLarge = T.large, headlineMedium = T.title, headlineSmall = T.title2, titleLarge = T.title3, titleMedium = T.head, titleSmall = T.subBold,
    bodyLarge = T.body, bodyMedium = T.sub, bodySmall = T.foot, labelLarge = T.subBold, labelMedium = T.smallBold, labelSmall = T.small)
  CompositionLocalProvider(LocalPalette provides p) {
    MaterialTheme(scheme, shapes = Shapes(RoundedCornerShape(8.dp), RoundedCornerShape(12.dp), RoundedCornerShape(18.dp), RoundedCornerShape(24.dp), RoundedCornerShape(28.dp)), typography = type, content = content)
  }
}
