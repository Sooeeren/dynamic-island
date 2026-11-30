package com.dynamicisland.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.PathMeasure
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import android.view.DragEvent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import com.dynamicisland.AlertEffect
import com.dynamicisland.AnimStyle
import com.dynamicisland.Entrance
import com.dynamicisland.Outline
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The pill. It lives in a window that is only as large as the pill needs, so touches
 * everywhere else (e.g. pulling down the notification shade) go through untouched.
 *
 * All rects handed in are in screen coordinates; the view maps them into its window.
 * Optionally a second, round "bubble" sits next to the pill for a second running activity.
 */
class IslandView(context: Context) : ViewGroup(context) {

    enum class Content { NONE, COMPACT, EXPANDED }

    class Spec(
        val rect: RectF,
        val radius: Float,
        val alpha: Float,
        val content: Content,
        val card: Card?,
        /** Compact: the areas left and right of the camera. */
        val left: RectF? = null,
        val right: RectF? = null,
        /** Expanded: the card body area below the camera. */
        val body: RectF? = null,
        val touchable: Boolean,
        val anim: AnimStyle = AnimStyle.SPRING,
        /** Second activity shown as a small circle next to the pill. */
        val bubble: RectF? = null,
        val bubbleIcon: Drawable? = null,
    ) {
        fun sameShape(o: Spec) = rect == o.rect && radius == o.radius && alpha == o.alpha &&
            left == o.left && right == o.right && body == o.body && bubble == o.bubble
    }

    interface Listener {
        fun onWindowBounds(bounds: Rect)
        fun onTap()
        /** A tap at screen position [x], before anything else; true if that spot had its own action. */
        fun onTapAt(x: Float): Boolean
        fun onDoubleTap()
        fun onLongPress()
        fun onSwipe(direction: Int)
        fun onBubbleTap()
        fun onDrag(e: DragEvent): Boolean
        fun onOutsideTouch()
        fun onUserInteraction()
    }

    companion object {
        const val SWIPE_LEFT = 0
        const val SWIPE_RIGHT = 1
        const val SWIPE_UP = 2
        const val SWIPE_DOWN = 3
        private const val FLY_STEPS = 24

        fun smooth(t: Float): Float = t * t * (3 - 2 * t)

        /** Shape progress for each animation style (may overshoot past 1). */
        fun ease(style: AnimStyle, t: Float): Float {
            if (t >= 1f) return 1f
            return when (style) {
                AnimStyle.SPRING -> 1f - exp(-7.6f * t) * cos(7.6f * t)
                AnimStyle.BOUNCY -> 1f - exp(-4.6f * t) * cos(11f * t)
                AnimStyle.SMOOTH -> 1f - (1f - t).pow(3)
                AnimStyle.SNAPPY -> 1f - (1f - t).pow(5)
                AnimStyle.FADE -> if (t < 0.5f) 0f else 1f
            }
        }

        fun baseDuration(style: AnimStyle, growing: Boolean): Long = when (style) {
            AnimStyle.SPRING -> if (growing) 560 else 460
            AnimStyle.BOUNCY -> if (growing) 760 else 620
            AnimStyle.SMOOTH -> if (growing) 480 else 400
            AnimStyle.SNAPPY -> if (growing) 280 else 240
            AnimStyle.FADE -> 420
        }
    }

    var listener: Listener? = null

    /** When on, single taps wait briefly so a double tap can be recognised. */
    var doubleTapEnabled = false
    /** Animation speed multiplier (1 = normal, 2 = twice as fast). */
    var speed = 1f
    var pillColor: Int = Color.BLACK
        set(v) { field = v; paint.color = v; invalidate() }
    var outline = Outline.NONE
        set(v) { field = v; invalidate() }
    var accentColor = Color.WHITE
        set(v) { field = v; invalidate() }
    /** The pill never draws outside [margin, screenWidth - margin], even while overshooting. */
    var screenWidth = 0f
    var haptics = true

    /**
     * Camera / mic in use: a green or orange dot (0 = none) beside the island, like iOS. Drawn
     * here rather than as an activity so it stays visible whatever the island shows.
     */
    var privacyDot = 0
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Vertical centre of the band around the camera. */
    var bandCenterY = 0f
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val windowBounds = Rect()
    private val cur = RectF()
    private var curRadius = 0f
    private var curAlpha = 0f
    private val from = RectF()
    private var fromRadius = 0f
    private var fromAlpha = 0f

    private val curBubble = RectF()
    private var curBubbleAlpha = 0f
    private val fromBubble = RectF()
    private var fromBubbleAlpha = 0f
    private var bubbleIcon: Drawable? = null

    private var target: Spec? = null
    /** The spec whose card views currently sit in the slots; used for layout. */
    private var shown: Spec? = null
    private var animator: ValueAnimator? = null
    private var slotAlpha = 1f
    private var fadeMul = 1f

