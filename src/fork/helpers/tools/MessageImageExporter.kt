package desu.inugram.helpers.tools

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import androidx.core.content.FileProvider
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Cells.ChatMessageCell
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import java.io.File
import java.io.FileOutputStream

// entiny: the message is captured exactly as drawn on screen, wallpaper, fonts, custom emoji, media and reactions included
object MessageImageExporter {
    private const val SAVE = 0
    private const val SAVE_JPG = 1
    private const val SHARE = 2

    fun prompt(activity: ChatActivity, message: MessageObject, group: MessageObject.GroupedMessages?) {
        val ctx = activity.parentActivity ?: return
        val items = arrayOf<CharSequence>(
            LocaleController.getString(R.string.InuExportImagePng),
            LocaleController.getString(R.string.InuExportImageJpg),
            LocaleController.getString(R.string.InuExportImageShare),
        )
        AlertDialog.Builder(ctx, activity.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuExportImage))
            .setItems(items) { _, which ->
                // entiny: the menu and its dim layer must be gone before the screen is captured
                AndroidUtilities.runOnUIThread({ export(activity, message, group, which) }, 350)
            }
            .show()
    }

    private fun export(activity: ChatActivity, message: MessageObject, group: MessageObject.GroupedMessages?, action: Int) {
        val root = activity.fragmentView ?: return
        val list = activity.chatListView ?: return
        val ids = group?.messages?.map { it.id }?.toSet() ?: setOf(message.id)
        val bounds = Rect()
        val rootPos = IntArray(2).also { root.getLocationInWindow(it) }
        val cellPos = IntArray(2)
        for (i in 0 until list.childCount) {
            val cell = list.getChildAt(i) as? ChatMessageCell ?: continue
            val obj = cell.messageObject ?: continue
            if (obj.id !in ids) continue
            cell.getLocationInWindow(cellPos)
            val r = Rect(cellPos[0] - rootPos[0], cellPos[1] - rootPos[1], cellPos[0] - rootPos[0] + cell.width, cellPos[1] - rootPos[1] + cell.height)
            if (bounds.isEmpty) bounds.set(r) else bounds.union(r)
        }
        if (bounds.isEmpty) {
            BulletinFactory.of(activity).createErrorBulletin(LocaleController.getString(R.string.InuExportImageScroll)).show()
            return
        }
        val pad = AndroidUtilities.dp(8f)
        bounds.inset(-pad, -pad)
        if (!bounds.intersect(0, 0, root.width, root.height)) return
        try {
            val full = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(full))
            val crop = Bitmap.createBitmap(full, bounds.left, bounds.top, bounds.width(), bounds.height())
            if (crop != full) full.recycle()
            val jpg = action == SAVE_JPG
            val dir = File(ApplicationLoader.applicationContext.filesDir, "cache").apply { mkdirs() }
            val file = File(dir, "message_${message.id}_${System.currentTimeMillis()}." + if (jpg) "jpg" else "png")
            FileOutputStream(file).use { crop.compress(if (jpg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, if (jpg) 95 else 100, it) }
            crop.recycle()
            if (action == SHARE) share(activity, file) else save(activity, file, jpg)
        } catch (e: Throwable) {
            FileLog.e(e)
            BulletinFactory.of(activity).createErrorBulletin(LocaleController.getString(R.string.InuExportImageFailed)).show()
        }
    }

    private fun save(activity: ChatActivity, file: File, jpg: Boolean) {
        val ctx = activity.parentActivity ?: return
        MediaController.saveFile(file.absolutePath, ctx, 0, file.name, if (jpg) "image/jpeg" else "image/png") { _ ->
            AndroidUtilities.runOnUIThread {
                BulletinFactory.of(activity).createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.InuExportImageSaved)).show()
            }
        }
    }

    private fun share(activity: ChatActivity, file: File) {
        val ctx = activity.parentActivity ?: return
        val uri = FileProvider.getUriForFile(ctx, ApplicationLoader.getApplicationId() + ".provider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(intent, LocaleController.getString(R.string.InuExportImageShare)))
    }
}
