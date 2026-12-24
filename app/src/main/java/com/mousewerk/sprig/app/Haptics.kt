package com.mousewerk.sprig.app

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.mousewerk.sprig.data.Prefs

/** Every vibration in Sprig, in one place; silent when switched off in Settings. */
class Haptics(context: Context, private val prefs: Prefs) {
  enum class Event { FLIP, GOOD, HARD, AGAIN, THRESHOLD, RELEASE, LAND, SELECT, CORRECT, WRONG, COLLECT, DELETE, LEVEL_UP, ACHIEVEMENT, DONE, WILTED }

  private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    else @Suppress("DEPRECATION") (context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)

  fun play(e: Event) {
    val v = vibrator ?: return
    if (!prefs.bool(Prefs.HAPTICS) || !v.hasVibrator()) return
    runCatching { v.vibrate(effect(e)) }
  }

  private fun effect(e: Event): VibrationEffect {
    // The quiet ones around a swipe: the card lets go of its grade, the next one lands
    if (e == Event.RELEASE || e == Event.LAND) return if (vibrator?.hasAmplitudeControl() == true) VibrationEffect.createOneShot(8, if (e == Event.LAND) 60 else 35) else VibrationEffect.createOneShot(4, VibrationEffect.DEFAULT_AMPLITUDE)
    if (Build.VERSION.SDK_INT >= 29) when (e) {
      Event.FLIP, Event.THRESHOLD, Event.SELECT -> return VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
      Event.GOOD, Event.HARD, Event.CORRECT -> return VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
      Event.AGAIN, Event.DELETE -> return VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
      Event.WRONG, Event.WILTED -> return VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)
      else -> {}
    }
    return when (e) {
      Event.COLLECT -> VibrationEffect.createWaveform(longArrayOf(0, 12, 40, 12, 40, 12, 40, 12), -1)
      Event.ACHIEVEMENT -> VibrationEffect.createWaveform(longArrayOf(0, 18, 60, 18, 60, 24), -1)
      Event.LEVEL_UP, Event.DONE -> VibrationEffect.createWaveform(longArrayOf(0, 20, 50, 30, 50, 50), -1)
      Event.WRONG, Event.WILTED -> VibrationEffect.createWaveform(longArrayOf(0, 25, 70, 25), -1)
      else -> VibrationEffect.createOneShot(15, VibrationEffect.DEFAULT_AMPLITUDE)
    }
  }
}
