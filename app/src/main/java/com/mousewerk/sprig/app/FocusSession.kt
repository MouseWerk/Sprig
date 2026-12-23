package com.mousewerk.sprig.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.domain.StatsUpdate
import com.mousewerk.sprig.domain.FocusRule
import com.mousewerk.sprig.domain.Grove
import com.mousewerk.sprig.domain.L
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

/** A focus session: a plant grows while the app stays open. Timestamps alone decide how it ends. */
class FocusSession(private val m: AppModel) {
  enum class Phase { SETUP, RUNNING, PAUSED, DONE, WILTED, BREAK }

  var phase by mutableStateOf(Phase.SETUP); private set
  var minutes by mutableIntStateOf(m.prefs.int(Prefs.FOCUS_MINUTES))
  var remaining by mutableDoubleStateOf(0.0); private set
  var species by mutableStateOf(Grove.Species.common.random()); private set
  var xp by mutableIntStateOf(0); private set
  /** How far it had come when it wilted: the plant stays that size. */
  private var wiltedAt by mutableFloatStateOf(0f)
  private var deadline = Instant.MAX
  private var leftAt: Instant? = null
  private var ticker: Job? = null
  private var warn: Job? = null
  /** Level ups and badges of the session that just ended. */
  var onDone: (StatsUpdate) -> Unit = {}

  /** Debug builds can shorten a session to seconds, to watch the plant grow. */
  var seconds: Int? = null
  private val total: Double get() = if (phase == Phase.BREAK) BREAK * 60.0 else (seconds ?: (minutes * 60)).toDouble()
  val progress: Float get() = when (phase) {
    Phase.SETUP -> 0f; Phase.DONE -> 1f; Phase.WILTED -> wiltedAt
    else -> (1 - remaining / total).toFloat().coerceIn(0f, 1f)
  }
  /** Shown where the timer can't be seen. */
  val line: String? get() = if (phase == Phase.RUNNING || phase == Phase.PAUSED || phase == Phase.BREAK) com.mousewerk.sprig.ui.clock(remaining) else null
  val active get() = phase == Phase.RUNNING || phase == Phase.PAUSED

  private fun left(now: Instant = Instant.now()) = Duration.between(now, deadline).toMillis() / 1000.0

  fun start() {
    phase = Phase.RUNNING
    remaining = total
    deadline = Instant.now().plusMillis((remaining * 1000).toLong())
    leftAt = null
    tick()
  }

  fun pause() { remaining = left().coerceAtLeast(0.0); phase = Phase.PAUSED; ticker?.cancel() }
  fun resume() { deadline = Instant.now().plusMillis((remaining * 1000).toLong()); leftAt = null; phase = Phase.RUNNING; tick() }
  fun rest() { phase = Phase.BREAK; remaining = total; deadline = Instant.now().plusSeconds(BREAK * 60L); tick() }

  /** Back to choosing a length, with another kind of plant. */
  fun reset() {
    ticker?.cancel()
    returned()
    phase = Phase.SETUP
    minutes = m.prefs.int(Prefs.FOCUS_MINUTES)
    species = Grove.Species.common.filter { it != species }.random()
  }

  private fun tick() {
    ticker?.cancel()
    ticker = m.scope.launch { while (phase == Phase.RUNNING || phase == Phase.BREAK) { judge(); delay(500) } }
  }

  private fun judge() {
    val now = Instant.now()
    if (phase == Phase.BREAK) {
      remaining = left(now).coerceAtLeast(0.0)
      if (remaining <= 0) reset()
      return
    }
    if (phase != Phase.RUNNING) return
    when (FocusRule.outcome(leftAt, deadline, now)) {
      FocusRule.Outcome.RUNNING -> remaining = left(now).coerceAtLeast(0.0)
      FocusRule.Outcome.WILTED -> {
        wiltedAt = (1 - Duration.between(leftAt ?: now, deadline).toMillis() / 1000.0 / total).toFloat().coerceIn(0f, 1f)
        leftAt = null
        phase = Phase.WILTED
        m.haptics.play(Haptics.Event.WILTED)
      }
      FocusRule.Outcome.DONE -> {
        remaining = 0.0
        returned()
        phase = Phase.DONE
        m.haptics.play(Haptics.Event.DONE)
        val update = m.store.recordFocus(minutes)
        xp = update.xpGained
        onDone(update)
      }
    }
  }

  /** The app went to the background. */
  fun away() {
    val now = Instant.now()
    if (phase == Phase.BREAK) {
      // A break that runs out while the phone is away gets a gentle ping
      warn?.cancel()
      warn = m.scope.launch {
        delay((left(now) * 1000).toLong().coerceAtLeast(0))
        note(Reminders.DONE_ID, "notifBreakOverTitle", "notifBreakOverBody", "notifActionStartFocus")
      }
      return
    }
    if (phase != Phase.RUNNING) return
    leftAt = now
    // Over before the grace period is: nothing to warn about
    if (left(now) <= FocusRule.GRACE.seconds) return
    note(Reminders.WILTED_ID, "liveAwayTitle", "liveAwayDetail", "notifActionBackToPlant", FocusRule.GRACE)
    warn?.cancel()
    warn = m.scope.launch {
      delay(FocusRule.GRACE.toMillis() + 300)
      judge()
      if (phase == Phase.WILTED) note(Reminders.WILTED_ID, "notifFocusWiltedTitle", "notifFocusWiltedBody", "notifActionBackToPlant")
    }
  }

  /** The app is in front again. */
  fun back() { if (leftAt != null) judge(); returned() }

  /** Forgets that the app was left, with the messages that belong to it. */
  private fun returned() {
    leftAt = null
    warn?.cancel()
    Reminders.cancel(m.context, Reminders.WILTED_ID)
    Reminders.cancel(m.context, Reminders.DONE_ID)
  }

  private fun note(id: Int, title: String, body: String, action: String, count: Duration? = null) {
    val c = m.context
    val open = Reminders.open(c, "sprig://focus")
    val b = NotificationCompat.Builder(c, Reminders.FOCUS).setContentTitle(L(title)).setContentText(L(body)).setStyle(NotificationCompat.BigTextStyle().bigText(L(body)))
      .setContentIntent(open).addAction(0, L(action), open).setOnlyAlertOnce(count == null).setPriority(NotificationCompat.PRIORITY_HIGH)
    if (count != null) b.setUsesChronometer(true).setChronometerCountDown(true).setWhen(System.currentTimeMillis() + count.toMillis()).setShowWhen(true).setTimeoutAfter(count.toMillis() + 60_000)
    Reminders.show(c, id, b)
  }

  companion object { const val BREAK = 5 }
}
