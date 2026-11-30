package com.dynamicisland.ui

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.dynamicisland.IslandActivity
import com.dynamicisland.IslandController
import com.dynamicisland.MainActivity
import com.dynamicisland.R
import com.dynamicisland.sources.DeviceControls

private const val MATCH = -1
private const val WRAP = -2

/** Small circular progress ring for compact mode. */
class RingView(context: Context) : View(context) {
    var fraction: Float? = 0f
        set(v) { field = v; invalidate() }
    var color = Palette.WHITE
        set(v) { field = v; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val r = RectF()

    override fun onDraw(canvas: Canvas) {
        val sw = width * 0.16f
        paint.strokeWidth = sw
        r.set(sw / 2, sw / 2, width - sw / 2, height - sw / 2)
        paint.color = Palette.TRACK
        canvas.drawOval(r, paint)
        paint.color = color
        val f = fraction
        if (f == null) {
            // Indeterminate: a spinning arc.
            val start = (SystemClock.uptimeMillis() % 1000) / 1000f * 360f
            canvas.drawArc(r, start, 90f, false, paint)
            postInvalidateOnAnimation()
        } else {
            canvas.drawArc(r, -90f, 360f * f, false, paint)
        }
    }
}

internal fun Context.chronometer(sizeSp: Float, color: Int) = Chronometer(this).apply {
    textSize = sizeSp
    setTextColor(color)
    includeFontPadding = false
    typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 600, false)
    fontFeatureSettings = "tnum"
}

/** Converts a wall-clock time into the elapsedRealtime base a Chronometer wants. */
private fun elapsedBase(wallClock: Long) = SystemClock.elapsedRealtime() + (wallClock - System.currentTimeMillis())

// ---- Downloads / progress -------------------------------------------------------------------

class ProgressCard(ctx: Context) : Card(ctx) {
    private var data: IslandActivity.Progress? = null
    override val compactSideDp get() = 34f
    override val expandedHeightDp get() = 62f

    private val smallIcon = leading(RoundedImageView(ctx, ctx.dp(5)), 20, 20)
    private val ring = trailing(RingView(ctx), 18, 18)
    override val compactLeft: View get() = smallIcon
    override val compactRight: View get() = ring

    private val bigIcon = RoundedImageView(ctx, ctx.dp(9))
    private val title = ctx.text(15f, Palette.WHITE, 600)
    private val sub = ctx.text(13f, Palette.SECONDARY)
    private val pct = ctx.text(15f, Palette.WHITE, 600)
    private val bar = ProgressLine(ctx)

    override val expanded: View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(standardRow(bigIcon, 38, title, sub, pct), lp(MATCH, WRAP))
        addView(bar, lp(MATCH, 10, top = 10))
    }

    override fun bind(a: IslandActivity) {
        val p = a as IslandActivity.Progress
        data = p
        val icon = p.appIcon ?: ctx.icon(R.drawable.ic_download, Palette.WHITE)
        smallIcon.setImageDrawable(icon)
        bigIcon.setImageDrawable(icon.constantState?.newDrawable()?.mutate() ?: icon)
        ring.fraction = p.fraction
        ring.color = accent(IslandTheme.accent)
        bar.color = accent(IslandTheme.accent)
        bar.fraction = p.fraction ?: 0f
        title.text = p.title
        sub.text = p.text
        sub.visibility = if (p.text.isBlank()) View.GONE else View.VISIBLE
        pct.text = p.fraction?.let { "${(it * 100).toInt()}%" } ?: ""
    }

    override fun minimalIcon(): Drawable? = data?.appIcon ?: ctx.icon(R.drawable.ic_download, accent(Palette.WHITE))
    override fun open(): Boolean = data?.contentIntent?.sendSafely() ?: false
}

// ---- Timers & stopwatches -------------------------------------------------------------------

class TimerCard(ctx: Context) : Card(ctx) {
    private var data: IslandActivity.Timer? = null
    override val compactSideDp get() = 46f
    override val expandedHeightDp get() = 52f

