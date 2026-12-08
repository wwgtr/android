package desu.inugram.helpers.dialogs

import desu.inugram.InuConfig
import org.telegram.messenger.ChatObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC

// entiny: virtual folders live only in memory + InuConfig state; ids >= LOCAL_FILTER_ID_BASE keep them out of every server order request
object SystemFoldersHelper {

    const val SYSTEM_FILTER_ID_BASE = 200000
    private const val EMPTY_MARK = "-"

    // entiny: new types go at the end only; the id is the base plus the position, and a moved type would land on another folder's id
    enum class Type(val flags: Int, val titleRes: Int, val infoRes: Int, val icon: String) {
        ADMINISTRATOR(MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS, R.string.InuSystemFolderAdministrator, R.string.InuSystemFolderAdministratorInfo, "\uD83D\uDC51"),
        BOTS(MessagesController.DIALOG_FILTER_FLAG_BOTS, R.string.InuSystemFolderBots, R.string.InuSystemFolderBotsInfo, "\uD83E\uDD16"),
        UNREAD(MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS or MessagesController.DIALOG_FILTER_FLAG_EXCLUDE_READ, R.string.InuSystemFolderUnread, R.string.InuSystemFolderUnreadInfo, "\u2705"),
        GROUPS(MessagesController.DIALOG_FILTER_FLAG_GROUPS, R.string.InuSystemFolderGroups, R.string.InuSystemFolderGroupsInfo, "\uD83D\uDC65"),
        CHANNELS(MessagesController.DIALOG_FILTER_FLAG_CHANNELS, R.string.InuSystemFolderChannels, R.string.InuSystemFolderChannelsInfo, "\uD83D\uDCE2"),
        CHANNEL_ADMIN(MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS, R.string.InuSystemFolderChannelAdmin, R.string.InuSystemFolderChannelAdminInfo, "\uD83D\uDCC8"),
        GROUP_ADMIN(MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS, R.string.InuSystemFolderGroupAdmin, R.string.InuSystemFolderGroupAdminInfo, "\uD83D\uDCBC"),
        SECRET(MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS, R.string.InuSystemFolderSecret, R.string.InuSystemFolderSecretInfo, "\uD83C\uDFAD"),
        USERS(MessagesController.DIALOG_FILTER_FLAG_CONTACTS or MessagesController.DIALOG_FILTER_FLAG_NON_CONTACTS, R.string.InuSystemFolderUsers, R.string.InuSystemFolderUsersInfo, "\uD83D\uDC64"),
        ALL(MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS, R.string.InuSystemFolderAll, R.string.InuSystemFolderAllInfo, "\uD83D\uDCAC");

        val id: Int get() = SYSTEM_FILTER_ID_BASE + ordinal
    }

    class Entry(val type: Type, var enabled: Boolean, var pos: Int, var name: String? = null, var icon: String? = null) {
        fun title(): String = name?.takeIf { it.isNotBlank() } ?: LocaleController.getString(type.titleRes)
        fun emoticon(): String = icon ?: type.icon
    }

    @JvmStatic
    fun isSystem(filterId: Int): Boolean = filterId >= SYSTEM_FILTER_ID_BASE && filterId < SYSTEM_FILTER_ID_BASE + Type.entries.size

    @JvmStatic
    fun isAdministratorFolder(filterId: Int): Boolean = filterId == Type.ADMINISTRATOR.id

    // entiny: the types plain filter flags cannot express get their own test in includesDialog
    @JvmStatic
    fun hasMatcher(filterId: Int): Boolean = when (Type.entries.firstOrNull { it.id == filterId }) {
        Type.ADMINISTRATOR, Type.CHANNEL_ADMIN, Type.GROUP_ADMIN, Type.SECRET -> true
        else -> false
    }

    @JvmStatic
    fun matches(account: Int, filterId: Int, dialogId: Long): Boolean {
        val type = Type.entries.firstOrNull { it.id == filterId } ?: return false
        if (type == Type.SECRET) return org.telegram.messenger.DialogObject.isEncryptedDialog(dialogId)
        if (dialogId >= 0) return false
        val chat = MessagesController.getInstance(account).getChat(-dialogId) ?: return false
        val admin = chat.creator || ChatObject.hasAdminRights(chat)
        return when (type) {
            Type.ADMINISTRATOR -> admin
            Type.CHANNEL_ADMIN -> admin && ChatObject.isChannelAndNotMegaGroup(chat)
            Type.GROUP_ADMIN -> admin && !ChatObject.isChannelAndNotMegaGroup(chat)
            else -> false
        }
    }

