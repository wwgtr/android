package desu.inugram.helpers.chat

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory

// entiny: range selection in a chat. the selected messages are anchors: everything between the first and last, or between each pair, is selected, inverted or cleared. messages that are not loaded are fetched from the server, so message 1 and message 1000 are enough to pick the whole stretch
object RangeSelectHelper {
    enum class Mode(val title: Int) {
        SPAN(R.string.InuRangeSpan),
        PAIRS(R.string.InuRangePairs),
        INVERT(R.string.InuRangeInvert),
        CLEAR(R.string.InuRangeClear),
    }

    enum class Filter(val title: Int) {
        ALL(R.string.InuRangeAll),
        MINE(R.string.InuRangeMine),
        OTHERS(R.string.InuRangeOthers),
        SENDER(R.string.InuRangeSender),
        MEDIA(R.string.InuRangeMedia),
        TEXT(R.string.InuRangeText),
    }

    private const val PAGE = 100
    private const val MAX_FETCH = 10_000

    private var lastMode = Mode.SPAN
    private var lastFilter = Filter.ALL

    private fun side(activity: ChatActivity): Int {
        val a = activity.selectedMessagesIds[0].size()
        val b = activity.selectedMessagesIds[1].size()
        return when {
            a >= 2 && b == 0 -> 0
            b >= 2 && a == 0 -> 1
            else -> -1
        }
    }

    @JvmStatic
    fun canShow(activity: ChatActivity): Boolean = side(activity) >= 0

    private fun anchors(activity: ChatActivity, side: Int): IntArray {
        val arr = activity.selectedMessagesIds[side]
        return IntArray(arr.size()) { arr.keyAt(it) }.filter { it > 0 }.sorted().toIntArray()
    }

    private fun ranges(anchors: IntArray, mode: Mode): List<IntRange> = when (mode) {
        Mode.PAIRS -> (0 until anchors.size / 2).map { anchors[it * 2]..anchors[it * 2 + 1] }
        else -> if (anchors.size >= 2) listOf(anchors.first()..anchors.last()) else emptyList()
    }

    // entiny: two anchors and the last choice was the plain span: one tap selects everything between them; otherwise the options come up
    @JvmStatic
    fun onClick(activity: ChatActivity) {
        val side = side(activity)
        if (side < 0) return
        if (anchors(activity, side).size == 2 && lastMode == Mode.SPAN && lastFilter == Filter.ALL) {
            run(activity, side, Mode.SPAN, Filter.ALL)
        } else {
            showOptions(activity)
        }
    }

