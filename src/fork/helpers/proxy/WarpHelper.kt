package desu.inugram.helpers.proxy

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.HandlerThread
import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// entiny: cloudflare warp run inside the app; the tunnel is a gomobile library that serves socks5 on 127.0.0.1 and telegram is pointed at it, so no system vpn or user proxy is involved
object WarpHelper {
    enum class Status { OFF, UNAVAILABLE, REGISTERING, SCANNING, CONNECTED, FAILED }

    private const val PEER_KEY = "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo="
    private const val REG_URL = "https://api.cloudflareclient.com/v0a2158/reg"
    private const val HANDSHAKE_WAIT_MS = 3_000L
    private const val PROBE_TIMEOUT_MS = 2_500L
    private const val STALE_HANDSHAKE_SEC = 200L
    private const val JUNK_PACKETS = 4

    // entiny: the published warp entry addresses and the udp ports warp answers on; the scanner tries them until one completes a handshake
    private val HOSTS = listOf("162.159.192.1", "162.159.193.1", "162.159.195.1", "188.114.96.1", "188.114.97.1", "188.114.98.1", "188.114.99.1", "162.159.192.10", "162.159.193.10", "162.159.204.1")
    private val PORTS = listOf(2408, 500, 1701, 4500, 854, 859, 878, 894, 908, 928, 942, 955, 968, 987, 1002, 1074, 1387, 2371, 3138, 3476, 4198, 5279, 7103, 8319, 8854)

    private val prefs by lazy { InuPrefs.of("inugram_warp") }
    private val thread by lazy { HandlerThread("inu-warp").apply { start() } }
    private val handler by lazy { Handler(thread.looper) }
    private val methods = HashMap<String, Method>()

    @Volatile var status = Status.OFF
        private set
    @Volatile private var active = false
    @Volatile private var port = 0
    @Volatile private var startedBySmart = false
    @Volatile private var stuckSince = 0L
    @Volatile private var smartTried = false
    @Volatile private var lastError: String? = null
    @Volatile var connectedAt = 0L
        private set
    @Volatile var probeMs = -1L
        private set
    @Volatile var lastProbe: List<Pair<String, Long>> = emptyList()
        private set
    private var watching = false

    // ---- library access

    fun isAvailable(): Boolean = try {
        Class.forName("inuwarp.Inuwarp")
        true
    } catch (_: Throwable) {
        false
    }

    private fun call(name: String, vararg args: Any?): Any? {
        val method = methods.getOrPut(name) {
            Class.forName("inuwarp.Inuwarp").methods.first { it.name == name && it.parameterTypes.size == args.size }
        }
        return try {
            method.invoke(null, *args)
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }
    }

    // ---- state used by the proxy hooks

    @JvmStatic
    fun isActive(): Boolean = active && port > 0

    @JvmStatic
    fun port(): Int = port

    @JvmStatic
    fun user(): String = credential("socks_user")

    @JvmStatic
    fun password(): String = credential("socks_pass")

    private fun credential(key: String): String {
        prefs.getString(key, null)?.let { return it }
        val bytes = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val value = bytes.joinToString("") { "%02x".format(it) }
        prefs.edit().putString(key, value).apply()
        return value
    }

    fun endpoint(): String? = prefs.getString("endpoint", null)

    fun statusText(): String = when (status) {
        Status.OFF -> LocaleController.getString(R.string.InuWarpStatusOff)
        Status.UNAVAILABLE -> LocaleController.getString(R.string.InuWarpStatusUnavailable)
        Status.REGISTERING -> LocaleController.getString(R.string.InuWarpStatusRegistering)
        Status.SCANNING -> LocaleController.getString(R.string.InuWarpStatusScanning)
        Status.CONNECTED -> LocaleController.formatString(R.string.InuWarpStatusConnected, endpoint() ?: "")
        Status.FAILED -> LocaleController.getString(R.string.InuWarpStatusFailed) + (lastError?.let { " ($it)" } ?: "")
    }

    // ---- account

    private fun hasAccount(): Boolean = prefs.getString("priv", null) != null && prefs.getString("v4", null) != null

