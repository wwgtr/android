package desu.inugram.helpers.chat

import androidx.collection.LongSparseArray
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ContactsController
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import java.util.WeakHashMap

// entiny: sort and filter for every member list (members, subscribers, admins, restricted, removed); the lists the server gave are kept aside so any choice can be undone without a reload
object PeopleFilter {
    enum class Sort(val label: Int) {
        DEFAULT(R.string.InuPeopleSortDefault),
        JOIN_NEW(R.string.InuPeopleSortJoinNew),
        JOIN_OLD(R.string.InuPeopleSortJoinOld),
        LAST_SEEN(R.string.InuPeopleSortSeen),
        NAME(R.string.InuPeopleSortName),
        ACCOUNT_OLD(R.string.InuPeopleSortIdOld),
        ACCOUNT_NEW(R.string.InuPeopleSortIdNew),
    }

    enum class Filter(val label: Int) {
        ALL(R.string.InuPeopleAll),
        DELETED(R.string.InuPeopleDeleted),
        CONTACTS(R.string.InuPeopleContacts),
        MUTUAL(R.string.InuPeopleMutual),
        NOT_CONTACTS(R.string.InuPeopleNotContacts),
        BLOCKED(R.string.InuPeopleBlocked),
        PREMIUM(R.string.InuPeoplePremium),
        NON_PREMIUM(R.string.InuPeopleNonPremium),
        BOTS(R.string.InuPeopleBots),
        ADMINS(R.string.InuPeopleAdmins),
        ADMIN_BOTS(R.string.InuPeopleAdminBots),
        ONLINE(R.string.InuPeopleOnline),
        RECENT(R.string.InuPeopleRecent),
        LONG_AGO(R.string.InuPeopleLongAgo),
        NEW_JOINS(R.string.InuPeopleNewJoins),
        INVITED_BY_ME(R.string.InuPeopleInvitedByMe),
        VIA_LINK(R.string.InuPeopleViaLink),
        RESTRICTED(R.string.InuPeopleRestricted),
        VERIFIED(R.string.InuPeopleVerified),
        SCAM(R.string.InuPeopleScam),
        NO_PHOTO(R.string.InuPeopleNoPhoto),
        NO_USERNAME(R.string.InuPeopleNoUsername),
    }

    private class State {
        var sort = Sort.DEFAULT
        var filter = Filter.ALL
        var profileFilter = Filter.ALL
        var originals: List<List<TLObject>> = emptyList()
        var pool: List<TLObject> = emptyList()
    }

    private val states = WeakHashMap<Any, State>()

    private const val PROFILE_SORT_KEY = "inu_profile_member_sort"

    private fun savedProfileSort(): Sort {
        val saved = MessagesController.getGlobalMainSettings().getString(PROFILE_SORT_KEY, null)
        return Sort.values().firstOrNull { it.name == saved } ?: Sort.DEFAULT
    }

    private fun saveProfileSort(sort: Sort) {
        val editor = MessagesController.getGlobalMainSettings().edit()
        if (sort == Sort.DEFAULT) editor.remove(PROFILE_SORT_KEY) else editor.putString(PROFILE_SORT_KEY, sort.name)
        editor.apply()
    }

    // entiny: the profile's own members list keeps telegram's rows and counts and is only reordered, so nothing the stock adapters expect changes; the last choice is remembered for every group
    // entiny: lists cut down by the profile member filter; the stock adapters size the members list from these instead of the whole participant list
    private val filteredLists = java.util.Collections.synchronizedMap(java.util.IdentityHashMap<ArrayList<Int>, Boolean>())

    @JvmStatic
    fun shownCount(sortedUsers: ArrayList<Int>?, total: Int): Int =
        if (sortedUsers != null && filteredLists.containsKey(sortedUsers)) sortedUsers.size else total

    @JvmStatic
    fun sortProfileMembers(fragment: BaseFragment, sortedUsers: ArrayList<Int>, participants: ArrayList<TLRPC.ChatParticipant>) {
        val sort = states[fragment]?.sort ?: savedProfileSort()
        val filter = states[fragment]?.profileFilter ?: Filter.ALL
        if (filter == Filter.ALL) filteredLists.remove(sortedUsers)
        if (sort == Sort.DEFAULT && filter == Filter.ALL || sortedUsers.isEmpty()) return
        if (sortedUsers.any { it < 0 || it >= participants.size }) return
        val index = java.util.IdentityHashMap<TLObject, Int>()
        val objects = ArrayList<TLObject>(sortedUsers.size)
        for (i in sortedUsers) {
            val p = participants[i]
            index[p] = i
            objects.add(p)
        }
        val arranged = arrange(fragment.currentAccount, State().also { it.sort = sort; it.filter = filter }, objects)
        if (filter == Filter.ALL && arranged.size != sortedUsers.size) return
        val reordered = ArrayList<Int>(arranged.size)
        for (o in arranged) reordered.add(index[o] ?: return)
        sortedUsers.clear()
        sortedUsers.addAll(reordered)
        if (filter != Filter.ALL) filteredLists[sortedUsers] = true
    }