    @JvmStatic
    fun showOptions(activity: ChatActivity): Boolean {
        val side = side(activity)
        if (side < 0) return false
        val context = activity.parentActivity ?: return false
        val anchors = anchors(activity, side)
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(AndroidUtilities.dp(22f), AndroidUtilities.dp(4f), AndroidUtilities.dp(22f), 0)
        }
        layout.addView(label(context, LocaleController.formatString(R.string.InuRangeAnchors, anchors.size, anchors.first(), anchors.last()), false))
        layout.addView(label(context, LocaleController.getString(R.string.InuRangeHow), true))
        val modes = group(context, Mode.values().map { LocaleController.getString(it.title) }, lastMode.ordinal)
        if (anchors.size < 4) (modes.getChildAt(Mode.PAIRS.ordinal) as RadioButton).isEnabled = false
        layout.addView(modes)
        layout.addView(label(context, LocaleController.getString(R.string.InuRangeWhich), true))
        val filters = group(context, Filter.values().map { LocaleController.getString(it.title) }, lastFilter.ordinal)
        layout.addView(filters)
        AlertDialog.Builder(context, activity.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuSelectRange))
            .setView(layout)
            .setPositiveButton(LocaleController.getString(R.string.InuRangeApply)) { _, _ ->
                val mode = Mode.values()[modes.indexOfChild(modes.findViewById(modes.checkedRadioButtonId)).coerceAtLeast(0)]
                val filter = Filter.values()[filters.indexOfChild(filters.findViewById(filters.checkedRadioButtonId)).coerceAtLeast(0)]
                lastMode = mode
                lastFilter = filter
                run(activity, side, mode, filter)
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
        return true
    }

    private fun label(context: Context, text: String, header: Boolean) = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (header) 15f else 14f)
        setTextColor(Theme.getColor(if (header) Theme.key_dialogTextBlue2 else Theme.key_dialogTextGray3))
        if (header) typeface = AndroidUtilities.bold()
        setPadding(0, AndroidUtilities.dp(if (header) 12f else 0f), 0, AndroidUtilities.dp(4f))
    }

    private fun group(context: Context, titles: List<String>, checked: Int) = RadioGroup(context).apply {
        orientation = RadioGroup.VERTICAL
        titles.forEachIndexed { i, t ->
            val button = RadioButton(context).apply {
                id = View.generateViewId()
                text = t
                setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            }
            addView(button)
            if (i == checked) button.isChecked = true
        }
    }

    private fun selectable(msg: MessageObject): Boolean {
        if (msg.isDateObject || msg.isSponsored || msg.isAnyGift) return false
        if (msg.id <= 0 && !msg.isSendError) return false
        if (msg.messageOwner is TLRPC.TL_messageService) return false
        return !BlockedMessagesHelper.shouldHide(msg)
    }

    private fun hasMedia(msg: MessageObject): Boolean {
        val media = msg.messageOwner?.media ?: return false
        return media !is TLRPC.TL_messageMediaEmpty && media !is TLRPC.TL_messageMediaWebPage
    }

    private fun passes(msg: MessageObject, filter: Filter, sender: Long): Boolean = when (filter) {
        Filter.ALL -> true
        Filter.MINE -> msg.isOut
        Filter.OTHERS -> !msg.isOut
        Filter.SENDER -> msg.fromChatId == sender
        Filter.MEDIA -> hasMedia(msg)
        Filter.TEXT -> !hasMedia(msg)
    }

    // entiny: the server is asked only in the plain chat history, where ids map onto one peer; threads, topics and saved sub-chats use what is loaded
    private fun canFetch(activity: ChatActivity): Boolean =
        activity.chatMode == 0 && !activity.isThreadChat && activity.topicId == 0L

    private fun run(activity: ChatActivity, side: Int, mode: Mode, filter: Filter) {
        val anchors = anchors(activity, side)
        val ranges = ranges(anchors, mode)
        if (ranges.isEmpty()) return
        val peer = if (side == 0) activity.dialogId else activity.mergeDialogId
        val sender = activity.selectedMessagesIds[side].get(anchors.first())?.fromChatId ?: 0L
        val loaded = HashMap<Int, MessageObject>()
        for (msg in activity.messages) {
            if (msg.id > 0 && (if (msg.dialogId == activity.dialogId) 0 else 1) == side) loaded[msg.id] = msg
        }
        val finish = { fetched: Collection<MessageObject>, truncated: Boolean ->
            val all = HashMap<Int, MessageObject>(loaded)
            fetched.forEach { all.putIfAbsent(it.id, it) }
            apply(activity, side, anchors, ranges, mode, filter, sender, all, truncated)
        }
        if (!canFetch(activity) || peer == 0L) {
            finish(emptyList(), false)
            return
        }
        val lo = ranges.minOf { it.first }
        val hi = ranges.maxOf { it.last }
        fetch(activity, peer, lo, hi, finish)
    }

    private fun fetch(activity: ChatActivity, peer: Long, lo: Int, hi: Int, done: (Collection<MessageObject>, Boolean) -> Unit) {
        val context = activity.parentActivity ?: return
        val account = activity.currentAccount
        val controller = MessagesController.getInstance(account)
        val inputPeer = controller.getInputPeer(peer) ?: run { done(emptyList(), false); return }
        val out = ArrayList<MessageObject>()
        var cancelled = false
        var reqId = 0
        val progress = AlertDialog(context, AlertDialog.ALERT_TYPE_SPINNER)
        progress.setCanCancel(true)
        progress.setOnCancelListener {
            cancelled = true
            if (reqId != 0) ConnectionsManager.getInstance(account).cancelRequest(reqId, true)
        }
        progress.showDelayed(250)

        fun page(offsetId: Int) {
            val req = TLRPC.TL_messages_getHistory().apply {
                this.peer = inputPeer
                offset_id = offsetId
                limit = PAGE
            }
            reqId = ConnectionsManager.getInstance(account).sendRequest(req) { response, error ->
                AndroidUtilities.runOnUIThread {
                    if (cancelled) return@runOnUIThread
                    val res = response as? TLRPC.messages_Messages
                    if (res == null || error != null) {
                        progress.dismiss()
                        done(out, false)
                        return@runOnUIThread
                    }
                    controller.putUsers(res.users, false)
                    controller.putChats(res.chats, false)
                    var lowest = Int.MAX_VALUE
                    for (m in res.messages) {
                        if (m.id < lowest) lowest = m.id
                        if (m.id < lo || m.id > hi) continue
                        m.dialog_id = peer
                        out.add(MessageObject(account, m, false, false))
                    }
                    val truncated = out.size >= MAX_FETCH
                    if (res.messages.isEmpty() || lowest <= lo || truncated) {
                        progress.dismiss()
                        done(out, truncated)
                    } else {
                        page(lowest)
                    }
                }
            }
        }
        page(hi + 1)
    }

    private fun apply(
        activity: ChatActivity,
        side: Int,
        anchors: IntArray,
        ranges: List<IntRange>,
        mode: Mode,
        filter: Filter,
        sender: Long,
        all: Map<Int, MessageObject>,
        truncated: Boolean,
    ) {
        if (activity.isFinished || !activity.actionBar.isActionModeShowed) return
        val selected = activity.selectedMessagesIds[side]
        val anchorSet = anchors.toHashSet()
        val toggle = ArrayList<MessageObject>()
        for (id in all.keys.sorted()) {
            if (ranges.none { id in it } || id in anchorSet) continue
            val msg = all[id] ?: continue
            if (!selectable(msg)) continue
            val isSel = selected.indexOfKey(id) >= 0
            val want = when (mode) {
                Mode.SPAN, Mode.PAIRS -> !isSel && passes(msg, filter, sender)
                Mode.INVERT -> passes(msg, filter, sender)
                Mode.CLEAR -> isSel && passes(msg, filter, sender)
            }
            if (want) toggle.add(msg)
        }
        if (toggle.isEmpty()) {
            BulletinFactory.of(activity).createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.InuRangeNothing)).show()
            return
        }
        for (i in toggle.indices) activity.addToSelectedMessages(toggle[i], false, i == toggle.size - 1)
        activity.updateActionModeTitle()
        activity.updateVisibleRows()
        val total = activity.selectedMessagesIds[0].size() + activity.selectedMessagesIds[1].size()
        val text = LocaleController.formatString(R.string.InuRangeDone, toggle.size, total) +
            if (truncated) "\n" + LocaleController.formatString(R.string.InuRangeTruncated, MAX_FETCH) else ""
        BulletinFactory.of(activity).createSimpleBulletin(R.raw.done, text).show()
    }
}
