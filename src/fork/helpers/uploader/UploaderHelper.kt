package desu.inugram.helpers.uploader

import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.BuildVars
import org.telegram.messenger.FileLog
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import java.util.UUID

// entiny: the uploader: a link goes to a private github repo, a runner downloads it and the user's own bot uploads it to telegram; the file is then copied into the chat it was asked from
object UploaderHelper {
    const val BOTFATHER_ID = 93372553L
    const val STATUS_SENT = "sent"
    const val STATUS_QUEUED = "queued"
    const val STATUS_RUNNING = "in_progress"
    const val STATUS_DONE = "done"
    const val STATUS_FAILED = "failed"

    private val TOKEN_RE = Regex("\\d{6,}:[A-Za-z0-9_-]{30,}")

    @Volatile
    private var botFatherListener: ((String) -> Unit)? = null

    fun background(block: () -> Unit) {
        Thread({ runCatching(block).onFailure { FileLog.e(it) } }, "inu-uploader").start()
    }

    fun notifyUiPublic() = notifyUi()

    private fun notifyUi() {
        AndroidUtilities.runOnUIThread {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
        }
    }

    // ---- setup steps, each runs on a background thread

    fun createRepoAndWorkflow() {
        val token = UploaderStore.token() ?: throw GitHubApi.Failure("no token")
        val login = UploaderStore.login ?: GitHubApi.login(token).also { UploaderStore.login = it }
        val branch = GitHubApi.ensureRepo(token, login, UploaderStore.repoName, !UploaderStore.repoPublic)
        UploaderStore.branch = branch
        GitHubApi.putWorkflow(token, login, branch)
        UploaderStore.workflowHash = UploaderStore.WORKFLOW_B64.hashCode()
        UploaderStore.repoReady = true
    }

    fun storeSecrets() {
        val token = UploaderStore.token() ?: throw GitHubApi.Failure("no token")
        val login = UploaderStore.login ?: throw GitHubApi.Failure("no login")
        val bot = UploaderStore.botToken() ?: throw GitHubApi.Failure("no bot token")
        if (!SecretSealer.available()) throw GitHubApi.Failure("sealer missing")
        GitHubApi.putSecret(token, login, "BOT_TOKEN", bot)
        UploaderStore.cookies()?.let { GitHubApi.putSecret(token, login, "YT_COOKIES", it) }
        GitHubApi.putSecret(token, login, "TG_API_ID", BuildVars.APP_ID.toString())
        GitHubApi.putSecret(token, login, "TG_API_HASH", BuildVars.APP_HASH)
        UploaderStore.secretsReady = true
    }

    // ---- bot

    fun isToken(text: String): Boolean = TOKEN_RE.matches(text.trim())

    private fun resolve(account: Int, username: String, done: (TLRPC.User?) -> Unit) {
        val controller = MessagesController.getInstance(account)
        controller.getUserOrChat(username)?.let { if (it is TLRPC.User) { done(it); return } }
        val req = TLRPC.TL_contacts_resolveUsername().apply { this.username = username }
        ConnectionsManager.getInstance(account).sendRequest(req) { response, _ ->
            AndroidUtilities.runOnUIThread {
                val res = response as? TLRPC.TL_contacts_resolvedPeer
                if (res == null) { done(null); return@runOnUIThread }
                controller.putUsers(res.users, false)
                controller.putChats(res.chats, false)
                done(res.users.firstOrNull())
            }
        }
    }

    private fun say(account: Int, dialogId: Long, text: String) {
        SendMessagesHelper.getInstance(account).sendMessage(SendMessagesHelper.SendMessageParams.of(text, dialogId))
    }

