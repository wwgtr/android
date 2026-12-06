package desu.inugram.helpers.security

import androidx.core.content.edit
import desu.inugram.helpers.InuPrefs
import desu.inugram.helpers.archive.ArchiveCache
import java.util.concurrent.atomic.AtomicInteger
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DialogObject
import org.telegram.messenger.FileLog
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig

object DuressHelper {
    private const val SERVICE_DIALOG = 777000L

    private val prefs by lazy {
        InuPrefs.of("inugram_duress")
    }

    @Volatile
    private var targetsCache: Map<Int, Set<Long>>? = null

    @Volatile
    private var active = false

    private val purging = Array(UserConfig.MAX_ACCOUNT_COUNT) { HashSet<Long>() }

    fun hasCode(): Boolean = prefs.contains("codeHash") && prefs.contains("codeSalt")

    fun setCode(code: String) {
        SecretHash.store(prefs, "codeHash", "codeSalt", code.trim())
    }

    fun removeCode() {
        prefs.edit {
            remove("codeHash")
            remove("codeSalt")
        }
    }

    @JvmStatic
    fun matches(code: String): Boolean =
        hasCode() && SecretHash.verify(prefs, "codeHash", "codeSalt", code.trim())

    var revoke: Boolean
        get() = prefs.getBoolean("revoke", false)
        set(value) = prefs.edit { putBoolean("revoke", value) }

    var wipeArchive: Boolean
        get() = prefs.getBoolean("wipeArchive", true)
        set(value) = prefs.edit { putBoolean("wipeArchive", value) }

    var wipeDrafts: Boolean
        get() = prefs.getBoolean("wipeDrafts", true)
        set(value) = prefs.edit { putBoolean("wipeDrafts", value) }

    var wipeTopPeers: Boolean
        get() = prefs.getBoolean("wipeTopPeers", true)
        set(value) = prefs.edit { putBoolean("wipeTopPeers", value) }

    fun getTargets(account: Int): Set<Long> {
        val cache = targetsCache ?: loadAll().also { targetsCache = it }
        return cache[account] ?: emptySet()
    }

    private fun loadAll(): Map<Int, Set<Long>> {
        val map = HashMap<Int, Set<Long>>()
        for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            val stored = prefs.getStringSet("targets$a", null) ?: continue
            map[a] = stored.mapNotNull { it.toLongOrNull() }.toHashSet()
        }
        return map
    }

    fun setTargets(account: Int, ids: Collection<Long>) {
        prefs.edit { putStringSet("targets$account", ids.map(Long::toString).toHashSet()) }
        targetsCache = null
    }

    fun isArmed(): Boolean =
        hasCode() && (0 until UserConfig.MAX_ACCOUNT_COUNT).any {
            UserConfig.getInstance(it).isClientActivated && eligible(it).isNotEmpty()
        }

    @JvmStatic
    fun isActive(): Boolean = active

    @JvmStatic
    fun isPurging(account: Int, dialogId: Long): Boolean {
        if (!active) return false
        return synchronized(purging) { purging[account].contains(dialogId) }
    }

    // entiny: never target Telegram service notifications (777000) or a folder row
    private fun eligible(account: Int): Set<Long> =
        getTargets(account).filterTo(HashSet()) {
            it != SERVICE_DIALOG && !DialogObject.isFolderDialogId(it)
        }

    @JvmStatic
    fun trigger() {
        val snapshot = HashMap<Int, Set<Long>>()
        for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            if (!UserConfig.getInstance(a).isClientActivated) continue
            val ids = eligible(a)
            if (ids.isNotEmpty()) snapshot[a] = ids
        }
        if (snapshot.isEmpty()) return
        arm(snapshot)
        run(snapshot)
    }

    // entiny: the marker is committed before the first chat is touched, so a kill mid-wipe resumes on the next launch
    private fun arm(snapshot: Map<Int, Set<Long>>) {
        prefs.edit(commit = true) {
            putBoolean("pending", true)
            for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
                val ids = snapshot[a]
                if (ids.isNullOrEmpty()) remove("pending$a") else putStringSet("pending$a", ids.map(Long::toString).toHashSet())
            }
        }
        markPurging(snapshot)
    }

    private fun markPurging(snapshot: Map<Int, Set<Long>>) {
        synchronized(purging) {
            for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
                purging[a].clear()
                snapshot[a]?.let { purging[a].addAll(it) }
            }
        }
        active = true
    }

    @JvmStatic
    fun resumeIfPending() {
        if (!prefs.getBoolean("pending", false)) return
        val snapshot = HashMap<Int, Set<Long>>()
        for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            val stored = prefs.getStringSet("pending$a", null) ?: continue
            val ids = stored.mapNotNull { it.toLongOrNull() }.toHashSet()
            if (ids.isNotEmpty()) snapshot[a] = ids
        }
        if (snapshot.isEmpty()) {
            disarm()
            return
        }
        markPurging(snapshot)
        run(snapshot)
    }

    private fun run(snapshot: Map<Int, Set<Long>>) {
        val revokeTargets = revoke
        AndroidUtilities.runOnUIThread {
            for ((account, ids) in snapshot) {
                val controller = MessagesController.getInstance(account)
                if (controller == null) continue
                for (id in ids) {
                    try {
                        controller.deleteDialog(id, 0, revokeTargets)
                    } catch (e: Throwable) {
                        FileLog.e(e)
                    }
                }
                val media = MediaDataController.getInstance(account)
                if (media != null) {
                    try {
                        if (wipeDrafts) media.clearAllDrafts(false)
                        if (wipeTopPeers) media.clearTopPeers()
                    } catch (e: Throwable) {
                        FileLog.e(e)
                    }
                }
            }
            clearArchives(snapshot)
        }
    }

    // entiny: the archive clears ride the same storage queue as the dialog deletes, so they land after them
    private fun clearArchives(snapshot: Map<Int, Set<Long>>) {
        if (!wipeArchive) {
            disarm()
            return
        }
        val remaining = AtomicInteger(snapshot.size * 2)
        val onDone: (Boolean) -> Unit = {
            if (remaining.decrementAndGet() <= 0) disarm()
        }
        for ((account, ids) in snapshot) {
            ArchiveCache.clearCache(account, ids, false, onDone)
            ArchiveCache.clearEditHistory(account, ids, onDone)
        }
    }

    private fun disarm() {
        prefs.edit(commit = true) {
            remove("pending")
            for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) remove("pending$a")
        }
        active = false
        synchronized(purging) {
            for (set in purging) set.clear()
        }
    }
}
