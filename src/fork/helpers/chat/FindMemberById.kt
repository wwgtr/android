package desu.inugram.helpers.chat

import android.os.Bundle
import android.text.InputType
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ChatObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.ProfileActivity

// entiny: a member is found by numeric id: first a direct participant lookup when the user is known, then the member list is paged until the id shows up
object FindMemberById {
    private const val PAGE = 200
    private const val MAX_OFFSET = 10_000

    fun prompt(activity: ChatActivity) {
        showInputDialog(
            activity, LocaleController.getString(R.string.InuFindMemberById), LocaleController.getString(R.string.InuFindMemberByIdHint),
            inputType = InputType.TYPE_CLASS_NUMBER,
        ) { text ->
            val id = text.trim().toLongOrNull()?.takeIf { it > 0 } ?: return@showInputDialog false
            search(activity, id)
            true
        }
    }

    private fun search(activity: ChatActivity, userId: Long) {
        val context = activity.parentActivity ?: return
        val account = activity.currentAccount
        val controller = MessagesController.getInstance(account)
        val chat = activity.currentChat ?: return
        val progress = AlertDialog(context, AlertDialog.ALERT_TYPE_SPINNER)
        var cancelled = false
        progress.setCanCancel(true)
        progress.setOnCancelListener { cancelled = true }
        progress.show()
        fun finish(user: TLRPC.User?) {
            AndroidUtilities.runOnUIThread {
                if (cancelled) return@runOnUIThread
                runCatching { progress.dismiss() }
                if (user == null) {
                    BulletinFactory.of(activity).createErrorBulletin(LocaleController.getString(R.string.InuFindMemberNotFound)).show()
                } else {
                    controller.putUser(user, false)
                    activity.presentFragment(ProfileActivity(Bundle().apply { putLong("user_id", user.id) }))
                }
            }
        }
        if (!ChatObject.isChannel(chat)) {
            val full = controller.getChatFull(chat.id)
            val inChat = full?.participants?.participants?.any { it.user_id == userId } == true
            finish(if (inChat) controller.getUser(userId) else null)
            return
        }
        val channel = controller.getInputChannel(chat.id)
        val known = controller.getUser(userId)
        fun scan(offset: Int) {
            if (cancelled) return
            if (offset >= MAX_OFFSET) { finish(null); return }
            val req = TLRPC.TL_channels_getParticipants().apply {
                this.channel = channel
                filter = TLRPC.TL_channelParticipantsRecent()
                this.offset = offset
                limit = PAGE
            }
            ConnectionsManager.getInstance(account).sendRequest(req) { response, _ ->
                val res = response as? TLRPC.TL_channels_channelParticipants
                if (res == null) { finish(null); return@sendRequest }
                val found = res.users.firstOrNull { it.id == userId }
                when {
                    found != null -> finish(found)
                    res.participants.size < PAGE -> finish(null)
                    else -> scan(offset + PAGE)
                }
            }
        }
        if (known != null && known.access_hash != 0L && !known.min) {
            val req = TLRPC.TL_channels_getParticipant().apply {
                this.channel = channel
                participant = controller.getInputPeer(known.id)
            }
            ConnectionsManager.getInstance(account).sendRequest(req) { response, _ ->
                if (response is TLRPC.TL_channels_channelParticipant) {
                    finish(response.users.firstOrNull { it.id == userId } ?: known)
                } else {
                    scan(0)
                }
            }
        } else {
            scan(0)
        }
    }
}
