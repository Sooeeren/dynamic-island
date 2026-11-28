package com.dynamicisland

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.audiofx.Visualizer
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.dynamicisland.sources.ReceiverSource
import com.dynamicisland.ui.Card
import com.dynamicisland.ui.Palette
import com.dynamicisland.ui.dpi
import com.dynamicisland.ui.icon
import com.dynamicisland.ui.iconButton
import com.dynamicisland.ui.pillButton
import com.dynamicisland.ui.startSafely
import com.dynamicisland.ui.text
import kotlin.math.hypot
import kotlin.math.ln

// ---- Shelf: drag & drop and clipboard staging ------------------------------------------------

data class ShelfItem(val text: String?, val uri: Uri?, val label: String)

/** Things the user dropped onto the island (or pasted), kept until they use or clear them. */
class Shelf(private val c: IslandController) {
    val items = ArrayList<ShelfItem>()
    private val clipboard = c.ctx.getSystemService(ClipboardManager::class.java)

    fun addClip(clip: ClipData?): Boolean {
        clip ?: return false
        var added = false
        for (i in 0 until clip.itemCount) {
            val item = clip.getItemAt(i)
            val text = item.text?.toString() ?: item.htmlText
            val uri = item.uri
            if (text.isNullOrBlank() && uri == null) continue
            val label = text?.trim()?.replace('\n', ' ')?.take(80) ?: (uri?.lastPathSegment ?: "File")
            items.add(0, ShelfItem(text, uri, label))
            added = true
        }
        while (items.size > MAX) items.removeAt(items.lastIndex)
        if (added) publish()
        return added
    }

    fun remove(item: ShelfItem) { items.remove(item); publish() }
    fun clear() { items.clear(); publish() }

    fun copy(item: ShelfItem) {
        val clip = if (item.text != null) ClipData.newPlainText("Shelf", item.text)
        else ClipData.newRawUri("Shelf", item.uri)
        runCatching { clipboard.setPrimaryClip(clip) }
    }

    fun share(item: ShelfItem) {
        val send = Intent(Intent.ACTION_SEND).apply {
            if (item.text != null) { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, item.text) }
            else { type = "*/*"; putExtra(Intent.EXTRA_STREAM, item.uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        c.ctx.startSafely(Intent.createChooser(send, "Share"))
    }

    /** Reads the clipboard (only possible while the island has focus, see [IslandController.pasteToShelf]). */
    fun pasteClipboard(): Boolean = runCatching { addClip(clipboard.primaryClip) }.getOrDefault(false)

    private fun publish() {
        if (items.isEmpty()) c.removeOngoing(KEY_SHELF)
        else c.setOngoing(IslandActivity.Shelf(items.size, items[0].label))
    }

    companion object { const val MAX = 6 }
}

class ShelfCard(ctx: Context, private val c: IslandController) : Card(ctx) {
    private val shelf get() = c.shelf
    override val compactSideDp get() = 40f
    override val expandedHeightDp get() = 50f + 46f * shelf.items.size.coerceIn(1, Shelf.MAX)

    override val compactLeft: View = leading(ImageView(ctx), 18, 18)
    private val count = ctx.text(13f, Palette.WHITE, 600)
    override val compactRight: View = trailing(count, -2, -2)

    private val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    override val expanded: View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(list, lp(-1, -2))
        addView(row(
            ctx.pillButton("Paste clipboard") { c.pasteToShelf() },
            View(ctx),
            ctx.pillButton("Clear") { shelf.clear() },
        ).apply { getChildAt(1).layoutParams = lp(0, 1, 1f) }, lp(-1, 44, top = 6))
    }

    override fun bind(a: IslandActivity) {
        val color = accent(0xFF63E6E2.toInt())
        (compactLeft as ImageView).setImageDrawable(ctx.icon(R.drawable.ic_inbox, color))
        count.text = shelf.items.size.toString()
        count.setTextColor(color)
        list.removeAllViews()
        if (shelf.items.isEmpty()) {
            list.addView(ctx.text(14f, Palette.SECONDARY).apply { text = "Drag text or links here" }, lp(-1, 40))
        }
        for (item in shelf.items) {
            list.addView(row().apply {
                isLongClickable = true
                // Long-press to drag the item into another app.
                setOnLongClickListener { v ->
                    val clip = if (item.text != null) ClipData.newPlainText("Shelf", item.text) else ClipData.newRawUri("Shelf", item.uri)
                    v.startDragAndDrop(clip, View.DragShadowBuilder(v), null,
                        View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ)
                    true
                }
                addView(ImageView(ctx).apply {
                    setImageDrawable(ctx.icon(if (item.uri != null) R.drawable.ic_inbox else R.drawable.ic_clipboard, Palette.SECONDARY))
                }, lp(18, 18, end = 10))
                addView(ctx.text(14f, Palette.WHITE).apply { text = item.label }, lp(0, -2, 1f, end = 6))
                addView(ctx.iconButton(R.drawable.ic_copy, 36, 18) { shelf.copy(item); c.onUserInteraction() }, lp(36, 36))
                addView(ctx.iconButton(R.drawable.ic_share, 36, 18) { shelf.share(item) }, lp(36, 36))
                addView(ctx.iconButton(R.drawable.ic_close, 36, 18) { shelf.remove(item) }, lp(36, 36))
            }, lp(-1, 46))
        }
    }

    override fun minimalIcon() = ctx.icon(R.drawable.ic_inbox, accent(0xFF63E6E2.toInt()))
}

/** Shown while something is being dragged: the island becomes a drop target. */
class DropCard(ctx: Context) : Card(ctx) {
    override val compactSideDp get() = 74f
    private val icon = leading(ImageView(ctx).apply { setImageDrawable(ctx.icon(R.drawable.ic_inbox, 0xFF63E6E2.toInt())) }, 20, 20)
    private val label = trailing(ctx.text(13f, 0xFF63E6E2.toInt(), 600).apply { text = "Drop here" }, -2, -2)
    override val compactLeft: View get() = icon
    override val compactRight: View get() = label
    override val expanded: View by lazy { View(ctx) }

