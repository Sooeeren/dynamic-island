package com.dynamicisland.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.dynamicisland.AlertData
import com.dynamicisland.AlertStyle
import com.dynamicisland.IslandActivity
import com.dynamicisland.IslandController
import com.dynamicisland.KEY_CHARGING
import com.dynamicisland.R
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * How one activity looks in the island: a compact pair of views flanking the camera,
 * and an expanded card shown below it.
 */
abstract class Card(protected val ctx: Context) {
    /** Extra width each side of the idle pill in compact mode. */
    open val compactSideDp: Float get() = 44f
    /** Height of the expanded body (not counting the band around the camera). */
    open val expandedHeightDp: Float get() = 60f

    /** Opened by the user, not just popped up for a moment: a card may show more then. */
    open var detailed = false
    /** How long the opened card stays without being touched. */
    open val stayMs: Long get() = 8000

    abstract val compactLeft: View
    abstract val compactRight: View
    abstract val expanded: View

    open fun bind(a: IslandActivity) {}

    /** Colour the user picked for this activity; null = the card's own default. */
    var accentOverride: Int? = null
    protected fun accent(default: Int) = accentOverride ?: default

    /** Icon for the small bubble shown when this is the second running activity. */
    open fun minimalIcon(): Drawable? = null

    /** Long-press / tap on the expanded card. Return true if something was opened. */
    open fun open(): Boolean = false

    protected fun <T : View> leading(v: T, w: Int, h: Int): T = v.apply {
        layoutParams = FrameLayout.LayoutParams(ctx.dpi(w), ctx.dpi(h), Gravity.CENTER_VERTICAL or Gravity.START)
    }

    /** Sizes in dp; pass MATCH (-1) / WRAP (-2) for the layout constants. */
    protected fun <T : View> trailing(v: T, w: Int, h: Int): T = v.apply {
        layoutParams = FrameLayout.LayoutParams(
            if (w < 0) w else ctx.dpi(w),
            if (h < 0) h else ctx.dpi(h),
            Gravity.CENTER_VERTICAL or Gravity.END,
        )
    }

    protected fun iconView(res: Int, tint: Int) = ImageView(ctx).apply { setImageDrawable(ctx.icon(res, tint)) }

    protected fun row(vararg children: View): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        children.forEach { addView(it) }
    }

    protected fun column(vararg children: View): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        children.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { if (i > 0) topMargin = ctx.dpi(3) })
        }
    }

    protected fun lp(w: Int, h: Int, weight: Float = 0f, start: Int = 0, end: Int = 0, top: Int = 0) =
        LinearLayout.LayoutParams(
            if (w < 0) w else ctx.dpi(w),
            if (h < 0) h else ctx.dpi(h),
            weight,
        ).apply {
            marginStart = ctx.dpi(start); marginEnd = ctx.dpi(end); topMargin = ctx.dpi(top)
        }

    /** Standard expanded layout: leading visual, title + subtitle, optional trailing view. */
    protected fun standardRow(lead: View, leadDp: Int, title: TextView, subtitle: TextView, trailing: View?): LinearLayout {
        val texts = column(title, subtitle)
        return row().apply {
            addView(lead, lp(leadDp, leadDp))
            addView(texts, lp(0, -2, 1f, start = 12, end = 8))
            if (trailing != null) addView(trailing, lp(-2, -2))
        }
    }
}

private const val MATCH = -1
private const val WRAP = -2

class MusicCard(ctx: Context, private val ctl: IslandController) : Card(ctx) {
    private var data: IslandActivity.Music? = null

    override val compactSideDp get() = 40f
    override val expandedHeightDp get() = 148f

    private val smallArt = leading(RoundedImageView(ctx, ctx.dp(6)), 24, 24)
    private val smallViz = trailing(VisualizerView(ctx), 22, 16)
    override val compactLeft: View get() = smallArt
    override val compactRight: View get() = smallViz

    private val bigArt = RoundedImageView(ctx, ctx.dp(12))
    private val title = ctx.text(15f, Palette.WHITE, 600)
    private val artist = ctx.text(13f, Palette.SECONDARY)
    private val bigViz = VisualizerView(ctx)
    private val progress = ProgressLine(ctx)
    private val elapsed = ctx.text(11f, Palette.SECONDARY)
    private val remaining = ctx.text(11f, Palette.SECONDARY)

