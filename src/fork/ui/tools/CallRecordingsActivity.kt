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

    private val dateFormat = java.text.SimpleDateFormat("yyyy/MM/dd  HH:mm", java.util.Locale.getDefault())

    private fun peerObject(meta: org.json.JSONObject?): org.telegram.tgnet.TLObject? {
        val peer = meta?.optLong("peer") ?: return null
        val c = org.telegram.messenger.MessagesController.getInstance(currentAccount)
        return if (peer > 0) c.getUser(peer) else if (peer < 0) c.getChat(-peer) else null
    }

    private fun durationText(meta: org.json.JSONObject?): String? {
        val started = meta?.optLong("started") ?: 0L
        val ended = meta?.optLong("ended") ?: 0L
        if (started <= 0 || ended <= started) return null
        return AndroidUtilities.formatShortDuration(((ended - started) / 1000).toInt())
    }

    // entiny: each recording shows the person's photo, name, username and id, then date, length and size
    private fun row(file: File): View {
        val ctx = context!!
        val meta = CallRecorder.meta(file)
        val peer = peerObject(meta)
        val textColor = org.telegram.ui.ActionBar.Theme.getColor(org.telegram.ui.ActionBar.Theme.key_windowBackgroundWhiteBlackText, resourceProvider)
        val gray = org.telegram.ui.ActionBar.Theme.getColor(org.telegram.ui.ActionBar.Theme.key_windowBackgroundWhiteGrayText, resourceProvider)
        val layout = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(AndroidUtilities.dp(18f), AndroidUtilities.dp(10f), AndroidUtilities.dp(18f), AndroidUtilities.dp(10f))
            background = org.telegram.ui.ActionBar.Theme.getSelectorDrawable(false)
        }
        val avatar = org.telegram.ui.Components.BackupImageView(ctx).apply { setRoundRadius(AndroidUtilities.dp(24f)) }
        val drawable = org.telegram.ui.Components.AvatarDrawable()
        if (peer != null) {
            drawable.setInfo(currentAccount, peer)
            avatar.setForUserOrChat(peer, drawable)
        } else {
            drawable.setInfo(0L, meta?.optString("name")?.ifEmpty { null } ?: file.nameWithoutExtension, null)
            avatar.setImageDrawable(drawable)
        }
        layout.addView(avatar, android.widget.LinearLayout.LayoutParams(AndroidUtilities.dp(48f), AndroidUtilities.dp(48f)))
        val column = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(AndroidUtilities.dp(14f), 0, AndroidUtilities.dp(14f), 0)
        }
        val name = meta?.optString("name")?.ifEmpty { null } ?: file.nameWithoutExtension.replace('_', ' ')
        column.addView(android.widget.TextView(ctx).apply {
            text = (if (meta?.optBoolean("group") == true) "👥 " else "📞 ") + name
            setTextColor(textColor)
            textSize = 16f
            typeface = AndroidUtilities.bold()
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val idLine = listOfNotNull(
            meta?.optString("username")?.takeIf { it.isNotEmpty() }?.let { "@$it" },
            meta?.optLong("peer")?.takeIf { it != 0L }?.let { "ID " + kotlin.math.abs(it) },
        ).joinToString("  ·  ")
        if (idLine.isNotEmpty()) column.addView(android.widget.TextView(ctx).apply {
            text = idLine
            setTextColor(gray)
            textSize = 13f
            isSingleLine = true
        })
        column.addView(android.widget.TextView(ctx).apply {
            text = listOfNotNull(dateFormat.format(java.util.Date(meta?.optLong("started")?.takeIf { it > 0 } ?: file.lastModified())), durationText(meta), AndroidUtilities.formatFileSize(file.length())).joinToString("  ·  ")
            setTextColor(gray)
            textSize = 13f
            isSingleLine = true
        })
        layout.addView(column, android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        layout.addView(android.widget.ImageView(ctx).apply {
            setImageResource(R.drawable.play_mini_video)
            setColorFilter(org.telegram.ui.ActionBar.Theme.getColor(org.telegram.ui.ActionBar.Theme.key_featuredStickers_addButton, resourceProvider))
        })
        return layout
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val files = CallRecorder.recordings()
        if (files.isEmpty()) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuCallRecordingsEmpty)))
            return
        }
        items.add(UItem.asHeader(LocaleController.formatString(R.string.InuCallRecordingsCount, files.size)))
        files.forEachIndexed { i, f -> items.add(UItem.asCustom(ROW_BASE + i, row(f))) }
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
        // entiny: the player sheet opens right away instead of playing silently in the background
        val ctx = parentActivity ?: return
        AndroidUtilities.runOnUIThread({ showDialog(org.telegram.ui.Components.AudioPlayerAlert(ctx, resourceProvider)) }, 150)
    }

    private fun details(file: File): String {
        val meta = CallRecorder.meta(file)
        val peer = meta?.optLong("peer") ?: 0L
        val lines = ArrayList<String>()
        meta?.optString("name")?.takeIf { it.isNotEmpty() }?.let { lines.add(it) }
        meta?.optString("username")?.takeIf { it.isNotEmpty() }?.let { lines.add("@$it") }
        if (peer != 0L) lines.add("ID " + kotlin.math.abs(peer))
        if (peer > 0) {
            val c = org.telegram.messenger.MessagesController.getInstance(currentAccount)
            val about = c.getUserFull(peer)?.about
            if (!about.isNullOrBlank()) lines.add(about) else c.getUser(peer)?.let { c.loadFullUser(it, classGuid, false) }
        }
        durationText(meta)?.let { lines.add(it) }
        return lines.joinToString("\n")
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
            .setTitle(CallRecorder.meta(file)?.optString("name")?.ifEmpty { null } ?: file.nameWithoutExtension.replace('_', ' '))
            .setMessage(details(file))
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
                        CallRecorder.rename(file, name)
                        listView?.adapter?.update(true)
                        true
                    }
                    else -> {
                        CallRecorder.delete(file)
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
