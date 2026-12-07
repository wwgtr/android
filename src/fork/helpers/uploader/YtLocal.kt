package desu.inugram.helpers.uploader

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import org.telegram.messenger.AccountInstance
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.R
import org.telegram.messenger.SendMessageChatArguments
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.ConcurrentHashMap

// entiny: youtube refuses github's addresses, so youtube links run yt-dlp on the phone through the bundled youtubedl-android library; the library is reached by reflection because it lives in the app module
object YtLocal {
    private const val LIB = "com.yausername.youtubedl_android.YoutubeDL"
    private const val REQ = "com.yausername.youtubedl_android.YoutubeDLRequest"
    private const val CHANNEL = "wwgtr_downloads"
    private const val ACTION_CANCEL = "com.me.wwgtr.YT_CANCEL"
    private const val UPDATE_EVERY_MS = 12L * 60 * 60 * 1000

    class Info(val url: String, val title: String, val uploader: String, val duration: Int, val thumb: String?, val heights: List<Pair<Int, Long>>, val playlistCount: Int)

    private val jobs = ConcurrentHashMap<String, Job>()
    @Volatile private var ready = false
    @Volatile private var receiverOn = false

    private class Job(val id: String, val notifyId: Int) {
        @Volatile var cancelled = false
    }

    private val ctx: Context get() = ApplicationLoader.applicationContext
    private val prefs get() = ctx.getSharedPreferences("wwgtr_ytlocal", Context.MODE_PRIVATE)

    fun available(): Boolean = runCatching { Class.forName(LIB); true }.getOrDefault(false)

    fun isYoutube(url: String): Boolean {
        val host = runCatching { android.net.Uri.parse(url).host.orEmpty().lowercase().removePrefix("www.").removePrefix("m.") }.getOrDefault("")
        return host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be" || host == "music.youtube.com"
    }

    private fun lib(): Any = Class.forName(LIB).getMethod("getInstance").invoke(null)!!

    private fun unwrap(e: Throwable): Throwable = if (e is InvocationTargetException && e.targetException != null) e.targetException else e

    @Synchronized
    private fun ensure() {
        if (ready) return
        val l = lib()
        l.javaClass.getMethod("init", Context::class.java).invoke(l, ctx)
        runCatching {
            val ff = Class.forName("com.yausername.ffmpeg.FFmpeg")
            val f = ff.getMethod("getInstance").invoke(null)
            ff.getMethod("init", Context::class.java).invoke(f, ctx)
        }.onFailure { FileLog.e(unwrap(it)) }
        ready = true
        update(false)
    }

    // entiny: youtube changes often, so the yt-dlp script is refreshed from its github releases at most twice a day
    private fun update(force: Boolean) {
        val last = prefs.getLong("updated", 0L)
        if (!force && System.currentTimeMillis() - last < UPDATE_EVERY_MS) return
        runCatching {
            val l = lib()
            val chanCls = Class.forName("$LIB\$UpdateChannel")
            val stable = chanCls.getField("_STABLE").get(null)
            l.javaClass.getMethod("updateYoutubeDL", Context::class.java, chanCls).invoke(l, ctx, stable)
            prefs.edit().putLong("updated", System.currentTimeMillis()).apply()
        }.onFailure { FileLog.e(unwrap(it)) }
    }

    private fun request(url: String, options: List<Pair<String, String?>>): Any {
        val cls = Class.forName(REQ)
        val r = cls.getConstructor(String::class.java).newInstance(url)
        val one = cls.getMethod("addOption", String::class.java)
        val two = cls.getMethod("addOption", String::class.java, String::class.java)
        for ((k, v) in options) if (v == null) one.invoke(r, k) else two.invoke(r, k, v)
        return r
    }

    private class Result(val code: Int, val out: String, val err: String, val cancelled: Boolean)

    private fun run(req: Any, pid: String?, progress: ((Float, Long, String) -> Unit)?): Result {
        val l = lib()
        val reqCls = Class.forName(REQ)
        val method = l.javaClass.methods.firstOrNull {
            it.name == "execute" && it.parameterTypes.size == 3 && it.parameterTypes[0] == reqCls && it.parameterTypes[2] == Function3::class.java
        } ?: throw IllegalStateException("yt-dlp execute not found")
        val cb: Function3<Float, Long, String, Unit> = { p, eta, line -> progress?.invoke(p, eta, line) }
        return try {
            val resp = method.invoke(l, req, pid, cb)!!
            val c = resp.javaClass
            Result(c.getMethod("getExitCode").invoke(resp) as Int, c.getMethod("getOut").invoke(resp) as String, c.getMethod("getErr").invoke(resp) as String, false)
        } catch (e: Throwable) {
            val t = unwrap(e)
            if (t.javaClass.simpleName.contains("Cancel")) Result(-1, "", "cancelled", true)
            else Result(-1, "", t.message ?: t.javaClass.simpleName, false)
        }
    }

