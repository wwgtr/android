package desu.inugram.helpers.tools

import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import desu.inugram.InuConfig
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.ImageLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.PhotoAlbumPickerActivity
import java.io.File
import java.util.concurrent.ConcurrentHashMap

// entiny: a custom name and thumbnail per file, chosen before sending and applied when the document is built
object FileDressHelper {
    class Dress(val key: String, val originalName: String) {
        var name: String? = null
        var iconPath: String? = null
        fun shownName(): String = name ?: originalName
    }

    private val pending = ConcurrentHashMap<String, Dress>()

    private fun keyOf(path: String?, uri: Uri?): String? = uri?.toString()?.takeIf { pending.containsKey(it) } ?: path?.takeIf { pending.containsKey(it) }

    @JvmStatic
    fun has(path: String?, uri: Uri?): Boolean = pending.isNotEmpty() && keyOf(path, uri) != null

    @JvmStatic
    fun apply(document: TLRPC.TL_document?, path: String?, uri: Uri?, encrypted: Boolean) {
        if (document == null || pending.isEmpty()) return
        val key = keyOf(path, uri) ?: return
        val dress = pending.remove(key) ?: return
        try {
            dress.name?.trim()?.takeIf { it.isNotEmpty() }?.let { wanted ->
                val attr = document.attributes.firstOrNull { it is TLRPC.TL_documentAttributeFilename } as? TLRPC.TL_documentAttributeFilename
                val ext = dress.originalName.substringAfterLast('.', "")
                val finalName = if (!wanted.contains('.') && ext.isNotEmpty()) "$wanted.$ext" else wanted
                if (attr != null) attr.file_name = finalName else document.attributes.add(TLRPC.TL_documentAttributeFilename().apply { file_name = finalName })
            }
            dress.iconPath?.let { iconPath ->
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(iconPath, options)
                var sample = 1
                while (options.outWidth / sample > 640 || options.outHeight / sample > 640) sample *= 2
                val bitmap = BitmapFactory.decodeFile(iconPath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@let
                val thumb = ImageLoader.scaleAndSaveImage(bitmap, 320f, 320f, 80, encrypted)
                bitmap.recycle()
                if (thumb != null) {
                    document.thumbs.clear()
                    document.thumbs.add(thumb)
                    document.flags = document.flags or 1
                }
            }
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    private fun displayName(path: String?, uri: Uri?): String {
        if (uri != null) {
            try {
                ApplicationLoader.applicationContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0)?.let { return it }
                }
            } catch (_: Throwable) {
            }
            return uri.lastPathSegment ?: "file"
        }
        return path?.let { File(it).name } ?: "file"
    }

    // entiny: returns false when the feature is off so the caller sends right away
    @JvmStatic
    fun prompt(fragment: BaseFragment?, paths: List<String>?, uris: List<Uri>?, send: Runnable): Boolean {
        if (!InuConfig.FILE_DRESS.value || fragment?.parentActivity == null) return false
        val items = ArrayList<Dress>()
        paths?.forEach { items.add(Dress(it, displayName(it, null))) }
        uris?.forEach { items.add(Dress(it.toString(), displayName(null, it))) }
        if (items.isEmpty()) return false
        showList(fragment, items, send)
        return true
    }

    private fun showList(fragment: BaseFragment, items: List<Dress>, send: Runnable) {
        val context = fragment.parentActivity ?: return
        val labels = items.map { d -> (if (d.iconPath != null) "🖼 " else "📄 ") + d.shownName() }.toTypedArray<CharSequence>()
        AlertDialog.Builder(context, fragment.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuFileDressTitle))
            .setItems(labels) { _, which -> showOptions(fragment, items, which, send) }
            .setPositiveButton(LocaleController.getString(R.string.Send)) { _, _ ->
                for (d in items) if (d.name != null || d.iconPath != null) pending[d.key] = d
                send.run()
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    private fun showOptions(fragment: BaseFragment, items: List<Dress>, index: Int, send: Runnable) {
        val context = fragment.parentActivity ?: return
        val dress = items[index]
        val options = arrayListOf<CharSequence>(
            LocaleController.getString(R.string.InuFileDressRename),
            LocaleController.getString(R.string.InuFileDressIcon),
        )
        if (dress.iconPath != null || dress.name != null) options.add(LocaleController.getString(R.string.InuFileDressReset))
        AlertDialog.Builder(context, fragment.resourceProvider)
            .setTitle(dress.shownName())
            .setItems(options.toTypedArray()) { _, which ->
                when (which) {
                    0 -> showInputDialog(fragment, LocaleController.getString(R.string.InuFileDressRename), null, dress.shownName(), selectAll = true) { text ->
                        dress.name = text.trim().takeIf { it.isNotEmpty() && it != dress.originalName }
                        showList(fragment, items, send)
                        true
                    }
                    1 -> pickIcon(fragment) { path ->
                        dress.iconPath = path
                        showList(fragment, items, send)
                    }
                    else -> {
                        dress.name = null
                        dress.iconPath = null
                        showList(fragment, items, send)
                    }
                }
            }
            .setOnCancelListener { showList(fragment, items, send) }
            .show()
    }

    private fun pickIcon(fragment: BaseFragment, done: (String) -> Unit) {
        val picker = PhotoAlbumPickerActivity(PhotoAlbumPickerActivity.SELECT_TYPE_QR, false, false, null)
        picker.setMaxSelectedPhotos(1, false)
        picker.setAllowSearchImages(false)
        picker.setDelegate(object : PhotoAlbumPickerActivity.PhotoAlbumPickerActivityDelegate {
            override fun didSelectPhotos(photos: ArrayList<SendMessagesHelper.SendingMediaInfo>, notify: Boolean, scheduleDate: Int) {
                photos.firstOrNull()?.path?.let(done)
            }

            override fun startPhotoSelectActivity() {}
        })
        fragment.presentFragment(picker)
    }

}
