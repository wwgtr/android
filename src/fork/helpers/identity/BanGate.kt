package desu.inugram.helpers.identity

import android.app.Activity
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.UserConfig

// entiny: accounts the owner barred from this build see one line and nothing else, the check covers every logged in account
object BanGate {
    private const val TEXT = "متى تتأدب؟"
    private val banned = longArrayOf(8573263200L, 256984538L, 1808775269L)
    private var cover: FrameLayout? = null
    private var activityRef: java.lang.ref.WeakReference<Activity>? = null

    @JvmStatic
    fun anyBanned(): Boolean = try {
        (0 until UserConfig.MAX_ACCOUNT_COUNT).any { a ->
            val config = UserConfig.getInstance(a)
            config.isClientActivated && banned.contains(config.clientUserId)
        }
    } catch (_: Throwable) {
        false
    }

    private val loop = object : Runnable {
        override fun run() {
            activityRef?.get()?.let { apply(it) }
            AndroidUtilities.runOnUIThread(this, 3_000)
        }
    }

    fun onResume(activity: Activity) {
        activityRef = java.lang.ref.WeakReference(activity)
        apply(activity)
        AndroidUtilities.cancelRunOnUIThread(loop)
        AndroidUtilities.runOnUIThread(loop, 3_000)
    }

    fun onPause() {
        AndroidUtilities.cancelRunOnUIThread(loop)
    }

    private fun apply(activity: Activity) {
        try {
            if (!anyBanned()) {
                cover?.let { (it.parent as? ViewGroup)?.removeView(it) }
                cover = null
                return
            }
            val root = activity.window?.decorView as? ViewGroup ?: return
            val existing = cover
            if (existing != null && existing.parent === root) {
                existing.bringToFront()
                return
            }
            activity.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            AndroidUtilities.hideKeyboard(root)
            val view = FrameLayout(activity).apply {
                setBackgroundColor(Color.BLACK)
                isClickable = true
                isFocusable = true
                isFocusableInTouchMode = true
                setOnTouchListener { _, _ -> true }
                addView(TextView(activity).apply {
                    text = TEXT
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 26f)
                    typeface = AndroidUtilities.bold()
                    gravity = Gravity.CENTER
                }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
                elevation = AndroidUtilities.dp(100f).toFloat()
            }
            root.addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            view.requestFocus()
            cover = view
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    fun notificationText(): String = TEXT
}