    private val prev = ctx.iconButton(R.drawable.ic_prev, 44, 26) { transport { it.skipToPrevious() } }
    private val play = ctx.iconButton(R.drawable.ic_pause, 50, 34) {
        val d = data ?: return@iconButton
        transport { if (d.playing) it.pause() else it.play() }
    }
    private val next = ctx.iconButton(R.drawable.ic_next, 44, 26) { transport { it.skipToNext() } }

    private val ticker = object : Runnable {
        override fun run() {
            updateProgress()
            if (expanded.isAttachedToWindow) expanded.postDelayed(this, 500)
        }
    }

    override val expanded: View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        val header = row().apply {
            addView(bigArt, lp(56, 56))
            addView(column(title, artist), lp(0, WRAP, 1f, start = 12, end = 10))
            addView(bigViz, lp(26, 20))
        }
        addView(header, lp(MATCH, WRAP))
        val bar = row().apply {
            addView(elapsed, lp(40, WRAP))
            addView(progress, lp(0, 20, 1f, start = 6, end = 6))
            addView(remaining, lp(40, WRAP))
        }
        remaining.gravity = Gravity.END
        addView(bar, lp(MATCH, WRAP, top = 6))
        // Drag the progress bar to seek.
        progress.onSeek = { f ->
            ctl.onUserInteraction()
            data?.let { m -> if (m.duration > 0) m.controller?.transportControls?.seekTo((f * m.duration).toLong()) }
        }
        val controls = row(prev, View(ctx), play, View(ctx), next).apply { gravity = Gravity.CENTER }
        controls.getChildAt(1).layoutParams = lp(28, 1)
        controls.getChildAt(3).layoutParams = lp(28, 1)
        addView(controls, lp(MATCH, WRAP, top = 6))
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { v.post(ticker) }
            override fun onViewDetachedFromWindow(v: View) { v.removeCallbacks(ticker) }
        })
        isClickable = false
    }

    private fun transport(block: (android.media.session.MediaController.TransportControls) -> Unit) {
        ctl.onUserInteraction()
        data?.controller?.transportControls?.let(block)
    }

    override fun bind(a: IslandActivity) {
        val m = a as IslandActivity.Music
        data = m
        if (m.art != null) {
            smallArt.setImageBitmap(m.art); bigArt.setImageBitmap(m.art)
            smallArt.background = null; bigArt.background = null
            smallArt.setPadding(0, 0, 0, 0); bigArt.setPadding(0, 0, 0, 0)
        } else {
            val fallback = m.appIcon ?: ctx.icon(R.drawable.ic_music, Palette.WHITE)
            smallArt.setImageDrawable(fallback); bigArt.setImageDrawable(fallback.constantState?.newDrawable()?.mutate() ?: fallback)
            if (m.appIcon == null) {
                smallArt.background = rounded(0xFF2C2C30.toInt(), 0f); bigArt.background = rounded(0xFF2C2C30.toInt(), 0f)
                smallArt.setPadding(ctx.dpi(4), ctx.dpi(4), ctx.dpi(4), ctx.dpi(4))
                bigArt.setPadding(ctx.dpi(12), ctx.dpi(12), ctx.dpi(12), ctx.dpi(12))
            }
        }
        val acc = accent(m.accent)
        smallViz.color = acc; bigViz.color = acc
        smallViz.playing = m.playing; bigViz.playing = m.playing
        title.text = m.title
        artist.text = m.artist
        artist.visibility = if (m.artist.isBlank()) View.GONE else View.VISIBLE
        play.setButtonIcon(if (m.playing) R.drawable.ic_pause else R.drawable.ic_play)
        progress.color = acc
        updateProgress()
    }

    private fun updateProgress() {
        val m = data ?: return
        val pos = m.currentPosition()
        if (m.duration > 0) {
            progress.visibility = View.VISIBLE
            progress.fraction = pos.toFloat() / m.duration
            elapsed.text = formatDuration(pos)
            remaining.text = "-" + formatDuration(m.duration - pos)
        } else {
            progress.fraction = 0f
            elapsed.text = formatDuration(pos)
            remaining.text = ""
        }
    }

    override fun minimalIcon(): Drawable? {
        val m = data ?: return null
        return m.art?.let { BitmapDrawable(ctx.resources, it) } ?: m.appIcon ?: ctx.icon(R.drawable.ic_music, accent(Palette.WHITE))
    }

    override fun open(): Boolean {
        val m = data ?: return false
        m.controller?.sessionActivity?.let { if (it.sendSafely()) return true }
        val launch = m.packageName?.let { ctx.packageManager.getLaunchIntentForPackage(it) } ?: return false
        return ctx.startSafely(launch)
    }
}

