package desu.inugram.ui.settings

import android.os.Bundle
import android.view.View
import desu.inugram.helpers.InuUtils
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ChatObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.DialogsActivity
import org.telegram.ui.ProfileActivity

// entiny: a member manager for groups: the whole list is paged in, filtered by kind, selected one by one, all at once or as a range, then removed, moved to another group or copied as ids
class MembersManagerActivity(private val chatId: Long) : SettingsPageActivity() {
    private class Member(val user: TLRPC.User, val admin: Boolean, val participant: org.telegram.tgnet.TLObject)

    private val members = ArrayList<Member>()
    private val selected = LinkedHashSet<Long>()
    private var loading = true
    private var rangeStart = -1
    private var rangeMode = false
    private var busy = false

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuMembersManager)

    override fun onFragmentCreate(): Boolean {
        load()
        return super.onFragmentCreate()
    }

    private fun chat(): TLRPC.Chat? = MessagesController.getInstance(currentAccount).getChat(chatId)

    private fun load() {
        val controller = MessagesController.getInstance(currentAccount)
        val chat = chat() ?: run { loading = false; return }
        if (!ChatObject.isChannel(chat)) {
            val full = controller.getChatFull(chatId)
            full?.participants?.participants?.forEach { p ->
                controller.getUser(p.user_id)?.let { members.add(Member(it, p is TLRPC.TL_chatParticipantAdmin || p is TLRPC.TL_chatParticipantCreator, p)) }
            }
            loading = false
            return
        }
        val channel = controller.getInputChannel(chatId)
        fun page(offset: Int) {
            val req = TLRPC.TL_channels_getParticipants().apply {
                this.channel = channel
                filter = TLRPC.TL_channelParticipantsRecent()
                this.offset = offset
                limit = 200
            }
            ConnectionsManager.getInstance(currentAccount).sendRequest(req) { response, _ ->
                AndroidUtilities.runOnUIThread {
                    val res = response as? TLRPC.TL_channels_channelParticipants
                    if (res == null) {
                        loading = false
                        listView?.adapter?.update(true)
                        return@runOnUIThread
                    }
                    controller.putUsers(res.users, false)
                    val users = res.users.associateBy { it.id }
                    for (p in res.participants) {
                        val uid = MessageObjectPeer.userId(p) ?: continue
                        val user = users[uid] ?: continue
                        if (members.none { it.user.id == uid }) {
                            members.add(Member(user, p is TLRPC.TL_channelParticipantAdmin || p is TLRPC.TL_channelParticipantCreator, p))
                        }
                    }
                    if (res.participants.size < 200 || offset + 200 >= 10_000 || isFinished) {
                        loading = false
                        listView?.adapter?.update(true)
                    } else {
                        listView?.adapter?.update(true)
                        page(offset + 200)
                    }
                }
            }
        }
        page(0)
    }

    // entiny: the shared people sort and filter, the same choices as in the stock member lists
    private fun visible(): List<Member> {
        val byParticipant = members.associateBy { it.participant }
        return desu.inugram.helpers.chat.PeopleFilter.select(this, members.map { it.participant }).mapNotNull { byParticipant[it] }
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val list = visible()
        items.add(UItem.asButton(B_FILTER, R.drawable.msg_filled_menu_users, LocaleController.getString(R.string.InuMembersFilter), desu.inugram.helpers.chat.PeopleFilter.label(this) ?: LocaleController.getString(R.string.InuMembersAll)))
        items.add(UItem.asShadow(
            if (loading) LocaleController.formatString(R.string.InuMembersLoading, members.size)
            else LocaleController.formatString(R.string.InuMembersCount, list.size, members.size, selected.size),
        ))
        items.add(UItem.asButton(B_SELECT_ALL, R.drawable.msg_select, LocaleController.getString(R.string.InuMembersSelectAll)))
        items.add(UItem.asButton(B_RANGE, R.drawable.msg_select, if (rangeMode) LocaleController.getString(R.string.InuMembersRangeOn) else LocaleController.getString(R.string.InuMembersRange)))
        items.add(UItem.asButton(B_CLEAR, R.drawable.msg_cancel, LocaleController.getString(R.string.InuMembersClear)))
        val ids = list.map { it.user.id }
        val gap = desu.inugram.helpers.chat.PeopleRange.spanGap(ids, selected)
        if (gap > 0) items.add(UItem.asButton(B_SPAN, R.drawable.msg_select_between_solar, LocaleController.formatString(R.string.InuRangeSpanPeople, gap)))
        if (desu.inugram.helpers.chat.PeopleRange.canPairs(ids, selected)) items.add(UItem.asButton(B_PAIRS, R.drawable.msg_select_between_solar, LocaleController.getString(R.string.InuRangePairs)))
        if (list.isNotEmpty()) items.add(UItem.asButton(B_INVERT, R.drawable.msg_select, LocaleController.getString(R.string.InuRangeInvertAll)))
        if (selected.isNotEmpty()) {
            items.add(UItem.asButton(B_COPY, R.drawable.msg_copy, LocaleController.formatString(R.string.InuMembersCopyIds, selected.size)))
            items.add(UItem.asButton(B_ADD_TO, R.drawable.msg_add, LocaleController.formatString(R.string.InuMembersAddTo, selected.size)))
            if (chat()?.let { ChatObject.canBlockUsers(it) } == true) {
                items.add(UItem.asButton(B_REMOVE, R.drawable.msg_remove, LocaleController.formatString(R.string.InuMembersRemove, selected.size)).red())
            }
        }
        items.add(UItem.asShadow(null))
        list.forEachIndexed { index, m ->
            items.add(UItem.asUserCheckbox(ROW_BASE + index, m.user).setChecked(selected.contains(m.user.id)))
        }
        if (list.isEmpty() && !loading) items.add(UItem.asShadow(LocaleController.getString(R.string.InuMembersNone)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (busy) return
        val list = visible()
        when (item.id) {
            B_FILTER -> desu.inugram.helpers.chat.PeopleFilter.showSheet(this) {
                rangeStart = -1
                listView.adapter.update(true)
            }
            B_SELECT_ALL -> { list.forEach { selected.add(it.user.id) }; listView.adapter.update(true) }
            B_CLEAR -> { selected.clear(); rangeStart = -1; listView.adapter.update(true) }
            B_RANGE -> { rangeMode = !rangeMode; rangeStart = -1; listView.adapter.update(true) }
            B_SPAN -> { desu.inugram.helpers.chat.PeopleRange.span(list.map { it.user.id }, selected); listView.adapter.update(true) }
            B_PAIRS -> { desu.inugram.helpers.chat.PeopleRange.pairs(list.map { it.user.id }, selected); listView.adapter.update(true) }
            B_INVERT -> { desu.inugram.helpers.chat.PeopleRange.invert(list.map { it.user.id }, selected); rangeStart = -1; listView.adapter.update(true) }
            B_COPY -> {
                AndroidUtilities.addToClipboard(selected.joinToString("\n"))
                BulletinFactory.of(this).createCopyBulletin(LocaleController.getString(R.string.InuWarpCopied)).show()
            }
            B_ADD_TO -> addTo()
            B_REMOVE -> confirmRemove()
            else -> {
                val index = item.id - ROW_BASE
                val member = list.getOrNull(index) ?: return
                if (rangeMode) {
                    if (rangeStart < 0) {
                        rangeStart = index
                        selected.add(member.user.id)
                    } else {
                        val from = minOf(rangeStart, index)
                        val to = maxOf(rangeStart, index)
                        for (i in from..to) list.getOrNull(i)?.let { selected.add(it.user.id) }
                        rangeStart = -1
                        rangeMode = false
                    }
                } else if (!selected.remove(member.user.id)) {
                    selected.add(member.user.id)
                }
                listView.adapter.update(true)
            }
        }
    }

    override fun onLongClick(item: UItem, view: View, position: Int, x: Float, y: Float): Boolean {
        val member = visible().getOrNull(item.id - ROW_BASE) ?: return false
        presentFragment(ProfileActivity(Bundle().apply { putLong("user_id", member.user.id) }))
        return true
    }

    private fun confirmRemove() {
        val context = parentActivity ?: return
        AlertDialog.Builder(context)
            .setTitle(LocaleController.getString(R.string.InuMembersRemoveTitle))
            .setMessage(LocaleController.formatString(R.string.InuMembersRemoveConfirm, selected.size))
            .setPositiveButton(LocaleController.getString(R.string.Delete)) { _, _ -> remove() }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    // entiny: one request every half second keeps the run under the flood limit
    private fun remove() {
        val controller = MessagesController.getInstance(currentAccount)
        val targets = members.filter { selected.contains(it.user.id) && !UserObject.isUserSelf(it.user) }
        busy = true
        targets.forEachIndexed { i, m ->
            AndroidUtilities.runOnUIThread({
                controller.deleteParticipantFromChat(chatId, m.user)
                members.remove(m)
                selected.remove(m.user.id)
                if (i == targets.size - 1) {
                    busy = false
                    listView?.adapter?.update(true)
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.done, LocaleController.formatString(R.string.InuMembersRemoved, targets.size)).show()
                }
            }, i * 500L)
        }
        if (targets.isEmpty()) busy = false
    }

    private fun addTo() {
        val targets = members.filter { selected.contains(it.user.id) && !it.user.deleted }.map { it.user }
        val args = Bundle().apply {
            putBoolean("onlySelect", true)
            putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_FORWARD)
            putBoolean("canSelectTopics", false)
        }
        val picker = DialogsActivity(args)
        picker.setDelegate { activity, dids, _, _, _, _, _, _ ->
            val target = dids.firstOrNull { it.dialogId < 0 }?.dialogId
            activity.finishFragment()
            if (target == null) return@setDelegate true
            val controller = MessagesController.getInstance(currentAccount)
            targets.forEachIndexed { i, user ->
                AndroidUtilities.runOnUIThread({
                    controller.addUserToChat(-target, user, 0, null, this, null)
                    if (i == targets.size - 1) {
                        BulletinFactory.of(this).createSimpleBulletin(R.raw.done, LocaleController.formatString(R.string.InuMembersAdded, targets.size)).show()
                    }
                }, i * 700L)
            }
            true
        }
        presentFragment(picker)
    }

    // entiny: participant objects keep the user id in different fields per type
    private object MessageObjectPeer {
        fun userId(p: TLRPC.ChannelParticipant): Long? = p.peer?.let { org.telegram.messenger.MessageObject.getPeerId(it) }?.takeIf { it > 0 }
    }

    companion object {
        private val B_FILTER = InuUtils.generateId()
        private val B_SELECT_ALL = InuUtils.generateId()
        private val B_RANGE = InuUtils.generateId()
        private val B_SPAN = InuUtils.generateId()
        private val B_PAIRS = InuUtils.generateId()
        private val B_INVERT = InuUtils.generateId()
        private val B_CLEAR = InuUtils.generateId()
        private val B_COPY = InuUtils.generateId()
        private val B_ADD_TO = InuUtils.generateId()
        private val B_REMOVE = InuUtils.generateId()
        private const val ROW_BASE = 1_000_000
    }
}
