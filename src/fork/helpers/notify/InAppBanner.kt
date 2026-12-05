package desu.inugram.helpers.notify

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserObject
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.AvatarDrawable
import org.telegram.ui.Components.BackupImageView
import org.telegram.ui.LaunchActivity

// entiny: a rounded banner that slides from the top while the app is open; it uses the app's font, a chosen colour and size, a tap opens the chat and a swipe up dismisses it
object InAppBanner {
    private var current: View? = null
    private val hide = Runnable { dismiss() }

    @JvmStatic
    fun onNewMessage(message: MessageObject, account: Int) {
        if (!InuConfig.NOTIFY_IN_APP_BANNER.value) return
        if (message.isOutOwner || ApplicationLoader.mainInterfacePaused) return
        val dialogId = message.dialogId
        val controller = MessagesController.getInstance(account)
        if (controller.isDialogMuted(dialogId, 0)) return
        AndroidUtilities.runOnUIThread {
            val activity = LaunchActivity.instance ?: return@runOnUIThread
            val last = activity.actionBarLayout?.lastFragment
            if (last is ChatActivity && last.dialogId == dialogId) return@runOnUIThread
            val peer: TLObject? = if (DialogObject.isUserDialog(dialogId)) controller.getUser(dialogId) else controller.getChat(-dialogId)
            val title = when (peer) {
                is TLRPC.User -> UserObject.getUserName(peer)
                is TLRPC.Chat -> peer.title
                else -> ""
            }
            val sender = if (!DialogObject.isUserDialog(dialogId)) controller.getUser(message.senderId)?.let { UserObject.getFirstName(it) } else null
            val body = (message.messageText ?: message.messageOwner?.message ?: "").toString().replace('\n', ' ')
            // entiny: privacy wins over the banner, generic notifications, hidden text, locked or hidden chats show a neutral line only
            if (masked(message, account, dialogId)) {
                show(activity, null, org.telegram.messenger.LocaleController.getString(org.telegram.messenger.R.string.InuBannerNewMessage), "") { openChat(activity, dialogId) }
                return@runOnUIThread
            }
            show(activity, peer, title, if (sender != null) "$sender: $body" else body) { openChat(activity, dialogId) }
        }
    }

    private fun masked(message: MessageObject, account: Int, dialogId: Long): Boolean =
        runCatching {
            desu.inugram.helpers.tools.PrivacyPlusHelper.hideText(message) ||
                desu.inugram.helpers.security.ChatLockHelper.shouldMaskPreview(account, dialogId) ||
                desu.inugram.helpers.dialogs.ManualHideHelper.isHidden(account, dialogId) ||
                desu.inugram.helpers.dialogs.ManualHideHelper.shouldMaskPreview(account, dialogId)
        }.getOrDefault(true)

    private fun openChat(activity: LaunchActivity, dialogId: Long) {
        val args = Bundle()
        if (DialogObject.isUserDialog(dialogId)) args.putLong("user_id", dialogId) else args.putLong("chat_id", -dialogId)
        activity.actionBarLayout?.presentFragment(ChatActivity(args))
    }

    private fun background(): Int = when (InuConfig.NOTIFY_BANNER_STYLE.value) {
        1 -> 0xF2FFFFFF.toInt()
        2 -> NotifyStyleHelper.PALETTE[InuConfig.NOTIFY_COLOR_PRIVATE.value.coerceIn(0, NotifyStyleHelper.PALETTE.size - 1)]
        else -> 0xE6202226.toInt()
    }

    private fun foreground(): Int = if (InuConfig.NOTIFY_BANNER_STYLE.value == 1) 0xFF111111.toInt() else Color.WHITE

    fun show(activity: LaunchActivity, peer: TLObject?, title: String, text: String, onTap: () -> Unit) {
        dismiss()
        val root = activity.window?.decorView as? ViewGroup ?: return
        val scale = when (InuConfig.NOTIFY_BANNER_SIZE.value) { 0 -> 0.9f; 2 -> 1.15f; else -> 1f }
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(AndroidUtilities.dp(12f), AndroidUtilities.dp(10f), AndroidUtilities.dp(14f), AndroidUtilities.dp(10f))
            background = GradientDrawable().apply {
                cornerRadius = AndroidUtilities.dp(22f).toFloat()
                setColor(background())
            }
            elevation = AndroidUtilities.dp(8f).toFloat()
        }
        val avatar = BackupImageView(activity).apply { setRoundRadius(AndroidUtilities.dp(20f * scale)) }
        val drawable = AvatarDrawable()
        if (peer != null) {
            drawable.setInfo(org.telegram.messenger.UserConfig.selectedAccount, peer)
            avatar.setForUserOrChat(peer, drawable)
        } else {
            drawable.setInfo(0L, title, null)
            avatar.setImageDrawable(drawable)
        }
        card.addView(avatar, LinearLayout.LayoutParams(AndroidUtilities.dp(40f * scale), AndroidUtilities.dp(40f * scale)))
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(AndroidUtilities.dp(12f), 0, 0, 0)
        }
        column.addView(TextView(activity).apply {
            this.text = title
            setTextColor(foreground())
            textSize = 15f * scale
            typeface = AndroidUtilities.bold()
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        })
        column.addView(TextView(activity).apply {
            this.text = text
            setTextColor(foreground())
            alpha = 0.85f
            textSize = 14f * scale
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        card.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val holder = FrameLayout(activity)
        holder.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = AndroidUtilities.dp(10f)
            rightMargin = AndroidUtilities.dp(10f)
            topMargin = AndroidUtilities.statusBarHeight + AndroidUtilities.dp(6f)
        })
        var downY = 0f
        card.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downY = e.rawY; true }
                MotionEvent.ACTION_MOVE -> { v.translationY = minOf(0f, e.rawY - downY); true }
                MotionEvent.ACTION_UP -> {
                    if (e.rawY - downY < -AndroidUtilities.dp(30f)) dismiss()
                    else if (kotlin.math.abs(e.rawY - downY) < AndroidUtilities.dp(8f)) { dismiss(); onTap() }
                    else v.animate().translationY(0f).setDuration(150).start()
                    true
                }
                else -> false
            }
        }
        root.addView(holder, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        current = holder
        card.translationY = -AndroidUtilities.dp(120f).toFloat()
        card.animate().translationY(0f).setDuration(260).start()
        AndroidUtilities.cancelRunOnUIThread(hide)
        AndroidUtilities.runOnUIThread(hide, 4_500)
    }

    fun dismiss() {
        AndroidUtilities.cancelRunOnUIThread(hide)
        val v = current ?: return
        current = null
        (v.parent as? ViewGroup)?.removeView(v)
    }
}
