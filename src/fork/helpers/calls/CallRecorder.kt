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

// entiny: both sides of a call, the mic from the sdk record callback and the peer from the playout loop, levelled and mixed to aac, mono or mic left and peer right
object CallRecorder {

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

    // entiny: a sample fifo per side; the recorder thread takes 10 ms from each by the wall clock, so both voices stay in step, gaps become silence and the file lasts as long as the call
    private class Fifo {
        private var buf = ShortArray(OUT_RATE)
        private var head = 0
        var size = 0
            private set

        fun push(src: ShortArray) {
            if (size + src.size > buf.size) {
                val grown = ShortArray(maxOf(buf.size * 2, size + src.size))
                for (k in 0 until size) grown[k] = buf[(head + k) % buf.size]
                buf = grown
                head = 0
            }
            for (v in src) {
                buf[(head + size) % buf.size] = v
                size++
            }
        }

        fun take(out: FloatArray) {
            for (k in out.indices) {
                if (size > 0) {
                    out[k] = buf[head].toFloat()
                    head = (head + 1) % buf.size
                    size--
                } else {
                    out[k] = 0f
                }
            }
        }

        fun drop(n: Int) {
            val d = minOf(n, size)
            head = (head + d) % buf.size
            size -= d
        }
    }

    // entiny: linear resampling that keeps its position across chunks, so a 16 khz bluetooth mic or a changed playout rate joins the 48 khz timeline without clicks
    private class Resampler {
        private var from = 0
        private var pos = 0.0
        private var last = 0f

        fun run(src: ShortArray, rate: Int): ShortArray {
            if (rate <= 0) return src
            if (rate != from) {
                from = rate
                pos = 0.0
            }
            if (rate == OUT_RATE) return src
            val step = rate.toDouble() / OUT_RATE
            val out = ArrayList<Short>((src.size * OUT_RATE / rate) + 2)
            while (pos < src.size) {
                val a = pos.toInt()
                val t = (pos - a).toFloat()
                val s0 = if (a == 0) last else src[a - 1].toFloat()
                val s1 = src[a].toFloat()
                out.add((s0 + (s1 - s0) * t).toInt().toShort())
                pos += step
            }
            pos -= src.size
            if (src.isNotEmpty()) last = src[src.size - 1].toFloat()
            return out.toShortArray()
        }
    }

    // entiny: slow automatic gain toward a common speech level, only moved by chunks that hold speech so silence is not pumped up
    private class Leveler {
        var gain = 1f
            private set

        fun update(rms: Float) {
            if (rms < NOISE_RMS) return
            val target = (TARGET_RMS / rms).coerceIn(MIN_GAIN, MAX_GAIN)
            gain += (target - gain) * if (target < gain) 0.25f else 0.03f
        }
    }

    private const val OUT_RATE = 48_000
    private const val CHUNK = OUT_RATE / 100
    private const val LATENCY_SAMPLES = OUT_RATE * 80 / 1000
    private const val MAX_BACKLOG = OUT_RATE * 160 / 1000
    private const val NOISE_RMS = 350f
    private const val TARGET_RMS = 4_000f
    private const val MIN_GAIN = 0.4f
    private const val MAX_GAIN = 4f
    private const val FULL = 32_767f
    private const val KNEE = 24_000f

    private fun rms(x: FloatArray): Float {
        var sum = 0.0
        for (v in x) sum += v * v
        return kotlin.math.sqrt(sum / x.size).toFloat()
    }

    // entiny: soft knee limiter: below the knee the signal passes untouched, above it is bent smoothly toward full scale instead of being cut flat
    private fun limit(v: Float): Short {
        val a = kotlin.math.abs(v)
        if (a <= KNEE) return v.toInt().toShort()
        val over = a - KNEE
        val room = FULL - KNEE
        val bent = KNEE + room * over / (over + room)
        return (if (v < 0) -bent else bent).toInt().toShort()
    }

