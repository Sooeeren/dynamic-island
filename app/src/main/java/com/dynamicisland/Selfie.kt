package com.dynamicisland

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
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
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Front camera buddy: while an app uses the front camera, an animal sits in the island so your
 * eyes go to the lens. Laid out like iOS compact activities: leading and trailing content sit at
 * the island's outer edges, the camera keeps clear space around it.
 */
class SelfieCard(ctx: Context, private val ctl: IslandController) : Card(ctx) {
    private var key: String? = null

    private val buddyView = BuddyView(ctx)
    private val otherView = BuddyView(ctx)
    private val leftSlot = FrameLayout(ctx).apply { layoutParams = FrameLayout.LayoutParams(-1, -1) }
    private val rightSlot = FrameLayout(ctx).apply { layoutParams = FrameLayout.LayoutParams(-1, -1) }
    override val compactLeft: View get() = leftSlot
    override val compactRight: View get() = rightSlot

    private var side = 40f
    override val compactSideDp get() = side
    override val expandedHeightDp get() = 56f

    private val bigBuddy = BuddyView(ctx)
    private val bigArrow = BuddyView(ctx)
    private val title = ctx.text(16f, Palette.WHITE, 650)
    private val subtitle = ctx.text(13f, Palette.SECONDARY).apply { text = "Front camera on · tap to hide" }
    override val expanded: View = row().apply {
        addView(bigBuddy, lp(50, 50))
        addView(column(title, subtitle), lp(0, -2, 1f, start = 14, end = 8))
        addView(bigArrow, lp(28, 44))
    }

    override fun bind(a: IslandActivity) {
        key = a.key
        val p = ctl.prefs
        val color = accent(Feature.SELFIE.defaultColor)
        val size = ctx.dp(p.buddySize.dp)
        val disc = p.buddyDisc
        val animals = Buddy.animals.map { it.emoji }
        val main = when (p.buddy) {
            Buddy.MIX -> animals.shuffledStable(1)
            Buddy.CUSTOM -> listOf(p.buddyCustom)
            else -> listOf(p.buddy.emoji)
        }
        // +1: the camera is to the right of this side, -1: to its left.
        val toward = if (p.buddyRight) -1 else 1
        buddyView.setup(BuddyView.Kind.EMOJI, main, p.buddyMove, size, color, toward, disc = disc)

        val twin = when (p.buddy) {
            Buddy.MIX -> animals.shuffledStable(7)
            Buddy.CUSTOM -> listOf(p.buddyCustom)
            else -> listOf(animals[(animals.indexOf(p.buddy.emoji) + 3) % animals.size])
        }
        val extra = p.buddyExtra
        val o = -toward
        when (extra) {
            BuddyExtra.TWIN -> otherView.setup(BuddyView.Kind.EMOJI, twin, p.buddyMove, size, color, o, phase = 0.5f, disc = disc)
            BuddyExtra.SAME -> otherView.setup(BuddyView.Kind.EMOJI, main, p.buddyMove, size, color, o, phase = 0.5f, mirror = true, disc = disc)
            BuddyExtra.EYES -> otherView.setup(BuddyView.Kind.EMOJI, listOf("👀"), BuddyMove.FLOAT, size, color, o, disc = disc)
            BuddyExtra.TEXT -> otherView.setup(BuddyView.Kind.TEXT, listOf(p.buddyText), BuddyMove.STILL, ctx.dp(12.5f), color, o)
            BuddyExtra.ARROW -> otherView.setup(BuddyView.Kind.ARROW, emptyList(), BuddyMove.STILL, size, color, o)
            BuddyExtra.SPARKLES -> otherView.setup(BuddyView.Kind.SPARKLES, emptyList(), BuddyMove.STILL, size, color, o)
            BuddyExtra.HEARTS -> otherView.setup(BuddyView.Kind.HEARTS, listOf("💗"), BuddyMove.STILL, size, color, o)
            BuddyExtra.NONE -> Unit
        }

        val buddySlot = if (p.buddyRight) rightSlot else leftSlot
        val otherSlot = if (p.buddyRight) leftSlot else rightSlot
        place(buddyView, buddySlot, p.buddyRight)
        if (extra == BuddyExtra.NONE) otherSlot.removeAllViews() else place(otherView, otherSlot, !p.buddyRight)
        // Wide enough for the wider side; the island stays centred on the camera like iOS.
        val widest = max(buddyView.wantedWidth(), if (extra == BuddyExtra.NONE) 0f else otherView.wantedWidth())
        side = widest / ctx.resources.displayMetrics.density + 14f

        bigBuddy.setup(BuddyView.Kind.EMOJI, main, p.buddyMove, ctx.dp(44), color, 0, disc = disc)
        bigArrow.setup(BuddyView.Kind.ARROW, emptyList(), BuddyMove.STILL, ctx.dp(26), color, 0)
        title.text = p.buddyText
        title.setTextColor(color)
    }

