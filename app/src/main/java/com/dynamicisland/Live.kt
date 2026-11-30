package com.dynamicisland

import android.app.Notification
import android.content.Context
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.view.Gravity
import android.view.View
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.dynamicisland.ui.Card
import com.dynamicisland.ui.Palette
import com.dynamicisland.ui.ProgressLine
import com.dynamicisland.ui.PulseDot
import com.dynamicisland.ui.RingView
import com.dynamicisland.ui.appIcon
import com.dynamicisland.ui.appLabel
import com.dynamicisland.ui.dpi
import com.dynamicisland.ui.icon
import com.dynamicisland.ui.iconDisc
import com.dynamicisland.ui.pillButton
import com.dynamicisland.ui.sendSafely
import com.dynamicisland.ui.text

/** What kind of live notification something is. Decides icon, colour, priority and which setting controls it. */
enum class LiveKind(val title: String, val icon: Int, val color: Int, val feature: Feature, val priority: Int) {
    DELIVERY("Delivery", R.drawable.ic_delivery, 0xFFFF9F0A.toInt(), Feature.DELIVERY, 70),
    RIDE("Ride", R.drawable.ic_car, 0xFFFFFFFF.toInt(), Feature.DELIVERY, 72),
    FLIGHT("Flight", R.drawable.ic_airplane, 0xFF0A84FF.toInt(), Feature.TRAVEL, 66),
    TRANSIT("Transit", R.drawable.ic_train, 0xFF0A84FF.toInt(), Feature.TRAVEL, 64),
    PARK("Theme park", R.drawable.ic_star, 0xFFBF5AF2.toInt(), Feature.TRAVEL, 46),
    SPORTS("Live score", R.drawable.ic_trophy, 0xFF30D158.toInt(), Feature.SPORTS, 50),
    WORKOUT("Workout", R.drawable.ic_heart, 0xFFFF375F.toInt(), Feature.WORKOUT, 68),
    RECORDING("Recording", R.drawable.ic_record, 0xFFFF453A.toInt(), Feature.RECORDING, 85),
    MEETING("Meeting", R.drawable.ic_camera, 0xFF30D158.toInt(), Feature.CALLS, 90),
    BUILD("Build", R.drawable.ic_code, 0xFFBF5AF2.toInt(), Feature.LIVE, 44),
    RENDER("Rendering", R.drawable.ic_movie, 0xFFBF5AF2.toInt(), Feature.LIVE, 44),
    PRINT("3D print", R.drawable.ic_print, 0xFFFF9F0A.toInt(), Feature.LIVE, 44),
    EV("EV charging", R.drawable.ic_ev, 0xFF30D158.toInt(), Feature.LIVE, 48),
    SHARE("Quick Share", R.drawable.ic_share, 0xFF0A84FF.toInt(), Feature.LIVE, 47),
    ALARM("Alarm", R.drawable.ic_alarm, 0xFFFF9F0A.toInt(), Feature.ALARMS, 95),
    HOME("Smart home", R.drawable.ic_home, 0xFF0A84FF.toInt(), Feature.SMART_HOME, 40),
    DOORBELL("Doorbell", R.drawable.ic_home, 0xFFFF9F0A.toInt(), Feature.SMART_HOME, 92),
    UPDATE("Live update", R.drawable.ic_bolt, 0xFFFFFFFF.toInt(), Feature.LIVE, 45),
}

