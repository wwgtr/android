package desu.inugram.ui.settings

import android.view.View
import desu.inugram.SearchRegistry
import desu.inugram.helpers.DialogPicker
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.chat.AutoReactionHelper
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

// entiny: react automatically to one person inside one group, chosen by username or numeric id
class AutoReactMembersActivity : SettingsPageActivity() {
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuAutoReactMembers)

    private fun rules(): List<Triple<Long, Long, String>> = AutoReactionHelper.memberRules().mapNotNull { (key, emoji) ->
        val parts = key.split(':')
        val chat = parts.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
        val user = parts.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
        Triple(chat, user, emoji)
    }.sortedBy { it.first }

    private fun name(id: Long): String {
        val c = MessagesController.getInstance(currentAccount)
        return if (id > 0) c.getUser(id)?.let { u -> u.username?.let { "@$it" } ?: UserObject.getUserName(u) } ?: "ID $id"
        else c.getChat(-id)?.title ?: "ID $id"
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val list = rules()
        if (list.isEmpty()) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuAutoReactMembersEmpty)))
        } else {
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuAutoReactMembers)))
            list.forEachIndexed { i, (chat, user, emoji) ->
                items.add(UItem.asButton(ROW_BASE + i, "${name(user)} · ${name(chat)}", emoji))
            }
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuAutoReactMembersInfo)))
        }
        items.add(UItem.asButton(BUTTON_ADD, R.drawable.msg_add, LocaleController.getString(R.string.InuAutoReactMembersAdd)))
        items.add(UItem.asShadow(null))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id == BUTTON_ADD) {
            DialogPicker.pick(this, true) { chatId ->
                if (chatId >= 0) {
                    BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.InuAutoReactMembersNeedGroup)).show()
                    return@pick
                }
                askMember(chatId)
            }
            return
        }
        val rule = rules().getOrNull(item.id - ROW_BASE) ?: return
        AutoReactionHelper.setMember(rule.first, rule.second, null)
        listView?.adapter?.update(true)
    }

    private fun askMember(chatId: Long) {
        showInputDialog(this, LocaleController.getString(R.string.InuAutoReactMembersWho), LocaleController.getString(R.string.InuAutoReactMembersWhoHint)) { text ->
            val raw = text.trim().removePrefix("@").removePrefix("https://t.me/")
            if (raw.isEmpty()) return@showInputDialog false
            resolve(raw) { userId ->
                if (userId == null) {
                    BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.InuAutoReactMembersNotFound)).show()
                    return@resolve
                }
                AutoReactionHelper.pickEmoji(this, false) { emoji ->
                    if (emoji == null) return@pickEmoji
                    AutoReactionHelper.setMember(chatId, userId, emoji)
                    listView?.adapter?.update(true)
                }
            }
            true
        }
    }

    private fun resolve(raw: String, done: (Long?) -> Unit) {
        raw.toLongOrNull()?.let { return done(it.takeIf { id -> id > 0 }) }
        val controller = MessagesController.getInstance(currentAccount)
        (controller.getUserOrChat(raw) as? TLRPC.User)?.let { return done(it.id) }
        val request = TLRPC.TL_contacts_resolveUsername().apply { username = raw }
        ConnectionsManager.getInstance(currentAccount).sendRequest(request) { response, _ ->
            AndroidUtilities.runOnUIThread {
                val result = response as? TLRPC.TL_contacts_resolvedPeer
                if (result == null) {
                    done(null)
                } else {
                    controller.putUsers(result.users, false)
                    controller.putChats(result.chats, false)
                    done((result.peer as? TLRPC.TL_peerUser)?.user_id)
                }
            }
        }
    }

    companion object {
        private val BUTTON_ADD = InuUtils.generateId()
        private const val ROW_BASE = 36000

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "auto-reaction-members",
            titleRes = R.string.InuAutoReactMembers,
            iconRes = R.drawable.msg_reactions2,
            factory = ::AutoReactMembersActivity,
            entries = emptyList(),
        )
    }
}