class ChargingCard(ctx: Context, private val ctl: IslandController) : Card(ctx) {
    override val compactSideDp get() = 42f
    override val expandedHeightDp get() = if (showStats) 56f + 8f + 52f * ((stats.count + 2) / 3) else 56f
    override val stayMs get() = if (showStats) 30_000L else super.stayMs

    private val bolt = leading(iconView(R.drawable.ic_bolt, Palette.GREEN), 18, 18)
    private val pct = trailing(ctx.text(13f, Palette.GREEN, 600), WRAP, WRAP)
    override val compactLeft: View get() = bolt
    override val compactRight: View get() = pct

    private val title = ctx.text(16f, Palette.WHITE, 600)
    private val subtitle = ctx.text(13f, Palette.SECONDARY)
    private val bigPct = ctx.text(26f, Palette.GREEN, 600)
    private val battery = BatteryView(ctx)

    private val stats = ChargeStatsView(ctx)
    private val showStats get() = detailed && ctl.prefs.chargeStats

    override var detailed = false
        set(v) {
            field = v
            stats.visibility = if (showStats) View.VISIBLE else View.GONE
            if (showStats) stats.refresh()
        }

    override val expanded: View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(row().apply {
            addView(column(title, subtitle), lp(0, WRAP, 1f, end = 8))
            addView(bigPct, lp(WRAP, WRAP, end = 10))
            addView(battery, lp(46, 22))
        }, lp(MATCH, 56))
        addView(stats.apply { visibility = View.GONE }, lp(MATCH, WRAP, top = 8))
    }

    override fun bind(a: IslandActivity) {
        val c = a as IslandActivity.Charging
        stats.charging = c
        val color = if (c.level <= 20 && !c.full) Palette.YELLOW else accent(Palette.GREEN)
        lastColor = color
        pct.text = "${c.level}%"
        pct.setTextColor(color)
        bolt.setColorFilter(color)
        bigPct.text = "${c.level}%"
        bigPct.setTextColor(color)
        battery.level = c.level
        battery.color = color
        battery.charging = !c.full
        title.text = if (c.full) "Charged" else "Charging"
        subtitle.text = when {
            c.full -> "Battery is full"
            c.timeToFullMs > 0 -> "Full in " + humanTime(c.timeToFullMs)
            else -> "Connected to power"
        }
    }

    private var lastColor = Palette.GREEN
    override fun minimalIcon(): Drawable = ctx.icon(R.drawable.ic_bolt, lastColor)

    private fun humanTime(ms: Long): String {
        val min = (ms / 60_000).coerceAtLeast(1)
        return if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"
    }

    override fun open() = ctx.startSafely(Intent(Intent.ACTION_POWER_USAGE_SUMMARY))
}

/** Tiles with what the battery reports right now. Only refreshes while it is on screen. */
private class ChargeStatsView(context: Context) : LinearLayout(context) {
    var charging: IslandActivity.Charging? = null
    /** Number of tiles; what the phone doesn't report has none. */
    var count = 0
        private set

    private val bm = context.getSystemService(BatteryManager::class.java)
    private val values = ArrayList<TextView>()
    private var labels = emptyList<String>()
    private var watts: Float? = null
    private var peak = 0f
    private val tick = object : Runnable {
        override fun run() {
            if (visibility == VISIBLE) refresh()
            postDelayed(this, 1000)
        }
    }

