package desu.inugram.helpers.media

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.VideoEditedInfo
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

// entiny: any video becomes a round video message: the centre square is cut, scaled to 480 and cut to the first minute, then sent as if recorded with the round camera
object RoundVideoMaker {
    private const val SIZE = 480
    private const val BITRATE = 1_600_000
    private const val FPS = 30
    private const val MAX_US = 60_000_000L
    private const val TIMEOUT_US = 10_000L

    fun canMake(message: MessageObject?): Boolean =
        message != null && message.isVideo && !message.isRoundVideo && !message.isGif

    fun start(fragment: ChatActivity, message: MessageObject) {
        MediaFetch.ensure(fragment, message) { source -> convertAndSend(fragment, source) }
    }

    private fun convertAndSend(fragment: ChatActivity, source: String) {
        val context = fragment.parentActivity ?: return
        val progress = AlertDialog(context, AlertDialog.ALERT_TYPE_LOADING)
        progress.setCanCancel(false)
        progress.show()
        val dialogId = fragment.dialogId
        val out = File(FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE), "inu_round_" + System.nanoTime() + ".mp4")
        Thread {
            val durationUs = try {
                convert(source, out) { p -> AndroidUtilities.runOnUIThread { progress.setProgress((p * 100).toInt()) } }
            } catch (e: Throwable) {
                FileLog.e(e)
                -1L
            }
            AndroidUtilities.runOnUIThread {
                runCatching { progress.dismiss() }
                if (durationUs <= 0 || !out.exists() || out.length() == 0L) {
                    out.delete()
                    BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.InuRoundVideoFailed)).show()
                    return@runOnUIThread
                }
                send(fragment, dialogId, out, durationUs / 1000)
            }
        }.start()
    }

    private fun send(fragment: ChatActivity, dialogId: Long, file: File, durationMs: Long) {
        val info = VideoEditedInfo().apply {
            startTime = -1
            endTime = -1
            estimatedDuration = durationMs
            originalDuration = durationMs
            estimatedSize = file.length()
            roundVideo = true
            framerate = FPS
            resultWidth = SIZE
            originalWidth = SIZE
            resultHeight = SIZE
            originalHeight = SIZE
            bitrate = BITRATE
            originalPath = file.absolutePath
        }
        SendMessagesHelper.prepareSendingVideo(
            fragment.accountInstance, file.absolutePath, info, null, null, dialogId, null, fragment.threadMessage, null, null, null,
            0, null, true, 0, 0, false, false, null, fragment.messageChatSendParams, 0, 0,
        )
    }

    // ---- transcoding

    private fun convert(source: String, out: File, onProgress: (Float) -> Unit): Long {
        val videoEx = MediaExtractor().apply { setDataSource(source) }
        val videoTrack = (0 until videoEx.trackCount).firstOrNull { videoEx.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
            ?: run { videoEx.release(); return -1 }
        videoEx.selectTrack(videoTrack)
        val inFormat = videoEx.getTrackFormat(videoTrack)
        val rotation = if (inFormat.containsKey("rotation-degrees")) inFormat.getInteger("rotation-degrees") else rotationOf(source)
        val total = (if (inFormat.containsKey(MediaFormat.KEY_DURATION)) inFormat.getLong(MediaFormat.KEY_DURATION) else MAX_US).coerceAtMost(MAX_US).coerceAtLeast(1)

        val audioEx = MediaExtractor().apply { setDataSource(source) }
        val audioTrack = (0 until audioEx.trackCount).firstOrNull { audioEx.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm" }
        if (audioTrack != null) audioEx.selectTrack(audioTrack)

        val outFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, SIZE, SIZE).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(outFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val egl = Egl(encoder.createInputSurface())
        encoder.start()
        egl.makeCurrent()
        val renderer = Renderer()
        val frames = FrameWaiter()
        val surfaceTexture = SurfaceTexture(renderer.texture)
        surfaceTexture.setOnFrameAvailableListener({ frames.signal() }, frames.handler)
        val decoderSurface = Surface(surfaceTexture)
        val decoder = MediaCodec.createDecoderByType(inFormat.getString(MediaFormat.KEY_MIME)!!)
        decoder.configure(inFormat, decoderSurface, null, 0)
        decoder.start()

        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer.setOrientationHint(((rotation % 360) + 360) % 360)
        val muxAudio = audioTrack?.let { muxer.addTrack(audioEx.getTrackFormat(it)) } ?: -1
        var muxVideo = -1
        var muxerStarted = false
        var srcW = inFormat.getInteger(MediaFormat.KEY_WIDTH)
        var srcH = inFormat.getInteger(MediaFormat.KEY_HEIGHT)
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var decodeDone = false
        var encodeDone = false
        var lastPts = 0L
        try {
            while (!encodeDone) {
                if (!inputDone) {
                    val index = decoder.dequeueInputBuffer(TIMEOUT_US)
                    if (index >= 0) {
                        val buffer = decoder.getInputBuffer(index)!!
                        val size = videoEx.readSampleData(buffer, 0)
                        if (size < 0 || videoEx.sampleTime > MAX_US) {
                            decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(index, 0, size, videoEx.sampleTime, 0)
                            videoEx.advance()
                        }
                    }
                }
                if (!decodeDone) {
                    val index = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = decoder.outputFormat
                        srcW = f.getInteger(MediaFormat.KEY_WIDTH)
                        srcH = f.getInteger(MediaFormat.KEY_HEIGHT)
                        if (f.containsKey("crop-right") && f.containsKey("crop-left")) srcW = f.getInteger("crop-right") - f.getInteger("crop-left") + 1
                        if (f.containsKey("crop-bottom") && f.containsKey("crop-top")) srcH = f.getInteger("crop-bottom") - f.getInteger("crop-top") + 1
                    } else if (index >= 0) {
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        val render = info.size > 0 && info.presentationTimeUs <= MAX_US
                        decoder.releaseOutputBuffer(index, render)
                        if (render && frames.await()) {
                            surfaceTexture.updateTexImage()
                            renderer.draw(surfaceTexture, srcW, srcH)
                            egl.present(info.presentationTimeUs * 1000)
                            lastPts = info.presentationTimeUs
                            onProgress((lastPts.toFloat() / total).coerceIn(0f, 1f))
                        }
                        if (eos || info.presentationTimeUs > MAX_US) {
                            encoder.signalEndOfInputStream()
                            decodeDone = true
                        }
                    }
                }
                while (true) {
                    val index = encoder.dequeueOutputBuffer(info, if (decodeDone) TIMEOUT_US else 0)
                    if (index == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        muxVideo = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        muxerStarted = true
                        continue
                    }
                    if (index < 0) continue
                    val buffer = encoder.getOutputBuffer(index)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && muxerStarted) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        muxer.writeSampleData(muxVideo, buffer, info)
                    }
                    encoder.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        encodeDone = true
                        break
                    }
                }
            }
            if (muxerStarted && muxAudio >= 0) {
                val buffer = ByteBuffer.allocate(256 * 1024)
                val audioInfo = MediaCodec.BufferInfo()
                while (true) {
                    val size = audioEx.readSampleData(buffer, 0)
                    if (size < 0 || audioEx.sampleTime > MAX_US) break
                    audioInfo.set(0, size, audioEx.sampleTime, if (audioEx.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    muxer.writeSampleData(muxAudio, buffer, audioInfo)
                    audioEx.advance()
                }
            }
        } finally {
            runCatching { decoder.stop() }
            runCatching { decoder.release() }
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            runCatching { if (muxerStarted) muxer.stop() }
            runCatching { muxer.release() }
            runCatching { decoderSurface.release() }
            runCatching { surfaceTexture.release() }
            runCatching { renderer.release() }
            runCatching { egl.release() }
            frames.quit()
            videoEx.release()
            audioEx.release()
        }
        return if (muxerStarted) lastPts.coerceAtLeast(1) else -1
    }

    private fun rotationOf(path: String): Int = try {
        val r = android.media.MediaMetadataRetriever()
        r.setDataSource(path)
        val v = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        r.release()
        v
    } catch (_: Throwable) {
        0
    }

    private class FrameWaiter {
        private val thread = HandlerThread("inu-round-frames").apply { start() }
        val handler = Handler(thread.looper)
        private val lock = Object()
        private var available = false

        fun signal() {
            synchronized(lock) {
                available = true
                lock.notifyAll()
            }
        }

        fun await(): Boolean {
            synchronized(lock) {
                val until = System.currentTimeMillis() + 2_500
                while (!available) {
                    val left = until - System.currentTimeMillis()
                    if (left <= 0) return false
                    lock.wait(left)
                }
                available = false
                return true
            }
        }

        fun quit() {
            thread.quitSafely()
        }
    }

    private class Egl(private val surface: Surface) {
        private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private val context: EGLContext
        private val eglSurface: EGLSurface

        init {
            val version = IntArray(2)
            EGL14.eglInitialize(display, version, 0, version, 1)
            val attribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, 0x3142, 1, EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0)
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            eglSurface = EGL14.eglCreateWindowSurface(display, configs[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
        }

        fun makeCurrent() {
            EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)
        }

        fun present(nanos: Long) {
            EGLExt.eglPresentationTimeANDROID(display, eglSurface, nanos)
            EGL14.eglSwapBuffers(display, eglSurface)
        }

        fun release() {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, eglSurface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
            surface.release()
        }
    }

    private class Renderer {
        val texture: Int
        private val program: Int
        private val positions: FloatBuffer = floats(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        private val coords: FloatBuffer = floats(FloatArray(8))
        private val st = FloatArray(16)

        init {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            texture = ids[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            program = link(
                "uniform mat4 uST;attribute vec4 aPos;attribute vec4 aTex;varying vec2 vTex;void main(){gl_Position=aPos;vTex=(uST*aTex).xy;}",
                "#extension GL_OES_EGL_image_external : require\nprecision mediump float;varying vec2 vTex;uniform samplerExternalOES sTex;void main(){gl_FragColor=texture2D(sTex,vTex);}",
            )
        }

        fun draw(surface: SurfaceTexture, w: Int, h: Int) {
            surface.getTransformMatrix(st)
            var u0 = 0f
            var u1 = 1f
            var v0 = 0f
            var v1 = 1f
            if (w > h) {
                val f = h.toFloat() / w
                u0 = (1f - f) / 2f
                u1 = u0 + f
            } else if (h > w) {
                val f = w.toFloat() / h
                v0 = (1f - f) / 2f
                v1 = v0 + f
            }
            coords.position(0)
            coords.put(floatArrayOf(u0, v0, u1, v0, u0, v1, u1, v1)).position(0)
            GLES20.glViewport(0, 0, SIZE, SIZE)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glUseProgram(program)
            val aPos = GLES20.glGetAttribLocation(program, "aPos")
            val aTex = GLES20.glGetAttribLocation(program, "aTex")
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uST"), 1, false, st, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, positions)
            GLES20.glEnableVertexAttribArray(aTex)
            GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 0, coords)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        fun release() {
            GLES20.glDeleteProgram(program)
            GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
        }

        private fun floats(data: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(data); position(0) }

        private fun shader(type: Int, source: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, source)
            GLES20.glCompileShader(s)
            return s
        }

        private fun link(vertex: String, fragment: String): Int {
            val p = GLES20.glCreateProgram()
            GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, vertex))
            GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, fragment))
            GLES20.glLinkProgram(p)
            return p
        }
    }
}
