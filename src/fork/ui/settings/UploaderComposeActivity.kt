package desu.inugram.ui.settings

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputType
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import desu.inugram.helpers.uploader.UploaderHelper
import desu.inugram.helpers.uploader.UploaderStore
import desu.inugram.ui.showInputDialog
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
import java.io.ByteArrayOutputStream
import java.net.URLDecoder

// entiny: the last stop before an upload: one or more links, a name whose extension stays fixed, an icon, how telegram should show the file, and the quality for video sites
class UploaderComposeActivity(
    links: String,
    private val target: Long,
    private val targetTitle: String,
) : SettingsPageActivity() {
    private var urls: List<String> = parse(links)
    private var baseName: String = ""
    private var thumb: ByteArray? = null
    private var mode = "auto"
    private var quality = "best"
    private var sending = false

    override fun getTitle(): CharSequence = s(R.string.InuUploaderCompose)

    private fun s(res: Int) = LocaleController.getString(res)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val single = urls.size == 1
        items.add(UItem.asHeader(s(R.string.InuUploaderComposeFile)))
        items.add(UItem.asButton(ROW_LINK, R.drawable.msg_link, s(R.string.InuUploaderComposeLink),
            if (single) shortUrl(urls[0]) else LocaleController.formatString(R.string.InuUploaderComposeLinks, urls.size)))
        val nameValue = when {
            !single -> UploaderStore.nameTemplate.ifBlank { s(R.string.InuUploaderComposeAuto) }
            baseName.isNotBlank() -> finalName(baseName)
            UploaderStore.nameTemplate.isNotBlank() -> UploaderStore.nameTemplate
            else -> s(R.string.InuUploaderComposeAuto)
        }
        items.add(UItem.asButton(ROW_NAME, R.drawable.msg_edit, s(R.string.InuUploaderComposeName), nameValue))
        items.add(UItem.asButton(ROW_ICON, R.drawable.msg_photos, s(R.string.InuUploaderComposeIcon),
            s(if (thumb != null) R.string.InuUploaderComposeIconSet else R.string.InuUploaderComposeIconNone)))
        if (UploaderStore.icons().isNotEmpty()) items.add(UItem.asButton(ROW_ICON_SAVED, R.drawable.msg_saved, s(R.string.InuUploaderComposeIconSaved)))
        if (thumb != null) items.add(UItem.asButton(ROW_ICON_CLEAR, R.drawable.msg_delete, s(R.string.InuUploaderComposeIconRemove)))
        items.add(UItem.asShadow(LocaleController.formatString(R.string.InuUploaderComposeInfo, if (single) extension(urls[0]).ifEmpty { "?" } else "…")))

        items.add(UItem.asHeader(s(R.string.InuUploaderComposeSendAs)))
        items.add(UItem.asButton(ROW_MODE, R.drawable.msg_message, s(R.string.InuUploaderComposeSendAs), modeLabel()))
        if (urls.any { isVideoSite(it) }) items.add(UItem.asButton(ROW_QUALITY, R.drawable.msg_videocall, s(R.string.InuUploaderComposeQuality), qualityLabel()))
        items.add(UItem.asShadow(s(R.string.InuUploaderComposeSendAsInfo)))

        items.add(UItem.asButton(ROW_SEND, R.drawable.msg_send, s(if (sending) R.string.InuUploaderComposeSending else R.string.InuUploaderComposeSend)).accent())
        items.add(UItem.asShadow(targetTitle.takeIf { it.isNotBlank() }?.let { LocaleController.formatString(R.string.InuUploaderComposeTarget, it) }))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            ROW_LINK -> showInputDialog(this, s(R.string.InuUploaderComposeLink), "https://…", initialText = urls.joinToString("\n"), multiline = true,
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI) { text ->
                val list = parse(text)
                if (list.isEmpty()) return@showInputDialog false
                urls = list
                refresh()
                true
            }
            ROW_NAME -> {
                val single = urls.size == 1
                val hint = if (single) remoteBase(urls[0]).ifEmpty { "file" } else "{name}_{date}"
                val initial = if (single) baseName.ifEmpty { UploaderStore.nameTemplate.ifBlank { remoteBase(urls[0]) } } else UploaderStore.nameTemplate
                showInputDialog(this, s(R.string.InuUploaderComposeName), hint, initialText = initial, selectAll = true) { text ->
                    if (single) baseName = stripExtension(text.trim(), urls[0]) else UploaderStore.nameTemplate = text.trim()
                    refresh()
                    true
                }
            }
            ROW_ICON -> pickIcon()
            ROW_ICON_SAVED -> showSavedIcons()
            ROW_ICON_CLEAR -> { thumb = null; refresh() }
            ROW_MODE -> choose(s(R.string.InuUploaderComposeSendAs), MODES.map { s(it.second) }, MODES.indexOfFirst { it.first == mode }) { mode = MODES[it].first }
            ROW_QUALITY -> choose(s(R.string.InuUploaderComposeQuality), QUALITIES.map { s(it.second) }, QUALITIES.indexOfFirst { it.first == quality }) { quality = QUALITIES[it].first }
            ROW_SEND -> send()
        }
    }

    private fun choose(title: String, labels: List<String>, selected: Int, pick: (Int) -> Unit) {
        val ctx = parentActivity ?: return
        AlertDialog.Builder(ctx, resourceProvider)
            .setTitle(title)
            .setItems(labels.mapIndexed { i, l -> (if (i == selected) "✓  " else "") + l }.toTypedArray<CharSequence>()) { _, which -> pick(which); refresh() }
            .show()
    }

    private fun modeLabel() = s(MODES.firstOrNull { it.first == mode }?.second ?: R.string.InuUploaderModeAuto)
    private fun qualityLabel() = s(QUALITIES.firstOrNull { it.first == quality }?.second ?: R.string.InuUploaderQualityBest)

    private fun refresh() = listView?.adapter?.update(true)

    private fun shortUrl(url: String): String = if (url.length > 34) url.take(31) + "…" else url

    private fun lastSegment(link: String): String = runCatching { URLDecoder.decode(Uri.parse(link).lastPathSegment.orEmpty(), "UTF-8") }.getOrDefault("")

    private fun extension(link: String): String = Regex("\\.([A-Za-z0-9]{1,10})$").find(lastSegment(link))?.groupValues?.get(1).orEmpty()

    private fun remoteBase(link: String): String = stripExtension(lastSegment(link), link)

    // entiny: drops the link's extension however many times the user repeated it, so .apk.apk.APK collapses to one
    private fun stripExtension(name: String, link: String): String {
        val ext = extension(link)
        if (ext.isEmpty()) return name
        var out = name
        val suffix = ".$ext"
        while (out.endsWith(suffix, ignoreCase = true)) out = out.dropLast(suffix.length).trimEnd(' ', '.')
        return out
    }

    private fun finalName(base: String): String {
        val ext = extension(urls[0])
        return if (ext.isEmpty() || base.contains('{')) base else "$base.$ext"
    }

    private fun pickIcon() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        try {
            startActivityForResult(Intent.createChooser(intent, s(R.string.InuUploaderComposeIcon)), REQ_ICON)
        } catch (e: Exception) {
            BulletinFactory.of(this).createErrorBulletin(e.message ?: "").show()
        }
    }

    private fun showSavedIcons() {
        val ctx = parentActivity ?: return
        val files = UploaderStore.icons()
        var dialog: AlertDialog? = null
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(AndroidUtilities.dp(16f), AndroidUtilities.dp(8f), AndroidUtilities.dp(16f), AndroidUtilities.dp(8f))
        }
        for (f in files) {
            val bmp = runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull() ?: continue
            val iv = ImageView(ctx).apply {
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                background = GradientDrawable().apply { cornerRadius = AndroidUtilities.dp(10f).toFloat(); setColor(0x22888888) }
                setOnClickListener {
                    thumb = runCatching { f.readBytes() }.getOrNull()
                    f.setLastModified(System.currentTimeMillis())
                    dialog?.dismiss()
                    refresh()
                }
                setOnLongClickListener {
                    f.delete()
                    dialog?.dismiss()
                    refresh()
                    true
                }
            }
            row.addView(iv, LinearLayout.LayoutParams(AndroidUtilities.dp(72f), AndroidUtilities.dp(72f)).apply { marginEnd = AndroidUtilities.dp(8f) })
        }
        val scroll = HorizontalScrollView(ctx).apply { addView(row) }
        dialog = AlertDialog.Builder(ctx, resourceProvider)
            .setTitle(s(R.string.InuUploaderComposeIconSaved))
            .setMessage(s(R.string.InuUploaderComposeIconSavedInfo))
            .setView(scroll)
            .setNegativeButton(s(R.string.Cancel), null)
            .show()
    }

    override fun onActivityResultFragment(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQ_ICON || resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        Utilities.globalQueue.postRunnable {
            val bytes = runCatching { makeThumb(uri) }.onFailure { FileLog.e(it) }.getOrNull()
            if (bytes != null) runCatching { UploaderStore.saveIcon(bytes) }
            AndroidUtilities.runOnUIThread {
                if (bytes == null) {
                    BulletinFactory.of(this).createErrorBulletin(s(R.string.InuUploaderComposeIconFailed)).show()
                } else {
                    thumb = bytes
                    refresh()
                }
            }
        }
    }

    // entiny: the icon rides inside the run request, which github caps near 64 kb, so it is kept under 40 kb
    private fun makeThumb(uri: Uri): ByteArray? {
        val resolver = ApplicationLoader.applicationContext.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 320 && bounds.outHeight / (sample * 2) >= 320) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return null
        var side = 320
        while (side >= 160) {
            val scale = minOf(1f, side.toFloat() / maxOf(decoded.width, decoded.height))
            val bmp = if (scale < 1f) Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt().coerceAtLeast(1), (decoded.height * scale).toInt().coerceAtLeast(1), true) else decoded
            var quality = 88
            while (quality >= 40) {
                val stream = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, quality, stream)
                val out = stream.toByteArray()
                if (out.size <= 40_000) return out
                quality -= 8
            }
            side -= 64
        }
        return null
    }

    private fun send() {
        if (sending) return
        sending = true
        refresh()
        val template = UploaderStore.nameTemplate.ifBlank { null }
        var pending = urls.size
        var failed: String? = null
        for (url in urls) {
            val name = if (urls.size == 1 && baseName.isNotBlank()) finalName(baseName) else template
            UploaderHelper.upload(currentAccount, url, target, targetTitle, UploaderHelper.Options(name, thumb, mode, if (isVideoSite(url)) quality else "best")) { ok, error ->
                if (!ok) failed = error ?: "?"
                if (--pending > 0) return@upload
                sending = false
                if (failed == null) {
                    finishFragment()
                    parentLayout?.lastFragment?.let { BulletinFactory.of(it).createSimpleBulletin(R.raw.forward, s(R.string.InuUploaderQueued)).show() }
                } else {
                    refresh()
                    BulletinFactory.of(this).createErrorBulletin(LocaleController.formatString(R.string.InuUploaderError, failed)).show()
                }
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
        private const val ROW_ICON_SAVED = 6
        private const val ROW_MODE = 7
        private const val ROW_QUALITY = 8

        private val MODES = listOf(
            "auto" to R.string.InuUploaderModeAuto,
            "document" to R.string.InuUploaderModeDocument,
            "video" to R.string.InuUploaderModeVideo,
            "audio" to R.string.InuUploaderModeAudio,
        )
        private val QUALITIES = listOf(
            "best" to R.string.InuUploaderQualityBest,
            "1080" to R.string.InuUploaderQuality1080,
            "720" to R.string.InuUploaderQuality720,
            "480" to R.string.InuUploaderQuality480,
            "audio" to R.string.InuUploaderQualityAudio,
        )

        private val VIDEO_SITES = listOf("youtube.com", "youtu.be", "tiktok.com", "instagram.com", "x.com", "twitter.com", "facebook.com", "fb.watch",
            "vimeo.com", "soundcloud.com", "reddit.com", "twitch.tv", "dailymotion.com", "bilibili.com", "pinterest.com", "threads.net")

        fun isVideoSite(url: String): Boolean {
            val host = runCatching { Uri.parse(url).host.orEmpty().lowercase().removePrefix("www.") }.getOrDefault("")
            return VIDEO_SITES.any { host == it || host.endsWith(".$it") }
        }

        fun parse(text: String): List<String> =
            Regex("https?://\\S+").findAll(text).map { it.value.trimEnd(')', ']', ',', '.') }.distinct().take(10).toList()
    }
}