    private val smallTime = ctx.chronometer(13f, Palette.ORANGE)
    override val compactLeft: View = leading(iconView(R.drawable.ic_timer, Palette.ORANGE), 18, 18)
    override val compactRight: View = trailing(smallTime, WRAP, WRAP)

    private val title = ctx.text(13f, Palette.SECONDARY)
    private val bigTime = ctx.chronometer(24f, Palette.ORANGE)
    private val actions = row()
    override val expanded: View = row().apply {
        addView(ctx.iconDisc(R.drawable.ic_timer, Palette.ORANGE), lp(40, 40))
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(bigTime, lp(WRAP, WRAP, top = 2))
        }, lp(0, WRAP, 1f, start = 12, end = 8))
        addView(actions, lp(WRAP, WRAP))
    }

    override fun bind(a: IslandActivity) {
        val t = a as IslandActivity.Timer
        data = t
        for (c in listOf(smallTime, bigTime)) {
            c.isCountDown = t.countDown
            c.base = elapsedBase(t.base)
            c.start()
        }
        title.text = t.title
        val c = accent(Palette.ORANGE)
        smallTime.setTextColor(c); bigTime.setTextColor(c)
        (compactLeft as ImageView).setColorFilter(c)
        actions.removeAllViews()
        t.actions.take(2).forEachIndexed { i, act ->
            actions.addView(ctx.pillButton(act.title, c, (c and 0x00FFFFFF) or 0x33000000) { act.intent?.sendSafely() },
                lp(WRAP, WRAP, start = if (i > 0) 8 else 0))
        }
    }

    override fun minimalIcon(): Drawable = ctx.icon(R.drawable.ic_timer, accent(Palette.ORANGE))
    override fun open(): Boolean = data?.contentIntent?.sendSafely() ?: false
}

// ---- Navigation -----------------------------------------------------------------------------

class NavigationCard(ctx: Context) : Card(ctx) {
    private var data: IslandActivity.Navigation? = null
    override val compactSideDp get() = 58f
    override val expandedHeightDp get() = 58f

    private val smallIcon = leading(ImageView(ctx), 20, 20)
    private val smallText = trailing(ctx.text(13f, Palette.WHITE, 600), WRAP, WRAP)
    override val compactLeft: View get() = smallIcon
    override val compactRight: View get() = smallText

    private val bigIcon = ImageView(ctx)
    private val instruction = ctx.text(20f, Palette.WHITE, 700)
    private val detail = ctx.text(14f, Palette.SECONDARY, lines = 2)
    override val expanded: View = standardRow(bigIcon, 46, instruction, detail, null)

    override fun bind(a: IslandActivity) {
        val n = a as IslandActivity.Navigation
        data = n
        val icon = n.icon ?: ctx.icon(R.drawable.ic_navigation, Palette.BLUE)
        smallIcon.setImageDrawable(icon)
        bigIcon.setImageDrawable(icon.constantState?.newDrawable()?.mutate() ?: icon)
        smallText.text = n.instruction
        instruction.text = n.instruction
        detail.text = n.detail
        detail.visibility = if (n.detail.isBlank()) View.GONE else View.VISIBLE
    }

    override fun minimalIcon(): Drawable? = data?.icon?.constantState?.newDrawable()?.mutate() ?: ctx.icon(R.drawable.ic_navigation, Palette.BLUE)
    override fun open(): Boolean = data?.contentIntent?.sendSafely() ?: false
}

// ---- Camera / mic in use --------------------------------------------------------------------

class PrivacyCard(ctx: Context) : Card(ctx) {
    override val compactSideDp get() = 30f
    override val expandedHeightDp get() = 40f

    private val left = leading(ImageView(ctx), 18, 18)
    private val right = trailing(ImageView(ctx), 18, 18)
    override val compactLeft: View get() = left
    override val compactRight: View get() = right

