package com.dynamicisland

import android.app.Notification
import android.app.NotificationManager
import android.app.Person
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.dynamicisland.ui.Card
import com.dynamicisland.ui.Palette
import com.dynamicisland.ui.RoundedImageView
import com.dynamicisland.ui.appIcon
import com.dynamicisland.ui.appLabel
import com.dynamicisland.ui.dp
import com.dynamicisland.ui.dpi
import com.dynamicisland.ui.icon
import com.dynamicisland.ui.pillButton
import com.dynamicisland.ui.rounded
import com.dynamicisland.ui.sendSafely
import com.dynamicisland.ui.text

/** Sends [text] through a notification's free-form reply action (the one messaging apps expose). */
fun replyFor(ctx: Context, n: Notification): ((String) -> Unit)? {
    val act = n.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true } ?: return null
    return { text: String ->
        val inputs = act.remoteInputs
        val results = Bundle().apply { inputs.forEach { putCharSequence(it.resultKey, text) } }
        val fill = Intent()
        RemoteInput.addResultsToIntent(inputs, fill, results)
        runCatching { act.actionIntent.send(ctx, 0, fill) }
        Unit
    }
}

/**
 * Keeps every chat notification you haven't answered in the island (as one activity with a
 * count), until you reply, open it or the app clears the notification.
 */
class UnrepliedMessages(private val c: IslandController) {
    private val ctx = c.ctx
    /** Oldest first, so the newest is last. */
    private val chats = LinkedHashMap<String, Chat>()

    fun onPosted(sbn: StatusBarNotification) {
        val n = sbn.notification
        val pkg = sbn.packageName
        val rule = c.prefs.appRule(pkg)
        if (!c.prefs.enabled(Feature.MESSAGES) || rule.show == TriState.OFF) { remove(sbn.key); return }
        if (pkg == ctx.packageName || sbn.isOngoing || !sbn.isClearable) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val ex = n.extras
        val canReply = replyFor(ctx, n)
        val messaging = n.category == Notification.CATEGORY_MESSAGE || ex.getString(Notification.EXTRA_TEMPLATE) == MESSAGING_STYLE
        if (!messaging && canReply == null) return
        if (!important(sbn)) return
        // The app adds your own answer to the conversation: then it's answered.
        if (lastFromMe(ex)) { remove(sbn.key); return }

        val title = (ex.getCharSequence(Notification.EXTRA_TITLE) ?: ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE))
            ?.toString()?.takeIf { it.isNotBlank() } ?: ctx.appLabel(pkg) ?: return
        val text = (ex.getCharSequence(Notification.EXTRA_TEXT) ?: ex.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString().orEmpty()
        val icon = runCatching { n.getLargeIcon()?.loadDrawable(ctx) }.getOrNull() ?: ctx.appIcon(pkg)
        val autoCancel = n.flags and Notification.FLAG_AUTO_CANCEL != 0
        val key = sbn.key
        add(Chat(key, pkg, title, text, icon, open = {
            n.contentIntent?.sendSafely()
            if (autoCancel) runCatching { IslandBus.listener?.cancelNotification(key) }
            remove(key)
        }, reply = if (rule.reply) canReply else null))
    }

    fun onRemoved(sbn: StatusBarNotification) = remove(sbn.key)

    /** Adds or updates a chat (it moves to the front); replying through it marks it answered. */
    fun add(chat: Chat) {
        val wrapped = chat.copy(reply = chat.reply?.let { r -> { t: String -> r(t); remove(chat.id) } })
        chats.remove(chat.id)
        chats[chat.id] = wrapped
        while (chats.size > MAX) chats.remove(chats.keys.first())
        publish()
    }

    fun remove(id: String) {
        if (chats.remove(id) != null) publish()
    }

    fun clear() {
        if (chats.isEmpty()) return
        chats.clear()
        publish()
    }

    private fun publish() {
        if (chats.isEmpty()) c.removeOngoing(KEY_MESSAGES)
        else c.setOngoing(IslandActivity.Messages(chats.values.reversed()))
    }

