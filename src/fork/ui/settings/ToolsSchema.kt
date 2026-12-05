package desu.inugram.ui.settings

import desu.inugram.InuConfig
import desu.inugram.helpers.tools.AutoDeleteHelper
import desu.inugram.helpers.tools.FocusModeHelper
import desu.inugram.helpers.tools.ToolsLifecycle
import desu.inugram.helpers.tools.UsageTimerHelper
import desu.inugram.ui.showInputDialog
import desu.inugram.ui.tools.AdhkarActivity
import desu.inugram.ui.tools.ConfigChatsActivity
import desu.inugram.ui.tools.ContactChangesActivity
import desu.inugram.ui.tools.IntruderLogActivity
import desu.inugram.ui.tools.OccasionsActivity
import desu.inugram.ui.tools.TasbihActivity
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.ChatObject
import org.telegram.ui.Components.UItem

// entiny: one page for the privacy, productivity, islamic, admin and interface tools
object ToolsSchema {
    private fun count(item: InuConfig.StringSetItem): CharSequence? = item.value.size.takeIf { it > 0 }?.toString()

    private fun SectionBuilder.textRow(slug: String, titleRes: Int, hintRes: Int, item: InuConfig.StringItem, visible: () -> Boolean) {
        custom(
            slug, titleRes, visible = visible,
            build = { _, id -> UItem.asButton(id, LocaleController.getString(titleRes), item.value.ifEmpty { LocaleController.getString(R.string.InuToolsNotSet) }.take(40)) },
            click = { page, _ ->
                showInputDialog(page, LocaleController.getString(titleRes), LocaleController.getString(hintRes), item.value.ifEmpty { null }, multiline = true) { text ->
                    item.value = text.trim()
                    page.refresh()
                    true
                }
            },
        )
    }

    private fun askCalculatorCode(page: SchemaPageActivity) {
        val dialog = showInputDialog(
            page, LocaleController.getString(R.string.InuCalculatorCode), LocaleController.getString(R.string.InuCalculatorCodeHint),
            inputType = android.text.InputType.TYPE_CLASS_NUMBER,
        ) { text ->
            val code = text.trim()
            if (code.length < 3 || !code.all { it.isDigit() }) return@showInputDialog false
            desu.inugram.ui.disguise.CalculatorGate.setCode(code)
            page.refresh()
            true
        }
        dialog?.setOnDismissListener {
            if (!desu.inugram.ui.disguise.CalculatorGate.hasCode()) InuConfig.CALCULATOR_DISGUISE.value = false
            page.refresh()
        }
    }

    private fun isChannel(dialogId: Long): Boolean {
        if (dialogId >= 0) return false
        val chat = MessagesController.getInstance(UserConfig.selectedAccount).getChat(-dialogId) ?: return false
        return ChatObject.isChannelAndNotMegaGroup(chat)
    }

    private fun isGroup(dialogId: Long): Boolean {
        if (dialogId >= 0) return false
        val chat = MessagesController.getInstance(UserConfig.selectedAccount).getChat(-dialogId) ?: return false
        return !ChatObject.isChannelAndNotMegaGroup(chat)
    }

