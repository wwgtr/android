package desu.inugram.helpers.prayer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import desu.inugram.helpers.prayer.PrayerTimes.Slot
import org.telegram.messenger.FileLog

class AdhanReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        try {
            when (intent?.action) {
                desu.inugram.helpers.hadith.HadithScheduler.ACTION_FIRE -> {
                    if (desu.inugram.helpers.hadith.HadithScheduler.isEnabled()) {
                        desu.inugram.helpers.hadith.HadithScheduler.onFire(context)
                    }
                }
                AdhanScheduler.ACTION_FIRE -> {
                    val slot = intent.getStringExtra(AdhanScheduler.EXTRA_SLOT)
                        ?.let { name -> Slot.entries.firstOrNull { it.name == name } }
                    if (slot != null && PrayerHelper.isEnabled() && PrayerHelper.notifies(slot)) {
                        AdhanNotifier.fire(context, slot, intent.getLongExtra(AdhanScheduler.EXTRA_AT, 0L))
                    }
                }
            }
        } catch (e: Throwable) {
            FileLog.e(e)
        } finally {
            // entiny: the chain only survives if the next alarm is armed even after a failed fire
            AdhanScheduler.reschedule()
        }
    }
}
