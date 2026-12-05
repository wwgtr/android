package desu.inugram.helpers.media

import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLoader
import org.telegram.messenger.ImageLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment

// entiny: voice tools need the file on disk; a media that is not downloaded yet is fetched on the user's tap with a progress dialog instead of the option failing
object MediaFetch {
    fun downloadable(message: MessageObject?): Boolean =
        message?.document != null && message.messageOwner?.media != null

    fun ensure(fragment: BaseFragment, message: MessageObject, ready: (String) -> Unit) {
        VoiceNoteHelper.sourcePath(message)?.let { ready(it); return }
        val context = fragment.parentActivity ?: return
        val document = message.document ?: return
        val account = message.currentAccount
        val fileName = FileLoader.getAttachFileName(document)
        val progress = AlertDialog(context, AlertDialog.ALERT_TYPE_LOADING)
        var cancelled = false
        progress.setCanCancel(true)
        progress.setOnCancelListener {
            cancelled = true
            FileLoader.getInstance(account).cancelLoadFile(document)
        }
        progress.show()
        FileLoader.getInstance(account).loadFile(document, message, FileLoader.PRIORITY_HIGH, 0)
        val started = System.currentTimeMillis()
        val poll = object : Runnable {
            override fun run() {
                if (cancelled) return
                val path = VoiceNoteHelper.sourcePath(message)
                if (path != null) {
                    runCatching { progress.dismiss() }
                    ready(path)
                    return
                }
                ImageLoader.getInstance().getFileProgress(fileName)?.let { progress.setProgress((it * 100).toInt()) }
                if (System.currentTimeMillis() - started > 10 * 60_000L) {
                    runCatching { progress.dismiss() }
                    return
                }
                AndroidUtilities.runOnUIThread(this, 300)
            }
        }
        AndroidUtilities.runOnUIThread(poll, 300)
    }
}
