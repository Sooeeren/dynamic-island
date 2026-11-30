package com.dynamicisland

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.DragEvent
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.Surface
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import com.dynamicisland.sources.AirplaneSource
import com.dynamicisland.sources.AudioDeviceSource
import com.dynamicisland.sources.BatterySource
import com.dynamicisland.sources.DeviceControls
import com.dynamicisland.sources.HotspotSource
import com.dynamicisland.sources.MediaSource
import com.dynamicisland.sources.NotificationSource
import com.dynamicisland.sources.PrivacySource
import com.dynamicisland.sources.RingerSource
import com.dynamicisland.sources.Source
import com.dynamicisland.sources.TorchSource
import com.dynamicisland.sources.VolumeSource
import com.dynamicisland.ui.AlertCard
import com.dynamicisland.ui.CallCard
import com.dynamicisland.ui.Card
import com.dynamicisland.ui.ChargingCard
import com.dynamicisland.ui.HotspotCard
import com.dynamicisland.ui.IslandTheme
import com.dynamicisland.ui.IslandView
import com.dynamicisland.ui.IslandView.Content
import com.dynamicisland.ui.IslandView.Spec
import com.dynamicisland.ui.MusicCard
import com.dynamicisland.ui.Palette
import com.dynamicisland.ui.PrivacyCard
import com.dynamicisland.ui.ProgressCard
import com.dynamicisland.ui.QuickAccessCard
import com.dynamicisland.ui.QuickControlsCard
import com.dynamicisland.ui.ShortcutsCard
import com.dynamicisland.ui.TimerCard
import com.dynamicisland.ui.VolumeCard
import com.dynamicisland.ui.icon
import com.dynamicisland.ui.TorchCard
import com.dynamicisland.ui.dp
import com.dynamicisland.ui.startSafely
import kotlin.math.max
import kotlin.math.min

/**
 * Owns the island window and decides what it shows, in this order:
 *  1. an open panel (quick controls / app shortcuts),
 *  2. the current alert (notifications, system alerts, "just started" peeks),
 *  3. the most important ongoing activity, with a second one as a bubble beside it,
 *  4. otherwise the idle pill (or nothing).
 *
 * Alerts have levels: a more important alert interrupts a less important one at once,
 * a newer alert of the same level takes over after a short minimum time, and while others
 * are waiting the current one is cut short — so several events at once never pile up.
 */
class IslandController(private val service: AccessibilityService) : IslandView.Listener {

    val ctx: Context = service
    val handler = Handler(Looper.getMainLooper())
    val prefs = Prefs(ctx)

    private val wm = service.getSystemService(WindowManager::class.java)
    private val dm = service.getSystemService(DisplayManager::class.java)
    private val view = IslandView(ctx).also { it.listener = this }
    /**
     * Two windows:
     *  - [lp]: where the island is drawn. Full width and anchored at the top, it never moves, so
     *    animations can't jump sideways (a moving window and its new picture reach the screen at
     *    slightly different times). It ignores touches, so everything under it keeps working.
     *  - [tlp]: an invisible window exactly the island's size that catches touches and forwards
     *    them to the island. It moves with the island; since it's invisible, that can't be seen.
     */
    private val lp = WindowManager.LayoutParams(
        1, 1,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        setFitInsetsTypes(0)
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        title = "DynamicIsland"
    }
    private val tlp = WindowManager.LayoutParams(
        1, 1,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSPARENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        setFitInsetsTypes(0)
        title = "DynamicIslandTouch"
    }
    /** Forwards touches (shifted into the drawing window's coordinates) and drags to the island. */
    private val touchView = object : android.view.View(ctx) {
        override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean {
            val ev = android.view.MotionEvent.obtain(e)
            ev.offsetLocation((tlp.x - lp.x).toFloat(), (tlp.y - lp.y).toFloat())
            view.dispatchTouchEvent(ev)
            ev.recycle()
            return true
        }
    }.apply { setOnDragListener { _, e -> onDrag(e) } }
    private var touchAttached = false
    private var attached = false
    private var started = false
    private var geo = Geometry.EMPTY

    private val ongoing = LinkedHashMap<String, IslandActivity>()
    private val cards = HashMap<String, Card>()
    private var expanded = false
    internal var selectedKey: String? = null
    /** Who has the main island. It keeps it until it ends or something more important *starts*, so updates never swap it with the bubble. */
    private var mainKey: String? = null
    /** Activities that just ended; they are still shown in case they come right back. */
    private val leaving = HashMap<String, Runnable>()
    private var sawStatusBar = false
    private var fullscreen = false

    /** An open panel (quick controls or shortcuts) takes over the island until dismissed. */
    private var panel: Card? = null
    private var replyCard: AlertCard? = null
    /** Settings screen calibration: keep a sample island visible while sliders move. */
    private var demo: Demo? = null

    /** [QUICK]: the resting island with its app icons, whatever else is running. */
    enum class Demo { IDLE, SMALL, BIG, QUICK }

    // ---- alerts -----------------------------------------------------------------------------

    private sealed class Alert {
        abstract val level: AlertLevel
        abstract val duration: Long
        val createdAt = SystemClock.elapsedRealtime()
        var shownAt = 0L
        /** Made by a settings preview, so the next preview may take it away. */
        var sample = false

        class Message(val card: AlertCard, val data: AlertData, override val duration: Long) : Alert() {
            override val level get() = data.level
        }
        class Peek(val key: String, override val duration: Long, override val level: AlertLevel = AlertLevel.PEEK) : Alert()
        /** A reusable card updated in place (volume bar). */
        class Custom(val card: Card, override val duration: Long) : Alert() {
            override val level get() = AlertLevel.LOW
        }
    }

    private val queue = ArrayList<Alert>()
    private var current: Alert? = null
    private var currentEndsAt = 0L

    // ---- event sources & device controls ----------------------------------------------------

    val dev = DeviceControls(service, handler)
    val shelf = Shelf(this)
    val smart = SmartNotifications(this)
    val navigation = NavigationNotifications(this)
    val messages = UnrepliedMessages(this)
    private val dropCard by lazy { DropCard(ctx) }
    private val unlockCard by lazy { UnlockCard(ctx) }
    private val faceCard by lazy { FaceScanCard(ctx) }
    /** Something is being dragged anywhere on screen: the island turns into a drop target. */
    private var dragging = false
    private val controlsCard by lazy { QuickControlsCard(ctx, this, dev) }
    private val shortcutsCard by lazy { ShortcutsCard(ctx, this) }
    private val quickCard by lazy { QuickAccessCard(ctx) }
    /** The app icons are what is on screen right now. */
    private var quickShown = false

