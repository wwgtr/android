package desu.inugram.ui.settings

import android.view.View
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.archive.DeletedMessagesHelper
import desu.inugram.helpers.chat.SenderMessagesHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class MemberMessagesActivity(private val dialogId: Long, private val senderId: Long, private val messageId: Int = 0) : SettingsPageActivity() {

    private val loaded = ArrayList<MessageObject>()
    private var category = SenderMessagesHelper.Category.ALL
    private var offsetId = 0
    private var exhausted = false
    private var loading = false

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuSenderMessages)

    override fun onFragmentCreate(): Boolean {
        val created = super.onFragmentCreate()
        if (!created) return false
        reload()
        return created
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        items.add(UItem.asHeader(senderName()))
        for (c in SenderMessagesHelper.Category.entries) {
            items.add(UItem.asButton(CATEGORY_BASE + c.ordinal, c.iconRes, LocaleController.getString(c.titleRes), if (c == category) "✓" else ""))
        }
        items.add(UItem.asHeader(LocaleController.getString(category.titleRes)))
        if (loaded.isEmpty()) {
            items.add(
                UItem.asShadow(
                    LocaleController.getString(if (loading) R.string.Loading else R.string.InuSenderMessagesEmpty),
                ),
            )
            return
        }
        loaded.forEachIndexed { index, message ->
            items.add(UItem.asButton(MESSAGE_BASE + index, iconFor(message), preview(message), date(message)))
        }
        if (!exhausted) items.add(UItem.asButton(ROW_MORE, LocaleController.getString(R.string.InuSenderMessagesMore)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when {
            item.id >= CATEGORY_BASE && item.id < CATEGORY_BASE + SenderMessagesHelper.Category.entries.size -> {
                category = SenderMessagesHelper.Category.entries[item.id - CATEGORY_BASE]
                reload()
            }

            item.id == ROW_MORE -> loadMore()

            item.id >= MESSAGE_BASE -> {
                val message = loaded.getOrNull(item.id - MESSAGE_BASE) ?: return
                openInChat(message.id)
            }
        }
    }

    private var generation = 0

    // entiny: a category tap starts a fresh request at once; an older reply that lands later is dropped by its generation number
    private fun reload() {
        generation++
        loaded.clear()
        offsetId = 0
        exhausted = false
        loading = false
        loadMore()
    }

    private fun loadMore() {
        if (loading || exhausted) return
        loading = true
        val token = generation
        listView?.adapter?.update(true)
        val timeout = Runnable {
            if (token != generation || !loading) return@Runnable
            loading = false
            exhausted = true
            BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.ErrorOccurred) + " (TIMEOUT)").show()
            listView?.adapter?.update(true)
        }
        AndroidUtilities.runOnUIThread(timeout, 60_000)
        SenderMessagesHelper.load(currentAccount, dialogId, senderId, messageId, category, offsetId) { page ->
            AndroidUtilities.cancelRunOnUIThread(timeout)
            if (token != generation) return@load
            loading = false
            if (page == null) {
                // entiny: the server error is shown so a failing search can be told apart from an empty one
                val reason = SenderMessagesHelper.lastError
                BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.ErrorOccurred) + (reason?.let { " ($it)" } ?: "")).show()
                exhausted = true
            } else {
                loaded.addAll(page.messages)
                offsetId = page.nextOffsetId
                exhausted = page.exhausted
            }
            listView?.adapter?.update(true)
        }
    }

    private fun openInChat(messageId: Int) {
        val args = android.os.Bundle()
        if (dialogId > 0) args.putLong("user_id", dialogId) else args.putLong("chat_id", -dialogId)
        args.putInt("message_id", messageId)
        presentFragment(org.telegram.ui.ChatActivity(args))
    }

    private fun senderName(): String {
        val user = MessagesController.getInstance(currentAccount).getUser(senderId)
        if (user != null) return UserObject.getUserName(user)
        val chat = MessagesController.getInstance(currentAccount).getChat(-senderId)
        return chat?.title ?: "ID $senderId"
    }

    private fun iconFor(m: MessageObject): Int = when {
        m.isSticker || m.isAnimatedSticker -> R.drawable.msg_sticker
        m.isRoundVideo -> R.drawable.msg_camera
        m.isVoice -> R.drawable.msg_voicechat
        m.isMusic -> R.drawable.msg_filled_data_music
        m.isGif -> R.drawable.msg_gif
        m.isVideo -> R.drawable.msg_videocall
        m.isPhoto -> R.drawable.msg_photos
        m.messageOwner?.media is org.telegram.tgnet.TLRPC.TL_messageMediaDocument -> R.drawable.msg_folders
        m.messageOwner?.media is org.telegram.tgnet.TLRPC.TL_messageMediaWebPage -> R.drawable.msg_link
        else -> R.drawable.msg_message
    }

    private fun preview(message: MessageObject): CharSequence {
        val text = message.messageOwner?.message?.takeIf { it.isNotBlank() }
            ?: DeletedMessagesHelper.mediaLabel(message.messageOwner?.media)
        return if (text.length > 80) text.substring(0, 80) + "…" else text
    }

    private fun date(message: MessageObject): CharSequence =
        LocaleController.getInstance().getFormatterStats().format(message.messageOwner.date * 1000L)

    companion object {
        private const val CATEGORY_BASE = 27900
        private val ROW_MORE = InuUtils.generateId()
        private const val MESSAGE_BASE = 28000
    }
}
