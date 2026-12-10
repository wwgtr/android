package desu.inugram.helpers

import android.content.Context
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import java.io.File

// entiny: wipes every internal file of the app except the login keys; it runs at the next start, before any database or font is opened, so nothing is in use while it deletes
object FullWipeHelper {
    private const val MARKER = "inu_full_wipe"

    private fun marker(context: Context) = File(context.applicationInfo.dataDir, MARKER)

    @JvmStatic
    fun confirm(fragment: BaseFragment) {
        val activity = fragment.parentActivity ?: return
        val dialog = AlertDialog.Builder(activity)
            .setTitle(LocaleController.getString(R.string.InuFullWipe))
            .setMessage(AndroidUtilities.replaceTags(LocaleController.getString(R.string.InuFullWipeConfirm)))
            .setPositiveButton(LocaleController.getString(R.string.InuFullWipeAction)) { _, _ ->
                runCatching { marker(activity).createNewFile() }
                InuUtils.restartApp(activity)
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .create()
        fragment.showDialog(dialog)
        (dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE) as? android.widget.TextView)
            ?.setTextColor(Theme.getColor(Theme.key_text_RedBold))
    }

    @JvmStatic
    fun runIfRequested(context: Context) {
        val flag = marker(context)
        if (!flag.exists()) return
        flag.delete()
        val data = File(context.applicationInfo.dataDir)
        data.listFiles()?.forEach { entry ->
            when (entry.name) {
                // entiny: settings and the account list live in shared_prefs, the app code in lib; both stay
                "shared_prefs", "lib" -> {}
                "files" -> wipeKeepingLogin(entry)
                else -> entry.deleteRecursively()
            }
        }
        context.externalCacheDirs?.forEach { it?.listFiles()?.forEach { f -> f.deleteRecursively() } }
        context.getExternalFilesDirs(null)?.forEach { it?.listFiles()?.forEach { f -> f.deleteRecursively() } }
    }

    // entiny: the auth keys of every signed-in account are the tgnet files in files/ and files/accountN/, everything else goes
    private fun wipeKeepingLogin(dir: File) {
        dir.listFiles()?.forEach { f ->
            when {
                f.isFile && f.name.startsWith("tgnet") -> {}
                f.isDirectory && f.name.startsWith("account") -> wipeKeepingLogin(f)
                else -> f.deleteRecursively()
            }
        }
    }
}
