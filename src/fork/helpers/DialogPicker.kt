package desu.inugram.helpers

import android.os.Bundle
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.DialogsActivity

object DialogPicker {
    @JvmStatic
    @JvmOverloads
    fun pick(fragment: BaseFragment, all: Boolean = false, onPicked: (Long) -> Unit) {
        val args = Bundle().apply {
            putBoolean("onlySelect", true)
            putInt("dialogsType", if (all) DialogsActivity.DIALOGS_TYPE_DEFAULT else DialogsActivity.DIALOGS_TYPE_FORWARD)
            putBoolean("canSelectTopics", true)
        }
        val picker = DialogsActivity(args)
        picker.setDelegate { _, dids, _, _, _, _, _, _ ->
            val picked = dids.firstOrNull()
            picker.finishFragment()
            picked?.let { onPicked(it.dialogId) }
            true
        }
        fragment.presentFragment(picker)
    }
}
