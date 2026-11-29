package com.dynamicisland

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import com.dynamicisland.ui.Card
import com.dynamicisland.ui.Palette
import com.dynamicisland.ui.dp
import com.dynamicisland.ui.text
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Front camera buddy: while an app uses the front camera, an animal sits right beside the lens
 * so your eyes go there. Everything is drawn from the clock, so a rebind never restarts the motion.
 */
class SelfieCard(ctx: Context, private val ctl: IslandController) : Card(ctx) {
    private var key: String? = null

    private val buddyView = BuddyView(ctx)
    private val otherView = BuddyView(ctx)
    private val leftSlot = FrameLayout(ctx).apply { layoutParams = FrameLayout.LayoutParams(-1, -1) }
    private val rightSlot = FrameLayout(ctx).apply { layoutParams = FrameLayout.LayoutParams(-1, -1) }
    override val compactLeft: View get() = leftSlot
    override val compactRight: View get() = rightSlot

    private var side = 44f
    override val compactSideDp get() = side
    override val expandedHeightDp get() = 56f

    private val bigBuddy = BuddyView(ctx)
    private val bigArrow = BuddyView(ctx)
    private val title = ctx.text(16f, Palette.WHITE, 650)
    private val subtitle = ctx.text(13f, Palette.SECONDARY).apply { text = "Front camera on · tap to hide" }
    override val expanded: View = row().apply {
        addView(bigBuddy, lp(52, 52))
        addView(column(title, subtitle), lp(0, -2, 1f, start = 12, end = 8))
        addView(bigArrow, lp(30, 40))
    }

    override fun bind(a: IslandActivity) {
        key = a.key
        val p = ctl.prefs
        val color = accent(Feature.SELFIE.defaultColor)
        val size = ctx.dp(p.buddySize.dp)
        val animals = Buddy.animals.map { it.emoji }
        val main = when (p.buddy) {
            Buddy.MIX -> animals.shuffledStable(1)
            Buddy.CUSTOM -> listOf(p.buddyCustom)
            else -> listOf(p.buddy.emoji)
        }
        // +1: the camera is to the right of this view (left slot), -1: to its left.
        val toward = if (p.buddyRight) -1 else 1
        buddyView.setup(BuddyView.Kind.EMOJI, main, p.buddyMove, size, color, toward)

        val twin = when (p.buddy) {
            Buddy.MIX -> animals.shuffledStable(7)
            Buddy.CUSTOM -> listOf(p.buddyCustom)
            else -> listOf(animals[(animals.indexOf(p.buddy.emoji) + 3) % animals.size])
        }
        val extra = p.buddyExtra
        when (extra) {
            BuddyExtra.TWIN -> otherView.setup(BuddyView.Kind.EMOJI, twin, p.buddyMove, size, color, -toward, phase = 0.45f)
            BuddyExtra.SAME -> otherView.setup(BuddyView.Kind.EMOJI, main, p.buddyMove, size, color, -toward, mirror = true)
            BuddyExtra.EYES -> otherView.setup(BuddyView.Kind.EMOJI, listOf("👀"), BuddyMove.FLOAT, size * 0.9f, color, -toward)
            BuddyExtra.TEXT -> otherView.setup(BuddyView.Kind.TEXT, listOf(p.buddyText), BuddyMove.STILL, ctx.dp(12.5f), color, -toward)
            BuddyExtra.ARROW -> otherView.setup(BuddyView.Kind.ARROW, emptyList(), BuddyMove.STILL, size, color, -toward)
            BuddyExtra.SPARKLES -> otherView.setup(BuddyView.Kind.SPARKLES, emptyList(), BuddyMove.STILL, size, color, -toward)
            BuddyExtra.HEARTS -> otherView.setup(BuddyView.Kind.HEARTS, listOf("💗"), BuddyMove.STILL, size * 0.55f, color, -toward)
            BuddyExtra.NONE -> Unit
        }

        // Both views hug the camera: the left one sits at its slot's right edge and vice versa.
        val buddySlot = if (p.buddyRight) rightSlot else leftSlot
        val otherSlot = if (p.buddyRight) leftSlot else rightSlot
        place(buddyView, buddySlot, p.buddyRight)
        if (extra == BuddyExtra.NONE) { otherSlot.removeAllViews() } else place(otherView, otherSlot, !p.buddyRight)
        val widest = max(buddyView.wantedWidth(), if (extra == BuddyExtra.NONE) 0f else otherView.wantedWidth())
        side = widest / ctx.resources.displayMetrics.density + 12f

        bigBuddy.setup(BuddyView.Kind.EMOJI, main, p.buddyMove, ctx.dp(34), color, 0)
        bigArrow.setup(BuddyView.Kind.ARROW, emptyList(), BuddyMove.STILL, ctx.dp(24), color, 0)
        title.text = p.buddyText
        title.setTextColor(color)
    }

