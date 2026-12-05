package desu.inugram.helpers.identity

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.messenger.browser.Browser
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.BottomSheet
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.AvatarDrawable
import org.telegram.ui.Components.BackupImageView
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.LayoutHelper

// entiny: the owner's account gets a royal look wherever someone meets it: a crown bar on the profile, a crown button in the private chat and a royal card with his own buttons
object RoyalProfile {
    private const val GOLD = 0xFFE9C46A.toInt()
    private const val GOLD_DEEP = 0xFFB8860B.toInt()
    private const val NIGHT = 0xFF14100A.toInt()
    private const val NIGHT_SOFT = 0xFF2A1F0C.toInt()
    private const val MENU_ID = 0x52_4F_59

    @Volatile
    private var welcomed = false

    private fun isRoyal(userId: Long): Boolean = userId > 0 && DevIdentity.isDev(userId)

    private fun isSelf(account: Int): Boolean = UserConfig.getInstance(account).clientUserId == DevIdentity.devId

    // ---- profile

    @JvmStatic
    fun attachProfile(fragment: BaseFragment, root: View?, userId: Long, list: View?) {
        try {
            if (!isRoyal(userId) || root !is FrameLayout) return
            val context = root.context
            val bar = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(AndroidUtilities.dp(6f), AndroidUtilities.dp(6f), AndroidUtilities.dp(6f), AndroidUtilities.dp(6f))
                background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(NIGHT, NIGHT_SOFT, NIGHT)).apply {
                    cornerRadius = AndroidUtilities.dp(28f).toFloat()
                    setStroke(AndroidUtilities.dp(1.5f), GOLD)
                }
                elevation = AndroidUtilities.dp(6f).toFloat()
                isClickable = true
            }
            bar.addView(pill(context, R.drawable.msg_message, LocaleController.getString(R.string.InuRoyalMessage)) { openChat(fragment) }, LayoutHelper.createLinear(0, 44, 1f, 2, 0, 2, 0))
            bar.addView(pill(context, R.drawable.inu_royal_crown, LocaleController.getString(R.string.InuRoyalCard), filled = true) { showCard(fragment) }, LayoutHelper.createLinear(0, 44, 1.2f, 2, 0, 2, 0))
            bar.addView(pill(context, R.drawable.msg_copy, LocaleController.getString(R.string.InuRoyalCopyId)) { copyId(fragment) }, LayoutHelper.createLinear(0, 44, 1f, 2, 0, 2, 0))
            val bottom = AndroidUtilities.navigationBarHeight + AndroidUtilities.dp(12f)
            root.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
                leftMargin = AndroidUtilities.dp(14f)
                rightMargin = AndroidUtilities.dp(14f)
                bottomMargin = bottom
            })
            // entiny: the list gets room at the bottom so the bar never hides the last rows
            (list as? ViewGroup)?.let {
                it.clipToPadding = false
                it.setPadding(it.paddingLeft, it.paddingTop, it.paddingRight, it.paddingBottom + AndroidUtilities.dp(72f))
            }
            if (!welcomed && !isSelf(fragment.currentAccount)) {
                welcomed = true
                AndroidUtilities.runOnUIThread({ if (fragment.parentActivity != null && !fragment.isFinished) showCard(fragment) }, 450)
            }
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    // ---- private chat

    @JvmStatic
    fun attachChat(fragment: ChatActivity, dialogId: Long) {
        try {
            if (!isRoyal(dialogId)) return
            val menu = fragment.actionBar?.createMenu() ?: return
            val item = menu.addItemAt(0, MENU_ID, 0, null, 0, CrownDrawable(fragment.parentActivity ?: return), AndroidUtilities.dp(48f), LocaleController.getString(R.string.InuRoyalCard), fragment.resourceProvider)
            item.setOnClickListener { showCard(fragment) }
            item.contentDescription = LocaleController.getString(R.string.InuRoyalCard)
            if (!isSelf(fragment.currentAccount)) {
                AndroidUtilities.runOnUIThread({
                    if (fragment.parentActivity == null || fragment.isFinished) return@runOnUIThread
                    runCatching { BulletinFactory.of(fragment).createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.InuRoyalWelcome)).show() }
                }, 600)
            }
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    // ---- the royal card

    fun showCard(fragment: BaseFragment) {
        val context = fragment.parentActivity ?: return
        try {
            val sheet = BottomSheet(context, false)
            sheet.setApplyTopPadding(false)
            sheet.setApplyBottomPadding(false)
            sheet.fixNavigationBar(NIGHT)
            sheet.setBackgroundColor(NIGHT)
            sheet.setCustomView(buildCard(context, fragment, sheet))
            sheet.show()
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    private fun user(account: Int): TLRPC.User? = MessagesController.getInstance(account).getUser(DevIdentity.devId)

    private fun buildCard(context: Context, fragment: BaseFragment, sheet: BottomSheet): View {
        val account = fragment.currentAccount
        val user = user(account)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(AndroidUtilities.dp(20f), AndroidUtilities.dp(22f), AndroidUtilities.dp(20f), AndroidUtilities.dp(18f) + AndroidUtilities.navigationBarHeight)
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(NIGHT_SOFT, NIGHT, NIGHT)).apply {
                val r = AndroidUtilities.dp(22f).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
        }
        root.addView(android.widget.ImageView(context).apply {
            setImageResource(R.drawable.inu_royal_crown)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        }, LayoutHelper.createLinear(48, 48, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 0))

        val ring = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                colors = intArrayOf(GOLD, GOLD_DEEP, GOLD)
                gradientType = GradientDrawable.SWEEP_GRADIENT
            }
            setPadding(AndroidUtilities.dp(3f), AndroidUtilities.dp(3f), AndroidUtilities.dp(3f), AndroidUtilities.dp(3f))
        }
        val avatar = BackupImageView(context).apply { setRoundRadius(AndroidUtilities.dp(45f)) }
        val drawable = AvatarDrawable()
        if (user != null) {
            drawable.setInfo(account, user)
            avatar.setForUserOrChat(user, drawable)
        } else {
            drawable.setInfo(DevIdentity.devId, DevIdentity.devLabel(), null)
            avatar.setImageDrawable(drawable)
        }
        ring.addView(avatar, LayoutHelper.createFrame(90, 90f))
        root.addView(ring, LayoutHelper.createLinear(96, 96, Gravity.CENTER_HORIZONTAL, 0, 6, 0, 0))

        val name = user?.let { UserObject.getUserName(it) }?.takeIf { it.isNotBlank() } ?: DevIdentity.devLabel()
        root.addView(TextView(context).apply {
            text = name
            setTextColor(GOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22f)
            typeface = AndroidUtilities.bold()
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 12f, 0f, 0f))

        root.addView(TextView(context).apply {
            text = DevIdentity.devLabel().ifEmpty { LocaleController.getString(R.string.InuRoyalCard) }
            setTextColor(0xFFF5E6B8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            gravity = Gravity.CENTER
            setPadding(AndroidUtilities.dp(14f), AndroidUtilities.dp(4f), AndroidUtilities.dp(14f), AndroidUtilities.dp(4f))
            background = GradientDrawable().apply {
                cornerRadius = AndroidUtilities.dp(14f).toFloat()
                setStroke(AndroidUtilities.dp(1f), GOLD_DEEP)
                setColor(0x33E9C46A)
            }
        }, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 8, 0, 0))

        val username = user?.let { UserObject.getPublicUsername(it) }
        val meta = buildString {
            if (!username.isNullOrEmpty()) append("@").append(username).append("  ·  ")
            append("ID ").append(DevIdentity.devId)
        }
        root.addView(TextView(context).apply {
            text = meta
            setTextColor(0xB3FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            gravity = Gravity.CENTER
            setOnClickListener { copyId(fragment) }
        }, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 10f, 0f, 4f))

        if (isSelf(account)) {
            root.addView(TextView(context).apply {
                text = LocaleController.getString(R.string.InuRoyalSelf)
                setTextColor(GOLD)
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
                gravity = Gravity.CENTER
            }, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 2f, 0f, 2f))
        }

        fun row(vararg views: View) = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            views.forEach { addView(it, LayoutHelper.createLinear(0, 48, 1f, 4, 0, 4, 0)) }
        }
        val close = { runCatching { sheet.dismiss() } }
        root.addView(row(
            pill(context, R.drawable.msg_message, LocaleController.getString(R.string.InuRoyalMessage), filled = true) { close(); openChat(fragment) },
            pill(context, R.drawable.msg_share, LocaleController.getString(R.string.InuRoyalShare)) { close(); share(fragment, username) },
        ), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 14f, 0f, 0f))
        val updates = DevIdentity.updatesChannel()
        val fonts = DevIdentity.fontsChannel()
        if (updates.isNotEmpty() || fonts.isNotEmpty()) {
            val views = ArrayList<View>()
            if (updates.isNotEmpty()) views.add(pill(context, R.drawable.msg_channel, DevIdentity.updatesLabel().ifEmpty { updates }) { close(); openLink(fragment, updates) })
            if (fonts.isNotEmpty()) views.add(pill(context, R.drawable.msg_text_outlined, DevIdentity.fontsLabel().ifEmpty { fonts }) { close(); openLink(fragment, fonts) })
            root.addView(row(*views.toTypedArray()), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 8f, 0f, 0f))
        }
        val lastRow = ArrayList<View>()
        lastRow.add(pill(context, R.drawable.msg_copy, LocaleController.getString(R.string.InuRoyalCopyId)) { copyId(fragment) })
        if (!isSelf(account)) lastRow.add(pill(context, R.drawable.msg_contacts, LocaleController.getString(R.string.InuRoyalVisit)) { close(); leaveVisit(fragment) })
        root.addView(row(*lastRow.toTypedArray()), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 8f, 0f, 0f))
        return root
    }

    private fun pill(context: Context, iconRes: Int, label: String, filled: Boolean = false, onClick: () -> Unit): View =
        TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            typeface = if (filled) AndroidUtilities.bold() else Typeface.DEFAULT
            val tint = if (filled) NIGHT else GOLD
            setTextColor(tint)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(AndroidUtilities.dp(10f), 0, AndroidUtilities.dp(10f), 0)
            context.resources.getDrawable(iconRes, null)?.mutate()?.let { icon ->
                if (iconRes != R.drawable.inu_royal_crown || filled) icon.colorFilter = android.graphics.PorterDuffColorFilter(tint, android.graphics.PorterDuff.Mode.SRC_IN)
                icon.setBounds(0, 0, AndroidUtilities.dp(20f), AndroidUtilities.dp(20f))
                setCompoundDrawablesRelative(icon, null, null, null)
                compoundDrawablePadding = AndroidUtilities.dp(6f)
            }
            background = GradientDrawable().apply {
                cornerRadius = AndroidUtilities.dp(22f).toFloat()
                if (filled) {
                    colors = intArrayOf(GOLD_DEEP, GOLD)
                    orientation = GradientDrawable.Orientation.LEFT_RIGHT
                } else {
                    setColor(0x1FE9C46A)
                    setStroke(AndroidUtilities.dp(1f), GOLD_DEEP)
                }
            }
            foreground = org.telegram.ui.ActionBar.Theme.createSelectorDrawable(0x33FFFFFF, org.telegram.ui.ActionBar.Theme.RIPPLE_MASK_ROUNDRECT_6DP)
            setOnClickListener { runCatching { onClick() }.onFailure { FileLog.e(it) } }
        }

    // ---- actions

    private fun openChat(fragment: BaseFragment) {
        if (fragment is ChatActivity && fragment.dialogId == DevIdentity.devId) return
        val args = Bundle().apply { putLong("user_id", DevIdentity.devId) }
        fragment.presentFragment(ChatActivity(args))
    }

    private fun openLink(fragment: BaseFragment, username: String) {
        val context = fragment.parentActivity ?: return
        Browser.openUrl(context, "https://t.me/$username")
    }

    // entiny: telegram tells nobody who opened a profile, so a visit reaches the owner only when the visitor taps this and sends it himself
    private fun leaveVisit(fragment: BaseFragment) {
        val text = LocaleController.getString(R.string.InuRoyalVisitText)
        val params = org.telegram.messenger.SendMessagesHelper.SendMessageParams.of(text, DevIdentity.devId)
        org.telegram.messenger.SendMessagesHelper.getInstance(fragment.currentAccount).sendMessage(params)
        runCatching { BulletinFactory.of(fragment).createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.InuRoyalVisitSent)).show() }
    }

    private fun copyId(fragment: BaseFragment) {
        AndroidUtilities.addToClipboard(DevIdentity.devId.toString())
        runCatching { BulletinFactory.of(fragment).createCopyBulletin(LocaleController.getString(R.string.InuRoyalIdCopied)).show() }
    }

    private fun share(fragment: BaseFragment, username: String?) {
        val context = fragment.parentActivity ?: return
        val link = if (!username.isNullOrEmpty()) "https://t.me/$username" else "tg://user?id=${DevIdentity.devId}"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, link)
        }
        runCatching { context.startActivity(Intent.createChooser(intent, LocaleController.getString(R.string.InuRoyalShare))) }
    }

    // entiny: the crown keeps its own colours, the action bar tint is ignored on purpose
    private class CrownDrawable(context: Context) : Drawable() {
        private val inner: Drawable? = context.resources.getDrawable(R.drawable.inu_royal_crown, null)?.mutate()

        override fun draw(canvas: Canvas) {
            val d = inner ?: return
            val size = AndroidUtilities.dp(24f)
            val l = bounds.centerX() - size / 2
            val t = bounds.centerY() - size / 2
            d.setBounds(l, t, l + size, t + size)
            d.draw(canvas)
        }

        override fun getIntrinsicWidth(): Int = AndroidUtilities.dp(24f)
        override fun getIntrinsicHeight(): Int = AndroidUtilities.dp(24f)
        override fun setAlpha(alpha: Int) {
            inner?.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {}

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
