package com.mousewerk.sprig.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import com.mousewerk.sprig.R
import com.mousewerk.sprig.domain.Grade
import com.mousewerk.sprig.domain.L
import com.mousewerk.sprig.domain.number

/** One of today's cards on the home screen: a tap turns it, then it can be answered right there. */
class CardWidget : AppWidgetProvider() {
  override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = update(context)

  override fun onReceive(context: Context, intent: Intent) {
    val uid = intent.data?.getQueryParameter("uid")
    if (uid == null || !context.sprigReady) { super.onReceive(context, intent); return }
    val seen = context.getSharedPreferences("cardWidget", Context.MODE_PRIVATE)
    when (intent.action) {
      TURN -> seen.edit().putString("turned", if (seen.getString("turned", null) == uid) null else uid).apply()
      ANSWER -> {
        // A second tap on the same card changes nothing
        if (seen.getString("turned", null) != uid) return
        seen.edit().remove("turned").apply()
        val grade = intent.data?.getQueryParameter("grade")?.toIntOrNull() ?: return
        context.sprig.store.answerInWidget(uid, grade)
        TodayWidget.update(context)
      }
      else -> return
    }
    update(context)
  }

  companion object {
    private const val TURN = "com.mousewerk.sprig.CARD_TURN"
    private const val ANSWER = "com.mousewerk.sprig.CARD_ANSWER"

    fun update(c: Context) {
      val m = AppWidgetManager.getInstance(c) ?: return
      val ids = m.getAppWidgetIds(ComponentName(c, CardWidget::class.java))
      if (ids.isEmpty() || !c.sprigReady) return
      m.updateAppWidget(ids, view(c))
    }

    private fun send(c: Context, action: String, uid: String, grade: Int = 0): PendingIntent = PendingIntent.getBroadcast(c, 0,
      Intent(action, Uri.Builder().scheme("sprig").authority("card").appendQueryParameter("uid", uid).appendQueryParameter("grade", "$grade").build(), c, CardWidget::class.java),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun view(c: Context): RemoteViews {
      val (card, due) = c.sprig.store.widgetCard()
      val turned = card != null && c.getSharedPreferences("cardWidget", Context.MODE_PRIVATE).getString("turned", null) == card.uid
      val v = RemoteViews(c.packageName, R.layout.widget_card)
      v.setOnClickPendingIntent(android.R.id.background, Reminders.open(c, if (due > 0) Reminders.TODAY else "sprig://home"))
      v.setTextViewText(R.id.title, card?.deck ?: "Sprig")
      v.setTextViewText(R.id.count, if (due > 0) number(due) else "")
      v.setTextViewText(R.id.front, card?.front ?: "")
      v.setViewVisibility(R.id.front, if (turned) View.VISIBLE else View.GONE)
      v.setTextViewText(R.id.text, if (card == null) L(if (due > 0) "widgetCardMore" else "swipeAllCaughtUp") else if (turned) card.back else card.front)
      v.setViewVisibility(R.id.show, if (card != null && !turned) View.VISIBLE else View.GONE)
      v.setViewVisibility(R.id.answers, if (turned) View.VISIBLE else View.GONE)
      if (card == null) return v
      v.setTextViewText(R.id.show, L("widgetCardShow"))
      val turn = send(c, TURN, card.uid)
      v.setOnClickPendingIntent(R.id.show, turn)
      v.setOnClickPendingIntent(R.id.middle, turn)
      for ((id, label, grade) in listOf(Triple(R.id.again, "swipeAgain", Grade.AGAIN), Triple(R.id.hard, "swipeHard", Grade.HARD), Triple(R.id.good, "swipeGood", Grade.GOOD))) {
        v.setTextViewText(id, L(label))
        v.setOnClickPendingIntent(id, send(c, ANSWER, card.uid, grade))
      }
      return v
    }
  }
}