    private fun place(v: BuddyView, slot: FrameLayout, rightSide: Boolean) {
        val lp = FrameLayout.LayoutParams(v.wantedWidth().toInt(), -1,
            Gravity.CENTER_VERTICAL or if (rightSide) Gravity.START else Gravity.END)
        if (v.parent !== slot) {
            (v.parent as? FrameLayout)?.removeView(v)
            slot.removeAllViews()
            slot.addView(v, lp)
        } else v.layoutParams = lp
    }

    override fun minimalIcon(): Drawable = EmojiDrawable(buddyView.currentEmoji())

    /** Tap on the big card: hide the buddy until the front camera turns on again. */
    override fun open(): Boolean {
        val k = key ?: return false
        if (k == KEY_SELFIE) ctl.hideBuddy() else ctl.removeOngoing(k)
        return true
    }
}

/** Same order for the same seed, so "Surprise me" doesn't reshuffle on every rebind. */
private fun List<String>.shuffledStable(seed: Int) = shuffled(java.util.Random(seed.toLong()))

/** One side of the camera: an animated emoji, a word, an arrow, sparkles or floating hearts. */
class BuddyView(ctx: Context) : View(ctx) {
    enum class Kind { EMOJI, TEXT, ARROW, SPARKLES, HEARTS }

    private var kind = Kind.EMOJI
    private var items: List<String> = emptyList()
    private var move = BuddyMove.STILL
    private var size = 0f
    private var color = Palette.WHITE
    /** +1 = the camera is to the right, -1 = to the left, 0 = above (big card). */
    private var toward = 1
    private var phase = 0f
    private var mirror = false

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    fun setup(kind: Kind, items: List<String>, move: BuddyMove, size: Float, color: Int, toward: Int,
              phase: Float = 0f, mirror: Boolean = false) {
        this.kind = kind; this.items = items; this.move = move; this.size = size
        this.color = color; this.toward = toward; this.phase = phase; this.mirror = mirror
        paint.typeface = if (kind == Kind.TEXT) Typeface.create(Typeface.DEFAULT, 700, false) else Typeface.DEFAULT
        stroke.strokeWidth = context.dp(2.4f)
        invalidate()
    }

    fun wantedWidth(): Float = when (kind) {
        Kind.EMOJI -> {
            paint.textSize = size
            max(size * 1.45f, min(items.maxOfOrNull { paint.measureText(it) } ?: 0f, context.dp(90)) + context.dp(4))
        }
        Kind.TEXT -> { paint.textSize = size; min(paint.measureText(items.firstOrNull().orEmpty()), context.dp(110)) + context.dp(6) }
        Kind.ARROW -> context.dp(28)
        Kind.SPARKLES -> context.dp(30)
        Kind.HEARTS -> context.dp(26)
    }

    fun currentEmoji(): String = items.getOrNull(index(clock())) ?: "🐶"

