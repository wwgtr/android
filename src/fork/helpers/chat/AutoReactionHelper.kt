package desu.inugram.helpers.chat

import desu.inugram.InuConfig
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC

// entiny: reacting to every post in a busy channel earns a floodwait, so sends are spaced and capped
object AutoReactionHelper {
    private const val MIN_GAP_MS = 1_500L
    private const val MAX_PER_MINUTE = 20

    private val recent = ArrayDeque<Long>()

    @Volatile
    private var lastSentAt = 0L

    val PRESETS = listOf("👍", "❤", "🔥", "🥰", "👏", "😁", "🤩", "🙏", "👌", "😍", "💯", "🕊", "⚡", "🏆")

    // entiny: a member rule wins over the chat rule, and a chat may carry its own emoji over the global one
    private fun emojiFor(dialogId: Long, fromId: Long): String? {
        if (fromId != 0L) memberRules()["$dialogId:$fromId"]?.let { return it }
        if (!targets().contains(dialogId)) return null
        return chatEmoji()[dialogId] ?: InuConfig.AUTO_REACTION_EMOJI.value.takeIf { it.isNotEmpty() }
    }

    fun memberRules(): Map<String, String> = InuConfig.AUTO_REACTION_MEMBERS.value.mapNotNull { raw ->
        val parts = raw.split(':', limit = 3)
        if (parts.size == 3) "${parts[0]}:${parts[1]}" to parts[2] else null
    }.toMap()

    fun chatEmoji(): Map<Long, String> = InuConfig.AUTO_REACTION_CHAT_EMOJI.value.mapNotNull { raw ->
        val parts = raw.split(':', limit = 2)
        val id = parts.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
        if (parts.size == 2 && parts[1].isNotEmpty()) id to parts[1] else null
    }.toMap()

    fun setChatEmoji(dialogId: Long, emoji: String?) {
        val next = InuConfig.AUTO_REACTION_CHAT_EMOJI.value.filterTo(HashSet()) { !it.startsWith("$dialogId:") }
        if (!emoji.isNullOrEmpty()) next.add("$dialogId:$emoji")
        InuConfig.AUTO_REACTION_CHAT_EMOJI.value = next
    }

    @JvmStatic
    fun isMemberTarget(dialogId: Long, userId: Long): Boolean = memberRules().containsKey("$dialogId:$userId")

    fun setMember(dialogId: Long, userId: Long, emoji: String?) {
        val next = InuConfig.AUTO_REACTION_MEMBERS.value.filterTo(HashSet()) { !it.startsWith("$dialogId:$userId:") }
        if (!emoji.isNullOrEmpty()) next.add("$dialogId:$userId:$emoji")
        InuConfig.AUTO_REACTION_MEMBERS.value = next
    }

