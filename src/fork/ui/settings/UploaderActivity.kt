package desu.inugram.ui.settings

import android.content.Intent
import android.net.Uri
import android.view.View
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.uploader.GitHubApi
import desu.inugram.helpers.uploader.SecretSealer
import desu.inugram.helpers.uploader.UploaderHelper
import desu.inugram.helpers.uploader.UploaderPrompt
import desu.inugram.helpers.uploader.UploaderStore
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import java.text.DateFormat
import java.util.Date

// entiny: the uploader page: a five step setup done from the app (github login, repo, bot, secrets, test), the full guide, and the request log
class UploaderActivity : SettingsPageActivity(), NotificationCenter.NotificationCenterDelegate {
    private var working: Int = 0
    private val poller = object : Runnable {
        override fun run() {
            if (UploaderStore.ready()) UploaderHelper.background { UploaderHelper.refreshRuns() }
            AndroidUtilities.runOnUIThread(this, 10_000)
        }
    }

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuUploader)

    override fun onFragmentCreate(): Boolean {
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.proxySettingsChanged)
        return super.onFragmentCreate()
    }

    override fun onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.proxySettingsChanged)
        AndroidUtilities.cancelRunOnUIThread(poller)
        super.onFragmentDestroy()
    }

    override fun onResume() {
        super.onResume()
        AndroidUtilities.cancelRunOnUIThread(poller)
        AndroidUtilities.runOnUIThread(poller)
    }

    override fun onPause() {
        super.onPause()
        AndroidUtilities.cancelRunOnUIThread(poller)
    }

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        listView?.adapter?.update(true)
    }

    private fun s(res: Int) = LocaleController.getString(res)
    private fun mark(done: Boolean) = if (done) "✓" else "—"

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val hasToken = UploaderStore.token() != null
        val hasBot = UploaderStore.botToken() != null
        items.add(UItem.asShadow(s(R.string.InuUploaderIntro)))
        items.add(UItem.asButton(B_GUIDE, R.drawable.msg_help, s(R.string.InuUploaderGuide)))
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(s(R.string.InuUploaderSetup)))
        items.add(UItem.asButton(B_STEP1, R.drawable.msg_link, s(R.string.InuUploaderStep1), if (working == B_STEP1) "…" else UploaderStore.login?.let { "@$it ✓" } ?: mark(false)))
        items.add(UItem.asButton(B_STEP2, R.drawable.msg_folders, s(R.string.InuUploaderStep2), if (working == B_STEP2) "…" else mark(UploaderStore.repoReady)))
        items.add(UItem.asButton(B_STEP3, R.drawable.msg_bot, s(R.string.InuUploaderStep3), if (working == B_STEP3) "…" else UploaderStore.botUsername?.let { "@$it ✓" } ?: mark(hasBot)))
        items.add(UItem.asButton(B_STEP3_MANUAL, R.drawable.msg_edit, s(R.string.InuUploaderStep3Manual)))
        items.add(UItem.asButton(B_STEP4, R.drawable.msg_secret, s(R.string.InuUploaderStep4), if (working == B_STEP4) "…" else mark(UploaderStore.secretsReady)))
        items.add(UItem.asButton(B_STEP5, R.drawable.msg_retry, s(R.string.InuUploaderStep5), if (working == B_STEP5) "…" else mark(UploaderStore.tested)))
        items.add(UItem.asShadow(when {
            !SecretSealer.available() -> s(R.string.InuUploaderNoSealer)
            UploaderStore.ready() -> s(R.string.InuUploaderReady)
            !hasToken -> s(R.string.InuUploaderStep1Info)
            !UploaderStore.repoReady -> s(R.string.InuUploaderStep2Info)
            !hasBot -> s(R.string.InuUploaderStep3Info)
            !UploaderStore.secretsReady -> s(R.string.InuUploaderStep4Info)
            else -> s(R.string.InuUploaderStep5Info)
        }))

        if (UploaderStore.ready()) {
            items.add(UItem.asButton(B_UPLOAD, R.drawable.msg_download, s(R.string.InuUploaderUploadToBot)))
            items.add(UItem.asButton(B_OPEN_REPO, R.drawable.msg_openin, s(R.string.InuUploaderOpenRepo)))
            items.add(UItem.asButton(B_CLEAN, R.drawable.msg_clear, s(R.string.InuUploaderClean), if (working == B_CLEAN) "…" else null))
        }
        if (UploaderStore.ready()) {
            items.add(UItem.asShadow(null))
            items.add(UItem.asHeader(s(R.string.InuUploaderRepo)))
            items.add(UItem.asButton(B_VISIBILITY, if (UploaderStore.repoPublic) R.drawable.msg_language else R.drawable.msg_secret, s(R.string.InuUploaderVisibility),
                if (working == B_VISIBILITY) "…" else s(if (UploaderStore.repoPublic) R.string.InuUploaderPublic else R.string.InuUploaderPrivate)))
            items.add(UItem.asButton(B_MINUTES, R.drawable.msg_recent, s(R.string.InuUploaderMinutes),
                if (UploaderStore.repoPublic) s(R.string.InuUploaderMinutesUnlimited) else LocaleController.formatString(R.string.InuUploaderMinutesUsed, UploaderStore.minutesThisMonth())))
            items.add(UItem.asButton(B_SWITCH_ACCOUNT, R.drawable.msg_openprofile, s(R.string.InuUploaderSwitchAccount), UploaderStore.login?.let { "@$it" }))
            items.add(UItem.asButton(B_SIGNATURE, R.drawable.msg_secret, s(R.string.InuGuardSignature), s(if (desu.inugram.helpers.security.TamperGuard.pinnedKey()) R.string.InuGuardPinned else R.string.InuGuardUnpinned)))
            items.add(UItem.asShadow(s(if (UploaderStore.repoPublic) R.string.InuUploaderPublicInfo else R.string.InuUploaderPrivateInfo)))
            items.add(UItem.asHeader(s(R.string.InuUploaderPrefs)))
            items.add(UItem.asCheck(B_ASK, s(R.string.InuUploaderAsk)).setChecked(UploaderStore.askOnBotLinks))
            items.add(UItem.asCheck(B_YT_BUTTONS, s(R.string.InuUploaderYtButtonsAuto)).setChecked(UploaderStore.ytButtons))
            items.add(UItem.asCheck(B_YT_SPONSOR, s(R.string.InuUploaderYtSponsor)).setChecked(UploaderStore.ytSponsor))
            items.add(UItem.asCheck(B_YT_SUBS, s(R.string.InuUploaderYtSubs)).setChecked(UploaderStore.ytSubs))
            items.add(UItem.asButton(B_COOKIES, R.drawable.msg_secret, s(R.string.InuUploaderCookies),
                if (working == B_COOKIES) "…" else s(if (UploaderStore.cookies() != null) R.string.InuUploaderCookiesSet else R.string.InuUploaderCookiesNone)))
            items.add(UItem.asShadow(s(R.string.InuUploaderCookiesInfo)))
            items.add(UItem.asButton(B_TEMPLATE, R.drawable.msg_edit, s(R.string.InuUploaderTemplate), UploaderStore.nameTemplate.ifBlank { s(R.string.InuUploaderComposeAuto) }))
            items.add(UItem.asShadow(s(R.string.InuUploaderTemplateInfo)))
        }
        items.add(UItem.asButton(B_RESET, R.drawable.msg_delete, s(R.string.InuUploaderReset)).red())
        items.add(UItem.asShadow(null))

        val requests = UploaderStore.requests()
        if (requests.isNotEmpty()) {
            items.add(UItem.asHeader(s(R.string.InuUploaderLog)))
            requests.forEachIndexed { i, r ->
                val status = when (r.status) {
                    UploaderHelper.STATUS_DONE -> s(R.string.InuUploaderStatusDone)
                    UploaderHelper.STATUS_FAILED -> s(R.string.InuUploaderStatusFailed) + (r.reason?.let { " · $it" } ?: "")
                    UploaderHelper.STATUS_RUNNING -> s(R.string.InuUploaderStatusRunning)
                    UploaderHelper.STATUS_QUEUED -> s(R.string.InuUploaderStatusQueued)
                    else -> s(R.string.InuUploaderStatusSent)
                }
                val title = r.fileName ?: r.url.substringBefore('?').substringAfterLast('/').ifEmpty { r.url }
                items.add(UItem.asButton(ROW_BASE + i, title.take(40), status.take(40)))
            }
            items.add(UItem.asShadow(s(R.string.InuUploaderLogInfo)))
        }
    }

    private fun busy(step: Int) {
        working = step
        listView?.adapter?.update(true)
    }

    private fun fail(error: String?) {
        working = 0
        listView?.adapter?.update(true)
        BulletinFactory.of(this).createErrorBulletin(LocaleController.formatString(R.string.InuUploaderError, error ?: "?")).show()
    }

    private fun ok(text: Int) {
        working = 0
        listView?.adapter?.update(true)
        BulletinFactory.of(this).createSimpleBulletin(R.raw.done, s(text)).show()
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (working != 0 && item.id != B_GUIDE) return
        when (item.id) {
            B_GUIDE -> showGuide()
            B_STEP1 -> githubLogin()
            B_STEP2 -> {
                if (UploaderStore.token() == null) return fail(s(R.string.InuUploaderNeedStep1))
                busy(B_STEP2)
                UploaderHelper.background {
                    val error = runCatching { UploaderHelper.createRepoAndWorkflow() }.exceptionOrNull()
                    AndroidUtilities.runOnUIThread { if (error == null) ok(R.string.InuUploaderStep2Done) else fail(error.message) }
                }
            }
            B_STEP3 -> {
                busy(B_STEP3)
                UploaderHelper.createBot(currentAccount) { success, error ->
                    if (!success) return@createBot fail(error ?: s(R.string.InuUploaderBotFailed))
                    UploaderHelper.startBot(currentAccount) { ok(R.string.InuUploaderStep3Done) }
                }
            }
            B_STEP3_MANUAL -> showInputDialog(this, s(R.string.InuUploaderStep3Manual), "123456789:AA…") { text ->
                if (!UploaderHelper.isToken(text)) return@showInputDialog false
                UploaderStore.setBotToken(text.trim())
                UploaderStore.botUsername = null
                UploaderStore.secretsReady = false
                busy(B_STEP3)
                UploaderHelper.startBot(currentAccount) { started ->
                    if (started) ok(R.string.InuUploaderStep3Done) else fail(s(R.string.InuUploaderStartBotManually))
                }
                true
            }
            B_STEP4 -> {
                if (!UploaderStore.repoReady || UploaderStore.botToken() == null) return fail(s(R.string.InuUploaderNeedSteps))
                busy(B_STEP4)
                UploaderHelper.background {
                    val error = runCatching { UploaderHelper.storeSecrets() }.exceptionOrNull()
                    AndroidUtilities.runOnUIThread { if (error == null) ok(R.string.InuUploaderStep4Done) else fail(error.message) }
                }
            }
            B_STEP5 -> {
                if (!UploaderStore.ready()) return fail(s(R.string.InuUploaderNeedSteps))
                busy(B_STEP5)
                UploaderHelper.test(currentAccount) { success, error -> if (success) ok(R.string.InuUploaderStep5Sent) else fail(error) }
            }
            B_UPLOAD -> UploaderPrompt.ask(this, UploaderStore.botId(), "bot")
            B_OPEN_REPO -> open("https://github.com/${UploaderStore.login}/${UploaderStore.repoName}/actions")
            B_VISIBILITY -> {
                val ctx = parentActivity ?: return
                val toPublic = !UploaderStore.repoPublic
                AlertDialog.Builder(ctx, resourceProvider)
                    .setTitle(s(if (toPublic) R.string.InuUploaderMakePublic else R.string.InuUploaderMakePrivate))
                    .setMessage(s(if (toPublic) R.string.InuUploaderMakePublicInfo else R.string.InuUploaderMakePrivateInfo))
                    .setPositiveButton(s(if (toPublic) R.string.InuUploaderMakePublic else R.string.InuUploaderMakePrivate)) { _, _ ->
                        busy(B_VISIBILITY)
                        UploaderHelper.setPublic(toPublic) { success, error ->
                            if (!success) return@setPublic fail(error)
                            ok(if (toPublic) R.string.InuUploaderNowPublic else R.string.InuUploaderNowPrivate)
                            val old = UploaderStore.previousRepo
                            if (toPublic && old != null) {
                                AlertDialog.Builder(ctx, resourceProvider)
                                    .setTitle(s(R.string.InuUploaderOldRepo))
                                    .setMessage(LocaleController.formatString(R.string.InuUploaderOldRepoInfo, old))
                                    .setPositiveButton(s(R.string.InuUploaderOpenOldRepo)) { _, _ -> open("https://github.com/${UploaderStore.login}/$old/settings") }
                                    .setNegativeButton(s(R.string.Close), null)
                                    .show()
                            }
                        }
                    }
                    .setNegativeButton(s(R.string.Cancel), null)
                    .show()
            }
            B_MINUTES -> open("https://github.com/settings/billing")
            B_SIGNATURE -> {
                val ctx = parentActivity ?: return
                val hash = desu.inugram.helpers.security.TamperGuard.certHash() ?: "?"
                AlertDialog.Builder(ctx, resourceProvider)
                    .setTitle(s(R.string.InuGuardSignature))
                    .setMessage(hash + "\n\n" + s(R.string.InuGuardSignatureInfo))
                    .setPositiveButton(s(R.string.Copy)) { _, _ ->
                        AndroidUtilities.addToClipboard(hash)
                        BulletinFactory.of(this).createCopyBulletin(s(R.string.TextCopied)).show()
                    }
                    .setNegativeButton(s(R.string.Close), null)
                    .show()
            }
            B_SWITCH_ACCOUNT -> {
                val ctx = parentActivity ?: return
                AlertDialog.Builder(ctx, resourceProvider)
                    .setTitle(s(R.string.InuUploaderSwitchAccount))
                    .setMessage(s(R.string.InuUploaderSwitchAccountInfo))
                    .setPositiveButton(s(R.string.InuUploaderSwitchAccount)) { _, _ ->
                        UploaderStore.resetGithub()
                        listView?.adapter?.update(true)
                        githubLogin()
                    }
                    .setNegativeButton(s(R.string.Cancel), null)
                    .show()
            }
            B_COOKIES -> {
                if (working != 0) return
                if (UploaderStore.cookies() != null) {
                    val ctx = parentActivity ?: return
                    AlertDialog.Builder(ctx, resourceProvider)
                        .setTitle(s(R.string.InuUploaderCookies))
                        .setItems(arrayOf(s(R.string.InuUploaderCookiesReplace), s(R.string.InuUploaderCookiesRemove))) { _, which ->
                            if (which == 0) pickCookies() else {
                                busy(B_COOKIES)
                                UploaderHelper.setCookies(null) { _, error -> if (error != null) fail(error) else ok(R.string.InuUploaderCookiesRemoved) }
                            }
                        }
                        .show()
                } else pickCookies()
            }
            B_YT_BUTTONS -> {
                UploaderStore.ytButtons = !UploaderStore.ytButtons
                (view as? org.telegram.ui.Cells.TextCheckCell)?.isChecked = UploaderStore.ytButtons
            }
            B_YT_SPONSOR -> {
                UploaderStore.ytSponsor = !UploaderStore.ytSponsor
                (view as? org.telegram.ui.Cells.TextCheckCell)?.isChecked = UploaderStore.ytSponsor
            }
            B_YT_SUBS -> {
                UploaderStore.ytSubs = !UploaderStore.ytSubs
                (view as? org.telegram.ui.Cells.TextCheckCell)?.isChecked = UploaderStore.ytSubs
            }
            B_ASK -> {
                UploaderStore.askOnBotLinks = !UploaderStore.askOnBotLinks
                (view as? org.telegram.ui.Cells.TextCheckCell)?.isChecked = UploaderStore.askOnBotLinks
            }
            B_TEMPLATE -> showInputDialog(this, s(R.string.InuUploaderTemplate), "{name}_{date}", initialText = UploaderStore.nameTemplate) { text ->
                UploaderStore.nameTemplate = text.trim()
                listView?.adapter?.update(true)
                true
            }
            B_CLEAN -> {
                if (working != 0) return
                busy(B_CLEAN)
                UploaderHelper.cleanup { result, error ->
                    if (result == null) { fail(error); return@cleanup }
                    UploaderStore.save(UploaderStore.requests().filter { it.status != UploaderHelper.STATUS_DONE && it.status != UploaderHelper.STATUS_FAILED }.toMutableList())
                    working = 0
                    listView?.adapter?.update(true)
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.done, LocaleController.formatString(R.string.InuUploaderCleaned, result.runs, result.icons)).show()
                }
            }
            B_RESET -> {
                val ctx = parentActivity ?: return
                AlertDialog.Builder(ctx).setTitle(s(R.string.InuUploaderReset)).setMessage(s(R.string.InuUploaderResetInfo))
                    .setPositiveButton(s(R.string.InuUploaderReset)) { _, _ -> UploaderStore.reset(); listView.adapter.update(true) }
                    .setNegativeButton(s(R.string.Cancel), null).show()
            }
            else -> {
                val r = UploaderStore.requests().getOrNull(item.id - ROW_BASE) ?: return
                val ctx = parentActivity ?: return
                val b = AlertDialog.Builder(ctx).setTitle(r.fileName ?: s(R.string.InuUploader))
                    .setMessage(r.url + "\n\n" + DateFormat.getDateTimeInstance().format(Date(r.time)) + (r.reason?.let { "\n\n$it" } ?: ""))
                    .setPositiveButton(s(if (active0(r)) R.string.Close else R.string.InuUploaderRetry)) { _, _ -> if (!active0(r)) UploaderHelper.upload(currentAccount, r.url, r.fileName, r.target, r.targetTitle) { _, _ -> } }
                    .setNeutralButton(s(R.string.InuCopyAllLinks)) { _, _ -> AndroidUtilities.addToClipboard(r.url) }
                val active = r.status == UploaderHelper.STATUS_QUEUED || r.status == UploaderHelper.STATUS_RUNNING || r.status == UploaderHelper.STATUS_SENT
                if (active) {
                    b.setNegativeButton(s(R.string.InuUploaderCancel)) { _, _ ->
                        UploaderHelper.cancel(r.id) { done ->
                            val bf = BulletinFactory.of(this)
                            (if (done) bf.createSimpleBulletin(R.raw.done, s(R.string.InuUploaderCancelled)) else bf.createErrorBulletin(s(R.string.InuUploaderCancelFailed))).show()
                        }
                    }
                } else if (r.runUrl != null) b.setNegativeButton(s(R.string.InuUploaderOpenRun)) { _, _ -> open(r.runUrl!!) }
                b.show()
            }
        }
    }

    private fun active0(r: UploaderStore.Request) = r.status == UploaderHelper.STATUS_QUEUED || r.status == UploaderHelper.STATUS_RUNNING || r.status == UploaderHelper.STATUS_SENT

    private fun pickCookies() {
        val intent = android.content.Intent(android.content.Intent.ACTION_GET_CONTENT).apply {
            type = "*/*"
            addCategory(android.content.Intent.CATEGORY_OPENABLE)
        }
        try {
            startActivityForResult(android.content.Intent.createChooser(intent, s(R.string.InuUploaderCookies)), REQ_COOKIES)
        } catch (e: Exception) {
            BulletinFactory.of(this).createErrorBulletin(e.message ?: "").show()
        }
    }

    override fun onActivityResultFragment(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        if (requestCode != REQ_COOKIES || resultCode != android.app.Activity.RESULT_OK) return
        val uri = data?.data ?: return
        val text = runCatching {
            org.telegram.messenger.ApplicationLoader.applicationContext.contentResolver.openInputStream(uri)?.use { it.readBytes().take(2_000_000).toByteArray().toString(Charsets.UTF_8) }
        }.getOrNull()
        if (text == null) { fail("unreadable file"); return }
        busy(B_COOKIES)
        UploaderHelper.setCookies(text) { kept, error ->
            if (error != null) return@setCookies fail(error)
            working = 0
            listView?.adapter?.update(true)
            BulletinFactory.of(this).createSimpleBulletin(R.raw.done, LocaleController.formatString(R.string.InuUploaderCookiesSaved, kept)).show()
        }
    }

    private fun open(url: String) {
        runCatching { parentActivity?.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    // entiny: github device login: a short code shown here, approved on github.com/login/device in the browser, polled until the token comes back
    private fun githubLogin() {
        val ctx = parentActivity ?: return
        busy(B_STEP1)
        UploaderHelper.background {
            val code = runCatching { GitHubApi.deviceCode() }.getOrElse { e -> AndroidUtilities.runOnUIThread { fail(e.message) }; return@background }
            var cancelled = false
            AndroidUtilities.runOnUIThread {
                AndroidUtilities.addToClipboard(code.userCode)
                AlertDialog.Builder(ctx)
                    .setTitle(s(R.string.InuUploaderStep1))
                    .setMessage(LocaleController.formatString(R.string.InuUploaderDeviceCode, code.userCode))
                    .setPositiveButton(s(R.string.InuUploaderOpenGithub)) { _, _ -> open(code.verificationUri) }
                    .setNegativeButton(s(R.string.Cancel)) { _, _ -> cancelled = true; working = 0; listView?.adapter?.update(true) }
                    .show()
            }
            val deadline = System.currentTimeMillis() + code.expiresIn * 1000L
            var interval = code.interval.coerceAtLeast(5)
            while (!cancelled && System.currentTimeMillis() < deadline) {
                Thread.sleep(interval * 1000L)
                val token = try {
                    GitHubApi.pollToken(code.deviceCode)
                } catch (e: Throwable) {
                    AndroidUtilities.runOnUIThread { fail(e.message) }
                    return@background
                }
                if (token != null) {
                    val login = runCatching { GitHubApi.login(token) }.getOrNull()
                    UploaderStore.setToken(token)
                    UploaderStore.login = login
                    AndroidUtilities.runOnUIThread { ok(R.string.InuUploaderStep1Done) }
                    return@background
                }
                interval = interval.coerceAtMost(10)
            }
            if (!cancelled) AndroidUtilities.runOnUIThread { fail(s(R.string.InuUploaderCodeExpired)) }
        }
    }

    private fun showGuide() {
        val ctx = parentActivity ?: return
        AlertDialog.Builder(ctx)
            .setTitle(s(R.string.InuUploaderGuide))
            .setMessage(s(R.string.InuUploaderGuideText) + "\n\n" + s(R.string.InuUploaderGuideMore))
            .setPositiveButton(s(R.string.OK), null)
            .show()
    }

    companion object {
        private val B_GUIDE = InuUtils.generateId()
        private val B_STEP1 = InuUtils.generateId()
        private val B_STEP2 = InuUtils.generateId()
        private val B_STEP3 = InuUtils.generateId()
        private val B_STEP3_MANUAL = InuUtils.generateId()
        private val B_STEP4 = InuUtils.generateId()
        private val B_STEP5 = InuUtils.generateId()
        private val B_UPLOAD = InuUtils.generateId()
        private val B_OPEN_REPO = InuUtils.generateId()
        private val B_RESET = InuUtils.generateId()
        private val B_CLEAN = InuUtils.generateId()
        private val B_VISIBILITY = InuUtils.generateId()
        private val B_MINUTES = InuUtils.generateId()
        private val B_SWITCH_ACCOUNT = InuUtils.generateId()
        private val B_SIGNATURE = InuUtils.generateId()
        private val B_ASK = InuUtils.generateId()
        private val B_TEMPLATE = InuUtils.generateId()
        private val B_YT_BUTTONS = InuUtils.generateId()
        private val B_YT_SPONSOR = InuUtils.generateId()
        private val B_YT_SUBS = InuUtils.generateId()
        private val B_COOKIES = InuUtils.generateId()
        private const val REQ_COOKIES = 7312
        private const val ROW_BASE = 2_000_000
    }
}