    private fun clock() = (SystemClock.uptimeMillis() % 3_600_000L) / 1000f + phase * CYCLE_S
    private fun index(t: Float) = if (items.size <= 1) 0 else (t / CYCLE_S).toInt() % items.size

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        val t = clock()
        canvas.save()
        canvas.clipRect(0, 0, width, height)
        when (kind) {
            Kind.EMOJI -> drawEmoji(canvas, t)
            Kind.TEXT -> drawText(canvas, t)
            Kind.ARROW -> drawArrow(canvas, t)
            Kind.SPARKLES -> drawSparkles(canvas, t)
            Kind.HEARTS -> drawHearts(canvas, t)
        }
        canvas.restore()
        // Only ticks while the island shows this view: detached views get no frames.
        if (move != BuddyMove.STILL || kind != Kind.EMOJI || items.size > 1) postInvalidateOnAnimation()
    }

    private fun drawEmoji(canvas: Canvas, t: Float) {
        val s = items.getOrNull(index(t)) ?: return
        paint.textSize = size
        paint.alpha = 255
        val w = paint.measureText(s)
        if (w > width - context.dp(2)) paint.textSize = size * (width - context.dp(2)) / w
        var dx = 0f; var dy = 0f; var rot = 0f; var sx = 1f; var sy = 1f
        val pi = PI.toFloat()
        when (move) {
            BuddyMove.BOUNCE -> {
                val b = abs(sin(t * pi * 1.5f))
                dy = -b * size * 0.2f
                // A little squash when it lands.
                val squash = (1f - b).let { it * it * it * it } * 0.1f
                sy = 1f - squash; sx = 1f + squash
            }
            BuddyMove.WIGGLE -> rot = sin(t * 2f * pi * 1.3f) * 14f
            BuddyMove.PEEK -> {
                // Hides behind the camera, then pops out again.
                val q = (t % 2.6f) / 2.6f
                val out = when {
                    q < 0.14f -> backOut(q / 0.14f)
                    q < 0.62f -> 1f
                    q < 0.74f -> 1f - smooth((q - 0.62f) / 0.12f)
                    else -> 0f
                }
                if (toward == 0) dy = (1f - out) * height
                else { dx = toward * (1f - out) * width; rot = toward * (1f - out) * 18f }
            }
            BuddyMove.PULSE -> {
                val q = t % 1.2f
                val beat = exp(-((q - 0.12f) / 0.06f).let { it * it }) + 0.7f * exp(-((q - 0.36f) / 0.07f).let { it * it })
                sx = 1f + 0.16f * beat; sy = sx
            }
            BuddyMove.SPIN -> sx = cos(t * pi * 0.9f)
            BuddyMove.FLOAT -> { dy = sin(t * 2f * pi * 0.45f) * size * 0.1f; rot = sin(t * 2f * pi * 0.3f) * 6f }
            BuddyMove.STILL -> Unit
        }
        // A new animal pops in when "Surprise me" switches.
        if (items.size > 1) {
            val local = (t % CYCLE_S) / 0.35f
            if (local < 1f) { val k = backOut(local).coerceAtLeast(0.05f); sx *= k; sy *= k }
        }
        if (mirror) sx = -sx
        canvas.save()
        canvas.translate(width / 2f + dx, height / 2f + dy)
        canvas.rotate(rot)
        canvas.scale(sx, sy)
        val fm = paint.fontMetrics
        canvas.drawText(s, 0f, -(fm.ascent + fm.descent) / 2f, paint)
        canvas.restore()
    }

    private fun drawText(canvas: Canvas, t: Float) {
        val s = items.firstOrNull() ?: return
        paint.textSize = size
        val w = paint.measureText(s)
        if (w > width - context.dp(4)) paint.textSize = size * (width - context.dp(4)) / w
        paint.color = color
        // Gentle breathing: noticed, but not busy.
        paint.alpha = (200 + 55 * sin(t * 2f * PI.toFloat() * 0.6f)).toInt().coerceIn(0, 255)
        val fm = paint.fontMetrics
        canvas.drawText(s, width / 2f, height / 2f - (fm.ascent + fm.descent) / 2f, paint)
    }

    /** Chevrons that slide toward the camera. */
    private fun drawArrow(canvas: Canvas, t: Float) {
        stroke.color = color
        val h = min(height * 0.42f, size * 0.6f)
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.rotate(when (toward) { 1 -> 0f; -1 -> 180f; else -> -90f })
        // Along the arrow's own axis, which is the height when it points up.
        val span = if (toward == 0) height.toFloat() else width.toFloat()
        for (i in 0 until 2) {
            val q = (t * 1.1f + i * 0.5f) % 1f
            val x = (q - 0.5f) * span * 0.55f
            stroke.alpha = (255 * sin(q * PI.toFloat())).toInt().coerceIn(0, 255)
            path.reset()
            path.moveTo(x - h * 0.35f, -h / 2f)
            path.lineTo(x + h * 0.15f, 0f)
            path.lineTo(x - h * 0.35f, h / 2f)
            canvas.drawPath(path, stroke)
        }
        canvas.restore()
    }

    private fun drawSparkles(canvas: Canvas, t: Float) {
        paint.color = color
        for (sp in SPARKS) {
            val k = (0.5f + 0.5f * sin((t * 1.4f + sp[3]) * 2f * PI.toFloat())).let { it * it }
            val r = min(width, height) * 0.22f * sp[2] * (0.35f + 0.65f * k)
            paint.alpha = (90 + 165 * k).toInt()
            star(canvas, width * sp[0], height * sp[1], r)
        }
    }

    /** A four-point sparkle. */
    private fun star(canvas: Canvas, x: Float, y: Float, r: Float) {
        val i = r * 0.22f
        path.reset()
        path.moveTo(x, y - r)
        path.quadTo(x + i, y - i, x + r, y)
        path.quadTo(x + i, y + i, x, y + r)
        path.quadTo(x - i, y + i, x - r, y)
        path.quadTo(x - i, y - i, x, y - r)
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun drawHearts(canvas: Canvas, t: Float) {
        val s = items.firstOrNull() ?: return
        paint.textSize = size
        val fm = paint.fontMetrics
        for (i in 0 until 3) {
            val q = (t * 0.55f + i / 3f) % 1f
            paint.alpha = (255 * sin(q * PI.toFloat())).toInt().coerceIn(0, 255)
            val x = width * (0.3f + 0.2f * i) + sin((q * 2f + i) * PI.toFloat()) * width * 0.08f
            val y = height * (0.95f - 0.8f * q) - (fm.ascent + fm.descent) / 2f
            canvas.drawText(s, x, y, paint)
        }
    }

    private fun smooth(x: Float) = x * x * (3f - 2f * x)
    private fun backOut(x: Float): Float {
        val c = 1.7f
        val y = x - 1f
        return 1f + (c + 1f) * y * y * y + c * y * y
    }

    companion object {
        /** Seconds per animal for "Surprise me". */
        const val CYCLE_S = 3.5f
        /** x, y (fractions), size, phase. */
        private val SPARKS = arrayOf(
            floatArrayOf(0.3f, 0.35f, 1f, 0f), floatArrayOf(0.72f, 0.3f, 0.65f, 0.33f), floatArrayOf(0.55f, 0.74f, 0.8f, 0.66f),
        )
    }
}

/** An emoji as a drawable, for the side bubble. */
class EmojiDrawable(private val text: String) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    override fun draw(canvas: Canvas) {
        val b = bounds
        paint.textSize = b.height() * 0.86f
        val w = paint.measureText(text)
        if (w > b.width()) paint.textSize *= b.width() / w
        val fm = paint.fontMetrics
        canvas.drawText(text, b.exactCenterX(), b.exactCenterY() - (fm.ascent + fm.descent) / 2f, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
