package desu.inugram.helpers.tools

import android.content.Intent
import androidx.core.content.FileProvider
import desu.inugram.helpers.SharePicker
import desu.inugram.helpers.StickerDownloadHelper
import desu.inugram.helpers.media.MediaFetch
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import java.io.File

// entiny: the "clean metadata" action for a file in chat: fetch it, clean a copy, then say what was removed and offer to send, save or share the clean copy
object MetadataCleanHelper {
    @JvmStatic
    fun canClean(message: MessageObject?): Boolean {
        val doc = message?.document ?: return false
        if (message.isSticker || message.isAnimatedSticker || message.isVideoSticker || message.isAnimatedEmoji) return false
        return doc.size > 0 && doc.size < 1_500L * 1024 * 1024
    }

    @JvmStatic
    fun fromMessage(fragment: ChatActivity, message: MessageObject) {
        val doc = message.document ?: return
        MediaFetch.ensure(fragment, message) { path ->
            val name = FileLoader.getDocumentFileName(doc)?.takeIf { it.isNotBlank() } ?: File(path).name
            run(fragment, File(path), name, doc.mime_type ?: "application/octet-stream")
        }
    }

    fun run(fragment: BaseFragment, source: File, name: String, mime: String, done: ((MetadataCleaner.Result) -> Unit)? = null) {
        val context = fragment.parentActivity ?: return
        val progress = AlertDialog(context, AlertDialog.ALERT_TYPE_SPINNER)
        progress.setCanCancel(false)
        progress.show()
        Thread {
            val result = try {
                MetadataCleaner.clean(source, name)
            } catch (e: Throwable) {
                FileLog.e(e)
                null
            }
            AndroidUtilities.runOnUIThread {
                runCatching { progress.dismiss() }
                if (result == null) {
                    BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.InuMetaFailed)).show()
                    return@runOnUIThread
                }
                if (done != null) done(result) else showResult(fragment, result, mime)
            }
        }.start()
    }

    fun summary(result: MetadataCleaner.Result): String =
        if (!result.cleaned) LocaleController.getString(R.string.InuMetaNothing)
        else LocaleController.formatString(R.string.InuMetaRemoved, result.removed.distinct().joinToString("\n• ", prefix = "• "))

    private fun showResult(fragment: BaseFragment, result: MetadataCleaner.Result, mime: String) {
        val context = fragment.parentActivity ?: return
        val chat = fragment as? ChatActivity
        val labels = ArrayList<CharSequence>()
        val codes = ArrayList<Int>()
        if (chat != null) { labels.add(LocaleController.getString(R.string.InuMetaSendHere)); codes.add(0) }
        labels.add(LocaleController.getString(R.string.InuMetaSendTo)); codes.add(1)
        labels.add(LocaleController.getString(R.string.InuMetaSave)); codes.add(2)
        labels.add(LocaleController.getString(R.string.InuMetaShare)); codes.add(3)
        AlertDialog.Builder(context, fragment.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuMetaTitle))
            .setMessage(summary(result))
            .setItems(labels.toTypedArray()) { _, which ->
                when (codes[which]) {
                    0 -> chat?.let { sendHere(it, result.file, mime) }
                    1 -> SharePicker.showShareSheet(fragment, result.file, mime)
                    2 -> save(fragment, listOf(result.file), mime)
                    else -> share(fragment, listOf(result.file))
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.Close), null)
            .show()
    }

    private fun sendHere(chat: ChatActivity, file: File, mime: String) {
        SendMessagesHelper.prepareSendingDocument(
            chat.accountInstance, file.absolutePath, file.absolutePath, null, null, mime, chat.dialogId,
            null, null, null, null, null, true, 0, null, null, false,
        )
        BulletinFactory.of(chat).createSimpleBulletin(R.raw.forward, LocaleController.getString(R.string.InuMetaSent)).show()
    }

    fun save(fragment: BaseFragment, files: List<File>, mime: String?) {
        val activity = fragment.parentActivity ?: return
        if (!StickerDownloadHelper.ensureStoragePermission(activity)) return
        var left = files.size
        for (f in files) {
            MediaController.saveFile(f.absolutePath, activity, 2, f.name, mime ?: guessMime(f)) {
                if (--left == 0) BulletinFactory.of(fragment).createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.InuMetaSaved)).show()
            }
        }
    }

    fun share(fragment: BaseFragment, files: List<File>) {
        val context = fragment.parentActivity ?: return
        try {
            val authority = ApplicationLoader.getApplicationId() + ".provider"
            val uris = ArrayList(files.map { FileProvider.getUriForFile(context, authority, it) })
            val intent = if (uris.size == 1) Intent(Intent.ACTION_SEND).apply {
                type = guessMime(files[0])
                putExtra(Intent.EXTRA_STREAM, uris[0])
            } else Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(intent, LocaleController.getString(R.string.InuMetaShare)))
        } catch (e: Throwable) {
            FileLog.e(e)
            BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.InuMetaFailed)).show()
        }
    }

    fun guessMime(f: File): String =
        android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream"
}
