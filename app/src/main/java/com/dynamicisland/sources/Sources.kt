package com.dynamicisland.sources

import android.app.Notification
import android.media.AudioRecordingConfiguration
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.app.KeyguardManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.PowerManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.dynamicisland.AlertData
import com.dynamicisland.AlertLevel
import com.dynamicisland.IconMode
import com.dynamicisland.IslandSize
import com.dynamicisland.AlertStyle
import com.dynamicisland.Feature
import com.dynamicisland.IslandActivity
import com.dynamicisland.IslandBus
import com.dynamicisland.IslandController
import com.dynamicisland.KEY_CHARGING
import com.dynamicisland.KEY_HOTSPOT
import com.dynamicisland.KEY_MUSIC
import com.dynamicisland.KEY_PRIVACY
import com.dynamicisland.KEY_SELFIE
import com.dynamicisland.KEY_TORCH
import com.dynamicisland.NotificationListener
import com.dynamicisland.R
import com.dynamicisland.replyFor
import com.dynamicisland.ui.Palette
import com.dynamicisland.ui.accentFrom
import com.dynamicisland.ui.appIcon
import com.dynamicisland.ui.appLabel
import com.dynamicisland.ui.icon
import com.dynamicisland.ui.registerReceiverCompat
import com.dynamicisland.ui.sendSafely
import com.dynamicisland.ui.VolumeCard

/** Something that feeds the island. [start] returns false if it can't run yet (e.g. missing access). */
abstract class Source {
    var running = false
        private set

    fun ensure(on: Boolean) {
        if (on && !running) running = start()
        else if (!on && running) { stop(); running = false }
    }

    protected abstract fun start(): Boolean
    protected abstract fun stop()
}

/** Base for sources that are a single broadcast receiver. */
abstract class ReceiverSource(protected val c: IslandController, private vararg val actions: String) : Source() {
    protected val ctx: Context get() = c.ctx
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = handle(intent, isInitialStickyBroadcast)
    }

    protected abstract fun handle(intent: Intent, initial: Boolean)

    override fun start(): Boolean {
        ctx.registerReceiverCompat(receiver, IntentFilter().apply { actions.forEach(::addAction) })
        return true
    }

    override fun stop() {
        runCatching { ctx.unregisterReceiver(receiver) }
        onStopped()
    }

    protected open fun onStopped() {}
}

// ---- Charging & battery ---------------------------------------------------------------------

class BatterySource(c: IslandController) : ReceiverSource(c, Intent.ACTION_BATTERY_CHANGED) {
    private val bm = c.ctx.getSystemService(BatteryManager::class.java)
    private var plugged: Boolean? = null
    private var lastLevel = -1
    private var fullAlerted = false
    private var since: Long? = null
    private var startLevel = 0

    override fun handle(intent: Intent, initial: Boolean) {
        val raw = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (raw < 0 || scale <= 0) return
        val level = raw * 100 / scale
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val isPlugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val full = status == BatteryManager.BATTERY_STATUS_FULL || level >= 100
        val prev = plugged
        plugged = isPlugged
        if (isPlugged && prev == false) { since = SystemClock.elapsedRealtime(); startLevel = level }
        if (!isPlugged) since = null
        val showCharging = c.prefs.enabled(Feature.CHARGING)
        val alerts = c.prefs.enabled(Feature.BATTERY_ALERTS)

        if (isPlugged) {
            if (showCharging) {
                val remaining = runCatching { bm.computeChargeTimeRemaining() }.getOrDefault(-1L)
                c.setOngoing(IslandActivity.Charging(level, full, remaining, since, startLevel))
                if (prev == false) c.peek(KEY_CHARGING, 3500, Feature.CHARGING)
            }
            // Plugging in an already-full phone: the charging peek says it all, no extra alert.
            if (prev != true) fullAlerted = full
            if (full && !fullAlerted && alerts) {
                fullAlerted = true
                c.alert(AlertData(ctx.icon(R.drawable.ic_battery_full), Palette.GREEN, "Fully charged",
                    "You can unplug your phone", AlertStyle.BANNER, 3500, group = "battery"), Feature.BATTERY_ALERTS)
            }
        } else {
            c.removeOngoing(KEY_CHARGING)
            fullAlerted = false
            val crossed = LOW_LEVELS.firstOrNull { lastLevel > it && level <= it }
            if (alerts && prev != null && crossed != null) {
                c.alert(AlertData(ctx.icon(R.drawable.ic_battery_alert), if (level <= 10) Palette.RED else Palette.YELLOW,
                    "Low battery", "$level% remaining", AlertStyle.BANNER, 4000, group = "battery"), Feature.BATTERY_ALERTS)
            }
        }
        lastLevel = level
    }

