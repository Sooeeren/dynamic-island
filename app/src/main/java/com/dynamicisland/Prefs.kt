package com.dynamicisland

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager

/**
 * Every built-in live activity / alert. Keys starting with "f_" restart the event sources.
 * [defaultBig]: whether it pops open (big) when it starts, or stays a small pill.
 */
enum class Feature(
    val key: String,
    val title: String,
    val summary: String,
    val default: Boolean,
    val defaultBig: Boolean,
    val defaultColor: Int,
) {
    MUSIC("f_music", "Music", "Now playing, album art and controls", true, false, 0),
    CALLS("f_calls", "Calls", "Incoming and ongoing calls with answer / hang up", true, true, 0xFF30D158.toInt()),
    MESSAGES("f_messages", "Unreplied messages", "Chats you haven't answered stay in the island until you reply or clear them", true, false, 0xFF0A84FF.toInt()),
    CHARGING("f_charging", "Charging", "Battery level while plugged in", true, true, 0xFF30D158.toInt()),
    BATTERY_ALERTS("f_battery_alerts", "Low battery & fully charged", "Alerts at 20%, 10%, 5% and 100%", true, true, 0),
    HOTSPOT("f_hotspot", "Hotspot", "While your mobile hotspot is on", true, true, 0xFF30D158.toInt()),
    FLASHLIGHT("f_torch", "Flashlight", "While the flashlight is on", true, false, 0xFFFFD60A.toInt()),
    LIVE("f_live", "Downloads, timers & progress", "Downloads, uploads, builds, renders, 3D prints, EV charging, Quick Share, timers, turn-by-turn and Android 16 Live Updates", true, false, 0),
    DELIVERY("f_delivery", "Deliveries & rides", "ETAs from Uber, Lyft, Bolt, DoorDash, Lieferando, Wolt, parcels …", true, true, 0xFFFF9F0A.toInt()),
    TRAVEL("f_travel", "Flights, transit & theme parks", "Boarding, gate changes, next stops, ride wait times", true, true, 0xFF0A84FF.toInt()),
    SPORTS("f_sports", "Live sports scores", "Scores from ESPN, theScore, FotMob, OneFootball, Sofascore …", true, false, 0xFF30D158.toInt()),
    WORKOUT("f_workout", "Workouts & heart rate", "Live workouts from Strava, Fit, Samsung Health, Garmin …", true, false, 0xFFFF375F.toInt()),
    RECORDING("f_recording", "Screen & voice recording", "A red dot and the recording time", true, false, 0xFFFF453A.toInt()),
    ALARMS("f_alarms", "Alarms", "Ringing alarms with snooze / dismiss", true, true, 0xFFFF9F0A.toInt()),
    SMART_HOME("f_smart_home", "Smart home & doorbells", "Alerts from Google Home, SmartThings, Ring, Nest, Home Assistant …", true, true, 0xFF0A84FF.toInt()),
    UNLOCK("f_unlock", "Unlock animation", "A lock that opens when you unlock (fingerprint, face or PIN)", true, false, 0xFF30D158.toInt()),
    /** On by default only where the phone has face unlock hardware, see [Prefs.enabled]. */
    FACE_SCAN("f_face_scan", "Face scan animation", "A scanning face on the lock screen while face unlock looks for you", true, false, 0xFF0A84FF.toInt()),
    BLUETOOTH("f_bluetooth", "Bluetooth devices", "Any Bluetooth device connecting (needs the Bluetooth permission)", true, true, 0xFF0A84FF.toInt()),
    SHELF("f_shelf", "Shelf (drag & drop, clipboard)", "Drag text or links onto the island to keep them; paste your clipboard into it", true, false, 0xFF63E6E2.toInt()),
    RINGER("f_ringer", "Silent / vibrate", "When the ringer mode changes", true, false, 0),
    AUDIO_DEVICES("f_audio_devices", "Headphones & speakers", "When Bluetooth or wired audio connects", true, true, 0xFF0A84FF.toInt()),
    AIRPLANE("f_airplane", "Airplane mode", "When airplane mode is switched", true, false, 0xFFFF9F0A.toInt()),
    NOTIFICATIONS("f_notifications", "App notifications", "Peek new notifications and reply (per-app settings under Apps)", false, true, 0),
    VOLUME("f_volume", "Volume changes", "A volume bar when you press the volume keys", false, false, 0),
    PRIVACY("f_privacy", "Camera & mic in use", "A green (camera) or orange (mic) dot beside the island while an app uses them", true, false, 0),
    SELFIE("f_selfie", "Front camera buddy", "A cute animal beside the lens while the front camera is on, so you look into the camera", true, false, 0xFFFF375F.toInt()),
    BRAINROT("f_brainrot", "Brainrot timer", "Counts how long you scroll in Instagram, TikTok and other apps you choose", false, false, 0),
}

