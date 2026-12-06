package desu.inugram.helpers.chat

import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory

// entiny: every saved gif is unsaved on the server one after another, paced so the account is not flood-limited
object GifCleaner {
    fun confirm(fragment: BaseFragment) {
        val context = fragment.parentActivity ?: return
        val gifs = MediaDataController.getInstance(fragment.currentAccount).recentGifs
        if (gifs.isEmpty()) {
            BulletinFactory.of(fragment).createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.InuNoGifs)).show()
            return
        }
        AlertDialog.Builder(context)
            .setTitle(LocaleController.getString(R.string.InuDeleteAllGifs))
            .setMessage(LocaleController.formatString(R.string.InuDeleteAllGifsConfirm, gifs.size))
            .setPositiveButton(LocaleController.getString(R.string.Delete)) { _, _ -> run(fragment) }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    private fun run(fragment: BaseFragment) {
        val account = fragment.currentAccount
        val controller = MediaDataController.getInstance(account)
        val gifs = controller.recentGifs
        gifs.forEachIndexed { i, doc ->
            AndroidUtilities.runOnUIThread({
                controller.removeRecentGif(doc)
                if (i == gifs.size - 1) {
                    NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.recentDocumentsDidLoad, true, MediaDataController.TYPE_IMAGE)
                    runCatching { BulletinFactory.of(fragment).createSimpleBulletin(R.raw.done, LocaleController.formatString(R.string.InuGifsDeleted, gifs.size)).show() }
                }
            }, i * 150L)
        }
    }
}
