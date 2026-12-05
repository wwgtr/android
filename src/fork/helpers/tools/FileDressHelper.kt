package desu.inugram.helpers.tools

import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.view.Gravity
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.telegram.messenger.AndroidUtilities
import org.telegram.ui.ActionBar.Theme
import desu.inugram.InuConfig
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

    fun rekey(old: String, new: String) {
        pending.remove(old)?.let { pending[new] = it }
    }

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

    // entiny: one card per file, icon on the side and the name editable in place, so nothing hides behind nested dialogs
    private fun showList(fragment: BaseFragment, items: List<Dress>, send: Runnable) {
        val context = fragment.parentActivity ?: return
        val theme = fragment.resourceProvider
        val textColor = Theme.getColor(Theme.key_dialogTextBlack, theme)
        val gray = Theme.getColor(Theme.key_dialogTextGray2, theme)
        val accent = Theme.getColor(Theme.key_featuredStickers_addButton, theme)
        val fields = ArrayList<EditText>()
        var dialog: AlertDialog? = null

        val list = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(AndroidUtilities.dp(16f), AndroidUtilities.dp(4f), AndroidUtilities.dp(16f), AndroidUtilities.dp(4f))
        }
        for (dress in items) {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(AndroidUtilities.dp(10f), AndroidUtilities.dp(10f), AndroidUtilities.dp(10f), AndroidUtilities.dp(10f))
                background = Theme.createRoundRectDrawable(AndroidUtilities.dp(12f), Theme.multAlpha(textColor, 0.06f))
            }
            val icon = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = Theme.createRoundRectDrawable(AndroidUtilities.dp(10f), Theme.multAlpha(accent, 0.15f))
                val bitmap = dress.iconPath?.let { decodePreview(it) }
                if (bitmap != null) setImageBitmap(bitmap) else {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageResource(R.drawable.msg_filehq)
                    setColorFilter(accent)
                }
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: android.view.View, outline: android.graphics.Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, AndroidUtilities.dp(10f).toFloat())
                    }
                }
                setOnClickListener {
                    collect(items, fields)
                    dialog?.dismiss()
                    pickIcon(fragment, { path -> dress.iconPath = path; showList(fragment, items, send) }, { showList(fragment, items, send) })
                }
            }
            card.addView(icon, LinearLayout.LayoutParams(AndroidUtilities.dp(56f), AndroidUtilities.dp(56f)))

            val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val field = EditText(context).apply {
                setText(dress.shownName())
                setTextColor(textColor)
                setHintTextColor(gray)
                hint = dress.originalName
                textSize = 15f
                isSingleLine = true
                background = null
                setPadding(0, 0, 0, AndroidUtilities.dp(2f))
            }
            fields.add(field)
            column.addView(field)
            val hint = TextView(context).apply {
                text = LocaleController.getString(if (dress.iconPath != null) R.string.InuFileDressIconSet else R.string.InuFileDressIconHint)
                setTextColor(if (dress.iconPath != null) accent else gray)
                textSize = 12f
            }
            column.addView(hint)
            card.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = AndroidUtilities.dp(12f); rightMargin = AndroidUtilities.dp(12f) })

            if (dress.iconPath != null) {
                val clear = ImageView(context).apply {
                    setImageResource(R.drawable.msg_close)
                    setColorFilter(gray)
                    setOnClickListener {
                        collect(items, fields)
                        dress.iconPath = null
                        dialog?.dismiss()
                        showList(fragment, items, send)
                    }
                }
                card.addView(clear, LinearLayout.LayoutParams(AndroidUtilities.dp(28f), AndroidUtilities.dp(28f)))
            }
            list.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = AndroidUtilities.dp(8f) })
        }
        val scroll = ScrollView(context).apply { addView(list) }

        dialog = AlertDialog.Builder(context, theme)
            .setTitle(LocaleController.getString(R.string.InuFileDressTitle))
            .setView(scroll)
            .setPositiveButton(LocaleController.getString(R.string.Send)) { _, _ ->
                collect(items, fields)
                for (d in items) if (d.name != null || d.iconPath != null) pending[d.key] = d
                send.run()
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    private fun collect(items: List<Dress>, fields: List<EditText>) {
        items.forEachIndexed { i, d ->
            val typed = fields.getOrNull(i)?.text?.toString()?.trim().orEmpty()
            d.name = typed.takeIf { it.isNotEmpty() && it != d.originalName }
        }
    }

    private fun decodePreview(path: String): android.graphics.Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 256 || bounds.outHeight / sample > 256) sample *= 2
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    } catch (_: Throwable) {
        null
    }

    private fun pickIcon(fragment: BaseFragment, done: (String) -> Unit, cancelled: () -> Unit) {
        var picked = false
        val picker = object : PhotoAlbumPickerActivity(PhotoAlbumPickerActivity.SELECT_TYPE_QR, false, false, null) {
            override fun onFragmentDestroy() {
                super.onFragmentDestroy()
                if (!picked) AndroidUtilities.runOnUIThread { cancelled() }
            }
        }
        picker.setMaxSelectedPhotos(1, false)
        picker.setAllowSearchImages(false)
        picker.setDelegate(object : PhotoAlbumPickerActivity.PhotoAlbumPickerActivityDelegate {
            override fun didSelectPhotos(photos: ArrayList<SendMessagesHelper.SendingMediaInfo>, notify: Boolean, scheduleDate: Int) {
                val path = photos.firstOrNull()?.path ?: return
                picked = true
                AndroidUtilities.runOnUIThread({ done(path) }, 300)
            }

            override fun startPhotoSelectActivity() {}
        })
        fragment.presentFragment(picker)
    }
}
