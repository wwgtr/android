package desu.inugram.ui.disguise

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.ui.LauncherIconController

// entiny: a working calculator covers the app until the code is typed followed by "="
object CalculatorLock {
    private const val ALIAS = "org.telegram.messenger.CalculatorIcon"
    private val ACCENTS = intArrayOf(0xFFFF9500.toInt(), 0xFF2F80ED.toInt(), 0xFF27AE60.toInt(), 0xFF9B51E0.toInt())

    private var pausedAt = 0L
    private var unlocked = false
    private var overlay: View? = null

    @JvmStatic
    fun isActive(): Boolean = CalculatorGate.isEnabled()

    fun onPause() {
        if (!isActive()) return
        pausedAt = System.currentTimeMillis()
    }

    fun onResume(activity: Activity) {
        syncLauncherOnce()
        if (!isActive()) {
            remove()
            return
        }
        val afterMs = InuConfig.CALC_LOCK_AFTER.value.coerceAtLeast(0) * 60_000L
        val away = if (pausedAt == 0L) Long.MAX_VALUE else System.currentTimeMillis() - pausedAt
        if (!unlocked || away >= afterMs) {
            unlocked = false
            show(activity)
        }
    }

    fun preview(activity: Activity) {
        unlocked = false
        show(activity)
    }

    @JvmStatic
    fun isShowing(): Boolean = overlay?.parent != null

