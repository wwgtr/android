package desu.inugram.helpers.tools

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.view.ViewGroup
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.SharedConfig
import org.telegram.ui.LaunchActivity
import kotlin.math.sqrt

// entiny: foreground-only work for the tools features, started and stopped with the main activity
object ToolsLifecycle {
    private const val SHAKE_THRESHOLD = 2.7f
    private const val SHAKE_WINDOW_MS = 700L

    private var sensorManager: SensorManager? = null
    private var activityRef: java.lang.ref.WeakReference<LaunchActivity>? = null
    private var shakeCount = 0
    private var firstShakeAt = 0L
    private var lastShakeAt = 0L
    private var faceDownSince = 0L
    private var faceDownLocked = false

    private val shakeListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val gX = event.values[0] / SensorManager.GRAVITY_EARTH
            val gY = event.values[1] / SensorManager.GRAVITY_EARTH
            val gZ = event.values[2] / SensorManager.GRAVITY_EARTH
            if (InuConfig.LOCK_FACE_DOWN.value) {
                val now = System.currentTimeMillis()
                if (gZ < -0.85f && kotlin.math.abs(gX) < 0.4f && kotlin.math.abs(gY) < 0.4f) {
                    if (faceDownSince == 0L) faceDownSince = now
                    if (!faceDownLocked && now - faceDownSince > 800) {
                        faceDownLocked = true
                        AndroidUtilities.runOnUIThread { PrivacyPlusHelper.lockNow() }
                    }
                } else {
                    faceDownSince = 0L
                    faceDownLocked = false
                }
            }
            if (!InuConfig.PANIC_SHAKE.value) return
            val force = sqrt(gX * gX + gY * gY + gZ * gZ)
            if (force < SHAKE_THRESHOLD) return
            val now = System.currentTimeMillis()
            if (now - lastShakeAt < 120) return
            lastShakeAt = now
            if (now - firstShakeAt > SHAKE_WINDOW_MS) {
                firstShakeAt = now
                shakeCount = 0
            }
            shakeCount++
            if (shakeCount >= 3) {
                shakeCount = 0
                AndroidUtilities.runOnUIThread { panic() }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    @JvmStatic
    fun onResume(activity: LaunchActivity) {
        activityRef = java.lang.ref.WeakReference(activity)
        restoreMotionOnce()
        desu.inugram.helpers.identity.BanGate.onResume(activity)
        desu.inugram.helpers.media.MediaQuality.applyVoice()
        desu.inugram.helpers.tools.PremiumUnlock.once()
        desu.inugram.helpers.prayer.PrayerWidgetProvider.refresh()
        // entiny: a fingerprint or device-credential prompt pauses the activity; relocking on that resume made every unlock fail
        val authenticating = desu.inugram.helpers.security.BiometricHelper.isAuthenticating()
        if (!authenticating) {
            desu.inugram.ui.disguise.CalculatorLock.onResume(activity)
            desu.inugram.ui.disguise.FakeCrashLock.onResume(activity)
        }
        applyRecents(activity)
        applyOneHand(activity)
        if (InuConfig.PANIC_SHAKE.value || InuConfig.LOCK_FACE_DOWN.value) registerShake(activity) else unregisterShake()
        PrivacyPlusHelper.onResume(activity)
        UsageTimerHelper.onResume()
        FocusModeHelper.checkExpiry()
        AutoDeleteHelper.maybeRun()
        IslamicReminders.onResume()
    }

    @JvmStatic
    fun onPause(activity: LaunchActivity) {
        desu.inugram.helpers.identity.BanGate.onPause()
        if (!desu.inugram.helpers.security.BiometricHelper.isAuthenticating()) {
            desu.inugram.ui.disguise.CalculatorLock.onPause()
            desu.inugram.ui.disguise.FakeCrashLock.onPause()
            desu.inugram.helpers.security.ChatLockHelper.revokeAll()
        }
        unregisterShake()
        UsageTimerHelper.onPause()
        PrivacyPlusHelper.onPause(activity)
    }

    // entiny: the earlier builds left interface animations off for some users; turn them back on once, later choices stay theirs

    private fun restoreMotionOnce() {
        if (InuConfig.MOTION_RESTORED.value) return
        InuConfig.MOTION_RESTORED.value = true
        try {
            org.telegram.messenger.MessagesController.getGlobalMainSettings().edit().putBoolean("view_animations", true).apply()
            org.telegram.messenger.SharedConfig.setAnimationsEnabled(true)
            val speed = InuConfig.ANIMATION_SPEED.value
            if (speed >= 3f || speed <= 0f) {
                InuConfig.ANIMATION_SPEED.value = 1f
                desu.inugram.InuHooks.syncAnimationSpeed()
            }
            if (org.telegram.messenger.LiteMode.getValue(true) == 0) org.telegram.messenger.LiteMode.setAllFlags(org.telegram.messenger.LiteMode.PRESET_HIGH)
        } catch (e: Throwable) {
            org.telegram.messenger.FileLog.e(e)
        }
    }

    private fun registerShake(activity: Activity) {
        if (sensorManager != null) return
        val manager = activity.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        val sensor = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        manager.registerListener(shakeListener, sensor, SensorManager.SENSOR_DELAY_UI)
        sensorManager = manager
    }

    private fun unregisterShake() {
        sensorManager?.unregisterListener(shakeListener)
        sensorManager = null
    }

    // entiny: lock first when a passcode exists, then leave the screen so nothing stays visible
    private fun panic() {
        val activity = activityRef?.get() ?: return
        try {
            if (InuConfig.PANIC_SHAKE_LOCK.value && SharedConfig.passcodeHash.isNotEmpty()) {
                activity.showPasscodeActivity(false, false, 0, 0, null, null)
            }
            activity.moveTaskToBack(true)
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    // entiny: 1 hides the task switcher preview, 2 removes the app from the recents list
    @JvmStatic
    fun applyRecents(activity: Activity) {
        val mode = InuConfig.RECENTS_MODE.value
        try {
            if (Build.VERSION.SDK_INT >= 33) activity.setRecentsScreenshotEnabled(mode != 1)
            val manager = activity.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
            manager.appTasks.forEach { it.setExcludeFromRecents(mode == 2) }
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    @JvmStatic
    fun applyOneHand(activity: Activity) {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val top = if (InuConfig.ONE_HAND_MODE.value) {
            (activity.resources.displayMetrics.heightPixels * InuConfig.ONE_HAND_PERCENT.value.coerceIn(10, 50) / 100f).toInt()
        } else {
            0
        }
        if (content.paddingTop != top) content.setPadding(content.paddingLeft, top, content.paddingRight, content.paddingBottom)
    }
}
