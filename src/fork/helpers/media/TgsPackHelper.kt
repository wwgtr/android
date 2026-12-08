package desu.inugram.helpers.media

import desu.inugram.ui.showInputDialog
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import java.io.File
import java.util.Locale

// entiny: a .tgs or .svg goes straight into the user's own sticker pack through the sticker api, so nothing depends on where the stickers bot conversation stands (sending a file while the bot waits for a title is what makes it answer "the title is unacceptable")
object TgsPackHelper {
    private const val TITLE_MAX = 64

    @JvmStatic
    fun canAdd(message: MessageObject?): Boolean {
        val doc = message?.document ?: return false
        val name = FileLoader.getDocumentFileName(doc)?.lowercase(Locale.US) ?: ""
        return doc.mime_type == "application/x-tgsticker" || name.endsWith(".tgs") || SvgToTgs.isSvgMessage(message)
    }

    @JvmStatic
    fun start(fragment: ChatActivity, message: MessageObject) {
        val svg = SvgToTgs.isSvgMessage(message)
        MediaFetch.ensure(fragment, message) { path ->
            Thread {
                val result = try {
                    val source = if (svg) SvgToTgs.convert(File(path).readText()) else File(path)
                    if (source == null) TgsFixer.Result(null, emptyList(), listOf("svg"), false) else TgsFixer.fix(source)
                } catch (e: Throwable) {
                    FileLog.e(e)
                    TgsFixer.Result(null, emptyList(), listOf("read"), false)
                }
                AndroidUtilities.runOnUIThread {
                    val file = result.file
                    if (file == null) {
                        showProblems(fragment, result.problems)
                        return@runOnUIThread
                    }
                    if (result.changed) {
                        BulletinFactory.of(fragment).createSimpleBulletin(R.raw.info, LocaleController.formatString(R.string.InuTgsFixed, describe(result.fixes))).show()
                    }
                    askEmoji(fragment, file)
                }
            }.start()
        }
    }

    // entiny: the error names are short codes; this turns them into words the user can act on
    private fun describe(codes: List<String>): String = codes.joinToString("، ") { code ->
        LocaleController.getString(
            when (code) {
                "gzip" -> R.string.InuTgsGzip
                "tgs" -> R.string.InuTgsMarker
                "fps" -> R.string.InuTgsFps
                "duration" -> R.string.InuTgsDuration
                "size" -> R.string.InuTgsSize
                "bytes" -> R.string.InuTgsBytes
                "3d" -> R.string.InuTgs3d
                "orient", "stretch", "remap", "expressions", "effects" -> R.string.InuTgsForbiddenFixed
                "image", "solid" -> R.string.InuTgsImage
                "text" -> R.string.InuTgsText
                "masks" -> R.string.InuTgsMasks
                "star", "merge", "gradient", "repeater" -> R.string.InuTgsShapes
                "json" -> R.string.InuTgsJson
                "svg" -> R.string.InuSvgToTgsFailed
                else -> R.string.InuTgsRead
            },
        )
    }

