package desu.inugram.ui.tools

import desu.inugram.helpers.media.VoiceNoteHelper
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.MessageObject
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC
import android.content.Intent
import android.view.View
import androidx.core.content.FileProvider
import desu.inugram.helpers.calls.CallRecorder
import desu.inugram.ui.settings.SettingsPageActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import java.io.File

class CallRecordingsActivity : SettingsPageActivity() {
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuCallRecordings)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val files = CallRecorder.recordings()
        if (files.isEmpty()) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuCallRecordingsEmpty)))
            return
        }
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuCallRecordings)))
        files.forEachIndexed { i, f ->
            val title = f.nameWithoutExtension.replace('_', ' ')
            items.add(UItem.asButton(ROW_BASE + i, R.drawable.msg_voicechat, title, AndroidUtilities.formatFileSize(f.length())))
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuCallRecordingsInfo)))
    }

    private fun uri(file: File) = FileProvider.getUriForFile(ApplicationLoader.applicationContext, ApplicationLoader.getApplicationId() + ".provider", file)

    // entiny: a recording is wrapped in a local music message, so it plays in telegram's own player with the whole list as a playlist
    private fun messageFor(file: File, index: Int): MessageObject {
        val message = TLRPC.TL_message()
        message.out = true
        message.id = -(1_000_000 + index)
        message.peer_id = TLRPC.TL_peerUser()
        message.from_id = TLRPC.TL_peerUser()
        message.peer_id.user_id = UserConfig.getInstance(currentAccount).getClientUserId()
        message.from_id.user_id = message.peer_id.user_id
        message.date = (file.lastModified() / 1000).toInt()
        message.message = ""
        message.attachPath = file.absolutePath
        message.media = TLRPC.TL_messageMediaDocument()
        message.media.flags = message.media.flags or 3
        message.media.document = TLRPC.TL_document()
        message.flags = message.flags or TLRPC.MESSAGE_FLAG_HAS_MEDIA or TLRPC.MESSAGE_FLAG_HAS_FROM_ID
        val doc = message.media.document
        doc.file_reference = ByteArray(0)
        doc.date = message.date
        doc.mime_type = "audio/mp4"
        doc.size = file.length()
        val audio = TLRPC.TL_documentAttributeAudio()
        audio.title = file.nameWithoutExtension.replace('_', ' ')
        audio.performer = LocaleController.getString(R.string.InuCallRecordings)
        audio.flags = audio.flags or 3
        doc.attributes.add(audio)
        doc.attributes.add(TLRPC.TL_documentAttributeFilename().apply { file_name = file.name })
        return MessageObject(currentAccount, message, false, true)
    }

    private fun play(index: Int) {
        val files = CallRecorder.recordings()
        val list = ArrayList<MessageObject>()
        files.forEachIndexed { i, f -> list.add(messageFor(f, i)) }
        val current = list.getOrNull(index) ?: return
        MediaController.getInstance().setPlaylist(list, current, 0)
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        val index = item.id - ROW_BASE
        val file = CallRecorder.recordings().getOrNull(index) ?: return
        val ctx = parentActivity ?: return
        val options = arrayOf<CharSequence>(
            LocaleController.getString(R.string.InuCallRecordingPlay),
            LocaleController.getString(R.string.InuVoiceSendTo),
            LocaleController.getString(R.string.InuVoiceShareAsVoice),
            LocaleController.getString(R.string.InuCallRecordingShare),
            LocaleController.getString(R.string.InuCallRecordingSave),
            LocaleController.getString(R.string.InuCallRecordingRename),
            LocaleController.getString(R.string.Delete),
        )
        AlertDialog.Builder(ctx, resourceProvider)
            .setTitle(file.nameWithoutExtension.replace('_', ' '))
            .setItems(options) { _, which ->
                when (which) {
                    0 -> play(index)
                    1 -> VoiceNoteHelper.run(this, file.absolutePath, 0, 0, 1f) { VoiceNoteHelper.pickChats(this, it) }
                    2 -> VoiceNoteHelper.run(this, file.absolutePath, 0, 0, 1f) { VoiceNoteHelper.share(ctx, it.file) }
                    3 -> runCatching {
                        val send = Intent(Intent.ACTION_SEND).setType("audio/mp4").putExtra(Intent.EXTRA_STREAM, uri(file)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        ctx.startActivity(Intent.createChooser(send, LocaleController.getString(R.string.InuCallRecordingShare)))
                    }
                    4 -> MediaController.saveFile(file.absolutePath, ctx, 3, file.name, "audio/mp4") { _ ->
                        AndroidUtilities.runOnUIThread {
                            BulletinFactory.of(this).createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.InuCallRecordingSaved)).show()
                        }
                    }
                    5 -> showInputDialog(this, LocaleController.getString(R.string.InuCallRecordingRename), null, file.nameWithoutExtension) { text ->
                        val name = text.trim().replace(Regex("[\\\\/:*?\"<>|]"), "").ifEmpty { return@showInputDialog false }
                        file.renameTo(File(file.parentFile, "$name.m4a"))
                        listView?.adapter?.update(true)
                        true
                    }
                    else -> {
                        file.delete()
                        listView?.adapter?.update(true)
                    }
                }
            }
            .show()
    }

    companion object {
        private const val ROW_BASE = 37000
    }
}