    private fun speakerOn(): Boolean = try {
        val am = ApplicationLoader.applicationContext.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            am.communicationDevice?.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        } else {
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn
        }
    } catch (_: Throwable) {
        false
    }

    private class Session(val file: File) : Thread("InuCallRecorder") {
        val queue = LinkedBlockingQueue<Frame>()
        @Volatile
        private var running = true
        private var codec: MediaCodec? = null
        private var muxer: MediaMuxer? = null
        private var track = -1
        private var muxing = false
        private var framesWritten = 0L
        private val stereo = InuConfig.CALL_RECORDING_STEREO.value
        private val channels = if (stereo) 2 else 1
        private val bitrate = InuConfig.CALL_RECORDING_BITRATE.value.let { if (it in 32_000..320_000) it else 96_000 } * channels
        private val micFifo = Fifo()
        private val peerFifo = Fifo()
        private val micResampler = Resampler()
        private val peerResampler = Resampler()
        private val micLevel = Leveler()
        private val peerLevel = Leveler()
        private var duck = 1f
        private var echoCheck = 0
        private var speaker = false
        private val micChunk = FloatArray(CHUNK)
        private val peerChunk = FloatArray(CHUNK)
        private var startedAt = 0L
        private var emitted = 0L

        fun finish() {
            running = false
            interrupt()
        }

        override fun run() {
            try {
                open()
                while (running || queue.isNotEmpty()) {
                    val frame = try { queue.poll(5, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { null }
                    if (frame != null) {
                        if (startedAt == 0L) startedAt = System.nanoTime()
                        if (frame.mic) micFifo.push(micResampler.run(frame.pcm, frame.rate)) else peerFifo.push(peerResampler.run(frame.pcm, frame.rate))
                    }
                    pump(false)
                }
                pump(true)
            } catch (e: Throwable) {
                FileLog.e(e)
            } finally {
                close()
            }
        }

        // entiny: chunks are written as wall clock time passes, a little behind it so late frames still find their place; a side that runs ahead is trimmed back, one that falls behind is padded with silence
        private fun pump(flush: Boolean) {
            if (startedAt == 0L) return
            val due = if (flush) emitted + maxOf(micFifo.size, peerFifo.size) else (System.nanoTime() - startedAt) * OUT_RATE / 1_000_000_000L - LATENCY_SAMPLES
            if (micFifo.size > MAX_BACKLOG) micFifo.drop(micFifo.size - LATENCY_SAMPLES)
            if (peerFifo.size > MAX_BACKLOG) peerFifo.drop(peerFifo.size - LATENCY_SAMPLES)
            while (emitted + CHUNK <= due || flush && emitted < due) {
                micFifo.take(micChunk)
                peerFifo.take(peerChunk)
                emitted += CHUNK
                mix()
            }
        }

        private fun mix() {
            val micRms = rms(micChunk)
            val peerRms = rms(peerChunk)
            micLevel.update(micRms)
            peerLevel.update(peerRms)
            if (echoCheck-- <= 0) {
                speaker = speakerOn()
                echoCheck = 50
            }
            // entiny: on the loudspeaker the raw mic also hears the other side; while they speak and the mic is not clearly louder, the mic is turned down so their voice is not recorded twice
            val target = if (speaker && peerRms > 900f && micRms < peerRms * 1.6f) 0.2f else 1f
            duck += (target - duck) * if (target < duck) 0.5f else 0.08f
            val gm = micLevel.gain * duck
            val gp = peerLevel.gain
            val out = ShortArray(CHUNK * channels)
            if (stereo) {
                for (k in 0 until CHUNK) {
                    out[k * 2] = limit(micChunk[k] * gm)
                    out[k * 2 + 1] = limit(peerChunk[k] * gp)
                }
            } else {
                for (k in 0 until CHUNK) out[k] = limit(micChunk[k] * gm + peerChunk[k] * gp)
            }
            encode(out, false)
        }

        private fun open() {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, OUT_RATE, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }

        // entiny: every sample reaches the encoder: when it has no free input buffer its output is drained and the same data is offered again, a chunk is never dropped
        private fun encode(pcm: ShortArray, end: Boolean) {
            val c = codec ?: return
            val bytes = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            bytes.asShortBuffer().put(pcm)
            val data = bytes.array()
            var offset = 0
            var tries = 0
            do {
                val index = c.dequeueInputBuffer(10_000)
                if (index < 0) {
                    drain(false)
                    if (++tries > 200) return
                    continue
                }
                val input = c.getInputBuffer(index) ?: return
                input.clear()
                val length = minOf(data.size - offset, input.remaining())
                input.put(data, offset, length)
                val pts = framesWritten * 1_000_000L / OUT_RATE
                framesWritten += length / (2 * channels)
                offset += length
                val last = end && offset >= data.size
                c.queueInputBuffer(index, 0, length, pts, if (last) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                drain(false)
            } while (offset < data.size)
            if (end) drain(true)
        }

        private fun drain(end: Boolean) {
            val c = codec ?: return
            val m = muxer ?: return
            val info = MediaCodec.BufferInfo()
            var idle = 0
            while (true) {
                val out = c.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                when {
                    out == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!end || ++idle > 100) return
                    out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxing) {
                            track = m.addTrack(c.outputFormat)
                            m.start()
                            muxing = true
                        }
                    }
                    out >= 0 -> {
                        val buffer = c.getOutputBuffer(out)
                        if (buffer != null && muxing && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            m.writeSampleData(track, buffer, info)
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
            if (!muxing || framesWritten == 0L) {
                file.delete()
                return
            }
            AndroidUtilities.runOnUIThread {
                runCatching { BulletinFactory.global().createSimpleBulletin(R.raw.voip_record_saved, LocaleController.getString(R.string.InuCallRecordingSaved)).show() }
            }
        }
    }
}
