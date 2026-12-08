package desu.inugram.helpers.proxy

import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory

object WarpConfigDialogs {
    @JvmStatic
    fun import(fragment: BaseFragment) {
        val context = fragment.parentActivity ?: return
        val input = EditText(context).apply {
            hint = "[Interface]\nPrivateKey = …\nAddress = …\n\n[Peer]\nPublicKey = …\nEndpoint = …"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            minLines = 6
            maxLines = 12
            textSize = 13f
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setHintTextColor(Theme.getColor(Theme.key_dialogTextHint))
            runCatching { (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull()?.takeIf { it.contains("PrivateKey", ignoreCase = true) }?.let { setText(it) }
        }
        val wrap = LinearLayout(context).apply {
            val pad = AndroidUtilities.dp(22f)
            setPadding(pad, AndroidUtilities.dp(8f), pad, 0)
            addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(context)
            .setTitle(LocaleController.getString(R.string.InuWarpImport))
            .setMessage(LocaleController.getString(R.string.InuWarpImportInfo))
            .setView(wrap)
            .setPositiveButton(LocaleController.getString(R.string.InuWarpImportApply)) { _, _ ->
                val ok = WarpHelper.importConfig(input.text.toString())
                BulletinFactory.of(fragment).createSimpleBulletin(
                    if (ok) R.raw.contact_check else R.raw.error,
                    LocaleController.getString(if (ok) R.string.InuWarpImportDone else R.string.InuWarpImportBad),
                ).show()
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    @JvmStatic
    fun export(fragment: BaseFragment) {
        val config = WarpHelper.exportConfig()
        if (config == null) {
            BulletinFactory.of(fragment).createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.InuWarpExportNone)).show()
            return
        }
        AndroidUtilities.addToClipboard(config)
        BulletinFactory.of(fragment).createCopyBulletin(LocaleController.getString(R.string.InuWarpExportDone)).show()
    }
}
