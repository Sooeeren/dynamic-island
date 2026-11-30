package com.dynamicisland

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.dynamicisland.ui.Card
import com.dynamicisland.ui.Palette
import com.dynamicisland.ui.dp
import com.dynamicisland.ui.dpi
import com.dynamicisland.ui.icon
import com.dynamicisland.ui.pillButton
import com.dynamicisland.ui.rounded
import com.dynamicisland.ui.sendSafely
import com.dynamicisland.ui.text
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The next turn. Read from the instruction when the app sends no usable arrow. */
enum class Maneuver { STRAIGHT, LEFT, RIGHT, SLIGHT_LEFT, SLIGHT_RIGHT, SHARP_LEFT, SHARP_RIGHT, UTURN, ROUNDABOUT, ARRIVE }

/** Takes a navigation notification's texts apart (every app puts them somewhere else). English and German. */
object NavText {
    class Info(
        /** Distance to the next turn, e.g. "300 m". */
        val distance: String?,
        val instruction: String,
        /** The rest, word for word: "Ankunft um 16:44 · 5 min". */
        val detail: String,
        val eta: String?,
        val minutes: String?,
        val maneuver: Maneuver?,
    )

    private const val DIST = "(\\d+(?:[.,]\\d+)?\\s?(?:km|meters?|metres?|miles?|feet|Meter|Meilen|Fuß|mi|ft|yd|m))(?![\\p{L}\\d])"
    private val LEADING = Regex("^(?:in\\s+)?$DIST\\s*(?:[-–—·•:|,]\\s*)?(.*)$", RegexOption.IGNORE_CASE)
    private val ONLY_DISTANCE = Regex("^(?:in\\s+)?$DIST$", RegexOption.IGNORE_CASE)
    private val TIME = Regex("\\b([01]?\\d|2[0-3]):[0-5]\\d(?!\\d)(?:\\s?[AaPp]\\.?[Mm]\\b\\.?)?")
    private val MINUTES = Regex("(?:\\d+\\s?(?:h|hr|hrs|Std)\\.?\\s*)?\\d+\\s?mins?\\b", RegexOption.IGNORE_CASE)
    private val SEPARATOR = Regex("\\s+[-–—|]\\s+|\\s*[·•\\n]\\s*")

    // Notification texts are full of non-breaking spaces, which \s does not match.
    private fun clean(s: CharSequence?) = s?.toString().orEmpty().replace(' ', ' ').replace(' ', ' ').trim()

    fun parse(title: CharSequence?, text: CharSequence?, sub: CharSequence?, critical: CharSequence?): Info {
        val t = clean(title)
        val crit = clean(critical)
        val rest = listOf(text, sub).flatMap { clean(it).split(SEPARATOR) }.filter { it.isNotBlank() }.distinct().toMutableList()
        var distance = ONLY_DISTANCE.find(crit)?.groupValues?.get(1)
        var instruction = t
        LEADING.find(t)?.let {
            distance = distance ?: it.groupValues[1]
            instruction = it.groupValues[2].trim()
        }
        // A lone distance is the next turn only when no travel time stands beside it (then it is the whole trip).
        if (distance == null && rest.none { MINUTES.containsMatchIn(it) }) {
            rest.firstOrNull { ONLY_DISTANCE.matches(it) }?.let { seg ->
                distance = ONLY_DISTANCE.find(seg)?.groupValues?.get(1)
                rest.remove(seg)
            }
        }
        if (instruction.isBlank()) {
            rest.firstOrNull { !TIME.containsMatchIn(it) && !MINUTES.containsMatchIn(it) && !ONLY_DISTANCE.matches(it) }?.let {
                instruction = it
                rest.remove(it)
            }
        }
        rest.remove(instruction)
        rest.remove(distance)
        val all = (rest + crit).joinToString(" ")
        return Info(distance, instruction.replaceFirstChar { it.uppercase() }, rest.joinToString(" · "),
            TIME.find(all)?.value, MINUTES.find(all)?.value, maneuver(instruction))
    }