    private fun showProblems(fragment: ChatActivity, problems: List<String>) {
        val context = fragment.parentActivity ?: return
        AlertDialog.Builder(context, fragment.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuTgsCannot))
            .setMessage(describe(problems.distinct()))
            .setPositiveButton(LocaleController.getString(R.string.OK), null)
            .show()
    }

    private fun askEmoji(fragment: ChatActivity, file: File) {
        showInputDialog(fragment, LocaleController.getString(R.string.InuTgsEmoji), LocaleController.getString(R.string.InuTgsEmojiHint), "😀") { text ->
            val emoji = text.trim().ifEmpty { "😀" }
            pickPack(fragment, file, emoji)
            true
        }
    }

    private fun pickPack(fragment: ChatActivity, file: File, emoji: String) {
        val context = fragment.parentActivity ?: return
        val account = fragment.currentAccount
        val progress = AlertDialog(context, AlertDialog.ALERT_TYPE_SPINNER)
        progress.showDelayed(300)
        val req = TLRPC.TL_messages_getMyStickers().apply { limit = 100 }
        ConnectionsManager.getInstance(account).sendRequest(req) { response, _ ->
            AndroidUtilities.runOnUIThread {
                progress.dismiss()
                val sets = (response as? TLRPC.TL_messages_myStickers)?.sets?.mapNotNull { it.set }.orEmpty()
                val names = ArrayList<CharSequence>()
                names.add(LocaleController.getString(R.string.InuTgsNewPack))
                sets.forEach { names.add(it.title) }
                AlertDialog.Builder(context, fragment.resourceProvider)
                    .setTitle(LocaleController.getString(R.string.InuTgsAddToPack))
                    .setItems(names.toTypedArray()) { _, which ->
                        if (which == 0) askTitle(fragment, file, emoji) else upload(fragment, file, emoji, sets[which - 1], null)
                    }
                    .show()
            }
        }
    }

    private fun askTitle(fragment: ChatActivity, file: File, emoji: String) {
        showInputDialog(fragment, LocaleController.getString(R.string.InuTgsPackTitle), LocaleController.getString(R.string.InuTgsPackTitleHint)) { text ->
            val title = text.trim()
            if (title.isEmpty() || title.length > TITLE_MAX) {
                BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.InuTgsTitleInvalid)).show()
                false
            } else {
                upload(fragment, file, emoji, null, title)
                true
            }
        }
    }

    private fun upload(fragment: ChatActivity, file: File, emoji: String, set: TLRPC.StickerSet?, title: String?) {
        val context = fragment.parentActivity ?: return
        val account = fragment.currentAccount
        val progress = AlertDialog(context, AlertDialog.ALERT_TYPE_SPINNER)
        progress.setCanCancel(false)
        progress.show()
        FileLoader.getInstance(account).uploadFile(file.absolutePath) { input ->
            if (input == null) {
                AndroidUtilities.runOnUIThread {
                    progress.dismiss()
                    error(fragment, "UPLOAD")
                }
                return@uploadFile
            }
            val media = TLRPC.TL_inputMediaUploadedDocument().apply {
                this.file = input
                mime_type = "application/x-tgsticker"
                attributes.add(TLRPC.TL_documentAttributeSticker().apply {
                    alt = emoji
                    stickerset = TLRPC.TL_inputStickerSetEmpty()
                })
                attributes.add(TLRPC.TL_documentAttributeFilename().apply { file_name = "sticker.tgs" })
            }
            val req = TLRPC.TL_messages_uploadMedia().apply {
                peer = TLRPC.TL_inputPeerSelf()
                this.media = media
            }
            ConnectionsManager.getInstance(account).sendRequest(req, { response, err ->
                AndroidUtilities.runOnUIThread {
                    val document = (response as? TLRPC.TL_messageMediaDocument)?.document
                    if (document == null) {
                        progress.dismiss()
                        error(fragment, err?.text)
                        return@runOnUIThread
                    }
                    finish(fragment, progress, document, emoji, set, title)
                }
            }, ConnectionsManager.RequestFlagFailOnServerErrors)
        }
    }

    private fun finish(fragment: ChatActivity, progress: AlertDialog, document: TLRPC.Document, emoji: String, set: TLRPC.StickerSet?, title: String?) {
        val account = fragment.currentAccount
        val item = MediaDataController.getInputStickerSetItem(document, emoji)
        val req: org.telegram.tgnet.TLObject = if (set != null) {
            TLRPC.TL_stickers_addStickerToSet().apply {
                stickerset = MediaDataController.getInputStickerSet(set)
                sticker = item
            }
        } else {
            TLRPC.TL_stickers_createStickerSet().apply {
                user_id = TLRPC.TL_inputUserSelf()
                this.title = title
                short_name = ""
                stickers.add(item)
            }
        }
        ConnectionsManager.getInstance(account).sendRequest(req) { response, err ->
            AndroidUtilities.runOnUIThread {
                progress.dismiss()
                val result = response as? TLRPC.TL_messages_stickerSet
                if (result == null) {
                    error(fragment, err?.text)
                    return@runOnUIThread
                }
                val data = MediaDataController.getInstance(account)
                data.putStickerSet(result)
                if (!data.isStickerPackInstalled(result.set.id)) data.toggleStickerSet(null, result, 2, null, false, false)
                NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.customStickerCreated, false, result, document, null, set != null)
                BulletinFactory.of(fragment).createSimpleBulletin(R.raw.done, LocaleController.formatString(R.string.InuTgsAdded, result.set.title)).show()
            }
        }
    }

    private fun error(fragment: ChatActivity, code: String?) {
        val text = when {
            code == null -> LocaleController.getString(R.string.InuTgsFailed)
            code.startsWith("STICKER_TGS") || code == "STICKER_FILE_INVALID" || code == "STICKER_INVALID" -> LocaleController.getString(R.string.InuTgsServerInvalid)
            code.contains("TITLE") -> LocaleController.getString(R.string.InuTgsTitleInvalid)
            code == "STICKERS_TOO_MUCH" -> LocaleController.getString(R.string.InuTgsTooMuch)
            code == "STICKER_EMOJI_INVALID" || code == "EMOJI_INVALID" -> LocaleController.getString(R.string.InuTgsEmojiInvalid)
            else -> LocaleController.getString(R.string.InuTgsFailed) + " (" + code + ")"
        }
        BulletinFactory.of(fragment).createErrorBulletin(text).show()
    }
}