/** Recognises live notifications from the app that posted them, their category and their words. */
object LiveClassifier {
    private val PACKAGES: List<Pair<String, LiveKind>> = listOf(
        // rides
        "com.ubercab.eats" to LiveKind.DELIVERY, "com.ubercab" to LiveKind.RIDE, "me.lyft.android" to LiveKind.RIDE,
        "ee.mtakso" to LiveKind.RIDE, "com.grabtaxi" to LiveKind.RIDE, "taxi.android.client" to LiveKind.RIDE,
        "com.mytaxi" to LiveKind.RIDE, "com.olacabs" to LiveKind.RIDE, "com.cabify" to LiveKind.RIDE,
        // deliveries & parcels
        "com.dd.doordash" to LiveKind.DELIVERY, "com.deliveroo" to LiveKind.DELIVERY, "com.wolt" to LiveKind.DELIVERY,
        "com.takeaway" to LiveKind.DELIVERY, "de.lieferando" to LiveKind.DELIVERY, "com.instacart" to LiveKind.DELIVERY,
        "com.grubhub" to LiveKind.DELIVERY, "in.swiggy" to LiveKind.DELIVERY, "com.application.zomato" to LiveKind.DELIVERY,
        "com.global.foodpanda" to LiveKind.DELIVERY, "com.glovo" to LiveKind.DELIVERY, "com.postmates" to LiveKind.DELIVERY,
        "com.amazon.mShop" to LiveKind.DELIVERY, "de.dhl" to LiveKind.DELIVERY, "com.dhl" to LiveKind.DELIVERY,
        "com.ups" to LiveKind.DELIVERY, "com.fedex" to LiveKind.DELIVERY, "de.hermesworld" to LiveKind.DELIVERY,
        "com.dpd" to LiveKind.DELIVERY, "com.gls" to LiveKind.DELIVERY, "com.parcel" to LiveKind.DELIVERY,
        // flights
        "com.tripit" to LiveKind.FLIGHT, "com.flightradar24" to LiveKind.FLIGHT, "com.lufthansa" to LiveKind.FLIGHT,
        "com.ryanair" to LiveKind.FLIGHT, "com.easyjet" to LiveKind.FLIGHT, "com.delta" to LiveKind.FLIGHT,
        "com.united" to LiveKind.FLIGHT, "com.aa.android" to LiveKind.FLIGHT, "com.britishairways" to LiveKind.FLIGHT,
        "com.emirates" to LiveKind.FLIGHT, "com.klm" to LiveKind.FLIGHT, "com.airfrance" to LiveKind.FLIGHT,
        "com.eurowings" to LiveKind.FLIGHT, "com.flightaware" to LiveKind.FLIGHT, "com.app.tripcase" to LiveKind.FLIGHT,
        // transit
        "de.hafas" to LiveKind.TRANSIT, "de.db" to LiveKind.TRANSIT, "com.citymapper" to LiveKind.TRANSIT,
        "com.thetransitapp" to LiveKind.TRANSIT, "com.tranzmate" to LiveKind.TRANSIT, "de.bvg" to LiveKind.TRANSIT,
        "de.mvv" to LiveKind.TRANSIT, "com.trainline" to LiveKind.TRANSIT, "uk.co.nationalrail" to LiveKind.TRANSIT,
        // theme parks
        "com.disney" to LiveKind.PARK, "com.universal" to LiveKind.PARK, "de.europapark" to LiveKind.PARK,
        "nl.efteling" to LiveKind.PARK, "com.sixflags" to LiveKind.PARK, "com.merlin" to LiveKind.PARK,
        // sports
        "com.espn" to LiveKind.SPORTS, "com.fivemobile.thescore" to LiveKind.SPORTS, "com.mobilefootie" to LiveKind.SPORTS,
        "de.motain.iliga" to LiveKind.SPORTS, "com.sofascore" to LiveKind.SPORTS, "com.forzafootball" to LiveKind.SPORTS,
        "de.kicker" to LiveKind.SPORTS, "com.livescore" to LiveKind.SPORTS, "com.nba" to LiveKind.SPORTS,
        "com.yahoo.mobile.client.android.sportacular" to LiveKind.SPORTS, "com.bleacherreport" to LiveKind.SPORTS,
        // workouts
        "com.strava" to LiveKind.WORKOUT, "com.google.android.apps.fitness" to LiveKind.WORKOUT,
        "com.sec.android.app.shealth" to LiveKind.WORKOUT, "com.fitbit" to LiveKind.WORKOUT,
        "com.garmin" to LiveKind.WORKOUT, "com.nike.plusgps" to LiveKind.WORKOUT, "com.runtastic" to LiveKind.WORKOUT,
        "com.komoot" to LiveKind.WORKOUT, "com.peloton" to LiveKind.WORKOUT, "cc.pacer" to LiveKind.WORKOUT,
        // meetings
        "us.zoom" to LiveKind.MEETING, "com.microsoft.teams" to LiveKind.MEETING, "com.google.android.apps.meetings" to LiveKind.MEETING,
        "com.google.android.apps.tachyon" to LiveKind.MEETING, "com.discord" to LiveKind.MEETING, "com.skype" to LiveKind.MEETING,
        "com.Slack" to LiveKind.MEETING, "com.cisco.webex" to LiveKind.MEETING, "org.jitsi" to LiveKind.MEETING,
        // recorders
        "com.google.android.apps.recorder" to LiveKind.RECORDING, "com.sec.android.app.voicenote" to LiveKind.RECORDING,
        "com.coloros.soundrecorder" to LiveKind.RECORDING, "com.android.soundrecorder" to LiveKind.RECORDING,
        "com.miui.screenrecorder" to LiveKind.RECORDING, "com.kimcy929.screenrecorder" to LiveKind.RECORDING,
        "com.hecorat.screenrecorder" to LiveKind.RECORDING,
        // smart home & doorbells
        "com.ringapp" to LiveKind.DOORBELL, "com.arlo" to LiveKind.DOORBELL, "com.eufylife" to LiveKind.DOORBELL,
        "com.google.android.apps.chromecast.app" to LiveKind.HOME, "com.nest" to LiveKind.HOME,
        "com.samsung.android.oneconnect" to LiveKind.HOME, "io.homeassistant" to LiveKind.HOME,
        "com.philips.lighting" to LiveKind.HOME, "com.amazon.dee.app" to LiveKind.HOME, "com.tuya" to LiveKind.HOME,
        "com.xiaomi.smarthome" to LiveKind.HOME, "com.ikea.home" to LiveKind.HOME, "de.avm.android" to LiveKind.HOME,
        // EV charging
        "com.teslamotors" to LiveKind.EV, "com.coulomb.chargepoint" to LiveKind.EV, "com.chargemap" to LiveKind.EV,
        "com.plugsurfing" to LiveKind.EV, "com.ionity" to LiveKind.EV, "com.enbw" to LiveKind.EV,
        "com.electrifyamerica" to LiveKind.EV, "com.evgo" to LiveKind.EV, "com.shell.recharge" to LiveKind.EV,
        // 3D printing
        "com.bambulab" to LiveKind.PRINT, "de.crysxd.octoapp" to LiveKind.PRINT, "com.prusa3d" to LiveKind.PRINT,
        "com.creality" to LiveKind.PRINT, "com.printoid" to LiveKind.PRINT, "com.obico" to LiveKind.PRINT,
        // builds & renders
        "com.github.android" to LiveKind.BUILD, "com.gitlab" to LiveKind.BUILD, "com.vercel" to LiveKind.BUILD,
        "com.lemon.lvoverseas" to LiveKind.RENDER, "com.nexstreaming.app.kinemasterfree" to LiveKind.RENDER,
        "com.alightcreative.motion" to LiveKind.RENDER, "com.adobe.premiererush" to LiveKind.RENDER,
        "com.blackmagicdesign" to LiveKind.RENDER, "com.vimage" to LiveKind.RENDER,
    )

