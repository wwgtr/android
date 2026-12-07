package desu.inugram.ui.tools

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import desu.inugram.helpers.uploader.UploaderHelper
import desu.inugram.helpers.uploader.UploaderStore
import desu.inugram.helpers.uploader.YtLocal
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.BottomSheet
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.LayoutHelper
import java.net.URL

// entiny: the youtube card shown in the app: cover, title and see-through buttons with telegram's own icons; the choice downloads on the phone
class YtSheet private constructor(
    private val fragment: BaseFragment,
    private val info: YtLocal.Info,
    private val target: Long,
    private val targetTitle: String,
) : BottomSheet(fragment.parentActivity, false, fragment.resourceProvider) {

    init {
        val ctx = context
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(AndroidUtilities.dp(16f), AndroidUtilities.dp(16f), AndroidUtilities.dp(16f), AndroidUtilities.dp(12f))
        }
        val header = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val cover = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            background = GradientDrawable().apply {
                cornerRadius = AndroidUtilities.dp(10f).toFloat()
                setColor(Theme.multAlpha(getThemedColor(Theme.key_dialogTextBlack), 0.08f))
            }
        }
        header.addView(cover, LayoutHelper.createLinear(128, 72))
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(ctx).apply {
            text = info.title
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            typeface = AndroidUtilities.bold()
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            setTextColor(getThemedColor(Theme.key_dialogTextBlack))
        })
        val meta = listOfNotNull(
            info.uploader.takeIf { it.isNotBlank() },
            info.duration.takeIf { it > 0 }?.let { AndroidUtilities.formatShortDuration(it) },
            info.playlistCount.takeIf { it > 0 }?.let { LocaleController.formatString(R.string.InuYtPlaylistCount, it) },
        ).joinToString("  ·  ")
        texts.addView(TextView(ctx).apply {
            text = meta
            maxLines = 2
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            setTextColor(getThemedColor(Theme.key_dialogTextGray3))
        }, LayoutHelper.createLinear(-2, -2, 0f, 4f, 0f, 0f))
        header.addView(texts, LayoutHelper.createLinear(0, -2, 1f, 12, 0, 0, 0))
        column.addView(header, LayoutHelper.createLinear(-1, -2))

        val buttons = ArrayList<Triple<String, Int, String>>()
        for ((h, size) in info.heights) {
            buttons += Triple("v$h", if (h >= 720) R.drawable.menu_quality_hd else R.drawable.menu_quality_sd, "${h}p" + if (size > 0) "  ·  " + AndroidUtilities.formatFileSize(size) else "")
        }
        buttons += Triple("best", R.drawable.msg_filehq, LocaleController.getString(R.string.InuUploaderQualityBest))
        buttons += Triple("mp3", R.drawable.msg_filled_data_music, "MP3")
        buttons += Triple("m4a", R.drawable.msg_filled_data_music, "M4A")
        buttons += Triple("flac", R.drawable.msg_filled_data_music, "FLAC")
        buttons += Triple("voice", R.drawable.msg_filled_data_voice, LocaleController.getString(R.string.InuUploaderQualityVoice))
        buttons += Triple("afile", R.drawable.msg_filled_data_files, LocaleController.getString(R.string.InuYtAudioFile))
        buttons += Triple("thumb", R.drawable.msg_filled_data_photos, LocaleController.getString(R.string.InuUploaderQualityThumb))
        buttons += Triple("subs", R.drawable.msg_stories_caption, LocaleController.getString(R.string.InuUploaderQualitySubs))

        var row: LinearLayout? = null
        buttons.forEachIndexed { index, (choice, icon, label) ->
            if (index % 2 == 0) {
                row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                column.addView(row, LayoutHelper.createLinear(-1, 44, 0f, if (index == 0) 14f else 8f, 0f, 0f))
            }
            row!!.addView(button(ctx, icon, label) { pick(choice) }, LayoutHelper.createLinear(0, -1, 1f, if (index % 2 == 1) 8 else 0, 0, 0, 0))
        }
        if (buttons.size % 2 == 1) row?.addView(FrameLayout(ctx), LayoutHelper.createLinear(0, -1, 1f, 8, 0, 0, 0))

        column.addView(TextView(ctx).apply {
            text = LocaleController.getString(R.string.InuYtPhoneNote)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
            setTextColor(getThemedColor(Theme.key_dialogTextGray3))
        }, LayoutHelper.createLinear(-1, -2, 0f, 12f, 0f, 0f))

        setCustomView(ScrollView(ctx).apply { addView(column) })

        info.thumb?.let { url ->
            Utilities.globalQueue.postRunnable {
                val bmp = runCatching { URL(url).openStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()
                if (bmp != null) AndroidUtilities.runOnUIThread { cover.setImageBitmap(bmp) }
            }
        }
    }

    private fun button(ctx: Context, icon: Int, label: String, onClick: () -> Unit) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(AndroidUtilities.dp(12f), 0, AndroidUtilities.dp(12f), 0)
        val fg = getThemedColor(Theme.key_dialogTextBlack)
        background = Theme.createSimpleSelectorRoundRectDrawable(AndroidUtilities.dp(12f), Theme.multAlpha(fg, 0.07f), Theme.multAlpha(fg, 0.16f))
        addView(ImageView(ctx).apply {
            setImageResource(icon)
            colorFilter = PorterDuffColorFilter(getThemedColor(Theme.key_featuredStickers_addButton), PorterDuff.Mode.SRC_IN)
        }, LayoutHelper.createLinear(22, 22))
        addView(TextView(ctx).apply {
            text = label
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(fg)
        }, LayoutHelper.createLinear(-2, -2, 10f, 0f, 0f, 0f))
        setOnClickListener { onClick() }
    }

    private fun pick(choice: String) {
        val opts = JSONObject()
        if (info.playlistCount > 0) opts.put("playlist", true)
        if (UploaderStore.ytSponsor) opts.put("sponsor", true)
        if (UploaderStore.ytSubs) opts.put("subs", true)
        YtLocal.download(fragment.currentAccount, info.url, choice, opts, target, targetTitle)
        dismiss()
        BulletinFactory.of(fragment).createSimpleBulletin(R.raw.forward, LocaleController.getString(R.string.InuYtStarted)).show()
    }

    companion object {
        // entiny: loads the video details on the phone and opens the card; falls back to the github worker when the library is missing
        @JvmStatic
        fun open(fragment: BaseFragment, account: Int, url: String, target: Long, targetTitle: String) {
            if (!YtLocal.available()) {
                UploaderHelper.upload(account, url, target, targetTitle, UploaderHelper.Options(action = "info")) { _, _ -> }
                return
            }
            val bulletin = BulletinFactory.of(fragment).createSimpleBulletin(R.raw.forward, LocaleController.getString(R.string.InuYtLoading))
            bulletin.show()
            YtLocal.info(url) { info, error ->
                bulletin.hide()
                val f = fragment.takeIf { it.parentActivity != null } ?: org.telegram.ui.LaunchActivity.getSafeLastFragment() ?: return@info
                if (info == null) {
                    BulletinFactory.of(f).createErrorBulletin(LocaleController.formatString(R.string.InuUploaderError, error ?: "?")).show()
                    return@info
                }
                f.showDialog(YtSheet(f, info, target, targetTitle))
            }
        }
    }
}