    private fun register(): Boolean {
        status = Status.REGISTERING
        notifyUi()
        return try {
            val pair = (call("newKeyPair") as String).split("|")
            val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
            val body = JSONObject()
                .put("install_id", "")
                .put("fcm_token", "")
                .put("tos", iso)
                .put("key", pair[1])
                .put("type", "Android")
                .put("model", "PC")
                .put("locale", "en_US")
                .put("warp_enabled", true)
            val response = JSONObject(post(REG_URL, body.toString(), null))
            val config = response.getJSONObject("config")
            val addresses = config.getJSONObject("interface").getJSONObject("addresses")
            val peer = config.getJSONArray("peers").optJSONObject(0)
            prefs.edit()
                .putString("priv", pair[0])
                .putString("v4", addresses.optString("v4"))
                .putString("v6", addresses.optString("v6"))
                .putString("peer", peer?.optString("public_key")?.takeIf { it.isNotEmpty() } ?: PEER_KEY)
                .putString("id", response.optString("id"))
                .putString("token", response.optString("token"))
                .putString("client_id", config.optString("client_id"))
                .putString("account", response.optJSONObject("account")?.toString())
                .apply()
            true
        } catch (e: Throwable) {
            FileLog.e(e)
            lastError = e.javaClass.simpleName
            false
        }
    }

    // entiny: Proxy.NO_PROXY keeps the leak guard's selector from blackholing the registration call
    private fun post(url: String, json: String, token: String?): String = request("POST", url, json, token)

