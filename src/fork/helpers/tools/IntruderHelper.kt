package desu.inugram.helpers.tools

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.hardware.Camera
import androidx.core.content.ContextCompat
import desu.inugram.InuConfig
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.Utilities
import java.io.File

// entiny: a silent front-camera shot on a wrong passcode; only when camera permission was already granted
@Suppress("DEPRECATION")
object IntruderHelper {
    private const val MAX_PHOTOS = 30

    @Volatile
    private var busy = false

    fun dir(): File = File(ApplicationLoader.applicationContext.filesDir, "intruders").apply { mkdirs() }

    fun photos(): List<File> = dir().listFiles { f -> f.name.endsWith(".jpg") }?.sortedByDescending { it.lastModified() } ?: emptyList()

    fun clear() {
        dir().listFiles()?.forEach { it.delete() }
    }

    @JvmStatic
    fun onWrongPasscode(context: Context?) {
        PrivacyPlusHelper.onWrongPasscode()
        if (!InuConfig.INTRUDER_SELFIE.value || busy) return
        val ctx = context ?: ApplicationLoader.applicationContext ?: return
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        busy = true
        Utilities.globalQueue.postRunnable { capture() }
    }

    private fun capture() {
        var camera: Camera? = null
        var texture: SurfaceTexture? = null
        try {
            val info = Camera.CameraInfo()
            var front = -1
            for (i in 0 until Camera.getNumberOfCameras()) {
                Camera.getCameraInfo(i, info)
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) {
                    front = i
                    break
                }
            }
            if (front < 0) {
                busy = false
                return
            }
            camera = Camera.open(front)
            texture = SurfaceTexture(10)
            camera.setPreviewTexture(texture)
            camera.startPreview()
            val cam = camera
            val tex = texture
            // entiny: the sensor needs a moment of preview before the first frame is exposed
            Utilities.globalQueue.postRunnable({
                try {
                    cam.takePicture(null, null) { data, c ->
                        try {
                            save(data)
                        } finally {
                            release(c, tex)
                        }
                    }
                } catch (e: Throwable) {
                    FileLog.e(e)
                    release(cam, tex)
                }
            }, 600)
        } catch (e: Throwable) {
            FileLog.e(e)
            release(camera, texture)
        }
    }

    private fun release(camera: Camera?, texture: SurfaceTexture?) {
        try {
            camera?.stopPreview()
            camera?.release()
        } catch (_: Throwable) {
        }
        try {
            texture?.release()
        } catch (_: Throwable) {
        }
        busy = false
    }

    private fun save(data: ByteArray?) {
        if (data == null || data.isEmpty()) return
        try {
            File(dir(), "intruder_${System.currentTimeMillis()}.jpg").writeBytes(data)
            val all = photos()
            if (all.size > MAX_PHOTOS) all.drop(MAX_PHOTOS).forEach { it.delete() }
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }
}
