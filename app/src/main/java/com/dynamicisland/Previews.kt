package com.dynamicisland

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import com.dynamicisland.ui.Palette
import com.dynamicisland.ui.accentFrom
import com.dynamicisland.ui.appIcon
import com.dynamicisland.ui.appLabel
import com.dynamicisland.ui.icon

/** Things the settings screen can show in the island for trying out. */
enum class Preview(val title: String) {
    MUSIC("Music"), CHARGING("Charging"), HOTSPOT("Hotspot"), CALL("Call"), NOTIFICATION("Notification"),
    REPLY("Reply"), DOWNLOAD("Download"), TIMER("Timer"), NAVIGATION("Navigation"), CONTROLS("Controls"),
    SHORTCUTS("Shortcuts"), SILENT("Silent"), FLASHLIGHT("Flashlight"),
    DELIVERY("Delivery"), RIDE("Ride"), FLIGHT("Flight"), SPORTS("Sports"), WORKOUT("Workout"), RECORDING("Recording"),
    ALARM("Alarm"), DOORBELL("Doorbell"), EV("EV charging"), PRINT("3D print"), UNLOCK("Unlock"), FACE_SCAN("Face scan"),
    MESSAGES("Unreplied messages"), PRIVACY("Camera & mic"), SELFIE("Front camera buddy"), BRAINROT("Brainrot timer"), SHELF("Shelf"),
    BUSY("Everything at once"),
}

/** Fake activities so every look can be tried without waiting for the real event. */
internal object Previews {

    /** Keys of the activities shown as samples, with the timer that ends each one. */
    private val samples = LinkedHashMap<String, Runnable>()
    val keys: Set<String> get() = samples.keys
    private val chatIds = mutableSetOf<String>()
    /** Token of multi-step previews. */
    private val STEPS = Any()

    fun clear(c: IslandController) {
        c.handler.removeCallbacksAndMessages(STEPS)
        samples.toMap().forEach { (key, timer) -> c.handler.removeCallbacks(timer); c.removeOngoing(key) }
        samples.clear()
        chatIds.toList().forEach { c.messages.remove(it) }
        chatIds.clear()
    }

    private fun step(c: IslandController, ms: Long, block: () -> Unit) {
        c.handler.postDelayed({ c.sample(block) }, STEPS, ms)
    }

