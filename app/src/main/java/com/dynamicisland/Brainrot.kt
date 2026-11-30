package com.dynamicisland

import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.PowerManager
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import com.dynamicisland.sources.ReceiverSource
import com.dynamicisland.ui.Card
import com.dynamicisland.ui.Palette
import com.dynamicisland.ui.appIcon
import com.dynamicisland.ui.appLabel
import com.dynamicisland.ui.chronometer
import com.dynamicisland.ui.icon
import com.dynamicisland.ui.text
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

const val KEY_BRAINROT = "brainrot"

/** "42 min", "1 h 5 min", "under 1 min". */
fun spokenTime(ms: Long): String {
    val m = ms / 60_000
    return when {
        m < 1 -> "under 1 min"
        m < 60 -> "$m min"
        m % 60 == 0L -> "${m / 60} h"
        else -> "${m / 60} h ${m % 60} min"
    }
}

/** Time and opens per app for today only. Kept in its own file, which is excluded from backups. */
class BrainrotStats(ctx: Context) {
    private val sp = ctx.getSharedPreferences("brainrot", Context.MODE_PRIVATE)

    private fun rollOver() {
        val today = LocalDate.now().toString()
        if (sp.getString("day", null) != today) sp.edit().clear().putString("day", today).apply()
    }

    fun time(pkg: String): Long { rollOver(); return sp.getLong("t.$pkg", 0) }
    fun opens(pkg: String): Int { rollOver(); return sp.getInt("o.$pkg", 0) }
    fun total(pkgs: Collection<String>): Long { rollOver(); return pkgs.sumOf { sp.getLong("t.$it", 0) } }

    fun addTime(pkg: String, ms: Long) {
        rollOver()
        // Scrolling past midnight: only the part after it belongs to today.
        val part = ms.coerceIn(0, ChronoUnit.MILLIS.between(LocalTime.MIDNIGHT, LocalTime.now()))
        sp.edit().putLong("t.$pkg", sp.getLong("t.$pkg", 0) + part).apply()
    }

    fun addOpen(pkg: String) {
        rollOver()
        sp.edit().putInt("o.$pkg", sp.getInt("o.$pkg", 0) + 1).apply()
    }
}

/**
 * Counts the time spent in the chosen apps while one of them is in front. The accessibility service
 * only passes on which app's window opened; nothing on the screen is read.
 */
class BrainrotSource(c: IslandController) :
    ReceiverSource(c, Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF, Intent.ACTION_USER_PRESENT) {

    private class Visit(val pkg: String) {
        var before = 0L
        var since = 0L
        var leftAt = 0L
        fun ms(now: Long) = before + now - since
    }

    private val pm = c.ctx.getSystemService(PowerManager::class.java)
    private val km = c.ctx.getSystemService(KeyguardManager::class.java)
    private val stats = BrainrotStats(c.ctx)
    private val visits = HashMap<String, Visit>()
    private val isActivity = HashMap<String, Boolean>()
    private var foreground: String? = null
    private var open: Visit? = null
    private var savedAt = 0L

    private val tick = Runnable { onTick() }

    override fun handle(intent: Intent, initial: Boolean) = update()

    /** A window of [pkg] opened. Only real screens count: keyboards, the shade, dialogs and overlays don't leave the app. */
    fun onWindow(pkg: String, cls: String) {
        if (!running || pkg == foreground) return
        if (pkg !in c.prefs.timerApps && !isActivity(pkg, cls)) return
        foreground = pkg
        update()
    }

    private fun isActivity(pkg: String, cls: String): Boolean {
        if (isActivity.size > 300) isActivity.clear()
        return isActivity.getOrPut("$pkg/$cls") {
            runCatching { ctx.packageManager.getActivityInfo(ComponentName(pkg, cls), 0) }.isSuccess
        }
    }

    /** Starts, pauses or keeps the visit, depending on what is in front and whether the screen is in use. */
    private fun update() {
        if (!running) return
        val want = foreground?.takeIf { it in c.prefs.timerApps && pm.isInteractive && !km.isKeyguardLocked }
        if (open?.pkg == want) return
        leave()
        if (want != null) enter(want)
    }

    /** A setting changed: the app may have been taken off the list, or the look may be different. */
    fun refresh() {
        update()
        publish()
    }

    private fun enter(pkg: String) {
        val now = SystemClock.elapsedRealtime()
        val old = visits[pkg]?.takeIf { now - it.leftAt < SAME_VISIT_MS }
        val v = old ?: Visit(pkg).also { visits[pkg] = it; stats.addOpen(pkg) }
        v.since = now
        open = v
        savedAt = now
        publish()
        if (old == null) c.peek(KEY_BRAINROT, 2500, Feature.BRAINROT)
        scheduleTick(v)
    }

    private fun leave() {
        val v = open ?: return
        c.handler.removeCallbacks(tick)
        save()
        val now = SystemClock.elapsedRealtime()
        v.before = v.ms(now)
        v.leftAt = now
        open = null
        c.removeOngoing(KEY_BRAINROT)
    }

    private fun save() {
        val v = open ?: return
        val now = SystemClock.elapsedRealtime()
        stats.addTime(v.pkg, now - savedAt)
        savedAt = now
    }

    private fun publish() {
        val v = open ?: return
        save()
        c.setOngoing(IslandActivity.Brainrot(
            packageName = v.pkg,
            label = ctx.appLabel(v.pkg) ?: v.pkg,
            icon = ctx.appIcon(v.pkg),
            base = v.since - v.before,
            todayMs = stats.time(v.pkg),
            opens = stats.opens(v.pkg),
            allMs = stats.total(c.prefs.timerApps),
        ))
    }

    /** Once per full minute of the visit. */
    private fun scheduleTick(v: Visit) {
        c.handler.removeCallbacks(tick)
        c.handler.postDelayed(tick, 60_000 - v.ms(SystemClock.elapsedRealtime()) % 60_000 + 30)
    }

    private fun onTick() {
        val v = open ?: return
        publish()
        val minutes = (v.ms(SystemClock.elapsedRealtime()) / 60_000).toInt()
        val every = c.prefs.timerNudge.minutes
        if (every > 0 && minutes > 0 && minutes % every == 0) nudge(v, minutes)
        scheduleTick(v)
    }

    private fun nudge(v: Visit, minutes: Int) {
        val rule = c.prefs.actRule(Feature.BRAINROT)
        c.alert(AlertData(ctx.appIcon(v.pkg) ?: ctx.icon(R.drawable.ic_timer, Palette.WHITE), null, "${spokenTime(minutes * 60_000L)} on ${ctx.appLabel(v.pkg) ?: "this app"}",
            "${spokenTime(stats.time(v.pkg))} today", AlertStyle.BANNER, 4000, group = KEY_BRAINROT,
            anim = rule.anim, effect = rule.effect,
            accent = rule.color.takeIf { it != 0 } ?: c.prefs.timerColors.color(minutes * 60_000L)))
    }

    override fun onStopped() {
        leave()
        visits.clear()
        isActivity.clear()
        foreground = null
    }

    private companion object {
        /** Coming back this quickly (a share sheet, a short reply) continues the same visit. */
        const val SAME_VISIT_MS = 30_000L
    }
}

