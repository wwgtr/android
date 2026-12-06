package desu.inugram.ui.tools

import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import androidx.core.content.FileProvider
import desu.inugram.InuConfig
import java.io.File
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.MediaController
import org.telegram.ui.Components.BulletinFactory
import android.view.View
import android.widget.ImageView
import desu.inugram.helpers.tools.IntruderHelper
import desu.inugram.ui.settings.SettingsPageActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class IntruderLogActivity : SettingsPageActivity() {
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuIntruderLog)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val photos = IntruderHelper.photos()
        if (photos.isEmpty()) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuIntruderEmpty)))
            return
        }
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuIntruderLog)))
        photos.forEachIndexed { i, f ->
            items.add(UItem.asButton(ROW_BASE + i, R.drawable.msg_photos, LocaleController.formatDateTime(f.lastModified() / 1000L, true)))
        }
        items.add(UItem.asShadow(null))
        items.add(UItem.asButton(ROW_CLEAR, R.drawable.msg_delete, LocaleController.getString(R.string.InuIntruderClear)).red())
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id == ROW_CLEAR) {
            IntruderHelper.clear()
            listView?.adapter?.update(true)
            return
        }
        val file = IntruderHelper.photos().getOrNull(item.id - ROW_BASE) ?: return
        val ctx = parentActivity ?: return
        val bitmap = try { BitmapFactory.decodeFile(file.absolutePath) } catch (_: Throwable) { null } ?: return
        val image = ImageView(ctx).apply {
            setImageBitmap(bitmap)
            adjustViewBounds = true
            setPadding(AndroidUtilities.dp(16f), AndroidUtilities.dp(8f), AndroidUtilities.dp(16f), 0)
        }
        AlertDialog.Builder(ctx, resourceProvider)
            .setView(image)
            .setPositiveButton(LocaleController.getString(R.string.InuIntruderShare)) { _, _ -> share(file) }
            .setNeutralButton(LocaleController.getString(R.string.InuIntruderSave)) { _, _ -> save(file) }
            .setNegativeButton(LocaleController.getString(R.string.Delete)) { _, _ ->
                file.delete()
                listView?.adapter?.update(true)
            }
            .show()
    }

    // entiny: the provider only covers filesDir/cache, so the shot is copied there before sharing
    private fun share(file: File) {
        val ctx = parentActivity ?: return
        try {
            val dir = File(ApplicationLoader.applicationContext.filesDir, "cache").apply { mkdirs() }
            val copy = File(dir, "intruder_" + file.name)
            file.copyTo(copy, overwrite = true)
            val uri = FileProvider.getUriForFile(ctx, ApplicationLoader.getApplicationId() + ".provider", copy)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(Intent.createChooser(intent, LocaleController.getString(R.string.InuIntruderShare)))
        } catch (e: Throwable) {
            FileLog.e(e)
            BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.UnknownError)).show()
        }
    }

    private fun save(file: File) {
        Thread {
            val name = "intruder_" + file.name.substringBeforeLast('.') + ".jpg"
            val ok = try {
                val tmp = File(ApplicationLoader.applicationContext.cacheDir, name)
                file.copyTo(tmp, overwrite = true)
                val done = if (Build.VERSION.SDK_INT >= 29) {
                    MediaController.saveFileInternal(0, tmp, name) != null
                } else {
                    val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), InuConfig.DOWNLOAD_DIRECTORY.value).apply { mkdirs() }
                    val dest = File(dir, name)
                    tmp.copyTo(dest, overwrite = true)
                    MediaScannerConnection.scanFile(ApplicationLoader.applicationContext, arrayOf(dest.absolutePath), arrayOf("image/jpeg"), null)
                    true
                }
                tmp.delete()
                done
            } catch (e: Throwable) {
                FileLog.e(e)
                false
            }
            AndroidUtilities.runOnUIThread {
                val b = BulletinFactory.of(this)
                (if (ok) b.createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.InuIntruderSaved)) else b.createErrorBulletin(LocaleController.getString(R.string.UnknownError))).show()
            }
        }.start()
    }

    companion object {
        private const val ROW_BASE = 33000
        private const val ROW_CLEAR = 32999
    }
}
