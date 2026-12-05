package desu.inugram.ui.tools

import desu.inugram.helpers.tools.ChatStatsHelper
import desu.inugram.ui.settings.SettingsPageActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import android.view.View
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class ChatStatsActivity(private val dialogId: Long) : SettingsPageActivity() {
    private var stats: ChatStatsHelper.Stats? = null
    private var loading = true

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuChatStats)

    override fun onFragmentCreate(): Boolean {
        val account = currentAccount
        MessagesStorage.getInstance(account).storageQueue.postRunnable {
            val result = try { ChatStatsHelper.compute(account, dialogId) } catch (_: Throwable) { null }
            AndroidUtilities.runOnUIThread {
                stats = result
                loading = false
                listView?.adapter?.update(true)
            }
        }
        return super.onFragmentCreate()
    }

    private fun peerName(id: Long): String {
        val controller = MessagesController.getInstance(currentAccount)
        return if (id > 0) controller.getUser(id)?.let { UserObject.getUserName(it) } ?: "ID $id"
        else controller.getChat(-id)?.title ?: "ID $id"
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val s = stats
        if (loading) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuChatStatsLoading)))
            return
        }
        if (s == null || s.total == 0) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuChatStatsEmpty)))
            return
        }
        var id = 1
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuChatStatsOverview)))
        items.add(UItem.asButton(id++, LocaleController.getString(R.string.InuChatStatsTotal), s.total.toString()))
        items.add(UItem.asButton(id++, LocaleController.getString(R.string.InuChatStatsMine), s.outgoing.toString()))
        items.add(UItem.asButton(id++, LocaleController.getString(R.string.InuChatStatsMedia), s.media.toString()))
        if (s.firstDate > 0) {
            items.add(UItem.asButton(id++, LocaleController.getString(R.string.InuChatStatsSince), LocaleController.formatDateChat(s.firstDate.toLong())))
            val days = ((s.lastDate - s.firstDate) / 86_400).coerceAtLeast(1)
            items.add(UItem.asButton(id++, LocaleController.getString(R.string.InuChatStatsPerDay), String.format(java.util.Locale.US, "%.1f", s.total.toFloat() / days)))
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuChatStatsInfo)))
        if (s.bySender.size > 1) {
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuChatStatsSenders)))
            for ((peer, count) in s.bySender) {
                val pct = count * 100 / s.total
                items.add(UItem.asButton(id++, peerName(peer), "$count · $pct%"))
            }
            items.add(UItem.asShadow(null))
        }
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuChatStatsHours)))
        val maxHour = s.byHour.maxOrNull()?.coerceAtLeast(1) ?: 1
        for (h in 0 until 24) {
            if (s.byHour[h] == 0) continue
            val bar = "▇".repeat((s.byHour[h] * 12 / maxHour).coerceAtLeast(1))
            items.add(UItem.asButton(id++, String.format(java.util.Locale.US, "%02d:00", h), "$bar ${s.byHour[h]}"))
        }
        items.add(UItem.asShadow(null))
        if (s.topWords.isNotEmpty()) {
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuChatStatsWords)))
            for ((word, count) in s.topWords) items.add(UItem.asButton(id++, word, count.toString()))
            items.add(UItem.asShadow(null))
        }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {}
}