    /** Whether [pkg] is an app whose notifications have their own type. */
    fun knows(pkg: String) = PACKAGES.any { pkg.startsWith(it.first) }

    /** Kinds that may pop up as a one-off alert even when they are not ongoing. */
    val ALERT_KINDS = setOf(LiveKind.DELIVERY, LiveKind.RIDE, LiveKind.FLIGHT, LiveKind.TRANSIT, LiveKind.PARK,
        LiveKind.SPORTS, LiveKind.HOME, LiveKind.DOORBELL)

    fun classify(pkg: String, title: String, text: String, category: String?, ongoing: Boolean,
                 hasProgress: Boolean, fullScreen: Boolean, promoted: Boolean): LiveKind? {
        if (category == Notification.CATEGORY_ALARM && (ongoing || fullScreen)) return LiveKind.ALARM
        val s = "$title $text".lowercase()
        fun has(vararg words: String) = words.any { s.contains(it) }

        PACKAGES.firstOrNull { pkg.startsWith(it.first) }?.second?.let { k ->
            // Some apps do several things (Uber also delivers food).
            if (k == LiveKind.RIDE && has("order", "bestellung", "food", "essen")) return LiveKind.DELIVERY
            return k
        }
        return when {
            has("doorbell", "türklingel", "someone is at your door", "jemand ist an der tür", "klingelt") -> LiveKind.DOORBELL
            hasProgress && has("quick share", "nearby share", "teilen in der nähe") -> LiveKind.SHARE
            ongoing && has("screen record", "bildschirmaufnahme", "recording", "aufnahme läuft", "rec ") -> LiveKind.RECORDING
            ongoing && category == Notification.CATEGORY_CALL -> LiveKind.MEETING
            GATE_WORD.containsMatchIn(s) || has("boarding", "your flight", "flight ", "dein flug", "abflug", "departure gate") -> LiveKind.FLIGHT
            has("next stop", "nächster halt", "platform", "gleis", "train arrives", "bus arrives") -> LiveKind.TRANSIT
            has("out for delivery", "your order", "deine bestellung", "lieferung", "courier", "kurier", "zugestellt", "wird geliefert") -> LiveKind.DELIVERY
            has("your driver", "pickup", "pick-up", "dein fahrer", "your ride", "driver is arriving") -> LiveKind.RIDE
            ongoing && has("bpm", "workout", "heart rate", "herzfrequenz", "training") -> LiveKind.WORKOUT
            hasProgress && has("build", "compil", "deploy", "pipeline") -> LiveKind.BUILD
            hasProgress && has("render", "export", "encod") -> LiveKind.RENDER
            hasProgress && has("print", "druck") -> LiveKind.PRINT
            has(" kw", "kwh") && has("charg", "lad") -> LiveKind.EV
            category == Notification.CATEGORY_WORKOUT && ongoing -> LiveKind.WORKOUT
            promoted -> LiveKind.UPDATE
            else -> null
        }
    }

