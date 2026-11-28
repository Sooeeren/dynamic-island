package com.dynamicisland.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

/** Animated equalizer bars. Purely decorative: real audio levels would need the microphone permission. */
class VisualizerView(context: Context) : View(context) {
    var color: Int = Palette.WHITE
        set(v) { field = v; paint.color = v; invalidate() }
    var playing = false
        set(v) { if (field != v) { field = v; invalidate() } }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.WHITE }
    private val phase = floatArrayOf(0f, 1.9f, 3.7f, 5.3f)
    private val speed = floatArrayOf(6.3f, 8.9f, 5.1f, 7.7f)
    private var level = 0f
    private val smoothed = FloatArray(4)

    override fun onDraw(canvas: Canvas) {
        val t = SystemClock.uptimeMillis() / 1000f
        val target = if (playing) 1f else 0f
        level += (target - level) * 0.12f
        if (abs(target - level) < 0.01f) level = target

        val n = phase.size
        val gap = width * 0.14f
        val bw = (width - gap * (n - 1)) / n
        val minH = bw
        val maxH = height.toFloat()
        for (i in 0 until n) {
            val a = 0.5f + 0.5f * sin(t * speed[i] + phase[i])
            val b = 0.5f + 0.5f * sin(t * speed[(i + 2) % n] * 0.47f + phase[i] * 1.3f)
            val real = com.dynamicisland.Waveform.levels
            val amp = if (real != null && i < real.size) {
                // Real audio levels, smoothed so the bars don't flicker.
                smoothed[i] += (real[i] - smoothed[i]) * 0.35f
                smoothed[i]
            } else 0.35f * a + 0.65f * a * b
            val h = minH + (maxH - minH) * amp * level
            val x = i * (bw + gap)
            val top = (height - h) / 2f
            canvas.drawRoundRect(x, top, x + bw, top + h, bw / 2f, bw / 2f, paint)
        }
        if (playing || level > 0f) postInvalidateOnAnimation()
    }
}

/** A softly pulsing dot, used as the "live" indicator for hotspot / flashlight. */
class PulseDot(context: Context, color: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    var color: Int
        get() = paint.color
        set(v) { paint.color = v; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val t = SystemClock.uptimeMillis() / 1000f
        val k = 0.5f + 0.5f * sin(t * 3.2f)
        val r = min(width, height) / 2f
        paint.alpha = (90 + 165 * k).toInt()
        canvas.drawCircle(width / 2f, height / 2f, r * (0.72f + 0.28f * k), paint)
        postInvalidateOnAnimation()
    }
}

class BatteryView(context: Context) : View(context) {
    var level = 0
        set(v) { field = v.coerceIn(0, 100); invalidate() }
    var color = Palette.GREEN
        set(v) { field = v; invalidate() }
    /** Sweeps a soft highlight through the fill while charging. */
    var charging = false
        set(v) { field = v; invalidate() }

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x80FFFFFF.toInt()
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    override fun onDraw(canvas: Canvas) {
        val sw = height * 0.08f
        stroke.strokeWidth = sw
        val capW = width * 0.07f
        val bodyR = width - capW - sw
        r.set(sw / 2, sw / 2, bodyR, height - sw / 2)
        val rad = height * 0.28f
        canvas.drawRoundRect(r, rad, rad, stroke)
        fill.color = 0x80FFFFFF.toInt()
        canvas.drawRoundRect(bodyR + sw * 0.6f, height * 0.33f, width.toFloat(), height * 0.67f, capW / 2, capW / 2, fill)
        val inset = sw * 1.6f
        val w = (bodyR - sw / 2 - inset * 2) * level / 100f
        fill.color = color
        r.set(sw / 2 + inset, sw / 2 + inset, sw / 2 + inset + w, height - sw / 2 - inset)
        canvas.drawRoundRect(r, rad * 0.6f, rad * 0.6f, fill)
        if (charging && w > 0) {
            val t = (SystemClock.uptimeMillis() % 1600) / 1600f
            val band = width * 0.25f
            val x = r.left - band + (w + band * 2) * t
            fill.color = 0x66FFFFFF
            val save = canvas.save()
            canvas.clipRect(r)
            canvas.drawRoundRect(x - band / 2, r.top, x + band / 2, r.bottom, rad, rad, fill)
            canvas.restoreToCount(save)
            postInvalidateOnAnimation()
        }
    }
}

/** Thin progress bar; becomes a scrubber when [onSeek] is set. The view is taller than the bar for touch. */
class ProgressLine(context: Context) : View(context) {
    var fraction = 0f
        set(v) { if (!dragging) { field = v.coerceIn(0f, 1f); invalidate() } }
    var color = Palette.WHITE
        set(v) { field = v; invalidate() }
    var onSeek: ((Float) -> Unit)? = null
    private var dragging = false
    private var dragFraction = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barH = context.dp(4)

