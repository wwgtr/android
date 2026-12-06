package desu.inugram.helpers.uploader

import desu.inugram.ui.settings.UploaderActivity
import desu.inugram.ui.settings.UploaderComposeActivity
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory

// entiny: asks for a direct link and hands it to the uploader; without a finished setup it opens the setup page instead
object UploaderPrompt {
    fun ask(fragment: BaseFragment, target: Long, targetTitle: String, prefill: String? = null) {
        if (!UploaderStore.ready()) {
            BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.InuUploaderNotReady)).show()
            fragment.presentFragment(UploaderActivity())
            return
        }
        if (!prefill.isNullOrBlank()) {
            fragment.presentFragment(UploaderComposeActivity(prefill.trim(), target, targetTitle))
            return
        }
        showInputDialog(fragment, LocaleController.getString(R.string.InuUploaderFromLink), "https://…") { text ->
            val url = text.trim()
            if (!url.startsWith("http://") && !url.startsWith("https://")) return@showInputDialog false
            fragment.presentFragment(UploaderComposeActivity(url, target, targetTitle))
            true
        }
    }

    fun send(fragment: BaseFragment, url: String, target: Long, targetTitle: String) {
        UploaderHelper.upload(fragment.currentAccount, url, null, target, targetTitle) { ok, error ->
            val b = BulletinFactory.of(fragment)
            (if (ok) b.createSimpleBulletin(R.raw.forward, LocaleController.getString(R.string.InuUploaderQueued))
            else b.createErrorBulletin(LocaleController.formatString(R.string.InuUploaderError, error ?: "?"))).show()
        }
    }

    fun firstLink(message: org.telegram.messenger.MessageObject?): String? =
        desu.inugram.helpers.chat.MessageTools.links(message).firstOrNull { it.startsWith("http://") || it.startsWith("https://") }
}
