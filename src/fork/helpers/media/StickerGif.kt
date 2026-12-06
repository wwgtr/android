package desu.inugram.helpers.media

import android.graphics.Bitmap
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.RLottieNative
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

// entiny: an animated sticker is rendered frame by frame through telegram's own lottie engine and written as a transparent looping gif at 30 fps
object StickerGif {
    private const val SIZE = 320
    private const val TRANSPARENT = 255

    fun canSave(message: MessageObject?): Boolean = message != null && message.isAnimatedSticker && message.document != null

    fun save(fragment: BaseFragment, message: MessageObject) {
        MediaFetch.ensure(fragment, message) { path ->
            val context = fragment.parentActivity ?: return@ensure
            val progress = AlertDialog(context, AlertDialog.ALERT_TYPE_SPINNER)
            progress.setCanCancel(false)
            progress.show()
            Thread {
                val ok = try {
                    val out = File(FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE), "sticker_" + System.currentTimeMillis() + ".gif")
                    encode(path, out) && publish(out)
                } catch (e: Throwable) {
                    FileLog.e(e)
                    false
                }
                AndroidUtilities.runOnUIThread {
                    runCatching { progress.dismiss() }
                    val b = BulletinFactory.of(fragment)
                    (if (ok) b.createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.InuStickerGifSaved)) else b.createErrorBulletin(LocaleController.getString(R.string.InuStickerGifFailed))).show()
                }
            }.start()
        }
    }

    private fun publish(file: File): Boolean {
        return if (android.os.Build.VERSION.SDK_INT >= 29) {
            MediaController.saveFileInternal(0, file, file.name) != null
        } else {
            val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES), desu.inugram.InuConfig.DOWNLOAD_DIRECTORY.value).apply { mkdirs() }
            val dest = File(dir, file.name)
            file.copyTo(dest, overwrite = true)
            android.media.MediaScannerConnection.scanFile(ApplicationLoader.applicationContext, arrayOf(dest.absolutePath), arrayOf("image/gif"), null)
            true
        }
    }

    fun encode(path: String, out: File): Boolean {
        val lottie = RLottieNative.createFromFile(path) ?: return false
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        try {
            val total = lottie.frameCount.coerceAtLeast(1)
            val fps = lottie.fps.coerceIn(1, 60)
            val step = if (fps > 30) 2 else 1
            val delayCs = (100.0 * step / fps).toInt().coerceAtLeast(2)
            val frames = ArrayList<IntArray>()
            var f = 0
            while (f < total && frames.size < 180) {
                lottie.getFrame(f, bitmap, true)
                val px = IntArray(SIZE * SIZE)
                bitmap.getPixels(px, 0, SIZE, 0, 0, SIZE, SIZE)
                frames.add(px)
                f += step
            }
            if (frames.isEmpty()) return false
            val palette = palette(frames)
            FileOutputStream(out).use { os ->
                header(os, palette)
                val lut = IntArray(32768) { -1 }
                for (px in frames) {
                    val indices = ByteArray(px.size)
                    for (i in px.indices) {
                        val c = px[i]
                        if ((c ushr 24) < 128) {
                            indices[i] = TRANSPARENT.toByte()
                        } else {
                            val key = ((c shr 9) and 0x7C00) or ((c shr 6) and 0x3E0) or ((c shr 3) and 0x1F)
                            var idx = lut[key]
                            if (idx < 0) {
                                idx = nearest(palette, key)
                                lut[key] = idx
                            }
                            indices[i] = idx.toByte()
                        }
                    }
                    frame(os, indices, delayCs)
                }
                os.write(0x3B)
            }
            return out.length() > 0
        } finally {
            bitmap.recycle()
            runCatching { lottie.recycle() }
        }
    }

    // entiny: the 255 most used colours at 5 bits per channel, index 255 stays transparent
    private fun palette(frames: List<IntArray>): IntArray {
        val counts = IntArray(32768)
        for (px in frames) {
            var i = 0
            while (i < px.size) {
                val c = px[i]
                if ((c ushr 24) >= 128) counts[((c shr 9) and 0x7C00) or ((c shr 6) and 0x3E0) or ((c shr 3) and 0x1F)]++
                i += 3
            }
        }
        val used = (0 until 32768).filter { counts[it] > 0 }.sortedByDescending { counts[it] }.take(255)
        val pal = IntArray(256)
        for ((i, key) in used.withIndex()) {
            val r = (key shr 10) and 31
            val g = (key shr 5) and 31
            val b = key and 31
            pal[i] = ((r shl 3) or (r shr 2) shl 16) or ((g shl 3) or (g shr 2) shl 8) or ((b shl 3) or (b shr 2))
        }
        for (i in used.size until 255) pal[i] = 0
        return pal
    }

    private fun nearest(pal: IntArray, key: Int): Int {
        val r = ((key shr 10) and 31) shl 3
        val g = ((key shr 5) and 31) shl 3
        val b = (key and 31) shl 3
        var best = 0
        var bestD = Int.MAX_VALUE
        for (i in 0 until 255) {
            val c = pal[i]
            val dr = ((c shr 16) and 255) - r
            val dg = ((c shr 8) and 255) - g
            val db = (c and 255) - b
            val d = dr * dr * 2 + dg * dg * 4 + db * db * 3
            if (d < bestD) {
                bestD = d
                best = i
            }
        }
        return best
    }

    private fun short(os: OutputStream, v: Int) {
        os.write(v and 255)
        os.write((v shr 8) and 255)
    }

    private fun header(os: OutputStream, pal: IntArray) {
        os.write("GIF89a".toByteArray())
        short(os, SIZE)
        short(os, SIZE)
        os.write(0xF7)
        os.write(TRANSPARENT)
        os.write(0)
        for (c in pal) {
            os.write((c shr 16) and 255)
            os.write((c shr 8) and 255)
            os.write(c and 255)
        }
        os.write(byteArrayOf(0x21, 0xFF.toByte(), 0x0B))
        os.write("NETSCAPE2.0".toByteArray())
        os.write(byteArrayOf(3, 1, 0, 0, 0))
    }

    private fun frame(os: OutputStream, indices: ByteArray, delayCs: Int) {
        os.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0x09))
        short(os, delayCs)
        os.write(TRANSPARENT)
        os.write(0)
        os.write(0x2C)
        short(os, 0)
        short(os, 0)
        short(os, SIZE)
        short(os, SIZE)
        os.write(0)
        os.write(8)
        val data = lzw(indices)
        var p = 0
        while (p < data.size) {
            val n = minOf(255, data.size - p)
            os.write(n)
            os.write(data, p, n)
            p += n
        }
        os.write(0)
    }

    // entiny: plain gif lzw with 8 bit roots, the table resets at 4096 codes
    private fun lzw(indices: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val clear = 256
        val end = 257
        var codeSize = 9
        var next = 258
        val dict = HashMap<Int, Int>(8192)
        var bitBuf = 0
        var bitCount = 0
        fun emit(code: Int) {
            bitBuf = bitBuf or (code shl bitCount)
            bitCount += codeSize
            while (bitCount >= 8) {
                out.write(bitBuf and 255)
                bitBuf = bitBuf ushr 8
                bitCount -= 8
            }
        }
        emit(clear)
        var prefix = indices[0].toInt() and 255
        for (i in 1 until indices.size) {
            val k = indices[i].toInt() and 255
            val key = (prefix shl 8) or k
            val found = dict[key]
            if (found != null) {
                prefix = found
                continue
            }
            emit(prefix)
            if (next < 4096) {
                dict[key] = next++
                if (next > (1 shl codeSize) && codeSize < 12) codeSize++
            } else {
                emit(clear)
                dict.clear()
                next = 258
                codeSize = 9
            }
            prefix = k
        }
        emit(prefix)
        emit(end)
        if (bitCount > 0) out.write(bitBuf and 255)
        return out.toByteArray()
    }
}