    // entiny: the emojis sit side by side in a grid; several can be picked and one of them is chosen at random for each reaction
    fun pickEmoji(fragment: org.telegram.ui.ActionBar.BaseFragment, allowDefault: Boolean, done: (String?) -> Unit) {
        val ctx = fragment.parentActivity ?: return
        val theme = fragment.resourceProvider
        val accent = org.telegram.ui.ActionBar.Theme.getColor(org.telegram.ui.ActionBar.Theme.key_featuredStickers_addButton, theme)
        val selected = LinkedHashSet<String>()
        val grid = android.widget.GridLayout(ctx).apply {
            columnCount = 7
            setPadding(org.telegram.messenger.AndroidUtilities.dp(16f), org.telegram.messenger.AndroidUtilities.dp(8f), org.telegram.messenger.AndroidUtilities.dp(16f), 0)
        }
        val size = org.telegram.messenger.AndroidUtilities.dp(42f)
        for (emoji in PRESETS) {
            val cell = android.widget.TextView(ctx).apply {
                text = emoji
                textSize = 24f
                gravity = android.view.Gravity.CENTER
                setOnClickListener {
                    if (!selected.add(emoji)) selected.remove(emoji)
                    background = if (selected.contains(emoji)) org.telegram.ui.ActionBar.Theme.createRoundRectDrawable(org.telegram.messenger.AndroidUtilities.dp(10f), org.telegram.ui.ActionBar.Theme.multAlpha(accent, 0.25f)) else null
                }
            }
            grid.addView(cell, android.widget.GridLayout.LayoutParams().apply { width = size; height = size })
        }
        val hint = android.widget.TextView(ctx).apply {
            text = org.telegram.messenger.LocaleController.getString(org.telegram.messenger.R.string.InuAutoReactPickHint)
            textSize = 13f
            setTextColor(org.telegram.ui.ActionBar.Theme.getColor(org.telegram.ui.ActionBar.Theme.key_dialogTextGray2, theme))
            setPadding(org.telegram.messenger.AndroidUtilities.dp(22f), org.telegram.messenger.AndroidUtilities.dp(6f), org.telegram.messenger.AndroidUtilities.dp(22f), 0)
        }
        val column = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            addView(grid)
            addView(hint)
        }
        val builder = org.telegram.ui.ActionBar.AlertDialog.Builder(ctx, theme)
            .setTitle(org.telegram.messenger.LocaleController.getString(org.telegram.messenger.R.string.InuAutoReactChooseEmoji))
            .setView(column)
            .setPositiveButton(org.telegram.messenger.LocaleController.getString(org.telegram.messenger.R.string.OK)) { _, _ ->
                if (selected.isNotEmpty()) done(selected.joinToString(" "))
            }
            .setNeutralButton(org.telegram.messenger.LocaleController.getString(org.telegram.messenger.R.string.InuAutoReactOtherEmoji)) { _, _ ->
                desu.inugram.ui.showInputDialog(fragment, org.telegram.messenger.LocaleController.getString(org.telegram.messenger.R.string.InuAutoReactOtherEmoji), null) { text ->
                    val e = text.trim()
                    if (e.isEmpty()) return@showInputDialog false
                    done(e)
                    true
                }
            }
        if (allowDefault) builder.setNegativeButton(org.telegram.messenger.LocaleController.getString(org.telegram.messenger.R.string.InuAutoReactDefaultEmoji)) { _, _ -> done(null) }
        builder.show()
    }

    private fun pick(raw: String): String = raw.split(' ').filter { it.isNotBlank() }.randomOrNull() ?: raw

    private fun inSchedule(): Boolean {
        val from = InuConfig.AUTO_REACTION_FROM_HOUR.value
        val to = InuConfig.AUTO_REACTION_TO_HOUR.value
        if (from < 0 || to < 0 || from == to) return true
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return if (from < to) hour in from until to else hour >= from || hour < to
    }

    fun toggleMember(fragment: org.telegram.ui.ActionBar.BaseFragment, dialogId: Long, userId: Long) {
        if (isMemberTarget(dialogId, userId)) {
            setMember(dialogId, userId, null)
            org.telegram.ui.Components.BulletinFactory.of(fragment).createSimpleBulletin(org.telegram.messenger.R.raw.info,
                org.telegram.messenger.LocaleController.getString(org.telegram.messenger.R.string.InuAutoReactMemberRemoved)).show()
            return
        }
        pickEmoji(fragment, false) { emoji ->
            if (emoji == null) return@pickEmoji
            setMember(dialogId, userId, emoji)
            org.telegram.ui.Components.BulletinFactory.of(fragment).createSimpleBulletin(org.telegram.messenger.R.raw.done,
                org.telegram.messenger.LocaleController.formatString(org.telegram.messenger.R.string.InuAutoReactMemberAdded, emoji)).show()
        }
    }

    @JvmStatic
    fun onNewMessage(message: MessageObject, account: Int) {
        if (!InuConfig.AUTO_REACTION.value) return
        if (message.isOutOwner) return
        val dialogId = message.dialogId
        val emoji = emojiFor(dialogId, message.fromChatId)?.let { pick(it) } ?: return
        val messageId = message.id
        if (messageId <= 0) return
        if (!inSchedule()) return
        // entiny: a reaction reveals you are online, so it waits while ghost mode hides this chat unless allowed
        if (!InuConfig.AUTO_REACTION_IN_GHOST.value && runCatching { desu.inugram.helpers.security.GhostHelper.isGhostActiveForDialog(dialogId) }.getOrDefault(false)) return
        if (!allow()) return
        // entiny: a random pause makes the reaction look typed by hand rather than instant
        if (InuConfig.AUTO_REACTION_RANDOM_DELAY.value) {
            org.telegram.messenger.AndroidUtilities.runOnUIThread({ send(account, dialogId, messageId, emoji) }, (2_000L..25_000L).random())
        } else {
            send(account, dialogId, messageId, emoji)
        }
    }

    private fun targets(): Set<Long> =
        InuConfig.AUTO_REACTION_CHATS.value.mapNotNullTo(HashSet()) { it.toLongOrNull() }

    @JvmStatic
    fun isTarget(dialogId: Long): Boolean = targets().contains(dialogId)

    @JvmStatic
    fun toggleTarget(dialogId: Long): Boolean {
        val next = InuConfig.AUTO_REACTION_CHATS.value.toHashSet()
        val key = dialogId.toString()
        val added = if (next.contains(key)) {
            next.remove(key); false
        } else {
            next.add(key); true
        }
        InuConfig.AUTO_REACTION_CHATS.value = next
        return added
    }

    @Synchronized
    private fun allow(): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastSentAt < MIN_GAP_MS) return false
        while (recent.isNotEmpty() && now - recent.first() > 60_000L) recent.removeFirst()
        if (recent.size >= MAX_PER_MINUTE) return false
        recent.addLast(now)
        lastSentAt = now
        return true
    }

    private fun send(account: Int, dialogId: Long, messageId: Int, emoji: String) {
        val controller = MessagesController.getInstance(account) ?: return
        if (!UserConfig.getInstance(account).isClientActivated) return
        val peer = controller.getInputPeer(dialogId) ?: return
        val request = TLRPC.TL_messages_sendReaction()
        request.peer = peer
        request.msg_id = messageId
        request.reaction.add(TLRPC.TL_reactionEmoji().also { it.emoticon = emoji })
        request.flags = request.flags or 1
        ConnectionsManager.getInstance(account).sendRequest(request) { _, _ -> }
    }
}