    private val MINUTES = Regex("(\\d{1,3})\\s*(min|mins|minutes|minuten|minute)\\b", RegexOption.IGNORE_CASE)
    private val SCORE = Regex("\\b(\\d{1,3})\\s*[-:–]\\s*(\\d{1,3})\\b")
    private val BPM = Regex("(\\d{2,3})\\s*bpm", RegexOption.IGNORE_CASE)
    private val KM = Regex("(\\d+(?:[.,]\\d+)?)\\s*km\\b", RegexOption.IGNORE_CASE)
    private val KW = Regex("(\\d+(?:[.,]\\d+)?)\\s*kW\\b")
    private val GATE_WORD = Regex("(?<![a-z])gate ") // not "navigate to"
    private val GATE = Regex("gate\\s*([A-Z]?\\d{1,3}[A-Z]?)", RegexOption.IGNORE_CASE)
    private val TIME = Regex("\\b([01]?\\d|2[0-3]):[0-5]\\d\\b")
    private val PERCENT = Regex("(\\d{1,3})\\s*%")

    /** Pulls the most useful short value out of the notification text. */
    fun metric(kind: LiveKind, title: String, text: String): String? {
        val s = "$title  $text"
        fun m(r: Regex, f: (MatchResult) -> String) = r.find(s)?.let(f)
        return when (kind) {
            LiveKind.SPORTS -> m(SCORE) { "${it.groupValues[1]}–${it.groupValues[2]}" }
            LiveKind.WORKOUT -> m(BPM) { "${it.groupValues[1]} bpm" } ?: m(KM) { "${it.groupValues[1]} km" }
            LiveKind.EV -> m(KW) { "${it.groupValues[1]} kW" } ?: m(PERCENT) { "${it.groupValues[1]}%" }
            LiveKind.FLIGHT -> m(GATE) { "Gate ${it.groupValues[1].uppercase()}" } ?: m(MINUTES) { "${it.groupValues[1]} min" } ?: m(TIME) { it.value }
            else -> m(MINUTES) { "${it.groupValues[1]} min" } ?: m(TIME) { it.value } ?: m(PERCENT) { "${it.groupValues[1]}%" }
        }
    }
}