    override fun onStopped() {
        plugged = null
        since = null
        c.removeOngoing(KEY_CHARGING)
    }

    companion object {
        private val LOW_LEVELS = listOf(5, 10, 20)
    }
}

// ---- Hotspot --------------------------------------------------------------------------------

class HotspotSource(c: IslandController) : ReceiverSource(c, ACTION_AP_STATE) {
    override fun start(): Boolean {
        super.start()
        if (apEnabledNow()) c.setOngoing(IslandActivity.Hotspot())
        return true
    }

    override fun handle(intent: Intent, initial: Boolean) {
        when (intent.getIntExtra(EXTRA_STATE, -1)) {
            AP_ENABLED -> {
                val wasOn = c.has(KEY_HOTSPOT)
                c.setOngoing(IslandActivity.Hotspot())
                if (!wasOn && !initial) c.peek(KEY_HOTSPOT, 2500, Feature.HOTSPOT)
            }
            AP_DISABLED, AP_FAILED -> c.removeOngoing(KEY_HOTSPOT)
        }
    }

    override fun onStopped() = c.removeOngoing(KEY_HOTSPOT)

    /** Hidden API, but still reachable on most devices; the broadcast covers us if not. */
    private fun apEnabledNow(): Boolean = runCatching {
        val wifi = ctx.applicationContext.getSystemService(WifiManager::class.java)
        wifi.javaClass.getMethod("isWifiApEnabled").invoke(wifi) as Boolean
    }.getOrDefault(false)

    companion object {
        const val ACTION_AP_STATE = "android.net.wifi.WIFI_AP_STATE_CHANGED"
        const val EXTRA_STATE = "wifi_state"
        const val AP_DISABLED = 11
        const val AP_ENABLED = 13
        const val AP_FAILED = 14
    }
}

// ---- Flashlight -----------------------------------------------------------------------------

class TorchSource(private val c: IslandController) : Source() {
    private val cm = c.ctx.getSystemService(CameraManager::class.java)
    private val on = linkedSetOf<String>()
    private val callback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (enabled) on.add(cameraId) else on.remove(cameraId)
            publish()
        }

        override fun onTorchModeUnavailable(cameraId: String) {
            on.remove(cameraId)
            publish()
        }
    }

    private fun publish() {
        if (on.isEmpty()) { c.removeOngoing(KEY_TORCH); return }
        val wasOn = c.has(KEY_TORCH)
        c.setOngoing(IslandActivity.Flashlight(on.first()))
        if (!wasOn) c.peek(KEY_TORCH, 2500, Feature.FLASHLIGHT)
    }

    override fun start(): Boolean {
        cm.registerTorchCallback(callback, c.handler)
        return true
    }

    override fun stop() {
        cm.unregisterTorchCallback(callback)
        on.clear()
        c.removeOngoing(KEY_TORCH)
    }

    fun turnOff(cameraId: String?) {
        val id = cameraId ?: on.firstOrNull() ?: return
        runCatching { cm.setTorchMode(id, false) }
    }
}

// ---- Ringer, airplane, audio devices (one-off alerts) ---------------------------------------

class RingerSource(c: IslandController) : ReceiverSource(c, AudioManager.RINGER_MODE_CHANGED_ACTION) {
    private var last = -1

    override fun handle(intent: Intent, initial: Boolean) {
        val mode = intent.getIntExtra(AudioManager.EXTRA_RINGER_MODE, -1)
        if (initial || last == -1) { last = mode; return }
        if (mode == last) return
        last = mode
        val (icon, tint, label) = when (mode) {
            AudioManager.RINGER_MODE_SILENT -> Triple(R.drawable.ic_bell_off, Palette.RED, "Silent")
            AudioManager.RINGER_MODE_VIBRATE -> Triple(R.drawable.ic_vibrate, Palette.ORANGE, "Vibrate")
            else -> Triple(R.drawable.ic_bell, Palette.WHITE, "Ring")
        }
        c.alert(AlertData(ctx.icon(icon), tint, label, style = AlertStyle.WIDE, durationMs = 2200, group = "ringer",
            level = AlertLevel.LOW), Feature.RINGER)
    }