    init { orientation = VERTICAL }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); removeCallbacks(tick); postDelayed(tick, 1000) }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(tick); watts = null }

    fun refresh() {
        val list = read()
        if (list.map { it.first } != labels) build(list.map { it.first })
        list.forEachIndexed { i, (_, v) -> if (values[i].text.toString() != v) values[i].text = v }
    }

    private fun build(names: List<String>) {
        labels = names
        count = names.size
        values.clear()
        removeAllViews()
        names.chunked(3).forEachIndexed { r, chunk ->
            addView(LinearLayout(context).apply {
                for (i in 0 until 3) addView(chunk.getOrNull(i)?.let(::tile) ?: View(context),
                    LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { if (i > 0) marginStart = context.dpi(6) })
            }, LayoutParams(LayoutParams.MATCH_PARENT, context.dpi(46)).apply { if (r > 0) topMargin = context.dpi(6) })
        }
    }

    private fun tile(label: String) = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        background = rounded(0x1AFFFFFF, context.dp(12))
        setPadding(context.dpi(11), 0, context.dpi(6), 0)
        addView(context.text(11f, Palette.SECONDARY).apply { text = label })
        val v = context.text(15f, Palette.WHITE, 600).apply { fontFeatureSettings = "tnum" }
        values += v
        addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = context.dpi(2) })
    }

    private fun read(): List<Pair<String, String>> {
        val c = charging ?: return emptyList()
        // Previews show a typical fast charger instead of this phone's (maybe unplugged) battery.
        val sample = c.key != KEY_CHARGING
        val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        fun extra(name: String) = i?.getIntExtra(name, -1) ?: -1
        val volts = if (sample) 4.31f else extra(BatteryManager.EXTRA_VOLTAGE).takeIf { it > 0 }
            ?.let { if (it > 1000) it / 1000f else it.toFloat() } // a few phones report whole volts
        val amps = if (sample) 5.4f else amps(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW), c.full)
        val temp = if (sample) 31.5f else extra(BatteryManager.EXTRA_TEMPERATURE).takeIf { it > 0 }?.let { it / 10f }
        if (volts != null && amps != null) {
            // The current jumps around from one reading to the next.
            val w = volts * amps
            val smooth = watts?.let { it + (w - it) * 0.4f } ?: w
            watts = smooth
            peak = max(peak, smooth)
        }
        val out = ArrayList<Pair<String, String>>()
        watts?.let { out += "Power" to "%.1f W".format(it) }
        volts?.let { out += "Voltage" to "%.2f V".format(it) }
        amps?.let { out += "Current" to if (it < 1f) "${(it * 1000).roundToInt()} mA" else "%.2f A".format(it) }
        temp?.let { out += "Temperature" to "%.1f °C".format(it) }
        out += "Charger" to when (if (sample) BatteryManager.BATTERY_PLUGGED_AC else extra(BatteryManager.EXTRA_PLUGGED)) {
            BatteryManager.BATTERY_PLUGGED_AC -> "Adapter"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
            BatteryManager.BATTERY_PLUGGED_DOCK -> "Dock"
            else -> "Connected"
        }
        val health = when (if (sample) BatteryManager.BATTERY_HEALTH_GOOD else extra(BatteryManager.EXTRA_HEALTH)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Too hot"
            BatteryManager.BATTERY_HEALTH_COLD -> "Too cold"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Overvoltage"
            BatteryManager.BATTERY_HEALTH_DEAD, BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Faulty"
            else -> null
        }
        val cycles = if (!sample && Build.VERSION.SDK_INT >= 34) extra(BatteryManager.EXTRA_CYCLE_COUNT) else -1
        // Nothing wrong? Then the cycle count says more.
        if (cycles > 0 && (health == null || health == "Good")) out += "Cycles" to cycles.toString()
        else health?.let { out += "Health" to it }
        if (watts != null) out += "Peak" to "%.1f W".format(peak)
        c.since?.let {
            val min = (SystemClock.elapsedRealtime() - it) / 60_000
            out += "Charged" to "+${(c.level - c.startLevel).coerceAtLeast(0)}%"
            out += "Plugged in" to if (min >= 60) "${min / 60} h ${min % 60} m" else "$min min"
        }
        return out
    }

    /** Documented as µA, but some phones report mA; the sign also differs, so only the size counts. */
    private fun amps(raw: Int, full: Boolean): Float? {
        if (raw == Int.MIN_VALUE) return null
        if (raw == 0) return if (full) 0f else null
        val v = abs(raw.toFloat())
        return if (v >= 100 && v < 10_000 && !full) v / 1000f else v / 1_000_000f
    }
}

class HotspotCard(ctx: Context) : Card(ctx) {
    override val compactSideDp get() = 36f
    override val expandedHeightDp get() = 48f

    private val hsIcon = leading(iconView(R.drawable.ic_hotspot, Palette.GREEN), 18, 18)
    private val hsDot = trailing(PulseDot(ctx, Palette.GREEN), 9, 9)
    override val compactLeft: View get() = hsIcon
    override val compactRight: View get() = hsDot

    override fun bind(a: IslandActivity) {
        val c = accent(Palette.GREEN)
        hsIcon.setColorFilter(c); hsDot.color = c
    }

    override fun minimalIcon(): Drawable = ctx.icon(R.drawable.ic_hotspot, accent(Palette.GREEN))