    fun run(c: IslandController, kind: Preview) {
        val ctx = c.ctx
        val now = SystemClock.elapsedRealtime()
        when (kind) {
            Preview.MUSIC -> {
                val art = art()
                c.setOngoing(IslandActivity.Music(
                    "Midnight Drive", "Preview Artist", art, null, true, 42_000, now, 1f, 214_000,
                    accentFrom(art), null, null, key = IslandController.PREVIEW_MUSIC))
                c.selectedKey = IslandController.PREVIEW_MUSIC
                c.render()
                if (c.holdSamples) c.peek(IslandController.PREVIEW_MUSIC, 3000, Feature.MUSIC)
                removeLater(c, IslandController.PREVIEW_MUSIC, 15_000)
            }
            Preview.CHARGING -> {
                c.setOngoing(IslandActivity.Charging(72, false, 47 * 60_000L, now - 25 * 60_000, 41, key = "preview_charging"))
                c.peek("preview_charging", 3500, Feature.CHARGING)
                removeLater(c, "preview_charging", 10_000)
            }
            Preview.HOTSPOT -> {
                c.setOngoing(IslandActivity.Hotspot(key = "preview_hotspot"))
                c.peek("preview_hotspot", 2500, Feature.HOTSPOT)
                removeLater(c, "preview_hotspot", 10_000)
            }
            Preview.FLASHLIGHT -> {
                c.setOngoing(IslandActivity.Flashlight(null, key = "preview_torch"))
                c.peek("preview_torch", 3000, Feature.FLASHLIGHT)
                removeLater(c, "preview_torch", 10_000)
            }
            Preview.CALL -> {
                c.setOngoing(IslandActivity.Call(
                    "Alex", "Incoming call", null, null, true,
                    listOf(IslandActivity.Action("Decline", null), IslandActivity.Action("Answer", null)),
                    null, key = "call:preview"))
                c.peek("call:preview", 6000, Feature.CALLS, AlertLevel.HIGH)
                removeLater(c, "call:preview", 6500)
            }
            Preview.NOTIFICATION -> notification(c, ctx.packageName, "Messages", "See you at 8? Bring snacks.", reply = false)
            Preview.REPLY -> notification(c, ctx.packageName, "Sam", "Are you coming tonight?", reply = true)
            Preview.SILENT -> c.alert(AlertData(ctx.icon(R.drawable.ic_bell_off), Palette.RED, "Silent",
                durationMs = 2200, group = "ringer", level = AlertLevel.LOW), Feature.RINGER)
            Preview.DOWNLOAD -> {
                val key = "live:preview_download"
                c.handler.removeCallbacksAndMessages(STEPS)
                fun tick(f: Float) {
                    c.setOngoing(IslandActivity.Progress("Downloading update", "island-2.0.zip · 48 MB",
                        ctx.appIcon(ctx.packageName), f, null, key))
                    if (f < 1f || c.holdSamples) step(c, 300) { tick(if (f < 1f) (f + 0.04f).coerceAtMost(1f) else 0.05f) }
                }
                tick(0.05f)
                c.selectedKey = key
                c.render()
                removeLater(c, key, 7700)
            }
            Preview.TIMER -> {
                val key = "live:preview_timer"
                c.setOngoing(IslandActivity.Timer("Pasta", null, System.currentTimeMillis() + 5 * 60_000 + 900, true, null,
                    listOf(IslandActivity.Action("Pause", null)), key))
                c.selectedKey = key
                c.render()
                removeLater(c, key, 15_000)
            }
            Preview.NAVIGATION -> {
                val key = "live:preview_nav"
                c.setOngoing(IslandActivity.Navigation("Turn right onto Main Street", "200 m", "Arrival 16:44 · 5 min", "200 m",
                    ManeuverDrawable(Maneuver.RIGHT), true, 0.3f, listOf(IslandActivity.Action("End", null)), null, key))
                c.peek(key, 3500, Feature.LIVE)
                removeLater(c, key, 12_000)
            }
            Preview.DELIVERY -> live(c, LiveKind.DELIVERY, "Your food is on the way", "Lieferando · Pizza Napoli", "12 min")
            Preview.RIDE -> live(c, LiveKind.RIDE, "Your driver is arriving", "Grey Toyota Prius · M-AB 1234", "3 min",
                actions = listOf(IslandActivity.Action("Contact", null)))
            Preview.FLIGHT -> live(c, LiveKind.FLIGHT, "LH 400 to New York", "Boarding 14:35 · Gate B12", "Gate B12")
            Preview.SPORTS -> live(c, LiveKind.SPORTS, "Bayern 2–1 Dortmund", "78' · Bundesliga", "2–1")
            Preview.WORKOUT -> live(c, LiveKind.WORKOUT, "Outdoor run", "5.2 km · 5:12 /km · 142 bpm", null,
                chrono = System.currentTimeMillis() - 26 * 60_000)
            Preview.RECORDING -> live(c, LiveKind.RECORDING, "Screen recording", "Tap to stop", null,
                chrono = System.currentTimeMillis())
            Preview.ALARM -> live(c, LiveKind.ALARM, "Alarm", "07:00 · Wake up", "07:00",
                actions = listOf(IslandActivity.Action("Snooze", null), IslandActivity.Action("Dismiss", null)), ms = 8000)
            Preview.EV -> live(c, LiveKind.EV, "Charging at Ionity", "62% · 48 kW · 18 min left", "48 kW", fraction = 0.62f)
            Preview.PRINT -> live(c, LiveKind.PRINT, "Benchy.gcode", "Layer 142 / 230 · 41 min left", "41 min", fraction = 0.61f)
            Preview.DOORBELL -> c.alert(AlertData(ctx.icon(R.drawable.ic_home), 0xFFFF9F0A.toInt(), "Front door",
                "Someone is at your door", AlertStyle.BANNER, 5000, group = "preview_door", level = AlertLevel.HIGH), Feature.SMART_HOME)
            Preview.UNLOCK -> c.showUnlock()
            Preview.FACE_SCAN -> {
                c.showFaceScan()
                step(c, 2600) { c.showUnlock() }
            }
            Preview.PRIVACY -> {
                // Alone it is its own small pill; next to music it shrinks to the dot.
                c.setOngoing(IslandActivity.Privacy(camera = true, mic = false))
                step(c, 2500) { run(c, Preview.MUSIC) }
                step(c, 6000) { if (c.has(KEY_PRIVACY)) c.setOngoing(IslandActivity.Privacy(camera = false, mic = true)) }
                removeLater(c, KEY_PRIVACY, 11_000)
            }
            Preview.MESSAGES -> {
                val chats = listOf(
                    Triple("Sam", "Are you coming tonight?", 0xFF0A84FF.toInt()),
                    Triple("Mia", "Can you send me the photos?", 0xFFFF375F.toInt()),
                )
                for ((i, chat) in chats.withIndex()) {
                    val id = "preview_chat_$i"
                    c.messages.add(Chat(id, ctx.packageName, chat.first, chat.second,
                        BitmapDrawable(ctx.resources, avatar(chat.first.first(), chat.third)),
                        open = { c.messages.remove(id) }, reply = { }))
                    chatIds += id
                    if (!c.holdSamples) step(c, 20_000) { c.messages.remove(id) }
                }
            }
            Preview.SELFIE -> {
                if (!c.has(PREVIEW_SELFIE)) c.setOngoing(IslandActivity.Selfie(key = PREVIEW_SELFIE))
                if (c.holdSamples) c.peek(PREVIEW_SELFIE, 2500, Feature.SELFIE)
                removeLater(c, PREVIEW_SELFIE, 9000)
            }
            Preview.BRAINROT -> {
                val key = "preview_brainrot"
                val pkg = c.prefs.timerApps.firstOrNull { ctx.appIcon(it) != null }
                // Starts just before the colour changes, so that shows too.
                c.setOngoing(IslandActivity.Brainrot(pkg ?: ctx.packageName, ctx.appLabel(pkg) ?: "Instagram",
                    ctx.appIcon(pkg ?: ctx.packageName), now - 10 * 60_000 + 4000, 47 * 60_000, 9, 85 * 60_000, key))
                c.selectedKey = key
                c.peek(key, 2500, Feature.BRAINROT)
                c.render()
                removeLater(c, key, 12_000)
            }
            // While settings hold their samples, don't fill the real shelf on every change.
            Preview.SHELF -> if (c.holdSamples) {
                c.setOngoing(IslandActivity.Shelf(1, "", key = "preview_shelf"))
                removeLater(c, "preview_shelf", 10_000)
            } else c.shelf.addClip(android.content.ClipData.newPlainText("Shelf", "https://example.com/an-interesting-article"))
            Preview.CONTROLS -> c.openControls()
            Preview.SHORTCUTS -> c.openShortcuts()
            Preview.BUSY -> {
                // Charging, music and two messages arriving together: shows how the island juggles them.
                run(c, Preview.MUSIC)
                run(c, Preview.CHARGING)
                notification(c, ctx.packageName, "Anna", "Are you free later?", reply = false, group = "busy1")
                step(c, 700) {
                    notification(c, ctx.packageName, "Ben", "Call me when you can", reply = false, group = "busy2")
                }
            }
        }
    }

