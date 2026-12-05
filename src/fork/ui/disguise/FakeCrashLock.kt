package desu.inugram.ui.disguise

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig

// entiny: while telegram is locked, a fake "app has stopped" dialog covers the passcode; a long press on its title reveals the passcode, "close app" just leaves
object FakeCrashLock {
    private var overlay: View? = null
    private var revealed = false

    @JvmStatic
    fun onResume(activity: Activity) {
        if (!InuConfig.FAKE_CRASH_LOCK.value || SharedConfig.passcodeHash.isEmpty()) {
            remove()
            return
        }
        if (CalculatorLock.isShowing()) return
        AndroidUtilities.runOnUIThread({
            if (SharedConfig.appLocked && !revealed) show(activity) else if (!SharedConfig.appLocked) remove()
        }, 150)
    }

    @JvmStatic
    fun onPause() {
        revealed = false
    }

    private fun remove() {
        val v = overlay ?: return
        (v.parent as? ViewGroup)?.removeView(v)
        overlay = null
    }

    @SuppressLint("SetTextI18n")
    private fun show(activity: Activity) {
        val root = activity.window?.decorView as? ViewGroup ?: return
        if (overlay?.parent === root) return
        remove()
        val container = FrameLayout(activity).apply {
            setBackgroundColor(0xCC000000.toInt())
            isClickable = true
            isFocusable = true
        }
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = AndroidUtilities.dp(24f).toFloat()
                setColor(0xFF2B2B2F.toInt())
            }
            setPadding(AndroidUtilities.dp(24f), AndroidUtilities.dp(22f), AndroidUtilities.dp(24f), AndroidUtilities.dp(10f))
        }
        val title = TextView(activity).apply {
            text = LocaleController.formatString(R.string.InuFakeCrashTitle, LocaleController.getString(R.string.AppName))
            setTextColor(Color.WHITE)
            textSize = 19f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setOnLongClickListener {
                revealed = true
                remove()
                (activity as? org.telegram.ui.LaunchActivity)?.inu_retryFingerprint()
                true
            }
        }
        card.addView(title)
        card.addView(TextView(activity).apply {
            text = LocaleController.getString(R.string.InuFakeCrashText)
            setTextColor(0xFFBBBBC0.toInt())
            textSize = 15f
            setPadding(0, AndroidUtilities.dp(12f), 0, AndroidUtilities.dp(14f))
        })
        fun action(label: Int, onClick: () -> Unit) = TextView(activity).apply {
            text = LocaleController.getString(label)
            setTextColor(0xFF8AB4F8.toInt())
            textSize = 16f
            setPadding(0, AndroidUtilities.dp(12f), 0, AndroidUtilities.dp(12f))
            setOnClickListener { onClick() }
        }
        card.addView(action(R.string.InuFakeCrashInfo) { })
        card.addView(action(R.string.InuFakeCrashClose) { activity.moveTaskToBack(true) })
        container.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
            leftMargin = AndroidUtilities.dp(32f)
            rightMargin = AndroidUtilities.dp(32f)
        })
        root.addView(container, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        overlay = container
    }

    @JvmStatic
    fun isShowing(): Boolean = overlay?.parent != null
}
