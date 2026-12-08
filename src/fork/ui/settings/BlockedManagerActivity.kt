package desu.inugram.ui.settings

import android.os.Bundle
import android.view.View
import desu.inugram.helpers.InuUtils
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.ProfileActivity
import java.util.Locale

// entiny: the blocked list loaded whole, searchable by name, username or id, filtered by kind, with one, all or range selection and a paced unblock
class BlockedManagerActivity : SettingsPageActivity() {

    private val users = ArrayList<TLRPC.User>()
    private val selected = LinkedHashSet<Long>()
    private var query = ""
    private var loading = true
    private var rangeMode = false
    private var rangeStart = -1
    private var busy = false

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuBlockedManager)

    override fun onFragmentCreate(): Boolean {
        page(0)
        return super.onFragmentCreate()
    }

    private fun page(offset: Int) {
        val req = TLRPC.TL_contacts_getBlocked().apply {
            this.offset = offset
            limit = 100
        }
        ConnectionsManager.getInstance(currentAccount).sendRequest(req) { response, _ ->
            AndroidUtilities.runOnUIThread {
                val res = response as? TLRPC.contacts_Blocked
                if (res == null) {
                    loading = false
                    listView?.adapter?.update(true)
                    return@runOnUIThread
                }
                val controller = MessagesController.getInstance(currentAccount)
                controller.putUsers(res.users, false)
                controller.putChats(res.chats, false)
                val byId = res.users.associateBy { it.id }
                for (b in res.blocked) {
                    val id = b.peer_id?.let { MessageObject.getPeerId(it) } ?: continue
                    val u = byId[id] ?: continue
                    if (users.none { it.id == id }) users.add(u)
                }
                if (res.blocked.size < 100 || offset + 100 >= 5_000 || isFinished) {
                    loading = false
                    listView?.adapter?.update(true)
                } else {
                    listView?.adapter?.update(true)
                    page(offset + 100)
                }
            }
        }
    }

    private fun visible(): List<TLRPC.User> {
        val q = query.trim().lowercase(Locale.getDefault()).removePrefix("@")
        return desu.inugram.helpers.chat.PeopleFilter.select(this, users).filter { u ->
            (q.isEmpty() || UserObject.getUserName(u).lowercase(Locale.getDefault()).contains(q) ||
                UserObject.getPublicUsername(u)?.lowercase(Locale.getDefault())?.contains(q) == true || u.id.toString().contains(q))
        }
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val list = visible()
        items.add(UItem.asButton(B_SEARCH, R.drawable.msg_search, LocaleController.getString(R.string.InuBlockedSearch), query.ifEmpty { "—" }))
        items.add(UItem.asButton(B_FILTER, R.drawable.msg_filled_menu_users, LocaleController.getString(R.string.InuMembersFilter), desu.inugram.helpers.chat.PeopleFilter.label(this) ?: LocaleController.getString(R.string.InuMembersAll)))
        items.add(UItem.asShadow(
            if (loading) LocaleController.formatString(R.string.InuMembersLoading, users.size)
            else LocaleController.formatString(R.string.InuMembersCount, list.size, users.size, selected.size),
        ))
        items.add(UItem.asButton(B_SELECT_ALL, R.drawable.msg_select, LocaleController.getString(R.string.InuMembersSelectAll)))
        items.add(UItem.asButton(B_RANGE, R.drawable.msg_select, if (rangeMode) LocaleController.getString(R.string.InuMembersRangeOn) else LocaleController.getString(R.string.InuMembersRange)))
        items.add(UItem.asButton(B_CLEAR, R.drawable.msg_cancel, LocaleController.getString(R.string.InuMembersClear)))
        val ids = list.map { it.id }
        val gap = desu.inugram.helpers.chat.PeopleRange.spanGap(ids, selected)
        if (gap > 0) items.add(UItem.asButton(B_SPAN, R.drawable.msg_select_between_solar, LocaleController.formatString(R.string.InuRangeSpanPeople, gap)))
        if (desu.inugram.helpers.chat.PeopleRange.canPairs(ids, selected)) items.add(UItem.asButton(B_PAIRS, R.drawable.msg_select_between_solar, LocaleController.getString(R.string.InuRangePairs)))
        if (list.isNotEmpty()) items.add(UItem.asButton(B_INVERT, R.drawable.msg_select, LocaleController.getString(R.string.InuRangeInvertAll)))
        if (selected.isNotEmpty()) {
            items.add(UItem.asButton(B_COPY, R.drawable.msg_copy, LocaleController.formatString(R.string.InuMembersCopyIds, selected.size)))
            items.add(UItem.asButton(B_UNBLOCK, R.drawable.msg_block2, LocaleController.formatString(R.string.InuBlockedUnblock, selected.size)).red())
        }
        items.add(UItem.asShadow(null))
        list.forEachIndexed { i, u -> items.add(UItem.asUserCheckbox(ROW_BASE + i, u).setChecked(selected.contains(u.id))) }
        if (list.isEmpty() && !loading) items.add(UItem.asShadow(LocaleController.getString(R.string.InuMembersNone)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (busy) return
        val list = visible()
        when (item.id) {
            B_SEARCH -> showInputDialog(this, LocaleController.getString(R.string.InuBlockedSearch), LocaleController.getString(R.string.InuBlockedSearchHint), initialText = query) { text ->
                query = text
                listView.adapter.update(true)
                true
            }
            B_FILTER -> desu.inugram.helpers.chat.PeopleFilter.showSheet(this) { listView.adapter.update(true) }
            B_SELECT_ALL -> { list.forEach { selected.add(it.id) }; listView.adapter.update(true) }
            B_CLEAR -> { selected.clear(); rangeStart = -1; listView.adapter.update(true) }
            B_RANGE -> { rangeMode = !rangeMode; rangeStart = -1; listView.adapter.update(true) }
            B_SPAN -> { desu.inugram.helpers.chat.PeopleRange.span(list.map { it.id }, selected); listView.adapter.update(true) }
            B_PAIRS -> { desu.inugram.helpers.chat.PeopleRange.pairs(list.map { it.id }, selected); listView.adapter.update(true) }
            B_INVERT -> { desu.inugram.helpers.chat.PeopleRange.invert(list.map { it.id }, selected); rangeStart = -1; listView.adapter.update(true) }
            B_COPY -> {
                AndroidUtilities.addToClipboard(selected.joinToString("\n"))
                BulletinFactory.of(this).createCopyBulletin(LocaleController.getString(R.string.InuWarpCopied)).show()
            }
            B_UNBLOCK -> unblock()
            else -> {
                val index = item.id - ROW_BASE
                val u = list.getOrNull(index) ?: return
                if (rangeMode) {
                    if (rangeStart < 0) {
                        rangeStart = index
                        selected.add(u.id)
                    } else {
                        for (i in minOf(rangeStart, index)..maxOf(rangeStart, index)) list.getOrNull(i)?.let { selected.add(it.id) }
                        rangeStart = -1
                        rangeMode = false
                    }
                } else if (!selected.remove(u.id)) {
                    selected.add(u.id)
                }
                listView.adapter.update(true)
            }
        }
    }

    override fun onLongClick(item: UItem, view: View, position: Int, x: Float, y: Float): Boolean {
        val u = visible().getOrNull(item.id - ROW_BASE) ?: return false
        presentFragment(ProfileActivity(Bundle().apply { putLong("user_id", u.id) }))
        return true
    }

    private fun unblock() {
        val controller = MessagesController.getInstance(currentAccount)
        val targets = users.filter { selected.contains(it.id) }
        if (targets.isEmpty()) return
        busy = true
        targets.forEachIndexed { i, u ->
            AndroidUtilities.runOnUIThread({
                controller.unblockPeer(u.id)
                users.remove(u)
                selected.remove(u.id)
                if (i == targets.size - 1) {
                    busy = false
                    listView?.adapter?.update(true)
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.done, LocaleController.formatString(R.string.InuBlockedUnblocked, targets.size)).show()
                }
            }, i * 400L)
        }
    }

    companion object {
        private val B_SEARCH = InuUtils.generateId()
        private val B_FILTER = InuUtils.generateId()
        private val B_SELECT_ALL = InuUtils.generateId()
        private val B_RANGE = InuUtils.generateId()
        private val B_SPAN = InuUtils.generateId()
        private val B_PAIRS = InuUtils.generateId()
        private val B_INVERT = InuUtils.generateId()
        private val B_CLEAR = InuUtils.generateId()
        private val B_COPY = InuUtils.generateId()
        private val B_UNBLOCK = InuUtils.generateId()
        private const val ROW_BASE = 1_000_000
    }
}
