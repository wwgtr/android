package desu.inugram.helpers.ai

import android.app.Activity
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.BottomSheet
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.LayoutHelper

// entiny: the "AI" entry on a message — a sheet of quick actions (correct, rephrase, summarize, translate, explain, reply, custom) powered by the user's gemini key
object AiActionsHelper {
    private fun s(res: Int) = LocaleController.getString(res)

    @JvmStatic
    fun show(fragment: BaseFragment?, text: String?) {
        val activity = fragment?.parentActivity ?: return
        if (text.isNullOrBlank()) return
        if (!AiStore.ready()) {
            BulletinFactory.of(fragment).createSimpleBulletin(R.raw.info, s(R.string.InuAiNoKey)).show()
            return
        }
        val titles = arrayOf<CharSequence>(
            s(R.string.InuAiCorrect),
            s(R.string.InuAiRephrase),
            s(R.string.InuAiSummarize),
            s(R.string.InuAiTranslateAr),
            s(R.string.InuAiTranslateEn),
            s(R.string.InuAiExplain),
            s(R.string.InuAiReply),
            s(R.string.InuAiCustom),
        )
        val icons = intArrayOf(
            R.drawable.msg_edit, R.drawable.msg_edit, R.drawable.msg_list,
            R.drawable.msg_translate, R.drawable.msg_translate, R.drawable.msg_info,
            R.drawable.menu_reply, R.drawable.msg_photo_settings,
        )
        val builder = BottomSheet.Builder(activity)
        builder.setTitle(s(R.string.InuAi), true)
        builder.setItems(titles, icons) { _, which ->
            when (which) {
                0 -> run(fragment, "صحّح الأخطاء الإملائية والنحوية في النص التالي وأعد كتابته صحيحًا فقط دون أي شرح أو مقدمة:\n\n" + text)
                1 -> run(fragment, "أعد صياغة النص التالي بأسلوب أوضح مع الحفاظ على المعنى، وأعد الناتج فقط:\n\n" + text)
                2 -> run(fragment, "لخّص النص التالي بإيجاز بالعربية:\n\n" + text)
                3 -> run(fragment, "ترجم النص التالي إلى العربية، وأعد الترجمة فقط:\n\n" + text)
                4 -> run(fragment, "ترجم النص التالي إلى الإنجليزية، وأعد الترجمة فقط:\n\n" + text)
                5 -> run(fragment, "اشرح معنى النص التالي بالعربية بإيجاز:\n\n" + text)
                6 -> run(fragment, "اقترح ردًّا مناسبًا وموجزًا بالعربية على الرسالة التالية، وأعد الرد فقط:\n\n" + text)
                7 -> askCustom(fragment, text)
            }
        }
        fragment.showDialog(builder.create())
    }

    private fun askCustom(fragment: BaseFragment, text: String) {
        val activity = fragment.parentActivity ?: return
        val edit = EditText(activity)
        edit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        edit.hint = s(R.string.InuAiCustomHint)
        edit.setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        edit.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint))
        val container = FrameLayout(activity)
        container.addView(edit, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat(), 0, 22f, 4f, 22f, 4f))
        AlertDialog.Builder(activity)
            .setTitle(s(R.string.InuAiCustom))
            .setView(container)
            .setPositiveButton(s(R.string.InuAiSend)) { _, _ ->
                val instruction = edit.text?.toString()?.trim().orEmpty()
                if (instruction.isNotEmpty()) run(fragment, "$instruction:\n\n$text")
            }
            .setNegativeButton(s(R.string.Cancel), null)
            .show()
        edit.requestFocus()
        AndroidUtilities.showKeyboard(edit)
    }

    private fun run(fragment: BaseFragment, prompt: String) {
        val activity = fragment.parentActivity ?: return
        val progress = AlertDialog(activity, AlertDialog.ALERT_TYPE_SPINNER)
        progress.setCanceledOnTouchOutside(false)
        progress.show()
        GeminiHelper.generate(prompt) { result, error ->
            progress.dismiss()
            if (error != null || result == null) {
                BulletinFactory.of(fragment).createSimpleBulletin(R.raw.error, error ?: s(R.string.InuAiError)).show()
                return@generate
            }
            showResult(fragment, result)
        }
    }

    private fun showResult(fragment: BaseFragment, result: String) {
        val activity: Activity = fragment.parentActivity ?: return
        AlertDialog.Builder(activity)
            .setTitle(s(R.string.InuAi))
            .setMessage(result)
            .setPositiveButton(s(R.string.Copy)) { _, _ ->
                AndroidUtilities.addToClipboard(result)
                BulletinFactory.of(fragment).createCopyBulletin(s(R.string.TextCopied)).show()
            }
            .setNegativeButton(s(R.string.Close), null)
            .show()
    }
}