    override fun start(): Boolean {
        last = ctx.getSystemService(AudioManager::class.java).ringerMode
        return super.start()
    }
}

class AirplaneSource(c: IslandController) : ReceiverSource(c, Intent.ACTION_AIRPLANE_MODE_CHANGED) {
    override fun handle(intent: Intent, initial: Boolean) {
        if (initial) return
        val on = intent.getBooleanExtra("state", false)
        c.alert(AlertData(ctx.icon(R.drawable.ic_airplane), if (on) Palette.ORANGE else Palette.SECONDARY,
            if (on) "On" else "Off", style = AlertStyle.WIDE, durationMs = 2200, group = "airplane",
            level = AlertLevel.LOW), Feature.AIRPLANE)
    }
}

class AudioDeviceSource(private val c: IslandController) : Source() {
    private val am = c.ctx.getSystemService(AudioManager::class.java)
    private var readyAt = 0L
    private val recent = HashMap<String, Long>()

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            // The callback first reports every device already connected; skip that burst.
            val now = SystemClock.elapsedRealtime()
            if (now < readyAt) return
            for (d in addedDevices) {
                if (!d.isSink || d.type !in TYPES) continue
                val name = d.productName?.toString()?.takeIf { it.isNotBlank() && it != Build.MODEL } ?: defaultName(d.type)
                if ((recent[name] ?: 0L) > now - 4000) continue
                recent[name] = now
                val speaker = d.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
                c.alert(AlertData(c.ctx.icon(if (speaker) R.drawable.ic_volume else R.drawable.ic_headphones), Palette.BLUE,
                    name, "Connected", AlertStyle.BANNER, 3000, group = "audio"), Feature.AUDIO_DEVICES)
            }
        }
    }

    private fun defaultName(type: Int) = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth headphones"
        AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Bluetooth speaker"
        AudioDeviceInfo.TYPE_HEARING_AID -> "Hearing aid"
        else -> "Headphones"
    }

    override fun start(): Boolean {
        readyAt = SystemClock.elapsedRealtime() + 1500
        am.registerAudioDeviceCallback(callback, c.handler)
        return true
    }

    override fun stop() = am.unregisterAudioDeviceCallback(callback)

    companion object {
        private val TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_HEARING_AID,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
        )
    }
}

// ---- Music ----------------------------------------------------------------------------------

/** Follows active media sessions. Requires notification access (that's how Android gates it). */
class MediaSource(private val c: IslandController) : Source() {
    private val ctx = c.ctx
    private val msm = ctx.getSystemService(MediaSessionManager::class.java)
    private val component = ComponentName(ctx, NotificationListener::class.java)
    private val tracked = mutableListOf<Pair<MediaController, MediaController.Callback>>()
    private var currentToken: MediaSession.Token? = null
    private var pausedSince = 0L
    private var artCache: Bitmap? = null
    private var accentCache = Palette.WHITE
    private val expire = Runnable { update() }
    private var lastTitle: String? = null