    override val expanded: View = standardRow(
        ctx.iconDisc(R.drawable.ic_hotspot, Palette.GREEN), 40,
        ctx.text(16f, Palette.WHITE, 600).apply { text = "Personal Hotspot" },
        ctx.text(13f, Palette.SECONDARY).apply { text = "Sharing your mobile connection" },
        ctx.pillButton("Settings") { open() },
    )

    override fun open(): Boolean {
        val tether = Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.TetherSettings"))
        return ctx.startSafely(tether) || ctx.startSafely(Intent(Settings.ACTION_WIRELESS_SETTINGS))
    }
}

class TorchCard(ctx: Context, private val ctl: IslandController) : Card(ctx) {
    private var data: IslandActivity.Flashlight? = null
    override val compactSideDp get() = 36f
    override val expandedHeightDp get() = 48f

    private val tIcon = leading(iconView(R.drawable.ic_flashlight, Palette.YELLOW), 18, 18)
    private val tDot = trailing(PulseDot(ctx, Palette.YELLOW), 9, 9)
    override val compactLeft: View get() = tIcon
    override val compactRight: View get() = tDot
    override fun minimalIcon(): Drawable = ctx.icon(R.drawable.ic_flashlight, accent(Palette.YELLOW))

    override val expanded: View = standardRow(
        ctx.iconDisc(R.drawable.ic_flashlight, Palette.YELLOW), 40,
        ctx.text(16f, Palette.WHITE, 600).apply { text = "Flashlight" },
        ctx.text(13f, Palette.SECONDARY).apply { text = "On" },
        ctx.pillButton("Turn off", Palette.YELLOW, 0x33FFD60A) { data?.let { ctl.turnOffTorch(it) } },
    )

    override fun bind(a: IslandActivity) {
        data = a as IslandActivity.Flashlight
        val c = accent(Palette.YELLOW)
        tIcon.setColorFilter(c); tDot.color = c
    }
}

class CallCard(ctx: Context) : Card(ctx) {
    private var data: IslandActivity.Call? = null
    override val compactSideDp get() = 50f
    override val expandedHeightDp get() = 56f

    override val compactLeft: View = leading(iconView(R.drawable.ic_call, Palette.GREEN), 18, 18)
    private val timer = Chronometer(ctx).apply {
        textSize = 13f
        setTextColor(Palette.GREEN)
        includeFontPadding = false
    }
    private val incomingLabel = ctx.text(13f, Palette.GREEN, 600).apply { text = "Call" }
    override val compactRight: View = trailing(FrameLayout(ctx).apply {
        addView(timer, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER_VERTICAL or Gravity.END))
        addView(incomingLabel, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER_VERTICAL or Gravity.END))
    }, MATCH, MATCH)

    private val avatar = RoundedImageView(ctx, -1f)
    private val title = ctx.text(16f, Palette.WHITE, 600)
    private val subtitle = ctx.text(13f, Palette.SECONDARY)
    private val actions = row()
    override val expanded: View = standardRow(avatar, 44, title, subtitle, actions)

    override fun bind(a: IslandActivity) {
        val c = a as IslandActivity.Call
        data = c
        if (c.startedAt != null && !c.incoming) {
            timer.base = SystemClock.elapsedRealtime() - (System.currentTimeMillis() - c.startedAt)
            timer.start()
            timer.visibility = View.VISIBLE; incomingLabel.visibility = View.GONE
        } else {
            timer.stop()
            timer.visibility = View.GONE; incomingLabel.visibility = View.VISIBLE
            incomingLabel.text = if (c.incoming) "Incoming" else "Call"
        }
        if (c.icon != null) {
            avatar.setImageDrawable(c.icon); avatar.background = null; avatar.setPadding(0, 0, 0, 0)
        } else {
            avatar.setImageDrawable(ctx.icon(R.drawable.ic_call, Palette.GREEN))
            avatar.background = oval(0x3330D158)
            avatar.setPadding(ctx.dpi(11), ctx.dpi(11), ctx.dpi(11), ctx.dpi(11))
        }
        title.text = c.title
        subtitle.text = c.text.ifBlank { if (c.incoming) "Incoming call" else "Ongoing call" }

        actions.removeAllViews()
        c.actions.take(2).forEachIndexed { i, act ->
            val t = act.title.lowercase()
            val decline = DECLINE.any { t.contains(it) }
            val answer = ANSWER.any { t.contains(it) }
            val click = { act.intent?.sendSafely(); Unit }
            val v: View = when {
                decline -> ctx.iconButton(R.drawable.ic_call_end, 44, 24, Palette.WHITE, Palette.RED, click)
                answer -> ctx.iconButton(R.drawable.ic_call, 44, 22, Palette.WHITE, Palette.GREEN, click)
                else -> ctx.pillButton(act.title, onClick = click)
            }
            actions.addView(v, lp(if (v is TextView) WRAP else 44, if (v is TextView) WRAP else 44, start = if (i > 0) 10 else 0))
        }
    }

    override fun open(): Boolean = data?.contentIntent?.sendSafely() ?: false
    override fun minimalIcon(): Drawable = ctx.icon(R.drawable.ic_call, Palette.GREEN)

    companion object {
        private val DECLINE = listOf("decline", "reject", "hang", "end", "dismiss", "ablehnen", "auflegen", "beenden")
        private val ANSWER = listOf("answer", "accept", "annehmen", "antworten")
    }
}

