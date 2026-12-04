package desu.inugram.helpers.chat

import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.FileLog
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC

// entiny: deleting across every chat at once earns a floodwait, so work is chunked, paced and resumable
object MassDeleteHelper {
    private const val GAP_MS = 350L
    private const val BACKOFF_START_MS = 2_000L
    private const val BACKOFF_MAX_MS = 60_000L

    @Volatile
    private var running = false

    @Volatile
    private var cancelled = false

    data class Plan(val dialogs: List<Long>, val messages: Int)

    data class Progress(val done: Int, val total: Int, val failed: Int, val finished: Boolean)

    @JvmStatic
    fun isRunning(): Boolean = running

    @JvmStatic
    fun cancel() {
        cancelled = true
    }

    // entiny: a preview before anything is sent, because this cannot be undone
    @JvmStatic
    fun planOwnMessages(account: Int): Plan {
        val controller = MessagesController.getInstance(account) ?: return Plan(emptyList(), 0)
        val self = UserConfig.getInstance(account).clientUserId
        val dialogs = ArrayList<Long>()
        for (dialog in controller.allDialogs) {
            val id = dialog.id
            if (DialogObject.isFolderDialogId(id)) continue
            if (id == self) continue
            if (!DialogObject.isChatDialog(id)) continue
            val chat = controller.getChat(-id) ?: continue
            if (ChatObject.isChannelAndNotMegaGroup(chat)) continue
            dialogs.add(id)
        }
        return Plan(dialogs, dialogs.size)
    }

    @JvmStatic
    fun planDialogs(account: Int, onlyGroups: Boolean): Plan {
        val controller = MessagesController.getInstance(account) ?: return Plan(emptyList(), 0)
        val self = UserConfig.getInstance(account).clientUserId
        val dialogs = controller.allDialogs.mapNotNull { dialog ->
            val id = dialog.id
            when {
                DialogObject.isFolderDialogId(id) -> null
                id == self -> null
                onlyGroups && !DialogObject.isChatDialog(id) -> null
                else -> id
            }
        }
        return Plan(dialogs, dialogs.size)
    }

    @JvmStatic
    fun deleteDialogs(account: Int, dialogs: List<Long>, revoke: Boolean, onProgress: (Progress) -> Unit) {
        if (running) return
        running = true
        cancelled = false
        val controller = MessagesController.getInstance(account)
        if (controller == null) {
            running = false
            onProgress(Progress(0, 0, 0, true))
            return
        }
        var index = 0
        var failed = 0
        var backoff = BACKOFF_START_MS

        fun step() {
            if (cancelled || index >= dialogs.size) {
                running = false
                AndroidUtilities.runOnUIThread { onProgress(Progress(index, dialogs.size, failed, true)) }
                return
            }
            val dialogId = dialogs[index]
            index++
            try {
                controller.deleteDialog(dialogId, 0, revoke)
                backoff = BACKOFF_START_MS
            } catch (e: Throwable) {
                FileLog.e(e)
                failed++
            }
            AndroidUtilities.runOnUIThread { onProgress(Progress(index, dialogs.size, failed, false)) }
            AndroidUtilities.runOnUIThread({ step() }, pace(backoff))
        }
        AndroidUtilities.runOnUIThread { step() }
    }

    private fun pace(backoff: Long): Long = if (backoff > BACKOFF_START_MS) backoff else GAP_MS

    @JvmStatic
    fun deleteOwnMessagesEverywhere(account: Int, dialogs: List<Long>, onProgress: (Progress) -> Unit) {
        if (running) return
        running = true
        cancelled = false
        var index = 0
        var failed = 0

        fun step(backoff: Long) {
            if (cancelled || index >= dialogs.size) {
                running = false
                AndroidUtilities.runOnUIThread { onProgress(Progress(index, dialogs.size, failed, true)) }
                return
            }
            val dialogId = dialogs[index]
            val request = TLRPC.TL_messages_deleteHistory()
            request.peer = MessagesController.getInstance(account)?.getInputPeer(dialogId)
            request.max_id = 0
            request.just_clear = true
            request.revoke = true
            if (request.peer == null) {
                index++
                failed++
                AndroidUtilities.runOnUIThread({ step(BACKOFF_START_MS) }, GAP_MS)
                return
            }
            ConnectionsManager.getInstance(account).sendRequest(request) { _, error ->
                AndroidUtilities.runOnUIThread {
                    if (error != null && error.text?.startsWith("FLOOD_WAIT") == true) {
                        val wait = error.text.substringAfterLast('_').toLongOrNull()?.times(1000L)
                            ?: (backoff * 2).coerceAtMost(BACKOFF_MAX_MS)
                        onProgress(Progress(index, dialogs.size, failed, false))
                        AndroidUtilities.runOnUIThread({ step(wait.coerceAtMost(BACKOFF_MAX_MS)) }, wait)
                        return@runOnUIThread
                    }
                    if (error != null) failed++
                    index++
                    onProgress(Progress(index, dialogs.size, failed, false))
                    AndroidUtilities.runOnUIThread({ step(BACKOFF_START_MS) }, GAP_MS)
                }
            }
        }
        AndroidUtilities.runOnUIThread { step(BACKOFF_START_MS) }
    }
}
