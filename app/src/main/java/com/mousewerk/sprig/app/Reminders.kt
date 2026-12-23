package com.mousewerk.sprig.app

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.mousewerk.sprig.MainActivity
import com.mousewerk.sprig.R
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.domain.L
import java.time.LocalDateTime
import java.time.ZoneId

/** The daily study reminder and the focus timer's messages. */
object Reminders {
  const val DAILY = "reminders"
  const val FOCUS = "focus"
  const val SOUND = "sound"
  private const val DAILY_ID = 1
  const val WILTED_ID = 2
  const val DONE_ID = 3
  const val TODAY = "sprig://study?today=1"

  fun channels(c: Context) {
    val m = c.getSystemService(NotificationManager::class.java)
    m.createNotificationChannel(NotificationChannel(DAILY, L("notifChannelName"), NotificationManager.IMPORTANCE_DEFAULT))
    m.createNotificationChannel(NotificationChannel(FOCUS, L("notifChannelFocusName"), NotificationManager.IMPORTANCE_HIGH))
    m.createNotificationChannel(NotificationChannel(SOUND, L("audio"), NotificationManager.IMPORTANCE_LOW))
  }

  /** Whether Android lets Sprig show notifications at all. */
  fun allowed(c: Context) = NotificationManagerCompat.from(c).areNotificationsEnabled() &&
    (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

  /** Today at the hour, or tomorrow if that has passed or you've already studied. */
  fun next(hour: Int, studiedToday: Boolean, now: LocalDateTime): LocalDateTime {
    val today = now.toLocalDate().atTime(hour.coerceIn(0, 23), 0)
    return if (studiedToday || !today.isAfter(now)) today.plusDays(1) else today
  }

  fun schedule(c: Context, m: AppModel) {
    val alarms = c.getSystemService(AlarmManager::class.java)
    val intent = alarm(c, "daily")
    if (!m.prefs.bool(Prefs.REMINDER_ON)) { alarms.cancel(intent); alarms.cancel(alarm(c, "snooze")); return }
    val studied = m.store.stats.reviews() > 0
    if (studied) { alarms.cancel(alarm(c, "snooze")); NotificationManagerCompat.from(c).cancel(DAILY_ID) }
    val at = next(m.prefs.int(Prefs.REMINDER_HOUR), studied, LocalDateTime.now())
    alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), intent)
  }

  private fun alarm(c: Context, kind: String) = PendingIntent.getBroadcast(c, kind.hashCode(), Intent(c, ReminderReceiver::class.java).setAction(kind), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

  fun open(c: Context, link: String): PendingIntent = PendingIntent.getActivity(c, link.hashCode(),
    Intent(Intent.ACTION_VIEW, Uri.parse(link), c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

  internal fun fired(c: Context, action: String?) {
    if (!c.sprigReady) return
    val m = c.sprig
    when (action) {
      "later" -> {
        NotificationManagerCompat.from(c).cancel(DAILY_ID)
        c.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 3_600_000, alarm(c, "snooze"))
      }
      "daily", "snooze" -> {
        if (m.prefs.bool(Prefs.REMINDER_ON) && m.store.stats.reviews() == 0) show(c, DAILY_ID, NotificationCompat.Builder(c, DAILY)
          .setContentTitle(L("notifStreakTitle")).setContentText(L("notifStreakBody")).setStyle(NotificationCompat.BigTextStyle().bigText(L("notifStreakBody")))
          .setContentIntent(open(c, TODAY)).addAction(0, L("notifActionStudyNow"), open(c, TODAY)).addAction(0, L("notifActionSnooze"), alarm(c, "later")))
        schedule(c, m)
      }
      // Restart, new time zone or clock, a new app version
      else -> { m.store.dayMayHaveChanged(); m.refreshOutside() }
    }
  }

  @Suppress("MissingPermission")
  fun show(c: Context, id: Int, b: NotificationCompat.Builder) {
    if (allowed(c)) NotificationManagerCompat.from(c).notify(id, b.setSmallIcon(R.drawable.ic_leaf).setColor(0xFF2E5C4E.toInt()).setAutoCancel(true).build())
  }

  fun cancel(c: Context, id: Int) = NotificationManagerCompat.from(c).cancel(id)
}

class ReminderReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) = Reminders.fired(context, intent.action)
}
