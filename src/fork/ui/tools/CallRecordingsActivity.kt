package desu.inugram.ui.tools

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

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        val file = CallRecorder.recordings().getOrNull(item.id - ROW_BASE) ?: return
        val ctx = parentActivity ?: return
        val options = arrayOf<CharSequence>(
            LocaleController.getString(R.string.InuCallRecordingPlay),
            LocaleController.getString(R.string.InuCallRecordingShare),
            LocaleController.getString(R.string.InuCallRecordingSave),
            LocaleController.getString(R.string.Delete),
        )
        AlertDialog.Builder(ctx, resourceProvider)
            .setTitle(file.nameWithoutExtension.replace('_', ' '))
            .setItems(options) { _, which ->
                when (which) {
                    0 -> runCatching {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri(file), "audio/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    }
                    1 -> runCatching {
                        val send = Intent(Intent.ACTION_SEND).setType("audio/mp4").putExtra(Intent.EXTRA_STREAM, uri(file)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        ctx.startActivity(Intent.createChooser(send, LocaleController.getString(R.string.InuCallRecordingShare)))
                    }
                    2 -> MediaController.saveFile(file.absolutePath, ctx, 3, file.name, "audio/mp4") { _ ->
                        AndroidUtilities.runOnUIThread {
                            BulletinFactory.of(this).createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.InuCallRecordingSaved)).show()
                        }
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
