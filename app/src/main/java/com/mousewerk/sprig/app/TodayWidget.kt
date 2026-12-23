package com.mousewerk.sprig.app

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.mousewerk.sprig.MainActivity
import com.mousewerk.sprig.R
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.number
import java.time.Instant

/**
 * Today on the home screen. Android asks for it every half hour, and each
 * time the numbers are worked out for that moment: a new day shows the right
 * cards and streak even when Sprig wasn't opened.
 */
class TodayWidget : AppWidgetProvider() {
  override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = ids.forEach { show(context, manager, it) }
  override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = show(context, manager, id)

  companion object {
    fun update(c: Context) {
      val m = AppWidgetManager.getInstance(c) ?: return
      m.getAppWidgetIds(ComponentName(c, TodayWidget::class.java)).forEach { show(c, m, it) }
    }

    private fun show(c: Context, m: AppWidgetManager, id: Int) {
      if (!c.sprigReady) return
      if (Build.VERSION.SDK_INT >= 31) {
        m.updateAppWidget(id, RemoteViews(mapOf(SizeF(100f, 90f) to view(c, 0), SizeF(140f, 220f) to view(c, 2), SizeF(140f, 290f) to view(c, 3))))
      } else {
        val high = m.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
        m.updateAppWidget(id, view(c, if (high >= 290) 3 else if (high >= 220) 2 else 0))
      }
    }

    private fun view(c: Context, rows: Int): RemoteViews {
      val store = c.sprig.store
      val now = Instant.now()
      val plan = store.todayPlan(now)
      val streak = store.stats.liveStreak(now)
      val v = RemoteViews(c.packageName, R.layout.widget_today)
      v.setTextViewText(R.id.title, L("homeSectionToday"))
      v.setTextViewText(R.id.streak, if (streak > 0) "$streak" else "")
      v.setContentDescription(R.id.streak, if (streak > 0) L(if (streak == 1) "statsDayOne" else "statsDayMany", "n" to streak) else null)
      v.setCompound(R.id.streak, streak > 0)
      val empty = store.decks.isEmpty()
      v.setTextViewText(R.id.count, if (plan.total > 0) number(plan.total) else L(if (empty) "widgetEmptyTitle" else "widgetAllCaughtUp"))
      v.setTextViewTextSize(R.id.count, android.util.TypedValue.COMPLEX_UNIT_SP, if (plan.total > 0) 34f else 19f)
      v.setTextViewText(R.id.line, if (empty) L("widgetNoDecks") else if (plan.total > 0) plan.subtitle else "")
      v.setViewVisibility(R.id.line, if (rows > 0 && plan.total > 0 || !empty && plan.total == 0) View.GONE else View.VISIBLE)
      v.setTextViewText(R.id.button, L(if (plan.total > 0) "notifActionStudyNow" else "widgetOpen"))
      val go = Reminders.open(c, if (plan.total > 0) Reminders.TODAY else "sprig://home")
      v.setOnClickPendingIntent(R.id.button, go)
      v.setOnClickPendingIntent(android.R.id.background, go)
      val due = store.dueOn(now)
      val decks = store.decks.filter { (due[it.id] ?: 0) > 0 }.sortedByDescending { due[it.id] }
      val ids = listOf(Triple(R.id.deck1, R.id.name1, R.id.due1), Triple(R.id.deck2, R.id.name2, R.id.due2), Triple(R.id.deck3, R.id.name3, R.id.due3))
      ids.forEachIndexed { i, (row, name, count) ->
        val deck = decks.getOrNull(i).takeIf { i < rows }
        v.setViewVisibility(row, if (deck == null) View.GONE else View.VISIBLE)
        if (deck == null) return@forEachIndexed
        v.setTextViewText(name, deck.name)
        v.setTextViewText(count, number(due[deck.id] ?: 0))
        v.setOnClickPendingIntent(row, Reminders.open(c, "sprig://study?deckId=${deck.id}"))
      }
      return v
    }

    private fun RemoteViews.setCompound(id: Int, on: Boolean) = setTextViewCompoundDrawablesRelative(id, if (on) R.drawable.ic_flame else 0, 0, 0, 0)
  }
}

/** Long press on the app icon. */
object Shortcuts {
  private var last = ""

  fun update(c: Context, m: AppModel) {
    val reading = m.store.documents.filter { it.lastReadAt != null }.maxByOrNull { it.lastReadAt!! }
    val all = buildList {
      add(listOf("study", L("shortcutStudy"), Reminders.TODAY, R.drawable.ic_card))
      add(listOf("focus", L("shortcutFocus"), "sprig://focus", R.drawable.ic_leaf))
      if (reading != null) add(listOf("read", reading.name, "sprig://read?id=${reading.id}", R.drawable.ic_book))
      add(listOf("import", L("shortcutImport"), "sprig://import", R.drawable.ic_import))
    }
    if (all.toString() == last) return
    last = all.toString()
    runCatching {
      ShortcutManagerCompat.setDynamicShortcuts(c, all.map { (id, label, link, icon) ->
        ShortcutInfoCompat.Builder(c, id as String).setShortLabel(label as String).setLongLabel(label)
          .setIcon(IconCompat.createWithResource(c, icon as Int).setTint(0xFF2E5C4E.toInt()))
          .setIntent(Intent(Intent.ACTION_VIEW, Uri.parse(link as String), c, MainActivity::class.java)).build()
      })
    }
  }
}
