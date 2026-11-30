package com.dynamicisland

import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.dynamicisland.settings.Ui
import com.dynamicisland.settings.Ui.Companion.MATCH
import com.dynamicisland.settings.Ui.Companion.WRAP
import com.dynamicisland.ui.Palette
import com.dynamicisland.ui.dp
import com.dynamicisland.ui.dpi
import com.dynamicisland.ui.icon
import com.dynamicisland.ui.oval
import com.dynamicisland.ui.rounded
import com.dynamicisland.ui.text

/**
 * The settings app: a home screen that leads to focused pages.
 * Everything is built in code so the app stays dependency-free.
 */
class MainActivity : Activity() {

    private sealed interface Page {
        data object Home : Page
        data object Setup : Page
        data object Size : Page
        data object Look : Page
        data object Activities : Page
        data class Activity(val f: Feature) : Page
        data class Kind(val k: LiveKind) : Page
        data object Apps : Page
        data class App(val pkg: String) : Page
        data object Gestures : Page
        data object Shortcuts : Page
        data object TimerApps : Page
        data object Try : Page
        data object Updates : Page
    }

    private lateinit var prefs: Prefs
    private lateinit var ui: Ui
    private lateinit var frame: FrameLayout
    private val stack = ArrayList<Page>()
    private var padTop = 0
    private var padBottom = 0
    private var backCallback: Any? = null
    private var demo = IslandController.Demo.SMALL

