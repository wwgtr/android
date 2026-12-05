package desu.inugram.helpers.tools

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessageObject
import org.telegram.messenger.SharedConfig

// entiny: a light tint over incoming group bubbles, its hue fixed per sender so each person keeps one colour
object SenderColorHelper {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val hsv = FloatArray(3)

    @JvmStatic
    fun drawTint(canvas: Canvas, message: MessageObject?, left: Int, top: Int, right: Int, bottom: Int) {
        desu.inugram.helpers.identity.DevIdentity.drawEdge(canvas, message, left, top, right, bottom)
        if (!InuConfig.SENDER_COLORS.value || message == null || message.isOutOwner) return
        if (message.dialogId >= 0) return
        val from = message.fromChatId
        if (from == 0L) return
        hsv[0] = ((from * 2654435761L) ushr 8).mod(360L).toFloat()
        hsv[1] = 0.55f
        hsv[2] = 0.85f
        paint.color = Color.HSVToColor(36, hsv)
        val inset = AndroidUtilities.dp(1f).toFloat()
        rect.set(left + AndroidUtilities.dp(6f) + inset, top + inset, right - inset, bottom - inset)
        val radius = AndroidUtilities.dp(SharedConfig.bubbleRadius.toFloat()).toFloat()
        canvas.drawRoundRect(rect, radius, radius, paint)
    }
}
