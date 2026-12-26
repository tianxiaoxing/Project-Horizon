package com.droiddeck.launcher.ui

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.InputDevice
import android.view.KeyEvent
import com.droiddeck.launcher.core.AppUiPrefs

object ControllerHaptics {
    private val navKeys = setOf(
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1,
        KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2,
    )

    fun onKey(context: Context, event: KeyEvent) {
        if (event.action != KeyEvent.ACTION_DOWN || event.keyCode !in navKeys) return
        if (event.keyCode == KeyEvent.KEYCODE_BUTTON_A && event.repeatCount > 0) return
        val fromController = event.isFromSource(InputDevice.SOURCE_GAMEPAD) ||
            event.isFromSource(InputDevice.SOURCE_DPAD) || event.isFromSource(InputDevice.SOURCE_JOYSTICK)
        if (!fromController) return
        if (event.repeatCount == 0 && AppUiPrefs.y700Profile(AppUiPrefs.handheldMode(context))) {
            val pad = event.device
            if (pad != null && AppUiPrefs.y700Pad(pad)) {
                // InputDevice can report a motorless board without opening the per-device manager.
                @Suppress("DEPRECATION") val single = pad.vibrator
                val motor = if (!single.hasVibrator()) null else if (Build.VERSION.SDK_INT >= 31)
                    pad.vibratorManager.defaultVibrator else single
                if (motor?.hasVibrator() == true) {
                    val confirm = event.keyCode == KeyEvent.KEYCODE_BUTTON_A
                    val amplitude = if (motor.hasAmplitudeControl()) {
                        if (confirm) 108 else 65
                    } else VibrationEffect.DEFAULT_AMPLITUDE
                    motor.vibrate(VibrationEffect.createOneShot(if (confirm) 22L else 12L, amplitude))
                    return
                }
            }
        }
        tick(context)
    }

    fun tick(context: Context) {
        val vibrator = if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION") context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        } ?: return
        if (!vibrator.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= 29) {
            vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
        } else if (Build.VERSION.SDK_INT >= 26) {
            vibrator.vibrate(VibrationEffect.createOneShot(10, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION") vibrator.vibrate(10)
        }
    }
}