    /** Re-evaluates sessions after settings changed (e.g. music hidden for an app). */
    fun refresh() {
        if (running) update()
    }
    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list -> track(list.orEmpty()) }

    override fun start(): Boolean = try {
        msm.addOnActiveSessionsChangedListener(sessionsListener, component, c.handler)
        track(msm.getActiveSessions(component))
        true
    } catch (e: SecurityException) {
        false
    }

    override fun stop() {
        runCatching { msm.removeOnActiveSessionsChangedListener(sessionsListener) }
        untrack()
        c.handler.removeCallbacks(expire)
        c.removeOngoing(KEY_MUSIC)
    }

    private fun untrack() {
        tracked.forEach { (mc, cb) -> runCatching { mc.unregisterCallback(cb) } }
        tracked.clear()
    }

    private fun track(list: List<MediaController>) {
        untrack()
        for (mc in list) {
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) = update()
                override fun onMetadataChanged(metadata: MediaMetadata?) = update()
                override fun onSessionDestroyed() = update()
            }
            mc.registerCallback(cb, c.handler)
            tracked += mc to cb
        }
        update()
    }

    private fun PlaybackState?.isPlaying() = when (this?.state) {
        PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING,
        PlaybackState.STATE_FAST_FORWARDING, PlaybackState.STATE_REWINDING, PlaybackState.STATE_SKIPPING_TO_NEXT,
        PlaybackState.STATE_SKIPPING_TO_PREVIOUS, PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM -> true
        else -> false
    }

    private fun update() {
        val ctrls = tracked.map { it.first }.filter { c.prefs.appRule(it.packageName).music }
        val now = SystemClock.elapsedRealtime()
        // With two players at once, stay with the one already shown.
        val candidates = ctrls.filter { it.playbackState.isPlaying() && it.metadata != null }
        val playing = candidates.firstOrNull { it.sessionToken == currentToken } ?: candidates.firstOrNull()
        val chosen: MediaController? = if (playing != null) {
            currentToken = playing.sessionToken
            pausedSince = 0L
            c.handler.removeCallbacks(expire)
            playing
        } else {
            // Keep a paused track around for a little while, like iOS does.
            val prev = ctrls.firstOrNull { it.sessionToken == currentToken }
            if (prev != null && prev.metadata != null && prev.playbackState?.state == PlaybackState.STATE_PAUSED) {
                if (pausedSince == 0L) pausedSince = now
                val left = PAUSE_GRACE_MS - (now - pausedSince)
                c.handler.removeCallbacks(expire)
                if (left > 0) { c.handler.postDelayed(expire, left + 50); prev } else null
            } else null
        }
        if (chosen == null) { c.removeSoon(KEY_MUSIC); return }
        val music = toMusic(chosen, now)
        val isNew = c.setOngoing(music)
        // "Big" music: pop open briefly when a new song starts.
        if (music.playing && music.title != lastTitle && !isNew) c.peek(KEY_MUSIC, 3000, Feature.MUSIC)
        lastTitle = music.title
    }

    private fun toMusic(mc: MediaController, now: Long): IslandActivity.Music {
        val md = mc.metadata
        val art = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        if (art !== artCache) { artCache = art; accentCache = accentFrom(art) }
        val st = mc.playbackState
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: ctx.appLabel(mc.packageName) ?: "Playing"
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: ""
        return IslandActivity.Music(
            title = title,
            artist = artist,
            art = art,
            appIcon = ctx.appIcon(mc.packageName),
            playing = st.isPlaying(),
            position = st?.position ?: 0L,
            positionUpdated = st?.lastPositionUpdateTime?.takeIf { it > 0 } ?: now,
            speed = st?.playbackSpeed?.takeIf { it > 0f } ?: 1f,
            duration = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
            accent = accentCache,
            controller = mc,
            packageName = mc.packageName,
        )
    }

    companion object {
        private const val PAUSE_GRACE_MS = 30_000L
    }
}

// ---- Calls and app notifications ------------------------------------------------------------

/** Reads notifications (via [NotificationListener]) to show calls and, optionally, app notifications. */
class NotificationSource(private val c: IslandController) : Source() {
    private val ctx = c.ctx
    private val callKeys = mutableSetOf<String>()
    private val incomingKeys = mutableSetOf<String>()
    private val liveKeys = mutableSetOf<String>()
    private val lastAlert = HashMap<String, Long>()

    override fun start(): Boolean {
        IslandBus.listener ?: return false
        scan()
        return true
    }

    /** Re-reads current notifications, e.g. after a feature was switched on. */
    fun rescan() {
        if (running) scan()
    }

    private fun scan() {
        runCatching { IslandBus.listener?.activeNotifications }.getOrNull()?.forEach {
            c.messages.onPosted(it)
            if (!handleCall(it) && !handleNavigation(it) && !handleSmart(it)) handleLive(it)
        }
    }

    override fun stop() {
        (callKeys + liveKeys).forEach(c::removeOngoing)
        c.smart.clear()
        c.navigation.clear()
        c.messages.clear()
        callKeys.clear()
        liveKeys.clear()
        incomingKeys.clear()
    }