    private fun request(method: String, url: String, json: String?, token: String?): String {
        val conn = URL(url).openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.doOutput = json != null
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            conn.setRequestProperty("User-Agent", "okhttp/3.12.1")
            conn.setRequestProperty("CF-Client-Version", "a-6.10-2158")
            if (token != null) conn.setRequestProperty("Authorization", "Bearer $token")
            if (json != null) conn.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            return text
        } finally {
            conn.disconnect()
        }
    }

    fun resetAccount() {
        handler.post {
            stopNow()
            prefs.edit().remove("priv").remove("v4").remove("v6").remove("peer").remove("id").remove("token").remove("endpoint").remove("jc").remove("client_id").remove("account").apply()
            if (shouldRun()) startNow(false)
        }
    }

    // ---- tunnel

    private fun candidates(): List<String> {
        val saved = endpoint()
        val all = ArrayList<String>()
        if (saved != null) all.add(saved)
        val shuffledHosts = HOSTS.shuffled()
        val shuffledPorts = PORTS.shuffled()
        all.add("162.159.192.1:2408")
        for (i in 0 until 30) all.add(shuffledHosts[i % shuffledHosts.size] + ":" + shuffledPorts[(i * 7) % shuffledPorts.size])
        return all.distinct()
    }

    private fun junkOptions(): List<Int> = when (InuConfig.WARP_MODE.value) {
        1 -> listOf(0)
        2 -> listOf(JUNK_PACKETS)
        else -> {
            val savedJc = prefs.getInt("jc", -1)
            if (savedJc >= 0) listOf(savedJc, if (savedJc == 0) JUNK_PACKETS else 0) else listOf(0, JUNK_PACKETS)
        }
    }

    private fun startNow(smart: Boolean): Boolean {
        if (active) return true
        if (!isAvailable()) {
            status = Status.UNAVAILABLE
            notifyUi()
            return false
        }
        if (!hasAccount() && !register()) {
            status = Status.FAILED
            notifyUi()
            return false
        }
        status = Status.SCANNING
        notifyUi()
        val priv = prefs.getString("priv", "")!!
        val v4 = prefs.getString("v4", "")!!
        val v6 = prefs.getString("v6", "")!!
        val peer = prefs.getString("peer", PEER_KEY)!!
        // entiny: the last good endpoint is tried first; otherwise every candidate is probed at once and the fastest handshakes are used in order
        for (jc in junkOptions()) {
            endpoint()?.let { saved -> if (tryEndpoint(saved, jc, smart, priv, peer, v4, v6)) return true }
            if (!shouldRun() && !smart) return false
            val ranked = probe(priv, peer, v4, v6, candidates(), jc)
            lastProbe = ranked
            for ((endpoint, ms) in ranked.take(5)) {
                if (!shouldRun() && !smart) return false
                if (tryEndpoint(endpoint, jc, smart, priv, peer, v4, v6)) {
                    probeMs = ms
                    return true
                }
            }
            if (ranked.isEmpty()) {
                for (endpoint in candidates().take(8)) {
                    if (!shouldRun() && !smart) return false
                    if (tryEndpoint(endpoint, jc, smart, priv, peer, v4, v6)) return true
                }
            }
        }
        status = Status.FAILED
        notifyUi()
        return false
    }

    private fun probe(priv: String, peer: String, v4: String, v6: String, endpoints: List<String>, jc: Int): List<Pair<String, Long>> = try {
        val raw = call("probe", priv, peer, v4, v6, endpoints.joinToString(","), PROBE_TIMEOUT_MS, jc.toLong()) as? String
        raw.orEmpty().split(';').mapNotNull { part ->
            val bits = part.split('|')
            if (bits.size == 2) bits[0] to (bits[1].toLongOrNull() ?: 9_999L) else null
        }
    } catch (e: Throwable) {
        FileLog.e(e)
        emptyList()
    }

    private fun tryEndpoint(endpoint: String, jc: Int, smart: Boolean, priv: String, peer: String, v4: String, v6: String): Boolean {
        try {
            val since = System.currentTimeMillis() / 1000 - 1
            val began = System.currentTimeMillis()
            val bound = (call("start", priv, peer, v4, v6, endpoint, port.toLong(), user(), password(), jc.toLong()) as Number).toInt()
            val deadline = began + HANDSHAKE_WAIT_MS
            while (System.currentTimeMillis() < deadline) {
                if ((call("lastHandshake") as Number).toLong() >= since) {
                    port = bound
                    active = true
                    startedBySmart = smart
                    connectedAt = System.currentTimeMillis()
                    if (probeMs < 0) probeMs = connectedAt - began
                    prefs.edit().putString("endpoint", endpoint).putInt("jc", jc).apply()
                    status = Status.CONNECTED
                    lastError = null
                    applyProxy()
                    return true
                }
                Thread.sleep(50)
            }
            call("stop")
        } catch (e: Throwable) {
            FileLog.e(e)
            lastError = e.message?.take(60) ?: e.javaClass.simpleName
            runCatching { call("stop") }
        }
        return false
    }

    private fun stopNow() {
        val was = active
        active = false
        startedBySmart = false
        connectedAt = 0L
        probeMs = -1L
        if (isAvailable()) runCatching { call("stop") }
        status = Status.OFF
        if (was) applyProxy() else notifyUi()
    }

    private fun applyProxy() {
        AndroidUtilities.runOnUIThread {
            CensorshipHelper.reapplyProxy()
            notifyUi()
        }
    }

    private fun notifyUi() {
        AndroidUtilities.runOnUIThread {
            org.telegram.messenger.NotificationCenter.getGlobalInstance().postNotificationName(org.telegram.messenger.NotificationCenter.proxySettingsChanged)
        }
    }

    // ---- control

    private fun shouldRun(): Boolean = InuConfig.WARP_ENABLED.value || startedBySmart

    @JvmStatic
    fun init() {
        if (InuConfig.WARP_ENABLED.value) handler.post { startNow(false) }
        if (!watching) {
            watching = true
            handler.postDelayed(watchdog, 5_000)
        }
    }

    fun onSettingsChanged() {
        handler.post {
            if (InuConfig.WARP_ENABLED.value) {
                if (!active) startNow(false)
            } else if (active && !(InuConfig.SMART_CONNECT.value && startedBySmart)) {
                stopNow()
            }
        }
    }

    fun rescan() {
        handler.post {
            prefs.edit().remove("endpoint").remove("jc").apply()
            probeMs = -1L
            val smart = startedBySmart
            stopNow()
            startedBySmart = smart
            startNow(smart || !InuConfig.WARP_ENABLED.value)
        }
    }

    private fun online(): Boolean = try {
        val cm = ApplicationLoader.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (_: Throwable) {
        true
    }

    private fun connected(): Boolean {
        val state = ConnectionsManager.getInstance(UserConfig.selectedAccount).connectionState
        return state == ConnectionsManager.ConnectionStateConnected || state == ConnectionsManager.ConnectionStateUpdating
    }

    // entiny: every few seconds: keep a forced tunnel alive, and when smart connect is on and telegram has been stuck connecting while the network is up, bring warp in
    private val watchdog = object : Runnable {
        override fun run() {
            try {
                tick()
            } catch (e: Throwable) {
                FileLog.e(e)
            }
            // entiny: a stable connection is checked every 20 seconds to save battery, otherwise every 5
            handler.postDelayed(this, if (connected() && (active || !InuConfig.WARP_ENABLED.value)) 20_000 else 3_000)
        }
    }

    // entiny: another vpn on the phone already routes traffic, smart connect stays out of its way
    private fun externalVpn(): Boolean = try {
        val cm = ApplicationLoader.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    } catch (_: Throwable) {
        false
    }

    // entiny: which way telegram goes out right now, shown in the proxy page
    fun routeText(): String = when {
        isActive() -> "WARP"
        CensorshipHelper.isTunnelActive() -> LocaleController.getString(R.string.InuRouteTunnel)
        org.telegram.messenger.SharedConfig.isProxyEnabled() -> LocaleController.getString(R.string.InuRouteProxy)
        externalVpn() -> LocaleController.getString(R.string.InuRouteVpn)
        else -> LocaleController.getString(R.string.InuRouteDirect)
    }

    private fun tick() {
        if (active) {
            val last = (runCatching { call("lastHandshake") }.getOrNull() as? Number)?.toLong() ?: 0L
            val now = System.currentTimeMillis() / 1000
            if (last > 0 && now - last > STALE_HANDSHAKE_SEC) {
                val smart = startedBySmart
                stopNow()
                startNow(smart)
            }
            return
        }
        if (InuConfig.WARP_ENABLED.value) {
            if (status != Status.SCANNING) startNow(false)
            return
        }
        if (!InuConfig.SMART_CONNECT.value || smartTried) return
        if (connected() || !online() || externalVpn()) {
            stuckSince = 0L
            return
        }
        val now = System.currentTimeMillis()
        if (stuckSince == 0L) stuckSince = now
        if (now - stuckSince >= 6_000L) {
            smartTried = true
            if (!startNow(true)) {
                smartTried = false
                stuckSince = System.currentTimeMillis() + 60_000L
            }
        }
    }

    // ---- details page

    class Stats(val rx: Long, val tx: Long, val handshakeSec: Long, val uptimeSec: Long, val endpoint: String, val keepalive: Int)

    fun stats(): Stats? = try {
        val raw = call("stats") as? String
        val p = raw?.takeIf { it.isNotEmpty() }?.split('|')
        if (p == null || p.size < 7) null
        else Stats(p[0].toLongOrNull() ?: 0, p[1].toLongOrNull() ?: 0, p[2].toLongOrNull() ?: 0, p[4].toLongOrNull() ?: 0, p[5], p[6].toIntOrNull() ?: 0)
    } catch (_: Throwable) {
        null
    }

    fun engine(): String = try { call("engine") as? String ?: "-" } catch (_: Throwable) { "-" }

    fun publicKey(): String? = try {
        prefs.getString("priv", null)?.let { call("publicKey", it) as? String }
    } catch (_: Throwable) {
        null
    }

    fun deviceId(): String? = prefs.getString("id", null)?.takeIf { it.isNotEmpty() }
    fun clientId(): String? = prefs.getString("client_id", null)?.takeIf { it.isNotEmpty() }
    fun addressV4(): String? = prefs.getString("v4", null)?.takeIf { it.isNotEmpty() }
    fun addressV6(): String? = prefs.getString("v6", null)?.takeIf { it.isNotEmpty() }
    fun peerKey(): String = prefs.getString("peer", PEER_KEY) ?: PEER_KEY
    fun junk(): Int = prefs.getInt("jc", 0)
    fun account(): JSONObject? = prefs.getString("account", null)?.let { runCatching { JSONObject(it) }.getOrNull() }

    // entiny: these run off the main thread; each returns null on failure so the page shows a dash
    fun ping(target: String): Long? = try { (call("ping", target, 4_000L) as Number).toLong() } catch (_: Throwable) { null }

    fun trace(): Map<String, String>? = try {
        (call("trace", 6_000L) as String).lines().mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
    } catch (_: Throwable) {
        null
    }

    fun speedTest(bytes: Long): Double? = try {
        val p = (call("speedTest", bytes, 30_000L) as String).split('|')
        val n = p[0].toDouble()
        val ms = p[1].toDouble().coerceAtLeast(1.0)
        n * 8 / 1_000_000 / (ms / 1000)
    } catch (_: Throwable) {
        null
    }

    fun refreshAccount(): JSONObject? {
        val id = deviceId() ?: return null
        val token = prefs.getString("token", null) ?: return null
        return try {
            val response = JSONObject(request("GET", "$REG_URL/$id", null, token))
            response.optJSONObject("account")?.let { prefs.edit().putString("account", it.toString()).apply() }
            response.optJSONObject("config")?.optString("client_id")?.takeIf { it.isNotEmpty() }?.let { prefs.edit().putString("client_id", it).apply() }
            response.optJSONObject("account")
        } catch (e: Throwable) {
            FileLog.e(e)
            null
        }
    }

    fun applyLicense(license: String): Boolean {
        val id = deviceId() ?: return false
        val token = prefs.getString("token", null) ?: return false
        return try {
            request("PUT", "$REG_URL/$id/account", JSONObject().put("license", license.trim()).toString(), token)
            refreshAccount()
            true
        } catch (e: Throwable) {
            FileLog.e(e)
            false
        }
    }

    fun reconnect() {
        handler.post {
            val smart = startedBySmart
            stopNow()
            startNow(smart || !InuConfig.WARP_ENABLED.value)
        }
    }

    fun runInBackground(block: () -> Unit) {
        Thread({ runCatching(block).onFailure { FileLog.e(it) } }, "inu-warp-details").start()
    }
}