/**
 * Turns recognised notifications into live activities (ongoing ones) or alerts (one-off updates
 * like a gate change or "your food is on the way"), following the settings for each kind.
 */
class SmartNotifications(private val c: IslandController) {
    private val ctx = c.ctx
    /** What each notification shown was recognised as. */
    private val kinds = HashMap<String, LiveKind>()

    private fun key(sbn: StatusBarNotification) = "smart:" + sbn.key

    /** Returns true if the notification was handled here (and should not show as a plain notification). */
    fun onPosted(sbn: StatusBarNotification): Boolean {
        val key = key(sbn)
        if (sbn.packageName == ctx.packageName) return false
        val n = sbn.notification
        val ex = n.extras
        if (ex.containsKey(Notification.EXTRA_MEDIA_SESSION) || n.category == Notification.CATEGORY_TRANSPORT) return false
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() }
            ?: ctx.appLabel(sbn.packageName) ?: ""
        val text = (ex.getCharSequence(Notification.EXTRA_TEXT) ?: ex.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString().orEmpty()
        val max = ex.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val progress = ex.getInt(Notification.EXTRA_PROGRESS, 0)
        val indeterminate = ex.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)
        val hasProgress = (max > 0 && progress < max) || indeterminate
        val promoted = isPromoted(n)
        val ongoing = sbn.isOngoing

        val recognised = LiveClassifier.classify(sbn.packageName, title, text, n.category, ongoing, hasProgress,
            n.fullScreenIntent != null, promoted)
        // One update worded differently doesn't make it something else.
        val before = kinds[key].takeIf { ongoing || hasProgress || promoted }
        val kind = if (before != null && before != LiveKind.UPDATE) before else recognised ?: before
        if (kind == null || !c.prefs.kindOn(kind)) {
            drop(sbn)
            return false
        }

        val live = ongoing || hasProgress || promoted || kind == LiveKind.ALARM
        if (!live) {
            drop(sbn)
            if (kind !in LiveClassifier.ALERT_KINDS) return false
            alertFor(sbn, kind, title, text)
            return true
        }

