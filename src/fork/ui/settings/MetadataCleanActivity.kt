package desu.inugram.ui.settings

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.view.View
import desu.inugram.helpers.tools.MetadataCleanHelper
import desu.inugram.helpers.tools.MetadataCleaner
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import java.io.File

// entiny: cleans files picked from the device; the originals stay as they are and the clean copies are saved or shared from here
class MetadataCleanActivity : SettingsPageActivity() {
    private class Item(val name: String, val result: MetadataCleaner.Result)

    private val results = ArrayList<Item>()

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuMetaTitle)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        items.add(UItem.asButton(ROW_PICK, R.drawable.msg_addbot, LocaleController.getString(R.string.InuMetaPick)).accent())
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuMetaInfo)))
        if (results.isEmpty()) return
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuMetaResults)))
        results.forEachIndexed { i, it ->
            val value = if (it.result.cleaned) LocaleController.formatString(R.string.InuMetaItems, it.result.removed.distinct().size) else LocaleController.getString(R.string.InuMetaClean)
            items.add(UItem.asButton(ROW_FILE + i, R.drawable.msg_filled_data_files, it.name, value))
        }
        items.add(UItem.asButton(ROW_SAVE, R.drawable.msg_download, LocaleController.getString(R.string.InuMetaSaveAll)))
        items.add(UItem.asButton(ROW_SHARE, R.drawable.msg_share, LocaleController.getString(R.string.InuMetaShareAll)))
        items.add(UItem.asShadow(null))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when {
            item.id == ROW_PICK -> pick()
            item.id == ROW_SAVE -> MetadataCleanHelper.save(this, results.map { it.result.file }, null)
            item.id == ROW_SHARE -> MetadataCleanHelper.share(this, results.map { it.result.file })
            item.id >= ROW_FILE -> results.getOrNull(item.id - ROW_FILE)?.let { r ->
                val ctx = parentActivity ?: return
                AlertDialog.Builder(ctx, resourceProvider)
                    .setTitle(r.name)
                    .setMessage(MetadataCleanHelper.summary(r.result))
                    .setPositiveButton(LocaleController.getString(R.string.InuMetaSave)) { _, _ -> MetadataCleanHelper.save(this, listOf(r.result.file), null) }
                    .setNeutralButton(LocaleController.getString(R.string.InuMetaShare)) { _, _ -> MetadataCleanHelper.share(this, listOf(r.result.file)) }
                    .setNegativeButton(LocaleController.getString(R.string.Close), null)
                    .show()
            }
        }
    }

    private fun pick() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "*/*"
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        try {
            startActivityForResult(intent, REQ_PICK)
        } catch (e: Exception) {
            BulletinFactory.of(this).createErrorBulletin(e.message ?: "").show()
        }
    }

    override fun onActivityResultFragment(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQ_PICK || resultCode != Activity.RESULT_OK || data == null) return
        val uris = ArrayList<Uri>()
        data.clipData?.let { c -> for (i in 0 until c.itemCount) uris.add(c.getItemAt(i).uri) }
        if (uris.isEmpty()) data.data?.let { uris.add(it) }
        if (uris.isEmpty()) return
        val ctx = parentActivity ?: return
        val progress = AlertDialog(ctx, AlertDialog.ALERT_TYPE_SPINNER)
        progress.setCanCancel(false)
        progress.show()
        Utilities.globalQueue.postRunnable {
            val done = ArrayList<Item>()
            for (uri in uris) {
                try {
                    val name = displayName(uri)
                    val copy = File(MetadataCleaner.workDir(), "src_" + name)
                    ApplicationLoader.applicationContext.contentResolver.openInputStream(uri)?.use { input -> copy.outputStream().use { input.copyTo(it) } } ?: continue
                    val result = MetadataCleaner.clean(copy, name)
                    copy.delete()
                    done.add(Item(name, result))
                } catch (e: Throwable) {
                    FileLog.e(e)
                }
            }
            AndroidUtilities.runOnUIThread {
                runCatching { progress.dismiss() }
                results.addAll(0, done)
                listView?.adapter?.update(true)
                if (done.size < uris.size) BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.InuMetaFailed)).show()
            }
        }
    }

    private fun displayName(uri: Uri): String {
        val name = runCatching {
            ApplicationLoader.applicationContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        return (name ?: uri.lastPathSegment ?: "file").replace('/', '_').replace(Regex("[\\\\:*?\"<>|]"), "_")
    }

    companion object {
        private const val REQ_PICK = 7411
        private const val ROW_PICK = 1
        private const val ROW_SAVE = 2
        private const val ROW_SHARE = 3
        private const val ROW_FILE = 100
    }
}