// ---- brainrot timer -------------------------------------------------------------------------

/** When the running time turns orange and red (minutes; 0 = never). */
enum class TimerColors(val title: String, private val orange: Int, private val red: Int) {
    STRICT("5 / 10 min", 5, 10), NORMAL("10 / 20 min", 10, 20), RELAXED("20 / 40 min", 20, 40), OFF("Always white", 0, 0);

    fun color(ms: Long): Int {
        val m = ms / 60_000
        return when {
            red in 1..m -> 0xFFFF453A.toInt()
            orange in 1..m -> 0xFFFF9F0A.toInt()
            else -> 0xFFFFFFFF.toInt()
        }
    }
}

enum class TimerNudge(val title: String, val minutes: Int) {
    OFF("Off", 0), M5("5 min", 5), M10("10 min", 10), M15("15 min", 15), M30("30 min", 30),
}

/** Apps the timer starts with; only the installed ones show up in the settings. */
val TIMER_APPS = setOf(
    "com.instagram.android", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.google.android.youtube",
    "com.snapchat.android", "com.twitter.android", "com.reddit.frontpage", "com.facebook.katana", "com.instagram.barcelona",
)

// ---- front camera buddy ---------------------------------------------------------------------

/** Who sits next to the front camera. [emoji] is empty for the two special choices. */
enum class Buddy(val title: String, val emoji: String) {
    PUPPY("Puppy", "🐶"), KITTEN("Kitten", "🐱"), BUNNY("Bunny", "🐰"), FOX("Fox", "🦊"),
    PANDA("Panda", "🐼"), KOALA("Koala", "🐨"), BEAR("Bear", "🐻"), HAMSTER("Hamster", "🐹"),
    FROG("Frog", "🐸"), MONKEY("Monkey", "🐵"), PENGUIN("Penguin", "🐧"), CHICK("Chick", "🐥"),
    UNICORN("Unicorn", "🦄"), OCTOPUS("Octopus", "🐙"), DINO("Dino", "🦖"),
    /** A different animal every few seconds. */
    MIX("Surprise me", ""),
    /** Whatever the user typed (an emoji, a word …). */
    CUSTOM("Your own", "");

    companion object {
        val animals get() = entries.filter { it.emoji.isNotEmpty() }
    }
}

enum class BuddyMove(val title: String) {
    BOUNCE("Bounce"), WIGGLE("Wiggle"), PEEK("Peek-a-boo"), PULSE("Heartbeat"),
    SPIN("Spin"), FLOAT("Float"), STILL("Still"),
}

/** What the other side of the camera shows. */
enum class BuddyExtra(val title: String) {
    TWIN("Another buddy"), SAME("Same buddy"), TEXT("Text"), ARROW("Arrow"),
    SPARKLES("Sparkles"), EYES("Eyes"), HEARTS("Hearts"), NONE("Nothing"),
}

/** Diameter of the buddy (with its bubble) in dp. */
enum class BuddySize(val title: String, val dp: Int) { SMALL("Small", 22), NORMAL("Normal", 26), LARGE("Large", 30) }

/** How long the buddy stays each time the front camera turns on (0 = the whole time). */
enum class BuddyTime(val title: String, val ms: Long) {
    ALWAYS("While it's on", 0), S10("10 s", 10_000), S30("30 s", 30_000), M1("1 min", 60_000),
}