    private fun shortError(err: String): String {
        val line = err.lineSequence().filter { it.contains("ERROR") }.lastOrNull() ?: err.lineSequence().lastOrNull { it.isNotBlank() } ?: "failed"
        return line.replace("ERROR: ", "").replace(Regex("\\s*(Use --cookies|See  https?://|Also see).*$"), "").take(300)
    }

    fun info(url: String, done: (Info?, String?) -> Unit) {
        Utilities.globalQueue.postRunnable {
            val result = try {
                ensure()
                var r = run(request(url, listOf("--dump-single-json" to null, "--flat-playlist" to null, "--no-playlist" to null, "--no-warnings" to null)), null, null)
                if (r.code != 0 && !r.cancelled) {
                    update(true)
                    r = run(request(url, listOf("--dump-single-json" to null, "--flat-playlist" to null, "--no-playlist" to null, "--no-warnings" to null)), null, null)
                }
                if (r.code != 0) null to shortError(r.err) else parse(url, r.out) to null
            } catch (e: Throwable) {
                FileLog.e(unwrap(e))
                null to (unwrap(e).message ?: "yt-dlp unavailable")
            }
            AndroidUtilities.runOnUIThread { done(result.first, result.second) }
        }
    }

    private fun parse(url: String, out: String): Info {
        val d = JSONObject(out.substring(out.indexOf('{')))
        val playlist = d.optString("_type") == "playlist"
        val heights = ArrayList<Pair<Int, Long>>()
        val dur = d.optDouble("duration", 0.0)
        if (playlist) {
            listOf(1080, 720, 480, 360).forEach { heights.add(it to 0L) }
        } else {
            val fmts = d.optJSONArray("formats")
            val hs = ArrayList<Int>()
            var audio = 0L
            if (fmts != null) for (i in 0 until fmts.length()) {
                val f = fmts.getJSONObject(i)
                val size = f.optLong("filesize", f.optLong("filesize_approx", ((f.optDouble("tbr", 0.0)) * 125 * dur).toLong()))
                if (f.optString("vcodec") in listOf("", "none", "null")) { if (f.optString("acodec") !in listOf("", "none", "null")) audio = maxOf(audio, size); continue }
                val h = f.optInt("height", 0)
                if (h > 0) hs.add(h)
            }
            val top = hs.maxOrNull() ?: 0
            for (std in intArrayOf(2160, 1440, 1080, 720, 480, 360, 240)) {
                val near = hs.any { it >= std * 0.85 && it <= std * 1.15 }
                if (near || (top > 0 && heights.isEmpty() && std <= top)) {
                    var best = 0L
                    if (fmts != null) for (i in 0 until fmts.length()) {
                        val f = fmts.getJSONObject(i)
                        val h = f.optInt("height", 0)
                        if (h in 1..(std * 115 / 100) && f.optString("vcodec") !in listOf("", "none", "null")) {
                            best = maxOf(best, f.optLong("filesize", f.optLong("filesize_approx", ((f.optDouble("tbr", 0.0)) * 125 * dur).toLong())))
                        }
                    }
                    heights.add(std to if (best > 0) best + audio else 0L)
                }
            }
        }
        val thumb = d.optString("thumbnail").takeIf { it.startsWith("http") }
            ?: d.optJSONArray("thumbnails")?.let { a -> if (a.length() > 0) a.getJSONObject(a.length() - 1).optString("url") else null }
        return Info(url, d.optString("title"), d.optString("uploader", d.optString("channel")), dur.toInt(), thumb, heights.take(6),
            if (playlist) d.optInt("playlist_count", d.optJSONArray("entries")?.length() ?: 0) else 0)
    }

    fun cancel(id: String): Boolean {
        val job = jobs[id] ?: return false
        job.cancelled = true
        runCatching { lib().let { l -> l.javaClass.getMethod("destroyProcessById", String::class.java).invoke(l, id) } }
        return true
    }

    fun isLocal(id: String) = jobs.containsKey(id)