    private fun maneuver(instruction: String): Maneuver? {
        val s = instruction.lowercase()
        fun has(vararg w: String) = w.any { s.contains(it) }
        fun word(vararg w: String) = w.any { Regex("(?<!\\p{L})$it(?!\\p{L})").containsMatchIn(s) }
        val left = word("left", "links")
        val right = word("right", "rechts")
        val slight = word("slight", "keep", "bear", "halten", "leicht", "fork", "merge", "exit", "ramp", "ausfahrt", "abfahrt")
        val sharp = word("sharp", "scharf")
        return when {
            has("you have arrived", "you've arrived", "you will arrive", "arrive at", "destination is", "destination will",
                "reached your destination", "ziel erreicht", "ziel liegt", "ziel befindet", "am ziel") -> Maneuver.ARRIVE
            has("u-turn", "kehrtwende") || word("uturn", "wenden", "umkehren") -> Maneuver.UTURN
            has("roundabout", "traffic circle", "kreisverkehr") -> Maneuver.ROUNDABOUT
            left -> if (sharp) Maneuver.SHARP_LEFT else if (slight) Maneuver.SLIGHT_LEFT else Maneuver.LEFT
            right -> if (sharp) Maneuver.SHARP_RIGHT else if (slight) Maneuver.SLIGHT_RIGHT else Maneuver.RIGHT
            word("exit", "ramp", "ausfahrt", "abfahrt", "merge") -> Maneuver.SLIGHT_RIGHT
            word("straight", "continue", "head", "follow", "geradeaus", "weiter", "weiterfahren", "folgen") -> Maneuver.STRAIGHT
            else -> null
        }
    }
}

/** Turn-by-turn notifications (Google Maps, Waze, …) as one activity per app. */
class NavigationNotifications(private val c: IslandController) {
    private val ctx = c.ctx
    /** Notification key → what it says. An app may post two; the fuller one is shown. */
    private val posted = LinkedHashMap<String, IslandActivity.Navigation>()
    private val shown = mutableSetOf<String>()

    private fun islandKey(pkg: String) = "live:nav:$pkg"

    /** Returns true if this is navigation and was taken care of here. */
    fun onPosted(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification
        val ex = n.extras
        val info = NavText.parse(ex.getCharSequence(Notification.EXTRA_TITLE),
            ex.getCharSequence(Notification.EXTRA_TEXT) ?: ex.getCharSequence(Notification.EXTRA_BIG_TEXT),
            ex.getCharSequence(Notification.EXTRA_SUB_TEXT), ex.getCharSequence("android.shortCriticalText"))
        if (!c.prefs.enabled(Feature.LIVE) || !isNavigation(sbn, info)) {
            if (posted.remove(sbn.key) != null) publish(sbn.packageName, now = true)
            return false
        }
        val fromApp = runCatching { n.getLargeIcon()?.loadDrawable(ctx) }.getOrNull()
        val glyph = NavArrow.glyph(ctx, fromApp, info.maneuver)
        posted[sbn.key] = IslandActivity.Navigation(
            instruction = info.instruction,
            distance = info.distance,
            detail = info.detail,
            value = info.distance ?: info.eta ?: info.minutes,
            icon = glyph ?: fromApp,
            glyph = glyph != null,
            fraction = fraction(ex),
            actions = n.actions.orEmpty().filter { it.remoteInputs.isNullOrEmpty() }.take(2)
                .map { IslandActivity.Action(it.title?.toString().orEmpty(), it.actionIntent) },
            contentIntent = n.contentIntent,
            key = islandKey(sbn.packageName),
        )
        publish(sbn.packageName)
        return true
    }

    fun onRemoved(sbn: StatusBarNotification) {
        if (posted.remove(sbn.key) != null) publish(sbn.packageName)
    }

    fun clear() {
        shown.forEach(c::removeOngoing)
        shown.clear()
        posted.clear()
    }

    private fun publish(pkg: String, now: Boolean = false) {
        val key = islandKey(pkg)
        val best = posted.values.filter { it.key == key }
            .maxByOrNull { listOf(it.distance, it.fraction, it.icon, it.value).count { v -> v != null } }
        if (best == null) {
            if (shown.remove(key)) if (now) c.removeOngoing(key) else c.removeSoon(key)
            return
        }
        shown += key
        if (c.setOngoing(best)) c.peek(key, 4000, Feature.LIVE)
    }

