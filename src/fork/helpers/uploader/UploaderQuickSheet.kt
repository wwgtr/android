package desu.inugram.helpers.uploader

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import desu.inugram.ui.settings.UploaderComposeActivity
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.BottomSheet
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import java.net.URLDecoder

// entiny: one card, five type chips and a send button; name, icon, playlist, subtitles and clip stay behind "more options" so a plain link is one tap
object UploaderQuickSheet {
    private class Kind(val label: Int, val mode: String, val quality: String)

    private val KINDS = listOf(
        Kind(R.string.InuUploaderKindAuto, "auto", "best"),
        Kind(R.string.InuUploaderKindVideo, "video", "best"),
        Kind(R.string.InuUploaderKindAudio, "audio", "mp3"),
        Kind(R.string.InuUploaderKindVoice, "voice", "voice"),
        Kind(R.string.InuUploaderKindFile, "document", "best"),
    )

    fun show(fragment: BaseFragment, links: String, target: Long, targetTitle: String) {
        val context = fragment.parentActivity ?: return
        var urls = UploaderComposeActivity.parse(links)
        if (urls.isEmpty()) return
        var kind = 0
        val theme = fragment.resourceProvider
        val text = Theme.getColor(Theme.key_dialogTextBlack, theme)
        val gray = Theme.getColor(Theme.key_dialogTextGray2, theme)
        val accent = Theme.getColor(Theme.key_featuredStickers_addButton, theme)
        val sheet = BottomSheet(context, false, theme)
        val dp = { v: Float -> AndroidUtilities.dp(v) }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(12f))
        }

        val icon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            background = GradientDrawable().apply { cornerRadius = dp(14f).toFloat(); setColor(Theme.multAlpha(accent, 0.14f)) }
            setColorFilter(accent)
        }
        val title = TextView(context).apply {
            setTextColor(text)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
            typeface = AndroidUtilities.bold()
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
        }
        val subtitle = TextView(context).apply {
            setTextColor(gray)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            background = Theme.createRoundRectDrawable(dp(16f), Theme.multAlpha(text, 0.05f))
            addView(icon, LinearLayout.LayoutParams(dp(46f), dp(46f)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12f), 0, dp(6f), 0)
                addView(title)
                addView(subtitle)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(ImageView(context).apply {
                setImageResource(R.drawable.msg_edit)
                setColorFilter(gray)
            }, LinearLayout.LayoutParams(dp(22f), dp(22f)))
        }

        fun bindCard() {
            val video = urls.any { UploaderComposeActivity.isVideoSite(it) }
            icon.setImageResource(if (video) R.drawable.msg_videocall else R.drawable.msg_filled_data_files)
            if (urls.size > 1) {
                title.text = LocaleController.formatString(R.string.InuUploaderComposeLinks, urls.size)
                subtitle.text = urls.joinToString("  ") { host(it) }
            } else {
                title.text = fileName(urls[0]).ifEmpty { host(urls[0]) }
                subtitle.text = urls[0]
            }
        }
        bindCard()
        card.setOnClickListener {
            showInputDialog(fragment, LocaleController.getString(R.string.InuUploaderComposeLink), "https://…", initialText = urls.joinToString("\n"), multiline = true) { t ->
                val list = UploaderComposeActivity.parse(t)
                if (list.isEmpty()) return@showInputDialog false
                urls = list
                bindCard()
                true
            }
        }
        root.addView(card)

        val chips = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12f), 0, dp(4f)) }
        val chipViews = ArrayList<TextView>()
        fun bindChips() {
            chipViews.forEachIndexed { i, chip ->
                val on = i == kind
                chip.setTextColor(if (on) Theme.getColor(Theme.key_featuredStickers_buttonText, theme) else text)
                chip.background = Theme.createRoundRectDrawable(dp(18f), if (on) accent else Theme.multAlpha(text, 0.07f))
            }
        }
        KINDS.forEachIndexed { i, k ->
            val chip = TextView(context).apply {
                this.text = LocaleController.getString(k.label)
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
                typeface = AndroidUtilities.bold()
                gravity = Gravity.CENTER
                setPadding(dp(14f), 0, dp(14f), 0)
                setOnClickListener { kind = i; bindChips() }
            }
            chipViews.add(chip)
            chips.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36f)).apply { marginEnd = dp(8f) })
        }
        bindChips()
        root.addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(chips) })

        val hint = TextView(context).apply {
            setTextColor(gray)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f)
            setPadding(dp(2f), dp(6f), dp(2f), 0)
            this.text = LocaleController.getString(R.string.InuUploaderQuickHint)
        }
        root.addView(hint)

        val send = TextView(context).apply {
            this.text = LocaleController.getString(R.string.InuUploaderComposeSend)
            setTextColor(Theme.getColor(Theme.key_featuredStickers_buttonText, theme))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            typeface = AndroidUtilities.bold()
            gravity = Gravity.CENTER
            background = Theme.AdaptiveRipple.filledRectByKey(Theme.key_featuredStickers_addButton, 12f)
        }
        root.addView(send, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48f)).apply { topMargin = dp(14f) })

        val more = TextView(context).apply {
            this.text = LocaleController.getString(R.string.InuUploaderQuickMore)
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            gravity = Gravity.CENTER
            setPadding(0, dp(12f), 0, dp(4f))
            typeface = Typeface.DEFAULT
        }
        root.addView(more, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        root.addView(TextView(context).apply {
            setTextColor(gray)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
            gravity = Gravity.CENTER
            this.text = targetTitle.takeIf { it.isNotBlank() }?.let { LocaleController.formatString(R.string.InuUploaderComposeTarget, it) }.orEmpty()
        })

        more.setOnClickListener {
            sheet.dismiss()
            fragment.presentFragment(UploaderComposeActivity(urls.joinToString("\n"), target, targetTitle))
        }
        send.setOnClickListener {
            if (!send.isEnabled) return@setOnClickListener
            send.isEnabled = false
            send.alpha = 0.6f
            send(fragment, urls, KINDS[kind], target, targetTitle) { error ->
                if (error == null) {
                    sheet.dismiss()
                    BulletinFactory.of(fragment).createSimpleBulletin(R.raw.forward, LocaleController.getString(R.string.InuUploaderQueued)).show()
                } else {
                    send.isEnabled = true
                    send.alpha = 1f
                    BulletinFactory.of(fragment).createErrorBulletin(LocaleController.formatString(R.string.InuUploaderError, error)).show()
                }
            }
        }

        sheet.setCustomView(root)
        fragment.showDialog(sheet)
    }

    // entiny: a video site on "auto" asks the worker for info first, so the bot answers with its quality buttons instead of a quality guessed here
    private fun send(fragment: BaseFragment, urls: List<String>, kind: Kind, target: Long, targetTitle: String, done: (String?) -> Unit) {
        val name = UploaderStore.nameTemplate.ifBlank { null }
        var pending = urls.size
        var failed: String? = null
        for (url in urls) {
            val video = UploaderComposeActivity.isVideoSite(url)
            val options = when {
                video && kind.mode == "auto" -> UploaderHelper.Options(action = "info")
                video -> UploaderHelper.Options(name, null, kind.mode, kind.quality)
                else -> UploaderHelper.Options(name, null, kind.mode, "best")
            }
            UploaderHelper.upload(fragment.currentAccount, url, target, targetTitle, options) { ok, error ->
                if (!ok) failed = error ?: "?"
                if (--pending == 0) AndroidUtilities.runOnUIThread { done(failed) }
            }
        }
    }

    private fun host(url: String): String = runCatching { Uri.parse(url).host.orEmpty().removePrefix("www.") }.getOrDefault(url)

    private fun fileName(url: String): String =
        runCatching { URLDecoder.decode(Uri.parse(url).lastPathSegment.orEmpty(), "UTF-8") }.getOrDefault("").takeIf { it.contains('.') }.orEmpty()

    fun clipboardLink(context: Context): String? = runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
    }.getOrNull()?.let { UploaderComposeActivity.parse(it).firstOrNull() }
}