/** What a gesture on the collapsed island does. */
enum class GestureAction(val title: String) {
    EXPAND("Expand (or quick controls when idle)"),
    QUICK_CONTROLS("Quick controls"),
    SHORTCUTS("App shortcuts"),
    OPEN_APP("Open the current app"),
    PLAY_PAUSE("Play / pause music"),
    FLASHLIGHT("Toggle flashlight"),
    SCREENSHOT("Take screenshot"),
    NOTIFICATIONS("Open notifications"),
    QUICK_SETTINGS("Open quick settings"),
    LOCK("Lock screen"),
    NONE("Nothing"),
}

enum class Gesture(val key: String, val title: String, val default: GestureAction) {
    TAP("g_tap", "Tap", GestureAction.EXPAND),
    DOUBLE_TAP("g_double", "Double tap", GestureAction.SHORTCUTS),
    LONG_PRESS("g_long", "Long press", GestureAction.OPEN_APP),
    SWIPE_DOWN("g_swipe_down", "Swipe down", GestureAction.QUICK_CONTROLS),
}

enum class IslandStyle(val title: String) {
    BLACK("Black"),
    MATERIAL_YOU("Material You"),
    CUSTOM("Custom colour"),
}

enum class AnimStyle(val title: String) {
    SPRING("Spring"),
    BOUNCY("Bouncy"),
    SMOOTH("Smooth"),
    SNAPPY("Snappy"),
    FADE("Fade"),
}

/** How a new activity (music, timer, delivery …) makes its entrance in the island. */
enum class Entrance(val title: String) {
    NONE("None"),
    POP("Pop"),
    DROP("Drop"),
    STRETCH("Stretch"),
    JELLY("Jelly"),
    FLIP("Flip"),
    RIPPLE("Ripple"),
    BLOOM("Bloom"),
    GENIE("Genie"),
}

/** A short show-off animation drawn on the island when an alert arrives. */
enum class AlertEffect(val title: String) {
    NONE("None"),
    RING("Line around"),
    RAINBOW("Rainbow ring"),
    GLOW("Glow"),
    PULSE("Pulse"),
    SHIMMER("Shimmer"),
    FLASH("Flash"),
}

enum class Outline(val title: String) { NONE("None"), SUBTLE("Subtle"), ACCENT("Accent") }

enum class IslandSize(val title: String) { BIG("Big"), SMALL("Small") }

enum class IconMode(val title: String) {
    APP("App icon"),
    PICTURE("Picture"),
    SYMBOL("Symbol"),
    NONE("No icon"),
}

enum class DurationPref(val title: String, val factor: Float) {
    SHORT("Short", 0.6f), NORMAL("Normal", 1f), LONG("Long", 1.7f)
}

enum class TriState(val title: String) { DEFAULT("Default"), ON("On"), OFF("Off") }

/** How one built-in activity looks. color 0 = automatic. anim null = global style. */
data class ActRule(val size: IslandSize, val color: Int, val anim: AnimStyle?, val effect: AlertEffect? = null)

/** Settings for one notification type (delivery, flight, sports …). null / 0 = follow its group. */
data class KindRule(val enabled: Boolean, val size: IslandSize?, val color: Int, val anim: AnimStyle?, val effect: AlertEffect?)

/** How notifications (and music) from one app appear. */
data class AppRule(
    val show: TriState,
    val music: Boolean,
    val size: IslandSize,
    val icon: IconMode,
    val color: Int,
    val anim: AnimStyle?,
    val duration: DurationPref?,
    val reply: Boolean,
)

/** Accent colours offered in the pickers (0 = automatic). */
val ACCENTS = listOf(
    0, 0xFFFFFFFF.toInt(), 0xFFFF453A.toInt(), 0xFFFF9F0A.toInt(), 0xFFFFD60A.toInt(), 0xFF30D158.toInt(),
    0xFF63E6E2.toInt(), 0xFF0A84FF.toInt(), 0xFFBF5AF2.toInt(), 0xFFFF375F.toInt(),
)

/** Island background colours for the CUSTOM style. */
val ISLAND_COLORS = listOf(
    0xFF000000.toInt(), 0xFF1C1C1E.toInt(), 0xFF0B1A33.toInt(), 0xFF24112E.toInt(),
    0xFF0F2418.toInt(), 0xFF2E0F14.toInt(), 0xFF2B2006.toInt(), 0xFF3A3A3C.toInt(),
)

class Prefs(context: Context) {
    val sp: SharedPreferences = context.getSharedPreferences("island", Context.MODE_PRIVATE)

