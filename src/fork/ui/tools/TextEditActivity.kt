package desu.inugram.ui.tools

import android.content.Context
import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import desu.inugram.helpers.tools.MetadataCleanHelper
import desu.inugram.helpers.tools.MetadataCleaner
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.LayoutHelper
import java.io.File

// entiny: a plain editor over a copy of the file; the received file is never overwritten, edits are previewed, saved or shared as a new file
class TextEditActivity(private val source: File, private val name: String) : BaseFragment() {
    private var editor: EditText? = null
    private var dirty = false

    override fun createView(context: Context): View {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back)
        actionBar.setAllowOverlayTitle(true)
        actionBar.setTitle(LocaleController.getString(R.string.InuTextEdit))
        actionBar.setSubtitle(name)
        val menu = actionBar.createMenu()
        if (TextFileViewerActivity.isMarkdown(name)) menu.addItem(MENU_PREVIEW, R.drawable.msg_openin)
        menu.addItem(MENU_SAVE, R.drawable.msg_download)
        menu.addItem(MENU_SHARE, R.drawable.msg_share)
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                when (id) {
                    -1 -> if (onBackPressed(true)) finishFragment()
                    MENU_PREVIEW -> write()?.let { presentFragment(TextFileViewerActivity(it, name)) }
                    MENU_SAVE -> write()?.let { MetadataCleanHelper.save(this@TextEditActivity, listOf(it), null); dirty = false }
                    MENU_SHARE -> write()?.let { MetadataCleanHelper.share(this@TextEditActivity, listOf(it)) }
                }
            }
        })
        val root = FrameLayout(context)
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite))
        val edit = EditText(context).apply {
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            typeface = Typeface.MONOSPACE
            background = null
            gravity = Gravity.TOP or Gravity.START
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setHorizontallyScrolling(false)
            setPadding(AndroidUtilities.dp(16f), AndroidUtilities.dp(12f), AndroidUtilities.dp(16f), AndroidUtilities.dp(24f))
            hint = LocaleController.getString(R.string.Loading)
            isEnabled = false
        }
        editor = edit
        root.addView(edit, LayoutHelper.createFrame(-1, -1f))
        fragmentView = root
        Utilities.globalQueue.postRunnable {
            val text = runCatching { TextFileViewerActivity.readText(source, MAX_EDIT) }.getOrDefault("")
            AndroidUtilities.runOnUIThread {
                edit.setText(text)
                edit.hint = null
                edit.isEnabled = true
                if (source.length() > MAX_EDIT) BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.InuTextEditPartial)).show()
                edit.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { dirty = true }
                    override fun afterTextChanged(s: android.text.Editable?) {}
                })
            }
        }
        return root
    }

    private fun write(): File? = try {
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "txt")
        val out = File(MetadataCleaner.workDir(), "$base-edited.$ext")
        out.writeText(editor?.text?.toString().orEmpty())
        out
    } catch (e: Throwable) {
        FileLog.e(e)
        BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.InuTextViewerFailed)).show()
        null
    }

    override fun onBackPressed(invoked: Boolean): Boolean {
        if (!dirty) return true
        val ctx = parentActivity ?: return true
        if (invoked) {
            AlertDialog.Builder(ctx, resourceProvider)
                .setTitle(LocaleController.getString(R.string.InuTextEdit))
                .setMessage(LocaleController.getString(R.string.InuTextDiscard))
                .setPositiveButton(LocaleController.getString(R.string.InuTextDiscardYes)) { _, _ -> dirty = false; finishFragment() }
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .show()
        }
        return false
    }

    companion object {
        private const val MENU_PREVIEW = 1
        private const val MENU_SAVE = 2
        private const val MENU_SHARE = 3
        private const val MAX_EDIT = 2L * 1024 * 1024
    }
}