    // entiny: talks to botfather from the user's own account: /newbot, a name, then usernames until one is free; the token is read from the reply
    fun createBot(account: Int, done: (Boolean, String?) -> Unit) {
        resolve(account, "BotFather") { father ->
            if (father == null) { done(false, "BotFather"); return@resolve }
            val login = (UploaderStore.login ?: "wwgtr").lowercase().filter { it.isLetterOrDigit() }.take(12).ifEmpty { "wwgtr" }
            var step = 0
            var tries = 0
            val timeout = Runnable {
                botFatherListener = null
                done(false, "timeout")
            }
            fun arm() {
                AndroidUtilities.cancelRunOnUIThread(timeout)
                AndroidUtilities.runOnUIThread(timeout, 25_000)
            }
            fun username() = "${login}_up${(1000..9999).random()}_bot"
            botFatherListener = { reply ->
                val text = reply.lowercase()
                val token = TOKEN_RE.find(reply)?.value
                when {
                    token != null -> {
                        AndroidUtilities.cancelRunOnUIThread(timeout)
                        botFatherListener = null
                        UploaderStore.setBotToken(token)
                        done(true, null)
                    }
                    step == 0 && text.contains("name") -> {
                        step = 1
                        arm()
                        say(account, BOTFATHER_ID, "WWGTR uploader")
                    }
                    step >= 1 && (text.contains("username") || text.contains("taken") || text.contains("invalid") || text.contains("sorry")) -> {
                        if (++tries > 4) {
                            AndroidUtilities.cancelRunOnUIThread(timeout)
                            botFatherListener = null
                            done(false, reply.take(120))
                        } else {
                            step = 2
                            arm()
                            val name = username()
                            UploaderStore.botUsername = name
                            say(account, BOTFATHER_ID, name)
                        }
                    }
                    text.contains("cannot") || text.contains("can't") || text.contains("limit") -> {
                        AndroidUtilities.cancelRunOnUIThread(timeout)
                        botFatherListener = null
                        done(false, reply.take(120))
                    }
                }
            }
            arm()
            say(account, BOTFATHER_ID, "/newbot")
        }
    }

    // entiny: the bot may only write to people who started it, so /start is sent from the user's account
    fun startBot(account: Int, done: (Boolean) -> Unit) {
        val username = UploaderStore.botUsername
        if (username.isNullOrEmpty()) {
            background {
                val name = runCatching { botUsernameFromApi() }.getOrNull()
                AndroidUtilities.runOnUIThread {
                    if (name == null) done(false) else { UploaderStore.botUsername = name; startBot(account, done) }
                }
            }
            return
        }
        resolve(account, username) { user ->
            if (user == null) { done(false); return@resolve }
            say(account, user.id, "/start")
            done(true)
        }
    }

