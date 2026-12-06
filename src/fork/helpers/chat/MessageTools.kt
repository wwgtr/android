package desu.inugram.helpers.chat

import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLoader
import org.telegram.messenger.LanguageDetector
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import java.util.Locale

// entiny: small message tools: every link a message carries in one list, the attached file name, and the language of the text
object MessageTools {
    fun links(message: MessageObject?): List<String> {
        val owner = message?.messageOwner ?: return emptyList()
        val text = owner.message.orEmpty()
        val out = LinkedHashSet<String>()
        for (e in owner.entities.orEmpty()) {
            val raw = if (e.offset >= 0 && e.offset + e.length <= text.length) text.substring(e.offset, e.offset + e.length) else ""
            when (e) {
                is TLRPC.TL_messageEntityTextUrl -> e.url?.let { out.add(it) }
                is TLRPC.TL_messageEntityMentionName -> out.add("tg://user?id=" + e.user_id)
                is TLRPC.TL_messageEntityUrl, is TLRPC.TL_messageEntityMention, is TLRPC.TL_messageEntityEmail,
                is TLRPC.TL_messageEntityHashtag, is TLRPC.TL_messageEntityCashtag, is TLRPC.TL_messageEntityPhone -> if (raw.isNotBlank()) out.add(raw)
                else -> {}
            }
        }
        owner.media?.webpage?.url?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        return out.toList()
    }

    fun showLinks(fragment: BaseFragment, message: MessageObject) {
        val context = fragment.parentActivity ?: return
        val list = links(message)
        if (list.isEmpty()) {
            BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.InuNoLinks)).show()
            return
        }
        AlertDialog.Builder(context, fragment.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuMessageLinks))
            .setItems(list.map { it as CharSequence }.toTypedArray()) { _, which -> copy(fragment, list[which]) }
            .setPositiveButton(LocaleController.getString(R.string.InuCopyAllLinks)) { _, _ -> copy(fragment, list.joinToString("\n")) }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    fun fileName(message: MessageObject?): String? =
        message?.document?.let { FileLoader.getDocumentFileName(it) }?.takeIf { it.isNotBlank() }

    fun copyFileName(fragment: BaseFragment, message: MessageObject) {
        fileName(message)?.let { copy(fragment, it) }
    }

    fun hasText(message: MessageObject?): Boolean = !message?.messageOwner?.message.isNullOrBlank()

    fun showLanguage(fragment: BaseFragment, message: MessageObject) {
        val text = message.messageOwner?.message ?: return
        if (!LanguageDetector.hasSupport()) {
            BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.InuLanguageUnknown)).show()
            return
        }
        LanguageDetector.detectLanguage(text, { code ->
            AndroidUtilities.runOnUIThread {
                val locale = LocaleController.getInstance().currentLocale ?: Locale.getDefault()
                val name = if (code.isNullOrEmpty() || code == "und") LocaleController.getString(R.string.InuLanguageUnknown)
                else Locale.forLanguageTag(code).getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) } + " ($code)"
                BulletinFactory.of(fragment).createSimpleBulletin(R.raw.info, LocaleController.formatString(R.string.InuMessageLanguageIs, name)).show()
            }
        }, {
            AndroidUtilities.runOnUIThread {
                BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.InuLanguageUnknown)).show()
            }
        })
    }

    private fun copy(fragment: BaseFragment, value: String) {
        AndroidUtilities.addToClipboard(value)
        BulletinFactory.of(fragment).createCopyBulletin(LocaleController.getString(R.string.InuWarpCopied)).show()
    }
}
