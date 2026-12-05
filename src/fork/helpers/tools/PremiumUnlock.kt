package desu.inugram.helpers.tools

import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs
import desu.inugram.helpers.LocalPremiumHelper
import org.telegram.messenger.FileLog
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig

// entiny: the owner asked for every locally unlockable premium feature to be on; done once, so turning any of them off later sticks
object PremiumUnlock {
    private const val KEY = "premium_unlock_v1"

    fun once() {
        val prefs = InuPrefs.of("inugram_unlock")
        if (prefs.getBoolean(KEY, false)) return
        try {
            for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
                val config = UserConfig.getInstance(a)
                if (config.isClientActivated) LocalPremiumHelper.seedRealPremium(config.getCurrentUser(), a)
            }
            InuConfig.LOCAL_PREMIUM.value = true
            InuConfig.LOCAL_CUSTOM_EMOJI.value = true
            InuConfig.LOCAL_REACTIONS.value = true
            InuConfig.UNLIMITED_PINNED_CHATS.value = true
            InuConfig.UNLIMITED_FAVORITE_STICKERS.value = true
            InuConfig.UNLIMITED_FOLDER_CHATS.value = true
            for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
                val config = UserConfig.getInstance(a)
                if (!config.isClientActivated) continue
                LocalPremiumHelper.applyToSelfUser(config.getCurrentUser(), a)
                NotificationCenter.getInstance(a).postNotificationName(NotificationCenter.currentUserPremiumStatusChanged)
            }
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.premiumStatusChangedGlobal)
            prefs.edit().putBoolean(KEY, true).apply()
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }
}