    fun onPosted(sbn: StatusBarNotification) {
        if (!running) return
        c.messages.onPosted(sbn) // independent of how the notification itself is shown
        if (handleCall(sbn)) return
        if (handleNavigation(sbn)) return
        if (handleSmart(sbn)) return
        if (handleLive(sbn)) return
        maybeAlert(sbn)
    }

    fun onRemoved(sbn: StatusBarNotification) {
        if (!running) return
        val key = callKey(sbn)
        if (callKeys.remove(key)) {
            incomingKeys.remove(key)
            c.removeOngoing(key)
        }
        dropLive(sbn, now = false)
        c.smart.onRemoved(sbn)
        c.navigation.onRemoved(sbn)
        c.messages.onRemoved(sbn)
    }

    private fun liveKey(sbn: StatusBarNotification) = "live:" + sbn.key

    private fun dropLive(sbn: StatusBarNotification, now: Boolean = true) {
        val live = liveKey(sbn)
        if (!liveKeys.remove(live)) return
        if (now) c.removeOngoing(live) else c.removeSoon(live)
    }

    // An update can change what a notification counts as; without dropping the old form it would show twice.

    private fun handleNavigation(sbn: StatusBarNotification): Boolean {
        if (!c.navigation.onPosted(sbn)) return false
        dropLive(sbn)
        c.smart.drop(sbn)
        return true
    }

    private fun handleSmart(sbn: StatusBarNotification): Boolean {
        if (!c.smart.onPosted(sbn)) return false
        dropLive(sbn)
        return true
    }