    private val label = ctx.text(15f, Palette.WHITE, 600)
    private val disc = FrameLayout(ctx)
    override val expanded: View = row().apply {
        addView(disc, lp(36, 36))
        addView(label, lp(0, WRAP, 1f, start = 12))
    }

    override fun bind(a: IslandActivity) {
        val p = a as IslandActivity.Privacy
        this.cam = p.camera
        val cam = ctx.icon(R.drawable.ic_camera, Palette.GREEN)
        val mic = ctx.icon(R.drawable.ic_mic, Palette.ORANGE)
        left.setImageDrawable(if (p.camera) cam else mic)
        right.setImageDrawable(if (p.camera && p.mic) mic else null)
        right.visibility = if (p.camera && p.mic) View.VISIBLE else View.INVISIBLE
        label.text = when {
            p.camera && p.mic -> "Camera and microphone in use"
            p.camera -> "Camera in use"
            else -> "Microphone in use"
        }
        disc.removeAllViews()
        disc.addView(ctx.iconDisc(if (p.camera) R.drawable.ic_camera else R.drawable.ic_mic,
            if (p.camera) Palette.GREEN else Palette.ORANGE, 36), FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private var cam = true
    override fun minimalIcon(): Drawable = if (cam) ctx.icon(R.drawable.ic_camera, Palette.GREEN) else ctx.icon(R.drawable.ic_mic, Palette.ORANGE)
    override fun open() = ctx.startSafely(Intent("android.intent.action.REVIEW_PERMISSION_USAGE"))
}

// ---- Volume HUD -----------------------------------------------------------------------------

class VolumeCard(ctx: Context) : Card(ctx) {
    override val compactSideDp get() = 58f
    private val volIcon = leading(iconView(R.drawable.ic_volume, Palette.WHITE), 18, 18)
    private val bar = trailing(ProgressLine(ctx), 62, 16)
    override val compactLeft: View get() = volIcon
    override val compactRight: View get() = bar
    override val expanded: View by lazy { View(ctx) }

    fun setLevel(f: Float) {
        bar.color = IslandTheme.accent
        bar.fraction = f
        volIcon.alpha = if (f <= 0f) 0.4f else 1f
    }
}

// ---- Quick controls panel -------------------------------------------------------------------

class QuickControlsCard(ctx: Context, private val ctl: IslandController, private val dev: DeviceControls) : Card(ctx) {
    override val expandedHeightDp get() = if (dev.hasTorch) 204f else 154f

    override val compactLeft: View by lazy { View(ctx) }
    override val compactRight: View by lazy { View(ctx) }

    private val brightness = PillSlider(ctx, R.drawable.ic_brightness)
    private val volume = PillSlider(ctx, R.drawable.ic_volume)
    private val torch = PillSlider(ctx, R.drawable.ic_flashlight)
    private val ringer = ctx.iconButton(R.drawable.ic_bell, 46, 22, Palette.WHITE, 0x2EFFFFFF) {
        dev.cycleRinger(); refreshRinger(); ctl.onUserInteraction()
    }

    override val expanded: View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(brightness, lp(MATCH, 40))
        addView(volume, lp(MATCH, 40, top = 10))
        addView(torch, lp(MATCH, 40, top = 10))
        val buttons = row(
            ringer,
            ctx.iconButton(R.drawable.ic_screenshot, 46, 22, Palette.WHITE, 0x2EFFFFFF) {
                ctl.closePanelThen(450) { dev.global(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT) }
            },
            ctx.iconButton(R.drawable.ic_lock, 46, 22, Palette.WHITE, 0x2EFFFFFF) {
                ctl.closePanelThen(200) { dev.global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) }
            },
            ctx.iconButton(R.drawable.ic_tune, 46, 22, Palette.WHITE, 0x2EFFFFFF) {
                ctl.closePanelThen(0) { dev.global(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS) }
            },
            ctx.iconButton(R.drawable.ic_settings, 46, 22, Palette.WHITE, 0x2EFFFFFF) {
                ctl.closePanelThen(0) { ctl.openSettings() }
            },
        ).apply { gravity = Gravity.CENTER_VERTICAL }
        // Spread the buttons evenly; each keeps its round 46dp shape inside its slot.
        val slots = (0 until buttons.childCount).map { buttons.getChildAt(it) }
        buttons.removeAllViews()
        for (b in slots) {
            buttons.addView(FrameLayout(ctx).apply {
                addView(b, FrameLayout.LayoutParams(ctx.dpi(46), ctx.dpi(46), Gravity.CENTER))
            }, LinearLayout.LayoutParams(0, ctx.dpi(46), 1f))
        }
        addView(buttons, lp(MATCH, 46, top = 14))
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = refresh()
            override fun onViewDetachedFromWindow(v: View) = Unit
        })
    }

    init {
        brightness.onTouchStart = {
            if (!dev.canWriteSettings) {
                ctl.closePanelThen(0) { dev.requestWriteSettings() }
                false
            } else true
        }
        brightness.onChange = { v, _ -> dev.brightness = v; ctl.onUserInteraction() }
        volume.onChange = { v, _ -> dev.volume = v; ctl.onUserInteraction() }
        torch.onChange = { v, done ->
            // Strength-capable flashlights follow the finger; others switch on/off when released.
            if (dev.torchMaxLevel > 1) dev.setTorchLevel(v)
            else if (done) dev.setTorchLevel(if (v > 0.5f) 1f else 0f)
            ctl.onUserInteraction()
        }
        torch.visibility = if (dev.hasTorch) View.VISIBLE else View.GONE
    }

    private fun refresh() {
        for (s in listOf(brightness, volume, torch)) s.fillColor = IslandTheme.accent
        brightness.value = dev.brightness
        volume.value = dev.volume
        torch.value = dev.torchLevel
        refreshRinger()
    }

    private fun refreshRinger() {
        ringer.setButtonIcon(when (dev.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> R.drawable.ic_bell_off
            AudioManager.RINGER_MODE_VIBRATE -> R.drawable.ic_vibrate
            else -> R.drawable.ic_bell
        })
    }
}

