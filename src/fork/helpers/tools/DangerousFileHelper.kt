package desu.inugram.helpers.tools

import android.app.Activity
import desu.inugram.InuConfig
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog

// entiny: asks before opening installers and scripts someone else sent; your own files open straight away
object DangerousFileHelper {
    private val EXTENSIONS = setOf("apk", "apks", "xapk", "apkm", "exe", "msi", "bat", "cmd", "scr", "vbs", "js", "jar", "ps1", "sh")

    @Volatile
    private var allowedOnce: String? = null

    @JvmStatic
    fun intercept(message: MessageObject?, activity: Activity?, proceed: Runnable): Boolean {
        if (!InuConfig.DANGEROUS_FILE_WARN.value || message == null || activity == null || message.isOut) return false
        val name = message.fileName ?: return false
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext !in EXTENSIONS) return false
        val key = "${message.dialogId}:${message.id}"
        if (allowedOnce == key) {
            allowedOnce = null
            return false
        }
        return try {
            AlertDialog.Builder(activity)
                .setTitle(LocaleController.getString(R.string.InuDangerousFileTitle))
                .setMessage(LocaleController.formatString(R.string.InuDangerousFileText, name))
                .setPositiveButton(LocaleController.getString(R.string.InuDangerousFileOpen)) { _, _ ->
                    allowedOnce = key
                    proceed.run()
                }
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .show()
            true
        } catch (_: Throwable) {
            false
        }
    }
}