    private val controller get() = IslandBus.controller

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        ui = Ui(this)
        window.isNavigationBarContrastEnforced = false
        frame = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        frame.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            padTop = bars.top; padBottom = bars.bottom
            (frame.getChildAt(0) as? ScrollView)?.getChildAt(0)?.let { applyPadding(it) }
            insets
        }
        setContentView(frame)
        stack += Page.Home
        render(animate = false)
        handleIntent(intent)
        Updater.schedule(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        when (i?.getStringExtra(EXTRA_PAGE)) {
            PAGE_SHORTCUTS -> open(Page.Shortcuts)
            PAGE_UPDATES -> open(Page.Updates)
        }
    }

    override fun onResume() {
        super.onResume()
        Updater.addListener(onUpdateState)
        render(animate = false) // permission states may have changed
    }

    override fun onPause() {
        super.onPause()
        Updater.removeListener(onUpdateState)
    }

    private val onUpdateState: () -> Unit = {
        if (stack.last() == Page.Updates || stack.last() == Page.Home) render(animate = false)
    }

    override fun onStop() {
        super.onStop()
        controller?.setDemo(null)
    }

    // ---- navigation -------------------------------------------------------------------------

    private fun open(p: Page) {
        if (stack.last() == p) return
        stack += p
        render(animate = true, forward = true)
    }

    private fun back() {
        if (stack.size <= 1) { finish(); return }
        stack.removeAt(stack.lastIndex)
        render(animate = true, forward = false)
    }

    @Deprecated("Pre-Android 13 back handling")
    override fun onBackPressed() {
        if (stack.size > 1) back() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun updateBackCallback() {
        if (Build.VERSION.SDK_INT < 33) return
        val needed = stack.size > 1
        if (needed && backCallback == null) {
            val cb = OnBackInvokedCallback { back() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
            backCallback = cb
        } else if (!needed && backCallback != null) {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCallback as OnBackInvokedCallback)
            backCallback = null
        }
    }

    private fun applyPadding(v: View) = v.setPadding(dpi(20), padTop + dpi(12), dpi(20), padBottom + dpi(32))

    private fun render(animate: Boolean, forward: Boolean = true) {
        val page = stack.last()
        val content = ui.column()
        build(page, content)
        applyPadding(content)
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(content) }
        // Drop every page still on screen (a transition may be running), animating only the top one out.
        val olds = (0 until frame.childCount).map { frame.getChildAt(it) }
        olds.forEach { it.animate().cancel() }
        olds.dropLast(1).forEach { frame.removeView(it) }
        val old = olds.lastOrNull()
        frame.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
        if (old != null) {
            if (animate) {
                val dx = dp(48) * if (forward) 1 else -1
                scroll.alpha = 0f; scroll.translationX = dx
                scroll.animate().alpha(1f).translationX(0f).setDuration(220).start()
                old.animate().alpha(0f).translationX(-dx / 2).setDuration(180).withEndAction { frame.removeView(old) }.start()
            } else {
                // Same page refreshed (e.g. after returning from system settings): keep the scroll position.
                val y = (old as? ScrollView)?.scrollY ?: 0
                frame.removeView(old)
                scroll.post { scroll.scrollTo(0, y) }
            }
        }
        updateBackCallback()
        controller?.setDemo(if (page == Page.Size) demo else null)
    }

    private fun build(page: Page, c: LinearLayout) {
        when (page) {
            Page.Home -> home(c)
            Page.Setup -> setup(c)
            Page.Size -> size(c)
            Page.Look -> look(c)
            Page.Activities -> activities(c)
            is Page.Activity -> activity(c, page.f)
            is Page.Kind -> kind(c, page.k)
            Page.Apps -> apps(c)
            is Page.App -> app(c, page.pkg)
            Page.Gestures -> gestures(c)
            Page.Shortcuts -> shortcuts(c)
            Page.TimerApps -> timerApps(c)
            Page.Try -> tryIt(c)
            Page.Updates -> updates(c)
        }
    }

    private fun header(c: LinearLayout, title: String, sub: String? = null) {
        c.addView(ui.header(title, if (stack.size > 1) ({ back() }) else null))
        if (sub != null) c.addView(ui.body(sub), ui.lp(top = 6))
    }

    // ---- home -------------------------------------------------------------------------------

    private fun home(c: LinearLayout) {
        c.addView(hero(), ui.lp(h = dpi(132)))
        c.addView(ui.title("Dynamic Island"), ui.lp(top = 20))
        c.addView(ui.body("A live pill around your camera for music, calls, charging, notifications and more."), ui.lp(top = 4))

        val missing = listOf(accessibilityOn(), notificationAccess()).count { !it }
        val status = ui.section(c, null)
        if (missing > 0) {
            ui.add(status, ui.navRow("Finish setup", "$missing permission${if (missing > 1) "s" else ""} needed before the island can run",
                ui.iconTile(R.drawable.ic_lock, Palette.ORANGE)) { open(Page.Setup) })
        } else {
            ui.add(status, ui.navRow("Island is running", "Tap to check permissions",
                ui.iconTile(R.drawable.ic_bolt, Palette.GREEN)) { open(Page.Setup) })
        }
        updateAvailable()?.let { r ->
            ui.add(status, ui.navRow("Update available", "Version ${r.version} is ready to install",
                ui.iconTile(R.drawable.ic_download, Palette.BLUE)) { open(Page.Updates) })
        }

        val main = ui.section(c, "Customize")
        ui.add(main, ui.navRow("Size & position", "Move and resize the island to fit your camera",
            ui.iconTile(R.drawable.ic_tune, Palette.BLUE)) { open(Page.Size) })
        ui.add(main, ui.navRow("Look & animation", "Colours, outline, animation style and speed",
            ui.iconTile(R.drawable.ic_brightness, Palette.PURPLE)) { open(Page.Look) })
        ui.add(main, ui.navRow("Live activities", "Music, charging, hotspot, calls, timers and alerts",
            ui.iconTile(R.drawable.ic_bolt, Palette.GREEN)) { open(Page.Activities) })
        ui.add(main, ui.navRow("Apps", "Per-app size, icon, colour and animation",
            ui.iconTile(R.drawable.ic_bell, Palette.ORANGE)) { open(Page.Apps) })
        ui.add(main, ui.navRow("Gestures", "What tap, double tap, long press and swipe do",
            ui.iconTile(R.drawable.ic_navigation, Palette.RED)) { open(Page.Gestures) })
        ui.add(main, ui.navRow("Shortcuts", null, ui.iconTile(R.drawable.ic_apps, 0xFF30B0C7.toInt()),
            value = "${prefs.shortcuts.size} of ${Prefs.MAX_SHORTCUTS}") { open(Page.Shortcuts) })

        val more = ui.section(c, null)
        ui.add(more, ui.navRow("Try it", "Preview every activity in the island", ui.iconTile(R.drawable.ic_play, 0xFFFF375F.toInt())) { open(Page.Try) })
        ui.add(more, ui.navRow("Setup & permissions", null, ui.iconTile(R.drawable.ic_settings, 0xFF636366.toInt())) { open(Page.Setup) })
        ui.add(more, ui.navRow("Updates", null, ui.iconTile(R.drawable.ic_download, Palette.BLUE),
            value = if (updateAvailable() != null) "New version" else Updater.current(this)) { open(Page.Updates) })
    }

    /** A little mock of the island with a second-activity bubble. */
    private fun hero(): View = FrameLayout(this).apply {
        background = rounded(Ui.CARD, dp(26))
        clipToOutline = true
        val pill = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(0xFF000000.toInt(), dp(19))
            setPadding(dpi(12), 0, dpi(14), 0)
            addView(ImageView(context).apply { setImageDrawable(icon(R.drawable.ic_bolt, Palette.GREEN)) }, LinearLayout.LayoutParams(dpi(18), dpi(18)))
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            addView(View(context).apply { background = oval(0xFF1C1C22.toInt()) }, LinearLayout.LayoutParams(dpi(14), dpi(14)))
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            addView(text(14f, Palette.GREEN, 600).apply { text = "72%" })
        }
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            addView(pill, LinearLayout.LayoutParams(dpi(170), dpi(38)))
            addView(FrameLayout(context).apply {
                background = oval(0xFF000000.toInt())
                addView(ImageView(context).apply { setImageDrawable(icon(R.drawable.ic_music, 0xFFFF375F.toInt())) },
                    FrameLayout.LayoutParams(dpi(18), dpi(18), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dpi(38), dpi(38)).apply { marginStart = dpi(6) })
        }
        addView(row, FrameLayout.LayoutParams(MATCH, dpi(38), Gravity.TOP).apply { topMargin = dpi(14) })
        addView(text(13f, 0x66FFFFFF).apply { text = "Live activities · Alerts · Controls · Shortcuts"; gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).apply { bottomMargin = dpi(20) })
    }

    // ---- setup ------------------------------------------------------------------------------

    private fun setup(c: LinearLayout) {
        header(c, "Setup", "The island needs these to work. None of your data leaves your phone.")
        val s = ui.section(c, "Permissions")
        fun state(on: Boolean) = if (on) "On" else "Turn on"
        ui.add(s, ui.navRow("Accessibility service", "Lets the island draw over the status bar. It does not read your screen.",
            ui.iconTile(R.drawable.ic_lock, if (accessibilityOn()) Palette.GREEN else Palette.ORANGE), state(accessibilityOn())) { openAccessibility() })
        ui.add(s, ui.navRow("Notification access", "For music, calls, downloads, timers and notification peeks.",
            ui.iconTile(R.drawable.ic_bell, if (notificationAccess()) Palette.GREEN else Palette.ORANGE), state(notificationAccess())) { openNotificationAccess() })
        val canWrite = Settings.System.canWrite(this)
        ui.add(s, ui.navRow("Modify system settings", "Optional: for the brightness slider in quick controls.",
            ui.iconTile(R.drawable.ic_brightness, if (canWrite) Palette.GREEN else 0xFF636366.toInt()), state(canWrite)) {
            tryStart(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
        })
        val opt = ui.section(c, "Optional")
        fun granted(p: String) = checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (Build.VERSION.SDK_INT >= 31) {
            val bt = granted(android.Manifest.permission.BLUETOOTH_CONNECT)
            ui.add(opt, ui.navRow("Nearby devices", "To show any Bluetooth device connecting, with its name.",
                ui.iconTile(R.drawable.ic_bluetooth, if (bt) Palette.GREEN else 0xFF636366.toInt()), if (bt) "On" else "Allow") {
                requestPermissions(arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT), REQ_PERMS)
            })
        }
        val mic = granted(android.Manifest.permission.RECORD_AUDIO)
        ui.add(opt, ui.navRow("Microphone", "Only for the real audio waveform in music. Nothing is recorded.",
            ui.iconTile(R.drawable.ic_mic, if (mic) Palette.GREEN else 0xFF636366.toInt()), if (mic) "On" else "Allow") {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_PERMS)
        })
        c.addView(ui.hint("Toggle greyed out? Android blocks these settings for apps installed from an APK. " +
            "Open App info, tap ⋮ in the top corner, choose \"Allow restricted settings\", then try again."), ui.lp(top = 14, start = 6, end = 6))
        c.addView(LinearLayout(this).apply { addView(ui.smallButton("Open App info") { openAppInfo() }) }, ui.lp(top = 12))
    }

    // ---- updates ----------------------------------------------------------------------------

    private fun updateAvailable(): Updater.Release? = when (val s = Updater.state) {
        is Updater.State.Available -> s.r
        is Updater.State.Downloading -> s.r
        is Updater.State.Installing -> s.r
        is Updater.State.UpToDate -> null
        else -> Updater.known(this)
    }

    private fun updates(c: LinearLayout) {
        val cur = Updater.current(this)
        header(c, "Updates", "You have version $cur.")
        val s = ui.section(c, null)
        val state = Updater.state
        val release = updateAvailable()
        val (title, sub) = when {
            state is Updater.State.Checking -> "Checking…" to "Asking GitHub for the latest version"
            state is Updater.State.Downloading -> "Downloading ${state.r.version}…" to "${state.percent}%"
            state is Updater.State.Installing -> "Installing ${state.r.version}" to "Confirm in the window Android shows. The island restarts by itself."
            state is Updater.State.Failed -> (if (state.r == null) "Couldn't check for updates" else "Update didn't work") to state.message
            release != null -> "Version ${release.version} is available" to "Download it and install it over this version. Your settings stay."
            state is Updater.State.UpToDate -> "You're up to date" to lastChecked()
            else -> "Check for a new version" to lastChecked()
        }
        val color = when {
            state is Updater.State.Failed -> Palette.ORANGE
            release != null -> Palette.BLUE
            else -> Palette.GREEN
        }
        ui.add(s, ui.row().apply {
            setPadding(dpi(16), dpi(14), dpi(14), dpi(14))
            addView(ui.iconTile(R.drawable.ic_download, color), ui.lp(dpi(30), dpi(30), end = 14))
            addView(ui.column().apply {
                addView(text(16f, Palette.WHITE, 500).apply { text = title })
                addView(text(13f, Palette.SECONDARY, lines = 4).apply { text = sub }, ui.lp(top = 2))
            }, ui.lp(w = 0, weight = 1f))
        })
        val busy = state is Updater.State.Checking || state is Updater.State.Downloading || state is Updater.State.Installing
        if (!busy) {
            if (release != null) {
                c.addView(ui.button("Download and install") { installUpdate(release) }, ui.lp(top = 16))
            } else {
                c.addView(ui.button("Check now") { Updater.check(this) }, ui.lp(top = 16))
            }
        }
        if (release != null && release.notes.isNotBlank()) {
            val n = ui.section(c, "What's new in ${release.version}")
            ui.add(n, text(14f, 0xDDFFFFFF.toInt(), lines = 40).apply {
                text = release.notes; setPadding(dpi(18), dpi(14), dpi(16), dpi(14)); setLineSpacing(0f, 1.15f)
            })
        }
        val a = ui.section(c, "Automatic")
        ui.add(a, ui.switchRow("Check once a day", "Asks GitHub if there's a new version and tells you in the island. Nothing about you is sent.",
            Updater.autoCheck(this)) { Updater.setAutoCheck(this, it) })
        c.addView(ui.hint("Updates come from the releases of github.com/Sooeeren/dynamic-island. Android installs one only if it's " +
            "signed with the same key as this app, so nobody else can replace it."), ui.lp(top = 14, start = 6, end = 6))
        c.addView(LinearLayout(this).apply {
            addView(ui.smallButton("Open releases page") { tryStart(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.RELEASES))) })
        }, ui.lp(top = 12))
    }

    private fun lastChecked(): String {
        val t = Updater.lastCheck(this)
        if (t == 0L) return "Not checked yet"
        return "Last checked " + android.text.format.DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(),
            android.text.format.DateUtils.MINUTE_IN_MILLIS).toString().replaceFirstChar { it.lowercase() }
    }

    private fun installUpdate(r: Updater.Release) {
        // Android asks once for "Install unknown apps" for this app; the page refreshes when the user comes back.
        if (!packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, "Allow Dynamic Island to install updates, then go back", Toast.LENGTH_LONG).show()
            tryStart(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        Updater.install(this, r)
    }

    // ---- size & position --------------------------------------------------------------------

    private fun size(c: LinearLayout) {
        c.addView(View(this), ui.lp(h = dpi(120))) // room for the live preview island at the top
        header(c, "Size & position", "Changes show live in the island above. Pick what to preview:")
        val pv = ui.section(c, null)
        ui.add(pv, ui.chipsRow("Preview", listOf("Idle", "Small", "Big"), demo.ordinal) {
            demo = IslandController.Demo.entries[it]
            controller?.setDemo(demo)
        })
        val pos = ui.section(c, "Position")
        ui.add(pos, ui.sliderRow("Horizontal", -80, 80, prefs.offsetX, "dp") { prefs.offsetX = it })
        ui.add(pos, ui.sliderRow("Vertical", -30, 40, prefs.offsetY, "dp") { prefs.offsetY = it })
        val size = ui.section(c, "Size")
        ui.add(size, ui.sliderRow("Height", -12, 24, prefs.heightAdjust, "dp") { prefs.heightAdjust = it })
        ui.add(size, ui.sliderRow("Idle width", 0, 140, prefs.idleExtra, "dp") { prefs.idleExtra = it })
        ui.add(size, ui.sliderRow("Small island width", 60, 170, prefs.compactScale, "%") { prefs.compactScale = it })
        ui.add(size, ui.sliderRow("Big island width", 60, 100, prefs.expandedWidth, "%") { prefs.expandedWidth = it })
        ui.add(size, ui.sliderRow("Big island corners", 12, 48, prefs.expandedRadius, "dp") { prefs.expandedRadius = it })
        c.addView(LinearLayout(this).apply {
            addView(ui.smallButton("Reset size & position") { prefs.resetLayout(); render(animate = false) })
        }, ui.lp(top = 16))
    }

    // ---- look & animation -------------------------------------------------------------------

    private fun look(c: LinearLayout) {
        header(c, "Look & animation")
        val vis = ui.section(c, "Visibility")
        ui.add(vis, ui.chipsRow("Show the island", listOf("Only during events", "Always (like iOS)"), if (prefs.showIdle) 1 else 0,
            "Only during events: the island appears when something happens and disappears afterwards.") {
            prefs.showIdle = it == 1
        })

        val fx = ui.section(c, "Alert effect")
        ui.add(fx, ui.chipsRow("Effect", AlertEffect.entries.map { it.title }, prefs.effect.ordinal,
            "Plays around the island when a notification or call comes in. Tap one to see it.") {
            prefs.effect = AlertEffect.entries[it]
            controller?.preview(Preview.NOTIFICATION)
        })
        ui.add(fx, ui.switchRow("Also for system alerts", "Charging, ringer mode, hotspot and the like", prefs.effectAll) {
            prefs.effectAll = it
        })
        val colours = ui.section(c, "Colours")
        ui.add(colours, ui.chipsRow("Island style", IslandStyle.entries.map { it.title }, prefs.style.ordinal,
            "Black blends with the camera hole; Material You follows your wallpaper.") {
            prefs.style = IslandStyle.entries[it]
            render(animate = false)
        })
        if (prefs.style == IslandStyle.CUSTOM) {
            ui.add(colours, ui.colorRow("Island colour", ISLAND_COLORS, prefs.customColor) { prefs.customColor = it })
        }
        ui.add(colours, ui.colorRow("Accent colour", ACCENTS, prefs.accent, "Sliders, progress bars and outline. A = automatic.") { prefs.accent = it })
        ui.add(colours, ui.chipsRow("Outline", Outline.entries.map { it.title }, prefs.outline.ordinal) { prefs.outline = Outline.entries[it] })

        val anim = ui.section(c, "Animation")
        ui.add(anim, ui.chipsRow("Style", AnimStyle.entries.map { it.title }, prefs.animStyle.ordinal,
            "Used everywhere unless an activity or app picks its own.") {
            prefs.animStyle = AnimStyle.entries[it]
            controller?.preview(Preview.NOTIFICATION)
        })
        ui.add(anim, ui.sliderRow("Speed", 50, 200, prefs.animSpeed, "%") { prefs.animSpeed = it })
        ui.add(anim, ui.chipsRow("Entrance", Entrance.entries.map { it.title }, prefs.entrance.ordinal,
            "How new activities (music, timers, deliveries …) appear. Tap one to see it.") {
            prefs.entrance = Entrance.entries[it]
            if (prefs.entrance != Entrance.NONE) controller?.previewEntrance(prefs.entrance)
        })
        ui.add(anim, ui.chipsRow("Alerts stay", DurationPref.entries.map { it.title }, prefs.alertDuration.ordinal) {
            prefs.alertDuration = DurationPref.entries[it]
        })

        val behave = ui.section(c, "Behaviour")
        ui.add(behave, ui.switchRow("Split island", "Show a second running activity as a bubble next to the island",
            prefs.splitBubble) { prefs.splitBubble = it })
        ui.add(behave, ui.switchRow("Show pill when idle", "Keep a small pill around the camera when nothing is happening",
            prefs.showIdle) { prefs.showIdle = it })
        ui.add(behave, ui.switchRow("Hide in fullscreen", "Get out of the way in videos and games", prefs.hideFullscreen) { prefs.hideFullscreen = it })
        ui.add(behave, ui.switchRow("Haptic feedback", "A light tick when you touch the island", prefs.haptics) { prefs.haptics = it })
    }

    // ---- live activities --------------------------------------------------------------------

    private fun featureIcon(f: Feature) = when (f) {
        Feature.MUSIC -> R.drawable.ic_music
        Feature.CALLS -> R.drawable.ic_call
        Feature.CHARGING -> R.drawable.ic_bolt
        Feature.BATTERY_ALERTS -> R.drawable.ic_battery_alert
        Feature.HOTSPOT -> R.drawable.ic_hotspot
        Feature.FLASHLIGHT -> R.drawable.ic_flashlight
        Feature.LIVE -> R.drawable.ic_download
        Feature.RINGER -> R.drawable.ic_bell_off
        Feature.AUDIO_DEVICES -> R.drawable.ic_headphones
        Feature.AIRPLANE -> R.drawable.ic_airplane
        Feature.NOTIFICATIONS -> R.drawable.ic_bell
        Feature.VOLUME -> R.drawable.ic_volume
        Feature.PRIVACY -> R.drawable.ic_camera
        Feature.SELFIE -> R.drawable.ic_paw
        Feature.BRAINROT -> R.drawable.ic_timer
        Feature.DELIVERY -> R.drawable.ic_delivery
        Feature.TRAVEL -> R.drawable.ic_airplane
        Feature.SPORTS -> R.drawable.ic_trophy
        Feature.WORKOUT -> R.drawable.ic_heart
        Feature.RECORDING -> R.drawable.ic_record
        Feature.ALARMS -> R.drawable.ic_alarm
        Feature.SMART_HOME -> R.drawable.ic_home
        Feature.UNLOCK -> R.drawable.ic_lock_open
        Feature.FACE_SCAN -> R.drawable.ic_face_scan
        Feature.MESSAGES -> R.drawable.ic_chat
        Feature.BLUETOOTH -> R.drawable.ic_bluetooth
        Feature.SHELF -> R.drawable.ic_inbox
    }

    private fun featureColor(f: Feature): Int {
        val rule = prefs.actRule(f).color
        return when {
            !prefs.enabled(f) -> 0xFF48484A.toInt()
            rule != 0 -> rule
            f.defaultColor != 0 -> f.defaultColor
            else -> Palette.BLUE
        }
    }

    private fun hasSize(f: Feature) = f !in setOf(Feature.NOTIFICATIONS, Feature.VOLUME, Feature.PRIVACY, Feature.UNLOCK, Feature.FACE_SCAN, Feature.SHELF)
    private fun hasColor(f: Feature) = f !in setOf(Feature.NOTIFICATIONS, Feature.CALLS, Feature.PRIVACY)
    private fun isOngoing(f: Feature) = f in setOf(Feature.MUSIC, Feature.CALLS, Feature.CHARGING, Feature.HOTSPOT, Feature.FLASHLIGHT,
        Feature.LIVE, Feature.DELIVERY, Feature.TRAVEL, Feature.SPORTS, Feature.WORKOUT, Feature.RECORDING, Feature.ALARMS,
        Feature.MESSAGES, Feature.SELFIE, Feature.BRAINROT)

    private fun activities(c: LinearLayout) {
        header(c, "Live activities", "Choose what appears in the island and how each one looks.")
        val s = ui.section(c, null)
        for (f in Feature.entries) {
            val value = when {
                !prefs.enabled(f) -> "Off"
                hasSize(f) -> prefs.actRule(f).size.title
                else -> "On"
            }
            ui.add(s, ui.navRow(f.title, f.summary, ui.iconTile(featureIcon(f), featureColor(f)), value) { open(Page.Activity(f)) })
        }
    }

    private fun activity(c: LinearLayout, f: Feature) {
        header(c, f.title, f.summary)
        val rule = prefs.actRule(f)
        val main = ui.section(c, null)
        ui.add(main, ui.switchRow("Show in the island", null, prefs.enabled(f)) { prefs.set(f, it) })

        if (f == Feature.NOTIFICATIONS) {
            ui.add(main, ui.navRow("Per-app settings", "Size, icon, colour, animation and reply for each app") { open(Page.Apps) })
            c.addView(ui.hint("This switch is the default for all apps. On the Apps page you can turn single apps on or off."),
                ui.lp(top = 10, start = 6, end = 6))
        } else {
            val look = ui.section(c, "Look")
            if (hasSize(f)) {
                val labels = if (isOngoing(f)) listOf("Pop open (big)", "Stay small") else listOf("Big card", "Small pill")
                ui.add(look, ui.chipsRow(if (isOngoing(f)) "When it starts" else "Size", labels, rule.size.ordinal) {
                    prefs.setActSize(f, IslandSize.entries[it])
                })
            }
            if (hasColor(f)) {
                ui.add(look, ui.colorRow("Colour", ACCENTS, rule.color, "A = the normal colour for this activity.") { prefs.setActColor(f, it) })
            }
            ui.add(look, ui.chipsRow("Animation", listOf("Default") + AnimStyle.entries.map { it.title },
                rule.anim?.let { it.ordinal + 1 } ?: 0) {
                prefs.setActAnim(f, if (it == 0) null else AnimStyle.entries[it - 1])
            })
            ui.add(look, ui.chipsRow("Effect", listOf("Default") + AlertEffect.entries.map { it.title },
                rule.effect?.let { it.ordinal + 1 } ?: 0, "Default = the global alert effect for important alerts.") {
                prefs.setActEffect(f, if (it == 0) null else AlertEffect.entries[it - 1])
            })
            if (isOngoing(f) || f == Feature.PRIVACY || f == Feature.SHELF) {
                ui.add(look, ui.chipsRow("Entrance", listOf("Default (${prefs.entrance.title})") + Entrance.entries.map { it.title },
                    prefs.actEntrance(f)?.let { it.ordinal + 1 } ?: 0, "How it appears when it starts.") {
                    val e = if (it == 0) null else Entrance.entries[it - 1]
                    prefs.setActEntrance(f, e)
                    if (e != null && e != Entrance.NONE) controller?.previewEntrance(e)
                })
            }
            val kinds = LiveKind.entries.filter { it.feature == f }
            if (kinds.isNotEmpty()) {
                val types = ui.section(c, "Types")
                for (k in kinds) {
                    val kr = prefs.kindRule(k)
                    val value = if (!kr.enabled) "Off" else (kr.size?.title ?: "Like group")
                    ui.add(types, ui.navRow(k.title, null, ui.iconTile(k.icon, if (kr.enabled) (prefs.kindColor(k) ?: k.color).let { if (it == -1) 0xFF636366.toInt() else it } else 0xFF48484A.toInt()),
                        value) { open(Page.Kind(k)) })
                }
                c.addView(ui.hint("Each type can override this page: its own size, colour, animation and effect."),
                    ui.lp(top = 8, start = 6, end = 6))
            }
        }
        if (f == Feature.MUSIC) {
            val wave = ui.section(c, "Waveform")
            ui.add(wave, ui.switchRow("Real audio waveform", "The bars move with the actual sound. Android needs the " +
                "microphone permission for this; nothing is recorded.", prefs.realWaveform) { on ->
                prefs.realWaveform = on
                if (on && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_PERMS)
                }
            })
        }
        if (f == Feature.SELFIE) buddySettings(c)
        if (f == Feature.BRAINROT) brainrotSettings(c)
        // Looked up again on tap: the service may have made a new controller since the page was built.
        if (testFor(f) != null) c.addView(ui.button("Test it") { testFor(f)?.invoke() }, ui.lp(top = 20))
    }

    /** Who sits by the front camera and how. Every change shows the buddy in the island right away. */
    private fun buddySettings(c: LinearLayout) {
        fun show() { controller?.preview(Preview.SELFIE) }
        val who = ui.section(c, "Buddy")
        ui.add(who, ui.chipsRow("Who", Buddy.entries.map { if (it.emoji.isEmpty()) it.title else "${it.emoji}  ${it.title}" },
            prefs.buddy.ordinal, "Surprise me switches animal every few seconds.") { prefs.buddy = Buddy.entries[it]; show() })
        ui.add(who, textRow("Your own buddy", "Any emoji or a short word, used with \"Your own\"", prefs.buddyCustom, 12) {
            prefs.buddyCustom = it; show()
        })
        ui.add(who, ui.chipsRow("Move", BuddyMove.entries.map { it.title }, prefs.buddyMove.ordinal) {
            prefs.buddyMove = BuddyMove.entries[it]; show()
        })
        ui.add(who, ui.chipsRow("Size", BuddySize.entries.map { it.title }, prefs.buddySize.ordinal) {
            prefs.buddySize = BuddySize.entries[it]; show()
        })
        ui.add(who, ui.chipsRow("Background", listOf("Bubble", "None"), if (prefs.buddyDisc) 0 else 1,
            "A soft bubble in the buddy's colour behind it.") { prefs.buddyDisc = it == 0; show() })
        ui.add(who, ui.chipsRow("Sits", listOf("Left of the camera", "Right of the camera"), if (prefs.buddyRight) 1 else 0) {
            prefs.buddyRight = it == 1; show()
        })

        val other = ui.section(c, "Other side of the camera")
        ui.add(other, ui.chipsRow("Shows", BuddyExtra.entries.map { it.title }, prefs.buddyExtra.ordinal) {
            prefs.buddyExtra = BuddyExtra.entries[it]; show()
        })
        ui.add(other, textRow("Text", "Used with \"Text\" and on the big card", prefs.buddyText, 24) {
            prefs.buddyText = it; show()
        })

        val time = ui.section(c, "When")
        ui.add(time, ui.chipsRow("Stays", BuddyTime.entries.map { it.title }, prefs.buddyTime.ordinal,
            "Each time the front camera turns on. Tap the big card to hide it sooner.") { prefs.buddyTime = BuddyTime.entries[it] })
        ui.add(time, ui.switchRow("Also in fullscreen apps", "Most camera apps hide the status bar; show the buddy anyway",
            prefs.buddyFullscreen) { prefs.buddyFullscreen = it })
        c.addView(ui.hint("Only the front camera brings the buddy. The back camera keeps the normal green dot, and face " +
            "unlock on the lock screen is ignored. The colour above tints the text, arrow and sparkles."),
            ui.lp(top = 8, start = 6, end = 6))
    }

    private fun brainrotSettings(c: LinearLayout) {
        val installed = launcherApps()
        val counted = installed.filter { it.pkg in prefs.timerApps }
        val s = ui.section(c, "Timer")
        ui.add(s, ui.navRow("Apps", counted.joinToString { it.label }.ifEmpty { "Choose the apps to count" },
            ui.iconTile(R.drawable.ic_apps, Palette.BLUE), counted.size.toString()) { open(Page.TimerApps) })
        ui.add(s, ui.chipsRow("Turns orange / red after", TimerColors.entries.map { it.title }, prefs.timerColors.ordinal,
            "A colour picked above is used all the time instead.") { prefs.timerColors = TimerColors.entries[it] })
        ui.add(s, ui.chipsRow("Remind me every", TimerNudge.entries.map { it.title }, prefs.timerNudge.ordinal,
            "A short alert with how long you've been scrolling.") { prefs.timerNudge = TimerNudge.entries[it] })
        ui.add(s, ui.switchRow("Also in fullscreen", "Stories and short videos often hide the status bar; show the timer anyway",
            prefs.timerFullscreen) { prefs.timerFullscreen = it })

        val stats = BrainrotStats(this)
        val used = counted.filter { stats.opens(it.pkg) > 0 }.sortedByDescending { stats.time(it.pkg) }
        if (used.isNotEmpty()) {
            val today = ui.section(c, "Today · ${spokenTime(stats.total(prefs.timerApps))}")
            for (a in used) ui.add(today, ui.row().apply {
                setPadding(dpi(16), dpi(10), dpi(18), dpi(10))
                minimumHeight = dpi(52)
                addView(appIconView(a.pkg), ui.lp(w = dpi(30), h = dpi(30), end = 14))
                addView(ui.column().apply {
                    addView(text(16f, Palette.WHITE, 500).apply { text = a.label })
                    val n = stats.opens(a.pkg)
                    addView(text(13f, Palette.SECONDARY).apply { text = if (n == 1) "Opened once" else "Opened $n times" }, ui.lp(top = 2))
                }, ui.lp(w = 0, weight = 1f))
                addView(text(14f, Palette.SECONDARY).apply { text = spokenTime(stats.time(a.pkg)) }, ui.lp(w = WRAP))
            })
        }
        c.addView(ui.hint("Pauses when you leave the app or the screen turns off; coming back within 30 seconds continues. " +
            "Today's times stay on this phone and are cleared at midnight."), ui.lp(top = 8, start = 6, end = 6))
    }

    private fun timerApps(c: LinearLayout) {
        header(c, "Timer apps", "The timer runs while one of these is open.")
        // Chosen apps first, but without jumping around while you tap.
        val apps = launcherApps().sortedByDescending { it.pkg in prefs.timerApps }
        val list = ui.section(c, null)
        for (a in apps) ui.add(list, checkRow(a, a.pkg in prefs.timerApps) {
            val on = a.pkg !in prefs.timerApps
            prefs.timerApps = if (on) prefs.timerApps + a.pkg else prefs.timerApps - a.pkg
            on
        })
    }

    /** App row with a check mark; [onTap] returns whether it is checked now. */
    private fun checkRow(a: AppEntry, checked: Boolean, onTap: () -> Boolean) = ui.row().apply {
        val check = text(18f, Ui.SELECTED, 700).apply { text = if (checked) "✓" else "" }
        setPadding(dpi(16), dpi(10), dpi(18), dpi(10))
        minimumHeight = dpi(52)
        isClickable = true
        background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22FFFFFF), null,
            rounded(Color.WHITE, dp(18)))
        setOnClickListener { check.text = if (onTap()) "✓" else "" }
        addView(appIconView(a.pkg), ui.lp(w = dpi(30), h = dpi(30), end = 14))
        addView(text(16f, Palette.WHITE, 500).apply { text = a.label }, ui.lp(w = 0, weight = 1f))
        addView(check, ui.lp(w = WRAP))
    }

    /** A titled one-line text field inside a settings card. */
    private fun textRow(title: String, subtitle: String, value: String, max: Int, onText: (String) -> Unit) = ui.column().apply {
        setPadding(dpi(18), dpi(13), dpi(18), dpi(13))
        addView(text(16f, Palette.WHITE, 500).apply { text = title })
        addView(text(13f, Palette.SECONDARY, lines = 2).apply { text = subtitle }, ui.lp(top = 2))
        addView(EditText(this@MainActivity).apply {
            setText(value)
            setTextColor(Palette.WHITE)
            textSize = 16f
            isSingleLine = true
            filters = arrayOf(android.text.InputFilter.LengthFilter(max))
            background = rounded(0x22FFFFFF, dp(12))
            setPadding(dpi(14), dpi(10), dpi(14), dpi(10))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { if (!s.isNullOrBlank()) onText(s.toString()) }
            })
        }, ui.lp(top = 10))
    }

    /** Settings for one notification type; anything left on "Like group" follows its activity page. */
    private fun kind(c: LinearLayout, k: LiveKind) {
        header(c, k.title, "Part of \"${k.feature.title}\". Choices here win over the group's.")
        val r = prefs.kindRule(k)
        val main = ui.section(c, null)
        ui.add(main, ui.switchRow("Show in the island", null, r.enabled) { prefs.setKindOn(k, it) })
        val look = ui.section(c, "Look")
        val ongoingKind = k !in setOf(LiveKind.HOME, LiveKind.DOORBELL)
        ui.add(look, ui.chipsRow(if (ongoingKind) "When it starts" else "Size",
            listOf("Like group") + if (ongoingKind) listOf("Pop open (big)", "Stay small") else listOf("Big card", "Small pill"),
            r.size?.let { it.ordinal + 1 } ?: 0) {
            prefs.setKindSize(k, if (it == 0) null else IslandSize.entries[it - 1])
        })
        ui.add(look, ui.colorRow("Colour", ACCENTS, r.color, "A = like the group (or this type's normal colour).") { prefs.setKindColor(k, it) })
        ui.add(look, ui.chipsRow("Animation", listOf("Like group") + AnimStyle.entries.map { it.title }, r.anim?.let { it.ordinal + 1 } ?: 0) {
            prefs.setKindAnim(k, if (it == 0) null else AnimStyle.entries[it - 1])
        })
        ui.add(look, ui.chipsRow("Effect", listOf("Like group") + AlertEffect.entries.map { it.title }, r.effect?.let { it.ordinal + 1 } ?: 0) {
            prefs.setKindEffect(k, if (it == 0) null else AlertEffect.entries[it - 1])
        })
        if (ongoingKind) {
            ui.add(look, ui.chipsRow("Entrance", listOf("Like group") + Entrance.entries.map { it.title },
                prefs.kindEntrance(k)?.let { it.ordinal + 1 } ?: 0) {
                val e = if (it == 0) null else Entrance.entries[it - 1]
                prefs.setKindEntrance(k, e)
                if (e != null && e != Entrance.NONE) controller?.previewEntrance(e)
            })
        }
        c.addView(ui.button("Test it") {
            val ctl = controller ?: return@button needService()
            Previews.kind(ctl, k)
        }, ui.lp(top = 20))
    }

    private fun testFor(f: Feature): (() -> Unit)? {
        val ctl = controller ?: return { needService() }
        return when (f) {
            Feature.MUSIC -> { { ctl.preview(Preview.MUSIC) } }
            Feature.CALLS -> { { ctl.preview(Preview.CALL) } }
            Feature.CHARGING -> { { ctl.preview(Preview.CHARGING) } }
            Feature.HOTSPOT -> { { ctl.preview(Preview.HOTSPOT) } }
            Feature.FLASHLIGHT -> { { ctl.preview(Preview.FLASHLIGHT) } }
            Feature.LIVE -> { { ctl.preview(Preview.DOWNLOAD) } }
            Feature.RINGER -> { { ctl.preview(Preview.SILENT) } }
            Feature.NOTIFICATIONS -> { { ctl.preview(Preview.NOTIFICATION) } }
            Feature.BATTERY_ALERTS -> { {
                ctl.alert(AlertData(icon(R.drawable.ic_battery_alert), Palette.YELLOW, "Low battery", "15% remaining",
                    AlertStyle.BANNER, 4000, group = "battery"), Feature.BATTERY_ALERTS)
            } }
            Feature.AUDIO_DEVICES -> { {
                ctl.alert(AlertData(icon(R.drawable.ic_headphones), Palette.BLUE, "Wireless earbuds", "Connected",
                    AlertStyle.BANNER, 3000, group = "audio"), Feature.AUDIO_DEVICES)
            } }
            Feature.AIRPLANE -> { {
                ctl.alert(AlertData(icon(R.drawable.ic_airplane), Palette.ORANGE, "On", style = AlertStyle.WIDE,
                    durationMs = 2200, group = "airplane", level = AlertLevel.LOW), Feature.AIRPLANE)
            } }
            Feature.DELIVERY -> { { ctl.preview(Preview.DELIVERY) } }
            Feature.TRAVEL -> { { ctl.preview(Preview.FLIGHT) } }
            Feature.SPORTS -> { { ctl.preview(Preview.SPORTS) } }
            Feature.WORKOUT -> { { ctl.preview(Preview.WORKOUT) } }
            Feature.RECORDING -> { { ctl.preview(Preview.RECORDING) } }
            Feature.ALARMS -> { { ctl.preview(Preview.ALARM) } }
            Feature.SMART_HOME -> { { ctl.preview(Preview.DOORBELL) } }
            Feature.UNLOCK -> { { ctl.preview(Preview.UNLOCK) } }
            Feature.FACE_SCAN -> { { ctl.preview(Preview.FACE_SCAN) } }
            Feature.MESSAGES -> { { ctl.preview(Preview.MESSAGES) } }
            Feature.SHELF -> { { ctl.preview(Preview.SHELF) } }
            Feature.BLUETOOTH -> { {
                ctl.alert(AlertData(icon(R.drawable.ic_bluetooth), Palette.BLUE, "Smartwatch", "Connected",
                    AlertStyle.BANNER, 3000, group = "audio"), Feature.BLUETOOTH)
            } }
            Feature.PRIVACY -> { { ctl.preview(Preview.PRIVACY) } }
            Feature.SELFIE -> { { ctl.preview(Preview.SELFIE) } }
            Feature.BRAINROT -> { { ctl.preview(Preview.BRAINROT) } }
            Feature.VOLUME -> null
        }
    }

    // ---- apps -------------------------------------------------------------------------------

    private data class AppEntry(val pkg: String, val label: String)

    private fun launcherApps(): List<AppEntry> {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(launcher, 0)
            .map { AppEntry(it.activityInfo.packageName, it.loadLabel(packageManager).toString()) }
            .distinctBy { it.pkg }
            .filter { it.pkg != packageName }
            .sortedBy { it.label.lowercase() }
    }

    private fun appIconView(pkg: String, size: Int = 30) = ImageView(this).apply {
        setImageDrawable(runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull())
        layoutParams = LinearLayout.LayoutParams(dpi(size), dpi(size))
    }

    private fun appSummary(pkg: String): String {
        val r = prefs.appRule(pkg)
        if (!prefs.hasAppRule(pkg)) return if (prefs.appNotificationsOn(pkg)) "Default" else "Default (off)"
        if (!prefs.appNotificationsOn(pkg)) return "Off"
        return listOfNotNull(r.size.title, r.anim?.title, if (r.color != 0) "colour" else null).joinToString(" · ")
    }

    private fun search(hint: String, onText: (String) -> Unit) = EditText(this).apply {
        this.hint = hint
        setTextColor(Palette.WHITE)
        setHintTextColor(Palette.SECONDARY)
        textSize = 16f
        maxLines = 1
        isSingleLine = true
        background = rounded(Ui.CARD, dp(14))
        setPadding(dpi(16), dpi(12), dpi(16), dpi(12))
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = onText(s?.toString().orEmpty())
        })
    }

    private fun apps(c: LinearLayout) {
        header(c, "Apps", "Notifications from each app can look different. Apps without changes follow the default " +
            "(App notifications ${if (prefs.enabled(Feature.NOTIFICATIONS)) "on" else "off"} under Live activities).")
        val list = ui.column()
        val all = launcherApps()
        fun fill(q: String) {
            list.removeAllViews()
            val card = ui.column().apply { background = rounded(Ui.CARD, dp(18)); clipToOutline = true }
            all.filter { q.isBlank() || it.label.contains(q, ignoreCase = true) }.forEach { a ->
                ui.add(card, ui.navRow(a.label, appSummary(a.pkg), appIconView(a.pkg)) { open(Page.App(a.pkg)) })
            }
            list.addView(card, ui.lp())
        }
        c.addView(search("Search apps") { fill(it) }, ui.lp(top = 16))
        c.addView(list, ui.lp(top = 12))
        fill("")
    }

    private fun app(c: LinearLayout, pkg: String) {
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        c.addView(ui.header(label) { back() })
        val r = prefs.appRule(pkg)

        val show = ui.section(c, "Notifications")
        val defaultOn = prefs.enabled(Feature.NOTIFICATIONS)
        ui.add(show, ui.chipsRow("Show in the island", listOf("Default (${if (defaultOn) "on" else "off"})", "On", "Off"), r.show.ordinal) {
            prefs.setAppShow(pkg, TriState.entries[it])
        })
        ui.add(show, ui.switchRow("Quick reply", "Reply from the island when the app supports it", r.reply) { prefs.setAppReply(pkg, it) })
        ui.add(show, ui.switchRow("Music from this app", "Show it when this app plays media", r.music) { prefs.setAppMusic(pkg, it) })

        val look = ui.section(c, "Look")
        ui.add(look, ui.chipsRow("Size", listOf("Big card", "Small pill"), r.size.ordinal) { prefs.setAppSize(pkg, IslandSize.entries[it]) })
        ui.add(look, ui.chipsRow("Icon", IconMode.entries.map { it.title }, r.icon.ordinal,
            "Picture = the sender's photo or image when there is one.") { prefs.setAppIcon(pkg, IconMode.entries[it]) })
        ui.add(look, ui.colorRow("Colour", ACCENTS, r.color, "Title and symbol colour. A = automatic.") { prefs.setAppColor(pkg, it) })
        ui.add(look, ui.chipsRow("Animation", listOf("Default") + AnimStyle.entries.map { it.title }, r.anim?.let { it.ordinal + 1 } ?: 0) {
            prefs.setAppAnim(pkg, if (it == 0) null else AnimStyle.entries[it - 1])
        })
        val appFx = prefs.appEffect(pkg)
        ui.add(look, ui.chipsRow("Effect", listOf("Default") + AlertEffect.entries.map { it.title }, appFx?.let { it.ordinal + 1 } ?: 0) {
            prefs.setAppEffect(pkg, if (it == 0) null else AlertEffect.entries[it - 1])
        })
        ui.add(look, ui.chipsRow("Entrance", listOf("Default") + Entrance.entries.map { it.title },
            prefs.appEntrance(pkg)?.let { it.ordinal + 1 } ?: 0,
            "How music and live activities (deliveries, timers …) from this app appear.") {
            val e = if (it == 0) null else Entrance.entries[it - 1]
            prefs.setAppEntrance(pkg, e)
            if (e != null && e != Entrance.NONE) controller?.previewEntrance(e)
        })
        ui.add(look, ui.chipsRow("How long", listOf("Default") + DurationPref.entries.map { it.title }, r.duration?.let { it.ordinal + 1 } ?: 0) {
            prefs.setAppDuration(pkg, if (it == 0) null else DurationPref.entries[it - 1])
        })

        c.addView(ui.button("Test it") {
            val ctl = controller ?: return@button needService()
            Previews.notification(ctl, pkg, label, "This is how $label looks in the island", reply = true, group = "test_$pkg")
        }, ui.lp(top = 20))
        c.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(ui.smallButton("Reset to default") { prefs.resetApp(pkg); render(animate = false) })
        }, ui.lp(top = 12))
    }

    // ---- gestures ---------------------------------------------------------------------------

    private fun gestures(c: LinearLayout) {
        header(c, "Gestures", "What happens when you touch the small island.")
        val s = ui.section(c, null)
        for (g in Gesture.entries) {
            ui.add(s, ui.navRow(g.title, prefs.gesture(g).title) {
                AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle(g.title)
                    .setSingleChoiceItems(GestureAction.entries.map { it.title }.toTypedArray(), prefs.gesture(g).ordinal) { d, which ->
                        prefs.setGesture(g, GestureAction.entries[which])
                        d.dismiss()
                        render(animate = false)
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            })
        }
        c.addView(ui.hint("When the island is big: tap opens the app, swipe up or tap outside closes it. " +
            "Swipe sideways to switch between running activities, or tap the bubble next to the island."), ui.lp(top = 12, start = 6, end = 6))
    }

    // ---- shortcuts --------------------------------------------------------------------------

    private fun shortcuts(c: LinearLayout) {
        header(c, "Shortcuts", "Pick up to ${Prefs.MAX_SHORTCUTS} apps to open from the island " +
            "(double tap it by default).")
        val chosenCard = ui.section(c, "Chosen")
        val all = launcherApps()
        val checks = HashMap<String, TextView>()

        fun refreshChosen() {
            chosenCard.removeAllViews()
            val chosen = prefs.shortcuts
            if (chosen.isEmpty()) {
                ui.add(chosenCard, ui.column().apply {
                    setPadding(dpi(18), dpi(16), dpi(18), dpi(16))
                    addView(ui.hint("Nothing yet. Tap apps below to add them."))
                })
            }
            chosen.forEachIndexed { i, pkg ->
                val label = all.firstOrNull { it.pkg == pkg }?.label ?: pkg
                ui.add(chosenCard, ui.row().apply {
                    setPadding(dpi(16), dpi(10), dpi(10), dpi(10))
                    addView(appIconView(pkg), ui.lp(w = dpi(30), h = dpi(30), end = 14))
                    addView(text(16f, Palette.WHITE, 500).apply { text = label }, ui.lp(w = 0, weight = 1f))
                    if (i > 0) addView(ui.smallButton("↑") {
                        prefs.shortcuts = chosen.toMutableList().apply { add(i - 1, removeAt(i)) }
                        refreshChosen()
                    }, ui.lp(w = WRAP, end = 6))
                    addView(ui.smallButton("Remove") {
                        prefs.shortcuts = chosen - pkg
                        checks[pkg]?.text = ""
                        refreshChosen()
                    }, ui.lp(w = WRAP))
                })
            }
        }
        refreshChosen()

        val list = ui.section(c, "All apps")
        for (a in all) {
            val check = text(18f, Ui.SELECTED, 700).apply { text = if (a.pkg in prefs.shortcuts) "✓" else "" }
            checks[a.pkg] = check
            ui.add(list, ui.row().apply {
                setPadding(dpi(16), dpi(10), dpi(18), dpi(10))
                minimumHeight = dpi(52)
                isClickable = true
                background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22FFFFFF), null,
                    rounded(Color.WHITE, dp(18)))
                setOnClickListener {
                    val cur = prefs.shortcuts
                    when {
                        a.pkg in cur -> { prefs.shortcuts = cur - a.pkg; check.text = "" }
                        cur.size >= Prefs.MAX_SHORTCUTS ->
                            Toast.makeText(this@MainActivity, "Remove one first: up to ${Prefs.MAX_SHORTCUTS} apps", Toast.LENGTH_SHORT).show()
                        else -> { prefs.shortcuts = cur + a.pkg; check.text = "✓" }
                    }
                    refreshChosen()
                }
                addView(appIconView(a.pkg), ui.lp(w = dpi(30), h = dpi(30), end = 14))
                addView(text(16f, Palette.WHITE, 500).apply { text = a.label }, ui.lp(w = 0, weight = 1f))
                addView(check, ui.lp(w = WRAP))
            })
        }
    }

    // ---- try it -----------------------------------------------------------------------------

    private fun tryIt(c: LinearLayout) {
        header(c, "Try it", "Watch the island at the top of the screen.")
        c.addView(ui.button("Everything at once") { controller?.preview(Preview.BUSY) ?: needService() }, ui.lp(top = 18))
        c.addView(ui.hint("Music + charging + two messages together: the island shows the important one, " +
            "keeps the others in a bubble and never makes you wait."), ui.lp(top = 8, start = 6, end = 6))
        val kinds = Preview.entries.filter { it != Preview.BUSY }
        val grid = ui.section(c, null).apply { setPadding(dpi(12), dpi(12), dpi(12), dpi(12)) }
        kinds.chunked(3).forEach { chunk ->
            grid.addView(ui.row().apply {
                chunk.forEachIndexed { i, k ->
                    addView(ui.smallButton(k.title) { controller?.preview(k) ?: needService() },
                        LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (i > 0) marginStart = dpi(8) })
                }
                repeat(3 - chunk.size) { addView(View(context), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dpi(8) }) }
            }, ui.lp(top = 4, bottom = 4))
        }
    }

    // ---- system settings --------------------------------------------------------------------

    private fun needService() {
        Toast.makeText(this, "Turn on the accessibility service first", Toast.LENGTH_SHORT).show()
        open(Page.Setup)
    }

    private fun accessibilityOn(): Boolean {
        val me = ComponentName(this, IslandService::class.java)
        val list = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return list.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    private fun notificationAccess(): Boolean =
        getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(this, NotificationListener::class.java))

    private fun openAccessibility() {
        val me = ComponentName(this, IslandService::class.java)
        if (Build.VERSION.SDK_INT >= 31) {
            val detail = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                .putExtra(Intent.EXTRA_COMPONENT_NAME, me.flattenToString())
            if (tryStart(detail)) return
        }
        tryStart(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun openNotificationAccess() {
        val me = ComponentName(this, NotificationListener::class.java)
        val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, me.flattenToString())
        if (!tryStart(detail)) tryStart(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    private fun openAppInfo() {
        tryStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun tryStart(i: Intent): Boolean = try {
        startActivity(i); true
    } catch (e: Exception) {
        false
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        controller?.onListenerConnected() // re-checks the sources that needed the permission
        render(animate = false)
    }

    companion object {
        private const val REQ_PERMS = 7
        const val EXTRA_PAGE = "page"
        const val PAGE_SHORTCUTS = "shortcuts"
        const val PAGE_UPDATES = "updates"
    }
}