    private val battery = BatterySource(this)
    private val torch = TorchSource(this)
    val media = MediaSource(this)
    val notifications = NotificationSource(this)
    private val privacy = PrivacySource(this)
    private val brainrot = BrainrotSource(this)
    private val sources: List<Pair<Source, () -> Boolean>> = listOf(
        battery to { prefs.enabled(Feature.CHARGING) || prefs.enabled(Feature.BATTERY_ALERTS) },
        HotspotSource(this) to { prefs.enabled(Feature.HOTSPOT) },
        torch to { prefs.enabled(Feature.FLASHLIGHT) },
        media to { prefs.enabled(Feature.MUSIC) },
        notifications to { true }, // calls, live activities and per-app notifications all come through here
        RingerSource(this) to { prefs.enabled(Feature.RINGER) },
        AirplaneSource(this) to { prefs.enabled(Feature.AIRPLANE) },
        AudioDeviceSource(this) to { prefs.enabled(Feature.AUDIO_DEVICES) },
        VolumeSource(this) to { prefs.enabled(Feature.VOLUME) },
        privacy to { prefs.enabled(Feature.PRIVACY) || prefs.enabled(Feature.SELFIE) },
        UnlockSource(this) to { prefs.enabled(Feature.UNLOCK) },
        FaceScanSource(this) to { prefs.enabled(Feature.FACE_SCAN) },
        BluetoothSource(this) to { prefs.enabled(Feature.BLUETOOTH) },
        brainrot to { prefs.enabled(Feature.BRAINROT) },
    )

