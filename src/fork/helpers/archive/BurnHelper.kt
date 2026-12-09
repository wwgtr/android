package desu.inugram.helpers.archive

import android.content.Context
import org.telegram.messenger.ApplicationLoader

// entiny: "burn" deletes your own message for the other side with a normal revoke, but the id is remembered so the fork's keep path holds your local copy; the set is persisted so your copy survives a restart
object BurnHelper {
    private val prefs by lazy { ApplicationLoader.applicationContext.getSharedPreferences("inugram_burned", Context.MODE_PRIVATE) }

    private fun key(account: Int, dialogId: Long, id: Int) = "$account:$dialogId:$id"

    @JvmStatic
    fun mark(account: Int, dialogId: Long, id: Int) {
        prefs.edit().putBoolean(key(account, dialogId, id), true).apply()
    }

    @JvmStatic
    fun isBurned(account: Int, dialogId: Long, id: Int): Boolean = prefs.getBoolean(key(account, dialogId, id), false)

    @JvmStatic
    fun forget(account: Int, dialogId: Long, id: Int) {
        prefs.edit().remove(key(account, dialogId, id)).apply()
    }
}