        val chrono = ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) && n.`when` > 0
        val activity = IslandActivity.Live(
            kind = kind,
            title = title,
            text = text,
            appIcon = ctx.appIcon(sbn.packageName),
            fraction = if (max > 0 && !indeterminate) progress.toFloat() / max else null,
            chronoBase = if (chrono) n.`when` else null,
            countDown = ex.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN),
            metric = LiveClassifier.metric(kind, title, text),
            actions = n.actions.orEmpty().take(3).map { IslandActivity.Action(it.title?.toString().orEmpty(), it.actionIntent) },
            contentIntent = n.contentIntent,
            packageName = sbn.packageName,
            key = key,
        )
        kinds[key] = kind
        if (c.setOngoing(activity)) {
            val level = if (kind == LiveKind.ALARM) AlertLevel.HIGH else AlertLevel.PEEK
            c.peek(key, if (kind == LiveKind.ALARM) 60_000 else 3500, null, level, big = c.prefs.kindSize(kind) == IslandSize.BIG)
        }
        return true
    }

    /** The notification went away (some apps replace theirs instead of updating it). */
    fun onRemoved(sbn: StatusBarNotification) {
        val kind = kinds.remove(key(sbn)) ?: return
        if (kind == LiveKind.ALARM) c.removeOngoing(key(sbn)) else c.removeSoon(key(sbn))
    }

    /** It is shown as something else now. */
    fun drop(sbn: StatusBarNotification) {
        if (kinds.remove(key(sbn)) != null) c.removeOngoing(key(sbn))
    }

    fun clear() {
        kinds.keys.toList().forEach(c::removeOngoing)
        kinds.clear()
    }

    private fun alertFor(sbn: StatusBarNotification, kind: LiveKind, title: String, text: String) {
        val n = sbn.notification
        val rule = c.prefs.appRule(sbn.packageName)
        // A doorbell shows the camera snapshot if the app attached one.
        val picture = if (kind == LiveKind.DOORBELL) runCatching {
            (n.extras.getParcelable(Notification.EXTRA_PICTURE, android.graphics.Bitmap::class.java))
                ?.let { android.graphics.drawable.BitmapDrawable(ctx.resources, it) }
        }.getOrNull() else null
        val icon = picture ?: runCatching { n.getLargeIcon()?.loadDrawable(ctx) }.getOrNull() ?: ctx.icon(kind.icon)
        val tinted = picture == null && n.getLargeIcon() == null
        val p = c.prefs
        val color = p.kindColor(kind)
        c.alert(AlertData(
            icon = icon,
            tint = if (tinted) (color ?: kind.color) else null,
            title = title,
            subtitle = text.ifBlank { kind.title },
            style = if (p.kindSize(kind) == IslandSize.BIG) AlertStyle.BANNER else AlertStyle.WIDE,
            accent = color,
            durationMs = 4500,
            group = "smart:" + sbn.key,
            onClick = { n.contentIntent?.sendSafely() },
            level = if (kind == LiveKind.DOORBELL) AlertLevel.HIGH else AlertLevel.NORMAL,
            anim = p.kindAnim(kind) ?: rule.anim,
            effect = p.kindEffect(kind) ?: p.appEffect(sbn.packageName),
        ))
    }

    companion object {
        /** Android 16 "promoted ongoing" (Live Updates) flag; constant value from the platform. */
        private const val FLAG_PROMOTED_ONGOING = 0x00040000

        fun isPromoted(n: Notification) =
            n.extras.getBoolean("android.requestPromotedOngoing") || (n.flags and FLAG_PROMOTED_ONGOING) != 0
    }
}

/** One card for every recognised kind: icon + value in the small island, details, progress and buttons when big. */
class LiveCard(ctx: Context) : Card(ctx) {
    private var data: IslandActivity.Live? = null

    override val compactSideDp get() = if ((data?.metric?.length ?: 0) > 6) 56f else 46f
    override val expandedHeightDp: Float
        get() {
            val d = data ?: return 56f
            var h = 56f
            if (d.fraction != null) h += 22f
            if (d.actions.isNotEmpty()) h += 62f
            return h
        }

    private val leftIcon = leading(ImageView(ctx), 18, 18)
    private val recDot = PulseDot(ctx, Palette.RED)
    override val compactLeft: View = leading(FrameLayout(ctx).apply {
        addView(leftIcon, FrameLayout.LayoutParams(ctx.dpi(18), ctx.dpi(18), Gravity.CENTER))
        addView(recDot, FrameLayout.LayoutParams(ctx.dpi(12), ctx.dpi(12), Gravity.CENTER))
    }, 20, 20)