    private val leftSlot = FrameLayout(context)
    private val rightSlot = FrameLayout(context)
    private val bodySlot = FrameLayout(context)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val clip = Path()
    private val tmp = RectF()
    private val tmpB = RectF()
    private var bubbleTouch = false

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        /** The last tap already did something, so it must not count as a (double) tap on the island too. */
        private var handled = false
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            handled = listener?.onTapAt(e.rawX) == true
            if (!handled && !doubleTapEnabled) listener?.onTap()
            return true
        }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (!handled && doubleTapEnabled) listener?.onTap()
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (handled || !doubleTapEnabled) return false
            listener?.onDoubleTap()
            return true
        }
        override fun onLongPress(e: MotionEvent) { listener?.onLongPress() }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            val dir = if (abs(velocityX) > abs(velocityY)) {
                if (velocityX > 0) SWIPE_RIGHT else SWIPE_LEFT
            } else {
                if (velocityY > 0) SWIPE_DOWN else SWIPE_UP
            }
            listener?.onSwipe(dir)
            return true
        }
    })

    init {
        setWillNotDraw(false)
        setOnDragListener { _, e -> listener?.onDrag(e) ?: false }
        addView(leftSlot)
        addView(rightSlot)
        addView(bodySlot)
    }

    /** Where a bubble grows out of / shrinks into: a dot at the pill's right edge. */
    private fun bubbleSeed(main: RectF) = RectF(main.right, main.centerY(), main.right, main.centerY())

    fun present(spec: Spec) {
        val prev = target
        if (prev != null && prev.card === spec.card && prev.content == spec.content && prev.sameShape(spec)) {
            // Nothing moves: just take the new bubble icon. Restarting an animation here (on every
            // battery / progress / music update) is what made the island shake.
            target = spec
            if (spec.bubbleIcon != null && spec.bubbleIcon !== bubbleIcon) { bubbleIcon = spec.bubbleIcon; invalidate() }
            return
        }
        target = spec

        if (prev == null) {
            cur.set(spec.rect); curRadius = spec.radius; curAlpha = spec.alpha
            spec.bubble?.let { curBubble.set(it); curBubbleAlpha = 1f } ?: run { curBubble.set(bubbleSeed(spec.rect)); curBubbleAlpha = 0f }
            bubbleIcon = spec.bubbleIcon
            setContent(spec)
            setSlotAlpha(1f)
            setWindow(windowFor(spec.rect, spec.bubble))
            invalidate()
            return
        }

        val contentChanged = shown?.card !== spec.card || shown?.content != spec.content
        val hadContent = shown?.content != Content.NONE && shown?.card != null
        from.set(cur); fromRadius = curRadius; fromAlpha = curAlpha
        fromBubble.set(if (curBubbleAlpha > 0.01f) curBubble else bubbleSeed(cur)); fromBubbleAlpha = curBubbleAlpha
        val toBubble = spec.bubble ?: bubbleSeed(spec.rect)
        val toBubbleAlpha = if (spec.bubble != null) 1f else 0f
        if (spec.bubbleIcon != null) bubbleIcon = spec.bubbleIcon

        // The window must hold the current and target shapes, plus room for overshoot.
        val union = RectF(cur).apply { union(spec.rect) }
        val ox = abs(spec.rect.width() - cur.width()) * 0.22f + context.dp(2)
        val oy = abs(spec.rect.height() - cur.height()) * 0.22f + context.dp(2)
        union.left -= ox; union.right += ox; union.bottom += oy
        if (curBubbleAlpha > 0.01f) union.union(curBubble)
        spec.bubble?.let { union.union(it) }
        setWindow(windowFor(union, null))

        if (!contentChanged) { shown = spec; requestLayout() }

        animator?.cancel()
        val startSlotAlpha = slotAlpha
        val fade = spec.anim == AnimStyle.FADE
        val fadeOut = when {
            fade -> 0.5f
            contentChanged && hadContent -> 0.25f
            else -> 0f
        }
        var swapped = !contentChanged
        val growing = spec.rect.height() > cur.height() + 1f

        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = (baseDuration(spec.anim, growing) / speed.coerceIn(0.25f, 4f)).toLong()
            interpolator = LinearInterpolator()
            addUpdateListener { va ->
                val t = va.animatedFraction
                val p = ease(spec.anim, t)
                cur.set(
                    from.left + (spec.rect.left - from.left) * p,
                    from.top + (spec.rect.top - from.top) * p,
                    from.right + (spec.rect.right - from.right) * p,
                    from.bottom + (spec.rect.bottom - from.bottom) * p,
                )
                curRadius = fromRadius + (spec.radius - fromRadius) * p
                curAlpha = fromAlpha + (spec.alpha - fromAlpha) * smooth(min(1f, t * 2.2f))
                fadeMul = if (fade) abs(1f - 2f * t).coerceIn(0f, 1f) else 1f
                val bp = ease(if (spec.anim == AnimStyle.FADE) AnimStyle.SMOOTH else spec.anim, t)
                curBubble.set(
                    fromBubble.left + (toBubble.left - fromBubble.left) * bp,
                    fromBubble.top + (toBubble.top - fromBubble.top) * bp,
                    fromBubble.right + (toBubble.right - fromBubble.right) * bp,
                    fromBubble.bottom + (toBubble.bottom - fromBubble.bottom) * bp,
                )
                curBubbleAlpha = fromBubbleAlpha + (toBubbleAlpha - fromBubbleAlpha) * smooth(t)
                if (contentChanged || fade) {
                    if (t < fadeOut) {
                        setSlotAlpha(startSlotAlpha * (1f - t / fadeOut))
                    } else {
                        if (!swapped) { setContent(spec); swapped = true }
                        setSlotAlpha(smooth(((t - fadeOut) / 0.45f).coerceIn(0f, 1f)))
                    }
                }
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) return
                    if (!swapped) { setContent(spec); swapped = true }
                    setSlotAlpha(1f)
                    fadeMul = 1f
                    cur.set(spec.rect); curRadius = spec.radius; curAlpha = spec.alpha
                    curBubble.set(toBubble); curBubbleAlpha = toBubbleAlpha
                    if (spec.bubble == null) bubbleIcon = null
                    setWindow(windowFor(spec.rect, spec.bubble))
                    invalidate()
                }
            })
            start()
        }
    }

    private fun windowFor(main: RectF, bubble: RectF?): RectF {
        val r = RectF(main)
        bubble?.let { r.union(it) }
        if (effectActive() && effect.needsRoom()) {
            val pad = context.dp(12)
            r.left -= pad; r.right += pad; r.bottom += pad
        }
        if (screenWidth > 0) { r.left = max(r.left, 0f); r.right = min(r.right, screenWidth) }
        return r
    }

    // ---- alert effects ----------------------------------------------------------------------

    private var effect = AlertEffect.NONE
    private var effectColor = Color.WHITE
    private var effectStart = 0L
    private var effectLoop = false
    private val effectPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val measure = PathMeasure()
    private val segment = Path()
    private val matrix = Matrix()

    private fun AlertEffect.needsRoom() = this == AlertEffect.GLOW || this == AlertEffect.PULSE
    private fun AlertEffect.duration() = when (this) {
        AlertEffect.RING -> 1700L; AlertEffect.RAINBOW -> 1900L; AlertEffect.GLOW -> 1700L
        AlertEffect.PULSE -> 650L; AlertEffect.SHIMMER -> 950L; AlertEffect.FLASH -> 800L; AlertEffect.NONE -> 0L
    }
    private fun effectActive() = effect != AlertEffect.NONE &&
        (effectLoop || SystemClock.uptimeMillis() - effectStart < effect.duration())

    /** Plays a short animation on the island's outline; [loop] keeps it going (e.g. while a call rings). */
    fun playEffect(e: AlertEffect, color: Int, loop: Boolean = false) {
        if (e == AlertEffect.NONE) return
        effect = e; effectColor = color; effectStart = SystemClock.uptimeMillis(); effectLoop = loop
        target?.let { setWindow(windowFor(RectF(cur).apply { union(it.rect) }, it.bubble)) }
        invalidate()
    }

    fun stopEffect() {
        if (effect == AlertEffect.NONE) return
        effect = AlertEffect.NONE; effectLoop = false
        if (animator?.isRunning != true) target?.let { setWindow(windowFor(it.rect, it.bubble)) }
        invalidate()
    }

    /** 0..1 progress of the current effect, or -1 when done. */
    private fun effectT(): Float {
        if (effect == AlertEffect.NONE) return -1f
        val d = effect.duration()
        val el = SystemClock.uptimeMillis() - effectStart
        if (!effectLoop && el >= d) {
            effect = AlertEffect.NONE
            post { if (animator?.isRunning != true) target?.let { setWindow(windowFor(it.rect, it.bubble)) } }
            return -1f
        }
        return (el % d) / d.toFloat()
    }

    private fun drawEffectBehind(canvas: Canvas, r: RectF, radius: Float, t: Float) {
        if (effect != AlertEffect.GLOW) return
        val k = kotlin.math.sin(Math.PI * 2 * t).toFloat().let { it * it }
        effectPaint.shader = null
        effectPaint.maskFilter = BlurMaskFilter(context.dp(9), BlurMaskFilter.Blur.NORMAL)
        effectPaint.strokeWidth = context.dp(7)
        effectPaint.color = effectColor
        effectPaint.alpha = (220 * k).toInt()
        canvas.drawRoundRect(r, radius, radius, effectPaint)
        effectPaint.maskFilter = null
    }

    private fun drawEffectOver(canvas: Canvas, r: RectF, radius: Float, t: Float) {
        val sw = context.dp(2.4f)
        effectPaint.maskFilter = null
        effectPaint.strokeWidth = sw
        val inset = RectF(r).apply { inset(sw / 2, sw / 2) }
        val ir = (radius - sw / 2).coerceAtLeast(0f)
        val fade = if (t > 0.8f && !effectLoop) (1f - t) / 0.2f else 1f
        when (effect) {
            AlertEffect.RING -> {
                // A bright comet running once around the outline.
                val p = Path().apply { addRoundRect(inset, ir, ir, Path.Direction.CW) }
                measure.setPath(p, true)
                val len = measure.length
                val head = len * 1.15f * t
                val tail = len * 0.32f
                effectPaint.shader = null
                effectPaint.color = effectColor
                for ((from, alpha) in listOf((head - tail) to 70, (head - tail * 0.45f) to 255)) {
                    segment.reset()
                    val a = ((from % len) + len) % len
                    val b = ((head % len) + len) % len
                    if (a <= b) measure.getSegment(a, b, segment, true)
                    else { measure.getSegment(a, len, segment, true); measure.getSegment(0f, b, segment, true) }
                    effectPaint.alpha = (alpha * fade).toInt()
                    canvas.drawPath(segment, effectPaint)
                }
            }
            AlertEffect.RAINBOW -> {
                val sweep = SweepGradient(r.centerX(), r.centerY(),
                    intArrayOf(0xFFFF453A.toInt(), 0xFFFF9F0A.toInt(), 0xFFFFD60A.toInt(), 0xFF30D158.toInt(),
                        0xFF0A84FF.toInt(), 0xFFBF5AF2.toInt(), 0xFFFF453A.toInt()), null)
                matrix.setRotate(720f * t, r.centerX(), r.centerY())
                sweep.setLocalMatrix(matrix)
                effectPaint.shader = sweep
                effectPaint.alpha = (255 * kotlin.math.sin(Math.PI * t).toFloat().coerceIn(0f, 1f)).toInt()
                canvas.drawRoundRect(inset, ir, ir, effectPaint)
                effectPaint.shader = null
            }
            AlertEffect.SHIMMER -> {
                val band = r.width() * 0.35f
                val x = r.left - band + (r.width() + band * 2) * t
                val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(x - band / 2, 0f, x + band / 2, 0f,
                        intArrayOf(0x00FFFFFF, (effectColor and 0x00FFFFFF) or 0x55000000, 0x00FFFFFF), null, Shader.TileMode.CLAMP)
                }
                canvas.drawRoundRect(r, radius, radius, fill)
            }
            AlertEffect.FLASH -> {
                val k = kotlin.math.abs(kotlin.math.sin(Math.PI * 2 * t)).toFloat()
                effectPaint.shader = null
                effectPaint.color = effectColor
                effectPaint.alpha = (255 * k * fade).toInt()
                canvas.drawRoundRect(inset, ir, ir, effectPaint)
            }
            else -> Unit
        }
    }

    // ---- fly-in ("genie") ----------------------------------------------------------------------

    private var flyStart = -1L
    private var flyIcon: Drawable? = null
    private var flyIntoBubble = false
    private var gulpStart = -1L
    private val flyPath = Path()
    private val flyL = FloatArray(FLY_STEPS + 1)
    private val flyY = FloatArray(FLY_STEPS + 1)
    private val flyTarget = RectF()
    /** Lowest screen y the drawing window can show; the tile starts just above it. */
    var flyFloor = 0f

    // Follows the system animator scale too, so "Remove animations" turns the fly-in off.
    private fun animScale() = android.provider.Settings.Global.getFloat(context.contentResolver,
        android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    private var flyMs = 760L
    private var gulpMs = 260L

    // ---- entrance ---------------------------------------------------------------------------

    private var enterStyle = Entrance.NONE
    private var enterStart = -1L
    private var enterMs = 600L
    private var enterBubble = false
    private val enterPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val camera = Camera()
    private val enterMatrix = Matrix()

    /**
     * Plays [style] on the island (or on its bubble) as a new activity starts. Drawn on top of the
     * normal morph, so nothing about the island's size or position changes.
     */
    fun enter(style: Entrance, icon: Drawable?, intoBubble: Boolean) {
        val scale = animScale() / speed.coerceIn(0.25f, 4f)
        if (style == Entrance.NONE || (target?.alpha ?: 0f) < 0.5f || scale <= 0f) return
        if (style == Entrance.GENIE) { flyIn(icon, intoBubble, scale); return }
        enterStyle = style
        enterBubble = intoBubble
        enterMs = (scale * when (style) {
            Entrance.POP -> 520; Entrance.DROP -> 760; Entrance.STRETCH -> 560; Entrance.JELLY -> 820
            Entrance.FLIP -> 620; Entrance.RIPPLE -> 900; Entrance.BLOOM -> 900; else -> 600
        }).toLong().coerceAtLeast(1)
        enterStart = SystemClock.uptimeMillis()
        invalidate()
    }

    /** Progress of the running entrance, or -1. */
    private fun enterT(): Float {
        if (enterStart < 0) return -1f
        val t = (SystemClock.uptimeMillis() - enterStart) / enterMs.toFloat()
        if (t >= 1f) { enterStart = -1L; return -1f }
        return t
    }

    /** Overshoots a little past 1 before settling, like a spring. */
    private fun backOut(t: Float, c: Float = 1.7f): Float { val u = t - 1f; return 1f + (c + 1f) * u * u * u + c * u * u }

    private fun bounceOut(t: Float): Float {
        val n = 7.5625f; val d = 2.75f
        return when {
            t < 1f / d -> n * t * t
            t < 2f / d -> { val u = t - 1.5f / d; n * u * u + 0.75f }
            t < 2.5f / d -> { val u = t - 2.25f / d; n * u * u + 0.9375f }
            else -> { val u = t - 2.625f / d; n * u * u + 0.984375f }
        }
    }

    /** Transforms the canvas for the island shape [r] at entrance progress [t]; returns an alpha factor. */
    private fun applyEnter(canvas: Canvas, r: RectF, t: Float): Float {
        val cx = r.centerX(); val cy = r.centerY()
        val fadeIn = smooth((t / 0.25f).coerceIn(0f, 1f))
        return when (enterStyle) {
            Entrance.POP -> {
                val s = 0.3f + 0.7f * backOut(t, 2.2f)
                canvas.scale(s, s, cx, cy); fadeIn
            }
            Entrance.DROP -> {
                // Falls from above the screen edge and bounces on its spot.
                canvas.translate(0f, -(r.bottom + context.dp(16)) * (1f - bounceOut(t))); 1f
            }
            Entrance.STRETCH -> {
                // Unfolds sideways out of the camera.
                val sx = (0.08f + 0.92f * backOut(t, 1.4f)).coerceAtLeast(0.02f)
                val sy = 1f - 0.22f * kotlin.math.sin(Math.PI * t).toFloat()
                canvas.scale(sx, sy, cx, cy); smooth((t / 0.15f).coerceIn(0f, 1f))
            }
            Entrance.JELLY -> {
                val w = exp(-4.2f * t) * cos(2f * Math.PI.toFloat() * 2.2f * t)
                canvas.scale(1f + 0.24f * w, 1f - 0.2f * w, cx, cy); smooth((t / 0.12f).coerceIn(0f, 1f))
            }
            Entrance.FLIP -> {
                // Swings down around its top edge, like a sign flipping into place.
                camera.save()
                camera.setLocation(0f, 0f, -12f)
                camera.rotateX(-95f * (1f - backOut(t, 1.3f)))
                camera.getMatrix(enterMatrix)
                camera.restore()
                enterMatrix.preTranslate(-cx, -r.top)
                enterMatrix.postTranslate(cx, r.top)
                canvas.concat(enterMatrix); fadeIn
            }
            Entrance.RIPPLE -> {
                val s = 1f + 0.08f * kotlin.math.sin(Math.PI * (t / 0.35f).coerceIn(0f, 1f)).toFloat()
                canvas.scale(s, s, cx, cy); 1f
            }
            Entrance.BLOOM -> {
                val s = 0.9f + 0.1f * smooth((t / 0.5f).coerceIn(0f, 1f))
                canvas.scale(s, s, cx, cy); smooth((t / 0.4f).coerceIn(0f, 1f))
            }
            else -> 1f
        }
    }

    /** Extra light around the island for Ripple and Bloom, drawn outside the island's transform. */
    private fun drawEnterExtras(canvas: Canvas, r: RectF, radius: Float, t: Float, behind: Boolean) {
        when {
            enterStyle == Entrance.BLOOM && behind -> {
                val grow = context.dp(8) * (1f - (1f - t).pow(3))
                enterPaint.style = Paint.Style.FILL
                enterPaint.color = accentColor
                enterPaint.alpha = (85 * kotlin.math.sin(Math.PI * t).toFloat()).roundToInt().coerceIn(0, 255)
                enterPaint.maskFilter = BlurMaskFilter(context.dp(10), BlurMaskFilter.Blur.NORMAL)
                canvas.drawRoundRect(r.left - grow, r.top - grow, r.right + grow, r.bottom + grow, radius + grow, radius + grow, enterPaint)
                enterPaint.maskFilter = null
            }
            enterStyle == Entrance.RIPPLE && !behind -> {
                enterPaint.style = Paint.Style.STROKE
                enterPaint.maskFilter = null
                for (i in 0..1) {
                    val q = ((t - i * 0.2f) / 0.8f).coerceIn(0f, 1f)
                    if (q <= 0f || q >= 1f) continue
                    val grow = context.dp(3) + context.dp(36) * (1f - (1f - q).pow(2))
                    enterPaint.strokeWidth = context.dp(2.4f) * (1f - q) + context.dp(0.6f)
                    enterPaint.color = accentColor
                    enterPaint.alpha = (230 * (1f - q).pow(1.4f)).roundToInt().coerceIn(0, 255)
                    canvas.drawRoundRect(r.left - grow, r.top - grow, r.right + grow, r.bottom + grow, radius + grow, radius + grow, enterPaint)
                }
            }
        }
    }

    /**
     * A tile rises from below and is sucked into the island through a narrowing neck, like a Mac
     * window minimising into the Dock (in reverse direction). Purely drawn: no window moves.
     */
    private fun flyIn(icon: Drawable?, intoBubble: Boolean, scale: Float) {
        if (flyFloor <= 0f) return
        flyMs = (760 * scale).toLong().coerceAtLeast(1)
        gulpMs = (260 * scale).toLong().coerceAtLeast(1)
        flyIcon = icon?.constantState?.newDrawable()?.mutate() ?: icon
        flyIntoBubble = intoBubble
        flyStart = SystemClock.uptimeMillis()
        gulpStart = -1L
        invalidate()
    }

    /** Draws the flying tile; returns false once it has arrived. */
    private fun drawFly(canvas: Canvas, ox: Float, oy: Float): Boolean {
        if (flyStart < 0) return false
        val t = ((SystemClock.uptimeMillis() - flyStart) / flyMs.toFloat()).coerceIn(0f, 1f)
        if (t >= 1f) {
            flyStart = -1L; flyIcon = null
            if (!flyIntoBubble) gulpStart = SystemClock.uptimeMillis()
            return false
        }
        val into = if (flyIntoBubble && curBubbleAlpha > 0.3f) curBubble else cur
        flyTarget.set(into)
        val cx = flyTarget.centerX()
        val neckY = flyTarget.centerY()
        val neckHalf = min(flyTarget.width(), flyTarget.height()) * 0.28f
        val tileW = context.dp(38)
        val tileH = context.dp(76)
        val startBottom = flyFloor - context.dp(28)
        if (startBottom - tileH - neckY < context.dp(48)) { flyStart = -1L; return false }

        // a: the tile appears and the neck reaches down to it. b: it is pulled up and squeezed in.
        val a = smooth((t / 0.34f).coerceIn(0f, 1f))
        val bl = ((t - 0.28f) / 0.72f).coerceIn(0f, 1f)
        val b = bl * bl
        val scaleIn = 0.72f + 0.28f * a
        val yB = startBottom + (neckY - startBottom) * b
        val h = tileH * scaleIn * (1f - b)
        val yT = yB - h
        // The tile keeps its width until late, so the neck curves out like a funnel.
        val squeeze = smooth(((b - 0.3f) / 0.7f).coerceIn(0f, 1f))
        val wT = tileW * scaleIn + (neckHalf - tileW * scaleIn) * squeeze
        val wNeck = neckHalf * a
        // Sides follow an S-curve over the whole length (like the Mac genie); while the neck is
        // still reaching down the curve is sharper, so it starts as a thin thread.
        val k = 6f + (1f - 6f) * a
        if (yT - neckY < 1f && h < 1f) return true

        // Left edge from the neck down to the tile, then the tile, then the right edge back up.
        val span = (yT - neckY).coerceAtLeast(0f)
        for (i in 0..FLY_STEPS) {
            val s = i / FLY_STEPS.toFloat()
            flyY[i] = neckY + span * s
            flyL[i] = wNeck + (wT - wNeck) * smooth(s).pow(k)
        }
        val rB = min(min(context.dp(20) * scaleIn, wT), h / 2f).coerceAtLeast(0f)
        flyPath.reset()
        flyPath.moveTo(cx - flyL[0] - ox, flyY[0] - oy)
        for (i in 1..FLY_STEPS) flyPath.lineTo(cx - flyL[i] - ox, flyY[i] - oy)
        flyPath.lineTo(cx - wT - ox, yB - rB - oy)
        flyPath.quadTo(cx - wT - ox, yB - oy, cx - wT + rB - ox, yB - oy)
        flyPath.lineTo(cx + wT - rB - ox, yB - oy)
        flyPath.quadTo(cx + wT - ox, yB - oy, cx + wT - ox, yB - rB - oy)
        for (i in FLY_STEPS downTo 0) flyPath.lineTo(cx + flyL[i] - ox, flyY[i] - oy)
        flyPath.close()

        val alpha = smooth((t / 0.18f).coerceIn(0f, 1f))
        paint.alpha = (alpha * 255).roundToInt()
        canvas.drawPath(flyPath, paint)
        if (outline != Outline.NONE) {
            stroke.strokeWidth = context.dp(1f)
            stroke.color = if (outline == Outline.ACCENT) accentColor else 0x33FFFFFF
            stroke.alpha = (Color.alpha(stroke.color) * alpha).roundToInt()
            canvas.drawPath(flyPath, stroke)
        }
        flyIcon?.let { icon ->
            val ia = (alpha * (1f - b * 1.7f)).coerceIn(0f, 1f)
            val size = min(wT * 2f, h) * 0.56f
            if (ia > 0.01f && size > 2f) {
                val icy = yT + h / 2f - oy
                icon.setBounds((cx - ox - size / 2).roundToInt(), (icy - size / 2).roundToInt(),
                    (cx - ox + size / 2).roundToInt(), (icy + size / 2).roundToInt())
                icon.alpha = (ia * 255).roundToInt()
                val save = canvas.save()
                canvas.clipPath(flyPath)
                icon.draw(canvas)
                canvas.restoreToCount(save)
            }
        }
        return true
    }

    /** The island briefly swells as the tile lands in it, like a drop being swallowed. */
    private fun gulpScale(): Float {
        if (gulpStart < 0) return 0f
        val g = (SystemClock.uptimeMillis() - gulpStart) / gulpMs.toFloat()
        if (g >= 1f) { gulpStart = -1L; return 0f }
        return kotlin.math.sin(Math.PI * g).toFloat()
    }

    private fun setSlotAlpha(a: Float) {
        slotAlpha = a
        leftSlot.alpha = a; rightSlot.alpha = a; bodySlot.alpha = a
    }

    private fun setContent(spec: Spec) {
        leftSlot.removeAllViews(); rightSlot.removeAllViews(); bodySlot.removeAllViews()
        val card = spec.card
        if (card != null) when (spec.content) {
            Content.COMPACT -> {
                leftSlot.addView(card.compactLeft.detached())
                rightSlot.addView(card.compactRight.detached())
            }
            Content.EXPANDED -> bodySlot.addView(card.expanded.detached(),
                FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            Content.NONE -> Unit
        }
        shown = spec
        requestLayout()
    }

    private fun View.detached(): View = apply { (parent as? ViewGroup)?.removeView(this) }

    private val loc = IntArray(2)

    /**
     * Where the window really is on screen right now. The window manager applies our position
     * updates asynchronously; drawing relative to the requested bounds would make the pill jump
     * for a frame, so we draw relative to the actual position instead.
     */
    private fun origin(): IntArray {
        if (isAttachedToWindow) getLocationOnScreen(loc) else { loc[0] = windowBounds.left; loc[1] = windowBounds.top }
        return loc
    }

    private fun setWindow(r: RectF) {
        val b = Rect(floor(r.left).toInt(), floor(r.top).toInt().coerceAtLeast(0), ceil(r.right).toInt(), ceil(r.bottom).toInt())
        if (b.width() < 1) b.right = b.left + 1
        if (b.height() < 1) b.bottom = b.top + 1
        if (b == windowBounds) return
        windowBounds.set(b)
        listener?.onWindowBounds(Rect(b))
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        val s = shown
        measureSlot(leftSlot, s?.left.takeIf { s?.content == Content.COMPACT })
        measureSlot(rightSlot, s?.right.takeIf { s?.content == Content.COMPACT })
        measureSlot(bodySlot, s?.body.takeIf { s?.content == Content.EXPANDED })
    }

    private fun measureSlot(v: View, r: RectF?) {
        val w = r?.width()?.roundToInt()?.coerceAtLeast(0) ?: 0
        val h = r?.height()?.roundToInt()?.coerceAtLeast(0) ?: 0
        v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val s = shown
        layoutSlot(leftSlot, s?.left)
        layoutSlot(rightSlot, s?.right)
        layoutSlot(bodySlot, s?.body)
    }

    private fun layoutSlot(v: View, r: RectF?) {
        if (r == null) { v.layout(0, 0, 0, 0); return }
        val o = origin()
        val x = (r.left - o[0]).roundToInt()
        val y = (r.top - o[1]).roundToInt()
        v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
    }

    override fun dispatchDraw(canvas: Canvas) {
        val o = origin()
        val ox = o[0].toFloat()
        val oy = o[1].toFloat()
        val margin = context.dp(2)

        // Drawn first so the island covers the neck where the tile merges into it.
        val flying = drawFly(canvas, ox, oy)
        val gulp = gulpScale()
        val en = enterT()
        if (flying || gulp > 0f || en >= 0f) postInvalidateOnAnimation()

        // Second-activity bubble.
        if (curBubbleAlpha > 0.01f && curBubble.width() > 1f) {
            tmpB.set(curBubble.left - ox, curBubble.top - oy, curBubble.right - ox, curBubble.bottom - oy)
            val r = min(tmpB.width(), tmpB.height()) / 2
            val bubbleSave = canvas.save()
            var enterA = 1f
            if (en >= 0f && enterBubble) {
                drawEnterExtras(canvas, tmpB, r, en, behind = true)
                enterA = applyEnter(canvas, tmpB, en)
            }
            paint.alpha = (curBubbleAlpha * 255 * fadeMul * enterA).roundToInt().coerceIn(0, 255)
            canvas.drawRoundRect(tmpB, r, r, paint)
            bubbleIcon?.let { icon ->
                val inset = tmpB.height() * 0.24f
                icon.setBounds((tmpB.left + inset).toInt(), (tmpB.top + inset).toInt(), (tmpB.right - inset).toInt(), (tmpB.bottom - inset).toInt())
                icon.alpha = (curBubbleAlpha * 255).roundToInt().coerceIn(0, 255)
                val save = canvas.save()
                clip.reset(); clip.addRoundRect(tmpB, r, r, Path.Direction.CW)
                canvas.clipPath(clip)
                icon.draw(canvas)
                canvas.restoreToCount(save)
            }
            canvas.restoreToCount(bubbleSave)
            if (en >= 0f && enterBubble) drawEnterExtras(canvas, tmpB, r, en, behind = false)
        }

        var a = curAlpha * fadeMul
        if (a <= 0.004f) { drawPrivacyDot(canvas, ox, oy); return }
        tmp.set(cur.left - ox, cur.top - oy, cur.right - ox, cur.bottom - oy)
        if (screenWidth > 0) {
            tmp.left = max(tmp.left, margin - ox)
            tmp.right = min(tmp.right, screenWidth - margin - ox)
        }
        if (tmp.width() <= 0f || tmp.height() <= 0f) { drawPrivacyDot(canvas, ox, oy); return }
        val r = curRadius.coerceIn(0f, min(tmp.width(), tmp.height()) / 2f)
        val et = effectT()
        val islandEnter = en >= 0f && !enterBubble
        if (islandEnter) drawEnterExtras(canvas, tmp, r, en, behind = true)
        val outer = canvas.save()
        if (islandEnter) a *= applyEnter(canvas, tmp, en)
        if (gulp > 0f) canvas.scale(1f + 0.035f * gulp, 1f + 0.09f * gulp, tmp.centerX(), tmp.top)
        if (et >= 0f) {
            drawEffectBehind(canvas, tmp, r, et)
            if (effect == AlertEffect.PULSE) {
                val s = 1f + 0.07f * kotlin.math.sin(Math.PI * et).toFloat()
                canvas.scale(s, s, tmp.centerX(), tmp.centerY())
            }
        }
        paint.alpha = (a * 255).roundToInt().coerceIn(0, 255)
        canvas.drawRoundRect(tmp, r, r, paint)
        if (outline != Outline.NONE) {
            stroke.strokeWidth = context.dp(if (outline == Outline.ACCENT) 1.6f else 1f)
            stroke.color = if (outline == Outline.ACCENT) accentColor else 0x33FFFFFF
            stroke.alpha = (Color.alpha(stroke.color) * a).roundToInt()
            val h = stroke.strokeWidth / 2
            canvas.drawRoundRect(tmp.left + h, tmp.top + h, tmp.right - h, tmp.bottom - h, r, r, stroke)
        }
        clip.reset()
        clip.addRoundRect(tmp, r, r, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(clip)
        super.dispatchDraw(canvas)
        if (et >= 0f && effect == AlertEffect.SHIMMER) drawEffectOver(canvas, tmp, r, et)
        canvas.restoreToCount(save)
        if (et >= 0f && effect != AlertEffect.SHIMMER) drawEffectOver(canvas, tmp, r, et)
        canvas.restoreToCount(outer)
        if (islandEnter) drawEnterExtras(canvas, tmp, r, en, behind = false)
        drawPrivacyDot(canvas, ox, oy)
        if (et >= 0f) postInvalidateOnAnimation()
    }

    /** Right of the island (and its bubble); inside the top corner when a wide card leaves no room. */
    private fun drawPrivacyDot(canvas: Canvas, ox: Float, oy: Float) {
        if (privacyDot == 0) return
        val rad = context.dp(3.5f)
        var right = cur.right
        if (curBubbleAlpha > 0.01f) right = max(right, curBubble.right)
        var x = right + context.dp(7) + rad
        if (screenWidth > 0 && x + rad > screenWidth - context.dp(6)) x = cur.right - context.dp(24)
        dotPaint.color = privacyDot
        canvas.drawCircle(x - ox, bandCenterY - oy, rad, dotPaint)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            listener?.onOutsideTouch()
            return false
        }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            bubbleTouch = curBubbleAlpha > 0.5f && curBubble.contains(ev.rawX, ev.rawY)
            // Invisible (hidden) island: let taps through to nothing rather than triggering gestures.
            if (!bubbleTouch && (curAlpha < 0.05f || !cur.contains(ev.rawX, ev.rawY))) return false
            listener?.onUserInteraction()
        }
        if (bubbleTouch) {
            if (ev.actionMasked == MotionEvent.ACTION_UP && curBubble.contains(ev.rawX, ev.rawY)) listener?.onBubbleTap()
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        gestures.onTouchEvent(event)
        return true
    }
}
