package com.dynamicisland

import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.media.session.MediaController
import android.os.SystemClock

const val KEY_MUSIC = "music"
const val KEY_CHARGING = "charging"
const val KEY_HOTSPOT = "hotspot"
const val KEY_TORCH = "torch"

/** Something that stays in the island while it lasts. Higher priority wins the island. */
sealed class IslandActivity {
    abstract val key: String
    abstract val priority: Int

    data class Music(
        val title: String,
        val artist: String,
        val art: Bitmap?,
        val appIcon: Drawable?,
        val playing: Boolean,
        val position: Long,
        val positionUpdated: Long,
        val speed: Float,
        val duration: Long,
        val accent: Int,
        val controller: MediaController?,
        val packageName: String?,
        override val key: String = KEY_MUSIC,
    ) : IslandActivity() {
        override val priority get() = 80

        fun currentPosition(now: Long = SystemClock.elapsedRealtime()): Long {
            val base = position.coerceAtLeast(0)
            if (!playing) return base
            val p = base + ((now - positionUpdated) * speed).toLong()
            return if (duration > 0) p.coerceIn(0, duration) else p.coerceAtLeast(0)
        }
    }

    data class Call(
        val title: String,
        val text: String,
        val icon: Drawable?,
        /** Wall-clock start of the call when the dialer shows a timer. */
        val startedAt: Long?,
        val incoming: Boolean,
        val actions: List<Action>,
        val contentIntent: PendingIntent?,
        override val key: String,
    ) : IslandActivity() {
        override val priority get() = 100
    }

    data class Charging(
        val level: Int,
        val full: Boolean,
        val timeToFullMs: Long,
        /** elapsedRealtime and level when the charger was plugged in; null if that was before the island started. */
        val since: Long? = null,
        val startLevel: Int = level,
        override val key: String = KEY_CHARGING,
    ) : IslandActivity() {
        override val priority get() = 40
    }

    data class Hotspot(override val key: String = KEY_HOTSPOT) : IslandActivity() {
        override val priority get() = 50
    }

    data class Flashlight(val cameraId: String?, override val key: String = KEY_TORCH) : IslandActivity() {
        override val priority get() = 60
    }

    /** A notification with a progress bar: downloads, uploads, installs, backups... */
    data class Progress(
        val title: String,
        val text: String,
        val appIcon: Drawable?,
        /** 0..1, or null when indeterminate. */
        val fraction: Float?,
        val contentIntent: PendingIntent?,
        override val key: String,
    ) : IslandActivity() {
        override val priority get() = 45
    }

    /** A running timer or stopwatch from a notification's chronometer. */
    data class Timer(
        val title: String,
        val appIcon: Drawable?,
        /** Wall-clock base: start time for stopwatches, end time for countdowns. */
        val base: Long,
        val countDown: Boolean,
        val contentIntent: PendingIntent?,
        val actions: List<Action>,
        override val key: String,
    ) : IslandActivity() {
        override val priority get() = 55
    }

    /** Turn-by-turn navigation (Google Maps, Waze, ...). */
    data class Navigation(
        val instruction: String,
        /** Distance to the next turn, if the app says it. */
        val distance: String?,
        val detail: String,
        /** Short value for the small island: distance, else arrival time. */
        val value: String?,
        /** The manoeuvre arrow. */
        val icon: Drawable?,
        /** [icon] is a plain white symbol (not a coloured picture), so it may be recoloured. */
        val glyph: Boolean,
        /** How much of the route is done, 0..1. */
        val fraction: Float?,
        val actions: List<Action>,
        val contentIntent: PendingIntent?,
        override val key: String,
    ) : IslandActivity() {
        override val priority get() = 75
    }

    /** Camera / microphone currently in use by some app. */
    data class Privacy(val camera: Boolean, val mic: Boolean, override val key: String = KEY_PRIVACY) : IslandActivity() {
        override val priority get() = 30
    }

