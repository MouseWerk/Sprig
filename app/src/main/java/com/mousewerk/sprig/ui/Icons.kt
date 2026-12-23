package com.mousewerk.sprig.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.graphics.vector.ImageVector

/** The icon for a symbol name both apps store (deck icons, badges). */
fun symbol(name: String): ImageVector = when (name) {
  "book", "book.fill", "text.book.closed" -> Icons.AutoMirrored.Rounded.MenuBook
  "doc.text", "doc.richtext" -> Icons.Rounded.Description
  "bookmark" -> Icons.Rounded.Bookmark
  "graduationcap" -> Icons.Rounded.School
  "books.vertical", "books.vertical.fill" -> Icons.AutoMirrored.Rounded.LibraryBooks
  "character.book.closed" -> Icons.Rounded.Translate
  "chevron.left.forwardslash.chevron.right" -> Icons.Rounded.Code
  "atom" -> Icons.Rounded.Hub
  "flask" -> Icons.Rounded.Science
  "microbe" -> Icons.Rounded.Biotech
  "function" -> Icons.Rounded.Calculate
  "globe", "globe.europe.africa" -> Icons.Rounded.Public
  "clock.arrow.circlepath" -> Icons.Rounded.History
  "music.note" -> Icons.Rounded.MusicNote
  "photo" -> Icons.Rounded.Image
  "gamecontroller" -> Icons.Rounded.SportsEsports
  "brain", "brain.fill", "brain.head.profile" -> Icons.Rounded.Psychology
  "lightbulb", "lightbulb.max" -> Icons.Rounded.Lightbulb
  "heart" -> Icons.Rounded.Favorite
  "basket", "basket.fill" -> Icons.Rounded.ShoppingBasket
  "calendar", "calendar.circle", "calendar.day.timeline.left" -> Icons.Rounded.CalendarMonth
  "calendar.badge.checkmark" -> Icons.Rounded.EventAvailable
  "calendar.badge.clock" -> Icons.Rounded.Event
  "calendar.badge.plus" -> Icons.Rounded.EditCalendar
  "camera.macro" -> Icons.Rounded.LocalFlorist
  "chart.bar", "chart.bar.fill" -> Icons.Rounded.BarChart
  "chart.line.uptrend.xyaxis" -> Icons.AutoMirrored.Rounded.TrendingUp
  "checklist", "list.bullet.clipboard" -> Icons.Rounded.Checklist
  "checkmark.circle", "checkmark.circle.fill" -> Icons.Rounded.CheckCircle
  "checkmark.seal", "checkmark.seal.fill", "seal", "seal.fill" -> Icons.Rounded.Verified
  "crown", "crown.fill", "trophy", "trophy.circle" -> Icons.Rounded.EmojiEvents
  "medal", "rosette" -> Icons.Rounded.MilitaryTech
  "laurel.leading", "laurel.trailing" -> Icons.Rounded.WorkspacePremium
  "figure.run" -> Icons.AutoMirrored.Rounded.DirectionsRun
  "figure.walk" -> Icons.AutoMirrored.Rounded.DirectionsWalk
  "flag", "flag.fill", "flag.2.crossed" -> Icons.Rounded.Flag
  "flag.checkered" -> Icons.Rounded.SportsScore
  "flame", "flame.circle", "flame.fill" -> Icons.Rounded.LocalFireDepartment
  "folder.badge.plus" -> Icons.Rounded.CreateNewFolder
  "gift" -> Icons.Rounded.CardGiftcard
  "highlighter" -> Icons.Rounded.BorderColor
  "infinity" -> Icons.Rounded.AllInclusive
  "keyboard", "keyboard.fill" -> Icons.Rounded.Keyboard
  "leaf", "leaf.fill", "leaf.circle", "leaf.arrow.triangle.circlepath" -> Icons.Rounded.Eco
  "map" -> Icons.Rounded.Map
  "mountain.2", "mountain.2.fill" -> Icons.Rounded.Landscape
  "plus.rectangle.on.rectangle", "rectangle.stack.badge.plus" -> Icons.Rounded.LibraryAdd
  "questionmark.bubble" -> Icons.AutoMirrored.Rounded.ContactSupport
  "questionmark.circle" -> Icons.AutoMirrored.Rounded.Help
  "rectangle.stack", "square.stack", "square.stack.fill" -> Icons.Rounded.Layers
  "scope", "target" -> Icons.Rounded.TrackChanges
  "sparkle", "sparkles" -> Icons.Rounded.AutoAwesome
  "speaker.wave.1" -> Icons.AutoMirrored.Rounded.VolumeMute
  "speaker.wave.2" -> Icons.AutoMirrored.Rounded.VolumeDown
  "speaker.wave.3" -> Icons.AutoMirrored.Rounded.VolumeUp
  "square.grid.2x2" -> Icons.Rounded.GridView
  "square.grid.3x3" -> Icons.Rounded.Apps
  "stopwatch", "timer", "timer.circle" -> Icons.Rounded.Timer
  "sun.and.horizon", "sun.horizon", "sunrise", "sunrise.fill" -> Icons.Rounded.WbTwilight
  "text.cursor", "character.cursor.ibeam" -> Icons.Rounded.TextFields
  "textformat.abc" -> Icons.Rounded.Abc
  "tree", "tree.circle", "tree.fill" -> Icons.Rounded.Park
  else -> when {
    name.startsWith("bolt") -> Icons.Rounded.Bolt
    name.startsWith("clock") -> Icons.Rounded.Schedule
    name.startsWith("hourglass") -> Icons.Rounded.HourglassTop
    name.startsWith("moon") -> Icons.Rounded.NightsStay
    name.startsWith("pencil") || name == "square.and.pencil" -> Icons.Rounded.Edit
    name.startsWith("snowflake") -> Icons.Rounded.AcUnit
    name.startsWith("star") -> Icons.Rounded.Star
    name.startsWith("sun") || name == "rays" -> Icons.Rounded.WbSunny
    else -> Icons.Rounded.Star
  }
}
