package desu.inugram.helpers.identity

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import androidx.core.graphics.ColorUtils
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.ImageReceiver
import org.telegram.messenger.R
import org.telegram.ui.Components.AnimatedFileDrawable
import java.io.File

// entiny: the owner's profile header plays a looping silent video behind the centred avatar, name, username and id
object OwnerHeader {
    private const val FILE = "inu_owner_header_v1.mp4"

    private val scrim = Paint()
    private val fade = Paint()
    private var fadeHeight = 0
    private var fadeColor = 0

    private fun videoFile(): File? = try {
        val dir = File(ApplicationLoader.applicationContext.filesDir, "inu_owner")
        dir.mkdirs()
        val file = File(dir, FILE)
        if (!file.exists() || file.length() == 0L) {
            val tmp = File(dir, "$FILE.tmp")
            ApplicationLoader.applicationContext.resources.openRawResource(R.raw.inu_owner_header).use { input ->
                tmp.outputStream().use { input.copyTo(it) }
            }
            tmp.renameTo(file)
        }
        file
    } catch (e: Throwable) {
        FileLog.e(e)
        null
    }

    @JvmStatic
    fun create(parent: View, userId: Long, account: Int): ImageReceiver? {
        if (!DevIdentity.isDev(userId)) return null
        return try {
            val file = videoFile() ?: return null
            val receiver = ImageReceiver(parent)
            receiver.setAllowStartAnimation(true)
            receiver.setAutoRepeat(1)
            receiver.setAllowDecodeSingleFrame(true)
            receiver.setImageBitmap(AnimatedFileDrawable(file, true, 0, 0, null, null, null, 0, account, false, null))
            parent.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    receiver.onAttachedToWindow()
                }

                override fun onViewDetachedFromWindow(v: View) {
                    receiver.onDetachedFromWindow()
                }
            })
            if (parent.isAttachedToWindow) receiver.onAttachedToWindow()
            receiver
        } catch (e: Throwable) {
            FileLog.e(e)
            null
        }
    }

    // entiny: the scrim follows the title colour: dark under light text, light under dark text, so the name stays readable on any theme
    @JvmStatic
    fun draw(receiver: ImageReceiver?, canvas: Canvas, width: Int, height: Int, textColor: Int, pageColor: Int) {
        if (receiver == null || width <= 0 || height <= 0) return
        try {
            canvas.save()
            canvas.clipRect(0, 0, width, height)
            receiver.setImageCoords(0f, 0f, width.toFloat(), height.toFloat())
            receiver.draw(canvas)
            val lightText = ColorUtils.calculateLuminance(textColor) > 0.5
            scrim.color = if (lightText) 0x59000000 else 0x8CFFFFFF.toInt()
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrim)
            if (fadeHeight != height || fadeColor != pageColor) {
                fadeHeight = height
                fadeColor = pageColor
                fade.shader = LinearGradient(0f, height * 0.55f, 0f, height.toFloat(), Color.TRANSPARENT, pageColor, Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, height * 0.55f, width.toFloat(), height.toFloat(), fade)
            canvas.restore()
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }
}