    @JvmStatic
    fun matchesAdministrator(account: Int, dialogId: Long): Boolean {
        if (dialogId >= 0) return false
        val chat = MessagesController.getInstance(account).getChat(-dialogId) ?: return false
        return chat.creator || ChatObject.hasAdminRights(chat)
    }

    fun entries(): MutableList<Entry> {
        val raw = InuConfig.SYSTEM_FOLDERS_STATE.value
        if (raw.isEmpty()) return Type.entries.map { Entry(it, false, -1) }.toMutableList()
        if (raw == EMPTY_MARK) return mutableListOf()
        val result = ArrayList<Entry>()
        for (part in raw.split(',')) {
            val fields = part.split(':')
            val type = Type.entries.firstOrNull { it.name == fields.getOrNull(0) } ?: continue
            if (result.any { it.type == type }) continue
            result.add(Entry(type, fields.getOrNull(1) == "1", fields.getOrNull(2)?.toIntOrNull() ?: -1, decode(fields.getOrNull(3)), decode(fields.getOrNull(4))))
        }
        return result
    }

    private fun save(list: List<Entry>) {
        InuConfig.SYSTEM_FOLDERS_STATE.value =
            if (list.isEmpty()) EMPTY_MARK else list.joinToString(",") { "${it.type.name}:${if (it.enabled) 1 else 0}:${it.pos}:${encode(it.name)}:${encode(it.icon)}" }
    }

    // entiny: names may hold commas and colons, so the custom parts are stored as url-safe base64
    private fun encode(v: String?): String = if (v.isNullOrEmpty()) "" else android.util.Base64.encodeToString(v.toByteArray(), android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING)

    private fun decode(v: String?): String? = if (v.isNullOrEmpty()) null else runCatching { String(android.util.Base64.decode(v, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING)) }.getOrNull()

    private fun entryFor(filterId: Int): Entry? = entries().firstOrNull { it.type.id == filterId }

    private fun update(filterId: Int, change: (Entry) -> Unit) {
        val list = entries()
        val entry = list.firstOrNull { it.type.id == filterId } ?: return
        change(entry)
        save(list)
        syncAll()
    }