    private fun int(key: String, def: Int) = sp.getInt(key, def)
    private fun putInt(key: String, v: Int) = sp.edit().putInt(key, v).apply()
    private fun bool(key: String, def: Boolean) = sp.getBoolean(key, def)
    private fun putBool(key: String, v: Boolean) = sp.edit().putBoolean(key, v).apply()
    private inline fun <reified E : Enum<E>> enum(key: String, def: E): E =
        sp.getString(key, null)?.let { s -> enumValues<E>().firstOrNull { it.name == s } } ?: def
    private fun nullableEnum(key: String): Entrance? =
        sp.getString(key, null)?.let { s -> Entrance.entries.firstOrNull { it.name == s } }
    private fun <E : Enum<E>> putEnum(key: String, v: E?) =
        sp.edit().apply { if (v == null) remove(key) else putString(key, v.name) }.apply()

    // Phones without face unlock would show the scan on every wake, so it starts off there.
    private val hasFace = context.packageManager.hasSystemFeature(PackageManager.FEATURE_FACE)

    fun enabled(f: Feature): Boolean = bool(f.key, if (f == Feature.FACE_SCAN) hasFace else f.default)
    fun set(f: Feature, on: Boolean) = putBool(f.key, on)

    // ---- behaviour --------------------------------------------------------------------------

    /** false = the island only appears when something happens; true = always there, like iOS. */
    var showIdle: Boolean
        get() = bool(KEY_SHOW_IDLE, false)
        set(v) = putBool(KEY_SHOW_IDLE, v)
    var hideFullscreen: Boolean
        get() = bool(KEY_HIDE_FULLSCREEN, true)
        set(v) = putBool(KEY_HIDE_FULLSCREEN, v)
    var haptics: Boolean
        get() = bool("haptics", true)
        set(v) = putBool("haptics", v)
    /** Show a second running activity as a small bubble next to the island. */
    var splitBubble: Boolean
        get() = bool("split", true)
        set(v) = putBool("split", v)
    var effect: AlertEffect
        get() = enum("effect", AlertEffect.RING)
        set(v) = putEnum("effect", v)
    /** Also play the effect for system alerts (charging, ringer, …), not only notifications and calls. */
    var effectAll: Boolean
        get() = bool("effect_all", false)
        set(v) = putBool("effect_all", v)
    /** Use the real audio output for the music bars (needs the microphone permission). */
    var realWaveform: Boolean
        get() = bool("real_wave", false)
        set(v) = putBool("real_wave", v)
    /** Wattage, voltage … in the opened charging card. */
    var chargeStats: Boolean
        get() = bool(KEY_CHARGE_STATS, true)
        set(v) = putBool(KEY_CHARGE_STATS, v)
    /** How new activities appear. Off by default: the island's own morph is enough for most people. */
    var entrance: Entrance
        get() = enum("entrance", Entrance.NONE)
        set(v) = putEnum("entrance", v)
    var alertDuration: DurationPref
        get() = enum("alert_duration", DurationPref.NORMAL)
        set(v) = putEnum("alert_duration", v)

    // ---- front camera buddy ------------------------------------------------------------------

    var buddy: Buddy
        get() = enum("selfie_buddy", Buddy.PUPPY)
        set(v) = putEnum("selfie_buddy", v)
    /** Used when [buddy] is CUSTOM. */
    var buddyCustom: String
        get() = sp.getString("selfie_custom", null)?.takeIf { it.isNotBlank() } ?: "🧸"
        set(v) = sp.edit().putString("selfie_custom", v.trim()).apply()
    var buddyMove: BuddyMove
        get() = enum("selfie_move", BuddyMove.BOUNCE)
        set(v) = putEnum("selfie_move", v)
    var buddyExtra: BuddyExtra
        get() = enum("selfie_extra", BuddyExtra.SPARKLES)
        set(v) = putEnum("selfie_extra", v)
    var buddyText: String
        get() = sp.getString("selfie_text", null)?.takeIf { it.isNotBlank() } ?: "Look here"
        set(v) = sp.edit().putString("selfie_text", v.trim()).apply()
    /** true = the buddy sits right of the camera and the extra on the left. */
    var buddyRight: Boolean
        get() = bool("selfie_right", false)
        set(v) = putBool("selfie_right", v)
    var buddySize: BuddySize
        get() = enum("selfie_size", BuddySize.NORMAL)
        set(v) = putEnum("selfie_size", v)
    /** A soft tinted bubble behind the buddy. */
    var buddyDisc: Boolean
        get() = bool("selfie_disc", true)
        set(v) = putBool("selfie_disc", v)
    var buddyTime: BuddyTime
        get() = enum("selfie_time", BuddyTime.ALWAYS)
        set(v) = putEnum("selfie_time", v)
    /** Also show it in fullscreen apps: most camera apps hide the status bar. */
    var buddyFullscreen: Boolean
        get() = bool("selfie_fullscreen", true)
        set(v) = putBool("selfie_fullscreen", v)