    /** A sample notification that follows the per-app rules of [pkg] (so the Apps page can test them). */
    fun notification(c: IslandController, pkg: String, title: String, text: String, reply: Boolean, group: String = "preview_$pkg") {
        val ctx = c.ctx
        val rule = c.prefs.appRule(pkg)
        val appIcon = ctx.appIcon(pkg)
        val icon = when (rule.icon) {
            IconMode.APP, IconMode.PICTURE -> appIcon
            IconMode.SYMBOL -> ctx.icon(R.drawable.ic_bell)
            IconMode.NONE -> null
        }
        val color = rule.color.takeIf { it != 0 }
        c.alert(AlertData(
            icon = icon,
            tint = if (rule.icon == IconMode.SYMBOL) (color ?: Palette.BLUE) else null,
            title = title,
            subtitle = text,
            style = if (rule.size == IslandSize.BIG) AlertStyle.BANNER else AlertStyle.WIDE,
            durationMs = 4000,
            group = group,
            reply = if (reply && rule.reply) ({ }) else null,
            anim = rule.anim,
            accent = color,
            durationFactor = rule.duration?.factor,
            effect = c.prefs.appEffect(pkg),
        ))
    }

    /** A realistic example of any notification type, for the type's Test button. */
    fun kind(c: IslandController, k: LiveKind) {
        val now = System.currentTimeMillis()
        when (k) {
            LiveKind.DELIVERY -> run(c, Preview.DELIVERY)
            LiveKind.RIDE -> run(c, Preview.RIDE)
            LiveKind.FLIGHT -> run(c, Preview.FLIGHT)
            LiveKind.SPORTS -> run(c, Preview.SPORTS)
            LiveKind.WORKOUT -> run(c, Preview.WORKOUT)
            LiveKind.RECORDING -> run(c, Preview.RECORDING)
            LiveKind.ALARM -> run(c, Preview.ALARM)
            LiveKind.EV -> run(c, Preview.EV)
            LiveKind.PRINT -> run(c, Preview.PRINT)
            LiveKind.DOORBELL -> run(c, Preview.DOORBELL)
            LiveKind.TRANSIT -> live(c, k, "S1 to Airport", "Next stop: Central Station · Platform 3", "4 min")
            LiveKind.PARK -> live(c, k, "Blue Fire Coaster", "Wait time", "35 min")
            LiveKind.MEETING -> live(c, k, "Team stand-up", "Zoom · 6 people", null, chrono = now - 12 * 60_000)
            LiveKind.BUILD -> live(c, k, "Build #482 · main", "Running tests", "64%", fraction = 0.64f)
            LiveKind.RENDER -> live(c, k, "Exporting video", "Holiday.mp4 · 1080p", "38%", fraction = 0.38f)
            LiveKind.SHARE -> live(c, k, "Quick Share", "Sending 3 photos to Alex", null, fraction = 0.55f)
            LiveKind.HOME -> c.alert(AlertData(c.ctx.icon(R.drawable.ic_home), k.color, "Living room",
                "Window opened", AlertStyle.BANNER, 4000, group = "preview_home",
                anim = c.prefs.kindAnim(k), effect = c.prefs.kindEffect(k), accent = c.prefs.kindColor(k)))
            LiveKind.UPDATE -> live(c, k, "Order #2231", "Being prepared", "Step 2 of 4", fraction = 0.5f)
        }
    }