    /** Muted / silent conversations are not worth a permanent spot. */
    private fun important(sbn: StatusBarNotification): Boolean {
        val map = runCatching { IslandBus.listener?.currentRanking }.getOrNull() ?: return true
        val r = NotificationListenerService.Ranking()
        if (!map.getRanking(sbn.key, r)) return true
        return r.importance >= NotificationManager.IMPORTANCE_DEFAULT
    }

    @Suppress("DEPRECATION")
    private fun lastFromMe(ex: Bundle): Boolean {
        val last = ex.getParcelableArray(Notification.EXTRA_MESSAGES)?.lastOrNull() as? Bundle ?: return false
        val sender = last.getParcelable<Person>("sender_person")
        // MessagingStyle stores your own messages without a sender.
        if (sender == null && last.getCharSequence("sender") == null) return true
        val me = ex.getParcelable<Person>(Notification.EXTRA_MESSAGING_PERSON) ?: return false
        return (me.key != null && me.key == sender?.key) || (me.name != null && me.name.toString() == sender?.name?.toString())
    }

    companion object {
        private const val MAX = 20
        private const val MESSAGING_STYLE = "android.app.Notification\$MessagingStyle"
    }
}

/** Small island: newest sender and how many chats wait. Big: the list, each with Reply. */
class MessagesCard(ctx: Context, private val ctl: IslandController) : Card(ctx) {
    private var chats: List<Chat> = emptyList()

    override val compactSideDp get() = 40f
    override val expandedHeightDp get() =
        ROW_DP * chats.size.coerceIn(1, MAX_ROWS) + if (chats.size > MAX_ROWS) 26f else 0f

    private val avatar = leading(RoundedImageView(ctx, -1f), 22, 22)
    override val compactLeft: View get() = avatar
    private val badge = ctx.text(12f, Palette.WHITE, 700).apply {
        gravity = Gravity.CENTER
        minWidth = ctx.dpi(20)
        setPadding(ctx.dpi(6), 0, ctx.dpi(6), 0)
    }
    override val compactRight: View = trailing(badge, -2, 20)

    private val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    override val expanded: View get() = list

    override fun bind(a: IslandActivity) {
        chats = (a as IslandActivity.Messages).chats
        val color = accent(Palette.BLUE)
        avatar.setImageDrawable(chats.firstOrNull()?.icon ?: ctx.icon(R.drawable.ic_chat, color))
        badge.text = chats.size.toString()
        badge.background = rounded(color, ctx.dp(10))
        badge.setTextColor(if (Color.luminance(color) > 0.6f) Color.BLACK else Color.WHITE)

        list.removeAllViews()
        for (chat in chats.take(MAX_ROWS)) list.addView(rowFor(chat), lp(-1, ROW_DP.toInt()))
        if (chats.size > MAX_ROWS) list.addView(ctx.text(12f, Palette.SECONDARY).apply {
            text = "+${chats.size - MAX_ROWS} more"
            gravity = Gravity.CENTER
        }, lp(-1, 26))
    }

    private fun rowFor(chat: Chat): View = row().apply {
        addView(RoundedImageView(ctx, -1f).apply { setImageDrawable(chat.icon) }, lp(36, 36))
        addView(column(
            ctx.text(14f, Palette.WHITE, 600).apply { text = chat.title },
            ctx.text(13f, Palette.SECONDARY).apply { text = chat.text; visibility = if (chat.text.isBlank()) View.GONE else View.VISIBLE },
        ), lp(0, -2, 1f, start = 12, end = 8))
        if (chat.reply != null) addView(ctx.pillButton("Reply") { ctl.replyTo(chat) }, lp(-2, -2))
        setOnClickListener { chat.open?.invoke(); ctl.collapse() }
    }

    override fun minimalIcon() = chats.firstOrNull()?.icon ?: ctx.icon(R.drawable.ic_chat, accent(Palette.BLUE))

    override fun open(): Boolean {
        val open = chats.firstOrNull()?.open ?: return false
        open()
        return true
    }

    companion object {
        private const val MAX_ROWS = 4
        private const val ROW_DP = 52f
    }
}