    private val smallMetric = ctx.text(13f, Palette.WHITE, 600)
    private val smallChrono = chrono(13f)
    private val smallRing = RingView(ctx)
    override val compactRight: View = trailing(FrameLayout(ctx).apply {
        addView(smallMetric, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.END))
        addView(smallChrono, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.END))
        addView(smallRing, FrameLayout.LayoutParams(ctx.dpi(18), ctx.dpi(18), Gravity.CENTER_VERTICAL or Gravity.END))
    }, -1, -1)

    private val disc = FrameLayout(ctx)
    private val title = ctx.text(16f, Palette.WHITE, 600)
    private val sub = ctx.text(13f, Palette.SECONDARY, lines = 2)
    private val bigMetric = ctx.text(20f, Palette.WHITE, 700)
    private val bigChrono = chrono(20f)
    private val bar = ProgressLine(ctx)
    private val actions = row()

    override val expanded: View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(row().apply {
            addView(disc, lp(40, 40))
            addView(column(title, sub), lp(0, -2, 1f, start = 12, end = 8))
            addView(FrameLayout(ctx).apply {
                addView(bigMetric, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.END))
                addView(bigChrono, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.END))
            }, lp(-2, -2))
        }, lp(-1, 56))
        addView(bar, lp(-1, 14, top = 8))
        addView(actions.apply { gravity = Gravity.CENTER_VERTICAL or Gravity.END }, lp(-1, 44, top = 6))
    }

    private fun chrono(size: Float) = Chronometer(ctx).apply {
        textSize = size
        includeFontPadding = false
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 600, false)
        fontFeatureSettings = "tnum"
    }

    override fun bind(a: IslandActivity) {
        val d = a as IslandActivity.Live
        data = d
        val color = accent(d.kind.color)
        val rec = d.kind == LiveKind.RECORDING
        leftIcon.setImageDrawable(ctx.icon(d.kind.icon, color))
        leftIcon.visibility = if (rec) View.GONE else View.VISIBLE
        recDot.visibility = if (rec) View.VISIBLE else View.GONE

        // Small island: timer > progress ring > short value.
        val base = d.chronoBase
        smallChrono.visibility = View.GONE; smallRing.visibility = View.GONE; smallMetric.visibility = View.GONE
        bigChrono.visibility = View.GONE; bigMetric.visibility = View.GONE
        if (base != null) {
            for (ch in listOf(smallChrono, bigChrono)) {
                ch.isCountDown = d.countDown
                ch.base = SystemClock.elapsedRealtime() + (base - System.currentTimeMillis())
                ch.setTextColor(if (ch === smallChrono) color else Palette.WHITE)
                ch.start()
            }
            smallChrono.visibility = View.VISIBLE; bigChrono.visibility = View.VISIBLE
        } else {
            smallChrono.stop(); bigChrono.stop()
            if (d.fraction != null && d.metric == null) {
                smallRing.visibility = View.VISIBLE
                smallRing.fraction = d.fraction
                smallRing.color = color
            } else {
                smallMetric.visibility = View.VISIBLE
                smallMetric.text = d.metric ?: d.kind.title
                smallMetric.setTextColor(color)
            }
            val big = d.metric ?: d.fraction?.let { "${(it * 100).toInt()}%" }
            if (big != null) { bigMetric.visibility = View.VISIBLE; bigMetric.text = big }
        }

        disc.removeAllViews()
        disc.addView(ctx.iconDisc(d.kind.icon, color, 40), FrameLayout.LayoutParams(-1, -1))
        title.text = d.title
        sub.text = d.text.ifBlank { d.kind.title }
        bar.visibility = if (d.fraction != null) View.VISIBLE else View.GONE
        bar.fraction = d.fraction ?: 0f
        bar.color = color
        actions.removeAllViews()
        actions.visibility = if (d.actions.isEmpty()) View.GONE else View.VISIBLE
        d.actions.forEachIndexed { i, act ->
            actions.addView(ctx.pillButton(act.title) { act.intent?.sendSafely() }, lp(-2, -2, start = if (i > 0) 8 else 0))
        }
    }

    override fun minimalIcon() = data?.let { ctx.icon(it.kind.icon, accent(it.kind.color)) }
    override fun open(): Boolean = data?.contentIntent?.sendSafely() ?: false
}
