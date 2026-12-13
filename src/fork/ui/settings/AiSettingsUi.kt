package desu.inugram.ui.settings

import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import desu.inugram.helpers.ai.AiStore
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper

// entiny: the dialogs behind the AI key and model rows in settings; the key is stored encrypted by AiStore
object AiSettingsUi {
    private fun s(res: Int) = LocaleController.getString(res)

    private fun editField(page: SchemaPageActivity, prefill: String, hint: String, inputType: Int): Pair<FrameLayout, EditText>? {
        val activity = page.parentActivity ?: return null
        val edit = EditText(activity)
        edit.inputType = inputType
        edit.setText(prefill)
        edit.hint = hint
        edit.setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        edit.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint))
        val container = FrameLayout(activity)
        container.addView(edit, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat(), 0, 22f, 6f, 22f, 6f))
        return container to edit
    }

    fun promptKey(page: SchemaPageActivity) {
        val activity = page.parentActivity ?: return
        val (container, edit) = editField(page, "", s(R.string.InuAiKeyHint),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) ?: return
        AlertDialog.Builder(activity)
            .setTitle(s(R.string.InuAiKey))
            .setMessage(s(R.string.InuAiKeyWhere))
            .setView(container)
            .setPositiveButton(s(R.string.Save)) { _, _ ->
                AiStore.setApiKey(edit.text?.toString())
                page.refresh()
            }
            .setNegativeButton(s(R.string.Cancel), null)
            .show()
    }

    fun promptModel(page: SchemaPageActivity) {
        val activity = page.parentActivity ?: return
        val (container, edit) = editField(page, AiStore.model(), "gemini-2.5-flash",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) ?: return
        AlertDialog.Builder(activity)
            .setTitle(s(R.string.InuAiModel))
            .setView(container)
            .setPositiveButton(s(R.string.Save)) { _, _ ->
                AiStore.setModel(edit.text?.toString().orEmpty())
                page.refresh()
            }
            .setNegativeButton(s(R.string.Cancel), null)
            .show()
    }
}