// ---- App shortcuts --------------------------------------------------------------------------

class ShortcutsCard(ctx: Context, private val ctl: IslandController) : Card(ctx) {
    override val expandedHeightDp get() = 78f
    override val compactLeft: View by lazy { View(ctx) }
    override val compactRight: View by lazy { View(ctx) }

    private val grid = row().apply { gravity = Gravity.CENTER }
    override val expanded: View = FrameLayout(ctx).apply {
        addView(grid, FrameLayout.LayoutParams(MATCH, MATCH))
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = reload()
            override fun onViewDetachedFromWindow(v: View) = Unit
        })
    }

    private fun reload() {
        grid.removeAllViews()
        val pm = ctx.packageManager
        val apps = ctl.prefs.shortcuts.mapNotNull { pkg ->
            pm.getLaunchIntentForPackage(pkg)?.let { Triple(pkg, it, ctx.appLabel(pkg) ?: pkg) }
        }
        if (apps.isEmpty()) {
            grid.addView(ctx.text(14f, Palette.SECONDARY, lines = 2).apply { text = "No shortcuts yet" }, lp(0, WRAP, 1f))
            grid.addView(ctx.pillButton("Choose apps") {
                ctl.closePanelThen(0) { ctl.openSettings(MainActivity.PAGE_SHORTCUTS) }
            })
            return
        }
        for ((pkg, launch, label) in apps) {
            val cell = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                isClickable = true
                background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x30FFFFFF), null, rounded(Palette.WHITE, ctx.dp(14)))
                setOnClickListener { ctl.closePanelThen(0) { ctx.startSafely(launch) } }
                addView(ImageView(ctx).apply { setImageDrawable(ctx.appIcon(pkg)) }, lp(46, 46, top = 4))
                addView(ctx.text(11f, Palette.SECONDARY).apply { text = label; gravity = Gravity.CENTER }, lp(MATCH, WRAP, top = 5))
            }
            grid.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        }
    }
}
