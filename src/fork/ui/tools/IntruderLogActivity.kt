package desu.inugram.ui.tools

import android.graphics.BitmapFactory
import android.view.View
import android.widget.ImageView
import desu.inugram.helpers.tools.IntruderHelper
import desu.inugram.ui.settings.SettingsPageActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class IntruderLogActivity : SettingsPageActivity() {
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuIntruderLog)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val photos = IntruderHelper.photos()
        if (photos.isEmpty()) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuIntruderEmpty)))
            return
        }
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuIntruderLog)))
        photos.forEachIndexed { i, f ->
            items.add(UItem.asButton(ROW_BASE + i, R.drawable.msg_photos, LocaleController.formatDateTime(f.lastModified() / 1000L, true)))
        }
        items.add(UItem.asShadow(null))
        items.add(UItem.asButton(ROW_CLEAR, R.drawable.msg_delete, LocaleController.getString(R.string.InuIntruderClear)).red())
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id == ROW_CLEAR) {
            IntruderHelper.clear()
            listView?.adapter?.update(true)
            return
        }
        val file = IntruderHelper.photos().getOrNull(item.id - ROW_BASE) ?: return
        val ctx = parentActivity ?: return
        val bitmap = try { BitmapFactory.decodeFile(file.absolutePath) } catch (_: Throwable) { null } ?: return
        val image = ImageView(ctx).apply {
            setImageBitmap(bitmap)
            adjustViewBounds = true
            setPadding(AndroidUtilities.dp(16f), AndroidUtilities.dp(8f), AndroidUtilities.dp(16f), 0)
        }
        AlertDialog.Builder(ctx, resourceProvider)
            .setView(image)
            .setPositiveButton(LocaleController.getString(R.string.OK), null)
            .show()
    }

    companion object {
        private const val ROW_BASE = 33000
        private const val ROW_CLEAR = 32999
    }
}
