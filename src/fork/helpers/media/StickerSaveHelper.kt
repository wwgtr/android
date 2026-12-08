package desu.inugram.helpers.media

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import desu.inugram.helpers.StickerDownloadHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.R
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.AnimatedFileDrawable
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.RLottieNative
import java.io.File
import java.io.FileOutputStream
import java.util.zip.GZIPInputStream

// entiny: one "save sticker" entry that offers every format the sticker can become: the original file untouched, plus lottie json, gif and png for animated, gif and png for video, png for static
object StickerSaveHelper {
    private const val PNG_SIZE = 512

    private enum class Format(val label: Int, val ext: String, val mime: String) {
        ORIGINAL(R.string.InuStickerSaveOriginal, "", ""),
        JSON(R.string.InuStickerSaveJson, "json", "application/json"),
        GIF(R.string.InuStickerSaveGif, "gif", "image/gif"),
        PNG(R.string.InuStickerSavePng, "png", "image/png"),
    }

    private fun kind(document: TLRPC.Document): String = when {
        document.mime_type == "application/x-tgsticker" -> "tgs"
        document.mime_type == "video/webm" -> "webm"
        else -> "webp"
    }

    private fun formats(kind: String): List<Format> = when (kind) {
        "tgs" -> listOf(Format.ORIGINAL, Format.JSON, Format.GIF, Format.PNG)
        "webm" -> listOf(Format.ORIGINAL, Format.GIF, Format.PNG)
        else -> listOf(Format.ORIGINAL, Format.PNG)
    }

    @JvmStatic
    fun show(activity: Activity, account: Int, document: TLRPC.Document, parentObject: Any?, resources: Theme.ResourcesProvider?) {
        val kind = kind(document)
        val list = formats(kind)
        val labels = list.map {
            val name = LocaleController.getString(it.label)
            (if (it == Format.ORIGINAL) "$name (.$kind)" else name) as CharSequence
        }.toTypedArray()
        AlertDialog.Builder(activity, resources)
            .setTitle(LocaleController.getString(R.string.InuStickerSaveTitle))
            .setItems(labels) { _, which ->
                val format = list[which]
                if (format == Format.ORIGINAL) {
                    StickerDownloadHelper.saveStickerToDownloads(activity, account, document, parentObject, resources)
                } else {
                    convert(activity, account, document, parentObject, kind, format, resources)
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    private fun convert(activity: Activity, account: Int, document: TLRPC.Document, parentObject: Any?, kind: String, format: Format, resources: Theme.ResourcesProvider?) {
        if (!StickerDownloadHelper.ensureStoragePermission(activity)) return
        StickerDownloadHelper.withDownloadedFile(account, document, parentObject) { source ->
            val progress = AlertDialog(activity, AlertDialog.ALERT_TYPE_SPINNER, resources)
            progress.setCanCancel(false)
            progress.show()
            Thread {
                val out = File(FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE), "sticker_${document.id}.${format.ext}")
                val ok = try {
                    when (format) {
                        Format.JSON -> unzipLottie(source, out)
                        Format.GIF -> if (kind == "tgs") StickerGif.encode(source.absolutePath, out) else videoGif(source, out, account)
                        Format.PNG -> png(source, kind, out, account)
                        Format.ORIGINAL -> false
                    }
                } catch (e: Throwable) {
                    FileLog.e(e)
                    false
                }
                AndroidUtilities.runOnUIThread {
                    runCatching { progress.dismiss() }
                    if (!ok) {
                        BulletinFactory.global().createErrorBulletin(LocaleController.getString(R.string.InuStickerSaveFailed)).show()
                        return@runOnUIThread
                    }
                    MediaController.saveFile(out.absolutePath, activity, 2, out.name, format.mime) {
                        BulletinFactory.global().createDownloadBulletin(BulletinFactory.FileType.UNKNOWN, 1, resources).show()
                    }
                }
            }.start()
        }
    }

    private fun unzipLottie(source: File, out: File): Boolean {
        GZIPInputStream(source.inputStream()).use { input -> FileOutputStream(out).use { input.copyTo(it) } }
        return out.length() > 0
    }

    private fun png(source: File, kind: String, out: File, account: Int): Boolean {
        val bitmap: Bitmap = when (kind) {
            "tgs" -> {
                val lottie = RLottieNative.createFromFile(source.absolutePath) ?: return false
                try {
                    val b = Bitmap.createBitmap(PNG_SIZE, PNG_SIZE, Bitmap.Config.ARGB_8888)
                    lottie.getFrame(0, b, true)
                    b
                } finally {
                    runCatching { lottie.recycle() }
                }
            }
            "webm" -> {
                val drawable = AnimatedFileDrawable(source, true, 0, 0, null, null, null, 0, account, true, null)
                try {
                    drawable.getFrameAtTime(0, true) ?: return false
                } finally {
                    drawable.recycle()
                }
            }
            else -> BitmapFactory.decodeFile(source.absolutePath) ?: return false
        }
        try {
            FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bitmap.recycle()
        }
        return out.length() > 0
    }

    // entiny: video stickers decode through telegram's own ffmpeg drawable, which keeps the vp9 alpha that android's decoder drops
    private fun videoGif(source: File, out: File, account: Int): Boolean {
        val drawable = AnimatedFileDrawable(source, true, 0, 0, null, null, null, 0, account, true, null)
        try {
            val duration = drawable.durationMs.coerceIn(1, 3_000)
            val stepMs = 40
            val size = StickerGif.GIF_SIZE
            val target = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(target)
            val frames = ArrayList<IntArray>()
            var t = 0
            while (t < duration && frames.size < 90) {
                val frame = drawable.getFrameAtTime(t.toLong(), true)
                if (frame != null) {
                    target.eraseColor(0)
                    val scale = minOf(size.toFloat() / frame.width, size.toFloat() / frame.height)
                    val w = (frame.width * scale).toInt()
                    val h = (frame.height * scale).toInt()
                    canvas.drawBitmap(frame, null, Rect((size - w) / 2, (size - h) / 2, (size + w) / 2, (size + h) / 2), null)
                    frame.recycle()
                    val px = IntArray(size * size)
                    target.getPixels(px, 0, size, 0, 0, size, size)
                    frames.add(px)
                }
                t += stepMs
            }
            target.recycle()
            return StickerGif.writeGif(frames, stepMs / 10, out)
        } finally {
            drawable.recycle()
        }
    }
}