    /** The front camera is on: a buddy beside the lens. Above music so it gets the island. */
    data class Selfie(override val key: String = KEY_SELFIE) : IslandActivity() {
        override val priority get() = 90
    }

    /**
     * A recognised live notification: delivery / ride ETA, flight, transit, sports score, workout,
     * recording, meeting, build / render / 3D print / EV charging progress, alarm, Android 16 Live Update …
     */
    data class Live(
        val kind: LiveKind,
        val title: String,
        val text: String,
        val appIcon: Drawable?,
        /** 0..1, or null when there is no progress bar. */
        val fraction: Float?,
        /** Wall-clock base for a running timer (start, or end when [countDown]). */
        val chronoBase: Long?,
        val countDown: Boolean,
        /** Short value for the small island: "12 min", "2–1", "142 bpm", "Gate B12" … */
        val metric: String?,
        val actions: List<Action>,
        val contentIntent: PendingIntent?,
        val packageName: String,
        override val key: String,
    ) : IslandActivity() {
        override val priority get() = kind.priority
    }

    /** One of the apps on the brainrot timer is in front. */
    data class Brainrot(
        val packageName: String,
        val label: String,
        val icon: Drawable?,
        /** elapsedRealtime at which this visit would have started without pauses. */
        val base: Long,
        val todayMs: Long,
        val opens: Int,
        /** Today's time in all timer apps together. */
        val allMs: Long,
        override val key: String = KEY_BRAINROT,
    ) : IslandActivity() {
        /** Above music, so the running time stays visible while a video plays. */
        override val priority get() = 85
    }

    /** Items the user dropped on the island. */
    data class Shelf(val count: Int, val latest: String, override val key: String = KEY_SHELF) : IslandActivity() {
        override val priority get() = 20
    }

    /** Conversations waiting for an answer, newest first. */
    data class Messages(val chats: List<Chat>, override val key: String = KEY_MESSAGES) : IslandActivity() {
        override val priority get() = 52
    }

    data class Action(val title: String, val intent: PendingIntent?)
}

/** One unanswered conversation (one messaging notification). [id] is the notification key. */
data class Chat(
    val id: String,
    val packageName: String,
    val title: String,
    val text: String,
    val icon: Drawable?,
    val open: (() -> Unit)?,
    val reply: ((String) -> Unit)?,
)

const val KEY_SHELF = "shelf"

const val KEY_MESSAGES = "messages"

const val KEY_PRIVACY = "privacy"

const val KEY_SELFIE = "selfie"

enum class AlertStyle {
    /** The pill just grows sideways: icon left of the camera, a short label on the right. */
    WIDE,
    /** The pill drops down into a small card with icon, title and subtitle. */
    BANNER,
}

/** A short, self-dismissing message. Alerts with the same [group] replace each other. */
data class AlertData(
    val icon: Drawable?,
    /** Tint for monochrome icons; null shows the drawable as-is (app icons, avatars). */
    val tint: Int?,
    val title: String,
    val subtitle: String? = null,
    val style: AlertStyle = AlertStyle.BANNER,
    val durationMs: Long = 3000,
    val group: String? = null,
    val onClick: (() -> Unit)? = null,
    /** Set for messages that support inline reply; receives the typed text. */
    val reply: ((String) -> Unit)? = null,
    val level: AlertLevel = AlertLevel.NORMAL,
    /** Animation for this alert; null = the global style. */
    val anim: AnimStyle? = null,
    /** Colour for the title / highlights; null = automatic. */
    val accent: Int? = null,
    /** Multiplies [durationMs]; null = the global "alert duration" setting. */
    val durationFactor: Float? = null,
    /** Effect when it appears; null = the global setting. */
    val effect: AlertEffect? = null,
)

/**
 * How important an alert is. A higher level interrupts a lower one right away;
 * equal levels replace each other after a short minimum time.
 */
enum class AlertLevel { LOW, PEEK, NORMAL, HIGH }