    // ---- brainrot timer ----------------------------------------------------------------------

    private var timerAppsCache: Set<String>? = null
    /** Asked on every window change, so it is kept in memory. */
    var timerApps: Set<String>
        get() = timerAppsCache ?: (sp.getStringSet(KEY_TIMER_APPS, null)?.toSet() ?: TIMER_APPS).also { timerAppsCache = it }
        set(v) { timerAppsCache = v; sp.edit().putStringSet(KEY_TIMER_APPS, v).apply() }
    /** The settings screen and the service each have their own [Prefs]. */
    fun forgetTimerApps() { timerAppsCache = null }
    var timerColors: TimerColors
        get() = enum("timer_colors", TimerColors.NORMAL)
        set(v) = putEnum("timer_colors", v)
    var timerNudge: TimerNudge
        get() = enum("timer_nudge", TimerNudge.OFF)
        set(v) = putEnum("timer_nudge", v)
    /** Stories and short videos often hide the status bar; keep the timer visible there. */
    var timerFullscreen: Boolean
        get() = bool("timer_fullscreen", true)
        set(v) = putBool("timer_fullscreen", v)

    // ---- size & position (dp / percent) -----------------------------------------------------

    var offsetX: Int
        get() = int(KEY_OFFSET_X, 0)
        set(v) = putInt(KEY_OFFSET_X, v)
    var offsetY: Int
        get() = int(KEY_OFFSET_Y, 0)
        set(v) = putInt(KEY_OFFSET_Y, v)
    var heightAdjust: Int
        get() = int(KEY_HEIGHT, 0)
        set(v) = putInt(KEY_HEIGHT, v)
    var idleExtra: Int
        get() = int(KEY_IDLE_EXTRA, 36)
        set(v) = putInt(KEY_IDLE_EXTRA, v)
    /** Width of the small (compact) island, percent of normal. */
    var compactScale: Int
        get() = int("compact_scale", 100)
        set(v) = putInt("compact_scale", v)
    /** Width of the big (expanded) island, percent of the screen. */
    var expandedWidth: Int
        get() = int("expanded_width", 96)
        set(v) = putInt("expanded_width", v)
    /** Corner radius of the big island in dp. */
    var expandedRadius: Int
        get() = int("expanded_radius", 40)
        set(v) = putInt("expanded_radius", v)

    fun resetLayout() = sp.edit().apply {
        listOf(KEY_OFFSET_X, KEY_OFFSET_Y, KEY_HEIGHT, KEY_IDLE_EXTRA, "compact_scale", "expanded_width", "expanded_radius")
            .forEach(::remove)
    }.apply()

    // ---- look -------------------------------------------------------------------------------

    var style: IslandStyle
        get() = enum(KEY_STYLE, IslandStyle.BLACK)
        set(v) = putEnum(KEY_STYLE, v)
    var customColor: Int
        get() = int("custom_color", ISLAND_COLORS[2])
        set(v) = putInt("custom_color", v)
    /** 0 = automatic (white, or wallpaper accent with Material You). */
    var accent: Int
        get() = int("accent", 0)
        set(v) = putInt("accent", v)
    var outline: Outline
        get() = enum("outline", Outline.NONE)
        set(v) = putEnum("outline", v)
    var animStyle: AnimStyle
        get() = enum("anim_style", AnimStyle.SPRING)
        set(v) = putEnum("anim_style", v)
    /** Animation speed in percent: 50 = slow, 100 = normal, 200 = fast. */
    var animSpeed: Int
        get() = int(KEY_ANIM_SPEED, 100)
        set(v) = putInt(KEY_ANIM_SPEED, v)

