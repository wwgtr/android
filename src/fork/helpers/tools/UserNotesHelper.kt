package desu.inugram.helpers.tools

import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.messenger.R

// entiny: a private note per chat, kept on this device only and shown when the chat opens
object UserNotesHelper {
    private val prefs by lazy { InuPrefs.of("inugram_user_notes") }
    private val shownThisSession = HashSet<Long>()

    fun get(dialogId: Long): String = prefs.getString("n_$dialogId", "").orEmpty()

    fun set(dialogId: Long, note: String) {
        val t = note.trim()
        prefs.edit().apply { if (t.isEmpty()) remove("n_$dialogId") else putString("n_$dialogId", t) }.apply()
        shownThisSession.remove(dialogId)
    }

    @JvmStatic
    fun onFragmentResume(fragment: BaseFragment) {
        if (!InuConfig.USER_NOTES.value || fragment !is ChatActivity) return
        val dialogId = fragment.dialogId
        val note = get(dialogId)
        if (note.isEmpty() || !shownThisSession.add(dialogId)) return
        fragment.fragmentView?.postDelayed({
            BulletinFactory.of(fragment).createSimpleBulletin(R.raw.info, note, 5).show()
        }, 400)
    }
}