    private fun live(c: IslandController, kind: LiveKind, title: String, text: String, metric: String?,
                     fraction: Float? = null, chrono: Long? = null, actions: List<IslandActivity.Action> = emptyList(), ms: Long = 12_000) {
        val key = "smart:preview_${kind.name}"
        c.setOngoing(IslandActivity.Live(kind, title, text, null, fraction, chrono, false, metric, actions, null, c.ctx.packageName, key))
        c.selectedKey = key
        c.peek(key, 3500, null, if (kind == LiveKind.ALARM) AlertLevel.HIGH else AlertLevel.PEEK,
            big = c.prefs.kindSize(kind) == IslandSize.BIG)
        c.render()
        removeLater(c, key, ms)
    }

    private const val PREVIEW_SELFIE = "preview_selfie"

    /** Ends the sample after [ms], or keeps it in front until the settings page that holds it closes. */
    private fun removeLater(c: IslandController, key: String, ms: Long) {
        samples.remove(key)?.let(c.handler::removeCallbacks)
        val timer = Runnable { samples.remove(key); c.removeOngoing(key) }
        samples[key] = timer
        if (!c.holdSamples) c.handler.postDelayed(timer, ms)
        else if (key != KEY_PRIVACY) { c.selectedKey = key; c.render() }
    }

    /** A round contact picture with an initial, like messaging apps use. */
    private fun avatar(letter: Char, color: Int): Bitmap {
        val b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        cv.drawCircle(48f, 48f, 48f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = Palette.WHITE
            textSize = 46f
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 600, false)
        }
        cv.drawText(letter.toString(), 48f, 48f - (p.ascent() + p.descent()) / 2, p)
        return b
    }

    private fun art(): Bitmap {
        val b = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
        val p = Paint().apply {
            shader = LinearGradient(0f, 0f, 160f, 160f, 0xFFFF2D55.toInt(), 0xFF5E5CE6.toInt(), Shader.TileMode.CLAMP)
        }
        Canvas(b).drawRect(0f, 0f, 160f, 160f, p)
        return b
    }
}
