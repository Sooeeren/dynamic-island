package com.dynamicisland.sources

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.provider.Settings
import com.dynamicisland.ui.startSafely
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Brightness, volume, flashlight strength, ringer and system actions used by the quick-controls panel. */
class DeviceControls(private val service: AccessibilityService, handler: Handler) {
    private val ctx = service
    private val cr = ctx.contentResolver
    private val am = ctx.getSystemService(AudioManager::class.java)
    private val cm = ctx.getSystemService(CameraManager::class.java)

    /** Back camera with a flash unit, and how many strength steps it supports (1 = on/off only). */
    private val torchId: String? = runCatching {
        cm.cameraIdList.firstOrNull { id ->
            val ch = cm.getCameraCharacteristics(id)
            ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        }
    }.getOrNull()
    val torchMaxLevel: Int = torchId?.let { id ->
        if (Build.VERSION.SDK_INT >= 33) {
            runCatching { cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) }
                .getOrNull() ?: 1
        } else 1
    } ?: 1
    val hasTorch get() = torchId != null

    var torchOn = false
        private set
    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == torchId) torchOn = enabled
        }
    }

    init {
        runCatching { cm.registerTorchCallback(torchCallback, handler) }
    }

    fun release() {
        runCatching { cm.unregisterTorchCallback(torchCallback) }
    }

    // ---- brightness (needs "Modify system settings") ---------------------------------------

    val canWriteSettings: Boolean get() = Settings.System.canWrite(ctx)

    fun requestWriteSettings() {
        ctx.startSafely(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}")))
    }

    /** 0..1 on a perceptual (square-root) scale, so the slider feels even. */
    var brightness: Float
        get() = sqrt(Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f)
        set(v) {
            if (!canWriteSettings) return
            runCatching {
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, (v * v * 255).roundToInt().coerceIn(1, 255))
            }
        }

    // ---- media volume -----------------------------------------------------------------------

    var volume: Float
        get() = am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        set(v) {
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, (v * max).roundToInt().coerceIn(0, max), 0) }
        }

    // ---- flashlight -------------------------------------------------------------------------

    val torchLevel: Float
        get() {
            val id = torchId
            if (!torchOn || id == null) return 0f
            if (Build.VERSION.SDK_INT >= 33 && torchMaxLevel > 1) {
                return runCatching { cm.getTorchStrengthLevel(id).toFloat() / torchMaxLevel }.getOrDefault(1f)
            }
            return 1f
        }

    fun setTorchLevel(v: Float) {
        val id = torchId ?: return
        runCatching {
            when {
                v < 0.04f -> cm.setTorchMode(id, false)
                Build.VERSION.SDK_INT >= 33 && torchMaxLevel > 1 ->
                    cm.turnOnTorchWithStrengthLevel(id, (v * torchMaxLevel).roundToInt().coerceIn(1, torchMaxLevel))
                else -> cm.setTorchMode(id, true)
            }
        }
    }

    fun toggleTorch() {
        val id = torchId ?: return
        runCatching { cm.setTorchMode(id, !torchOn) }
    }

    // ---- ringer -----------------------------------------------------------------------------

    val ringerMode: Int get() = am.ringerMode

    /** Ring → vibrate → silent → ring. Silent needs Do Not Disturb access on some phones; skipped if refused. */
    fun cycleRinger(): Int {
        val next = when (am.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
            AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        try {
            am.ringerMode = next
        } catch (e: SecurityException) {
            runCatching { am.ringerMode = AudioManager.RINGER_MODE_NORMAL }
        }
        return am.ringerMode
    }

    // ---- system actions (provided by the accessibility service) ----------------------------

    fun global(action: Int): Boolean = service.performGlobalAction(action)
}
