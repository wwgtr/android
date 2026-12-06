package desu.inugram.helpers.calls

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.messenger.voip.VoIPService
import org.telegram.ui.Components.BulletinFactory
import org.webrtc.audio.InuPlayoutTap
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

// entiny: both sides of a private call, the mic from the sdk record callback and the peer from the playout loop, mixed to mono aac
object CallRecorder {
    private const val BITRATE = 128_000
    private const val MAX_LAG_FRAMES = 20

    private class Frame(val mic: Boolean, val pcm: ShortArray, val rate: Int)

    @Volatile
    private var session: Session? = null

    fun dir(): File = File(ApplicationLoader.applicationContext.filesDir, "call_recordings").apply { mkdirs() }

    fun recordings(): List<File> {
        val keepDays = InuConfig.CALL_RECORDING_KEEP_DAYS.value
        val files = dir().listFiles { f -> f.name.endsWith(".m4a") }?.toMutableList() ?: return emptyList()
        if (keepDays > 0) {
            val limit = System.currentTimeMillis() - keepDays * 86_400_000L
            files.removeAll { f -> (f.lastModified() < limit && !isActive(f)).also { old -> if (old) delete(f) } }
        }
        return files.sortedByDescending { it.lastModified() }
    }

    private fun isActive(f: File): Boolean = session?.let { it.file == f } == true

    fun meta(file: File): org.json.JSONObject? = runCatching { File(file.path + ".json").takeIf { it.exists() }?.let { org.json.JSONObject(it.readText()) } }.getOrNull()

    fun delete(file: File) {
        file.delete()
        File(file.path + ".json").delete()
    }

    fun rename(file: File, name: String): Boolean {
        val target = File(file.parentFile, "$name.m4a")
        if (target.exists() || !file.renameTo(target)) return false
        File(file.path + ".json").takeIf { it.exists() }?.renameTo(File(target.path + ".json"))
        return true
    }

    fun isRecording(): Boolean = session != null

    @JvmStatic
    // entiny: the java audio path is only forced when this call will really be recorded, other calls keep the native path
    fun forceJava(): Boolean {
        if (InuConfig.SCREEN_RECORDING.value) return true
        if (!InuConfig.CALL_RECORDING.value) return false
        val service = VoIPService.getSharedInstance() ?: return true
        if (service.groupCall != null) return InuConfig.CALL_RECORDING_GROUPS.value
        val user = service.user ?: return true
        return !InuConfig.CALL_RECORDING_ONLY_CHOSEN.value || InuConfig.CALL_RECORDING_USERS.value.contains(user.id.toString())
    }

    @JvmStatic
    fun onState(service: VoIPService, state: Int) {
        if (state == VoIPService.STATE_ENDED || state == VoIPService.STATE_HANGING_UP || state == VoIPService.STATE_FAILED) ScreenRecorder.stop()
        // entiny: group calls and channel live streams record too, unless that is switched off
        if (service.groupCall != null && !InuConfig.CALL_RECORDING_GROUPS.value) return
        when (state) {
            VoIPService.STATE_ESTABLISHED -> if (InuConfig.CALL_RECORDING.value && session == null) start(service)
            VoIPService.STATE_ENDED, VoIPService.STATE_HANGING_UP, VoIPService.STATE_FAILED, VoIPService.STATE_BUSY -> stop()
        }
    }

    @JvmStatic
    fun onMic(data: ByteArray?, rate: Int, channels: Int) {
        if (data == null) return
        val s = session
        val sink = screenSink
        if (s == null && sink == null) return
        val mono = toMono(data, data.size, channels)
        s?.queue?.offer(Frame(true, mono, rate))
        sink?.onPcm(true, mono, rate)
    }

    fun interface PcmSink {
        fun onPcm(mic: Boolean, pcm: ShortArray, rate: Int)
    }

    // entiny: the screen recorder listens to the same mixed call audio as the recorder
    @Volatile
    var screenSink: PcmSink? = null
        set(value) {
            field = value
            updateTap()
        }

    private fun updateTap() {
        InuPlayoutTap.listener = if (session != null || screenSink != null) playoutListener else null
    }

    private val playoutListener = InuPlayoutTap.Listener { buffer, size, rate, channels ->
        val s = session
        val sink = screenSink
        if (s == null && sink == null) return@Listener
        val bytes = ByteArray(size)
        val dup = buffer.duplicate()
        dup.position(0)
        dup.get(bytes, 0, size)
        val mono = toMono(bytes, size, channels)
        s?.queue?.offer(Frame(false, mono, rate))
        sink?.onPcm(false, mono, rate)
    }

    private fun toMono(bytes: ByteArray, size: Int, channels: Int): ShortArray {
        val shorts = ByteBuffer.wrap(bytes, 0, size).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val total = shorts.remaining()
        if (channels <= 1) return ShortArray(total).also { shorts.get(it) }
        val all = ShortArray(total).also { shorts.get(it) }
        val out = ShortArray(total / channels)
        for (i in out.indices) {
            var sum = 0
            for (c in 0 until channels) sum += all[i * channels + c]
            out[i] = (sum / channels).toShort()
        }
        return out
    }