    val TOOLS = schema("extra-tools", R.string.InuExtraTools, R.drawable.msg_customize) {
        section(R.string.InuCalculatorDisguise, R.string.InuCalculatorFooter) {
            toggle(InuConfig.CALCULATOR_DISGUISE, R.string.InuCalculatorDisguise, R.string.InuCalculatorDisguiseInfo, onChange = { page, on ->
                if (on && !desu.inugram.ui.disguise.CalculatorGate.hasCode()) askCalculatorCode(page) else page.refresh()
            })
            custom(
                "calculator-code", R.string.InuCalculatorCode, visible = { InuConfig.CALCULATOR_DISGUISE.value },
                build = { _, id -> UItem.asButton(id, LocaleController.getString(R.string.InuCalculatorCode), LocaleController.getString(if (desu.inugram.ui.disguise.CalculatorGate.hasCode()) R.string.InuCalculatorCodeSet else R.string.InuToolsNotSet)) },
                click = { page, _ -> askCalculatorCode(page) },
            )
            choice(InuConfig.CALC_LOCK_AFTER, R.string.InuCalculatorLockAfter, listOf(R.string.InuCalculatorEveryOpen, R.string.InuMinutes1, R.string.InuMinutes5, R.string.InuMinutes15), intArrayOf(0, 1, 5, 15), visible = { InuConfig.CALCULATOR_DISGUISE.value })
            choice(InuConfig.CALC_THEME, R.string.InuCalculatorTheme, listOf(R.string.InuCalculatorThemeSystem, R.string.InuCalculatorThemeDark, R.string.InuCalculatorThemeLight), intArrayOf(0, 1, 2), visible = { InuConfig.CALCULATOR_DISGUISE.value })
            choice(InuConfig.CALC_ACCENT, R.string.InuCalculatorAccent, listOf(R.string.InuCalculatorAccentOrange, R.string.InuCalculatorAccentBlue, R.string.InuCalculatorAccentGreen, R.string.InuCalculatorAccentPurple), intArrayOf(0, 1, 2, 3), visible = { InuConfig.CALCULATOR_DISGUISE.value })
            toggle(InuConfig.CALC_LAUNCHER, R.string.InuCalculatorLauncher, R.string.InuCalculatorLauncherInfo, visible = { InuConfig.CALCULATOR_DISGUISE.value }, onChange = { _, on ->
                desu.inugram.ui.disguise.CalculatorLock.applyLauncher(on)
            })
            custom(
                "calculator-preview", R.string.InuCalculatorPreview, visible = { InuConfig.CALCULATOR_DISGUISE.value && desu.inugram.ui.disguise.CalculatorGate.hasCode() },
                build = { _, id -> UItem.asButton(id, LocaleController.getString(R.string.InuCalculatorPreview)) },
                click = { page, _ -> page.parentActivity?.let { desu.inugram.ui.disguise.CalculatorLock.preview(it) } },
            )
        }
        section(R.string.InuToolsPrivacy) {
            link(R.string.InuDuress, R.drawable.msg_permissions, slug = "duress-open") { desu.inugram.ui.tools.DuressSettingsActivity() }
            toggle(InuConfig.INTRUDER_SELFIE, R.string.InuIntruderSelfie, R.string.InuIntruderSelfieInfo, onChange = { page, _ -> page.refresh() })
            link(R.string.InuIntruderLog, R.drawable.msg_photos, visible = { InuConfig.INTRUDER_SELFIE.value }, slug = "intruder-log-open") { IntruderLogActivity() }
            toggle(InuConfig.PANIC_SHAKE, R.string.InuPanicShake, R.string.InuPanicShakeInfo, onChange = { page, _ -> page.refresh() })
            toggle(InuConfig.PANIC_SHAKE_LOCK, R.string.InuPanicShakeLock, R.string.InuPanicShakeLockInfo, visible = { InuConfig.PANIC_SHAKE.value })
            choice(
                InuConfig.RECENTS_MODE, R.string.InuRecentsMode,
                listOf(R.string.InuRecentsOff, R.string.InuRecentsHidePreview, R.string.InuRecentsExclude), intArrayOf(0, 1, 2),
                onChange = { page -> page.parentActivity?.let { ToolsLifecycle.applyRecents(it) } },
            )
            toggle(InuConfig.CALL_RECORDING, R.string.InuCallRecording, R.string.InuCallRecordingInfo, onChange = { page, _ -> page.refresh() })
            link(R.string.InuCallRecordings, R.drawable.msg_voicechat, value = { desu.inugram.helpers.calls.CallRecorder.recordings().size.takeIf { it > 0 }?.toString() }, visible = { InuConfig.CALL_RECORDING.value }, slug = "call-recordings-open") { desu.inugram.ui.tools.CallRecordingsActivity() }
            toggle(InuConfig.LINK_GUARD, R.string.InuLinkGuard, R.string.InuLinkGuardInfo)
            toggle(InuConfig.DANGEROUS_FILE_WARN, R.string.InuDangerousFile, R.string.InuDangerousFileInfo)
            toggle(InuConfig.AUTO_DELETE_MINE, R.string.InuAutoDeleteMine, R.string.InuAutoDeleteMineInfo, onChange = { page, _ -> page.refresh() })
            choice(InuConfig.AUTO_DELETE_DAYS, R.string.InuAutoDeleteDays, listOf(R.string.InuDays1, R.string.InuDays3, R.string.InuDays7, R.string.InuDays30), intArrayOf(1, 3, 7, 30), visible = { InuConfig.AUTO_DELETE_MINE.value })
            link(R.string.InuAutoDeleteChats, R.drawable.msg_delete, value = { count(InuConfig.AUTO_DELETE_CHATS) }, visible = { InuConfig.AUTO_DELETE_MINE.value }, slug = "auto-delete-chats-open") {
                ConfigChatsActivity(InuConfig.AUTO_DELETE_CHATS, R.string.InuAutoDeleteChats, R.string.InuAutoDeleteMineInfo, R.string.InuToolsNoChats, R.string.InuToolsAddChat)
            }
            custom(
                "auto-delete-run", R.string.InuAutoDeleteRun, visible = { InuConfig.AUTO_DELETE_MINE.value },
                build = { _, id -> UItem.asButton(id, LocaleController.getString(R.string.InuAutoDeleteRun)) },
                click = { _, _ -> AutoDeleteHelper.maybeRun(force = true) },
            )
        }
        section(R.string.InuToolsProductivity) {
            toggle(InuConfig.AWAY_REPLY, R.string.InuAwayReply, R.string.InuAwayReplyInfo, onChange = { page, _ -> page.refresh() })
            textRow("away-text", R.string.InuAwayText, R.string.InuAwayTextHint, InuConfig.AWAY_TEXT, visible = { InuConfig.AWAY_REPLY.value })
            toggle(InuConfig.AWAY_SKIP_CONTACTS, R.string.InuAwaySkipContacts, visible = { InuConfig.AWAY_REPLY.value })
            choice(InuConfig.AWAY_COOLDOWN_HOURS, R.string.InuAwayCooldown, listOf(R.string.InuHours1, R.string.InuHours6, R.string.InuHours12, R.string.InuHours24), intArrayOf(1, 6, 12, 24), visible = { InuConfig.AWAY_REPLY.value })
            toggle(InuConfig.USER_NOTES, R.string.InuUserNotes, R.string.InuUserNotesInfo)
            toggle(InuConfig.ONLINE_WATCH, R.string.InuOnlineWatch, R.string.InuOnlineWatchInfo, onChange = { page, _ -> page.refresh() })
            link(R.string.InuOnlineWatchUsers, R.drawable.msg_contacts, value = { count(InuConfig.ONLINE_WATCH_USERS) }, visible = { InuConfig.ONLINE_WATCH.value }, slug = "online-watch-open") {
                ConfigChatsActivity(InuConfig.ONLINE_WATCH_USERS, R.string.InuOnlineWatchUsers, R.string.InuOnlineWatchInfo, R.string.InuToolsNoChats, R.string.InuToolsAddPerson, filter = { it > 0 })
            }
            toggle(InuConfig.CONTACT_CHANGES, R.string.InuContactChanges, R.string.InuContactChangesInfo, onChange = { page, _ -> page.refresh() })
            link(R.string.InuContactChangesLog, R.drawable.msg_log, visible = { InuConfig.CONTACT_CHANGES.value }, slug = "contact-changes-open") { ContactChangesActivity() }
            toggle(InuConfig.CHAT_STATS, R.string.InuChatStats, R.string.InuChatStatsToggleInfo)
            toggle(InuConfig.FILE_DRESS, R.string.InuFileDress, R.string.InuFileDressInfo)
            toggle(InuConfig.MESSAGE_IMAGE_EXPORT, R.string.InuMessageImageExport, R.string.InuMessageImageExportInfo)
            toggle(InuConfig.FOCUS_MODE, R.string.InuFocusMode, R.string.InuFocusModeInfo, onChange = { page, on -> if (!on) FocusModeHelper.stop(); page.refresh() })
            link(R.string.InuFocusChats, R.drawable.msg_pin, value = { count(InuConfig.FOCUS_CHATS) }, visible = { InuConfig.FOCUS_MODE.value }, slug = "focus-chats-open") {
                ConfigChatsActivity(InuConfig.FOCUS_CHATS, R.string.InuFocusChats, R.string.InuFocusModeInfo, R.string.InuToolsNoChats, R.string.InuToolsAddChat)
            }
            choice(InuConfig.FOCUS_HOURS, R.string.InuFocusDuration, listOf(R.string.InuHours1, R.string.InuHours2, R.string.InuHours4, R.string.InuHours8), intArrayOf(1, 2, 4, 8), visible = { InuConfig.FOCUS_MODE.value })
            custom(
                "focus-toggle", R.string.InuFocusStart, visible = { InuConfig.FOCUS_MODE.value },
                build = { _, id ->
                    if (FocusModeHelper.isActive()) UItem.asButton(id, LocaleController.getString(R.string.InuFocusStop), LocaleController.formatString(R.string.InuFocusRemaining, FocusModeHelper.remainingMinutes()))
                    else UItem.asButton(id, LocaleController.getString(R.string.InuFocusStart))
                },
                click = { page, _ -> if (FocusModeHelper.isActive()) FocusModeHelper.stop() else FocusModeHelper.start(); page.refresh() },
            )
            toggle(InuConfig.USAGE_LIMIT, R.string.InuUsageLimit, R.string.InuUsageLimitInfo, onChange = { page, _ -> page.refresh() })
            choice(InuConfig.USAGE_LIMIT_MINUTES, R.string.InuUsageLimitAmount, listOf(R.string.InuMinutes30, R.string.InuHours1, R.string.InuHours2, R.string.InuHours3), intArrayOf(30, 60, 120, 180), visible = { InuConfig.USAGE_LIMIT.value })
            custom(
                "usage-today", R.string.InuUsageTodayTitle,
                build = { _, id -> UItem.asButton(id, LocaleController.getString(R.string.InuUsageTodayTitle), UsageTimerHelper.todayLabel()) },
            )
        }
        section(R.string.InuToolsIslamic) {
            link(R.string.InuAdhkarMorning, R.drawable.msg_message, slug = "adhkar-morning-open") { AdhkarActivity(false) }
            link(R.string.InuAdhkarEvening, R.drawable.menu_night_mode_24, slug = "adhkar-evening-open") { AdhkarActivity(true) }
            link(R.string.InuTasbih, R.drawable.msg_reactions2, slug = "tasbih-open") { TasbihActivity() }
            link(R.string.InuOccasions, R.drawable.msg_calendar2, slug = "occasions-open") { OccasionsActivity() }
            toggle(InuConfig.PRAYER_ARABIC_NUMERALS, R.string.InuPrayerArabicNumerals, R.string.InuPrayerArabicNumeralsInfo)
            toggle(InuConfig.ADHKAR_REMINDER, R.string.InuAdhkarReminder, R.string.InuAdhkarReminderInfo)
            toggle(InuConfig.DAILY_VERSE, R.string.InuDailyVerse, R.string.InuDailyVerseInfo)
            toggle(InuConfig.OCCASIONS_NOTIFY, R.string.InuOccasionsNotify, R.string.InuOccasionsNotifyInfo)
        }
        section(R.string.InuToolsAdmin) {
            toggle(InuConfig.POST_TO_CHANNELS, R.string.InuPostToChannels, R.string.InuPostToChannelsInfo, onChange = { page, _ -> page.refresh() })
            link(R.string.InuPostChannelsList, R.drawable.msg_channel, value = { count(InuConfig.POST_CHANNELS) }, visible = { InuConfig.POST_TO_CHANNELS.value }, slug = "post-channels-open") {
                ConfigChatsActivity(InuConfig.POST_CHANNELS, R.string.InuPostChannelsList, R.string.InuPostToChannelsInfo, R.string.InuToolsNoChats, R.string.InuToolsAddChannel, filter = ::isChannel, allChats = false)
            }
            toggle(InuConfig.WELCOME_MEMBERS, R.string.InuWelcome, R.string.InuWelcomeInfo, onChange = { page, _ -> page.refresh() })
            textRow("welcome-text", R.string.InuWelcomeText, R.string.InuWelcomeTextHint, InuConfig.WELCOME_TEXT, visible = { InuConfig.WELCOME_MEMBERS.value })
            link(R.string.InuWelcomeChats, R.drawable.msg_groups, value = { count(InuConfig.WELCOME_CHATS) }, visible = { InuConfig.WELCOME_MEMBERS.value }, slug = "welcome-chats-open") {
                ConfigChatsActivity(InuConfig.WELCOME_CHATS, R.string.InuWelcomeChats, R.string.InuWelcomeInfo, R.string.InuToolsNoChats, R.string.InuToolsAddGroup, filter = ::isGroup)
            }
            toggle(InuConfig.SAVE_CHAT_MEDIA, R.string.InuSaveChatMedia, R.string.InuSaveChatMediaInfo)
        }
        section(R.string.InuToolsInterface) {
            toggle(InuConfig.ONE_HAND_MODE, R.string.InuOneHand, R.string.InuOneHandInfo, onChange = { page, _ -> page.parentActivity?.let { ToolsLifecycle.applyOneHand(it) }; page.refresh() })
            slider(InuConfig.ONE_HAND_PERCENT, R.string.InuOneHandHeight, 15f, 45f, 5f, format = { "${it.toInt()}%" }, visible = { InuConfig.ONE_HAND_MODE.value }, onReleased = { page -> page.parentActivity?.let { ToolsLifecycle.applyOneHand(it) } })
            toggle(InuConfig.SENDER_COLORS, R.string.InuSenderColors, R.string.InuSenderColorsInfo)
        }
    }
}
