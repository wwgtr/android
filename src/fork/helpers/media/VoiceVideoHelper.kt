package desu.inugram.helpers.media

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// entiny: renders a voice note as a 1080x1920 video offline: blurred avatar backdrop, pulsing avatar, live waveform, timer and the transcription as subtitles, muxed with the voice as aac, saved to Download/entinyGram
object VoiceVideoHelper {
    private const val W = 1080
    private const val H = 1920
    private const val FPS = 30
    private const val AUDIO_RATE = 44_100
    private const val MAX_SECONDS = 600

    private class Pcm(val samples: ShortArray, val rate: Int)
    private class Sample(val data: ByteArray, val timeUs: Long, val flags: Int)

    @JvmStatic
    fun start(fragment: BaseFragment, message: MessageObject) {
        val source = VoiceNoteHelper.sourcePath(message) ?: return
        val context = fragment.parentActivity ?: return
        val progress = AlertDialog(context, AlertDialog.ALERT_TYPE_LOADING)
        progress.setCanCancel(false)
        progress.show()
        val title = senderName(message)
        val avatar = loadAvatar(message)
        val transcript = if (InuConfig.VOICE_VIDEO_SUBTITLES.value) message.messageOwner?.voiceTranscription?.takeIf { it.isNotBlank() } else null
        val waveform = message.document?.attributes?.firstNotNullOfOrNull { (it as? org.telegram.tgnet.TLRPC.TL_documentAttributeAudio)?.waveform }
        Thread {
            val out = try {
                render(source, title, avatar, transcript, waveform) { p -> AndroidUtilities.runOnUIThread { progress.setProgress((p * 100).toInt()) } }
            } catch (e: Throwable) {
                FileLog.e(e)
                null
            }
            val saved = out?.let { saveToDownloads(it) }
            AndroidUtilities.runOnUIThread {
                runCatching { progress.dismiss() }
                if (saved == null) {
                    BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.InuVoiceVideoFailed)).show()
                } else {
                    BulletinFactory.of(fragment).createSimpleBulletin(R.raw.ic_download, LocaleController.getString(R.string.InuVoiceVideoSaved)).show()
                }
            }
        }.start()
    }

    private fun senderName(message: MessageObject): String {
        val controller = MessagesController.getInstance(message.currentAccount)
        val id = message.senderId
        return if (id > 0) controller.getUser(id)?.let { UserObject.getUserName(it) } ?: "" else controller.getChat(-id)?.title ?: ""
    }

    private fun loadAvatar(message: MessageObject): Bitmap? = try {
        val controller = MessagesController.getInstance(message.currentAccount)
        val id = message.senderId
        val photo = if (id > 0) controller.getUser(id)?.photo?.let { it.photo_big ?: it.photo_small } else controller.getChat(-id)?.photo?.let { it.photo_big ?: it.photo_small }
        val file = photo?.let { FileLoader.getInstance(message.currentAccount).getPathToAttach(it, true) }
        if (file != null && file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
    } catch (_: Throwable) {
        null
    }

    // ---- audio

    private fun decode(path: String): Pcm? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(path)
            var track = -1
            for (i in 0 until extractor.trackCount) if (extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; break }
            if (track < 0) return null
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val mono = ArrayList<Short>(rate * 30)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            while (true) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val size = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    rate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else if (o >= 0) {
                    if (info.size > 0) {
                        val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val sb = buf.asShortBuffer()
                        val frames = sb.remaining() / channels.coerceAtLeast(1)
                        for (f in 0 until frames) {
                            var sum = 0
                            for (c in 0 until channels) sum += sb.get(f * channels + c)
                            mono.add((sum / channels).toShort())
                        }
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    if (mono.size > rate * MAX_SECONDS) break
                }
            }
            return Pcm(ShortArray(mono.size) { mono[it] }, rate)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun encodeAac(pcm: Pcm, formatOut: Array<MediaFormat?>): List<Sample> {
        val samples = ArrayList<Sample>()
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, pcm.rate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val info = MediaCodec.BufferInfo()
        var offset = 0
        var inputDone = false
        try {
            while (true) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!.order(ByteOrder.LITTLE_ENDIAN)
                        buf.clear()
                        val count = min(buf.capacity() / 2, pcm.samples.size - offset)
                        if (count <= 0) {
                            codec.queueInputBuffer(i, 0, 0, offset * 1_000_000L / pcm.rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            for (k in 0 until count) buf.putShort(pcm.samples[offset + k])
                            codec.queueInputBuffer(i, 0, count * 2, offset * 1_000_000L / pcm.rate, 0)
                            offset += count
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    formatOut[0] = codec.outputFormat
                } else if (o >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val buf = codec.getOutputBuffer(o)!!
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val bytes = ByteArray(info.size)
                        buf.get(bytes)
                        samples.add(Sample(bytes, info.presentationTimeUs, info.flags))
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally {
            runCatching { codec.stop() }
            codec.release()
        }
        return samples
    }

    // ---- video

    private class Scene(val title: String, avatar: Bitmap?, val transcript: String?, val bars: FloatArray, val color: Int) {
        val background: Bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val avatarRound: Bitmap?
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        init {
            val bg = Canvas(background)
            if (avatar != null) {
                val small = Bitmap.createScaledBitmap(avatar, 90, 160, true)
                Utilities.stackBlurBitmap(small, 14)
                bg.drawBitmap(small, null, RectF(0f, 0f, W.toFloat(), H.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
            } else {
                paint.shader = LinearGradient(0f, 0f, W.toFloat(), H.toFloat(), color, Color.BLACK, Shader.TileMode.CLAMP)
                bg.drawRect(0f, 0f, W.toFloat(), H.toFloat(), paint)
                paint.shader = null
            }
            bg.drawColor(0x66000000)
            avatarRound = avatar?.let {
                val size = 520
                val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val c = Canvas(out)
                val shader = BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                val scale = size.toFloat() / min(it.width, it.height)
                shader.setLocalMatrix(Matrix().apply { setScale(scale, scale) })
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader }
                c.drawCircle(size / 2f, size / 2f, size / 2f, p)
                out
            }
        }

        fun draw(canvas: Canvas, progress: Float, level: Float, elapsedSec: Int, totalSec: Int) {
            canvas.drawBitmap(background, 0f, 0f, null)
            val cx = W / 2f
            val cy = H * 0.36f
            val pulse = 1f + level * 0.18f
            paint.color = 0x33FFFFFF
            canvas.drawCircle(cx, cy, 300f * pulse, paint)
            paint.color = 0x22FFFFFF
            canvas.drawCircle(cx, cy, 340f * (1f + level * 0.3f), paint)
            if (avatarRound != null) {
                canvas.drawBitmap(avatarRound, cx - 260f, cy - 260f, null)
            } else {
                paint.color = color
                canvas.drawCircle(cx, cy, 260f, paint)
                text.textSize = 200f
                text.textAlign = Paint.Align.CENTER
                canvas.drawText(title.take(1).uppercase(Locale.getDefault()), cx, cy + 70f, text)
            }
            text.textAlign = Paint.Align.CENTER
            text.textSize = 64f
            canvas.drawText(title, cx, H * 0.58f, text)

            val left = 110f
            val right = W - 110f
            val baseY = H * 0.68f
            val count = bars.size
            val step = (right - left) / count
            for (i in 0 until count) {
                val h = 18f + bars[i] * 150f
                val x = left + i * step + step / 2f
                paint.color = if (i.toFloat() / count <= progress) Color.WHITE else 0x66FFFFFF
                canvas.drawRoundRect(RectF(x - step * 0.32f, baseY - h / 2f, x + step * 0.32f, baseY + h / 2f), step * 0.3f, step * 0.3f, paint)
            }
            text.textSize = 46f
            text.typeface = Typeface.DEFAULT
            canvas.drawText(fmt(elapsedSec) + " / " + fmt(totalSec), cx, baseY + 150f, text)
            text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

            if (transcript != null) {
                val words = transcript.split(Regex("\\s+"))
                val at = (progress * words.size).toInt().coerceIn(0, words.size)
                val from = max(0, at - 9)
                val shown = words.subList(from, min(words.size, from + 14)).joinToString(" ")
                val tp = TextPaint(text).apply { textSize = 52f; textAlign = Paint.Align.LEFT }
                val layout = StaticLayout(shown, tp, W - 160, Layout.Alignment.ALIGN_CENTER, 1.1f, 0f, false)
                val top = H * 0.80f
                paint.color = 0x88000000.toInt()
                canvas.drawRoundRect(RectF(60f, top - 30f, W - 60f, top + layout.height + 30f), 36f, 36f, paint)
                canvas.save()
                canvas.translate(80f, top)
                layout.draw(canvas)
                canvas.restore()
            }
        }

        private fun fmt(s: Int) = String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    }

    private fun render(source: String, title: String, avatar: Bitmap?, transcript: String?, waveform: ByteArray?, onProgress: (Float) -> Unit): File? {
        val pcm = decode(source) ?: return null
        if (pcm.samples.isEmpty()) return null
        val totalUs = pcm.samples.size * 1_000_000L / pcm.rate
        val totalFrames = max(1, (totalUs * FPS / 1_000_000L).toInt())
        val samplesPerFrame = pcm.samples.size / totalFrames.toFloat()
        val levels = FloatArray(totalFrames) { f ->
            val from = (f * samplesPerFrame).toInt()
            val to = min(pcm.samples.size, ((f + 1) * samplesPerFrame).toInt())
            var sum = 0.0
            for (i in from until to) sum += pcm.samples[i] * pcm.samples[i].toDouble()
            (sqrt(sum / max(1, to - from)) / 9000.0).toFloat().coerceIn(0f, 1f)
        }
        val barCount = 48
        val bars = FloatArray(barCount) { b ->
            if (waveform != null && waveform.isNotEmpty()) {
                (waveform[(b * waveform.size / barCount).coerceAtMost(waveform.size - 1)].toInt() and 0xff) / 255f
            } else {
                val from = b * totalFrames / barCount
                val to = max(from + 1, (b + 1) * totalFrames / barCount)
                var m = 0f
                for (i in from until min(to, totalFrames)) m = max(m, levels[i])
                m
            }
        }
        val peak = bars.maxOrNull()?.takeIf { it > 0f } ?: 1f
        for (i in bars.indices) bars[i] = bars[i] / peak

        val audioFormat = arrayOfNulls<MediaFormat>(1)
        val audioSamples = encodeAac(pcm, audioFormat)
        onProgress(0.1f)

        val out = File(FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE), "inu_voice_video_" + System.nanoTime() + ".mp4")
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, W, H).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 8_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            if (Build.VERSION.SDK_INT >= 29) setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = encoder.createInputSurface()
        encoder.start()
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var videoTrack = -1
        var muxing = false
        val scene = Scene(title, avatar, transcript, bars, 0xFF3A8BDD.toInt())
        val info = MediaCodec.BufferInfo()
        var outputIndex = 0L
        val frameUs = 1_000_000L / FPS
        try {
            fun drain(end: Boolean) {
                while (true) {
                    val o = encoder.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                    if (o == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        if (!end) return else continue
                    } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        videoTrack = muxer.addTrack(encoder.outputFormat)
                        val audioTrack = audioFormat[0]?.let { muxer.addTrack(it) } ?: -1
                        muxer.start()
                        muxing = true
                        if (audioTrack >= 0) {
                            val ai = MediaCodec.BufferInfo()
                            for (s in audioSamples) {
                                ai.set(0, s.data.size, s.timeUs, s.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv())
                                muxer.writeSampleData(audioTrack, ByteBuffer.wrap(s.data), ai)
                            }
                        }
                    } else if (o >= 0) {
                        val buf = encoder.getOutputBuffer(o)!!
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0 && muxing) {
                            // entiny: canvas input carries wall-clock timestamps, so frames are restamped in output order (no b-frames)
                            info.presentationTimeUs = outputIndex * frameUs
                            outputIndex++
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            muxer.writeSampleData(videoTrack, buf, info)
                        }
                        encoder.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
            for (f in 0 until totalFrames) {
                val canvas = if (Build.VERSION.SDK_INT >= 23) surface.lockHardwareCanvas() else surface.lockCanvas(null)
                val elapsed = (f.toLong() * 1_000_000L / FPS / 1_000_000L).toInt()
                scene.draw(canvas, f / totalFrames.toFloat(), levels[f], elapsed, (totalUs / 1_000_000L).toInt())
                surface.unlockCanvasAndPost(canvas)
                drain(false)
                if (f % 15 == 0) onProgress(0.1f + 0.9f * f / totalFrames)
            }
            encoder.signalEndOfInputStream()
            drain(true)
        } finally {
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            runCatching { surface.release() }
            runCatching { if (muxing) muxer.stop() }
            runCatching { muxer.release() }
        }
        return if (muxing && out.length() > 0) out else null
    }

    private fun saveToDownloads(file: File): String? = try {
        val name = "entinyGram-voice-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".mp4"
        val ctx = ApplicationLoader.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/entinyGram")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
            ctx.contentResolver.openOutputStream(uri)!!.use { o -> file.inputStream().use { it.copyTo(o) } }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "entinyGram").apply { mkdirs() }
            file.copyTo(File(dir, name), true)
        }
        file.delete()
        name
    } catch (e: Throwable) {
        FileLog.e(e)
        null
    }
}