    // entiny: a system folder opens this small editor instead of the stock one, whose save would not survive the next sync
    @JvmStatic
    fun edit(fragment: org.telegram.ui.ActionBar.BaseFragment, filter: MessagesController.DialogFilter?, refresh: Runnable): Boolean {
        if (filter == null || !isSystem(filter.id)) return false
        val context = fragment.parentActivity ?: return true
        val entry = entryFor(filter.id) ?: return true
        val labels = arrayOf<CharSequence>(
            LocaleController.getString(R.string.InuSystemFolderRename),
            LocaleController.getString(R.string.InuFolderIcon),
            LocaleController.getString(R.string.InuSystemFolderResetName),
            LocaleController.getString(R.string.FilterDeleteItem),
        )
        org.telegram.ui.ActionBar.AlertDialog.Builder(context, fragment.resourceProvider)
            .setTitle(entry.title())
            .setMessage(LocaleController.getString(entry.type.infoRes) + "\n" + LocaleController.getString(R.string.InuSystemFolderLocal))
            .setItems(labels) { _, which ->
                when (which) {
                    0 -> desu.inugram.ui.showInputDialog(fragment, LocaleController.getString(R.string.InuSystemFolderRename), LocaleController.getString(entry.type.titleRes), initialText = entry.title(), selectAll = true) { text ->
                        val t = text.trim().take(24)
                        if (t.isEmpty()) return@showInputDialog false
                        update(filter.id) { it.name = t }
                        refresh.run()
                        true
                    }
                    1 -> FolderIconPicker.pick(fragment, filter) {
                        val picked = filter.inu_emoticon
                        update(filter.id) { it.icon = picked }
                        refresh.run()
                    }
                    2 -> { update(filter.id) { it.name = null; it.icon = null }; refresh.run() }
                    else -> { delete(entry.type); refresh.run() }
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
        return true
    }

    fun delete(type: Type) {
        val list = entries()
        if (!list.removeAll { it.type == type }) return
        save(list)
        syncAll()
    }

    @JvmStatic
    fun enableFromRecommended(filterId: Int) {
        val type = Type.entries.firstOrNull { it.id == filterId } ?: return
        val list = entries().toMutableList()
        val entry = list.firstOrNull { it.type == type }
        if (entry != null) {
            entry.enabled = true
            entry.pos = -1
        } else {
            list.add(Entry(type, true, -1))
        }
        save(list)
        syncAll()
    }

    @JvmStatic
    fun injectRecommended(controller: MessagesController) {
        controller.suggestedFilters.removeAll { it.filter != null && isSystem(it.filter.id) }
        val activeIds = controller.dialogFilters.map { it.id }.toSet()
        for (type in Type.entries) {
            if (type.id in activeIds) continue
            val suggested = TLRPC.TL_dialogFilterSuggested()
            val filter = TLRPC.TL_dialogFilter()
            filter.id = type.id
            filter.title = TLRPC.TL_textWithEntities()
            filter.title.text = LocaleController.getString(type.titleRes)
            filter.flags = type.flags
            suggested.filter = filter
            suggested.description = LocaleController.getString(type.infoRes)
            controller.suggestedFilters.add(suggested)
        }
    }

    @JvmStatic
    fun onRemovedByUser(filterId: Int) {
        val type = Type.entries.firstOrNull { it.id == filterId } ?: return
        delete(type)
    }

    @JvmStatic
    fun captureOrder(account: Int) {
        val filters = MessagesController.getInstance(account).dialogFilters
        val list = entries()
        var changed = false
        for (entry in list) {
            val index = filters.indexOfFirst { it.id == entry.type.id }
            if (index >= 0 && entry.pos != index) {
                entry.pos = index
                changed = true
            }
        }
        if (changed) save(list)
    }

    @JvmStatic
    fun syncAll() {
        for (i in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            if (UserConfig.getInstance(i).isClientActivated) sync(i)
        }
    }

    @JvmStatic
    fun sync(account: Int) {
        val controller = MessagesController.getInstance(account)
        if (!controller.dialogFiltersLoaded) return
        val list = entries()
        var changed = false
        for (entry in list.filter { it.enabled }) {
            val existing = controller.dialogFiltersById.get(entry.type.id) ?: continue
            if (existing.name != entry.title() || existing.inu_emoticon != entry.emoticon()) {
                existing.name = entry.title()
                existing.inu_emoticon = entry.emoticon()
                changed = true
            }
        }
        for (type in Type.entries) {
            val existing = controller.dialogFiltersById.get(type.id) ?: continue
            if (list.any { it.type == type && it.enabled }) continue
            controller.dialogFilters.remove(existing)
            controller.dialogFiltersById.remove(type.id)
            changed = true
        }
        for (entry in list.filter { it.enabled }.sortedBy { if (it.pos < 0) Int.MAX_VALUE else it.pos }) {
            if (controller.dialogFiltersById.get(entry.type.id) != null) continue
            val filter = MessagesController.DialogFilter()
            filter.id = entry.type.id
            filter.name = entry.title()
            filter.inu_emoticon = entry.emoticon()
            filter.flags = entry.type.flags
            filter.pendingUnreadCount = -1
            filter.unreadCount = -1
            val filters = controller.dialogFilters
            filter.order = (filters.maxOfOrNull { it.order } ?: 0) + 1
            val minIndex = if (filters.firstOrNull()?.isDefault == true) 1 else 0
            val index = if (entry.pos < 0) filters.size else entry.pos.coerceIn(minIndex, filters.size)
            filters.add(index, filter)
            controller.dialogFiltersById.put(filter.id, filter)
            changed = true
        }
        var repointed = false
        for (i in controller.selectedDialogFilter.indices) {
            val current = controller.selectedDialogFilter[i] ?: continue
            if (!isSystem(current.id)) continue
            val fresh = controller.dialogFiltersById.get(current.id) ?: continue
            if (fresh !== current) {
                controller.selectedDialogFilter[i] = fresh
                repointed = true
            }
        }
        if (repointed) controller.sortDialogs(null)
        if (changed) {
            NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.dialogFiltersUpdated)
            MessagesStorage.getInstance(account).inu_recalcUnread()
        }
    }

    @JvmStatic
    fun withSystem(account: Int, base: List<MessagesController.DialogFilter>): ArrayList<MessagesController.DialogFilter> {
        val result = ArrayList(base)
        try {
            for (filter in ArrayList(MessagesController.getInstance(account).dialogFilters)) {
                if (isSystem(filter.id) && result.none { it.id == filter.id }) result.add(filter)
            }
        } catch (_: Exception) {
        }
        return result
    }
}
