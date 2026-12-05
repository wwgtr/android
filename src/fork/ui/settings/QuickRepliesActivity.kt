package desu.inugram.ui.settings

import android.view.View
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.chat.QuickReplyHelper
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class QuickRepliesActivity : SettingsPageActivity() {

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuQuickReplies)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val list = QuickReplyHelper.all()
        if (list.isEmpty()) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuQuickRepliesEmpty)))
        } else {
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuQuickReplies)))
            list.forEachIndexed { index, template ->
                items.add(UItem.asButton(ROW_BASE + index, template.title, preview(template.body)))
            }
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuQuickRepliesInfo)))
        }
        items.add(UItem.asButton(ROW_ADD, LocaleController.getString(R.string.InuQuickRepliesAdd)))
    }

    private fun preview(body: String): CharSequence =
        if (body.length > 40) body.substring(0, 40) + "…" else body

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when {
            item.id == ROW_ADD -> edit(null)
            item.id >= ROW_BASE -> {
                val template = QuickReplyHelper.all().getOrNull(item.id - ROW_BASE) ?: return
                options(template)
            }
        }
    }

    private fun options(template: QuickReplyHelper.Template) {
        val context = context ?: return
        AlertDialog.Builder(context, resourceProvider)
            .setTitle(template.title)
            .setItems(
                arrayOf(
                    LocaleController.getString(R.string.Edit),
                    LocaleController.getString(R.string.Delete),
                ),
            ) { _, which ->
                if (which == 0) {
                    edit(template)
                } else {
                    QuickReplyHelper.remove(template)
                    listView?.adapter?.update(true)
                }
            }
            .show()
    }

    // entiny: two prompts in sequence, the title first because it is what the list shows
    private fun edit(template: QuickReplyHelper.Template?) {
        showInputDialog(
            fragment = this,
            title = LocaleController.getString(R.string.InuQuickRepliesTitle),
            initialText = template?.title.orEmpty(),
        ) { title ->
            if (title.isBlank()) return@showInputDialog false
            showInputDialog(
                fragment = this,
                title = LocaleController.getString(R.string.InuQuickRepliesBody),
                initialText = template?.body.orEmpty(),
                multiline = true,
            ) { body ->
                val saved = QuickReplyHelper.save(template, title, body)
                if (saved) {
                    listView?.adapter?.update(true)
                } else {
                    BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.InuQuickRepliesInvalid)).show()
                }
                saved
            }
            true
        }
    }

    companion object {
        private val ROW_ADD = InuUtils.generateId()
        private const val ROW_BASE = 29000

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "quick-replies",
            titleRes = R.string.InuQuickReplies,
            iconRes = R.drawable.msg_message,
            factory = ::QuickRepliesActivity,
            entries = emptyList(),
        )
    }
}