    /**
     * Downloads / progress bars and running timers & stopwatches.
     * Returns true when the notification became (or stays) a live activity.
     */
    private fun handleLive(sbn: StatusBarNotification): Boolean {
        val key = liveKey(sbn)
        if (!c.prefs.enabled(Feature.LIVE)) return false
        val n = sbn.notification
        val ex = n.extras
        if (sbn.packageName == ctx.packageName || ex.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
            n.category == Notification.CATEGORY_TRANSPORT || n.category == Notification.CATEGORY_CALL) return false

        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() }
            ?: ctx.appLabel(sbn.packageName) ?: ""
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val max = ex.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val progress = ex.getInt(Notification.EXTRA_PROGRESS, 0)
        val indeterminate = ex.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)

        val activity: IslandActivity? = when {
            max > 0 && progress < max && !indeterminate -> IslandActivity.Progress(
                title, text, ctx.appIcon(sbn.packageName), progress.toFloat() / max, n.contentIntent, key)
            // Downloads often turn indeterminate for a moment ("finishing …").
            indeterminate && (n.category == Notification.CATEGORY_PROGRESS || key in liveKeys) -> IslandActivity.Progress(
                title, text, ctx.appIcon(sbn.packageName), null, n.contentIntent, key)
            sbn.isOngoing && ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) && n.`when` > 0 -> IslandActivity.Timer(
                title, ctx.appIcon(sbn.packageName), n.`when`, ex.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN),
                n.contentIntent,
                n.actions.orEmpty().take(2).map { IslandActivity.Action(it.title?.toString().orEmpty(), it.actionIntent) },
                key)
            else -> null
        }
        if (activity == null) {
            // Finished downloads, stopped timers.
            dropLive(sbn, now = false)
            return false
        }
        liveKeys.add(key)
        c.setOngoing(activity)
        return true
    }

    private fun callKey(sbn: StatusBarNotification) = "call:" + sbn.key

    /** Returns true if this was a call notification (handled or deliberately ignored). */
    private fun handleCall(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification
        val ongoing = n.flags and Notification.FLAG_ONGOING_EVENT != 0
        if (n.category != Notification.CATEGORY_CALL || !(ongoing || n.fullScreenIntent != null)) return false
        if (!c.prefs.enabled(Feature.CALLS)) return true

        val key = callKey(sbn)
        val ex = n.extras
        val callType = ex.getInt("android.callType", 0) // 1 incoming, 2 ongoing, 3 screening (Android 12+ CallStyle)
        val incoming = callType == 1 || (callType == 0 && n.fullScreenIntent != null)
        val showTimer = ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) && n.`when` > 0
        val icon = runCatching { n.getLargeIcon()?.loadDrawable(ctx) }.getOrNull()
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: ctx.appLabel(sbn.packageName) ?: "Call"
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val actions = n.actions.orEmpty().take(3).map { IslandActivity.Action(it.title?.toString().orEmpty(), it.actionIntent) }

        val wasIncoming = key in incomingKeys
        callKeys += key
        dropLive(sbn)
        c.smart.drop(sbn)
        if (incoming) incomingKeys += key else incomingKeys -= key
        c.setOngoing(IslandActivity.Call(title, text, icon, if (showTimer) n.`when` else null, incoming, actions, n.contentIntent, key))
        if (incoming && !wasIncoming) c.peek(key, 30_000, Feature.CALLS, AlertLevel.HIGH)
        if (!incoming && wasIncoming) c.endPeek(key)
        return true
    }

    private fun maybeAlert(sbn: StatusBarNotification) {
        if (!c.prefs.appNotificationsOn(sbn.packageName)) return
        val rule = c.prefs.appRule(sbn.packageName)
        val n = sbn.notification
        if (sbn.packageName == ctx.packageName || sbn.isOngoing || !sbn.isClearable) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.category in SKIP_CATEGORIES) return
        if (n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return
        if (!isLoud(sbn)) return

        val now = SystemClock.elapsedRealtime()
        val last = lastAlert[sbn.key]
        if (last != null && (n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0 || now - last < 4000)) return
        if (lastAlert.size > 300) lastAlert.clear()
        lastAlert[sbn.key] = now

        val ex = n.extras
        val title = (ex.getCharSequence(Notification.EXTRA_TITLE) ?: ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE))
            ?.toString()?.takeIf { it.isNotBlank() } ?: ctx.appLabel(sbn.packageName) ?: return
        val text = (ex.getCharSequence(Notification.EXTRA_TEXT) ?: ex.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString()
        val large = runCatching { n.getLargeIcon()?.loadDrawable(ctx) }.getOrNull()
        val color = rule.color.takeIf { it != 0 }
        val icon = when (rule.icon) {
            IconMode.PICTURE -> large ?: ctx.appIcon(sbn.packageName)
            IconMode.APP -> ctx.appIcon(sbn.packageName)
            IconMode.SYMBOL -> ctx.icon(R.drawable.ic_bell)
            IconMode.NONE -> null
        }
        val autoCancel = n.flags and Notification.FLAG_AUTO_CANCEL != 0
        // Answering here also takes the chat off the unreplied list.
        val reply: ((String) -> Unit)? = (if (rule.reply) replyFor(ctx, n) else null)?.let { send ->
            { text: String -> send(text); c.messages.remove(sbn.key) }
        }
        c.alert(AlertData(icon, if (rule.icon == IconMode.SYMBOL) (color ?: Palette.BLUE) else null, title, text,
            if (rule.size == IslandSize.BIG) AlertStyle.BANNER else AlertStyle.WIDE,
            if (reply != null) 6000 else 4000,
            group = "notif:" + sbn.key,
            anim = rule.anim,
            accent = color,
            durationFactor = rule.duration?.factor,
            effect = c.prefs.appEffect(sbn.packageName),
            onClick = {
                n.contentIntent?.sendSafely()
                if (autoCancel) runCatching { IslandBus.listener?.cancelNotification(sbn.key) }
            },
            reply = reply))
    }

    /** Skips silent / low-importance notifications and those blocked by Do Not Disturb. */
    private fun isLoud(sbn: StatusBarNotification): Boolean {
        val listener = IslandBus.listener ?: return true
        val ranking = NotificationListenerService.Ranking()
        val map = runCatching { listener.currentRanking }.getOrNull() ?: return true
        if (!map.getRanking(sbn.key, ranking)) return true
        return ranking.importance >= android.app.NotificationManager.IMPORTANCE_DEFAULT && ranking.matchesInterruptionFilter()
    }

    companion object {
        private val SKIP_CATEGORIES = setOf(
            Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_SERVICE, Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_SYSTEM, Notification.CATEGORY_STATUS, Notification.CATEGORY_CALL,
        )
    }
}

// ---- Volume HUD -----------------------------------------------------------------------------