    private fun unlockNow(activity: Activity) {
        unlocked = true
        remove()
        // entiny: the telegram lock under the calculator held its fingerprint prompt back, ask now that it is visible
        AndroidUtilities.runOnUIThread({ (activity as? org.telegram.ui.LaunchActivity)?.inu_retryFingerprint() }, 250)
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
        val dark = when (InuConfig.CALC_THEME.value) {
            1 -> true
            2 -> false
            else -> (activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        val accent = ACCENTS.getOrElse(InuConfig.CALC_ACCENT.value) { ACCENTS[0] }
        val bg = if (dark) 0xFF121212.toInt() else 0xFFF5F5F7.toInt()
        val keyBg = if (dark) 0xFF2A2A2D.toInt() else Color.WHITE
        val fnBg = if (dark) 0xFF3A3A3D.toInt() else 0xFFE3E3E8.toInt()
        val fg = if (dark) Color.WHITE else 0xFF111111.toInt()

        var expression = ""
        val history = TextView(activity).apply {
            setTextColor(if (dark) 0xFF8E8E93.toInt() else 0xFF8A8A8E.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22f)
            gravity = Gravity.END
            maxLines = 1
        }
        val display = TextView(activity).apply {
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 56f)
            gravity = Gravity.END
            maxLines = 1
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            text = "0"
        }

        val container = object : LinearLayout(activity) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP) activity.moveTaskToBack(true)
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            fitsSystemWindows = true
            setPadding(AndroidUtilities.dp(16f), AndroidUtilities.dp(48f), AndroidUtilities.dp(16f), AndroidUtilities.dp(24f))
        }
        container.addView(View(activity), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        container.addView(history, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        container.addView(display, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = AndroidUtilities.dp(16f) })

        val grid = GridLayout(activity).apply {
            columnCount = 4
            rowCount = 5
        }
        val keys = listOf("C", "⌫", "%", "÷", "7", "8", "9", "×", "4", "5", "6", "−", "1", "2", "3", "+", "( )", "0", ".", "=")
        fun refresh() {
            display.text = expression.ifEmpty { "0" }
        }
        fun press(key: String) {
            when (key) {
                "C" -> { expression = ""; history.text = "" }
                "⌫" -> expression = expression.dropLast(1)
                "( )" -> {
                    val open = expression.count { it == '(' } - expression.count { it == ')' }
                    expression += if (open > 0 && expression.lastOrNull()?.let { it.isDigit() || it == ')' } == true) ")" else "("
                }
                "=" -> {
                    if (expression.isNotEmpty() && expression.all { it.isDigit() } && CalculatorGate.matches(expression)) {
                        expression = ""
                        unlockNow(activity)
                        return
                    }
                    val normalized = expression.replace('×', '*').replace('÷', '/').replace('−', '-')
                    val result = CalculatorGate.evaluate(normalized)
                    history.text = expression
                    expression = result ?: ""
                    if (result == null) display.text = "Error" else refresh()
                    return
                }
                else -> expression += key
            }
            refresh()
        }
        keys.forEachIndexed { i, key ->
            val isOp = key in setOf("÷", "×", "−", "+", "=")
            val isFn = key in setOf("C", "⌫", "%", "( )")
            val button = TextView(activity).apply {
                text = key
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (key.length > 1 && key != "( )") 22f else 28f)
                setTextColor(if (isOp) Color.WHITE else if (isFn) accent else fg)
                background = GradientDrawable().apply {
                    cornerRadius = AndroidUtilities.dp(40f).toFloat()
                    setColor(if (isOp) accent else if (isFn) fnBg else keyBg)
                }
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    press(key)
                }
                // entiny: a long press on = asks for the fingerprint, invisible to anyone who only sees a calculator
                if (key == "=") setOnLongClickListener {
                    if (!InuConfig.CALC_BIOMETRIC.value || activity !is androidx.fragment.app.FragmentActivity || !desu.inugram.helpers.security.BiometricHelper.canAuthenticate()) return@setOnLongClickListener false
                    desu.inugram.helpers.security.BiometricHelper.gate(activity, true) { unlockNow(activity) }
                    true
                }
            }
            val params = GridLayout.LayoutParams(GridLayout.spec(i / 4, 1f), GridLayout.spec(i % 4, 1f)).apply {
                width = 0
                height = AndroidUtilities.dp(72f)
                setMargins(AndroidUtilities.dp(6f), AndroidUtilities.dp(6f), AndroidUtilities.dp(6f), AndroidUtilities.dp(6f))
            }
            grid.addView(button, params)
        }
        container.addView(grid, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        root.addView(container, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        container.requestFocus()
        AndroidUtilities.hideKeyboard(root.findFocus())
        overlay = container
    }

    private var launcherChecked = false

    // entiny: turning the calculator off, or a state left over from an older build, brings the normal name and icon back
    fun restoreLauncher() {
        if (InuConfig.CALC_LAUNCHER.value) InuConfig.CALC_LAUNCHER.value = false
        if (aliasEnabled()) applyLauncher(false)
    }

    fun syncLauncherOnce() {
        if (launcherChecked) return
        launcherChecked = true
        if ((!InuConfig.CALCULATOR_DISGUISE.value || !InuConfig.CALC_LAUNCHER.value) && aliasEnabled()) restoreLauncher()
    }

    @JvmStatic
    fun ownsLauncher(): Boolean = InuConfig.CALCULATOR_DISGUISE.value && InuConfig.CALC_LAUNCHER.value && aliasEnabled()

    // entiny: while the calculator owns the launcher an app icon change is remembered and applied when the calculator is turned off
    @JvmStatic
    fun interceptIcon(icon: LauncherIconController.LauncherIcon): Boolean {
        if (!ownsLauncher()) return false
        InuConfig.CALC_PREVIOUS_ICON.value = icon.name
        return true
    }

    private fun aliasEnabled(): Boolean = try {
        val ctx = ApplicationLoader.applicationContext
        ctx.packageManager.getComponentEnabledSetting(ComponentName(ctx.packageName, ALIAS)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    } catch (_: Throwable) {
        false
    }

    // entiny: swaps the launcher entry to the calculator alias; the previous icon comes back when it is turned off
    fun applyLauncher(on: Boolean) {
        val ctx = ApplicationLoader.applicationContext
        val pm = ctx.packageManager
        val alias = ComponentName(ctx.packageName, ALIAS)
        try {
            if (on) {
                val current = LauncherIconController.LauncherIcon.entries.firstOrNull { LauncherIconController.isEnabled(it) } ?: LauncherIconController.LauncherIcon.DEFAULT
                InuConfig.CALC_PREVIOUS_ICON.value = current.name
                pm.setComponentEnabledSetting(alias, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
                for (icon in LauncherIconController.LauncherIcon.entries) {
                    pm.setComponentEnabledSetting(icon.getComponentName(ctx), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
                }
            } else {
                val previous = LauncherIconController.LauncherIcon.entries.firstOrNull { it.name == InuConfig.CALC_PREVIOUS_ICON.value } ?: LauncherIconController.LauncherIcon.DEFAULT
                LauncherIconController.setIcon(previous)
                pm.setComponentEnabledSetting(alias, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            }
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }
}
