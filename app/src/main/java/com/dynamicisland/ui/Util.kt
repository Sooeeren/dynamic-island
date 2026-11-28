package com.dynamicisland.ui

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object Palette {
    val WHITE = Color.WHITE
    val SECONDARY = 0x99FFFFFF.toInt()
    val TRACK = 0x33FFFFFF
    val GREEN = 0xFF30D158.toInt()
    val YELLOW = 0xFFFFD60A.toInt()
    val RED = 0xFFFF453A.toInt()
    val ORANGE = 0xFFFF9F0A.toInt()
    val BLUE = 0xFF0A84FF.toInt()
    val PURPLE = 0xFFBF5AF2.toInt()
}

/** Colours that follow the chosen island style (black, or Material You from the wallpaper). */
object IslandTheme {
    var pill = Color.BLACK
        private set
    var accent = Palette.BLUE
        private set

    fun apply(ctx: Context, prefs: com.dynamicisland.Prefs) {
        val my = Build.VERSION.SDK_INT >= 31
        pill = when (prefs.style) {
            com.dynamicisland.IslandStyle.MATERIAL_YOU -> if (my) ctx.getColor(android.R.color.system_accent2_900) else Color.BLACK
            com.dynamicisland.IslandStyle.CUSTOM -> prefs.customColor
            com.dynamicisland.IslandStyle.BLACK -> Color.BLACK
        }
        accent = when {
            prefs.accent != 0 -> prefs.accent
            prefs.style == com.dynamicisland.IslandStyle.MATERIAL_YOU && my -> ctx.getColor(android.R.color.system_accent1_200)
            else -> Palette.WHITE
        }
    }
}

fun Context.dp(v: Number): Float = v.toFloat() * resources.displayMetrics.density
fun Context.dpi(v: Number): Int = dp(v).roundToInt()

fun Context.icon(res: Int, tint: Int? = null): Drawable =
    getDrawable(res)!!.mutate().also { d -> if (tint != null) d.setTint(tint) }

fun Context.appIcon(pkg: String?): Drawable? =
    pkg?.let { runCatching { packageManager.getApplicationIcon(it) }.getOrNull() }

fun Context.appLabel(pkg: String?): String? = pkg?.let {
    runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(it, 0)).toString() }.getOrNull()
}

fun Context.text(sizeSp: Float, color: Int = Palette.WHITE, weight: Int = 400, lines: Int = 1): TextView =
    TextView(this).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = Typeface.create(Typeface.DEFAULT, weight, false)
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
    }

fun Context.startSafely(intent: Intent): Boolean = try {
    startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: Exception) {
    Log.w("Island", "Could not start $intent", e)
    false
}

/** Sends a PendingIntent created by another app, allowing it to open an activity from the island. */
fun PendingIntent.sendSafely(): Boolean = try {
    if (Build.VERSION.SDK_INT >= 34) {
        val opts = ActivityOptions.makeBasic()
        @Suppress("DEPRECATION")
        opts.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        send(null, 0, null, null, null, null, opts.toBundle())
    } else {
        send()
    }
    true
} catch (e: Exception) {
    Log.w("Island", "PendingIntent failed", e)
    false
}

fun Context.registerReceiverCompat(receiver: BroadcastReceiver, filter: IntentFilter): Intent? =
    if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
    else registerReceiver(receiver, filter)

fun formatDuration(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60)
    else "%d:%02d".format(s / 60, s % 60)
}

/** Picks a vivid colour from album art that still reads well on black. */
fun accentFrom(bmp: Bitmap?): Int {
    if (bmp == null || bmp.isRecycled) return Palette.WHITE
    return try {
        val src = if (bmp.config == Bitmap.Config.HARDWARE) bmp.copy(Bitmap.Config.ARGB_8888, false) else bmp
        val small = Bitmap.createScaledBitmap(src, 24, 24, true)
        val hsv = FloatArray(3)
        var best = Palette.WHITE
        var bestScore = 0f
        for (y in 0 until small.height) for (x in 0 until small.width) {
            val c = small.getPixel(x, y)
            Color.colorToHSV(c, hsv)
            val score = hsv[1] * hsv[2] * (if (hsv[2] < 0.35f) 0.2f else 1f)
            if (score > bestScore) { bestScore = score; best = c }
        }
        if (bestScore < 0.15f) return Palette.WHITE
        Color.colorToHSV(best, hsv)
        hsv[1] = min(hsv[1], 0.8f)
        hsv[2] = max(hsv[2], 0.9f)
        Color.HSVToColor(hsv)
    } catch (e: Exception) {
        Palette.WHITE
    }
}