    var hover = false
        set(v) {
            field = v
            label.text = if (v) "Release to keep" else "Drop here"
            icon.animate().scaleX(if (v) 1.25f else 1f).scaleY(if (v) 1.25f else 1f).setDuration(150).start()
        }
}

// ---- Unlock ("Face ID") animation ------------------------------------------------------------

/** A lock that springs open and turns into a check mark, like the Face ID animation. */
class UnlockCard(ctx: Context) : Card(ctx) {
    override val compactSideDp get() = 52f
    private val lock = ImageView(ctx)
    override val compactLeft: View = leading(FrameLayout(ctx).apply {
        addView(lock, FrameLayout.LayoutParams(ctx.dpi(20), ctx.dpi(20), Gravity.CENTER))
    }, 22, 22)
    private val label = ctx.text(13f, Palette.WHITE, 600).apply { text = "Unlocked" }
    override val compactRight: View = trailing(label, -2, -2)
    override val expanded: View by lazy { View(ctx) }

    fun play() {
        val color = accent(Palette.GREEN)
        lock.setImageDrawable(ctx.icon(R.drawable.ic_lock, Palette.WHITE))
        lock.scaleX = 1f; lock.scaleY = 1f
        label.alpha = 0f
        lock.postDelayed({ lock.setImageDrawable(ctx.icon(R.drawable.ic_lock_open, Palette.WHITE)) }, 260)
        lock.postDelayed({
            lock.setImageDrawable(ctx.icon(R.drawable.ic_check, color))
            lock.scaleX = 0.4f; lock.scaleY = 0.4f
            lock.animate().scaleX(1.15f).scaleY(1.15f).setDuration(160).withEndAction {
                lock.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }.start()
            label.setTextColor(color)
            label.animate().alpha(1f).setDuration(200).start()
        }, 560)
    }
}

class UnlockSource(c: IslandController) : ReceiverSource(c, Intent.ACTION_USER_PRESENT) {
    override fun handle(intent: Intent, initial: Boolean) {
        if (!initial) c.showUnlock()
    }
}

// ---- Bluetooth -------------------------------------------------------------------------------

/** Any Bluetooth device connecting. Android only delivers this with the "Nearby devices" permission. */
class BluetoothSource(c: IslandController) : ReceiverSource(c, BluetoothDevice.ACTION_ACL_CONNECTED) {
    override fun start(): Boolean {
        if (Build.VERSION.SDK_INT >= 31 &&
            ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return false
        return super.start()
    }

    override fun handle(intent: Intent, initial: Boolean) {
        if (initial) return
        val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        val name = runCatching { device?.alias ?: device?.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Bluetooth device"
        // Same group as headphone alerts, so one device never shows twice.
        c.alert(AlertData(ctx.icon(R.drawable.ic_bluetooth), Palette.BLUE, name, "Connected",
            AlertStyle.BANNER, 3000, group = "audio"), Feature.BLUETOOTH)
    }
}

// ---- Real audio waveform -------------------------------------------------------------------

/**
 * Reads the audio output through Android's Visualizer so the music bars move with the real sound.
 * Needs the microphone permission (Android's rule for the Visualizer, nothing is recorded).
 */
object Waveform {
    /** Four bar levels 0..1, or null when not running (bars fall back to the decorative animation). */
    @Volatile var levels: FloatArray? = null
        private set
    private var vis: Visualizer? = null

    fun start(ctx: Context) {
        if (vis != null) return
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        vis = runCatching {
            Visualizer(0).apply {
                captureSize = Visualizer.getCaptureSizeRange()[1].coerceAtMost(512)
                setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, w: ByteArray?, rate: Int) {}
                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, rate: Int) {
                        fft ?: return
                        levels = bands(fft)
                    }
                }, Visualizer.getMaxCaptureRate() / 2, false, true)
                enabled = true
            }
        }.getOrNull()
    }

    fun stop() {
        runCatching { vis?.release() }
        vis = null
        levels = null
    }

    private val EDGES = intArrayOf(1, 4, 12, 32, 90)

    private fun bands(fft: ByteArray): FloatArray {
        val n = fft.size / 2
        return FloatArray(4) { b ->
            var sum = 0.0
            var count = 0
            for (k in EDGES[b] until minOf(EDGES[b + 1], n)) {
                sum += hypot(fft[2 * k].toDouble(), fft[2 * k + 1].toDouble())
                count++
            }
            val mag = if (count > 0) sum / count else 0.0
            (ln(1 + mag) / 4.2).toFloat().coerceIn(0f, 1f)
        }
    }
}
