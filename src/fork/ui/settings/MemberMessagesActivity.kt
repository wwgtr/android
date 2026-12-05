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

class MemberMessagesActivity(private val dialogId: Long, private val senderId: Long) : SettingsPageActivity() {

    private val loaded = ArrayList<MessageObject>()
    private var filter = SenderMessagesHelper.FILTER_ALL
    private var offsetId = 0
    private var exhausted = false
    private var loading = false

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuSenderMessages)

    override fun onFragmentCreate(): Boolean {
        val created = super.onFragmentCreate()
        reload()
        return created
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        items.add(UItem.asHeader(senderName()))
        items.add(UItem.asButton(ROW_FILTER, LocaleController.getString(R.string.InuSenderMessagesFilter), filterLabel()))
        if (loaded.isEmpty()) {
            items.add(
                UItem.asShadow(
                    LocaleController.getString(if (loading) R.string.Loading else R.string.InuSenderMessagesEmpty),
                ),
            )
            return
        }
        items.add(UItem.asShadow(null))
        loaded.forEachIndexed { index, message ->
            items.add(UItem.asButton(MESSAGE_BASE + index, preview(message), date(message)))
        }
        if (!exhausted) items.add(UItem.asButton(ROW_MORE, LocaleController.getString(R.string.InuSenderMessagesMore)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when {
            item.id == ROW_FILTER -> {
                filter = (filter + 1) % SenderMessagesHelper.countFilters()
                reload()
            }

            item.id == ROW_MORE -> loadMore()

            item.id >= MESSAGE_BASE -> {
                val message = loaded.getOrNull(item.id - MESSAGE_BASE) ?: return
                openInChat(message.id)
            }
        }
    }

    private fun reload() {
        loaded.clear()
        offsetId = 0
        exhausted = false
        loadMore()
    }

    private fun loadMore() {
        if (loading || exhausted) return
        loading = true
        listView?.adapter?.update(true)
        SenderMessagesHelper.load(currentAccount, dialogId, senderId, filter, "", offsetId) { page ->
            loading = false
            if (page == null) {
                BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.ErrorOccurred)).show()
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

    private fun filterLabel(): CharSequence = LocaleController.getString(
        when (filter) {
            SenderMessagesHelper.FILTER_PHOTO_VIDEO -> R.string.InuSenderFilterMedia
            SenderMessagesHelper.FILTER_DOCUMENTS -> R.string.InuSenderFilterFiles
            SenderMessagesHelper.FILTER_LINKS -> R.string.InuSenderFilterLinks
            SenderMessagesHelper.FILTER_VOICE -> R.string.InuSenderFilterVoice
            else -> R.string.InuSenderFilterAll
        },
    )

    private fun preview(message: MessageObject): CharSequence {
        val text = message.messageOwner?.message?.takeIf { it.isNotBlank() }
            ?: DeletedMessagesHelper.mediaLabel(message.messageOwner?.media)
        return if (text.length > 80) text.substring(0, 80) + "…" else text
    }

    private fun date(message: MessageObject): CharSequence =
        LocaleController.getInstance().getFormatterStats().format(message.messageOwner.date * 1000L)

    companion object {
        private val ROW_FILTER = InuUtils.generateId()
        private val ROW_MORE = InuUtils.generateId()
        private const val MESSAGE_BASE = 28000
    }
}