    // ---- gestures & shortcuts ---------------------------------------------------------------

    fun gesture(g: Gesture): GestureAction = enum(g.key, g.default)
    fun setGesture(g: Gesture, a: GestureAction) = putEnum(g.key, a)

    /** App icons beside the camera while nothing is happening. */
    var quickOn: Boolean
        get() = bool("quick_on", false)
        set(v) = putBool("quick_on", v)
    /** Package name, or empty for none. */
    var quickLeft: String
        get() = sp.getString("quick_left", "")!!
        set(v) = sp.edit().putString("quick_left", v).apply()
    var quickRight: String
        get() = sp.getString("quick_right", "")!!
        set(v) = sp.edit().putString("quick_right", v).apply()

    /** Package names for the shortcuts card, in order (max 6). */
    var shortcuts: List<String>
        get() = sp.getString(KEY_SHORTCUTS, "")!!.split(',').filter { it.isNotBlank() }
        set(v) = sp.edit().putString(KEY_SHORTCUTS, v.take(MAX_SHORTCUTS).joinToString(",")).apply()

    // ---- per built-in activity --------------------------------------------------------------

    fun actRule(f: Feature) = ActRule(
        size = enum("act.${f.key}.size", if (f.defaultBig) IslandSize.BIG else IslandSize.SMALL),
        color = int("act.${f.key}.color", 0),
        anim = sp.getString("act.${f.key}.anim", null)?.let { s -> AnimStyle.entries.firstOrNull { it.name == s } },
        effect = sp.getString("act.${f.key}.effect", null)?.let { s -> AlertEffect.entries.firstOrNull { it.name == s } },
    )
    fun setActEffect(f: Feature, v: AlertEffect?) = putEnum("act.${f.key}.effect", v)
    fun actEntrance(f: Feature): Entrance? = nullableEnum("act.${f.key}.fly")
    fun setActEntrance(f: Feature, v: Entrance?) = putEnum("act.${f.key}.fly", v)

    // ---- per notification type ----------------------------------------------------------------

    fun kindRule(k: LiveKind) = KindRule(
        enabled = bool("kind.${k.name}.on", true),
        size = sp.getString("kind.${k.name}.size", null)?.let { s -> IslandSize.entries.firstOrNull { it.name == s } },
        color = int("kind.${k.name}.color", 0),
        anim = sp.getString("kind.${k.name}.anim", null)?.let { s -> AnimStyle.entries.firstOrNull { it.name == s } },
        effect = sp.getString("kind.${k.name}.effect", null)?.let { s -> AlertEffect.entries.firstOrNull { it.name == s } },
    )
    fun setKindOn(k: LiveKind, v: Boolean) = putBool("kind.${k.name}.on", v)
    fun setKindSize(k: LiveKind, v: IslandSize?) = putEnum("kind.${k.name}.size", v)
    fun setKindColor(k: LiveKind, v: Int) = putInt("kind.${k.name}.color", v)
    fun setKindAnim(k: LiveKind, v: AnimStyle?) = putEnum("kind.${k.name}.anim", v)
    fun setKindEffect(k: LiveKind, v: AlertEffect?) = putEnum("kind.${k.name}.effect", v)

    /** Effective values for a type: its own setting, else its group's. */
    fun kindSize(k: LiveKind) = kindRule(k).size ?: actRule(k.feature).size
    fun kindColor(k: LiveKind) = kindRule(k).color.takeIf { it != 0 } ?: actRule(k.feature).color.takeIf { it != 0 }
    fun kindAnim(k: LiveKind) = kindRule(k).anim ?: actRule(k.feature).anim
    fun kindEffect(k: LiveKind) = kindRule(k).effect ?: actRule(k.feature).effect
    fun kindEntrance(k: LiveKind): Entrance? = nullableEnum("kind.${k.name}.fly")
    fun setKindEntrance(k: LiveKind, v: Entrance?) = putEnum("kind.${k.name}.fly", v)
    fun kindOn(k: LiveKind) = enabled(k.feature) && kindRule(k).enabled
    fun setActSize(f: Feature, v: IslandSize) = putEnum("act.${f.key}.size", v)
    fun setActColor(f: Feature, v: Int) = putInt("act.${f.key}.color", v)
    fun setActAnim(f: Feature, v: AnimStyle?) = putEnum("act.${f.key}.anim", v)