    private fun isNavigation(sbn: StatusBarNotification, info: NavText.Info): Boolean {
        val n = sbn.notification
        if (!sbn.isOngoing || (info.instruction.isBlank() && info.distance == null)) return false
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0 || n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return false
        // Rides, transit and workouts have their own types, whatever category they pick.
        if (LiveClassifier.knows(sbn.packageName)) return false
        if (n.category == Notification.CATEGORY_NAVIGATION) return true
        if (MAP_APPS.none { sbn.packageName.startsWith(it) } || n.category == Notification.CATEGORY_LOCATION_SHARING) return false
        // Android 16 Live Updates may leave the category out; map downloads are neither promoted nor a turn.
        val promoted = SmartNotifications.isPromoted(n)
        if (n.category == Notification.CATEGORY_PROGRESS && !promoted) return false
        return promoted || info.maneuver != null || info.distance != null
    }

    private fun fraction(ex: Bundle): Float? {
        if (ex.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)) return null
        val max = ex.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        return if (max > 0) (ex.getInt(Notification.EXTRA_PROGRESS, 0).toFloat() / max).coerceIn(0f, 1f) else null
    }

    private companion object {
        val MAP_APPS = listOf("com.google.android.apps.maps", "com.google.android.apps.mapslite", "com.waze", "com.here.app",
            "com.sygic", "com.tomtom", "net.osmand", "app.organicmaps", "com.mapswithme", "com.generalmagic.magicearth", "cz.seznam.mapy")
    }
}

/** Finds or draws the arrow for the next turn. */
object NavArrow {
    /** A white arrow: the app's own if it is a plain symbol, else drawn from the instruction. */
    fun glyph(ctx: Context, fromApp: Drawable?, m: Maneuver?): Drawable? {
        // Map apps send a black arrow for light notifications; on the black island it has to be white.
        if (fromApp != null && isSymbol(fromApp)) return whiteAndTrimmed(ctx, fromApp)
        return m?.let { ManeuverDrawable(it) }
    }

    /** A fresh copy: one drawable can't sit in several views with different sizes. */
    fun copy(d: Drawable): Drawable =
        if (d is ManeuverDrawable) ManeuverDrawable(d.m) else d.constantState?.newDrawable()?.mutate() ?: d

    private fun draw(d: Drawable, size: Int): Bitmap {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(b))
        return b
    }

    /** One grey tone with transparency around it, so it can be recoloured. */
    private fun isSymbol(d: Drawable): Boolean {
        val b = draw(d, 32)
        var visible = 0
        for (y in 0 until 32) for (x in 0 until 32) {
            val p = b.getPixel(x, y)
            if (Color.alpha(p) < 100) continue
            visible++
            val hi = max(Color.red(p), max(Color.green(p), Color.blue(p)))
            val lo = min(Color.red(p), min(Color.green(p), Color.blue(p)))
            if (hi - lo > 40) return false
        }
        return visible in 12..700
    }

    /** White, and without the empty border many of these bitmaps have. */
    private fun whiteAndTrimmed(ctx: Context, d: Drawable): Drawable {
        val size = 144
        val src = draw(d, size)
        val px = IntArray(size * size)
        src.getPixels(px, 0, size, 0, 0, size, size)
        var l = size; var t = size; var r = 0; var b = 0
        for (i in px.indices) if (Color.alpha(px[i]) > 24) {
            l = min(l, i % size); r = max(r, i % size); t = min(t, i / size); b = max(b, i / size)
        }
        val side = max(r - l, b - t) + 1
        val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, (side - (r - l + 1)) / 2f - l, (side - (b - t + 1)) / 2f - t, null)
        return BitmapDrawable(ctx.resources, out).apply { setTint(Palette.WHITE) }
    }
}

