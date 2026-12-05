package desu.inugram.helpers.tools

import desu.inugram.InuConfig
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
    private const val PNG_CLEAN = 0
    private const val JPG_BACKGROUND = 2
    private const val SHARE = 3

    fun prompt(activity: ChatActivity, message: MessageObject, group: MessageObject.GroupedMessages?) {
        val ctx = activity.parentActivity ?: return
        // entiny: png is always transparent, only the message and its parts; the wallpaper goes only into jpg
        val items = arrayOf<CharSequence>(
            LocaleController.getString(R.string.InuExportImagePngClean),
            LocaleController.getString(R.string.InuExportImageJpg),
            LocaleController.getString(R.string.InuExportImageShare),
        )
        val actions = intArrayOf(PNG_CLEAN, JPG_BACKGROUND, SHARE)
        val withPrevious = android.widget.CheckBox(ctx).apply {
            text = LocaleController.getString(R.string.InuExportImageWithPrevious)
            setTextColor(org.telegram.ui.ActionBar.Theme.getColor(org.telegram.ui.ActionBar.Theme.key_dialogTextBlack, activity.resourceProvider))
            setPadding(AndroidUtilities.dp(4f), 0, 0, 0)
        }
        val holder = android.widget.FrameLayout(ctx).apply {
            setPadding(AndroidUtilities.dp(20f), AndroidUtilities.dp(4f), AndroidUtilities.dp(20f), 0)
            addView(withPrevious)
        }
        AlertDialog.Builder(ctx, activity.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuExportImage))
            .setView(holder)
            .setItems(items) { _, which ->
                val extra = if (withPrevious.isChecked) 5 else 0
                // entiny: the menu and its dim layer must be gone before the screen is captured
                AndroidUtilities.runOnUIThread({ export(activity, message, group, actions[which], extra) }, 350)
            }
            .show()
    }

    // entiny: cells are drawn again into a scaled canvas, so text, emoji and bubbles come out sharp at 3x instead of a screenshot crop
    private fun export(activity: ChatActivity, message: MessageObject, group: MessageObject.GroupedMessages?, action: Int, previous: Int) {
        val root = activity.fragmentView ?: return
        val list = activity.chatListView ?: return
        val ids = HashSet(group?.messages?.map { it.id } ?: listOf(message.id))
        val cells = ArrayList<ChatMessageCell>()
        for (i in 0 until list.childCount) (list.getChildAt(i) as? ChatMessageCell)?.let { if (it.messageObject != null) cells.add(it) }
        if (previous > 0) {
            // entiny: older messages sit above the chosen one on screen, so the cells just above it are taken
            val ordered = cells.sortedBy { it.top }
            val at = ordered.indexOfFirst { it.messageObject!!.id in ids }
            if (at > 0) for (k in maxOf(0, at - previous) until at) ids.add(ordered[k].messageObject!!.id)
        }
        val chosen = cells.filter { it.messageObject!!.id in ids }.sortedBy { it.top }
        if (chosen.isEmpty()) {
            BulletinFactory.of(activity).createErrorBulletin(LocaleController.getString(R.string.InuExportImageScroll)).show()
            return
        }
        val rootPos = IntArray(2).also { root.getLocationInWindow(it) }
        val cellPos = IntArray(2)
        val bounds = Rect()
        val rects = chosen.map { cell ->
            cell.getLocationInWindow(cellPos)
            Rect(cellPos[0] - rootPos[0], cellPos[1] - rootPos[1], cellPos[0] - rootPos[0] + cell.width, cellPos[1] - rootPos[1] + cell.height).also {
                if (bounds.isEmpty) bounds.set(it) else bounds.union(it)
            }
        }
        val pad = AndroidUtilities.dp(8f)
        bounds.inset(-pad, -pad)
        if (!bounds.intersect(0, 0, root.width, root.height)) return
        val scale = InuConfig.MESSAGE_IMAGE_SCALE.value.coerceIn(1, 4).toFloat()
        try {
            val bitmap = Bitmap.createBitmap((bounds.width() * scale).toInt(), (bounds.height() * scale).toInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.scale(scale, scale)
            canvas.translate(-bounds.left.toFloat(), -bounds.top.toFloat())
            desu.inugram.helpers.tools.PrivacyPlusHelper.withoutBlur { if (action == PNG_CLEAN || action == SHARE) {
                chosen.forEachIndexed { i, cell ->
                    canvas.save()
                    canvas.translate(rects[i].left.toFloat(), rects[i].top.toFloat())
                    drawCell(canvas, cell)
                    canvas.restore()
                }
            } else {
                root.draw(canvas)
            } }
            val jpg = action == JPG_BACKGROUND
            val dir = File(ApplicationLoader.applicationContext.filesDir, "cache").apply { mkdirs() }
            val file = File(dir, "message_${message.id}_${System.currentTimeMillis()}." + if (jpg) "jpg" else "png")
            FileOutputStream(file).use { bitmap.compress(if (jpg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, if (jpg) 95 else 100, it) }
            bitmap.recycle()
            if (action == SHARE) share(activity, file) else save(activity, file, jpg)
        } catch (e: Throwable) {
            FileLog.e(e)
            BulletinFactory.of(activity).createErrorBulletin(LocaleController.getString(R.string.InuExportImageFailed)).show()
        }
    }

    // entiny: telegram's saveFile refuses files from the app's private folder, so the image is written to the gallery directly
    private fun save(activity: ChatActivity, file: File, jpg: Boolean) {
        Thread {
            val ok = try {
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    MediaController.saveFileInternal(0, file, file.name) != null
                } else {
                    val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES), desu.inugram.InuConfig.DOWNLOAD_DIRECTORY.value).apply { mkdirs() }
                    val dest = File(dir, file.name)
                    file.copyTo(dest, overwrite = true)
                    android.media.MediaScannerConnection.scanFile(ApplicationLoader.applicationContext, arrayOf(dest.absolutePath), arrayOf(if (jpg) "image/jpeg" else "image/png"), null)
                    true
                }
            } catch (e: Throwable) {
                org.telegram.messenger.FileLog.e(e)
                false
            }
            AndroidUtilities.runOnUIThread {
                if (ok) {
                    BulletinFactory.of(activity).createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.InuExportImageSaved)).show()
                } else {
                    BulletinFactory.of(activity).createErrorBulletin(LocaleController.getString(R.string.InuExportImageFailed)).show()
                }
            }
        }.start()
    }

    // entiny: the chat list draws some layers of a cell itself (gradient bubbles, album time and captions, outbound content), so they are drawn here the same way
    private fun drawCell(canvas: Canvas, cell: ChatMessageCell) {
        runCatching { if (cell.drawBackgroundInParent()) cell.drawBackgroundInternal(canvas, true) }
        cell.draw(canvas)
        if (cell.currentPosition != null) {
            runCatching {
                cell.drawTime(canvas, 1f, true)
                cell.drawNamesLayout(canvas, 1f)
                cell.drawCaptionLayout(canvas, false, 1f)
                cell.drawCommentLayout(canvas, 1f)
                cell.drawReactionsLayout(canvas, 1f, null)
            }
        }
        runCatching { if (cell.hasOutboundsContent()) cell.drawOutboundsContent(canvas) }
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
