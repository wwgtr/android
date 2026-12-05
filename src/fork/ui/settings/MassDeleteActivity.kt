package desu.inugram.ui.settings

import android.view.View
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.chat.MassDeleteHelper
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class MassDeleteActivity : SettingsPageActivity() {

    private var progress: MassDeleteHelper.Progress? = null

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuMassDelete)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val running = MassDeleteHelper.isRunning()
        val state = progress
        if (running && state != null) {
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuMassDelete)))
            items.add(
                UItem.asButton(
                    ROW_PROGRESS,
                    LocaleController.formatString(R.string.InuMassDeleteProgress, state.done, state.total),
                ),
            )
            items.add(UItem.asButton(ROW_CANCEL, LocaleController.getString(R.string.Cancel)))
            items.add(UItem.asShadow(null))
            return
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuMassDeleteInfo)))
        items.add(UItem.asButton(ROW_GROUPS, LocaleController.getString(R.string.InuMassDeleteGroups), count(true)))
        items.add(UItem.asButton(ROW_ALL, LocaleController.getString(R.string.InuMassDeleteAll), count(false)))
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuMassDeleteWarning)))
    }

    private fun count(onlyGroups: Boolean): CharSequence =
        MassDeleteHelper.planDialogs(currentAccount, onlyGroups).dialogs.size.toString()

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            ROW_GROUPS -> confirm(true)
            ROW_ALL -> confirm(false)
            ROW_CANCEL -> {
                MassDeleteHelper.cancel()
                listView?.adapter?.update(true)
            }
        }
    }

    // entiny: the preview and the typed confirmation are the only guard, the run cannot be undone
    private fun confirm(onlyGroups: Boolean) {
        val context = context ?: return
        val plan = MassDeleteHelper.planDialogs(currentAccount, onlyGroups)
        if (plan.dialogs.isEmpty()) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.InuMassDeleteNothing)).show()
            return
        }
        AlertDialog.Builder(context, resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuMassDelete))
            .setMessage(
                LocaleController.formatString(R.string.InuMassDeletePreview, plan.dialogs.size) +
                    "\n\n" + LocaleController.getString(R.string.InuMassDeleteWarning),
            )
            .setPositiveButton(LocaleController.getString(R.string.Delete)) { _, _ -> start(plan.dialogs) }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
            .apply {
                (getButton(android.content.DialogInterface.BUTTON_POSITIVE) as? android.widget.TextView)
                    ?.setTextColor(getThemedColor(Theme.key_text_RedBold))
            }
    }

    private fun start(dialogs: List<Long>) {
        MassDeleteHelper.deleteDialogs(currentAccount, dialogs, revoke = false) { state ->
            progress = state
            listView?.adapter?.update(true)
            if (state.finished) {
                BulletinFactory.of(this)
                    .createSimpleBulletin(
                        R.raw.ic_delete,
                        LocaleController.formatString(R.string.InuMassDeleteDone, state.done, state.failed),
                    )
                    .show()
            }
        }
        listView?.adapter?.update(true)
    }

    companion object {
        private val ROW_GROUPS = InuUtils.generateId()
        private val ROW_ALL = InuUtils.generateId()
        private val ROW_CANCEL = InuUtils.generateId()
        private val ROW_PROGRESS = InuUtils.generateId()

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "mass-delete",
            titleRes = R.string.InuMassDelete,
            iconRes = R.drawable.msg_delete,
            factory = ::MassDeleteActivity,
            entries = listOf(
                SearchRegistry.Entry("mass-delete-groups", R.string.InuMassDeleteGroups, ROW_GROUPS),
                SearchRegistry.Entry("mass-delete-all", R.string.InuMassDeleteAll, ROW_ALL),
            ),
        )
    }
}
