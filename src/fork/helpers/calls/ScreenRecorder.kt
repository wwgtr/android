package desu.inugram.helpers.calls

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.view.Surface
import android.view.WindowManager
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.R
import org.telegram.messenger.voip.VoIPService
import org.telegram.ui.Components.BulletinFactory
import java.io.File
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

// entiny: records the screen during a call or live stream through media projection, with the call's own mixed audio from the java audio path
object ScreenRecorder {
    const val REQUEST_CODE = 5212

    @Volatile
    private var session: Session? = null

    @JvmStatic
    fun isRecording(): Boolean = session != null

    @JvmStatic
    fun toggle(activity: Activity?) {
        if (session != null) {
            stop()
            return
        }
        if (activity == null) return
        if (VoIPService.getSharedInstance() == null) {
            bulletin(LocaleController.getString(R.string.InuScreenRecordNoCall), false)
            return
        }
        val mpm = activity.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager ?: return
        try {
            activity.startActivityForResult(mpm.createScreenCaptureIntent(), REQUEST_CODE)
        } catch (e: Throwable) {
            FileLog.e(e)
            bulletin(LocaleController.getString(R.string.InuScreenRecordFailed), false)
        }
    }

    @JvmStatic
    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQUEST_CODE) return false
        if (resultCode != Activity.RESULT_OK || data == null) return true
        val service = VoIPService.getSharedInstance()
        if (service == null) {
            bulletin(LocaleController.getString(R.string.InuScreenRecordNoCall), false)
            return true
        }
        // entiny: android 14 only hands out a projection while a mediaProjection foreground service runs, so the call service takes that type first
        service.inu_allowMediaProjection()
        AndroidUtilities.runOnUIThread({ start(resultCode, data) }, 300)
        return true
    }

    private fun start(resultCode: Int, data: Intent) {
        if (session != null) return
        try {
            val ctx = ApplicationLoader.applicationContext
            val mpm = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = mpm.getMediaProjection(resultCode, data) ?: throw IllegalStateException("no projection")
            val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
            val file = File(ctx.cacheDir, "screen_call_$stamp.mp4")
            val s = Session(projection, file)
            session = s
            s.begin()
            bulletin(LocaleController.getString(R.string.InuScreenRecordStarted), true)
        } catch (e: Throwable) {
            FileLog.e(e)
            session = null
            bulletin(LocaleController.getString(R.string.InuScreenRecordFailed), false)
        }
    }

    @JvmStatic
    fun stop() {
        val s = session ?: return
        session = null
        s.end()
    }

    private fun bulletin(text: String, ok: Boolean) = AndroidUtilities.runOnUIThread {
        runCatching {
            val b = BulletinFactory.global()
            (if (ok) b.createSimpleBulletin(R.raw.voip_record_start, text) else b.createErrorBulletin(text)).show()
        }
    }

    private fun size(): IntArray {
        val wm = ApplicationLoader.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(m)
        var w = m.widthPixels
        var h = m.heightPixels
        val cap = when (InuConfig.SCREEN_RECORD_QUALITY.value) {
            0 -> 720
            1 -> 1080
            else -> Int.MAX_VALUE
        }
        val short = minOf(w, h)
        if (short > cap) {
            val f = cap.toFloat() / short
            w = (w * f).toInt()
            h = (h * f).toInt()
        }
        w = w / 16 * 16
        h = h / 16 * 16
        return intArrayOf(w.coerceAtLeast(16), h.coerceAtLeast(16), m.densityDpi)
    }

    private class Pcm(val mic: Boolean, val data: ShortArray, val rate: Int, val atNanos: Long)

    private class Session(val projection: MediaProjection, val file: File) {
        private val thread = HandlerThread("InuScreenRec").apply { start() }
        private val handler = Handler(thread.looper)
        private var video: MediaCodec? = null
        private var audio: MediaCodec? = null
        private var display: VirtualDisplay? = null
        private var surface: Surface? = null
        private var muxer: MediaMuxer? = null
        private var videoTrack = -1
        private var audioTrack = -1
        private var muxing = false
        private val pending = ArrayList<Triple<Boolean, ByteBuffer, MediaCodec.BufferInfo>>()
        private val baseUs = System.nanoTime() / 1000
        private val startedAt = System.currentTimeMillis()
        private val pcm = LinkedBlockingQueue<Pcm>()
        private val micBacklog = ArrayDeque<ShortArray>()
        private var micRate = 0
        private var audioRate = 0
        private var audioSamples = 0L
        private var audioStartUs = -1L
        private var firstVideoUs = -1L
        private var videoOffsetUs = 0L
        @Volatile
        private var running = true
        private var audioThread: Thread? = null

        private val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                if (session === this@Session) stop()
            }
        }

        fun begin() {
            val (w, h, dpi) = size().let { Triple(it[0], it[1], it[2]) }
            val fps = if (InuConfig.SCREEN_RECORD_QUALITY.value >= 2) 60 else 30
            val bitrate = (w.toLong() * h * fps / 8).coerceIn(4_000_000L, 40_000_000L).toInt()
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000L / fps)
            }
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.setCallback(object : MediaCodec.Callback() {
                override fun onInputBufferAvailable(c: MediaCodec, index: Int) {}
                override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                    try {
                        val buf = c.getOutputBuffer(index)
                        if (buf != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            if (firstVideoUs < 0) {
                                firstVideoUs = info.presentationTimeUs
                                videoOffsetUs = (System.nanoTime() / 1000 - baseUs).coerceAtLeast(0)
                            }
                            info.presentationTimeUs = (info.presentationTimeUs - firstVideoUs + videoOffsetUs).coerceAtLeast(0)
                            write(true, buf, info)
                        }
                        c.releaseOutputBuffer(index, false)
                    } catch (e: Throwable) {
                        FileLog.e(e)
                    }
                }
                override fun onError(c: MediaCodec, e: MediaCodec.CodecException) = FileLog.e(e)
                override fun onOutputFormatChanged(c: MediaCodec, f: MediaFormat) {
                    synchronized(this@Session) {
                        if (videoTrack < 0) videoTrack = mux().addTrack(f)
                        maybeStart()
                    }
                }
            }, handler)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = codec.createInputSurface()
            codec.start()
            video = codec
            projection.registerCallback(callback, handler)
            display = projection.createVirtualDisplay("InuScreenRecord", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, handler)
            CallRecorder.screenSink = CallRecorder.PcmSink { mic, data, rate -> if (running) pcm.offer(Pcm(mic, data, rate, System.nanoTime())) }
            audioThread = Thread({ audioLoop() }, "InuScreenRecAudio").apply { start() }
            // entiny: a call on the native audio path never feeds the tap, so after a short wait the file goes out with video alone
            handler.postDelayed({ synchronized(this) { maybeStart(force = true) } }, 2_500)
        }

        private fun mux(): MediaMuxer = muxer ?: MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }

        private fun maybeStart(force: Boolean = false) {
            if (muxing || videoTrack < 0) return
            if (audioTrack < 0 && !force) return
            mux().start()
            muxing = true
            for ((isVideo, buf, info) in pending) {
                val track = if (isVideo) videoTrack else audioTrack
                if (track >= 0) muxer?.writeSampleData(track, buf, info)
            }
            pending.clear()
        }

        @Synchronized
        private fun write(isVideo: Boolean, buf: ByteBuffer, info: MediaCodec.BufferInfo) {
            if (!isVideo && audioTrack < 0) return
            if (muxing) {
                muxer?.writeSampleData(if (isVideo) videoTrack else audioTrack, buf, info)
            } else if (pending.size < 600) {
                val copy = ByteBuffer.allocate(info.size)
                buf.position(info.offset)
                buf.limit(info.offset + info.size)
                copy.put(buf)
                copy.flip()
                val i = MediaCodec.BufferInfo().apply { set(0, info.size, info.presentationTimeUs, info.flags) }
                pending.add(Triple(isVideo, copy, i))
            }
        }

        private fun audioLoop() {
            try {
                while (running || pcm.isNotEmpty()) {
                    val f = try { pcm.poll(200, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { null } ?: continue
                    if (f.mic) {
                        micRate = f.rate
                        micBacklog.addLast(f.data)
                        while (micBacklog.size > 25) micBacklog.removeFirst()
                        continue
                    }
                    if (audio == null) openAudio(f.rate, f.atNanos)
                    if (f.rate != audioRate) continue
                    val mixed = f.data.copyOf()
                    micBacklog.removeFirstOrNull()?.let { mic ->
                        val aligned = if (micRate == audioRate || micRate == 0) mic else resample(mic, micRate, audioRate)
                        for (i in mixed.indices) mixed[i] = (mixed[i] + (aligned.getOrNull(i)?.toInt() ?: 0)).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    }
                    encodeAudio(mixed, false)
                }
                if (audio != null) encodeAudio(ShortArray(0), true)
            } catch (e: Throwable) {
                FileLog.e(e)
            }
        }

        private fun resample(src: ShortArray, from: Int, to: Int): ShortArray {
            val n = (src.size.toLong() * to / from).toInt()
            return ShortArray(n) { i -> src[((i.toLong() * from / to).toInt()).coerceAtMost(src.size - 1)] }
        }

        private fun openAudio(rate: Int, atNanos: Long) {
            audioRate = rate
            audioStartUs = (atNanos / 1000 - baseUs).coerceAtLeast(0)
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            audio = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
        }

        private fun encodeAudio(data: ShortArray, end: Boolean) {
            val c = audio ?: return
            var offset = 0
            do {
                val index = c.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    val buf = c.getInputBuffer(index) ?: return
                    buf.clear()
                    buf.order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    val count = minOf(data.size - offset, buf.remaining() / 2)
                    for (i in 0 until count) buf.putShort(data[offset + i])
                    val pts = audioStartUs + audioSamples * 1_000_000L / audioRate
                    audioSamples += count
                    offset += count
                    val last = end && offset >= data.size
                    c.queueInputBuffer(index, 0, count * 2, pts, if (last) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                }
                drainAudio(end && offset >= data.size)
            } while (offset < data.size)
        }

        private fun drainAudio(end: Boolean) {
            val c = audio ?: return
            val info = MediaCodec.BufferInfo()
            var idle = 0
            while (true) {
                val out = c.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                when {
                    out == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!end || ++idle > 50) return
                    out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> synchronized(this) {
                        if (audioTrack < 0 && !muxing) audioTrack = mux().addTrack(c.outputFormat)
                        maybeStart()
                    }
                    out >= 0 -> {
                        val buf = c.getOutputBuffer(out)
                        if (buf != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) write(false, buf, info)
                        c.releaseOutputBuffer(out, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
        }

        fun end() {
            running = false
            CallRecorder.screenSink = null
            Thread({
                try {
                    runCatching { audioThread?.join(3_000) }
                    runCatching { display?.release() }
                    runCatching { projection.unregisterCallback(callback) }
                    runCatching { projection.stop() }
                    runCatching { video?.signalEndOfInputStream() }
                    Thread.sleep(400)
                    synchronized(this) {
                        runCatching { video?.stop() }
                        runCatching { video?.release() }
                        runCatching { audio?.stop() }
                        runCatching { audio?.release() }
                        runCatching { surface?.release() }
                        if (muxing) runCatching { muxer?.stop() }
                        runCatching { muxer?.release() }
                    }
                    thread.quitSafely()
                    publish()
                } catch (e: Throwable) {
                    FileLog.e(e)
                    bulletin(LocaleController.getString(R.string.InuScreenRecordFailed), false)
                }
            }, "InuScreenRecStop").start()
        }

        private fun publish() {
            if (!muxing || !file.exists() || file.length() < 1024 || System.currentTimeMillis() - startedAt < 1000) {
                file.delete()
                bulletin(LocaleController.getString(R.string.InuScreenRecordFailed), false)
                return
            }
            val ok = if (Build.VERSION.SDK_INT >= 29) {
                MediaController.saveFileInternal(1, file, file.name) != null
            } else {
                val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MOVIES), InuConfig.DOWNLOAD_DIRECTORY.value).apply { mkdirs() }
                val dest = File(dir, file.name)
                file.copyTo(dest, overwrite = true)
                android.media.MediaScannerConnection.scanFile(ApplicationLoader.applicationContext, arrayOf(dest.absolutePath), arrayOf("video/mp4"), null)
                true
            }
            file.delete()
            bulletin(LocaleController.getString(if (ok) R.string.InuScreenRecordSaved else R.string.InuScreenRecordFailed), ok)
        }
    }
}