    /** Sits at the island's outer edge, the same padding every compact activity uses. */
    private fun place(v: BuddyView, slot: FrameLayout, rightSide: Boolean) {
        val lp = FrameLayout.LayoutParams(v.wantedWidth().toInt(), -1,
            Gravity.CENTER_VERTICAL or if (rightSide) Gravity.END else Gravity.START)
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

/**
 * One side of the camera. Everything is a function of the clock, so a rebind never restarts or
 * jumps the motion. Motions play briefly and then rest, like iOS, instead of jiggling nonstop.
 */
class BuddyView(ctx: Context) : View(ctx) {
    enum class Kind { EMOJI, TEXT, ARROW, SPARKLES, HEARTS }

    private var kind = Kind.EMOJI
    private var items: List<String> = emptyList()
    private var move = BuddyMove.STILL
    /** Diameter of the buddy (its bubble), or the text size for TEXT. */
    private var size = 0f
    private var color = Palette.WHITE
    /** +1 = the camera is to the right, -1 = to the left, 0 = above (big card). */
    private var toward = 1
    private var phase = 0f
    private var mirror = false
    private var disc = true
    /** Pops in with a spring once, when the activity starts (the card is made per activity). */
    private val born = SystemClock.uptimeMillis()

    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, 650, false)
        letterSpacing = -0.01f
    }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val clip = Path()
    private val rect = RectF()
    private val shaderMatrix = Matrix()
    private var shimmer: LinearGradient? = null
    private var shimmerW = 0f
    private var discShader: LinearGradient? = null
    private var discD = 0f

    fun setup(kind: Kind, items: List<String>, move: BuddyMove, size: Float, color: Int, toward: Int,
              phase: Float = 0f, mirror: Boolean = false, disc: Boolean = false) {
        this.kind = kind; this.items = items; this.move = move; this.size = size
        this.color = color; this.toward = toward; this.phase = phase; this.mirror = mirror; this.disc = disc
        stroke.strokeWidth = context.dp(2.6f)
        shimmer = null
        discShader = null
        invalidate()
    }

    private fun glyphSize(d: Float) = if (disc) d * 0.68f else d * 0.92f

    /** Width of the bubble: a circle, or a pill when a custom word is wider. */
    private fun bubbleW(d: Float): Float {
        glyph.textSize = glyphSize(d)
        val tw = items.maxOfOrNull { glyph.measureText(it) } ?: 0f
        // Emoji glyphs are a bit wider than their size; only a real word needs a pill.
        return when {
            !disc -> max(d, tw)
            tw > d * 1.05f -> tw + d * 0.5f
            else -> d
        }
    }

    fun wantedWidth(): Float = when (kind) {
        Kind.EMOJI -> min(bubbleW(size), context.dp(96)) + context.dp(4)
        Kind.TEXT -> { words.textSize = size; min(words.measureText(items.firstOrNull().orEmpty()), context.dp(62)) + context.dp(2) }
        Kind.ARROW -> size
        Kind.SPARKLES -> size * 1.15f
        Kind.HEARTS -> size
    }

    fun currentEmoji(): String = items.getOrNull(index(clock())) ?: "🐶"

    private fun clock() = (SystemClock.uptimeMillis() % 3_600_000L) / 1000f + phase * 1.3f
    private fun index(t: Float) = if (items.size <= 1) 0 else ((t + phase * CYCLE_S) / CYCLE_S).toInt() % items.size

    /** 0 → 1 with a soft overshoot over the first half second of the activity. */
    private fun popIn(): Float {
        val u = (SystemClock.uptimeMillis() - born) / 520f
        return if (u >= 1f) 1f else spring(u.coerceAtLeast(0f))
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        val t = clock()
        val pop = popIn()
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(pop, pop)
        when (kind) {
            Kind.EMOJI -> drawBuddy(canvas, t)
            Kind.TEXT -> drawText(canvas, t)
            Kind.ARROW -> drawArrow(canvas, t)
            Kind.SPARKLES -> drawSparkles(canvas, t)
            Kind.HEARTS -> drawHearts(canvas, t)
        }
        canvas.restore()
        // Only ticks while the island shows this view: detached views get no frames.
        if (pop < 1f || move != BuddyMove.STILL || kind != Kind.EMOJI || items.size > 1) postInvalidateOnAnimation()
    }

