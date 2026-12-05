package desu.inugram.helpers.tools

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.exifinterface.media.ExifInterface
import desu.inugram.InuConfig
import desu.inugram.helpers.security.DuressHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_update
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ChatActivity
import org.telegram.ui.LaunchActivity
import java.io.File

// entiny: the strict-privacy switches; each one is off until its toggle is set
object PrivacyPlusHelper {
    private fun inSet(item: InuConfig.StringSetItem, dialogId: Long) = item.value.contains(dialogId.toString())

    // ---- screen protection

    private var secureByUs = false

    private fun wantsSecure(fragment: BaseFragment?): Boolean {
        if (InuConfig.SECURE_WHOLE_APP.value) return true
        val chat = fragment as? ChatActivity ?: return false
        return InuConfig.SECURE_CHATS_ENABLED.value && inSet(InuConfig.SECURE_CHATS, chat.dialogId)
    }

    private fun applySecure(activity: Activity?, on: Boolean) {
        val window = activity?.window ?: return
        if (on && !secureByUs) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            secureByUs = true
        } else if (!on && secureByUs) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            secureByUs = false
        }
    }

    // ---- privacy blur

    private var blurredView: View? = null
    private var revealUntil = 0L
    private val reblur = Runnable { applyBlur(true) }

    // entiny: exporting a message as an image lifts the privacy blur for the capture and puts it back right after
    @JvmStatic
    fun <T> withoutBlur(block: () -> T): T {
        val had = blurredView != null
        if (had) {
            AndroidUtilities.cancelRunOnUIThread(reblur)
            applyBlur(false)
        }
        try {
            return block()
        } finally {
            if (had) applyBlur(true)
        }
    }

    private fun wantsBlur(fragment: BaseFragment?): Boolean {
        val chat = fragment as? ChatActivity ?: return false
        if (!InuConfig.PRIVACY_BLUR.value || Build.VERSION.SDK_INT < 31) return false
        return InuConfig.PRIVACY_BLUR_CHATS.value.isEmpty() || inSet(InuConfig.PRIVACY_BLUR_CHATS, chat.dialogId)
    }

    private fun applyBlur(on: Boolean) {
        if (Build.VERSION.SDK_INT < 31) return
        val view = blurredView ?: return
        view.setRenderEffect(if (on) RenderEffect.createBlurEffect(42f, 42f, Shader.TileMode.CLAMP) else null)
    }

    @JvmStatic
    fun onTouch(event: MotionEvent) {
        if (blurredView == null) return
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                AndroidUtilities.cancelRunOnUIThread(reblur)
                applyBlur(false)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                AndroidUtilities.cancelRunOnUIThread(reblur)
                AndroidUtilities.runOnUIThread(reblur, InuConfig.PRIVACY_BLUR_SECONDS.value.coerceIn(1, 10) * 1000L)
            }
        }
    }

    // ---- fragment lifecycle

    @JvmStatic
    fun onFragmentResume(fragment: BaseFragment) {
        val activity = fragment.parentActivity
        applySecure(activity, wantsSecure(fragment))
        if (wantsBlur(fragment)) {
            blurredView = fragment.fragmentView
            applyBlur(true)
        } else if (fragment is ChatActivity || blurredView?.isAttachedToWindow != true) {
            applyBlur(false)
            blurredView = null
        }
        if (fragment is ChatActivity && InuConfig.INCOGNITO_KEYBOARD.value && Build.VERSION.SDK_INT >= 26) {
            fragment.chatActivityEnterView?.editField?.let { field ->
                if (field.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0) {
                    field.imeOptions = field.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    (field.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.restartInput(field)
                }
            }
        }
    }

    @JvmStatic
    fun onFragmentPause(fragment: BaseFragment) {
        if (blurredView != null && blurredView === fragment.fragmentView) {
            applyBlur(false)
            blurredView = null
        }
    }

    // ---- activity lifecycle

    private var screenReceiver: BroadcastReceiver? = null
    private var clipListener: ClipboardManager.OnPrimaryClipChangedListener? = null
    private val clearClip = Runnable {
        val cm = ApplicationLoader.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return@Runnable
        try {
            if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip()
        } catch (_: Throwable) {
        }
    }

    private var wrappedWindow: android.view.Window? = null

    // entiny: a proxy over the window callback sees every touch without patching the activity
    private fun observeTouches(activity: Activity) {
        val window = activity.window ?: return
        if (wrappedWindow === window) return
        val original = window.callback ?: return
        val proxy = java.lang.reflect.Proxy.newProxyInstance(
            android.view.Window.Callback::class.java.classLoader,
            arrayOf(android.view.Window.Callback::class.java),
        ) { _, method, args ->
            if (method.name == "dispatchTouchEvent" && args != null && args.isNotEmpty()) {
                (args[0] as? MotionEvent)?.let { onTouch(it) }
            }
            try {
                if (args == null) method.invoke(original) else method.invoke(original, *args)
            } catch (e: java.lang.reflect.InvocationTargetException) {
                throw e.targetException
            }
        } as android.view.Window.Callback
        window.callback = proxy
        wrappedWindow = window
    }

    fun onResume(activity: LaunchActivity) {
        if (InuConfig.PRIVACY_BLUR.value) observeTouches(activity)
        applySecure(activity, InuConfig.SECURE_WHOLE_APP.value || secureByUs && wantsSecure(activity.actionBarLayout?.lastFragment))
        if (InuConfig.LOCK_ON_SCREEN_OFF.value && screenReceiver == null) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (intent.action == Intent.ACTION_SCREEN_OFF) lockNow()
                }
            }
            try {
                activity.applicationContext.registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
                screenReceiver = receiver
            } catch (e: Throwable) {
                FileLog.e(e)
            }
        } else if (!InuConfig.LOCK_ON_SCREEN_OFF.value) {
            unregisterScreen(activity)
        }
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (InuConfig.CLIPBOARD_AUTO_CLEAR.value && clipListener == null && cm != null) {
            val listener = ClipboardManager.OnPrimaryClipChangedListener {
                if (ApplicationLoader.mainInterfacePaused) return@OnPrimaryClipChangedListener
                AndroidUtilities.cancelRunOnUIThread(clearClip)
                AndroidUtilities.runOnUIThread(clearClip, InuConfig.CLIPBOARD_CLEAR_SECONDS.value.coerceIn(10, 300) * 1000L)
            }
            cm.addPrimaryClipChangedListener(listener)
            clipListener = listener
        } else if (!InuConfig.CLIPBOARD_AUTO_CLEAR.value && clipListener != null) {
            cm?.removePrimaryClipChangedListener(clipListener)
            clipListener = null
        }
    }

    fun onPause(activity: LaunchActivity) {
        if (InuConfig.CACHE_WIPE_ON_EXIT.value && InuConfig.CACHE_WIPE_CHATS.value.isNotEmpty()) {
            AndroidUtilities.runOnUIThread({ if (ApplicationLoader.mainInterfacePaused) wipeChatCaches() }, 10_000L)
        }
    }

    private fun unregisterScreen(activity: Activity) {
        val receiver = screenReceiver ?: return
        try {
            activity.applicationContext.unregisterReceiver(receiver)
        } catch (_: Throwable) {
        }
        screenReceiver = null
    }

    @JvmStatic
    fun lockNow() {
        val activity = LaunchActivity.instance ?: return
        if (SharedConfig.passcodeHash.isEmpty()) return
        AndroidUtilities.runOnUIThread {
            try {
                activity.showPasscodeActivity(false, false, 0, 0, null, null)
            } catch (e: Throwable) {
                FileLog.e(e)
            }
        }
    }

    // ---- media cache of chosen chats

    private fun wipeChatCaches() {
        val account = UserConfig.selectedAccount
        val ids = InuConfig.CACHE_WIPE_CHATS.value.mapNotNull { it.toLongOrNull() }
        val storage = MessagesStorage.getInstance(account)
        storage.storageQueue.postRunnable {
            val loader = FileLoader.getInstance(account)
            for (dialogId in ids) {
                try {
                    val cursor = storage.database.queryFinalized("SELECT data FROM messages_v2 WHERE uid = ? ORDER BY date DESC LIMIT 3000", dialogId)
                    try {
                        while (cursor.next()) {
                            val data = cursor.byteBufferValue(0) ?: continue
                            val message = try {
                                TLRPC.Message.TLdeserialize(data, data.readInt32(false), false)
                            } catch (_: Throwable) {
                                null
                            } finally {
                                data.reuse()
                            } ?: continue
                            if (message.media == null || message.out) continue
                            val file = loader.getPathToMessage(message)
                            if (file != null && file.exists()) file.delete()
                        }
                    } finally {
                        cursor.dispose()
                    }
                } catch (e: Throwable) {
                    FileLog.e(e)
                }
            }
        }
    }

    // ---- metadata

    private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp")
    private val TAGS = arrayOf(
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_GPS_PROCESSING_METHOD, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_SOFTWARE,
        ExifInterface.TAG_ARTIST, ExifInterface.TAG_COPYRIGHT, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_IMAGE_UNIQUE_ID, "CameraOwnerName",
        "BodySerialNumber", "LensSerialNumber", ExifInterface.TAG_USER_COMMENT,
    )

    // entiny: works on a copy in the cache, the user's original file is never touched
    @JvmStatic
    fun stripMetadata(path: String?): String? {
        if (path == null || !InuConfig.STRIP_FILE_METADATA.value) return path
        val source = File(path)
        val ext = source.extension.lowercase()
        if (ext !in IMAGE_EXT || !source.exists()) return path
        return try {
            val dir = File(File(ApplicationLoader.applicationContext.cacheDir, "inu_clean"), System.nanoTime().toString()).apply { mkdirs() }
            val copy = File(dir, source.name)
            source.copyTo(copy, overwrite = true)
            val exif = ExifInterface(copy.absolutePath)
            for (tag in TAGS) exif.setAttribute(tag, null)
            exif.saveAttributes()
            FileDressHelper.rekey(path, copy.absolutePath)
            copy.absolutePath
        } catch (e: Throwable) {
            FileLog.e(e)
            path
        }
    }

    // ---- phone numbers

    @JvmStatic
    fun maskPhone(formatted: String?): String? {
        if (formatted == null || !InuConfig.HIDE_PHONE_NUMBERS.value) return formatted
        val digits = formatted.count { it.isDigit() }
        if (digits < 5) return formatted
        var seen = 0
        return buildString {
            for (c in formatted) {
                if (c.isDigit()) {
                    seen++
                    append(if (seen <= 3 || seen > digits - 2) c else '•')
                } else append(c)
            }
        }
    }

    // ---- notifications

    @JvmStatic
    fun genericNotifications(): Boolean = InuConfig.GENERIC_NOTIFICATIONS.value || desu.inugram.helpers.identity.BanGate.anyBanned()

    @JvmStatic
    fun hideText(message: MessageObject?): Boolean {
        if (genericNotifications()) return true
        val id = message?.dialogId ?: return false
        return InuConfig.GENERIC_NOTIFICATION_CHATS.value.contains(id.toString())
    }

    // ---- wrong passcode limit

    private var wrongAttempts = 0

    @JvmStatic
    fun onWrongPasscode() {
        if (!InuConfig.WRONG_PASSCODE_LIMIT.value) return
        wrongAttempts++
        if (wrongAttempts < InuConfig.WRONG_PASSCODE_COUNT.value.coerceIn(3, 20)) return
        wrongAttempts = 0
        when (InuConfig.WRONG_PASSCODE_ACTION.value) {
            0 -> if (DuressHelper.isArmed()) DuressHelper.trigger()
            else -> AndroidUtilities.runOnUIThread {
                for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
                    if (UserConfig.getInstance(a).isClientActivated) MessagesController.getInstance(a).performLogout(1)
                }
            }
        }
    }

    @JvmStatic
    fun onPasscodeOk() {
        wrongAttempts = 0
    }

    // ---- new login alert

    @JvmStatic
    fun onUpdate(update: Any?, account: Int) {
        if (!InuConfig.NEW_LOGIN_ALERT.value || update !is TL_update.TL_updateNewAuthorization) return
        val text = listOfNotNull(update.device?.takeIf { it.isNotEmpty() }, update.location?.takeIf { it.isNotEmpty() }).joinToString(" · ")
        ToolsNotifier.post(
            ToolsNotifier.CHANNEL_TOOLS, R.string.InuToolsChannel, "login_${update.hash}",
            LocaleController.getString(R.string.InuNewLoginTitle),
            LocaleController.formatString(R.string.InuNewLoginText, text.ifEmpty { "?" }),
            777000L, account,
        )
    }
}