    private fun start(service: VoIPService) {
        val user = service.user
        if (user != null && InuConfig.CALL_RECORDING_ONLY_CHOSEN.value && !InuConfig.CALL_RECORDING_USERS.value.contains(user.id.toString())) return
        val name = (user?.let { UserObject.getUserName(it) } ?: service.chat?.title ?: "call").replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifEmpty { "call" }
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val file = File(dir(), "${name}_$stamp.m4a")
        // entiny: who the call was with is kept beside the recording, so the list can show the person, not just a file name
        runCatching {
            val chat = service.chat
            val meta = org.json.JSONObject()
                .put("peer", user?.id ?: chat?.let { -it.id } ?: 0L)
                .put("name", user?.let { UserObject.getUserName(it) } ?: chat?.title ?: "")
                .put("username", user?.username ?: chat?.username ?: "")
                .put("group", service.groupCall != null)
                .put("started", System.currentTimeMillis())
                .put("account", service.account)
            File(file.path + ".json").writeText(meta.toString())
        }
        val s = Session(file)
        session = s
        updateTap()
        s.start()
        AndroidUtilities.runOnUIThread {
            runCatching { BulletinFactory.global().createSimpleBulletin(R.raw.voip_record_start, LocaleController.getString(R.string.InuCallRecordingStarted)).show() }
        }
    }

    @JvmStatic
    fun stop() {
        val s = session ?: return
        session = null
        runCatching {
            val f = File(s.file.path + ".json")
            if (f.exists()) f.writeText(org.json.JSONObject(f.readText()).put("ended", System.currentTimeMillis()).toString())
        }
        updateTap()
        s.finish()
    }

    private class Session(val file: File) : Thread("InuCallRecorder") {
        val queue = LinkedBlockingQueue<Frame>()
        @Volatile
        private var running = true
        private var codec: MediaCodec? = null
        private var muxer: MediaMuxer? = null
        private var track = -1
        private var muxing = false
        private var rate = 0
        private var samplesWritten = 0L
        private val micBacklog = ArrayDeque<ShortArray>()
        private var micRate = 0

        fun finish() {
            running = false
            interrupt()
        }

        override fun run() {
            try {
                while (running || queue.isNotEmpty()) {
                    val frame = try { queue.poll(200, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { null } ?: continue
                    if (frame.mic) {
                        micRate = frame.rate
                        micBacklog.addLast(frame.pcm)
                        while (micBacklog.size > MAX_LAG_FRAMES) micBacklog.removeFirst()
                        continue
                    }
                    if (codec == null) open(frame.rate)
                    if (frame.rate != rate) continue
                    val mixed = frame.pcm.copyOf()
                    val mic = micBacklog.removeFirstOrNull()
                    if (mic != null) {
                        val aligned = if (micRate == rate || micRate == 0) mic else resample(mic, micRate, rate)
                        for (i in mixed.indices) {
                            val sum = mixed[i] + (aligned.getOrNull(i)?.toInt() ?: 0)
                            mixed[i] = sum.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                        }
                    }
                    encode(mixed, false)
                }
            } catch (e: Throwable) {
                FileLog.e(e)
            } finally {
                close()
            }
        }

        private fun resample(src: ShortArray, from: Int, to: Int): ShortArray {
            val outLen = (src.size.toLong() * to / from).toInt()
            return ShortArray(outLen) { i ->
                val pos = i.toDouble() * from / to
                val a = pos.toInt().coerceAtMost(src.size - 1)
                val b = (a + 1).coerceAtMost(src.size - 1)
                val t = pos - a
                (src[a] * (1 - t) + src[b] * t).toInt().toShort()
            }
        }

        private fun open(sampleRate: Int) {
            rate = sampleRate
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }

        private fun encode(pcm: ShortArray, end: Boolean) {
            val c = codec ?: return
            val index = c.dequeueInputBuffer(10_000)
            if (index >= 0) {
                val input = c.getInputBuffer(index) ?: return
                input.clear()
                val bytes = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                bytes.asShortBuffer().put(pcm)
                val length = minOf(bytes.capacity(), input.remaining())
                input.put(bytes.array(), 0, length)
                val pts = samplesWritten * 1_000_000L / rate
                samplesWritten += length / 2
                c.queueInputBuffer(index, 0, length, pts, if (end) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
            }
            drain(end)
        }

        private fun drain(end: Boolean) {
            val c = codec ?: return
            val m = muxer ?: return
            val info = MediaCodec.BufferInfo()
            var idle = 0
            while (true) {
                val out = c.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                when {
                    out == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!end || ++idle > 50) return
                    out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = m.addTrack(c.outputFormat)
                        m.start()
                        muxing = true
                    }
                    out >= 0 -> {
                        val data = c.getOutputBuffer(out)
                        if (data != null && muxing && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            data.position(info.offset)
                            data.limit(info.offset + info.size)
                            m.writeSampleData(track, data, info)
                        }
                        c.releaseOutputBuffer(out, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
        }

        private fun close() {
            try {
                if (codec != null) encode(ShortArray(0), true)
            } catch (e: Throwable) {
                FileLog.e(e)
            }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { if (muxing) muxer?.stop() }
            runCatching { muxer?.release() }
            if (!muxing || samplesWritten == 0L) {
                file.delete()
                return
            }
            AndroidUtilities.runOnUIThread {
                runCatching { BulletinFactory.global().createSimpleBulletin(R.raw.voip_record_saved, LocaleController.getString(R.string.InuCallRecordingSaved)).show() }
            }
        }
    }
}
