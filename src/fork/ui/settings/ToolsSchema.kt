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

    fun lockLayers(): Int = listOf(
        org.telegram.messenger.SharedConfig.passcodeHash.isNotEmpty(),
        desu.inugram.ui.disguise.CalculatorGate.isEnabled(),
        InuConfig.FAKE_CRASH_LOCK.value,
        InuConfig.CHAT_LOCK.value,
        InuConfig.LOCK_ON_LEAVE.value,
        desu.inugram.helpers.security.ParanoiaHelper.isParanoia(),
    ).count { it }

    private fun askCalculatorCode(page: SchemaPageActivity) {
        val dialog = showInputDialog(
            page, LocaleController.getString(R.string.InuCalculatorCode), LocaleController.getString(R.string.InuCalculatorCodeHint),
            inputType = android.text.InputType.TYPE_CLASS_NUMBER,
        ) { text ->
            val code = text.trim()
            if (code.length < 3 || !code.all { it.isDigit() }) return@showInputDialog false
            if (desu.inugram.helpers.security.CodeClash.reject(page, code, desu.inugram.helpers.security.CodeClash.Kind.CALCULATOR)) return@showInputDialog false
            desu.inugram.ui.disguise.CalculatorGate.setCode(code)
            page.refresh()
            true
        }
        dialog?.setOnDismissListener {
            if (!desu.inugram.ui.disguise.CalculatorGate.hasCode()) {
                InuConfig.CALCULATOR_DISGUISE.value = false
                desu.inugram.ui.disguise.CalculatorLock.restoreLauncher()
            }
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

    val LOCKS = schema("tools-locks", R.string.InuToolsLocks, R.drawable.msg_secret) {
        // entiny: stacking many lock layers makes every open slow and confusing, a note appears once more than two are on
        section(R.string.InuLockLayers, visible = { lockLayers() > 2 }) {
            custom(
                "lock-layers-warning", R.string.InuLockLayers, visible = { lockLayers() > 2 },
                build = { _, id -> UItem.asShadow(LocaleController.formatString(R.string.InuLockLayersWarn, lockLayers())).also { it.id = id } },
                click = { _, _ -> },
            )
        }
        section(R.string.InuCalculatorDisguise, R.string.InuCalculatorFooter) {
            toggle(InuConfig.CALCULATOR_DISGUISE, R.string.InuCalculatorDisguise, R.string.InuCalculatorDisguiseInfo, onChange = { page, on ->
                if (!on) desu.inugram.ui.disguise.CalculatorLock.restoreLauncher()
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
            toggle(InuConfig.CALC_BIOMETRIC, R.string.InuCalculatorBiometric, R.string.InuCalculatorBiometricInfo, visible = { InuConfig.CALCULATOR_DISGUISE.value && desu.inugram.helpers.security.BiometricHelper.isSupported() })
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
            custom(
                "hidden-vault-open", R.string.InuSecretHideVault,
                build = { _, id -> UItem.asButton(id, R.drawable.msg_archive_hide, LocaleController.getString(R.string.InuSecretHideVault)) },
                click = { page, _ -> desu.inugram.helpers.dialogs.SecretHideHelper.openFromSettings(page) },
            )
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
            toggle(InuConfig.CALL_RECORDING_GROUPS, R.string.InuCallRecordingGroups, R.string.InuCallRecordingGroupsInfo, visible = { InuConfig.CALL_RECORDING.value })
            toggle(InuConfig.CALL_RECORDING_ONLY_CHOSEN, R.string.InuCallRecordingOnlyChosen, R.string.InuCallRecordingOnlyChosenInfo, visible = { InuConfig.CALL_RECORDING.value }, onChange = { page, _ -> page.refresh() })
            link(R.string.InuCallRecordingUsers, R.drawable.msg_contacts, value = { count(InuConfig.CALL_RECORDING_USERS) }, visible = { InuConfig.CALL_RECORDING.value && InuConfig.CALL_RECORDING_ONLY_CHOSEN.value }, slug = "call-recording-users-open") {
                ConfigChatsActivity(InuConfig.CALL_RECORDING_USERS, R.string.InuCallRecordingUsers, R.string.InuCallRecordingOnlyChosenInfo, R.string.InuToolsNoChats, R.string.InuToolsAddChat)
            }
            choice(InuConfig.CALL_RECORDING_KEEP_DAYS, R.string.InuCallRecordingKeep, listOf(R.string.InuKeepForever, R.string.InuKeep7, R.string.InuKeep30), intArrayOf(0, 7, 30), visible = { InuConfig.CALL_RECORDING.value })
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
    }

    val PRIVACY_PLUS = schema("tools-privacy-plus", R.string.InuPrivacyPlus, R.drawable.msg_permissions) {
        section(R.string.InuPrivacyPlus, R.string.InuPrivacyPlusFooter) {
            toggle(InuConfig.SECURE_WHOLE_APP, R.string.InuSecureWholeApp, R.string.InuSecureWholeAppInfo)
            toggle(InuConfig.SECURE_CHATS_ENABLED, R.string.InuSecureChats, R.string.InuSecureChatsInfo, visible = { !InuConfig.SECURE_WHOLE_APP.value }, onChange = { page, _ -> page.refresh() })
            link(R.string.InuSecureChatsList, R.drawable.msg_secret, value = { count(InuConfig.SECURE_CHATS) }, visible = { !InuConfig.SECURE_WHOLE_APP.value && InuConfig.SECURE_CHATS_ENABLED.value }, slug = "secure-chats-open") {
                ConfigChatsActivity(InuConfig.SECURE_CHATS, R.string.InuSecureChatsList, R.string.InuSecureChatsInfo, R.string.InuToolsNoChats, R.string.InuToolsAddChat)
            }
            toggle(InuConfig.PRIVACY_BLUR, R.string.InuPrivacyBlur, R.string.InuPrivacyBlurInfo, onChange = { page, _ -> page.refresh() })
            choice(InuConfig.PRIVACY_BLUR_SECONDS, R.string.InuPrivacyBlurAfter, listOf(R.string.InuSeconds1, R.string.InuSeconds3, R.string.InuSeconds5, R.string.InuSeconds10), intArrayOf(1, 3, 5, 10), visible = { InuConfig.PRIVACY_BLUR.value })
            link(R.string.InuPrivacyBlurChats, R.drawable.msg_photos, value = { if (InuConfig.PRIVACY_BLUR_CHATS.value.isEmpty()) LocaleController.getString(R.string.InuAllChats) else count(InuConfig.PRIVACY_BLUR_CHATS) }, visible = { InuConfig.PRIVACY_BLUR.value }, slug = "privacy-blur-chats-open") {
                ConfigChatsActivity(InuConfig.PRIVACY_BLUR_CHATS, R.string.InuPrivacyBlurChats, R.string.InuPrivacyBlurChatsInfo, R.string.InuAllChats, R.string.InuToolsAddChat)
            }
            toggle(InuConfig.LOCK_ON_LEAVE, R.string.InuLockOnLeave, R.string.InuLockOnLeaveInfo)
            toggle(InuConfig.FAKE_CRASH_LOCK, R.string.InuFakeCrashLock, R.string.InuFakeCrashLockInfo)
            toggle(InuConfig.LOCK_ON_SCREEN_OFF, R.string.InuLockScreenOff, R.string.InuLockNeedsPasscode)
            toggle(InuConfig.LOCK_FACE_DOWN, R.string.InuLockFaceDown, R.string.InuLockNeedsPasscode)
            toggle(InuConfig.CLIPBOARD_AUTO_CLEAR, R.string.InuClipboardClear, R.string.InuClipboardClearInfo, onChange = { page, _ -> page.refresh() })
            choice(InuConfig.CLIPBOARD_CLEAR_SECONDS, R.string.InuClipboardClearAfter, listOf(R.string.InuSeconds15, R.string.InuSeconds30, R.string.InuSeconds60, R.string.InuSeconds120), intArrayOf(15, 30, 60, 120), visible = { InuConfig.CLIPBOARD_AUTO_CLEAR.value })
            toggle(InuConfig.INCOGNITO_KEYBOARD, R.string.InuIncognitoKeyboard, R.string.InuIncognitoKeyboardInfo)
            toggle(InuConfig.STRIP_FILE_METADATA, R.string.InuStripMetadata, R.string.InuStripMetadataInfo)
            toggle(InuConfig.CACHE_WIPE_ON_EXIT, R.string.InuCacheWipe, R.string.InuCacheWipeInfo, onChange = { page, _ -> page.refresh() })
            link(R.string.InuCacheWipeChats, R.drawable.msg_clear, value = { count(InuConfig.CACHE_WIPE_CHATS) }, visible = { InuConfig.CACHE_WIPE_ON_EXIT.value }, slug = "cache-wipe-chats-open") {
                ConfigChatsActivity(InuConfig.CACHE_WIPE_CHATS, R.string.InuCacheWipeChats, R.string.InuCacheWipeInfo, R.string.InuToolsNoChats, R.string.InuToolsAddChat)
            }
            toggle(InuConfig.HIDE_PHONE_NUMBERS, R.string.InuHidePhones, R.string.InuHidePhonesInfo)
            toggle(InuConfig.GENERIC_NOTIFICATIONS, R.string.InuGenericNotifs, R.string.InuGenericNotifsInfo, onChange = { page, _ -> page.refresh() })
            link(R.string.InuGenericNotifChats, R.drawable.msg_notifications, value = { count(InuConfig.GENERIC_NOTIFICATION_CHATS) }, visible = { !InuConfig.GENERIC_NOTIFICATIONS.value }, slug = "generic-notif-chats-open") {
                ConfigChatsActivity(InuConfig.GENERIC_NOTIFICATION_CHATS, R.string.InuGenericNotifChats, R.string.InuGenericNotifChatsInfo, R.string.InuToolsNoChats, R.string.InuToolsAddChat)
            }
            toggle(InuConfig.WRONG_PASSCODE_LIMIT, R.string.InuWrongPasscode, R.string.InuWrongPasscodeInfo, onChange = { page, _ -> page.refresh() })
            choice(InuConfig.WRONG_PASSCODE_COUNT, R.string.InuWrongPasscodeCount, listOf(R.string.InuTries3, R.string.InuTries5, R.string.InuTries10), intArrayOf(3, 5, 10), visible = { InuConfig.WRONG_PASSCODE_LIMIT.value })
            choice(InuConfig.WRONG_PASSCODE_ACTION, R.string.InuWrongPasscodeAction, listOf(R.string.InuWrongPasscodeDuress, R.string.InuWrongPasscodeLogout), intArrayOf(0, 1), visible = { InuConfig.WRONG_PASSCODE_LIMIT.value })
            toggle(InuConfig.NEW_LOGIN_ALERT, R.string.InuNewLoginAlert, R.string.InuNewLoginAlertInfo)
        }
    }

    val PRODUCTIVITY = schema("tools-productivity", R.string.InuToolsProductivity, R.drawable.msg_customize) {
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
            toggle(InuConfig.MESSAGE_IMAGE_EXPORT, R.string.InuMessageImageExport, R.string.InuMessageImageExportInfo, onChange = { page, _ -> page.refresh() })
            choice(InuConfig.MESSAGE_IMAGE_SCALE, R.string.InuMessageImageScale, listOf(R.string.InuScale1, R.string.InuScale2, R.string.InuScale3, R.string.InuScale4), intArrayOf(1, 2, 3, 4), visible = { InuConfig.MESSAGE_IMAGE_EXPORT.value })
            toggle(InuConfig.SEND_AS_VOICE, R.string.InuSendAsVoiceSetting, R.string.InuSendAsVoiceSettingInfo)
            toggle(InuConfig.VOICE_VIDEO, R.string.InuVoiceVideo, R.string.InuVoiceVideoInfo, onChange = { page, _ -> page.refresh() })
            toggle(InuConfig.VOICE_VIDEO_SUBTITLES, R.string.InuVoiceVideoSubtitles, R.string.InuVoiceVideoSubtitlesInfo, visible = { InuConfig.VOICE_VIDEO.value })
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
    }

    val ISLAMIC = schema("tools-islamic", R.string.InuToolsIslamic, R.drawable.msg_calendar2) {
        section(R.string.InuToolsIslamic) {
            link(R.string.InuPrayerTimes, R.drawable.msg_autodelete, value = { desu.inugram.helpers.prayer.PrayerHelper.locationLabel().takeIf { InuConfig.PRAYER_TIMES.value } }, slug = "prayer-times-open") { PrayerSettingsActivity() }
            toggle(InuConfig.HIJRI_DATE, R.string.InuHijriDate, R.string.InuHijriDateInfo, onChange = { page, _ -> page.refresh() })
            choice(InuConfig.HIJRI_ADJUST, R.string.InuHijriAdjust, listOf(R.string.InuHijriAdjustMinus, R.string.InuHijriAdjustZero, R.string.InuHijriAdjustPlus), intArrayOf(-1, 0, 1), visible = { InuConfig.HIJRI_DATE.value })
            link(R.string.InuQuran, R.drawable.msg_voicechat, slug = "quran-open") { desu.inugram.ui.tools.QuranActivity() }
            custom(
                "qibla-open", R.string.InuQibla,
                build = { _, id -> UItem.asButton(id, R.drawable.msg_location, LocaleController.getString(R.string.InuQibla)) },
                click = { page, _ -> page.presentFragment(desu.inugram.ui.tools.QiblaActivity()) },
            )
            link(R.string.InuHijriCalendar, R.drawable.msg_calendar2, slug = "hijri-calendar-open") { desu.inugram.ui.tools.HijriCalendarActivity() }
            link(R.string.InuDuas, R.drawable.msg_message, slug = "duas-open") { desu.inugram.ui.tools.DuasActivity() }
            link(R.string.InuKhatma, R.drawable.msg_groups, slug = "khatma-open") { desu.inugram.ui.tools.KhatmaActivity() }
            link(R.string.InuQada, R.drawable.msg_list, slug = "qada-open") { desu.inugram.ui.tools.QadaActivity() }
            link(R.string.InuZakat, R.drawable.msg_payment_card, slug = "zakat-open") { desu.inugram.ui.tools.ZakatActivity() }
            link(R.string.InuGreetingCards, R.drawable.msg_gallery, slug = "greeting-cards-open") { desu.inugram.ui.tools.GreetingCardsActivity() }
            link(R.string.InuAdhkarMorning, R.drawable.msg_message, slug = "adhkar-morning-open") { AdhkarActivity(false) }
            link(R.string.InuAdhkarEvening, R.drawable.menu_night_mode_24, slug = "adhkar-evening-open") { AdhkarActivity(true) }
            link(R.string.InuTasbih, R.drawable.msg_reactions2, slug = "tasbih-open") { TasbihActivity() }
            link(R.string.InuOccasions, R.drawable.msg_calendar2, slug = "occasions-open") { OccasionsActivity() }
            toggle(InuConfig.PRAYER_ARABIC_NUMERALS, R.string.InuPrayerArabicNumerals, R.string.InuPrayerArabicNumeralsInfo)
            toggle(InuConfig.ADHKAR_REMINDER, R.string.InuAdhkarReminder, R.string.InuAdhkarReminderInfo)
            toggle(InuConfig.DAILY_VERSE, R.string.InuDailyVerse, R.string.InuDailyVerseInfo)
            toggle(InuConfig.OCCASIONS_NOTIFY, R.string.InuOccasionsNotify, R.string.InuOccasionsNotifyInfo)
            toggle(InuConfig.DUAS_REMIND, R.string.InuDuasRemind, R.string.InuDuasRemindInfo)
        }
        section(R.string.InuMosqueSilent, R.string.InuMosqueSilentFooter) {
            toggle(InuConfig.MOSQUE_SILENT, R.string.InuMosqueSilentEnable, R.string.InuMosqueSilentEnableInfo, onChange = { page, _ -> desu.inugram.helpers.prayer.MosqueSilent.sync(); page.refresh() })
            custom(
                "mosque-point", R.string.InuMosquePoint,
                visible = { InuConfig.MOSQUE_SILENT.value },
                build = { _, id -> UItem.asButton(id, R.drawable.msg_location, LocaleController.getString(R.string.InuMosquePoint), desu.inugram.helpers.prayer.MosqueSilent.point()?.let { String.format(java.util.Locale.US, "%.4f, %.4f", it.first, it.second) } ?: LocaleController.getString(R.string.InuToolsNotSet)) },
                click = { page, _ ->
                    val start = desu.inugram.helpers.prayer.MosqueSilent.point() ?: desu.inugram.helpers.prayer.PrayerHelper.point()
                    page.presentFragment(desu.inugram.ui.tools.MapPointPickerActivity(start?.first, start?.second) { lat, lon ->
                        desu.inugram.helpers.prayer.MosqueSilent.setPoint(lat, lon)
                        page.refresh()
                    })
                },
            )
            custom(
                "mosque-dnd", R.string.InuMosqueDnd,
                visible = { InuConfig.MOSQUE_SILENT.value },
                build = { _, id -> UItem.asButton(id, R.drawable.msg_mute, LocaleController.getString(R.string.InuMosqueDnd)) },
                click = { page, _ -> runCatching { page.parentActivity?.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) } },
            )
        }
        section(R.string.InuPrayerQuiet, visible = { InuConfig.PRAYER_TIMES.value }) {
            toggle(InuConfig.PRAYER_QUIET, R.string.InuPrayerQuiet, R.string.InuPrayerQuietInfo, onChange = { page, _ -> page.refresh() })
            toggle(InuConfig.PRAYER_QUIET_GHOST, R.string.InuPrayerQuietGhost, visible = { InuConfig.PRAYER_QUIET.value })
            toggle(InuConfig.PRAYER_QUIET_MUTE, R.string.InuPrayerQuietMute, visible = { InuConfig.PRAYER_QUIET.value })
            slider(InuConfig.PRAYER_QUIET_MINUTES, R.string.InuPrayerQuietMinutes, 5f, 120f, 5f, format = { it.toInt().toString() }, visible = { InuConfig.PRAYER_QUIET.value })
        }
    }

    val ADMIN = schema("tools-admin", R.string.InuToolsAdmin, R.drawable.msg_admins) {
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
    }

    val INTERFACE = schema("tools-interface", R.string.InuToolsInterface, R.drawable.msg_theme) {
        section(R.string.InuToolsInterface) {
            toggle(InuConfig.ONE_HAND_MODE, R.string.InuOneHand, R.string.InuOneHandInfo, onChange = { page, _ -> page.parentActivity?.let { ToolsLifecycle.applyOneHand(it) }; page.refresh() })
            slider(InuConfig.ONE_HAND_PERCENT, R.string.InuOneHandHeight, 15f, 45f, 5f, format = { "${it.toInt()}%" }, visible = { InuConfig.ONE_HAND_MODE.value }, onReleased = { page -> page.parentActivity?.let { ToolsLifecycle.applyOneHand(it) } })
            toggle(InuConfig.SENDER_COLORS, R.string.InuSenderColors, R.string.InuSenderColorsInfo)
        }
    }

    // entiny: notification colours, mention highlight, avatar rings, the in-app banner and a test button
    val NOTIFY = schema("tools-notify-style", R.string.InuNotifyStyle, R.drawable.msg_notifications) {
        section(R.string.InuNotifySystem, R.string.InuNotifySystemFooter) {
            toggle(InuConfig.NOTIFY_STYLE, R.string.InuNotifyStyleEnable, R.string.InuNotifyStyleEnableInfo, onChange = { page, _ -> page.refresh() })
            toggle(InuConfig.NOTIFY_THEME_COLORS, R.string.InuNotifyThemeColors, R.string.InuNotifyThemeColorsInfo, visible = { InuConfig.NOTIFY_STYLE.value }, onChange = { page, _ -> page.refresh() })
            choice(InuConfig.NOTIFY_COLOR_PRIVATE, R.string.InuNotifyColorPrivate, listOf(R.string.InuColorBlue, R.string.InuColorGreen, R.string.InuColorYellow, R.string.InuColorRed, R.string.InuColorPurple, R.string.InuColorPink, R.string.InuColorTeal, R.string.InuColorGray), intArrayOf(0, 1, 2, 3, 4, 5, 6, 7), visible = { InuConfig.NOTIFY_STYLE.value && !InuConfig.NOTIFY_THEME_COLORS.value })
            choice(InuConfig.NOTIFY_COLOR_GROUP, R.string.InuNotifyColorGroup, listOf(R.string.InuColorBlue, R.string.InuColorGreen, R.string.InuColorYellow, R.string.InuColorRed, R.string.InuColorPurple, R.string.InuColorPink, R.string.InuColorTeal, R.string.InuColorGray), intArrayOf(0, 1, 2, 3, 4, 5, 6, 7), visible = { InuConfig.NOTIFY_STYLE.value && !InuConfig.NOTIFY_THEME_COLORS.value })
            choice(InuConfig.NOTIFY_COLOR_CHANNEL, R.string.InuNotifyColorChannel, listOf(R.string.InuColorBlue, R.string.InuColorGreen, R.string.InuColorYellow, R.string.InuColorRed, R.string.InuColorPurple, R.string.InuColorPink, R.string.InuColorTeal, R.string.InuColorGray), intArrayOf(0, 1, 2, 3, 4, 5, 6, 7), visible = { InuConfig.NOTIFY_STYLE.value && !InuConfig.NOTIFY_THEME_COLORS.value })
            link(R.string.InuNotifyChatColors, R.drawable.msg_groups, value = { InuConfig.NOTIFY_CHAT_COLORS.value.size.takeIf { it > 0 }?.toString() }, visible = { InuConfig.NOTIFY_STYLE.value }, slug = "notify-chat-colors-open") { desu.inugram.ui.tools.NotifyChatColorsActivity() }
            toggle(InuConfig.NOTIFY_HIGHLIGHT, R.string.InuNotifyHighlight, R.string.InuNotifyHighlightInfo, visible = { InuConfig.NOTIFY_STYLE.value && !InuConfig.GENERIC_NOTIFICATIONS.value })
            // entiny: generic notifications hide the text, so there is nothing to highlight; the row explains why instead of silently doing nothing
            custom(
                "notify-highlight-generic", R.string.InuNotifyHighlight, visible = { InuConfig.NOTIFY_STYLE.value && InuConfig.GENERIC_NOTIFICATIONS.value },
                build = { _, id -> UItem.asButton(id, LocaleController.getString(R.string.InuNotifyHighlight), LocaleController.getString(R.string.InuNotifyHighlightGeneric)) },
                click = { _, _ -> },
            )
            toggle(InuConfig.NOTIFY_AVATAR_RING, R.string.InuNotifyAvatarRing, R.string.InuNotifyAvatarRingInfo, visible = { InuConfig.NOTIFY_STYLE.value })
        }
        section(R.string.InuNotifyBanner, R.string.InuNotifyBannerFooter) {
            toggle(InuConfig.NOTIFY_IN_APP_BANNER, R.string.InuNotifyBannerEnable, R.string.InuNotifyBannerEnableInfo, onChange = { page, _ -> page.refresh() })
            choice(InuConfig.NOTIFY_BANNER_STYLE, R.string.InuNotifyBannerStyle, listOf(R.string.InuBannerDark, R.string.InuBannerLight, R.string.InuBannerColor), intArrayOf(0, 1, 2), visible = { InuConfig.NOTIFY_IN_APP_BANNER.value })
            choice(InuConfig.NOTIFY_BANNER_SIZE, R.string.InuNotifyBannerSize, listOf(R.string.InuSizeSmall, R.string.InuSizeNormal, R.string.InuSizeLarge), intArrayOf(0, 1, 2), visible = { InuConfig.NOTIFY_IN_APP_BANNER.value })
            custom(
                "notify-test", R.string.InuNotifyTest,
                build = { _, id -> UItem.asButton(id, R.drawable.msg_notifications, LocaleController.getString(R.string.InuNotifyTest)) },
                click = { page, _ ->
                    val title = LocaleController.getString(R.string.InuNotifyTestTitle)
                    val text = LocaleController.getString(R.string.InuNotifyTestText)
                    desu.inugram.helpers.tools.ToolsNotifier.post(desu.inugram.helpers.tools.ToolsNotifier.CHANNEL_TOOLS, R.string.InuToolsChannel, "notify_test", title,
                        desu.inugram.helpers.notify.NotifyStyleHelper.format(page.currentAccount, 0L, text) ?: text)
                    val activity = org.telegram.ui.LaunchActivity.instance
                    if (activity != null) desu.inugram.helpers.notify.InAppBanner.show(activity, UserConfig.getInstance(page.currentAccount).currentUser, title, text) {}
                },
            )
        }
    }

    // entiny: the tools are split by kind into their own pages, this page only lists them
    val TOOLS = schema("extra-tools", R.string.InuExtraTools, R.drawable.msg_customize) {
        section(R.string.InuExtraTools) {
            link(R.string.InuNotifyStyle, R.drawable.msg_notifications, slug = "notify-style-open") { SchemaPageActivity(NOTIFY) }
            link(R.string.InuFavoriteSettings, R.drawable.msg_fave, value = { InuConfig.SETTINGS_FAVORITES.value.size.takeIf { it > 0 }?.toString() }, slug = "favorite-settings-open") { desu.inugram.ui.tools.FavoriteSettingsActivity() }
            link(R.string.InuToolsLocks, R.drawable.msg_secret, slug = "tools-locks-open") { SchemaPageActivity(LOCKS) }
            link(R.string.InuPrivacyPlus, R.drawable.msg_permissions, slug = "tools-privacy-plus-open") { SchemaPageActivity(PRIVACY_PLUS) }
            link(R.string.InuToolsProductivity, R.drawable.msg_customize, slug = "tools-productivity-open") { SchemaPageActivity(PRODUCTIVITY) }
            link(R.string.InuToolsIslamic, R.drawable.msg_calendar2, slug = "tools-islamic-open") { SchemaPageActivity(ISLAMIC) }
            link(R.string.InuToolsAdmin, R.drawable.msg_admins, slug = "tools-admin-open") { SchemaPageActivity(ADMIN) }
            link(R.string.InuToolsInterface, R.drawable.msg_theme, slug = "tools-interface-open") { SchemaPageActivity(INTERFACE) }
            custom(
                "hidden-vault-hub", R.string.InuSecretHideVault,
                build = { _, id -> UItem.asButton(id, R.drawable.msg_archive_hide, LocaleController.getString(R.string.InuSecretHideVault)) },
                click = { page, _ -> desu.inugram.helpers.dialogs.SecretHideHelper.openFromSettings(page) },
            )
        }
    }
}