    private fun drawBuddy(canvas: Canvas, t: Float) {
        val s = items.getOrNull(index(t)) ?: return
        // Never taller than the island's band.
        val d = min(size, min(height.toFloat(), width.toFloat()) - context.dp(4))
        val bw = min(bubbleW(d), width - context.dp(4))
        var dy = 0f; var rot = 0f; var sx = 1f; var sy = 1f; var peek = 0f
        val pi = PI.toFloat()
        when (move) {
            BuddyMove.BOUNCE -> {
                // A hop, a soft landing squash, then a rest.
                val q = t % 1.6f
                if (q < 0.5f) { val u = q / 0.5f; dy = -4f * u * (1f - u) * d * 0.2f }
                else if (q < 0.8f) { val v = (q - 0.5f) / 0.3f; val k = sin(v * pi) * 0.09f * (1f - v); sx = 1f + k; sy = 1f - k }
            }
            BuddyMove.WIGGLE -> {
                val q = t % 2.4f
                if (q < 0.9f) { val u = q / 0.9f; rot = 12f * sin(u * 2f * pi * 2.5f) * (1f - u) }
            }
            BuddyMove.PEEK -> {
                // Sinks into its bubble, then pops back up and has a look around.
                val q = (t % 3.2f) / 3.2f
                val out = when {
                    q < 0.12f -> spring(q / 0.12f)
                    q < 0.66f -> 1f
                    q < 0.78f -> 1f - smooth((q - 0.66f) / 0.12f)
                    else -> 0f
                }
                peek = (1f - out) * d * 0.95f
                if (q in 0.2f..0.6f) rot = sin((q - 0.2f) / 0.4f * 2f * pi) * 9f
            }
            BuddyMove.PULSE -> {
                val q = t % 1.4f
                val beat = exp(-((q - 0.12f) / 0.06f).let { it * it }) + 0.7f * exp(-((q - 0.36f) / 0.07f).let { it * it })
                sx = 1f + 0.12f * beat; sy = sx
            }
            BuddyMove.SPIN -> {
                // A quick turn around, then it faces you again for a while.
                val q = t % 2.8f
                if (q < 0.8f) sx = cos(smooth(q / 0.8f) * 2f * pi)
            }
            BuddyMove.FLOAT -> { dy = sin(t * 2f * pi * 0.4f) * d * 0.07f; rot = sin(t * 2f * pi * 0.27f) * 5f }
            BuddyMove.STILL -> Unit
        }
        // "Surprise me": the old animal shrinks away and the new one springs in.
        var swap = 1f
        if (items.size > 1) {
            val local = (t + phase * CYCLE_S) % CYCLE_S
            swap = when {
                local < 0.45f -> spring(local / 0.45f)
                local > CYCLE_S - 0.16f -> 1f - smooth((local - (CYCLE_S - 0.16f)) / 0.16f)
                else -> 1f
            }
        }

        canvas.save()
        canvas.translate(0f, dy)
        canvas.rotate(rot)
        canvas.scale(sx, sy)
        rect.set(-bw / 2f, -d / 2f, bw / 2f, d / 2f)
        if (disc) {
            // A soft tinted bubble, a touch lighter at the top like iOS materials.
            if (discShader == null || discD != d) {
                discD = d
                discShader = LinearGradient(0f, -d / 2f, 0f, d / 2f, withAlpha(color, 0.46f), withAlpha(color, 0.28f), Shader.TileMode.CLAMP)
            }
            fill.alpha = 255
            fill.shader = discShader
            canvas.drawRoundRect(rect, d / 2f, d / 2f, fill)
            fill.shader = null
        }
        if (move == BuddyMove.PEEK) {
            clip.reset()
            if (disc) clip.addRoundRect(rect, d / 2f, d / 2f, Path.Direction.CW)
            else clip.addRect(-width / 2f, -height / 2f, width / 2f, d / 2f, Path.Direction.CW)
            canvas.clipPath(clip)
        }
        glyph.textSize = glyphSize(d)
        val tw = glyph.measureText(s)
        if (tw > bw * 0.86f && disc) glyph.textSize *= bw * 0.86f / tw
        val fm = glyph.fontMetrics
        canvas.translate(0f, peek)
        canvas.scale(if (mirror) -swap else swap, swap)
        canvas.drawText(s, 0f, -(fm.ascent + fm.descent) / 2f, glyph)
        canvas.restore()
    }

