package desu.inugram.ui.settings

import desu.inugram.InuConfig
import desu.inugram.helpers.ProxyVpnHelper
import desu.inugram.helpers.dialogs.ManualHideHelper
import desu.inugram.helpers.proxy.CensorshipHelper
import desu.inugram.helpers.proxy.ProxyRotationHelper
import desu.inugram.helpers.security.BiometricHelper
import desu.inugram.helpers.security.ChatLockHelper
import desu.inugram.helpers.theme.ChatThemeOverrideHelper
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.Components.UItem
import org.telegram.ui.ProxyListActivity

// entiny: our settings live apart from the upstream schema files so upstream reshuffles do not conflict with them
object WwgtrSchemas {
    val CHAT_HELPERS = schema("chat-helpers", R.string.InuGroupChatHelpers, R.drawable.msg_reactions2) {
        section(R.string.InuQuickReplies) {
            toggle(InuConfig.QUICK_REPLIES_ENABLED, R.string.InuQuickReplies, R.string.InuQuickRepliesInfo, onChange = { page, _ -> page.refresh() })
            link(R.string.InuQuickRepliesManage, R.drawable.msg_message, value = { InuConfig.QUICK_REPLIES.value.size.takeIf { it > 0 }?.toString() }, visible = { InuConfig.QUICK_REPLIES_ENABLED.value }, slug = "quick-replies-open") { QuickRepliesActivity() }
        }
        section(R.string.InuPerChatTheme) {
            toggle(InuConfig.PER_CHAT_THEME, R.string.InuPerChatTheme, R.string.InuPerChatThemeInfo, onChange = { page, _ -> page.refresh() })
            link(R.string.InuPerChatThemeManage, R.drawable.msg_theme, value = { ChatThemeOverrideHelper.count().takeIf { it > 0 }?.toString() }, visible = { InuConfig.PER_CHAT_THEME.value }, slug = "per-chat-theme-open") { PerChatThemeActivity() }
        }
        section(R.string.InuAutoReaction) {
            toggle(InuConfig.AUTO_REACTION, R.string.InuAutoReaction, R.string.InuAutoReactionInfo, onChange = { page, _ -> page.refresh() })
            link(R.string.InuAutoReactionChats, R.drawable.msg_emoji_smiles, value = { InuConfig.AUTO_REACTION_CHATS.value.size.takeIf { it > 0 }?.toString() }, visible = { InuConfig.AUTO_REACTION.value }, slug = "auto-reaction-chats-open") { AutoReactionChatsActivity() }
            link(R.string.InuAutoReactMembers, R.drawable.msg_reactions2, value = { InuConfig.AUTO_REACTION_MEMBERS.value.size.takeIf { it > 0 }?.toString() }, visible = { InuConfig.AUTO_REACTION.value }, slug = "auto-reaction-members-open") { AutoReactMembersActivity() }
            toggle(InuConfig.AUTO_REACTION_RANDOM_DELAY, R.string.InuAutoReactDelay, R.string.InuAutoReactDelayInfo, visible = { InuConfig.AUTO_REACTION.value })
            toggle(InuConfig.AUTO_REACTION_IN_GHOST, R.string.InuAutoReactGhost, R.string.InuAutoReactGhostInfo, visible = { InuConfig.AUTO_REACTION.value })
            choice(InuConfig.AUTO_REACTION_FROM_HOUR, R.string.InuAutoReactFrom, listOf(R.string.InuAlways, R.string.InuHour0, R.string.InuHour1, R.string.InuHour2, R.string.InuHour3, R.string.InuHour4, R.string.InuHour5, R.string.InuHour6, R.string.InuHour7, R.string.InuHour8, R.string.InuHour9, R.string.InuHour10, R.string.InuHour11, R.string.InuHour12, R.string.InuHour13, R.string.InuHour14, R.string.InuHour15, R.string.InuHour16, R.string.InuHour17, R.string.InuHour18, R.string.InuHour19, R.string.InuHour20, R.string.InuHour21, R.string.InuHour22, R.string.InuHour23), (-1..23).toList().toIntArray(), visible = { InuConfig.AUTO_REACTION.value })
            choice(InuConfig.AUTO_REACTION_TO_HOUR, R.string.InuAutoReactTo, listOf(R.string.InuAlways, R.string.InuHour0, R.string.InuHour1, R.string.InuHour2, R.string.InuHour3, R.string.InuHour4, R.string.InuHour5, R.string.InuHour6, R.string.InuHour7, R.string.InuHour8, R.string.InuHour9, R.string.InuHour10, R.string.InuHour11, R.string.InuHour12, R.string.InuHour13, R.string.InuHour14, R.string.InuHour15, R.string.InuHour16, R.string.InuHour17, R.string.InuHour18, R.string.InuHour19, R.string.InuHour20, R.string.InuHour21, R.string.InuHour22, R.string.InuHour23), (-1..23).toList().toIntArray(), visible = { InuConfig.AUTO_REACTION.value && InuConfig.AUTO_REACTION_FROM_HOUR.value >= 0 })
        }
        section(R.string.InuChatLock, visible = { BiometricHelper.isSupported() }) {
            toggle(InuConfig.CHAT_LOCK, R.string.InuChatLock, R.string.InuChatLockInfo, onChange = { page, _ -> page.refresh() })
            link(R.string.InuChatLockList, R.drawable.msg_secret, value = { ChatLockHelper.count(UserConfig.selectedAccount).takeIf { it > 0 }?.toString() }, visible = { InuConfig.CHAT_LOCK.value }, slug = "chat-lock-list-open") { LockedChatsActivity() }
            toggle(InuConfig.CHAT_LOCK_HIDE, R.string.InuChatLockHide, R.string.InuChatLockHideInfo, visible = { InuConfig.CHAT_LOCK.value })
            toggle(InuConfig.CHAT_LOCK_MASK_PREVIEW, R.string.InuChatLockMaskPreview, visible = { InuConfig.CHAT_LOCK.value })
        }
        section(R.string.InuManualHide) {
            toggle(InuConfig.MANUAL_HIDE, R.string.InuManualHide, R.string.InuManualHideInfo, onChange = { page, _ -> page.refresh() })
            link(R.string.InuManualHideList, R.drawable.msg_archive_hide, value = { ManualHideHelper.count(UserConfig.selectedAccount).takeIf { it > 0 }?.toString() }, visible = { InuConfig.MANUAL_HIDE.value }, slug = "hidden-chats-list-open") { HiddenChatsActivity() }
            toggle(InuConfig.MANUAL_HIDE_MUTE, R.string.InuManualHideMute, visible = { InuConfig.MANUAL_HIDE.value })
            toggle(InuConfig.MANUAL_HIDE_BLOCK_CALLS, R.string.InuManualHideBlockCalls, R.string.InuManualHideBlockCallsInfo, visible = { InuConfig.MANUAL_HIDE.value })
        }
        section {
            link(R.string.InuMassDelete, R.drawable.msg_delete, slug = "mass-delete-open") { MassDeleteActivity() }
        }
        section(R.string.InuContactFilters) {
            toggle(InuConfig.FILTER_DELETED_ACCOUNTS, R.string.InuFilterDeletedAccounts, R.string.InuFilterDeletedAccountsInfo)
            toggle(InuConfig.FILTER_BLOCKED_CONTACTS, R.string.InuFilterBlockedContacts)
        }
        section(R.string.InuCensorWords, R.string.InuCensorWordsFooter) {
            toggle(InuConfig.CENSOR_WORDS_ENABLED, R.string.InuCensorWordsEnable, R.string.InuCensorWordsEnableInfo, onChange = { page, _ -> page.refresh() })
            custom(
                "censor-words-list", R.string.InuCensorWordsList,
                visible = { InuConfig.CENSOR_WORDS_ENABLED.value },
                build = { _, id -> UItem.asButton(id, LocaleController.getString(R.string.InuCensorWordsList), InuConfig.CENSOR_WORDS.value.size.takeIf { it > 0 }?.toString() ?: "") },
                click = { page, _ ->
                    showInputDialog(page, LocaleController.getString(R.string.InuCensorWordsList), LocaleController.getString(R.string.InuCensorWordsHint), InuConfig.CENSOR_WORDS.value.joinToString("، ").ifEmpty { null }, multiline = true) { text ->
                        InuConfig.CENSOR_WORDS.value = text.split(',', '،', '\n').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                        page.refresh()
                        true
                    }
                },
            )
        }
        section(R.string.InuCallsSection) {
            toggle(InuConfig.CALL_HD_QUALITY, R.string.InuCallHdQuality, R.string.InuCallHdQualityInfo)
            toggle(InuConfig.SCREEN_RECORDING, R.string.InuScreenRecording, R.string.InuScreenRecordingInfo, onChange = { page, _ -> page.refresh() })
            choice(InuConfig.SCREEN_RECORD_QUALITY, R.string.InuScreenRecordQuality, listOf(R.string.InuScreenRecordQ720, R.string.InuScreenRecordQ1080, R.string.InuScreenRecordQNative), intArrayOf(0, 1, 2), visible = { InuConfig.SCREEN_RECORDING.value })
        }
        section(R.string.InuDownloadsAndNetwork) {
            toggle(InuConfig.ALWAYS_SEND_PHOTOS_HD, R.string.InuAlwaysSendPhotosHd, R.string.InuAlwaysSendPhotosHdInfo)
            choice(
                InuConfig.VOICE_QUALITY, R.string.InuVoiceQuality,
                listOf(R.string.InuVoiceQualityStock, R.string.InuVoiceQualityClear, R.string.InuVoiceQualitySmart, R.string.InuVoiceQualityHigh, R.string.InuVoiceQualityStudio), intArrayOf(0, 1, 2, 3, 4),
                onChange = { _ -> desu.inugram.helpers.media.MediaQuality.applyVoice() },
            )
        }
    }