/** Rounded turn arrows, drawn in a 24 × 24 box. */
class ManeuverDrawable(val m: Maneuver) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    init {
        when (m) {
            Maneuver.STRAIGHT -> { line(12f, 21f, 12f, 3.5f); head(12f, 3.5f, -90f) }
            Maneuver.LEFT, Maneuver.RIGHT -> {
                path.moveTo(5f, 21f); path.lineTo(5f, 13f); path.quadTo(5f, 9f, 9f, 9f); path.lineTo(20f, 9f)
                head(20f, 9f, 0f)
            }
            Maneuver.SLIGHT_LEFT, Maneuver.SLIGHT_RIGHT -> {
                path.moveTo(8f, 21f); path.lineTo(8f, 14f); path.quadTo(8f, 12.2f, 9.3f, 11f); path.lineTo(17f, 4f)
                head(17f, 4f, -42f)
            }
            Maneuver.SHARP_LEFT, Maneuver.SHARP_RIGHT -> {
                path.moveTo(6f, 21f); path.lineTo(6f, 6f); path.quadTo(6f, 3f, 8f, 5.3f); path.lineTo(18f, 16f)
                head(18f, 16f, 47f)
            }
            Maneuver.UTURN -> {
                path.moveTo(6f, 21f); path.lineTo(6f, 9f)
                path.arcTo(RectF(6f, 3.5f, 17f, 14.5f), 180f, 180f)
                path.lineTo(17f, 18f); head(17f, 18f, 90f)
            }
            Maneuver.ROUNDABOUT -> {
                // Around the island and out to the left, so it doesn't read as a circle with an arrow.
                path.moveTo(14f, 21.5f); path.lineTo(14f, 15f)
                path.arcTo(RectF(8.5f, 4f, 19.5f, 15f), 90f, -270f)
                path.lineTo(3f, 9.5f); head(3f, 9.5f, 180f, 5f)
            }
            Maneuver.ARRIVE -> {
                path.addArc(RectF(5f, 2.5f, 19f, 16.5f), 160f, 220f)
                path.quadTo(17.2f, 15.6f, 12f, 21.5f)
                path.quadTo(6.8f, 15.6f, 5.42f, 11.9f)
                path.addCircle(12f, 9.5f, 1.4f, Path.Direction.CW)
            }
        }
        if (m == Maneuver.LEFT || m == Maneuver.SLIGHT_LEFT || m == Maneuver.SHARP_LEFT || m == Maneuver.UTURN) {
            path.transform(Matrix().apply { setScale(-1f, 1f, 12f, 12f) })
        }
    }

    private fun line(x1: Float, y1: Float, x2: Float, y2: Float) { path.moveTo(x1, y1); path.lineTo(x2, y2) }

    private fun head(x: Float, y: Float, deg: Float, len: Float = 6.4f) {
        for (side in listOf(-1, 1)) {
            val a = Math.toRadians((deg + 180 + side * 43).toDouble())
            line(x, y, x + (cos(a) * len).toFloat(), y + (sin(a) * len).toFloat())
        }
    }

    override fun draw(canvas: Canvas) {
        val save = canvas.save()
        val k = min(bounds.width(), bounds.height()) / 21f // the strokes keep clear of the box edge
        canvas.translate(bounds.exactCenterX() - 12 * k, bounds.exactCenterY() - 12.2f * k)
        canvas.scale(k, k)
        canvas.drawPath(path, paint)
        canvas.restoreToCount(save)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(f: ColorFilter?) { paint.colorFilter = f; invalidateSelf() }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** The way still to go, with a puck at the current position. */
private class RouteLine(context: Context) : View(context) {
    var fraction = 0f
        set(v) { if (field != v) { field = v; invalidate() } }
    var color = Palette.BLUE
        set(v) { if (field != v) { field = v; invalidate() } }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barH = context.dp(5)

    override fun onDraw(canvas: Canvas) {
        val r = height / 2f
        val x = r + (width - 2 * r) * fraction
        val top = (height - barH) / 2f
        paint.color = Palette.TRACK
        canvas.drawRoundRect(0f, top, width.toFloat(), top + barH, barH / 2, barH / 2, paint)
        paint.color = color
        canvas.drawRoundRect(x, top, width.toFloat(), top + barH, barH / 2, barH / 2, paint)
        paint.color = Palette.WHITE
        canvas.drawCircle(x, r, r, paint)
        paint.color = color
        canvas.drawCircle(x, r, r * 0.64f, paint)
    }
}

/** Small: the arrow and the distance (or arrival time). Big: the next turn, the route and buttons. */
class NavigationCard(ctx: Context) : Card(ctx) {
    private var data: IslandActivity.Navigation? = null

    private val smallIcon = leading(ImageView(ctx), 20, 20)
    private val smallText = trailing(ctx.text(14f, Palette.WHITE, 700).apply { fontFeatureSettings = "tnum" }, -2, -2)
    override val compactLeft: View get() = smallIcon
    override val compactRight: View get() = smallText
    // Only two widths, so counting down the metres doesn't make the pill breathe.
    override val compactSideDp get() = if ((data?.value?.length ?: 0) > 6) 64f else 52f

    override val expandedHeightDp: Float
        get() {
            val d = data ?: return 60f
            return 60f + (if (d.fraction != null) 28f else 0f) + (if (hasFooter(d)) 48f else 0f)
        }

    private fun hasFooter(d: IslandActivity.Navigation) = d.detail.isNotBlank() || d.actions.isNotEmpty()

    private val tile = FrameLayout(ctx)
    private val bigIcon = ImageView(ctx)
    private val headline = ctx.text(26f, Palette.WHITE, 700)
    private val instruction = ctx.text(16f, Palette.WHITE, 600)
    private val route = RouteLine(ctx)
    private val detail = ctx.text(15f, Palette.SECONDARY, 500)
    private val buttons = row()
    private val footer = row().apply {
        addView(detail, lp(0, -2, 1f, end = 10))
        addView(buttons, lp(-2, -2))
    }

    override val expanded: View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(row().apply {
            addView(tile.apply {
                addView(bigIcon, FrameLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36), Gravity.CENTER))
            }, lp(60, 60))
            addView(column(headline, instruction), lp(0, -2, 1f, start = 14))
        }, lp(-1, 60))
        addView(route, lp(-1, 16, top = 12))
        addView(footer, lp(-1, 38, top = 10))
    }

    override fun bind(a: IslandActivity) {
        val n = a as IslandActivity.Navigation
        val oldActions = data?.actions
        data = n
        val color = accent(Palette.BLUE)
        smallIcon.setImageDrawable(arrow())
        bigIcon.setImageDrawable(arrow())
        tile.background = rounded(color, ctx.dp(17))
        // A bright tile would swallow the white arrow.
        if (n.glyph && Color.luminance(color) > 0.6f) bigIcon.setColorFilter(Color.BLACK) else bigIcon.clearColorFilter()
        smallText.text = n.value ?: n.instruction
        smallText.setTextColor(accent(Palette.WHITE))

        headline.visibility = if (n.distance != null) View.VISIBLE else View.GONE
        headline.text = n.distance
        instruction.text = n.instruction
        instruction.textSize = if (n.distance != null) 16f else 19f
        instruction.maxLines = if (n.distance != null) 1 else 2
        route.visibility = if (n.fraction != null) View.VISIBLE else View.GONE
        route.fraction = n.fraction ?: 0f
        route.color = color
        footer.visibility = if (hasFooter(n)) View.VISIBLE else View.GONE
        detail.text = n.detail
        // Updates come every second; rebuilding the buttons each time would swallow taps.
        if (oldActions != n.actions) {
            buttons.removeAllViews()
            n.actions.forEachIndexed { i, act ->
                buttons.addView(ctx.pillButton(act.title, 0xFFFF6961.toInt(), 0x33FF453A) { act.intent?.sendSafely() },
                    lp(-2, -2, start = if (i > 0) 8 else 0))
            }
        }
    }

    private fun arrow(): Drawable = data?.icon?.let(NavArrow::copy) ?: ctx.icon(R.drawable.ic_navigation, Palette.WHITE)

    override fun minimalIcon(): Drawable = arrow()
    override fun open(): Boolean = data?.contentIntent?.sendSafely() ?: false
}