    override fun onDraw(canvas: Canvas) {
        val h = if (dragging) barH * 1.8f else barH
        val top = (height - h) / 2f
        val f = if (dragging) dragFraction else fraction
        paint.color = Palette.TRACK
        canvas.drawRoundRect(0f, top, width.toFloat(), top + h, h / 2, h / 2, paint)
        paint.color = color
        canvas.drawRoundRect(0f, top, width * f, top + h, h / 2, h / 2, paint)
    }

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        val seek = onSeek ?: return false
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragging = true
                dragFraction = (e.x / width).coerceIn(0f, 1f)
            }
            android.view.MotionEvent.ACTION_MOVE -> dragFraction = (e.x / width).coerceIn(0f, 1f)
            android.view.MotionEvent.ACTION_UP -> {
                dragging = false
                fraction = dragFraction
                seek(dragFraction)
            }
            android.view.MotionEvent.ACTION_CANCEL -> dragging = false
        }
        invalidate()
        return true
    }
}

/**
 * A fat rounded slider with an icon inside, dragged relatively like iOS Control Center.
 * [onChange] gets (value, finished). [onTouchStart] may return false to refuse (e.g. missing permission).
 */
class PillSlider(context: Context, iconRes: Int) : View(context) {
    var value = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    var fillColor = Palette.WHITE
        set(v) { field = v; invalidate() }
    var onChange: ((Float, Boolean) -> Unit)? = null
    var onTouchStart: (() -> Boolean)? = null

    private val icon = context.icon(iconRes)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var startX = 0f
    private var startValue = 0f

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val r = h / 2
        paint.color = 0x2EFFFFFF
        canvas.drawRoundRect(0f, 0f, width.toFloat(), h, r, r, paint)
        val fw = h + (width - h) * value
        paint.color = fillColor
        canvas.drawRoundRect(0f, 0f, fw, h, r, r, paint)
        val s = (h * 0.5f).toInt()
        val l = (h * 0.28f).toInt()
        val t = ((h - s) / 2).toInt()
        icon.setBounds(l, t, l + s, t + s)
        icon.setTint(if (fw > l + s) 0xFF1C1C1E.toInt() else Palette.WHITE)
        icon.draw(canvas)
    }

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                if (onTouchStart?.invoke() == false) return false
                parent?.requestDisallowInterceptTouchEvent(true)
                startX = e.x; startValue = value
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                value = startValue + (e.x - startX) / (width * 0.85f)
                onChange?.invoke(value, false)
            }
            android.view.MotionEvent.ACTION_UP -> {
                if (kotlin.math.abs(e.x - startX) < 8) value = (e.x / width)  // tap jumps
                onChange?.invoke(value, true)
            }
        }
        return true
    }
}

class RoundedImageView(context: Context, private val radius: Float) : ImageView(context) {
    init {
        scaleType = ScaleType.CENTER_CROP
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val r = if (radius < 0) min(view.width, view.height) / 2f else radius
                outline.setRoundRect(0, 0, view.width, view.height, r)
            }
        }
        clipToOutline = true
    }
}

fun rounded(color: Int, radius: Float): GradientDrawable = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radius
}

fun oval(color: Int): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.OVAL
    setColor(color)
}

private fun ripple(content: Drawable?): RippleDrawable =
    RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), content, content ?: oval(Color.WHITE))

/** Round icon button, optionally on a coloured disc. */
fun Context.iconButton(res: Int, sizeDp: Int, iconDp: Int, tint: Int = Palette.WHITE, disc: Int? = null, onClick: () -> Unit): FrameLayout =
    FrameLayout(this).apply {
        layoutParams = FrameLayout.LayoutParams(dpi(sizeDp), dpi(sizeDp))
        background = ripple(disc?.let { oval(it) })
        isClickable = true
        setOnClickListener { onClick() }
        addView(ImageView(context).apply {
            setImageDrawable(icon(res, tint))
            tag = "icon"
        }, FrameLayout.LayoutParams(dpi(iconDp), dpi(iconDp), Gravity.CENTER))
    }

fun FrameLayout.setButtonIcon(res: Int, tint: Int = Palette.WHITE) {
    (findViewWithTag<ImageView>("icon"))?.setImageDrawable(context.icon(res, tint))
}

/** Translucent pill button with a label. */
fun Context.pillButton(label: String, textColor: Int = Palette.WHITE, bg: Int = 0x2EFFFFFF, onClick: () -> Unit): TextView =
    text(14f, textColor, 600).apply {
        this.text = label
        gravity = Gravity.CENTER
        setPadding(dpi(16), dpi(9), dpi(16), dpi(9))
        background = RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), rounded(bg, dp(100)), null)
        isClickable = true
        setOnClickListener { onClick() }
    }

/** An icon centred on a tinted circle — the leading visual of most expanded cards. */
fun Context.iconDisc(res: Int, tint: Int, sizeDp: Int = 40): FrameLayout = FrameLayout(this).apply {
    background = oval((tint and 0x00FFFFFF) or 0x33000000)
    addView(ImageView(context).apply { setImageDrawable(icon(res, tint)) },
        FrameLayout.LayoutParams(dpi(sizeDp * 0.55f), dpi(sizeDp * 0.55f), Gravity.CENTER))
}