class BrainrotCard(ctx: Context, private val c: IslandController) : Card(ctx) {
    private var data: IslandActivity.Brainrot? = null
    /** Past an hour the time gets wider ("1:02:33"). */
    override val compactSideDp get() = if (elapsed() >= 3_600_000) 60f else 46f
    override val expandedHeightDp get() = 58f

    private val smallIcon = leading(ImageView(ctx), 20, 20)
    private val smallTime = ctx.chronometer(13f, Palette.WHITE)
    override val compactLeft: View get() = smallIcon
    override val compactRight: View = trailing(smallTime, -2, -2)

    private val bigIcon = ImageView(ctx)
    private val title = ctx.text(13f, Palette.SECONDARY)
    private val bigTime = ctx.chronometer(24f, Palette.WHITE)
    private val todayLabel = ctx.text(12f, Palette.SECONDARY)
    private val today = ctx.text(15f, Palette.WHITE, 600)
    private val opens = ctx.text(12f, Palette.SECONDARY)
    override val expanded: View = row().apply {
        addView(bigIcon, lp(42, 42))
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(bigTime, lp(-2, -2, top = 2))
        }, lp(0, -2, 1f, start = 12, end = 8))
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            addView(todayLabel, lp(-2, -2))
            addView(today, lp(-2, -2, top = 1))
            addView(opens, lp(-2, -2, top = 1))
        }, lp(-2, -2))
    }

    init {
        // The colour follows the time, also between two binds. Only the visible one ticks.
        for (ch in listOf(smallTime, bigTime)) ch.setOnChronometerTickListener { paint() }
    }

    private fun elapsed() = data?.let { SystemClock.elapsedRealtime() - it.base } ?: 0L

    private fun paint() {
        val color = accent(c.prefs.timerColors.color(elapsed()))
        if (smallTime.currentTextColor == color) return
        smallTime.setTextColor(color)
        bigTime.setTextColor(color)
    }

    override fun bind(a: IslandActivity) {
        val b = a as IslandActivity.Brainrot
        val iconChanged = data?.packageName != b.packageName
        val baseChanged = data?.base != b.base
        data = b
        if (iconChanged) {
            val icon = b.icon ?: ctx.icon(R.drawable.ic_timer, Palette.WHITE)
            smallIcon.setImageDrawable(icon)
            bigIcon.setImageDrawable(icon.constantState?.newDrawable()?.mutate() ?: icon)
        }
        if (baseChanged) for (ch in listOf(smallTime, bigTime)) {
            ch.base = b.base
            ch.start()
        }
        title.text = b.label
        // With several apps counted, the total for all of them says more.
        val others = b.allMs - b.todayMs >= 60_000
        todayLabel.text = if (others) "${spokenTime(b.allMs)} in all apps" else "Today"
        today.text = if (others) "${spokenTime(b.todayMs)} today" else spokenTime(b.todayMs)
        opens.text = if (b.opens == 1) "Opened once" else "Opened ${b.opens} times"
        paint()
    }

    override fun minimalIcon(): Drawable? =
        data?.icon?.constantState?.newDrawable()?.mutate() ?: ctx.icon(R.drawable.ic_timer, Palette.WHITE)
}
