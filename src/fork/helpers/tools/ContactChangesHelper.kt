package desu.inugram.helpers.tools

import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.tgnet.tl.TL_update
import org.json.JSONArray
import org.json.JSONObject

// entiny: keeps the last name and username seen for each contact and logs what changed
object ContactChangesHelper {
    private const val MAX_LOG = 200
    private val prefs by lazy { InuPrefs.of("inugram_contact_changes") }

    data class Change(val userId: Long, val date: Long, val text: String)

    @JvmStatic
    fun onUpdate(update: Any?, account: Int) {
        if (!InuConfig.CONTACT_CHANGES.value) return
        when (update) {
            is TL_update.TL_updateUserName -> onName(update, account)
            is TL_update.TL_updateUserPhoto -> if (!update.previous) onPhoto(update.user_id, account)
        }
    }

    private fun isContact(account: Int, userId: Long): Boolean =
        MessagesController.getInstance(account).getUser(userId)?.contact == true

    private fun onName(update: TL_update.TL_updateUserName, account: Int) {
        if (!isContact(account, update.user_id)) return
        val name = listOfNotNull(update.first_name, update.last_name).joinToString(" ").trim()
        val username = update.usernames.firstOrNull { it.active }?.username.orEmpty()
        val key = "u_${update.user_id}"
        val previous = prefs.getString(key, null)
        val current = "$name|$username"
        prefs.edit().putString(key, current).apply()
        if (previous == null || previous == current) return
        val (oldName, oldUser) = previous.split('|', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        val parts = ArrayList<String>()
        if (oldName != name) parts.add(LocaleController.formatString(R.string.InuContactChangedName, oldName, name))
        if (oldUser != username) parts.add(LocaleController.formatString(R.string.InuContactChangedUsername, oldUser.ifEmpty { "—" }, username.ifEmpty { "—" }))
        if (parts.isNotEmpty()) record(account, update.user_id, parts.joinToString("\n"))
    }

    private fun onPhoto(userId: Long, account: Int) {
        if (!isContact(account, userId)) return
        record(account, userId, LocaleController.getString(R.string.InuContactChangedPhoto))
    }

    private fun record(account: Int, userId: Long, text: String) {
        val arr = try { JSONArray(prefs.getString("log", "[]")) } catch (_: Throwable) { JSONArray() }
        arr.put(JSONObject().put("u", userId).put("d", System.currentTimeMillis()).put("t", text))
        val trimmed = JSONArray()
        for (i in maxOf(0, arr.length() - MAX_LOG) until arr.length()) trimmed.put(arr.get(i))
        prefs.edit().putString("log", trimmed.toString()).apply()
        val user = MessagesController.getInstance(account).getUser(userId)
        val title = user?.let { UserObject.getUserName(it) } ?: LocaleController.getString(R.string.InuContactChanges)
        ToolsNotifier.post(ToolsNotifier.CHANNEL_TOOLS, R.string.InuToolsChannel, "contact_${userId}_${System.currentTimeMillis()}", title, text, userId, account)
    }

    fun log(): List<Change> {
        val arr = try { JSONArray(prefs.getString("log", "[]")) } catch (_: Throwable) { return emptyList() }
        val out = ArrayList<Change>()
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(Change(o.optLong("u"), o.optLong("d"), o.optString("t")))
        }
        return out
    }

    fun clear() {
        prefs.edit().putString("log", "[]").apply()
    }
}