/** A one-off message, either as a wide pill (WIDE) or a small dropped-down card (BANNER). */
class AlertCard(ctx: Context, private val data: AlertData, private val ctl: IslandController) : Card(ctx) {
    override val compactSideDp get() = 66f
    override val expandedHeightDp get() =
        (if (data.subtitle.isNullOrBlank()) 40f else 48f) + if (replying) 56f else 0f

    /** Inline reply mode: a text field appears under the message and the island takes keyboard focus. */
    var replying = false
        private set

    private val input by lazy {
        android.widget.EditText(ctx).apply {
            setTextColor(Palette.WHITE)
            setHintTextColor(Palette.SECONDARY)
            hint = "Reply"
            textSize = 15f
            maxLines = 1
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
            background = rounded(0x26FFFFFF, ctx.dp(20))
            setPadding(ctx.dpi(16), ctx.dpi(8), ctx.dpi(16), ctx.dpi(8))
            setOnEditorActionListener { _, _, _ -> send(); true }
        }
    }
    private val replyRow by lazy {
        row().apply {
            visibility = View.GONE
            addView(input, lp(0, 40, 1f, end = 8))
            addView(ctx.iconButton(R.drawable.ic_send, 40, 20, Palette.WHITE, IslandTheme.accent.takeIf { it != Palette.WHITE } ?: Palette.BLUE) { send() },
                lp(40, 40))
        }
    }

    private var replyButton: View? = null

    fun beginReply() {
        if (data.reply == null) return
        replying = true
        // Replying straight from the messages list can start before the card was ever shown.
        if (expanded.parent == null) expanded.requestLayout()
        replyButton?.visibility = View.GONE
        replyRow.visibility = View.VISIBLE
        input.requestFocus()
        input.postDelayed({
            ctx.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                ?.showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }, 150)
    }

    private fun send() {
        val text = input.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        data.reply?.invoke(text)
        ctl.endReply(this, sent = true)
    }

    override val compactLeft: View by lazy {
        leading(ImageView(ctx).apply {
            setImageDrawable(data.icon)
            data.tint?.let { setColorFilter(it) }
        }, 20, 20)
    }
    override val compactRight: View by lazy {
        trailing(ctx.text(13f, data.accent ?: data.tint ?: Palette.WHITE, 600).apply { text = data.title }, WRAP, WRAP)
    }

    override val expanded: View by lazy {
        val lead: View = if (data.tint != null) {
            FrameLayout(ctx).apply {
                background = oval((data.tint and 0x00FFFFFF) or 0x33000000)
                addView(ImageView(ctx).apply { setImageDrawable(data.icon); setColorFilter(data.tint) },
                    FrameLayout.LayoutParams(ctx.dpi(22), ctx.dpi(22), Gravity.CENTER))
            }
        } else {
            RoundedImageView(ctx, -1f).apply {
                setImageDrawable(data.icon)
                if (data.icon == null) visibility = View.GONE
            }
        }
        val title = ctx.text(15f, data.accent ?: Palette.WHITE, 600).apply { text = data.title }
        val sub = ctx.text(13f, Palette.SECONDARY, lines = 2).apply {
            text = data.subtitle
            visibility = if (data.subtitle.isNullOrBlank()) View.GONE else View.VISIBLE
        }
        replyButton = if (data.reply != null) {
            ctx.pillButton("Reply") { ctl.startReply(this) }
        } else null
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(standardRow(lead, 38, title, sub, replyButton), lp(MATCH, WRAP))
            addView(replyRow, lp(MATCH, WRAP, top = 14))
        }
    }

    val style: AlertStyle get() = data.style

    override fun open(): Boolean {
        val click = data.onClick ?: return false
        click()
        return true
    }
}