    val CONNECTION = schema("proxy", R.string.InuProxyPage, R.drawable.msg_link) {
        notice(R.string.InuProxyDisclaimer)
        section(R.string.InuWarpHeader, R.string.InuWarpFooter) {
            toggle(InuConfig.SMART_CONNECT, R.string.InuSmartConnect, R.string.InuSmartConnectInfo, onChange = { _, _ -> desu.inugram.helpers.proxy.WarpHelper.onSettingsChanged() })
            toggle(InuConfig.WARP_ENABLED, R.string.InuWarpAlways, R.string.InuWarpAlwaysInfo, onChange = { page, _ -> desu.inugram.helpers.proxy.WarpHelper.onSettingsChanged(); page.refresh() })
            choice(InuConfig.WARP_MODE, R.string.InuWarpMode, listOf(R.string.InuWarpModeAuto, R.string.InuWarpModePlain, R.string.InuWarpModeHidden), intArrayOf(0, 1, 2), onChange = { _ -> desu.inugram.helpers.proxy.WarpHelper.rescan() })
            custom(
                "warp-status", R.string.InuWarpStatus,
                build = { _, id -> UItem.asButton(id, LocaleController.getString(R.string.InuWarpStatus), desu.inugram.helpers.proxy.WarpHelper.statusText()) },
                click = { page, _ -> page.refresh() },
            )
            link(R.string.InuWarpDetails, R.drawable.msg_info, slug = "warp-details-open") { WarpDetailsActivity() }
            custom(
                "active-route", R.string.InuActiveRoute,
                build = { _, id -> UItem.asButton(id, LocaleController.getString(R.string.InuActiveRoute), desu.inugram.helpers.proxy.WarpHelper.routeText()) },
                click = { page, _ -> page.refresh() },
            )
            custom(
                "warp-rescan", R.string.InuWarpRescan,
                build = { _, id -> UItem.asButton(id, LocaleController.getString(R.string.InuWarpRescan)) },
                click = { page, _ -> desu.inugram.helpers.proxy.WarpHelper.rescan(); page.refresh() },
            )
            custom(
                "warp-reset", R.string.InuWarpReset,
                build = { _, id -> UItem.asButton(id, LocaleController.getString(R.string.InuWarpReset)) },
                click = { page, _ -> desu.inugram.helpers.proxy.WarpHelper.resetAccount(); page.refresh() },
            )
        }
        section(R.string.InuProxyListHeader) {
            toggle(InuConfig.PROXY_LIST_TOOLS, R.string.InuProxyListTools, R.string.InuProxyListToolsInfo)
            toggle(InuConfig.PROXY_LIST_MENU, R.string.InuProxyListMenu, R.string.InuProxyListMenuInfo)
            toggle(InuConfig.PROXY_CONNECT_CHOICE, R.string.InuProxyConnectChoice, R.string.InuProxyConnectChoiceInfo)
        }
        section(R.string.InuProxyLinksHeader) {
            toggle(InuConfig.PROXY_LINK_ALERT, R.string.InuProxyLinkAlert, R.string.InuProxyLinkAlertInfo)
        }
        section(R.string.InuProxyRotationHeader) {
            toggle(
                InuConfig.PROXY_AGGRESSIVE_ROTATION, R.string.InuProxyAggressiveRotation, R.string.InuProxyAggressiveRotationInfo,
                onChange = { _, _ -> ProxyRotationHelper.onToggle() },
            )
        }
        section(R.string.InuProxyTunnelHeader) {
            toggle(
                InuConfig.ANTICENSOR_WS_TUNNEL, R.string.InuWsTunnel, R.string.InuWsTunnelInfo,
                onChange = { _, on -> CensorshipHelper.setTunnelEnabled(on) },
            )
            toggle(
                InuConfig.LEAK_GUARD, R.string.InuLeakGuard, R.string.InuLeakGuardInfo,
                onChange = { _, on -> CensorshipHelper.setLeakGuardEnabled(on) },
            )
        }
        section(R.string.InuProxyRelatedHeader) {
            custom(
                "proxy-list-open", R.string.ProxySettings,
                build = { _, id -> UItem.asButton(id, R.drawable.msg_link, LocaleController.getString(R.string.ProxySettings)) },
                click = { page, _ -> page.presentFragment(ProxyListActivity()) },
            )
            toggle(InuConfig.AUTO_DISABLE_PROXY_ON_VPN, R.string.InuAutoDisableProxyOnVpn, onChange = { _, _ -> ProxyVpnHelper.reconcile() })
        }
    }
}