    private val PROFILE_FILTERS = listOf(Filter.ALL, Filter.ADMINS, Filter.BOTS, Filter.CONTACTS, Filter.MUTUAL, Filter.DELETED, Filter.PREMIUM, Filter.NON_PREMIUM)

    @JvmStatic
    fun profileFilterLabel(fragment: BaseFragment): String =
        LocaleController.getString((states[fragment]?.profileFilter ?: Filter.ALL).label)

    // entiny: the row under add members picks which loaded members the profile shows, filtered in place like the sort
    @JvmStatic
    fun showProfileFilter(fragment: org.telegram.ui.ProfileActivity) {
        val context = fragment.parentActivity ?: return
        val theme = fragment.resourceProvider
        val state = states.getOrPut(fragment) { State().also { it.sort = savedProfileSort() } }
        val builder = org.telegram.ui.ActionBar.BottomSheet.Builder(context, false, theme)
        builder.setTitle(LocaleController.getString(R.string.InuMemberFilter), false)
        val list = LinearLayout(context)
        list.orientation = LinearLayout.VERTICAL
        var sheet: org.telegram.ui.ActionBar.BottomSheet? = null
        for (f in PROFILE_FILTERS) {
            val cell = org.telegram.ui.Cells.RadioColorCell(context, theme)
            cell.setPadding(AndroidUtilities.dp(4f), 0, AndroidUtilities.dp(4f), 0)
            cell.setCheckColor(Theme.getColor(Theme.key_radioBackground, theme), Theme.getColor(Theme.key_dialogRadioBackgroundChecked, theme))
            cell.setTextAndValue(LocaleController.getString(f.label), f == state.profileFilter)
            cell.background = Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector, theme), Theme.RIPPLE_MASK_ALL)
            cell.setOnClickListener {
                state.profileFilter = f
                sheet?.dismiss()
                fragment.inu_resortMembers()
            }
            list.addView(cell)
        }
        builder.setCustomView(list)
        sheet = builder.create()
        fragment.showDialog(sheet)
    }

    @JvmStatic
    fun isActive(fragment: Any): Boolean = states[fragment]?.let { it.sort != Sort.DEFAULT || it.filter != Filter.ALL } == true

    // entiny: called after every load with the lists the screen shows; they are remembered and the current choice applied in place
    @JvmStatic
    fun onLoaded(fragment: BaseFragment, vararg lists: ArrayList<TLObject>) {
        val state = states.getOrPut(fragment) { State() }
        state.originals = lists.map { ArrayList(it) }
        state.pool = state.originals.flatten()
        applyTo(fragment, state, lists.toList())
    }

    // entiny: an item the stock code already dropped (kicked, unbanned) stays dropped: only originals still in a map come back
    @JvmStatic
    fun reapply(fragment: BaseFragment, lists: Array<ArrayList<TLObject>>, maps: Array<LongSparseArray<TLObject>>) {
        val state = states[fragment] ?: return
        state.originals = state.originals.mapIndexed { i, orig ->
            val map = maps.getOrNull(i)
            if (map == null || map.size() == 0) orig else orig.filter { map.get(peerId(it)) != null }
        }
        state.pool = state.originals.flatten()
        lists.forEachIndexed { i, list ->
            list.clear()
            state.originals.getOrNull(i)?.let { list.addAll(it) }
        }
        applyTo(fragment, state, lists.toList())
    }

    private fun applyTo(fragment: BaseFragment, state: State, lists: List<ArrayList<TLObject>>) {
        if (state.sort == Sort.DEFAULT && state.filter == Filter.ALL) return
        for (list in lists) {
            val arranged = arrange(fragment.currentAccount, state, list)
            list.clear()
            list.addAll(arranged)
        }
    }

    // entiny: for the fork's own people screens (members manager, blocked list), which keep their own lists
    @JvmStatic
    fun <T : TLObject> select(fragment: BaseFragment, objects: List<T>): List<T> {
        val state = states.getOrPut(fragment) { State() }
        state.pool = objects
        return arrange(fragment.currentAccount, state, objects)
    }

    private fun <T : TLObject> arrange(account: Int, state: State, list: List<T>): List<T> {
        val now = ConnectionsManager.getInstance(account).currentTime
        val joinWindow = now - 7 * 86400
        val kept = list.filter { matches(account, it, state.filter, now, joinWindow) }
        return when (state.sort) {
            Sort.DEFAULT -> kept
            Sort.JOIN_NEW -> kept.sortedByDescending { joinDate(it) }
            Sort.JOIN_OLD -> kept.sortedBy { joinDate(it).takeIf { d -> d > 0 } ?: Int.MAX_VALUE }
            Sort.LAST_SEEN -> kept.sortedByDescending { seen(account, it, now) }
            Sort.NAME -> kept.sortedBy { name(account, it).lowercase() }
            Sort.ACCOUNT_OLD -> kept.sortedBy { peerId(it) }
            Sort.ACCOUNT_NEW -> kept.sortedByDescending { peerId(it) }
        }
    }

    private fun matches(account: Int, o: TLObject, filter: Filter, now: Int, joinWindow: Int): Boolean {
        val id = peerId(o)
        val user = if (id > 0) MessagesController.getInstance(account).getUser(id) else null
        val me = UserConfig.getInstance(account).clientUserId
        return when (filter) {
            Filter.ALL -> true
            Filter.CONTACTS -> user != null && (user.contact || ContactsController.getInstance(account).contactsDict.containsKey(id))
            Filter.MUTUAL -> user?.mutual_contact == true
            Filter.NOT_CONTACTS -> user != null && !user.contact && !user.bot && !user.self
            Filter.BLOCKED -> MessagesController.getInstance(account).blockePeers.indexOfKey(id) >= 0
            Filter.PREMIUM -> user?.premium == true
            Filter.NON_PREMIUM -> user != null && !user.premium && !user.bot && !UserObject.isDeleted(user)
            Filter.BOTS -> user?.bot == true
            Filter.ADMINS -> isAdmin(o)
            Filter.ADMIN_BOTS -> isAdmin(o) && user?.bot == true
            Filter.ONLINE -> user != null && (user.self || (user.status?.expires ?: 0) > now)
            Filter.RECENT -> user != null && seen(account, o, now) > now - 3 * 86400
            Filter.LONG_AGO -> user != null && !user.bot && seen(account, o, now) in 1..(now - 30 * 86400)
            Filter.NEW_JOINS -> joinDate(o) > joinWindow
            Filter.INVITED_BY_ME -> inviter(o) == me && peerId(o) != me
            Filter.VIA_LINK -> (o as? TLRPC.ChannelParticipant)?.via_invite == true
            Filter.RESTRICTED -> o is TLRPC.TL_channelParticipantBanned
            Filter.VERIFIED -> user?.verified == true
            Filter.SCAM -> user != null && (user.scam || user.fake)
            Filter.DELETED -> user != null && UserObject.isDeleted(user)
            Filter.NO_PHOTO -> user != null && user.photo == null && !UserObject.isDeleted(user)
            Filter.NO_USERNAME -> user != null && UserObject.getPublicUsername(user).isNullOrEmpty() && !user.bot
        }
    }

    @JvmStatic
    fun peerId(o: TLObject): Long = when (o) {
        is TLRPC.ChannelParticipant -> MessageObject.getPeerId(o.peer)
        is TLRPC.ChatParticipant -> o.user_id
        is TLRPC.User -> o.id
        else -> 0L
    }

    private fun joinDate(o: TLObject): Int = when (o) {
        is TLRPC.ChannelParticipant -> o.date
        is TLRPC.ChatParticipant -> o.date
        else -> 0
    }

    private fun inviter(o: TLObject): Long = when (o) {
        is TLRPC.ChannelParticipant -> o.inviter_id
        is TLRPC.ChatParticipant -> o.inviter_id
        else -> 0L
    }

    private fun isAdmin(o: TLObject): Boolean =
        o is TLRPC.TL_channelParticipantAdmin || o is TLRPC.TL_channelParticipantCreator || o is TLRPC.TL_chatParticipantAdmin || o is TLRPC.TL_chatParticipantCreator

    // entiny: last seen as a unix time; hidden statuses rank by how recent telegram says they are, never as online
    private fun seen(account: Int, o: TLObject, now: Int): Int {
        val user = MessagesController.getInstance(account).getUser(peerId(o)) ?: return 0
        if (user.self) return now + 50_000
        val s = user.status ?: return 0
        return when (s) {
            is TLRPC.TL_userStatusRecently -> now - 2 * 86400
            is TLRPC.TL_userStatusLastWeek -> now - 6 * 86400
            is TLRPC.TL_userStatusLastMonth -> now - 25 * 86400
            else -> s.expires.coerceAtLeast(0)
        }
    }

    private fun name(account: Int, o: TLObject): String {
        val id = peerId(o)
        return if (id > 0) UserObject.getUserName(MessagesController.getInstance(account).getUser(id)) ?: ""
        else MessagesController.getInstance(account).getChat(-id)?.title ?: ""
    }

    // ---- ui

    private const val MENU_ID = 0x5EED

    @JvmStatic
    fun addMenu(fragment: BaseFragment, menu: org.telegram.ui.ActionBar.SimpleActionBarMenu, refresh: Runnable) {
        val item = menu.addItem(MENU_ID, R.drawable.menu_tag_filter)
        item.contentDescription = LocaleController.getString(R.string.InuPeopleTitle)
        item.setOnClickListener { showSheet(fragment, refresh) }
    }

    @JvmStatic
    fun label(fragment: Any): String? = states[fragment]?.takeIf { it.sort != Sort.DEFAULT || it.filter != Filter.ALL }?.let {
        listOfNotNull(
            it.filter.takeIf { f -> f != Filter.ALL }?.let { f -> LocaleController.getString(f.label) },
            it.sort.takeIf { s -> s != Sort.DEFAULT }?.let { s -> LocaleController.getString(s.label) },
        ).joinToString(" · ")
    }

    @JvmStatic
    fun showSheet(fragment: BaseFragment, onApply: Runnable) = showSheet(fragment, false, null, onApply)

    // entiny: sortOnly is for lists that can only be reordered in place (the profile members tab); onMore opens the full list where filters work
    fun showSheet(fragment: BaseFragment, sortOnly: Boolean, onMore: Runnable?, onApply: Runnable) {
        val context = fragment.parentActivity ?: return
        val state = states.getOrPut(fragment) { State().also { if (sortOnly) it.sort = savedProfileSort() } }
        val theme = fragment.resourceProvider
        val text = Theme.getColor(Theme.key_dialogTextBlack, theme)
        val blue = Theme.getColor(Theme.key_dialogTextBlue2, theme)
        val pad = AndroidUtilities.dp(22f)
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, AndroidUtilities.dp(4f), pad, AndroidUtilities.dp(8f))
        }
        fun header(res: Int) = TextView(context).apply {
            this.text = LocaleController.getString(res)
            setTextColor(blue)
            textSize = 15f
            typeface = AndroidUtilities.bold()
            setPadding(0, AndroidUtilities.dp(12f), 0, AndroidUtilities.dp(4f))
        }
        column.addView(header(R.string.InuPeopleSortTitle))
        val sorts = RadioGroup(context)
        Sort.values().forEachIndexed { i, s ->
            sorts.addView(RadioButton(context).apply {
                id = View.generateViewId()
                tag = i
                this.text = LocaleController.getString(s.label)
                setTextColor(text)
                isChecked = s == state.sort
            })
        }
        column.addView(sorts)
        val filters = RadioGroup(context)
        if (!sortOnly) {
            column.addView(header(R.string.InuPeopleFilterTitle))
            val account = fragment.currentAccount
            val now = ConnectionsManager.getInstance(account).currentTime
            val pool = state.pool
            Filter.values().forEachIndexed { i, f ->
                val count = if (pool.isEmpty()) -1 else pool.count { matches(account, it, f, now, now - 7 * 86400) }
                filters.addView(RadioButton(context).apply {
                    id = View.generateViewId()
                    tag = i
                    this.text = LocaleController.getString(f.label) + if (count >= 0) "  ($count)" else ""
                    setTextColor(text)
                    isChecked = f == state.filter
                })
            }
            column.addView(filters)
        }
        var dialog: AlertDialog? = null
        if (onMore != null) {
            column.addView(TextView(context).apply {
                this.text = LocaleController.getString(R.string.InuPeopleMoreFilters)
                setTextColor(blue)
                textSize = 15f
                setPadding(0, AndroidUtilities.dp(14f), 0, AndroidUtilities.dp(4f))
                setOnClickListener {
                    dialog?.dismiss()
                    onMore.run()
                }
            })
        }
        column.addView(TextView(context).apply {
            this.text = LocaleController.getString(R.string.InuPeopleNote)
            setTextColor(Theme.getColor(Theme.key_dialogTextGray2, theme))
            textSize = 12.5f
            setPadding(0, AndroidUtilities.dp(10f), 0, 0)
        })
        dialog = AlertDialog.Builder(context, theme)
            .setTitle(LocaleController.getString(if (sortOnly) R.string.InuPeopleSortTitle else R.string.InuPeopleTitle))
            .setView(ScrollView(context).apply { addView(column) })
            .setPositiveButton(LocaleController.getString(R.string.InuPeopleApply)) { _, _ ->
                state.sort = Sort.values()[(sorts.findViewById<View>(sorts.checkedRadioButtonId)?.tag as? Int) ?: 0]
                if (!sortOnly) state.filter = Filter.values()[(filters.findViewById<View>(filters.checkedRadioButtonId)?.tag as? Int) ?: 0]
                if (sortOnly) saveProfileSort(state.sort)
                onApply.run()
            }
            .setNeutralButton(LocaleController.getString(R.string.InuPeopleReset)) { _, _ ->
                state.sort = Sort.DEFAULT
                state.filter = Filter.ALL
                if (sortOnly) saveProfileSort(Sort.DEFAULT)
                onApply.run()
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }
}
