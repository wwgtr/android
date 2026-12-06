package desu.inugram.ui.settings

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.View
import desu.inugram.helpers.uploader.UploaderHelper
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import java.io.ByteArrayOutputStream
import java.net.URLDecoder

// entiny: the last stop before an upload: the link, a file name whose extension stays fixed, and an optional icon
class UploaderComposeActivity(
    private var url: String,
    private val target: Long,
    private val targetTitle: String,
) : SettingsPageActivity() {
    private var baseName: String = ""
    private var thumb: ByteArray? = null
    private var sending = false

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuUploaderCompose)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuUploaderComposeFile)))
        items.add(UItem.asButton(ROW_LINK, R.drawable.msg_link, LocaleController.getString(R.string.InuUploaderComposeLink), shortUrl()))
        items.add(UItem.asButton(ROW_NAME, R.drawable.msg_edit, LocaleController.getString(R.string.InuUploaderComposeName), finalName(baseName).ifEmpty { LocaleController.getString(R.string.InuUploaderComposeAuto) }))
        items.add(UItem.asButton(ROW_ICON, R.drawable.msg_photos, LocaleController.getString(R.string.InuUploaderComposeIcon),
            LocaleController.getString(if (thumb != null) R.string.InuUploaderComposeIconSet else R.string.InuUploaderComposeIconNone)))
        if (thumb != null) items.add(UItem.asButton(ROW_ICON_CLEAR, R.drawable.msg_delete, LocaleController.getString(R.string.InuUploaderComposeIconRemove)))
        items.add(UItem.asShadow(LocaleController.formatString(R.string.InuUploaderComposeInfo, extension(url).ifEmpty { "?" })))
        items.add(UItem.asButton(ROW_SEND, R.drawable.msg_send, LocaleController.getString(if (sending) R.string.InuUploaderComposeSending else R.string.InuUploaderComposeSend)).accent())
        items.add(UItem.asShadow(targetTitle.takeIf { it.isNotBlank() }?.let { LocaleController.formatString(R.string.InuUploaderComposeTarget, it) }))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            ROW_LINK -> showInputDialog(this, LocaleController.getString(R.string.InuUploaderComposeLink), "https://…", initialText = url) { text ->
                val v = text.trim()
                if (!v.startsWith("http://") && !v.startsWith("https://")) return@showInputDialog false
                url = v
                refresh()
                true
            }
            ROW_NAME -> showInputDialog(this, LocaleController.getString(R.string.InuUploaderComposeName),
                remoteBase().ifEmpty { "file" }, initialText = baseName.ifEmpty { remoteBase() }, selectAll = true) { text ->
                baseName = stripExtension(text.trim())
                refresh()
                true
            }
            ROW_ICON -> pickIcon()
            ROW_ICON_CLEAR -> { thumb = null; refresh() }
            ROW_SEND -> send()
        }
    }

    private fun refresh() = listView?.adapter?.update(true)

    private fun shortUrl(): String = if (url.length > 34) url.take(31) + "…" else url

    private fun remoteName(): String = runCatching {
        URLDecoder.decode(Uri.parse(url).lastPathSegment.orEmpty(), "UTF-8")
    }.getOrDefault("")

    private fun extension(link: String): String {
        val m = Regex("\\.([A-Za-z0-9]{1,10})$").find(runCatching { URLDecoder.decode(Uri.parse(link).lastPathSegment.orEmpty(), "UTF-8") }.getOrDefault(""))
        return m?.groupValues?.get(1).orEmpty()
    }

    private fun remoteBase(): String = stripExtension(remoteName())

    // entiny: drops the link's extension however many times the user repeated it, so .apk.apk.APK collapses to one
    private fun stripExtension(name: String): String {
        val ext = extension(url)
        if (ext.isEmpty()) return name
        var out = name
        val suffix = ".$ext"
        while (out.endsWith(suffix, ignoreCase = true)) out = out.dropLast(suffix.length).trimEnd(' ', '.')
        return out
    }

    private fun finalName(base: String): String {
        if (base.isBlank()) return ""
        val ext = extension(url)
        return if (ext.isEmpty()) base else "$base.$ext"
    }

    private fun pickIcon() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        try {
            startActivityForResult(Intent.createChooser(intent, LocaleController.getString(R.string.InuUploaderComposeIcon)), REQ_ICON)
        } catch (e: Exception) {
            BulletinFactory.of(this).createErrorBulletin(e.message ?: "").show()
        }
    }

    override fun onActivityResultFragment(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQ_ICON || resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        Utilities.globalQueue.postRunnable {
            val bytes = runCatching { makeThumb(uri) }.onFailure { FileLog.e(it) }.getOrNull()
            org.telegram.messenger.AndroidUtilities.runOnUIThread {
                if (bytes == null) {
                    BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.InuUploaderComposeIconFailed)).show()
                } else {
                    thumb = bytes
                    refresh()
                }
            }
        }
    }

    // entiny: telegram takes a jpeg thumbnail of at most 320 px a side and 200 kb
    private fun makeThumb(uri: Uri): ByteArray? {
        val resolver = ApplicationLoader.applicationContext.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 320 && bounds.outHeight / (sample * 2) >= 320) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return null
        val scale = minOf(1f, 320f / maxOf(decoded.width, decoded.height))
        val bmp = if (scale < 1f) Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt().coerceAtLeast(1), (decoded.height * scale).toInt().coerceAtLeast(1), true) else decoded
        var quality = 90
        var out: ByteArray
        do {
            val stream = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, stream)
            out = stream.toByteArray()
            quality -= 10
        } while (out.size > 190_000 && quality > 30)
        return out
    }

    private fun send() {
        if (sending) return
        sending = true
        refresh()
        val name = finalName(baseName).takeIf { it.isNotEmpty() }
        UploaderHelper.upload(currentAccount, url, name, target, targetTitle, thumb) { ok, error ->
            sending = false
            if (ok) {
                finishFragment()
                parentLayout?.lastFragment?.let { BulletinFactory.of(it).createSimpleBulletin(R.raw.forward, LocaleController.getString(R.string.InuUploaderQueued)).show() }
            } else {
                refresh()
                BulletinFactory.of(this).createErrorBulletin(LocaleController.formatString(R.string.InuUploaderError, error ?: "?")).show()
            }
        }
    }

    companion object {
        private const val REQ_ICON = 7311
        private const val ROW_LINK = 1
        private const val ROW_NAME = 2
        private const val ROW_ICON = 3
        private const val ROW_ICON_CLEAR = 4
        private const val ROW_SEND = 5
    }
}