/** Shows a volume bar in the island when the volume keys are pressed. */
class VolumeSource(c: IslandController) : ReceiverSource(c, ACTION_VOLUME) {
    private val am = c.ctx.getSystemService(AudioManager::class.java)
    private val card by lazy { VolumeCard(c.ctx) }

    override fun handle(intent: Intent, initial: Boolean) {
        if (initial || c.panelOpen) return
        val stream = intent.getIntExtra(EXTRA_STREAM, -1)
        if (stream != AudioManager.STREAM_MUSIC && stream != AudioManager.STREAM_RING) return
        val value = intent.getIntExtra(EXTRA_VALUE, -1)
        val prev = intent.getIntExtra(EXTRA_PREV, -1)
        if (value < 0 || value == prev) return
        val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
        card.setLevel(value.toFloat() / max)
        c.showCard(card, 1600)
    }

    companion object {
        // Not in the public SDK, but delivered to every app on the Android versions we support.
        const val ACTION_VOLUME = "android.media.VOLUME_CHANGED_ACTION"
        const val EXTRA_STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        const val EXTRA_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
        const val EXTRA_PREV = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE"
    }
}

// ---- Camera & microphone in use -------------------------------------------------------------

/** Camera / mic dot, and the front camera buddy (the back camera only gets the dot). */
class PrivacySource(private val c: IslandController) : Source() {
    private val cm = c.ctx.getSystemService(CameraManager::class.java)
    private val am = c.ctx.getSystemService(AudioManager::class.java)
    private val km = c.ctx.getSystemService(KeyguardManager::class.java)
    private val pm = c.ctx.getSystemService(PowerManager::class.java)
    private val camerasInUse = mutableSetOf<String>()
    private var micInUse = false
    private val facing = HashMap<String, Int?>()
    private var frontOn = false
    /** The buddy was hidden (tap or time limit) for the current front camera session. */
    private var buddyHidden = false
    private val timeUp = Runnable { hideBuddy() }

    private fun isFront(id: String) = facing.getOrPut(id) {
        runCatching { cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) }.getOrNull()
    } == CameraCharacteristics.LENS_FACING_FRONT

    fun hideBuddy() {
        buddyHidden = true
        publish()
    }

    private val cameraCallback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(cameraId: String) { camerasInUse.remove(cameraId); publish() }
        override fun onCameraUnavailable(cameraId: String) { camerasInUse.add(cameraId); publish() }
    }

    private val micCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
            micInUse = !configs.isNullOrEmpty()
            publish()
        }
    }

    fun publish() {
        if (!running) return
        val prefs = c.prefs
        val cam = camerasInUse.isNotEmpty()
        if (prefs.enabled(Feature.PRIVACY) && (cam || micInUse)) c.setOngoing(IslandActivity.Privacy(cam, micInUse))
        else c.removeOngoing(KEY_PRIVACY)

        val front = camerasInUse.any(::isFront)
        if (front != frontOn) {
            frontOn = front
            buddyHidden = false
            c.handler.removeCallbacks(timeUp)
            val ms = prefs.buddyTime.ms
            if (front && ms > 0) c.handler.postDelayed(timeUp, ms)
        }
        // Face unlock opens the front camera on the lock screen; that is not a selfie.
        val show = front && !buddyHidden && prefs.enabled(Feature.SELFIE) && pm.isInteractive && !km.isKeyguardLocked
        if (!show) c.removeOngoing(KEY_SELFIE)
        else if (!c.has(KEY_SELFIE)) {
            c.setOngoing(IslandActivity.Selfie())
            c.peek(KEY_SELFIE, 2500, Feature.SELFIE)
        }
    }

    override fun start(): Boolean {
        cm.registerAvailabilityCallback(cameraCallback, c.handler)
        am.registerAudioRecordingCallback(micCallback, c.handler)
        micInUse = am.activeRecordingConfigurations.isNotEmpty()
        // Not yet marked running while start() runs; the controller publishes right after.
        return true
    }

    override fun stop() {
        cm.unregisterAvailabilityCallback(cameraCallback)
        am.unregisterAudioRecordingCallback(micCallback)
        c.handler.removeCallbacks(timeUp)
        camerasInUse.clear()
        micInUse = false
        frontOn = false
        buddyHidden = false
        c.removeOngoing(KEY_PRIVACY)
        c.removeOngoing(KEY_SELFIE)
    }
}