    private fun botUsernameFromApi(): String? {
        val token = UploaderStore.botToken() ?: return null
        val conn = java.net.URL("https://api.telegram.org/bot$token/getMe").openConnection(java.net.Proxy.NO_PROXY) as java.net.HttpURLConnection
        return try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optJSONObject("result")?.optString("username")
        } finally {
            conn.disconnect()
        }
    }

    // ---- uploads

    class Options(
        val fileName: String? = null, val thumb: ByteArray? = null, val mode: String = "auto", val quality: String = "best",
        val action: String = "download", val opts: JSONObject = JSONObject(),
    )

    fun upload(account: Int, url: String, fileName: String?, target: Long, targetTitle: String, thumb: ByteArray? = null, done: (Boolean, String?) -> Unit) =
        upload(account, url, target, targetTitle, Options(fileName, thumb), done)

    fun upload(account: Int, url: String, target: Long, targetTitle: String, options: Options, done: (Boolean, String?) -> Unit) {
        val id = UUID.randomUUID().toString().replace("-", "").take(12)
        val request = UploaderStore.Request(id, url, target, targetTitle, STATUS_SENT, System.currentTimeMillis(), fileName = options.fileName,
            kind = options.action, opts = options.opts.toString())
        UploaderStore.save(UploaderStore.requests().apply { add(0, request) })
        notifyUi()
        background {
            val error = try {
                val token = UploaderStore.token() ?: throw GitHubApi.Failure("no token")
                val login = UploaderStore.login ?: throw GitHubApi.Failure("no login")
                syncWorkflow(token, login)
                val inputs = JSONObject().put("url", url).put("file_name", options.fileName.orEmpty())
                    .put("chat_id", UserConfig.getInstance(account).clientUserId.toString()).put("request_id", id)
                    .put("thumb", options.thumb?.let { android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) }.orEmpty())
                    .put("mode", options.mode).put("quality", options.quality)
                    .put("action", options.action).put("opts", options.opts.toString())
                GitHubApi.dispatch(token, login, UploaderStore.branch, inputs)
                null
            } catch (e: Throwable) {
                FileLog.e(e)
                e.message ?: e.javaClass.simpleName
            }
            if (error != null) UploaderStore.update(id) { it.status = STATUS_FAILED; it.reason = error }
            else UploaderStore.update(id) { it.status = STATUS_QUEUED }
            notifyUi()
            AndroidUtilities.runOnUIThread { done(error == null, error) }
        }
    }

    private fun runFor(token: String, login: String, id: String): GitHubApi.Run? =
        GitHubApi.runs(token, login).firstOrNull { it.title == "job $id" || it.title == "upload $id" }

    fun cancel(id: String, done: (Boolean) -> Unit) {
        if (YtLocal.isLocal(id)) {
            val ok = YtLocal.cancel(id)
            AndroidUtilities.runOnUIThread { done(ok) }
            return
        }
        background {
            val ok = runCatching {
                val token = UploaderStore.token() ?: return@runCatching false
                val login = UploaderStore.login ?: return@runCatching false
                val runId = UploaderStore.requests().firstOrNull { it.id == id }?.runId?.takeIf { it != 0L } ?: runFor(token, login, id)?.id ?: 0L
                runId != 0L && GitHubApi.cancelRun(token, login, runId)
            }.getOrDefault(false)
            if (ok) UploaderStore.update(id) { it.status = STATUS_FAILED; it.reason = "cancelled" }
            notifyUi()
            AndroidUtilities.runOnUIThread { done(ok) }
        }
    }

    // entiny: a finished run is deleted as soon as its file arrives, so a public repo shows no trace a few seconds later
    private fun forgetRun(id: String) {
        background {
            val token = UploaderStore.token() ?: return@background
            val login = UploaderStore.login ?: return@background
            for (attempt in 0 until 6) {
                Thread.sleep(if (attempt == 0) 8_000L else 15_000L)
                val run = runFor(token, login, id) ?: return@background
                UploaderStore.update(id) { it.seconds = maxOf(it.seconds, run.seconds); it.runId = run.id }
                if (run.status == "completed" && GitHubApi.deleteRun(token, login, run.id)) return@background
            }
        }
    }

    // entiny: making the uploader public opens a fresh repo, since the old one may hold icons in its git history; the old repo is left private
    fun setPublic(public: Boolean, done: (Boolean, String?) -> Unit) {
        background {
            val error = try {
                val token = UploaderStore.token() ?: throw GitHubApi.Failure("no token")
                val login = UploaderStore.login ?: throw GitHubApi.Failure("no login")
                if (!public) {
                    GitHubApi.setPrivate(token, login, UploaderStore.repoName, true)
                    UploaderStore.repoPublic = false
                } else {
                    var name = UploaderStore.NEW_REPO
                    if (UploaderStore.repoName.equals(name, true) || GitHubApi.repoExists(token, login, name)) name = "${UploaderStore.NEW_REPO}-${(1000..9999).random()}"
                    val branch = GitHubApi.ensureRepo(token, login, name, false)
                    val oldName = UploaderStore.repoName
                    val oldBranch = UploaderStore.branch
                    UploaderStore.repoName = name
                    UploaderStore.branch = branch
                    try {
                        Thread.sleep(2_000)
                        GitHubApi.putWorkflow(token, login, branch)
                        UploaderStore.workflowHash = UploaderStore.WORKFLOW_B64.hashCode()
                        storeSecrets()
                        UploaderStore.repoPublic = true
                        UploaderStore.previousRepo = oldName
                    } catch (e: Throwable) {
                        UploaderStore.repoName = oldName
                        UploaderStore.branch = oldBranch
                        throw e
                    }
                }
                null
            } catch (e: Throwable) {
                FileLog.e(e)
                e.message ?: e.javaClass.simpleName
            }
            notifyUi()
            AndroidUtilities.runOnUIThread { done(error == null, error) }
        }
    }

    // entiny: youtube refuses most server addresses, so a cookies.txt from the user's own browser is filtered to youtube and google and sealed as a repo secret
    fun setCookies(text: String?, done: (Int, String?) -> Unit) {
        background {
            var kept = 0
            val error = try {
                val token = UploaderStore.token() ?: throw GitHubApi.Failure("no token")
                val login = UploaderStore.login ?: throw GitHubApi.Failure("no login")
                if (text == null) {
                    GitHubApi.deleteSecret(token, login, "YT_COOKIES")
                    UploaderStore.setCookies(null)
                } else {
                    val lines = text.lineSequence().map { it.trimEnd('\r') }.filter { line ->
                        val cols = line.split('\t')
                        cols.size >= 7 && cols[0].removePrefix("#HttpOnly_").trimStart('.').let { d ->
                            d.endsWith("youtube.com") || d.endsWith("google.com") || d.endsWith("youtu.be")
                        }
                    }.toList()
                    kept = lines.size
                    if (kept == 0) throw GitHubApi.Failure("no youtube cookies in this file")
                    val body = "# Netscape HTTP Cookie File\n" + lines.joinToString("\n") + "\n"
                    val packed = android.util.Base64.encodeToString(body.toByteArray(), android.util.Base64.NO_WRAP)
                    if (packed.length > 45_000) throw GitHubApi.Failure("cookies file too large")
                    GitHubApi.putSecret(token, login, "YT_COOKIES", packed)
                    UploaderStore.setCookies(packed)
                }
                null
            } catch (e: Throwable) {
                FileLog.e(e)
                e.message ?: e.javaClass.simpleName
            }
            AndroidUtilities.runOnUIThread { done(kept, error) }
        }
    }

    fun cleanup(done: (GitHubApi.Cleanup?, String?) -> Unit) {
        background {
            val result = try {
                val token = UploaderStore.token() ?: throw GitHubApi.Failure("no token")
                val login = UploaderStore.login ?: throw GitHubApi.Failure("no login")
                GitHubApi.cleanup(token, login, UploaderStore.branch) to null
            } catch (e: Throwable) {
                FileLog.e(e)
                null to (e.message ?: e.javaClass.simpleName)
            }
            AndroidUtilities.runOnUIThread { done(result.first, result.second) }
        }
    }

    // entiny: a newer app build carries a newer worker; it is pushed to the repo before the next upload
    private fun syncWorkflow(token: String, login: String) {
        if (UploaderStore.repoName == UploaderStore.LEGACY_REPO && GitHubApi.rename(token, login, UploaderStore.LEGACY_REPO, "WWGTR-uploader")) {
            UploaderStore.repoName = "WWGTR-uploader"
            Thread.sleep(1_500)
        }
        if (UploaderStore.workflowHash == UploaderStore.WORKFLOW_B64.hashCode()) return
        GitHubApi.putWorkflow(token, login, UploaderStore.branch)
        UploaderStore.workflowHash = UploaderStore.WORKFLOW_B64.hashCode()
        Thread.sleep(3_000)
    }

    private val handledOut = java.util.Collections.synchronizedSet(LinkedHashSet<Long>())
    private val handledIn = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
    private val recentLinks = HashMap<String, Long>()

    // entiny: telegram reports one sent message several times (temporary id, then the server id), so a link counts once per 90 s
    private fun freshLink(account: Int, url: String): Boolean = synchronized(recentLinks) {
        val now = System.currentTimeMillis()
        recentLinks.entries.removeAll { now - it.value > 90_000 }
        val key = "$account|${url.trim().trimEnd('/')}"
        if (recentLinks.containsKey(key)) return false
        recentLinks[key] = now
        true
    }

    // entiny: a link the user sends to their own uploader bot is picked up here, since the bot itself has no server to answer
    private fun onOutgoing(message: MessageObject, account: Int) {
        val botId = UploaderStore.botId()
        if (botId == 0L || message.dialogId != botId || !UploaderStore.ready() || !desu.inugram.InuConfig.UPLOADER.value) return
        val owner = message.messageOwner ?: return
        val key = if (owner.random_id != 0L) owner.random_id else owner.id.toLong()
        if (!handledOut.add(key)) return
        if (handledOut.size > 200) handledOut.iterator().let { it.next(); it.remove() }
        val links = desu.inugram.helpers.chat.MessageTools.links(message).filter { it.startsWith("http://") || it.startsWith("https://") }
        val urls = links.ifEmpty {
            Regex("https?://\\S+").findAll(owner.message.orEmpty()).map { it.value }.toList()
        }
        val list = urls.distinct().take(10).filter { freshLink(account, it) }
        if (list.isEmpty()) return
        val (videos, others) = list.partition { UploaderStore.ytButtons && desu.inugram.ui.settings.UploaderComposeActivity.isVideoSite(it) }
        val (youtube, sites) = videos.partition { YtLocal.isYoutube(it) && YtLocal.available() }
        sites.forEach { upload(account, it, botId, "bot", Options(action = "info")) { _, _ -> } }
        if (youtube.isNotEmpty()) AndroidUtilities.runOnUIThread {
            val fragment = org.telegram.ui.LaunchActivity.getSafeLastFragment()
            if (fragment != null) youtube.forEach { desu.inugram.ui.tools.YtSheet.open(fragment, account, it, botId, "bot") }
        }
        if (others.isNotEmpty()) AndroidUtilities.runOnUIThread { offer(account, others, botId) }
    }

    // entiny: links typed into the bot chat ask once: a plain upload with telegram's own icon, or the compose page for a name and icon
    private fun offer(account: Int, urls: List<String>, botId: Long) {
        val plain = { urls.forEach { upload(account, it, botId, "bot", Options(UploaderStore.nameTemplate.ifBlank { null })) { _, _ -> } } }
        val fragment = org.telegram.ui.LaunchActivity.getLastFragment()
        val ctx = fragment?.parentActivity
        if (!UploaderStore.askOnBotLinks || fragment == null || ctx == null) { plain(); return }
        org.telegram.ui.ActionBar.AlertDialog.Builder(ctx, fragment.resourceProvider)
            .setTitle(org.telegram.messenger.LocaleController.getString(org.telegram.messenger.R.string.InuUploaderHow))
            .setItems(arrayOf(
                org.telegram.messenger.LocaleController.getString(org.telegram.messenger.R.string.InuUploaderHowPlain),
                org.telegram.messenger.LocaleController.getString(org.telegram.messenger.R.string.InuUploaderHowCustom),
            )) { _, which ->
                if (which == 0) plain()
                else fragment.presentFragment(desu.inugram.ui.settings.UploaderComposeActivity(urls.joinToString("\n"), botId, "bot"))
            }
            .setNegativeButton(org.telegram.messenger.LocaleController.getString(org.telegram.messenger.R.string.Cancel), null)
            .show()
    }

    // entiny: matches github runs to pending requests by the run title, which carries the request id
    fun refreshRuns() {
        val token = UploaderStore.token() ?: return
        val login = UploaderStore.login ?: return
        val pending = UploaderStore.requests().filter { it.status == STATUS_QUEUED || it.status == STATUS_RUNNING || it.status == STATUS_SENT }
        if (pending.isEmpty()) return
        val runs = GitHubApi.runs(token, login)
        for (r in pending) {
            val run = runs.firstOrNull { it.title == "job ${r.id}" || it.title == "upload ${r.id}" } ?: continue
            UploaderStore.update(r.id) { req ->
                req.runUrl = run.url
                req.runId = run.id
                req.seconds = maxOf(req.seconds, run.seconds)
                when {
                    run.status != "completed" -> req.status = if (run.status == "in_progress") STATUS_RUNNING else STATUS_QUEUED
                    run.conclusion == "success" -> if (req.status != STATUS_DONE) req.status = STATUS_RUNNING
                    else -> if (req.status != STATUS_DONE) { req.status = STATUS_FAILED; req.reason = req.reason ?: run.conclusion }
                }
            }
        }
        notifyUi()
    }

    // ---- incoming messages

    @JvmStatic
    fun onNewMessage(message: MessageObject, account: Int) {
        if (message.isOut) {
            onOutgoing(message, account)
            return
        }
        val dialogId = message.dialogId
        if (dialogId == BOTFATHER_ID) {
            val text = message.messageOwner?.message ?: return
            botFatherListener?.let { l -> AndroidUtilities.runOnUIThread { l(text) } }
            return
        }
        val botId = UploaderStore.botId()
        if (botId == 0L || dialogId != botId) return
        if (message.id <= 0 || !handledIn.add("$account|${message.id}")) return
        if (handledIn.size > 300) handledIn.iterator().let { it.next(); it.remove() }
        val text = message.messageOwner?.message.orEmpty()
        Regex("#(?:entiny|WWGTR)_(up|fail|wait|info) ([a-z0-9]{12})").find(text)?.let { m ->
            val id = m.groupValues[2]
            if (m.groupValues[1] == "wait") {
                UploaderStore.update(id) { if (it.status != STATUS_DONE) it.status = STATUS_RUNNING }
                notifyUi()
                return
            }
            if (m.groupValues[1] == "info") {
                UploaderStore.update(id) { it.status = STATUS_DONE; it.reason = null }
                notifyUi()
                forgetRun(id)
                return
            }
            if (m.groupValues[1] == "fail") {
                UploaderStore.update(id) { it.status = STATUS_FAILED; it.reason = text.substringAfter('\n', "").trim().ifEmpty { null } }
                notifyUi()
                forgetRun(id)
                return
            }
            val wasDone = UploaderStore.requests().firstOrNull { it.id == id }?.status == STATUS_DONE
            val req = UploaderStore.update(id) { it.status = STATUS_DONE; it.reason = null } ?: return
            if (id == "testtesttest") UploaderStore.tested = true
            notifyUi()
            if (!wasDone) forgetRun(id)
            if (req.target != 0L && req.target != botId) {
                AndroidUtilities.runOnUIThread({
                    SendMessagesHelper.getInstance(account).sendMessage(arrayListOf(message), req.target, true, true, true, 0, 0L)
                }, 400)
            }
        }
    }

    // entiny: a small public file proves the whole chain end to end
    fun test(account: Int, done: (Boolean, String?) -> Unit) {
        val id = "testtesttest"
        UploaderStore.save(UploaderStore.requests().filter { it.id != id }.toMutableList().apply {
            add(0, UploaderStore.Request(id, "https://raw.githubusercontent.com/github/gitignore/main/Android.gitignore", 0L, "test", STATUS_SENT, System.currentTimeMillis(), fileName = "test.txt"))
        })
        background {
            val error = try {
                val token = UploaderStore.token() ?: throw GitHubApi.Failure("no token")
                val login = UploaderStore.login ?: throw GitHubApi.Failure("no login")
                GitHubApi.dispatch(token, login, UploaderStore.branch, JSONObject()
                    .put("url", "https://raw.githubusercontent.com/github/gitignore/main/Android.gitignore").put("file_name", "test.txt")
                    .put("chat_id", UserConfig.getInstance(account).clientUserId.toString()).put("request_id", id))
                null
            } catch (e: Throwable) {
                e.message ?: e.javaClass.simpleName
            }
            UploaderStore.update(id) { if (error != null) { it.status = STATUS_FAILED; it.reason = error } else it.status = STATUS_QUEUED }
            notifyUi()
            AndroidUtilities.runOnUIThread { done(error == null, error) }
        }
    }
}