    // ---- per app ----------------------------------------------------------------------------

    fun appRule(pkg: String) = AppRule(
        show = enum("app.$pkg.show", TriState.DEFAULT),
        music = bool("app.$pkg.music", true),
        size = enum("app.$pkg.size", IslandSize.BIG),
        icon = enum("app.$pkg.icon", IconMode.PICTURE),
        color = int("app.$pkg.color", 0),
        anim = sp.getString("app.$pkg.anim", null)?.let { s -> AnimStyle.entries.firstOrNull { it.name == s } },
        duration = sp.getString("app.$pkg.duration", null)?.let { s -> DurationPref.entries.firstOrNull { it.name == s } },
        reply = bool("app.$pkg.reply", true),
    )
    fun setAppShow(pkg: String, v: TriState) = putEnum("app.$pkg.show", v)
    fun setAppMusic(pkg: String, v: Boolean) = putBool("app.$pkg.music", v)
    fun setAppSize(pkg: String, v: IslandSize) = putEnum("app.$pkg.size", v)
    fun setAppIcon(pkg: String, v: IconMode) = putEnum("app.$pkg.icon", v)
    fun setAppColor(pkg: String, v: Int) = putInt("app.$pkg.color", v)
    fun setAppAnim(pkg: String, v: AnimStyle?) = putEnum("app.$pkg.anim", v)
    fun setAppDuration(pkg: String, v: DurationPref?) = putEnum("app.$pkg.duration", v)
    fun setAppReply(pkg: String, v: Boolean) = putBool("app.$pkg.reply", v)
    fun appEffect(pkg: String): AlertEffect? =
        sp.getString("app.$pkg.effect", null)?.let { s -> AlertEffect.entries.firstOrNull { it.name == s } }
    fun setAppEffect(pkg: String, v: AlertEffect?) = putEnum("app.$pkg.effect", v)
    fun appEntrance(pkg: String): Entrance? = nullableEnum("app.$pkg.fly")
    fun setAppEntrance(pkg: String, v: Entrance?) = putEnum("app.$pkg.fly", v)

    /** How an activity appears when it starts: app, then type, then activity, then the global setting. */
    fun entranceFor(f: Feature, kind: LiveKind?, pkg: String?): Entrance =
        pkg?.let(::appEntrance) ?: kind?.let(::kindEntrance) ?: actEntrance(f) ?: entrance

    fun hasAppRule(pkg: String) = sp.all.keys.any { it.startsWith("app.$pkg.") }
    fun resetApp(pkg: String) = sp.edit().apply { sp.all.keys.filter { it.startsWith("app.$pkg.") }.forEach(::remove) }.apply()

    /** Whether notifications from [pkg] should appear at all. */
    fun appNotificationsOn(pkg: String): Boolean = when (appRule(pkg).show) {
        TriState.ON -> true
        TriState.OFF -> false
        TriState.DEFAULT -> enabled(Feature.NOTIFICATIONS)
    }

    companion object {
        const val MAX_SHORTCUTS = 6
        const val KEY_CHARGE_STATS = "charge_stats"
        const val KEY_TIMER_APPS = "timer_apps"
        const val KEY_STYLE = "style"
        const val KEY_ANIM_SPEED = "anim_speed"
        const val KEY_SHORTCUTS = "shortcuts"
        const val FEATURE_PREFIX = "f_"
        const val QUICK_PREFIX = "quick_"
        const val KEY_SHOW_IDLE = "show_idle"
        const val KEY_HIDE_FULLSCREEN = "hide_fullscreen"
        const val KEY_OFFSET_X = "offset_x"
        const val KEY_OFFSET_Y = "offset_y"
        const val KEY_HEIGHT = "height_adj"
        const val KEY_IDLE_EXTRA = "idle_extra"

        /** Keys that only change colours / look (re-theme without moving anything). */
        val LOOK_KEYS = setOf(KEY_STYLE, KEY_ANIM_SPEED, "custom_color", "accent", "outline", "anim_style", "effect", "effect_all", "real_wave")
    }
}