    fun download(account: Int, url: String, choice: String, opts: JSONObject, target: Long, targetTitle: String) {
        val id = java.util.UUID.randomUUID().toString().replace("-", "").take(12)
        val request = UploaderStore.Request(id, url, target, targetTitle, UploaderHelper.STATUS_RUNNING, System.currentTimeMillis(), kind = "phone", opts = opts.toString())
        UploaderStore.save(UploaderStore.requests().apply { add(0, request) })
        val job = Job(id, 7300 + (id.hashCode() and 0x3FF))
        jobs[id] = job
        registerReceiver()
        notifyProgress(job, LocaleController.getString(R.string.InuYtPreparing), -1, null)
        Utilities.globalQueue.postRunnable {
            val dir = File(ctx.cacheDir, "wwgtr_yt/$id").apply { mkdirs() }
            var error: String? = null
            try {
                ensure()
                cleanupOld()
                var r = run(request(url, options(choice, opts, dir)), id) { p, eta, _ ->
                    if (!job.cancelled) notifyProgress(job, LocaleController.getString(R.string.InuYtDownloading), p.toInt().coerceIn(0, 100), if (eta > 0) eta else null)
                }
                if (r.code != 0 && !r.cancelled && !job.cancelled) {
                    update(true)
                    r = run(request(url, options(choice, opts, dir)), id) { p, eta, _ ->
                        if (!job.cancelled) notifyProgress(job, LocaleController.getString(R.string.InuYtDownloading), p.toInt().coerceIn(0, 100), if (eta > 0) eta else null)
                    }
                }
                if (job.cancelled || r.cancelled) error = "cancelled"
                else if (r.code != 0) error = shortError(r.err)
                else {
                    val files = dir.listFiles()?.filter { it.isFile && !it.name.startsWith(".") && !it.name.endsWith(".part") && it.length() > 0 }?.sortedBy { it.name }.orEmpty()
                    if (files.isEmpty()) error = "nothing was downloaded"
                    else AndroidUtilities.runOnUIThread { files.forEach { send(account, it, choice, target) } }
                }
            } catch (e: Throwable) {
                FileLog.e(unwrap(e))
                error = unwrap(e).message ?: "failed"
            }
            jobs.remove(id)
            UploaderStore.update(id) {
                it.status = if (error == null) UploaderHelper.STATUS_DONE else UploaderHelper.STATUS_FAILED
                it.reason = error
            }
            UploaderHelper.notifyUiPublic()
            finishNotify(job, error)
        }
    }

    private fun options(choice: String, opts: JSONObject, dir: File): List<Pair<String, String?>> {
        val o = ArrayList<Pair<String, String?>>()
        o += "--no-warnings" to null
        o += "--no-mtime" to null
        o += "--embed-metadata" to null
        o += "--embed-chapters" to null
        o += "--concurrent-fragments" to "8"
        o += "--retries" to "5"
        o += "-o" to File(dir, "%(playlist_index&{} - |)s%(title).90B.%(ext)s").absolutePath
        o += if (opts.optBoolean("playlist")) "--yes-playlist" to null else "--no-playlist" to null
        opts.optString("items").takeIf { it.isNotBlank() }?.let { o += "--playlist-items" to it }
        if (opts.optBoolean("sponsor")) o += "--sponsorblock-remove" to "sponsor,selfpromo,intro,outro,interaction,preview"
        opts.optString("clip").takeIf { it.isNotBlank() }?.let { o += "--download-sections" to "*$it"; o += "--force-keyframes-at-cuts" to null }
        val langs = opts.optString("langs").ifBlank { "ar.*,en.*" }
        when {
            choice.startsWith("v") && choice.drop(1).toIntOrNull() != null -> {
                val h = choice.drop(1)
                o += "-f" to "bv*[height<=$h]+ba/b[height<=$h]/bv*+ba/b"
                o += "-S" to "vcodec:h264,res,acodec:m4a"
                o += "--merge-output-format" to "mp4"
                o += "--embed-thumbnail" to null
            }
            choice == "best" -> {
                o += "-f" to "bv*+ba/b"
                o += "-S" to "res,fps,vcodec:h264,acodec:m4a"
                o += "--merge-output-format" to "mp4"
                o += "--embed-thumbnail" to null
            }
            choice == "voice" -> {
                o += "-f" to "ba/b"; o += "-x" to null; o += "--audio-format" to "opus"
                o += "--postprocessor-args" to "ExtractAudio:-ac 1 -b:a 64k -ar 48000"
            }
            choice in setOf("mp3", "m4a", "flac", "afile") -> {
                o += "-f" to "ba/b"; o += "-x" to null
                o += "--audio-format" to if (choice == "afile") "mp3" else choice
                o += "--audio-quality" to "0"
                o += "--embed-thumbnail" to null
            }
            choice == "thumb" -> { o += "--skip-download" to null; o += "--write-thumbnail" to null; o += "--convert-thumbnails" to "jpg" }
            choice == "subs" -> {
                o += "--skip-download" to null; o += "--write-subs" to null; o += "--write-auto-subs" to null
                o += "--sub-langs" to langs; o += "--convert-subs" to "srt"
            }
        }
        if (opts.optBoolean("subs") && (choice.startsWith("v") || choice == "best")) {
            o += "--write-subs" to null; o += "--write-auto-subs" to null; o += "--sub-langs" to langs; o += "--embed-subs" to null
        }
        return o
    }

