package desu.inugram.helpers.chat

import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ChatObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ChatActivity
import org.telegram.ui.ChatRightsEditActivity
import org.telegram.ui.Components.BulletinFactory
import java.lang.reflect.Modifier

// entiny: a "permissions" item on a member's message opens telegram's own rights editor for that member, chosen the way the stock members list chooses, so saving goes through the stock request
object MemberRightsHelper {

    @JvmStatic
    fun canShow(activity: ChatActivity, message: MessageObject?): Boolean {
        if (!InuConfig.MEMBER_RIGHTS_MENU.value || message == null || message.scheduled) return false
        val chat = activity.currentChat ?: return false
        if (ChatObject.isChannel(chat) && !chat.megagroup) return false
        val userId = message.fromChatId
        if (userId <= 0 || userId == UserConfig.getInstance(activity.currentAccount).clientUserId) return false
        return ChatObject.canBlockUsers(chat) || ChatObject.canAddAdmins(chat)
    }

    @JvmStatic
    fun open(activity: ChatActivity, message: MessageObject) {
        val chat = activity.currentChat ?: return
        val userId = message.fromChatId
        val mc = activity.messagesController
        val user = mc.getUser(userId) ?: return
        if (ChatObject.isChannel(chat)) {
            val req = TLRPC.TL_channels_getParticipant()
            req.channel = MessagesController.getInputChannel(chat)
            req.participant = mc.getInputPeer(userId)
            activity.connectionsManager.sendRequest(req) { response, error ->
                AndroidUtilities.runOnUIThread {
                    if (activity.parentActivity == null) return@runOnUIThread
                    val res = response as? TLRPC.TL_channels_channelParticipant
                    if (res != null) {
                        mc.putUsers(res.users, false)
                        mc.putChats(res.chats, false)
                        choose(activity, chat, user, res.participant)
                    } else if (error?.text == "USER_NOT_PARTICIPANT") {
                        notice(activity, R.string.InuRightsNotMember)
                    } else {
                        notice(activity, R.string.InuRightsLoadFailed)
                    }
                }
            }
        } else {
            val participant = mc.getChatFull(chat.id)?.participants?.participants?.firstOrNull { it.user_id == userId }
            if (participant == null) notice(activity, R.string.InuRightsNotMember) else choose(activity, chat, user, participant)
        }
    }

    private fun choose(activity: ChatActivity, chat: TLRPC.Chat, user: TLRPC.User, participant: TLObject) {
        val channelPart = participant as? TLRPC.ChannelParticipant
        val creator = participant is TLRPC.TL_channelParticipantCreator || participant is TLRPC.TL_chatParticipantCreator
        if (creator) {
            notice(activity, R.string.InuRightsOwner)
            return
        }
        val admin = participant is TLRPC.TL_channelParticipantAdmin || participant is TLRPC.TL_chatParticipantAdmin
        val canEdit = channelPart?.can_edit ?: ChatObject.canAddAdmins(chat)
        val adminRights = channelPart?.admin_rights
        val bannedRights = channelPart?.banned_rights
        val rank = channelPart?.rank ?: ""
        val canEditAdmin = !admin || canEdit
        val canPromote = ChatObject.canAddAdmins(chat) && canEditAdmin && !UserObject.isDeleted(user)
        val canRestrict = ChatObject.canBlockUsers(chat) && canEditAdmin && ChatObject.isChannel(chat) && !chat.gigagroup

        val openAdmin = Runnable { openAdmin(activity, chat, user, adminRights, rank, canPromote) }
        val openRestrict = Runnable {
            if (admin) {
                AlertDialog.Builder(activity.parentActivity ?: return@Runnable, activity.resourceProvider)
                    .setTitle(LocaleController.getString(R.string.AppName))
                    .setMessage(LocaleController.formatString(R.string.AdminWillBeRemoved, UserObject.getUserName(user)))
                    .setPositiveButton(LocaleController.getString(R.string.OK)) { _, _ -> openRestrict(activity, chat, user, adminRights, bannedRights, rank) }
                    .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                    .show()
            } else {
                openRestrict(activity, chat, user, adminRights, bannedRights, rank)
            }
        }

        val labels = ArrayList<CharSequence>()
        val icons = ArrayList<Int>()
        val actions = ArrayList<Runnable>()
        if (canRestrict) {
            labels.add(LocaleController.getString(R.string.InuRightsMember)); icons.add(R.drawable.msg_permissions); actions.add(openRestrict)
        }
        if (canPromote) {
            labels.add(LocaleController.getString(if (admin) R.string.EditAdminRights else R.string.SetAsAdmin)); icons.add(R.drawable.msg_admins); actions.add(openAdmin)
        }
        when {
            actions.size == 1 -> actions[0].run()
            actions.size > 1 -> AlertDialog.Builder(activity.parentActivity ?: return, activity.resourceProvider)
                .setTitle(UserObject.getUserName(user))
                .setItems(labels.toTypedArray(), icons.toIntArray()) { _, which -> actions.getOrNull(which)?.run() }
                .show()
            admin -> openAdmin(activity, chat, user, adminRights, rank, false)
            else -> notice(activity, R.string.InuRightsNoAccess)
        }
    }

    private fun openAdmin(activity: ChatActivity, chat: TLRPC.Chat, user: TLRPC.User, adminRights: TLRPC.TL_chatAdminRights?, rank: String, editable: Boolean) {
        activity.presentFragment(
            ChatRightsEditActivity(user.id, chat.id, adminRights, null, null, rank, ChatRightsEditActivity.TYPE_ADMIN, editable, false, null)
        )
    }

    private fun openRestrict(activity: ChatActivity, chat: TLRPC.Chat, user: TLRPC.User, adminRights: TLRPC.TL_chatAdminRights?, bannedRights: TLRPC.TL_chatBannedRights?, rank: String) {
        activity.presentFragment(
            ChatRightsEditActivity(user.id, chat.id, adminRights, defaultRights(chat), bannedRights, rank, ChatRightsEditActivity.TYPE_BANNED, true, false, null)
        )
    }

    // entiny: a copy of the group's default rights, normalised like the stock members list does, so the editor never writes into the chat's own object
    private fun defaultRights(chat: TLRPC.Chat): TLRPC.TL_chatBannedRights {
        val out = TLRPC.TL_chatBannedRights()
        val src = chat.default_banned_rights ?: return out
        for (f in TLRPC.TL_chatBannedRights::class.java.fields) {
            if (Modifier.isStatic(f.modifiers)) continue
            runCatching { f.set(out, f.get(src)) }
        }
        if (!out.send_media && out.send_docs && out.send_voices && out.send_audios && out.send_roundvideos && out.send_videos && out.send_photos) {
            out.send_photos = false
            out.send_videos = false
            out.send_roundvideos = false
            out.send_audios = false
            out.send_voices = false
            out.send_docs = false
        }
        return out
    }

    private fun notice(activity: ChatActivity, res: Int) {
        BulletinFactory.of(activity).createSimpleBulletin(R.raw.info, LocaleController.getString(res)).show()
    }
}
