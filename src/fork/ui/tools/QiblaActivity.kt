package desu.inugram.ui.tools

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import desu.inugram.helpers.prayer.Qibla
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper
import kotlin.math.abs
import kotlin.math.min

// entiny: a compass that turns with the phone; the kaaba marker sits at the qibla bearing from the saved prayer location and the phone ticks once when it lines up
class QiblaActivity : BaseFragment(), SensorEventListener {
    private var compass: CompassView? = null
    private var status: TextView? = null
    private var aligned = false
    private val rotation = FloatArray(9)
    private val orientation = FloatArray(3)

    private class CompassView(context: Context) : View(context) {
        var heading = 0f
        var qibla: Float? = null
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = AndroidUtilities.dp(3f).toFloat() }
        private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = AndroidUtilities.dp(2f).toFloat() }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = AndroidUtilities.dp(18f).toFloat(); typeface = AndroidUtilities.bold() }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = min(cx, cy) - AndroidUtilities.dp(24f)
            val fg = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)
            val accent = Theme.getColor(Theme.key_featuredStickers_addButton)
            ring.color = fg
            tick.color = fg
            text.color = fg
            canvas.drawCircle(cx, cy, r, ring)
            canvas.save()
            canvas.rotate(-heading, cx, cy)
            for (d in 0 until 360 step 15) {
                canvas.save()
                canvas.rotate(d.toFloat(), cx, cy)
                canvas.drawLine(cx, cy - r, cx, cy - r + AndroidUtilities.dp(if (d % 90 == 0) 18f else 9f), tick)
                canvas.restore()
            }
            canvas.drawText(LocaleController.getString(R.string.InuQiblaNorth), cx, cy - r + AndroidUtilities.dp(40f), text)
            qibla?.let { q ->
                canvas.save()
                canvas.rotate(q, cx, cy)
                fill.color = accent
                val path = Path().apply {
                    moveTo(cx, cy - r + AndroidUtilities.dp(6f))
                    lineTo(cx - AndroidUtilities.dp(14f), cy - r + AndroidUtilities.dp(40f))
                    lineTo(cx + AndroidUtilities.dp(14f), cy - r + AndroidUtilities.dp(40f))
                    close()
                }
                canvas.drawPath(path, fill)
                canvas.drawText("🕋", cx, cy - r + AndroidUtilities.dp(72f), text)
                canvas.restore()
            }
            canvas.restore()
            fill.color = fg
            canvas.drawCircle(cx, cy, AndroidUtilities.dp(6f).toFloat(), fill)
            canvas.drawLine(cx, cy, cx, cy - r * 0.85f, tick)
        }
    }

    override fun createView(context: Context): View {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back)
        actionBar.setTitle(LocaleController.getString(R.string.InuQibla))
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                if (id == -1) finishFragment()
            }
        })
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite))
        }
        val view = CompassView(context).apply { qibla = Qibla.bearingFromSaved()?.toFloat() }
        compass = view
        column.addView(view, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 0, 1f))
        val label = TextView(context).apply {
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(AndroidUtilities.dp(20f), AndroidUtilities.dp(10f), AndroidUtilities.dp(20f), AndroidUtilities.dp(30f))
            text = if (view.qibla == null) LocaleController.getString(R.string.InuQiblaNoLocation)
            else LocaleController.formatString(R.string.InuQiblaBearing, view.qibla!!.toInt())
        }
        status = label
        column.addView(label)
        fragmentView = column
        return column
    }

    override fun onResume() {
        super.onResume()
        val sm = parentActivity?.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    override fun onPause() {
        super.onPause()
        (parentActivity?.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(rotation, event.values)
        SensorManager.getOrientation(rotation, orientation)
        val heading = ((Math.toDegrees(orientation[0].toDouble()) + 360) % 360).toFloat()
        val view = compass ?: return
        view.heading = heading
        view.invalidate()
        val q = view.qibla ?: return
        val diff = abs(((q - heading + 540) % 360) - 180)
        val now = diff < 3f
        if (now && !aligned) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        aligned = now
        status?.text = if (now) LocaleController.getString(R.string.InuQiblaAligned) else LocaleController.formatString(R.string.InuQiblaBearing, q.toInt())
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