    private fun send(account: Int, file: File, choice: String, target: Long) {
        val path = file.absolutePath
        val ext = file.extension.lowercase()
        val acc = AccountInstance.getInstance(account)
        try {
            when {
                choice == "voice" && ext in setOf("opus", "ogg") -> sendVoice(account, file, target)
                choice != "afile" && ext in setOf("mp4", "mkv", "webm", "mov", "m4v") ->
                    SendMessagesHelper.prepareSendingVideo(acc, path, SendMessagesHelper.inu_originalVideoInfo(path), null, null, target, null, null, null, null, null, 0, null, true, 0, 0, false, false, null, SendMessageChatArguments.EMPTY, 0, 0)
                else -> SendMessagesHelper.prepareSendingDocument(acc, path, path, null, null, null, target, null, null, null, null, null, true, 0, null, SendMessageChatArguments.EMPTY, false)
            }
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    private fun sendVoice(account: Int, file: File, target: Long) {
        val seconds = runCatching {
            MediaMetadataRetriever().run {
                setDataSource(file.absolutePath)
                val ms = extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                release()
                ms / 1000.0
            }
        }.getOrDefault(0.0)
        val doc = TLRPC.TL_document()
        doc.file_reference = ByteArray(0)
        doc.dc_id = Int.MIN_VALUE
        doc.id = SharedConfig.getLastLocalId().toLong()
        doc.user_id = UserConfig.getInstance(account).clientUserId
        doc.mime_type = "audio/ogg"
        doc.date = ConnectionsManager.getInstance(account).currentTime
        doc.size = file.length()
        val attr = TLRPC.TL_documentAttributeAudio()
        attr.voice = true
        attr.waveform = runCatching { MediaController.getWaveform(file.absolutePath) }.getOrNull()
        if (attr.waveform != null) attr.flags = attr.flags or 4
        attr.duration = seconds
        doc.attributes.add(attr)
        SharedConfig.saveConfig()
        SendMessagesHelper.getInstance(account).sendMessage(
            SendMessagesHelper.SendMessageParams.of(doc, null, file.absolutePath, target, null, null, null, null, null, null, true, 0, 0, 0, null, null, false)
        )
    }

    private fun cleanupOld() {
        val root = File(ctx.cacheDir, "wwgtr_yt")
        val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        root.listFiles()?.forEach { d -> if (d.isDirectory && d.lastModified() < cutoff && !jobs.containsKey(d.name)) d.deleteRecursively() }
    }

    // ---- notification with a cancel action

    private fun registerReceiver() {
        if (receiverOn) return
        receiverOn = true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                intent.getStringExtra("id")?.let { cancel(it) }
            }
        }
        val filter = IntentFilter(ACTION_CANCEL)
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else ctx.registerReceiver(receiver, filter)
    }

    private fun manager(): NotificationManager {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, LocaleController.getString(R.string.InuYtChannel), NotificationManager.IMPORTANCE_LOW))
        }
        return nm
    }

    private fun notifyProgress(job: Job, title: String, percent: Int, etaSec: Long?) {
        runCatching {
            val cancel = PendingIntent.getBroadcast(ctx, job.notifyId, Intent(ACTION_CANCEL).setPackage(ctx.packageName).putExtra("id", job.id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val b = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.notification)
                .setContentTitle(title)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(0, LocaleController.getString(R.string.Cancel), cancel)
            if (percent < 0) b.setProgress(0, 0, true) else {
                b.setProgress(100, percent, false)
                b.setContentText("$percent%" + (etaSec?.let { "  ·  " + AndroidUtilities.formatShortDuration(it.toInt()) } ?: ""))
            }
            manager().notify(job.notifyId, b.build())
        }
    }

    private fun finishNotify(job: Job, error: String?) {
        runCatching {
            if (error == "cancelled") { manager().cancel(job.notifyId); return }
            val b = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.notification)
                .setContentTitle(LocaleController.getString(if (error == null) R.string.InuYtDone else R.string.InuYtFailed))
                .setAutoCancel(true)
            if (error != null) b.setContentText(error).setStyle(NotificationCompat.BigTextStyle().bigText(error))
            manager().notify(job.notifyId, b.build())
        }
    }
}
