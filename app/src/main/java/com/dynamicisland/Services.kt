package com.dynamicisland

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import android.view.accessibility.AccessibilityEvent

/** Links the two services (and the settings screen) that live in the same process. */
object IslandBus {
    var controller: IslandController? = null
    var listener: NotificationListener? = null
}

/**
 * Hosts the island. We only use the accessibility service to get a TYPE_ACCESSIBILITY_OVERLAY window,
 * which is allowed to draw over the status bar and camera cutout. No screen content is read; window
 * events only tell the brainrot timer which app is open.
 */
class IslandService : AccessibilityService() {
    private var controller: IslandController? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (controller != null) return
        try {
            controller = IslandController(this).also {
                IslandBus.controller = it
                it.start()
            }
        } catch (e: Exception) {
            Log.e("Island", "Failed to start island", e)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        controller?.onWindow(pkg, event.className?.toString().orEmpty())
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        shutdown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun shutdown() {
        val c = controller ?: return
        c.stop()
        if (IslandBus.controller === c) IslandBus.controller = null
        controller = null
    }
}

/** Gives us media sessions (music) and notifications (calls, optional peeks). */
class NotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        IslandBus.listener = this
        IslandBus.controller?.onListenerConnected()
    }

    override fun onListenerDisconnected() {
        if (IslandBus.listener === this) IslandBus.listener = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        IslandBus.controller?.notifications?.onPosted(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        IslandBus.controller?.notifications?.onRemoved(sbn)
    }
}