    private fun syncSources() {
        for ((src, enabled) in sources) src.ensure(enabled())
        privacy.publish() // one source serves two switches
        if (!prefs.enabled(Feature.CHARGING)) removeOngoing(KEY_CHARGING)
        if (!prefs.enabled(Feature.CALLS)) ongoing.keys.filter { it.startsWith("call:") }.forEach(::removeOngoing)
        if (!prefs.enabled(Feature.LIVE)) ongoing.keys.filter { it.startsWith("live:") }.forEach(::removeOngoing)
        if (!prefs.enabled(Feature.SHELF)) shelf.clear()
        if (!prefs.enabled(Feature.MESSAGES)) messages.clear()
        notifications.rescan()
        media.refresh()
        render()
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when {
            key == null -> Unit
            key.startsWith(Prefs.FEATURE_PREFIX) -> syncSources()
            key in Prefs.LOOK_KEYS -> applyLook()
            key.startsWith("act.") || key.startsWith("app.") || key.startsWith("kind.") -> { rebindAll(); media.refresh(); notifications.rescan() }
            key.startsWith(Prefs.QUICK_PREFIX) -> { loadQuick(); render() }
            key.startsWith("selfie_") -> { privacy.publish(); rebindAll() }
            key.startsWith("timer_") -> { prefs.forgetTimerApps(); brainrot.refresh(); rebindAll() }
            key.startsWith("g_") || key == "split" || key == "haptics" || key == Prefs.KEY_SHOW_IDLE ||
                key == Prefs.KEY_HIDE_FULLSCREEN || key == "alert_duration" -> { view.haptics = prefs.haptics; render() }
            key == Prefs.KEY_SHORTCUTS || key == "entrance" -> Unit
            else -> refreshGeometry()
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) refreshGeometry()
        }
    }

    // ---- lifecycle -------------------------------------------------------------------------

    fun start() {
        geo = computeGeometry()
        started = true
        loadQuick()
        applyLook()
        view.setOnApplyWindowInsetsListener { _, insets ->
            // Hide in fullscreen apps (videos, games). Only trust this once we have seen the
            // status bar reported visible, so ROMs that never report it don't hide us forever.
            val visible = insets.isVisible(WindowInsets.Type.statusBars())
            if (visible) sawStatusBar = true
            val fs = sawStatusBar && !visible
            if (fs != fullscreen) { fullscreen = fs; render() }
            insets
        }
        sizeDrawingWindow()
        render()
        try {
            wm.addView(view, lp)
            attached = true
            wm.addView(touchView, tlp)
            touchAttached = true
        } catch (e: Exception) {
            Log.e(TAG, "Could not add island window", e)
        }
        dm.registerDisplayListener(displayListener, handler)
        prefs.sp.registerOnSharedPreferenceChangeListener(prefListener)
        syncSources()
        Updater.schedule(ctx)
    }

    fun stop() {
        started = false
        for ((src, _) in sources) src.ensure(false)
        dev.release()
        Waveform.stop()
        prefs.sp.unregisterOnSharedPreferenceChangeListener(prefListener)
        dm.unregisterDisplayListener(displayListener)
        handler.removeCallbacksAndMessages(null)
        if (touchAttached) runCatching { wm.removeViewImmediate(touchView) }
        if (attached) runCatching { wm.removeViewImmediate(view) }
        attached = false
        touchAttached = false
    }

    /** The drawing window: full width, from the top down to below the biggest possible island. */
    private fun sizeDrawingWindow() {
        val bounds = wm.maximumWindowMetrics.bounds
        val w = bounds.width()
        // Tall enough for the biggest island plus the fly-in tile rising from below it.
        val h = (geo.contentTop + d(440)).toInt().coerceAtMost(bounds.height())
        view.flyFloor = h.toFloat()
        if (lp.width == w && lp.height == h && lp.x == 0 && lp.y == 0) return
        lp.x = 0; lp.y = 0; lp.width = w; lp.height = h
        if (attached) runCatching { wm.updateViewLayout(view, lp) }
    }

    /** Notification access was just granted / reconnected: media and call sources can start now. */
    fun onListenerConnected() = syncSources()

    private fun applyLook() {
        IslandTheme.apply(ctx, prefs)
        view.pillColor = IslandTheme.pill
        view.accentColor = IslandTheme.accent
        view.outline = prefs.outline
        view.speed = prefs.animSpeed / 100f
        view.haptics = prefs.haptics
        updateWave()
        rebindAll()
    }

    /** Runs the real audio waveform only while music plays and the option is on. */
    private fun updateWave() {
        val m = ongoing[KEY_MUSIC] as? IslandActivity.Music
        if (prefs.realWaveform && m?.playing == true) Waveform.start(ctx) else Waveform.stop()
    }

    private fun rebindAll() {
        for ((key, a) in ongoing) cards[key]?.let { applyRule(it, a); it.bind(a) }
        render()
    }

    // ---- rules ------------------------------------------------------------------------------

    fun featureOf(a: IslandActivity): Feature = when (a) {
        is IslandActivity.Music -> Feature.MUSIC
        is IslandActivity.Call -> Feature.CALLS
        is IslandActivity.Charging -> Feature.CHARGING
        is IslandActivity.Hotspot -> Feature.HOTSPOT
        is IslandActivity.Flashlight -> Feature.FLASHLIGHT
        is IslandActivity.Progress, is IslandActivity.Timer, is IslandActivity.Navigation -> Feature.LIVE
        is IslandActivity.Privacy -> Feature.PRIVACY
        is IslandActivity.Selfie -> Feature.SELFIE
        is IslandActivity.Brainrot -> Feature.BRAINROT
        is IslandActivity.Live -> a.kind.feature
        is IslandActivity.Shelf -> Feature.SHELF
        is IslandActivity.Messages -> Feature.MESSAGES
    }

    private fun applyRule(card: Card, a: IslandActivity) {
        card.accentOverride = if (a is IslandActivity.Live) prefs.kindColor(a.kind)
        else prefs.actRule(featureOf(a)).color.takeIf { it != 0 }
    }

    private fun animFor(a: IslandActivity?): AnimStyle = when (a) {
        null -> prefs.animStyle
        is IslandActivity.Live -> prefs.kindAnim(a.kind) ?: prefs.animStyle
        else -> prefs.actRule(featureOf(a)).anim ?: prefs.animStyle
    }

    /** The effect chosen for an ongoing activity's type or group, if any. */
    private fun effectFor(a: IslandActivity?): AlertEffect? = when (a) {
        null -> null
        is IslandActivity.Live -> prefs.kindEffect(a.kind)
        else -> prefs.actRule(featureOf(a)).effect
    }

    // ---- API for sources -------------------------------------------------------------------

    fun has(key: String) = ongoing.containsKey(key)

    /** Returns whether it was not in the island before. */
    fun setOngoing(a: IslandActivity): Boolean {
        leaving.remove(a.key)?.let(handler::removeCallbacks)
        val old = ongoing[a.key]
        val isNew = old == null
        // Settle who is in front before the newcomer counts.
        val main = primary()
        ongoing[a.key] = a
        // A notification can turn into something else (a download into a timer): that needs another card.
        if (old != null && old.javaClass != a.javaClass) cards.remove(a.key)
        val card = cards.getOrPut(a.key) { createCard(a) }
        applyRule(card, a)
        card.bind(a)
        if (a is IslandActivity.Music) updateWave()
        if (isNew) {
            // Something more important takes the island and the other one moves to the side,
            // but nothing except a call or alarm changes a card that is open right now.
            if (main == null || (main.priority < a.priority && (!expanded || a.priority >= URGENT))) {
                selectedKey = null
                mainKey = a.key
            }
        }
        render()
        if (isNew && a.key != DEMO_KEY) {
            val style = forcedEntrance ?: entranceFor(a)
            if (style != Entrance.NONE) {
                val intoBubble = primary()?.key != a.key && secondary(primary())?.key == a.key
                view.enter(style, card.minimalIcon(), intoBubble)
            }
        }
        return isNew
    }

    /**
     * For things that often come straight back (a notification that is replaced, the gap between two
     * songs): ends it only if it stays away, so the island doesn't jump to another activity and back.
     */
    fun removeSoon(key: String) {
        if (!ongoing.containsKey(key) || leaving.containsKey(key)) return
        val r = Runnable { leaving.remove(key); removeOngoing(key) }
        leaving[key] = r
        handler.postDelayed(r, COMEBACK_MS)
    }

    /** Set while a settings preview runs, so it shows the style being picked. */
    private var forcedEntrance: Entrance? = null

    private fun entranceFor(a: IslandActivity): Entrance = when (a) {
        is IslandActivity.Live -> prefs.entranceFor(a.kind.feature, a.kind, a.packageName)
        is IslandActivity.Music -> prefs.entranceFor(Feature.MUSIC, null, a.packageName)
        is IslandActivity.Brainrot -> prefs.entranceFor(Feature.BRAINROT, null, a.packageName)
        else -> prefs.entranceFor(featureOf(a), null, null)
    }

    fun removeOngoing(key: String) {
        leaving.remove(key)?.let(handler::removeCallbacks)
        val wasFront = primary()?.key == key
        if (ongoing.remove(key) == null) return
        cards.remove(key)
        if (mainKey == key) mainKey = null
        if (key == KEY_MUSIC) updateWave()
        if (selectedKey == key) selectedKey = null
        // The open card is over: close it rather than opening another activity in its place.
        if (wasFront || ongoing.isEmpty()) setExpanded(false, render = false)
        queue.removeAll { it is Alert.Peek && it.key == key }
        val cur = current
        if (cur is Alert.Peek && cur.key == key) { finishAlert(); return }
        render()
    }

    /**
     * Pops an ongoing activity open for a moment when it starts (plugging in, hotspot on, ...).
     * Only if the user set that activity to "Big".
     */
    fun peek(key: String, durationMs: Long, feature: Feature? = null, level: AlertLevel = AlertLevel.PEEK, big: Boolean? = null) {
        if (big == false || (big == null && feature != null && prefs.actRule(feature).size != IslandSize.BIG)) {
            // Staying small is no reason to lose an effect picked for exactly this activity.
            val own = effectFor(ongoing[key])
            if (own != null && current == null && panel == null && primary()?.key == key) view.playEffect(own, effectColor(key))
            return
        }
        // Something else has the island: this one goes to the side instead of popping over it.
        if (level < AlertLevel.HIGH && !sampling && prefs.splitBubble && primary()?.key != key) return
        enqueue(Alert.Peek(key, durationMs, level))
    }

    fun endPeek(key: String) {
        val cur = current
        if (cur is Alert.Peek && cur.key == key) finishAlert()
        queue.removeAll { it is Alert.Peek && it.key == key }
    }

    /** Shows a one-off alert. For built-in alerts pass the [feature] so its size / colour / animation apply. */
    fun alert(data: AlertData, feature: Feature? = null) {
        var d = data
        if (feature != null) {
            val rule = prefs.actRule(feature)
            d = d.copy(
                style = if (rule.size == IslandSize.BIG) AlertStyle.BANNER else AlertStyle.WIDE,
                anim = d.anim ?: rule.anim,
                effect = d.effect ?: rule.effect,
                tint = if (rule.color != 0 && d.tint != null) rule.color else d.tint,
                accent = if (rule.color != 0) rule.color else d.accent,
            )
        }
        val factor = d.durationFactor ?: prefs.alertDuration.factor
        enqueue(Alert.Message(AlertCard(ctx, d, this), d, (d.durationMs * factor).toLong()))
    }

    /** Shows [card] as a wide pill; calling again with the same card just updates it and resets the timer. */
    fun showCard(card: Card, durationMs: Long) {
        val cur = current
        if (cur is Alert.Custom && cur.card === card) {
            scheduleEnd(durationMs, force = true)
            render()
            return
        }
        // The volume bar is only useful right now: show it over minor things, skip it otherwise.
        if (panel != null || replyCard != null) return
        if (cur != null && cur.level > AlertLevel.PEEK) return
        if (cur != null) interrupt(cur)
        show(Alert.Custom(card, durationMs))
    }

    fun turnOffTorch(a: IslandActivity.Flashlight) {
        if (a.key != KEY_TORCH) removeOngoing(a.key) else torch.turnOff(a.cameraId)
    }

    val panelOpen get() = panel != null

    // ---- alert scheduling -------------------------------------------------------------------

    private val alertTimeout = Runnable { finishAlert() }

    private fun enqueue(a: Alert) {
        if (sampling) a.sample = true
        // Same group (e.g. ringer, one chat) → the newest replaces the older ones.
        if (a is Alert.Message && a.data.group != null) {
            val g = a.data.group
            queue.removeAll { it is Alert.Message && it.data.group == g }
            val cur = current
            if (cur is Alert.Message && cur.data.group == g && replyCard == null) {
                current = null
                show(a)
                return
            }
        }
        if (a is Alert.Peek) {
            queue.removeAll { it is Alert.Peek && it.key == a.key }
            // Already popped open: just stay a bit longer instead of closing and opening again.
            val cur = current
            if (cur is Alert.Peek && cur.key == a.key && panel == null) { scheduleEnd(a.duration, force = true); return }
        }

        if (panel != null) {
            if (a.level == AlertLevel.HIGH) closePanel(render = false) else { insert(a); return }
        }
        val cur = current
        when {
            cur == null -> { insert(a); nextAlert() }
            replyCard != null -> insert(a) // never interrupt typing
            a.level > cur.level -> { interrupt(cur); show(a) }
            else -> {
                insert(a)
                // Same importance: let the current one finish its minimum time, then move on.
                // Less important: it waits, but the current one won't overstay.
                val shownFor = SystemClock.elapsedRealtime() - cur.shownAt
                val cap = if (a.level == cur.level) max(0L, MIN_SHOW_MS - shownFor) else max(0L, BUSY_MAX_MS - shownFor)
                if (cur !is Alert.Peek || a.level == cur.level) scheduleEnd(cap, force = false)
            }
        }
    }

    /** Puts [a] in the queue ordered by level (stable within a level). */
    private fun insert(a: Alert) {
        val idx = queue.indexOfFirst { it.level < a.level }
        if (idx < 0) queue.add(a) else queue.add(idx, a)
        while (queue.size > MAX_QUEUE) queue.removeAt(queue.lastIndex)
    }

    /** Takes the current alert off screen for a more important one; messages come back afterwards. */
    private fun interrupt(cur: Alert) {
        handler.removeCallbacks(alertTimeout)
        view.stopEffect()
        current = null
        if (cur is Alert.Message && cur.level >= AlertLevel.NORMAL) insert(cur)
    }

    private fun show(a: Alert) {
        if (sampling) a.sample = true
        current = a
        a.shownAt = SystemClock.elapsedRealtime()
        currentEndsAt = 0L
        scheduleEnd(a.duration, force = true)
        render()
        playEffectFor(a)
    }

    /** The "something arrived" animation: notifications and calls by default, every alert if chosen. */
    private fun playEffectFor(a: Alert) {
        view.stopEffect()
        val effect: AlertEffect? = when (a) {
            // A type / app with its own effect always plays it; otherwise the global effect for important alerts.
            is Alert.Message -> a.data.effect ?: if (a.level >= AlertLevel.NORMAL || prefs.effectAll) prefs.effect else null
            is Alert.Peek -> effectFor(ongoing[a.key]) ?: if (a.level == AlertLevel.HIGH || prefs.effectAll) prefs.effect else null
            is Alert.Custom -> null
        }
        if (effect == null || effect == AlertEffect.NONE) return
        val color = when (a) {
            is Alert.Message -> a.data.accent ?: a.data.tint ?: IslandTheme.accent
            is Alert.Peek -> effectColor(a.key)
            else -> IslandTheme.accent
        }
        // A ringing call or alarm keeps its effect going until answered.
        view.playEffect(effect, color, loop = a is Alert.Peek && a.level == AlertLevel.HIGH)
    }

    private fun effectColor(key: String): Int = (ongoing[key] as? IslandActivity.Live)?.kind?.color
        ?: if (key.startsWith("call:")) 0xFF30D158.toInt() else IslandTheme.accent

    /** Ends the current alert after [ms]; without [force] it can only make it shorter. */
    private fun scheduleEnd(ms: Long, force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        val endsAt = now + ms
        if (!force && currentEndsAt != 0L && endsAt >= currentEndsAt) return
        currentEndsAt = endsAt
        handler.removeCallbacks(alertTimeout)
        handler.postDelayed(alertTimeout, ms)
    }

    private fun nextAlert() {
        handler.removeCallbacks(alertTimeout)
        if (panel != null) { render(); return } // alerts wait until the panel closes
        val now = SystemClock.elapsedRealtime()
        var next: Alert? = null
        while (queue.isNotEmpty()) {
            val a = queue.removeAt(0)
            val stale = when (a) {
                is Alert.Peek -> !ongoing.containsKey(a.key) || now - a.createdAt > STALE_PEEK_MS
                is Alert.Custom -> true
                is Alert.Message -> a.level == AlertLevel.LOW && now - a.createdAt > STALE_LOW_MS
            }
            if (!stale) { next = a; break }
        }
        current = null
        if (next != null) {
            // While others are still waiting, keep each one brief.
            val busy = queue.isNotEmpty()
            show(next)
            if (busy) scheduleEnd(min(next.duration, BUSY_MAX_MS), force = false)
        } else render()
    }

    private fun finishAlert() {
        handler.removeCallbacks(alertTimeout)
        view.stopEffect()
        replyCard?.let { endReply(it, sent = false, advance = false) }
        current = null
        nextAlert()
    }

    // ---- inline reply ----------------------------------------------------------------------

    fun startReply(card: AlertCard) {
        val cur = current
        if (cur !is Alert.Message || cur.card !== card) return
        handler.removeCallbacks(alertTimeout) // stay open while typing
        replyCard = card
        setFocusable(true)
        card.beginReply()
        render()
    }

    fun endReply(card: AlertCard, sent: Boolean, advance: Boolean = true) {
        if (replyCard !== card) return
        replyCard = null
        ctx.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(view.windowToken, 0)
        setFocusable(false)
        if (!advance) return
        handler.removeCallbacks(alertTimeout)
        current = null
        if (sent) {
            val d = sentData()
            queue.add(0, Alert.Message(AlertCard(ctx, d, this), d, d.durationMs))
        }
        nextAlert()
    }

    private fun sentData() = AlertData(ctx.getDrawable(R.drawable.ic_send)!!.mutate(), 0xFF30D158.toInt(), "Sent",
        style = AlertStyle.WIDE, durationMs = 1300)

    private fun setFocusable(f: Boolean) {
        val flags = if (f) lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        else lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (flags != lp.flags) {
            lp.flags = flags
            if (attached) runCatching { wm.updateViewLayout(view, lp) }
        }
    }

    // ---- expansion, panels & demo ----------------------------------------------------------

    private val autoCollapse = Runnable {
        if (panel != null) closePanel() else setExpanded(false)
    }

    private fun stayMs(): Long {
        val card = primary()?.let { cards[it.key] } ?: return AUTO_COLLAPSE_MS
        card.detailed = true // it decides how long
        return card.stayMs
    }

    private fun setExpanded(e: Boolean, render: Boolean = true) {
        expanded = e
        handler.removeCallbacks(autoCollapse)
        if (e && demo == null) handler.postDelayed(autoCollapse, stayMs())
        if (render) render()
    }

    internal fun openPanel(card: Card) {
        expanded = false
        current?.let {
            handler.removeCallbacks(alertTimeout)
            if (it is Alert.Message) insert(it)
            current = null
        }
        panel = card
        samplePanel = sampling
        handler.removeCallbacks(autoCollapse)
        handler.postDelayed(autoCollapse, PANEL_TIMEOUT_MS)
        render()
    }

    fun closePanel(render: Boolean = true) {
        if (panel == null) return
        panel = null
        handler.removeCallbacks(autoCollapse)
        if (render) nextAlert()
    }

    /** Closes the panel, then runs [action] once the island has shrunk (e.g. before a screenshot). */
    fun closePanelThen(delayMs: Long, action: () -> Unit) {
        closePanel()
        if (delayMs <= 0) action() else handler.postDelayed(action, delayMs)
    }

    /** Opens one of our own screens from the island (brings the settings app forward and delivers the extras). */
    fun openSettings(extra: String? = null) {
        val i = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (extra != null) i.putExtra(MainActivity.EXTRA_PAGE, extra)
        ctx.startSafely(i)
    }

    /** Settings screen: keep a sample island on screen while the user adjusts size and position. */
    fun setDemo(d: Demo?) {
        demo = d
        if (d == null) {
            removeOngoing(DEMO_KEY)
            setExpanded(false)
            return
        }
        if (d == Demo.IDLE || d == Demo.QUICK) removeOngoing(DEMO_KEY)
        else {
            setOngoing(IslandActivity.Charging(72, false, 47 * 60_000L, key = DEMO_KEY))
            selectedKey = DEMO_KEY
        }
        expanded = d == Demo.BIG
        handler.removeCallbacks(autoCollapse)
        render()
    }

    private fun sortedOngoing() = ongoing.values.sortedByDescending { it.priority }

    private fun primary(): IslandActivity? =
        selectedKey?.let { ongoing[it] } ?: mainKey?.let { ongoing[it] }
            ?: ongoing.values.maxByOrNull { it.priority }?.also { mainKey = it.key }

    /** The running activity moves to the bubble while a small alert has the pill. */
    private fun aside(): IslandActivity? =
        if (!prefs.splitBubble) null else primary()?.takeIf { it.key != KEY_PRIVACY }

    /** The activity shown in the side bubble: the next most important one (camera / mic has its dot instead). */
    private fun secondary(p: IslandActivity?): IslandActivity? =
        if (!prefs.splitBubble || p == null) null else sortedOngoing().firstOrNull { it.key != p.key && it.key != KEY_PRIVACY }

    // ---- rendering -------------------------------------------------------------------------

    private fun createCard(a: IslandActivity): Card = when (a) {
        is IslandActivity.Music -> MusicCard(ctx, this)
        is IslandActivity.Call -> CallCard(ctx)
        is IslandActivity.Charging -> ChargingCard(ctx, this)
        is IslandActivity.Hotspot -> HotspotCard(ctx)
        is IslandActivity.Flashlight -> TorchCard(ctx, this)
        is IslandActivity.Progress -> ProgressCard(ctx)
        is IslandActivity.Timer -> TimerCard(ctx)
        is IslandActivity.Navigation -> NavigationCard(ctx)
        is IslandActivity.Privacy -> PrivacyCard(ctx)
        is IslandActivity.Selfie -> SelfieCard(ctx, this)
        is IslandActivity.Brainrot -> BrainrotCard(ctx, this)
        is IslandActivity.Live -> LiveCard(ctx)
        is IslandActivity.Shelf -> ShelfCard(ctx, this)
        is IslandActivity.Messages -> MessagesCard(ctx, this)
    }

    private val gesturesActive
        get() = Gesture.entries.any { prefs.gesture(it) != GestureAction.NONE }

    fun render() {
        if (!started) return
        val cur = current
        val p = primary()
        val pnl = panel
        val global = prefs.animStyle
        val spec = when {
            !geo.portrait -> hiddenSpec()
            dragging -> compactSpec(dropCard, global)
            pnl != null -> expandedSpec(pnl, global)
            demo == Demo.IDLE -> idleSpec()
            demo == Demo.QUICK -> quickSpec() ?: idleSpec()
            fullscreen && prefs.hideFullscreen && cur == null && demo == null -> fullscreenSpec() ?: hiddenSpec()
            cur is Alert.Message -> {
                val anim = cur.data.anim ?: global
                if (cur.data.style == AlertStyle.WIDE) compactSpec(cur.card, anim, aside()) else expandedSpec(cur.card, anim)
            }
            cur is Alert.Custom -> compactSpec(cur.card, global, if (cur.card is FaceScanCard || cur.card is UnlockCard) null else aside())
            cur is Alert.Peek && cards[cur.key] != null -> expandedSpec(cards.getValue(cur.key).also { it.detailed = false }, animFor(ongoing[cur.key]))
            p != null && expanded -> expandedSpec(cards.getValue(p.key).also { it.detailed = demo == null }, animFor(p))
            p != null -> compactSpec(cards.getValue(p.key), animFor(p), secondary(p))
            else -> quickSpec() ?: if (prefs.showIdle || stage) idleSpec() else hiddenSpec()
        }
        quickShown = spec.card === quickCard
        // Double taps only make sense on the collapsed island; elsewhere taps must feel instant.
        view.doubleTapEnabled = pnl == null && cur == null && !expanded &&
            prefs.gesture(Gesture.DOUBLE_TAP) != GestureAction.NONE
        setTouchable(spec.touchable)
        view.bandCenterY = geo.top + geo.h / 2
        view.privacyDot = privacyDot(spec)
        view.present(spec)
    }

    /** Camera apps, stories and short videos run fullscreen, which would hide the buddy / timer exactly when needed. */
    private fun fullscreenSpec(): Spec? {
        val a = sortedOngoing().firstOrNull {
            (it is IslandActivity.Selfie && prefs.buddyFullscreen) || (it is IslandActivity.Brainrot && prefs.timerFullscreen)
        } ?: return null
        val card = cards.getValue(a.key)
        val big = a is IslandActivity.Brainrot && expanded && primary()?.key == a.key
        return if (big) expandedSpec(card, animFor(a)) else compactSpec(card, animFor(a))
    }

    /** The accessibility service saw a window open. */
    fun onWindow(pkg: String, cls: String) = brainrot.onWindow(pkg, cls)

    fun hideBuddy() = privacy.hideBuddy()

    /** The camera / mic dot, unless the island already shows that activity itself. */
    private fun privacyDot(spec: Spec): Int {
        val priv = ongoing[KEY_PRIVACY] as? IslandActivity.Privacy ?: return 0
        if (!geo.portrait || faceScanShowing()) return 0 // face unlock uses the camera too
        if (spec.card != null && spec.card === cards[KEY_PRIVACY]) return 0
        return if (priv.camera) 0xFF30D158.toInt() else 0xFFFF9F0A.toInt()
    }

    private fun setTouchable(t: Boolean) {
        val flags = if (t) tlp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else tlp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (flags != tlp.flags) {
            tlp.flags = flags
            if (touchAttached) runCatching { wm.updateViewLayout(touchView, tlp) }
        }
    }

    /** The island's current area: only the invisible touch window follows it. */
    override fun onWindowBounds(bounds: Rect) {
        if (tlp.x == bounds.left && tlp.y == bounds.top && tlp.width == bounds.width() && tlp.height == bounds.height()) return
        tlp.x = bounds.left
        tlp.y = bounds.top
        tlp.width = bounds.width()
        tlp.height = bounds.height()
        if (touchAttached) runCatching { wm.updateViewLayout(touchView, tlp) }
    }

    private fun d(v: Number) = ctx.dp(v)

    private fun hiddenSpec(): Spec {
        val r = RectF(geo.cx - geo.h / 2, geo.top, geo.cx + geo.h / 2, geo.top + geo.h)
        // With the shelf on, the (invisible) island stays reachable so drags can find it.
        return Spec(r, geo.h / 2, 0f, Content.NONE, null, touchable = prefs.enabled(Feature.SHELF), anim = prefs.animStyle)
    }

    private fun idleSpec(): Spec {
        val left = (geo.cx - geo.idleW / 2).coerceIn(d(4), geo.screenW - geo.idleW - d(4))
        val r = RectF(left, geo.top, left + geo.idleW, geo.top + geo.h)
        // Touchable so tapping / swiping the pill around the camera can open quick controls etc.
        return Spec(r, geo.h / 2, 1f, Content.NONE, null,
            touchable = (gesturesActive || prefs.enabled(Feature.SHELF)) && demo == null, anim = prefs.animStyle)
    }

    private fun loadQuick() = quickCard.set(prefs.quickLeft, prefs.quickRight)

    private fun quickSpec(): Spec? =
        if (!prefs.quickOn || quickCard.isEmpty) null else compactSpec(quickCard, prefs.animStyle)

    private fun compactSpec(card: Card, anim: AnimStyle, second: IslandActivity? = null): Spec {
        val side = d(card.compactSideDp) * prefs.compactScale / 100f
        val bubbleW = if (second != null) geo.h + d(6) else 0f
        val w = min(geo.idleW + 2 * side, geo.screenW - d(8) - bubbleW)
        val left = (geo.cx - w / 2).coerceIn(d(4), geo.screenW - w - d(4) - bubbleW)
        val rect = RectF(left, geo.top, left + w, geo.top + geo.h)
        val pad = geo.h * 0.32f
        val l = RectF(rect.left + pad, rect.top, max(rect.left + pad, geo.cx - geo.gapHalf), rect.bottom)
        val r = RectF(min(rect.right - pad, geo.cx + geo.gapHalf), rect.top, rect.right - pad, rect.bottom)
        val bubble = second?.let { RectF(rect.right + d(6), rect.top, rect.right + d(6) + geo.h, rect.bottom) }
        // A copy: fading the bubble would otherwise fade the same icon in the pill.
        val icon = second?.let { cards[it.key]?.minimalIcon() }?.let { it.constantState?.newDrawable()?.mutate() ?: it }
        return Spec(rect, geo.h / 2, 1f, Content.COMPACT, card, left = l, right = r, touchable = true,
            anim = anim, bubble = bubble, bubbleIcon = icon)
    }

    private fun expandedSpec(card: Card, anim: AnimStyle): Spec {
        val w = min(geo.screenW * prefs.expandedWidth / 100f, geo.screenW - d(8))
        val left = (geo.screenW - w) / 2
        val bodyH = d(card.expandedHeightDp)
        val bottom = geo.contentTop + bodyH + d(16)
        val rect = RectF(left, geo.top, left + w, bottom)
        val radius = min(d(prefs.expandedRadius), (bottom - geo.top) / 2)
        val pad = min(d(20), w * 0.06f)
        val body = RectF(left + pad, geo.contentTop, left + w - pad, geo.contentTop + bodyH)
        return Spec(rect, radius, 1f, Content.EXPANDED, card, body = body, touchable = true, anim = anim)
    }

    // ---- geometry --------------------------------------------------------------------------

    private class Geometry(
        val screenW: Float,
        val cx: Float,
        val top: Float,
        val h: Float,
        val idleW: Float,
        val gapHalf: Float,
        val contentTop: Float,
        val portrait: Boolean,
    ) {
        companion object {
            val EMPTY = Geometry(1080f, 540f, 10f, 80f, 160f, 30f, 100f, true)
        }
    }

    private fun refreshGeometry() {
        if (!started) return
        geo = computeGeometry()
        sizeDrawingWindow()
        render()
    }

    /** Finds the front camera from the display cutout and builds the pill around it. */
    private fun computeGeometry(): Geometry {
        val display = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val bounds = wm.maximumWindowMetrics.bounds
        val sw = bounds.width().toFloat()
        view.screenWidth = sw
        val portrait = display == null || display.rotation == Surface.ROTATION_0
        val cutout = display?.cutout
        // The bounding rect usually runs from the screen edge down to the lens; the cutout path
        // (Android 12+) is the actual hole, which is what we want to wrap.
        val cut: Rect? = cutout?.boundingRectTop?.takeUnless { it.isEmpty }?.let { box ->
            val path = if (android.os.Build.VERSION.SDK_INT >= 31) cutout.cutoutPath else null
            val pb = RectF()
            path?.computeBounds(pb, true)
            if (!pb.isEmpty && pb.top < box.bottom && pb.width() < sw * 0.5f) {
                Rect(pb.left.toInt(), pb.top.toInt(), pb.right.toInt(), pb.bottom.toInt())
            } else box
        }

        val camW: Float
        val camH: Float
        val camCx: Float
        val camCy: Float
        if (cut != null && cut.width() < sw * 0.5f) {
            camW = cut.width().toFloat(); camH = cut.height().toFloat()
            camCx = cut.exactCenterX(); camCy = cut.exactCenterY()
        } else {
            // No usable punch-hole (emulator, notch-less phone, big notch): centre it in the status bar.
            camW = 0f; camH = 0f; camCx = sw / 2
            camCy = max(statusBarHeight() / 2f, d(16))
        }

        val h = (max(camH + d(10), d(30)) + d(prefs.heightAdjust)).coerceAtLeast(d(18))
        val cx = camCx + d(prefs.offsetX)
        val cy = camCy + d(prefs.offsetY)
        val top = (cy - h / 2).coerceAtLeast(0f)
        val idleW = min(max(h, camW + d(12)) + d(prefs.idleExtra), sw * 0.6f)
        val gapHalf = if (camW > 0) camW / 2 + d(5) else d(8)
        val contentTop = if (camH > 0) max(top + d(14), cy + camH / 2 + d(8)) else top + h + d(4)
        return Geometry(sw, cx, top, h, idleW, gapHalf, contentTop, portrait)
    }

    private fun statusBarHeight(): Int {
        val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) ctx.resources.getDimensionPixelSize(id) else d(24).toInt()
    }

    // ---- shelf, drag & drop, unlock ------------------------------------------------------------

    override fun onDrag(e: DragEvent): Boolean {
        if (!prefs.enabled(Feature.SHELF)) return false
        when (e.action) {
            DragEvent.ACTION_DRAG_STARTED -> { dragging = true; dropCard.hover = false; render() }
            DragEvent.ACTION_DRAG_ENTERED -> {
                dropCard.hover = true
                haptic()
                view.playEffect(AlertEffect.GLOW, 0xFF63E6E2.toInt(), loop = true)
            }
            DragEvent.ACTION_DRAG_EXITED -> { dropCard.hover = false; view.stopEffect() }
            DragEvent.ACTION_DROP -> {
                view.stopEffect()
                val ok = shelf.addClip(e.clipData)
                if (ok) haptic(long = true)
                return ok
            }
            DragEvent.ACTION_DRAG_ENDED -> { dragging = false; dropCard.hover = false; view.stopEffect(); render() }
        }
        return true
    }

    /** Reading the clipboard needs focus, so the island takes it for a moment. */
    fun pasteToShelf() {
        setFocusable(true)
        view.requestFocus()
        handler.postDelayed({
            val ok = shelf.pasteClipboard()
            setFocusable(false)
            if (!ok) alert(AlertData(ctx.getDrawable(R.drawable.ic_clipboard)!!.mutate(), 0xFF8E8E93.toInt(), "Clipboard empty",
                style = AlertStyle.WIDE, durationMs = 1500, level = AlertLevel.LOW))
        }, 350)
    }

    /** The unlock animation already played for this unlock, before Android reported it. */
    var unlockAnnounced = false

    fun showUnlock(early: Boolean = false) {
        if (early) unlockAnnounced = true
        val afterFace = faceScanShowing()
        unlockCard.accentOverride = prefs.actRule(Feature.UNLOCK).color.takeIf { it != 0 }
        unlockCard.play(afterFace)
        showCard(unlockCard, if (afterFace) 1300 else 1700)
    }

    /** Lock screen woke up: the island "looks" for a face until unlocked, the screen goes off or it times out. */
    fun showFaceScan() {
        faceCard.accentOverride = prefs.actRule(Feature.FACE_SCAN).color.takeIf { it != 0 }
        faceCard.play()
        showCard(faceCard, FACE_SCAN_MS)
    }

    fun endFaceScan() {
        if (faceScanShowing()) finishAlert()
    }

    private fun faceScanShowing(): Boolean {
        val cur = current
        return cur is Alert.Custom && cur.card === faceCard
    }

    // ---- unreplied messages ------------------------------------------------------------------

    /** Opens a waiting chat as a banner with the reply field already focused. */
    fun replyTo(chat: Chat) {
        val reply = chat.reply ?: return
        if (replyCard != null) return
        val d = AlertData(chat.icon, null, chat.title, chat.text, AlertStyle.BANNER, 8000,
            group = "notif:" + chat.id, onClick = chat.open, reply = reply)
        setExpanded(false, render = false)
        closePanel(render = false)
        queue.removeAll { it is Alert.Message && it.data.group == d.group }
        current?.let { interrupt(it) }
        val card = AlertCard(ctx, d, this)
        show(Alert.Message(card, d, d.durationMs))
        startReply(card)
    }

    fun collapse() = setExpanded(false)

    // ---- gestures --------------------------------------------------------------------------

    private fun haptic(long: Boolean = false) {
        if (!prefs.haptics) return
        view.performHapticFeedback(if (long) HapticFeedbackConstants.LONG_PRESS else HapticFeedbackConstants.CONTEXT_CLICK)
    }

    private val collapsed get() = panel == null && current == null && !expanded

    /** Runs a user-configured gesture action on the collapsed island. */
    private fun perform(action: GestureAction) {
        when (action) {
            GestureAction.EXPAND -> if (primary() != null) setExpanded(true) else openPanel(controlsCard)
            GestureAction.QUICK_CONTROLS -> openPanel(controlsCard)
            GestureAction.SHORTCUTS -> openPanel(shortcutsCard)
            GestureAction.OPEN_APP -> primary()?.let { cards[it.key]?.open() }
            GestureAction.PLAY_PAUSE -> {
                val am = ctx.getSystemService(AudioManager::class.java)
                am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
                am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
            }
            GestureAction.FLASHLIGHT -> dev.toggleTorch()
            GestureAction.SCREENSHOT -> handler.postDelayed({ dev.global(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT) }, 300)
            GestureAction.NOTIFICATIONS -> dev.global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            GestureAction.QUICK_SETTINGS -> dev.global(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
            GestureAction.LOCK -> dev.global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
            GestureAction.NONE -> Unit
        }
    }

    override fun onTapAt(x: Float): Boolean {
        if (!quickShown) return false
        val pkg = when {
            x < geo.cx - geo.gapHalf -> quickCard.leftApp
            x > geo.cx + geo.gapHalf -> quickCard.rightApp
            else -> null
        } ?: return false
        val launch = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        haptic()
        return ctx.startSafely(launch)
    }

    override fun onTap() {
        if (replyCard != null) return
        val cur = current
        haptic()
        when {
            panel != null -> Unit
            cur is Alert.Message -> { cur.card.open(); finishAlert() }
            cur is Alert.Custom -> finishAlert()
            cur is Alert.Peek -> {
                handler.removeCallbacks(alertTimeout)
                current = null
                selectedKey = cur.key
                setExpanded(true)
                if (queue.isNotEmpty()) nextAlert()
            }
            expanded -> {
                primary()?.let { cards[it.key]?.open() }
                setExpanded(false)
            }
            else -> perform(prefs.gesture(Gesture.TAP))
        }
    }

    override fun onDoubleTap() {
        if (!collapsed) return
        haptic()
        perform(prefs.gesture(Gesture.DOUBLE_TAP))
    }

    override fun onLongPress() {
        if (replyCard != null) return
        haptic(long = true)
        when {
            current != null -> finishAlert()
            panel != null -> closePanel()
            expanded -> { primary()?.let { cards[it.key]?.open() }; setExpanded(false) }
            else -> perform(prefs.gesture(Gesture.LONG_PRESS))
        }
    }

    override fun onSwipe(direction: Int) {
        if (replyCard != null) return
        when (direction) {
            IslandView.SWIPE_UP -> when {
                panel != null -> closePanel()
                current != null -> finishAlert()
                expanded -> setExpanded(false)
            }
            IslandView.SWIPE_DOWN -> if (collapsed) { haptic(); perform(prefs.gesture(Gesture.SWIPE_DOWN)) }
            IslandView.SWIPE_LEFT -> cycle(-1)
            IslandView.SWIPE_RIGHT -> cycle(1)
        }
    }

    /** Tapping the bubble swaps it with the main island. */
    override fun onBubbleTap() {
        val p = primary() ?: return
        if (current != null) { haptic(); finishAlert(); return } // the bubble is the activity the alert pushed aside
        val s = secondary(p) ?: return
        haptic()
        selectedKey = s.key
        render()
    }

    /** Swipe sideways to switch between several running activities. */
    private fun cycle(step: Int) {
        if (current != null || panel != null) return
        val list = sortedOngoing()
        if (list.size < 2) return
        val idx = list.indexOfFirst { it.key == primary()?.key }.coerceAtLeast(0)
        selectedKey = list[(idx + step + list.size) % list.size].key
        haptic()
        render()
    }

    override fun onOutsideTouch() {
        val rc = replyCard
        when {
            rc != null -> endReply(rc, sent = false)
            panel != null -> if (!stage) closePanel() // settings keep the panel up while you tap through the list
            expanded && demo == null -> setExpanded(false)
        }
    }

    override fun onUserInteraction() {
        if (expanded || panel != null) {
            handler.removeCallbacks(autoCollapse)
            if (demo == null) handler.postDelayed(autoCollapse, if (panel != null) PANEL_TIMEOUT_MS else stayMs())
        }
    }

    // ---- previews ---------------------------------------------------------------------------

    /** A settings page is open: the island stays visible even when nothing is happening. */
    private var stage = false
    /** Samples last until the page closes instead of a few seconds. */
    internal var holdSamples = false
        private set
    private var sampling = false
    private var samplePanel = false
    private val volumeSample by lazy { VolumeCard(ctx) }

    fun setStage(on: Boolean, hold: Boolean) {
        handler.removeCallbacksAndMessages(REPLAY)
        holdSamples = on && hold
        stage = on
        clearSamples()
    }

    /** Runs [block]; whatever it shows counts as a sample. */
    internal fun sample(block: () -> Unit) {
        val outer = sampling
        sampling = true
        try { block() } finally { sampling = outer }
    }

    fun preview(kind: Preview) = sample { Previews.run(this, kind) }
    fun previewKind(k: LiveKind) = sample { Previews.kind(this, k) }

    fun clearSamples() {
        if (selectedKey in Previews.keys) setExpanded(false, render = false)
        Previews.clear(this)
        queue.removeAll { it.sample }
        if (panel != null && samplePanel) closePanel(render = false)
        if (current?.sample == true) finishAlert() else render()
    }

    /**
     * Settings: shows a sample after a change. With [restart] the island first goes back to rest, so
     * animations, effects and sizes are seen from the start. Quick changes (sliders) only play once.
     */
    fun replay(restart: Boolean, entrance: Entrance? = null, delayMs: Long = 40, run: () -> Unit) {
        handler.removeCallbacksAndMessages(REPLAY)
        val play = Runnable {
            forcedEntrance = entrance
            sample(run)
            forcedEntrance = null
        }
        handler.postDelayed({
            if (!restart) play.run()
            else {
                clearSamples()
                handler.postDelayed(play, REPLAY, (460 / view.speed).toLong().coerceIn(250, 950))
            }
        }, REPLAY, delayMs)
    }

    /** Settings: what "only during events" / "always" means, without the page keeping the pill up. */
    fun previewVisibility() {
        handler.removeCallbacksAndMessages(REPLAY)
        clearSamples()
        if (prefs.showIdle || !stage) return
        stage = false
        preview(Preview.SILENT)
        handler.postDelayed({ stage = true; render() }, REPLAY, 6000)
    }

    fun previewVolume() = sample {
        volumeSample.setLevel(0.6f)
        showCard(volumeSample, 2500)
    }

    /** Settings: a sample opened as if it was tapped. */
    fun previewOpened(p: Preview, key: String) {
        preview(p)
        endPeek(key)
        selectedKey = key
        setExpanded(true)
    }

    fun previewHaptic() = haptic(long = true)

    /** Settings: what a gesture does; things that would leave the page are only named. */
    fun previewGesture(g: Gesture) = sample {
        when (val a = prefs.gesture(g)) {
            GestureAction.EXPAND -> {
                Previews.run(this, Preview.MUSIC)
                peek(PREVIEW_MUSIC, 3500, big = true)
            }
            GestureAction.QUICK_CONTROLS -> openControls()
            GestureAction.SHORTCUTS -> openShortcuts()
            else -> alert(AlertData(ctx.icon(R.drawable.ic_navigation), Palette.BLUE, a.title, g.title, AlertStyle.BANNER, 2500,
                group = "preview_gesture"))
        }
    }

    internal fun openControls() = openPanel(controlsCard)
    internal fun openShortcuts() {
        shortcutsCard.reload()
        openPanel(shortcutsCard)
    }

    companion object {
        private const val TAG = "Island"
        private const val AUTO_COLLAPSE_MS = 8000L
        private const val PANEL_TIMEOUT_MS = 10_000L
        /** An alert stays at least this long before one of equal importance replaces it. */
        private const val MIN_SHOW_MS = 1200L
        /** While other alerts wait, the current one is cut to this. */
        private const val BUSY_MAX_MS = 2200L
        /** How long an activity may be gone and still count as the same one. */
        private const val COMEBACK_MS = 1500L
        /** Calls and alarms. */
        private const val URGENT = 95
        private const val STALE_PEEK_MS = 5000L
        private const val STALE_LOW_MS = 4000L
        private const val MAX_QUEUE = 6
        /** Face unlock gives up after a few seconds; so does the scan animation. */
        const val FACE_SCAN_MS = 6000L
        const val DEMO_KEY = "demo"
        const val PREVIEW_MUSIC = "preview_music"
        private val REPLAY = Any()
    }
}
