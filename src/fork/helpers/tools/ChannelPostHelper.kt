package desu.inugram.helpers.tools

import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory

// entiny: copies one post to every channel in the saved group without the "forwarded from" header
object ChannelPostHelper {
    fun targets(): List<Long> = InuConfig.POST_CHANNELS.value.mapNotNull { it.toLongOrNull() }

    fun isAvailable(): Boolean = InuConfig.POST_TO_CHANNELS.value && targets().isNotEmpty()

    fun post(fragment: BaseFragment, account: Int, messages: List<MessageObject>) {
        if (messages.isEmpty()) return
        val controller = MessagesController.getInstance(account)
        val source = messages.first().dialogId
        val from = controller.getInputPeer(source) ?: return
        val ids = messages.map { it.id }.filter { it > 0 }.sorted()
        if (ids.isEmpty()) return
        var pending = 0
        var failed = 0
        val dests = targets().filter { it != source }
        for (dest in dests) {
            val to = controller.getInputPeer(dest) ?: continue
            val request = TLRPC.TL_messages_forwardMessages().apply {
                from_peer = from
                to_peer = to
                drop_author = true
                id.addAll(ids)
                repeat(ids.size) { random_id.add(Utilities.random.nextLong()) }
            }
            pending++
            ConnectionsManager.getInstance(account).sendRequest(request) { response, error ->
                if (response is TLRPC.Updates) controller.processUpdates(response, false)
                AndroidUtilities.runOnUIThread {
                    if (error != null) failed++
                    pending--
                    if (pending == 0) {
                        val text = if (failed == 0) LocaleController.formatString(R.string.InuPostedToChannels, dests.size)
                        else LocaleController.formatString(R.string.InuPostedToChannelsFailed, failed)
                        BulletinFactory.of(fragment).createSimpleBulletin(R.raw.forward, text).show()
                    }
                }
            }
        }
    }
}