    /** The text gets a light sweep across it now and then, like "slide to unlock". */
    private fun drawText(canvas: Canvas, t: Float) {
        val s = items.firstOrNull() ?: return
        words.textSize = size
        val tw = words.measureText(s)
        if (tw > width - context.dp(2)) words.textSize = size * (width - context.dp(2)) / tw
        val w = words.measureText(s)
        if (shimmer == null || shimmerW != w) {
            shimmerW = w
            val band = max(w * 0.5f, context.dp(28))
            shimmer = LinearGradient(-band / 2f, 0f, band / 2f, 0f,
                intArrayOf(color, blend(color, Color.WHITE, 0.7f), color), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        }
        val q = t % 3.2f
        val x = if (q < 1.4f) -w + smooth(q / 1.4f) * w * 2f else w * 2f
        shaderMatrix.setTranslate(x, 0f)
        shimmer!!.setLocalMatrix(shaderMatrix)
        words.color = color
        words.shader = shimmer
        val fm = words.fontMetrics
        canvas.drawText(s, 0f, -(fm.ascent + fm.descent) / 2f, words)
        words.shader = null
    }

    /** One chevron that nudges toward the camera and settles back. */
    private fun drawArrow(canvas: Canvas, t: Float) {
        val h = min(size * 0.5f, height * 0.42f)
        val q = t % 1.5f
        val nudge = (if (q < 0.35f) smooth(q / 0.35f) else 1f - smooth(((q - 0.35f) / 0.7f).coerceAtMost(1f))) * h * 0.45f
        canvas.rotate(when (toward) { 1 -> 0f; -1 -> 180f; else -> -90f })
        stroke.color = color
        stroke.alpha = 255
        path.reset()
        val x = nudge - h * 0.12f
        path.moveTo(x - h * 0.28f, -h / 2f)
        path.lineTo(x + h * 0.22f, 0f)
        path.lineTo(x - h * 0.28f, h / 2f)
        canvas.drawPath(path, stroke)
    }

    private fun drawSparkles(canvas: Canvas, t: Float) {
        fill.color = color
        val w = width.toFloat(); val h = min(height.toFloat(), size * 1.1f)
        for (sp in SPARKS) {
            val k = (0.5f + 0.5f * sin((t * 1.2f + sp[3]) * 2f * PI.toFloat())).let { it * it }
            val r = h * 0.34f * sp[2] * (0.55f + 0.45f * k)
            fill.alpha = (140 + 115 * k).toInt()
            star(canvas, (sp[0] - 0.5f) * w, (sp[1] - 0.5f) * h, r)
        }
    }

    /** A four-point sparkle with gently curved sides. */
    private fun star(canvas: Canvas, x: Float, y: Float, r: Float) {
        val i = r * 0.18f
        path.reset()
        path.moveTo(x, y - r)
        path.quadTo(x + i, y - i, x + r, y)
        path.quadTo(x + i, y + i, x, y + r)
        path.quadTo(x - i, y + i, x - r, y)
        path.quadTo(x - i, y - i, x, y - r)
        path.close()
        canvas.drawPath(path, fill)
    }

    private fun drawHearts(canvas: Canvas, t: Float) {
        val s = items.firstOrNull() ?: return
        val h = height.toFloat()
        glyph.textSize = size * 0.5f
        val fm = glyph.fontMetrics
        for (i in 0 until 3) {
            val q = (t * 0.5f + i / 3f) % 1f
            glyph.alpha = (255 * sin(q * PI.toFloat())).toInt().coerceIn(0, 255)
            val x = (i - 1) * width * 0.22f + sin((q * 2f + i) * PI.toFloat()) * width * 0.06f
            val y = h * (0.4f - 0.8f * q) - (fm.ascent + fm.descent) / 2f
            val k = 0.7f + 0.3f * sin(q * PI.toFloat())
            canvas.save(); canvas.translate(x, y); canvas.scale(k, k)
            canvas.drawText(s, 0f, 0f, glyph)
            canvas.restore()
        }
        glyph.alpha = 255
    }

    private fun smooth(x: Float) = x * x * (3f - 2f * x)
    /** A damped spring from 0 to 1: quick, a small overshoot, settled by the end. */
    private fun spring(x: Float): Float = 1f - exp(-6f * x) * cos(x * 9f)
    private fun withAlpha(c: Int, a: Float) = (c and 0xFFFFFF) or ((a * 255).toInt() shl 24)
    private fun blend(a: Int, b: Int, k: Float): Int {
        fun ch(s: Int) = (((a shr s) and 0xFF) * (1 - k) + ((b shr s) and 0xFF) * k).toInt() shl s
        return (0xFF shl 24) or ch(16) or ch(8) or ch(0)
    }

    companion object {
        /** Seconds per animal for "Surprise me". */
        const val CYCLE_S = 3.5f
        /** x, y (fractions of the view), size, phase. */
        private val SPARKS = arrayOf(
            floatArrayOf(0.4f, 0.5f, 1f, 0f), floatArrayOf(0.8f, 0.24f, 0.55f, 0.35f), floatArrayOf(0.78f, 0.8f, 0.45f, 0.7f),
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
