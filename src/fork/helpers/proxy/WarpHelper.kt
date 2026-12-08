package desu.inugram.helpers.proxy

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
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
    private const val STALE_HANDSHAKE_SEC = 150L
    private const val STUCK_CHECK_MS = 8_000L
    private const val MASQUE_REG_URL = "https://api.cloudflareclient.com/v0a4471/reg"
    private const val CLIENT_VERSION = "a-6.10-2158"
    private const val MASQUE_CLIENT_VERSION = "a-6.35-4471"
    private const val PROBE_TARGET = "149.154.167.51:443"
    private const val VERIFY_BYTES = 262_144L

    // entiny: the warp entry ranges; each scan picks fresh hosts inside them, plus ipv6 entries when the network has a global v6 address
    private val V4_RANGES = listOf("162.159.192.", "162.159.193.", "162.159.195.", "162.159.204.", "188.114.96.", "188.114.97.", "188.114.98.", "188.114.99.")
    private val V6_RANGES = listOf("2606:4700:d0::", "2606:4700:d1::")
    private val PORTS = listOf(2408, 500, 1701, 4500, 854, 859, 878, 894, 908, 928, 942, 955, 968, 987, 1002, 1074, 1387, 2371, 3138, 3476, 4198, 5279, 7103, 8319, 8854)
    private val MASQUE_HOSTS = listOf("162.159.198.1", "162.159.198.2")
    private val MASQUE_PORTS = listOf(443, 4443, 8443, 500, 1701, 4500, 8095)
    private val API_IPS = "162.159.137.105,162.159.138.105"
    private val MTUS = listOf(1280, 1200, 1120)

    // entiny: obfuscation profiles a stock wireguard server tolerates: junk before the handshake, and i1 signature packets shaped like a quic initial or a dns query
    const val PROFILE_PLAIN = 0
    const val PROFILE_JUNK = 1
    const val PROFILE_QUIC = 2
    const val PROFILE_DNS = 3

    private fun profileSpec(profile: Int): String {
        val r = java.util.Random()
        return when (profile) {
            PROFILE_JUNK -> "jc=4\njmin=40\njmax=70\n"
            PROFILE_QUIC -> {
                val min = 20 + r.nextInt(30)
                "jc=${3 + r.nextInt(4)}\njmin=$min\njmax=${min + 20 + r.nextInt(40)}\ni1=<b 0xc00000000108><r 8><b 0x000044d0><r 1232>\n"
            }
            PROFILE_DNS -> "jc=2\njmin=30\njmax=60\ni1=<r 2><b 0x01000001000000000000><b 0x07><rc 7><b 0x03636f6d00><b 0x00010001>\n"
            else -> ""
        }
    }

    fun profileName(profile: Int): String = when (profile) {
        PROFILE_JUNK -> LocaleController.getString(R.string.InuWarpProfileJunk)
        PROFILE_QUIC -> LocaleController.getString(R.string.InuWarpProfileQuic)
        PROFILE_DNS -> LocaleController.getString(R.string.InuWarpProfileDns)
        else -> LocaleController.getString(R.string.InuWarpModePlain)
    }

    private data class WarpMethod(val masque: Boolean, val profile: Int, val mtu: Int)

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
    @Volatile var currentMasque = false
        private set
    @Volatile var currentProfile = PROFILE_PLAIN
        private set
    @Volatile var currentMtu = 1280
        private set
    @Volatile private var failedScans = 0
    @Volatile private var keepProxy = false
    @Volatile private var tgStuckSince = 0L
    @Volatile private var deadPings = 0
    @Volatile private var lastNetwork: Network? = null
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
            val response = JSONObject(api("POST", REG_URL, body.toString(), null, CLIENT_VERSION))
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

    // entiny: the api host is often blocked or poisoned; after a direct try it is reached on its fixed addresses with the real name, then through the user's socks5 proxies
    private fun api(method: String, url: String, json: String?, token: String?, version: String): String {
        var last: Throwable? = null
        try {
            return request(method, url, json, token, version)
        } catch (e: Throwable) {
            if (e.message?.startsWith("HTTP ") == true) throw e
            last = e
        }
        if (!isAvailable()) throw last ?: IllegalStateException("offline")
        val routes = ArrayList<String>()
        routes.add("ip:$API_IPS")
        runCatching {
            for (p in org.telegram.messenger.SharedConfig.proxyList) {
                val st = p.settings ?: continue
                if (st.type != org.telegram.utils.proxy.ProxySettings.Type.SOCKS5 || st.address.isNullOrEmpty()) continue
                routes.add("socks:${st.address}:${st.port}:${st.user.orEmpty()}:${st.password.orEmpty()}")
                if (routes.size >= 6) break
            }
        }
        for (route in routes) {
            try {
                return call("fetch", method, url, json.orEmpty(), token.orEmpty(), version, route, 15_000L) as String
            } catch (e: Throwable) {
                if (e.message?.startsWith("HTTP ") == true) throw e
                last = e
            }
        }
        throw last ?: IllegalStateException("unreachable")
    }

    // entiny: Proxy.NO_PROXY keeps the leak guard's selector from blackholing the registration call
    private fun request(method: String, url: String, json: String?, token: String?, version: String = CLIENT_VERSION): String {
        val conn = URL(url).openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.doOutput = json != null
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            conn.setRequestProperty("User-Agent", "okhttp/3.12.1")
            conn.setRequestProperty("CF-Client-Version", version)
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
            clearAccount()
            if (shouldRun()) startNow(false)
        }
    }

    private fun clearAccount() {
        val e = prefs.edit()
        for (k in listOf("priv", "v4", "v6", "peer", "id", "token", "endpoint", "jc", "client_id", "account", "imported")) e.remove(k)
        for (k in prefs.all.keys) if (k.startsWith("net_")) e.remove(k)
        e.apply()
    }

    // entiny: a masque key replaces the wireguard key of its device, so masque gets a device of its own
    private fun hasMasque(): Boolean = prefs.getString("m_priv", null) != null && prefs.getString("m_peer", null) != null

    @Volatile private var masqueRegFailedAt = 0L

    private fun registerMasque(): Boolean {
        // entiny: the watchdog retries every few seconds; a failed masque sign-up waits ten minutes so the api is not hammered
        if (System.currentTimeMillis() - masqueRegFailedAt < 10 * 60_000L) return false
        status = Status.REGISTERING
        notifyUi()
        return try {
            val wg = (call("newKeyPair") as String).split("|")
            val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
            val body = JSONObject().put("key", wg[1]).put("install_id", "").put("fcm_token", "").put("tos", iso)
                .put("model", "PC").put("serial_number", "").put("os_version", "").put("key_type", "curve25519").put("tunnel_type", "wireguard").put("locale", "en_US")
            val reg = JSONObject(api("POST", MASQUE_REG_URL, body.toString(), null, MASQUE_CLIENT_VERSION))
            val id = reg.getString("id")
            val token = reg.getString("token")
            val ec = (call("newEcKeyPair") as String).split("|")
            val enroll = JSONObject().put("key", ec[1]).put("key_type", "secp256r1").put("tunnel_type", "masque")
            val res = JSONObject(api("PATCH", "$MASQUE_REG_URL/$id", enroll.toString(), token, MASQUE_CLIENT_VERSION))
            val peer = res.getJSONObject("config").getJSONArray("peers").getJSONObject(0)
            val ep = peer.optJSONObject("endpoint")
            val v4 = ep?.optString("v4")?.substringBeforeLast(':')?.takeIf { it.isNotEmpty() }
            val v6 = ep?.optString("v6")?.removePrefix("[")?.substringBeforeLast("]")?.takeIf { it.isNotEmpty() }
            prefs.edit().putString("m_priv", ec[0]).putString("m_peer", peer.getString("public_key"))
                .putString("m_v4", v4).putString("m_v6", v6).putString("m_id", id).putString("m_token", token).apply()
            true
        } catch (e: Throwable) {
            FileLog.e(e)
            lastError = "masque " + (e.message?.take(40) ?: e.javaClass.simpleName)
            masqueRegFailedAt = System.currentTimeMillis()
            false
        }
    }

    private fun masqueCandidates(): List<String> {
        val hosts = LinkedHashSet<String>()
        prefs.getString("m_v4", null)?.let { hosts.add(it) }
        hosts.addAll(MASQUE_HOSTS)
        val all = ArrayList<String>()
        prefs.getString("m_endpoint", null)?.let { all.add(it) }
        for (port in MASQUE_PORTS) for (h in hosts) all.add("$h:$port")
        if (hasIpv6()) prefs.getString("m_v6", null)?.let { v6 -> for (port in MASQUE_PORTS.take(3)) all.add("[$v6]:$port") }
        return all.distinct()
    }

    private fun startMasque(smart: Boolean, remembered: String?): Boolean {
        if (!hasMasque() && !registerMasque()) return false
        status = Status.SCANNING
        notifyUi()
        val priv = prefs.getString("m_priv", "")!!
        val peer = prefs.getString("m_peer", "")!!
        fun attempt(endpoint: String, ms: Long): Boolean = try {
            val began = System.currentTimeMillis()
            val bound = (call("startMasque", priv, peer, endpoint, port.toLong(), user(), password(), PROBE_TARGET, 8_000L) as Number).toInt()
            onConnected(bound, smart, if (ms >= 0) ms else System.currentTimeMillis() - began)
            currentMasque = true
            currentProfile = PROFILE_PLAIN
            prefs.edit().putString("m_endpoint", endpoint).apply()
            remember(WarpMethod(true, PROFILE_PLAIN, 0), endpoint)
            true
        } catch (e: Throwable) {
            FileLog.e(e)
            lastError = "masque " + (e.message?.take(50) ?: e.javaClass.simpleName)
            false
        }
        remembered?.let { if (attempt(it, -1)) return true }
        if (!shouldRun() && !smart) return false
        val ranked = try {
            (call("probeMasque", priv, peer, masqueCandidates().joinToString(","), PROBE_TARGET, 6_000L) as? String).orEmpty()
                .split(';').mapNotNull { p -> p.split('|').takeIf { it.size == 2 }?.let { it[0] to (it[1].toLongOrNull() ?: 9_999L) } }
        } catch (e: Throwable) {
            FileLog.e(e)
            emptyList()
        }
        for ((endpoint, ms) in ranked.take(3)) {
            if (!shouldRun() && !smart) return false
            if (attempt(endpoint, ms)) return true
        }
        return false
    }

    // ---- per-network memory

    // entiny: wifi is told apart by its dns and gateway, mobile by the operator code; neither needs a location permission
    private fun networkKey(): String = try {
        val ctx = ApplicationLoader.applicationContext
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork
        val caps = cm.getNetworkCapabilities(net)
        val lp = cm.getLinkProperties(net)
        when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> {
                val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE) as android.telephony.TelephonyManager
                "cell_" + (tm.networkOperator?.takeIf { it.isNotEmpty() } ?: "x")
            }
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true || caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> {
                val dns = lp?.dnsServers?.joinToString(",") { it.hostAddress.orEmpty() }.orEmpty()
                val gw = lp?.routes?.firstOrNull { it.isDefaultRoute }?.gateway?.hostAddress.orEmpty()
                "wifi_" + Integer.toHexString("$dns|$gw".hashCode())
            }
            else -> "other"
        }
    } catch (_: Throwable) {
        "other"
    }

    private fun hasIpv6(): Boolean = try {
        val cm = ApplicationLoader.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm.getLinkProperties(cm.activeNetwork)?.linkAddresses?.any {
            val a = it.address
            a is java.net.Inet6Address && !a.isLinkLocalAddress && !a.isSiteLocalAddress && !a.isLoopbackAddress
        } == true
    } catch (_: Throwable) {
        false
    }

    private fun remember(method: WarpMethod, endpoint: String) {
        val value = JSONObject().put("m", method.masque).put("p", method.profile).put("u", method.mtu).put("e", endpoint)
        prefs.edit().putString("net_" + networkKey(), value.toString()).apply()
    }

    private fun remembered(): Pair<WarpMethod, String>? = try {
        prefs.getString("net_" + networkKey(), null)?.let {
            val o = JSONObject(it)
            WarpMethod(o.getBoolean("m"), o.getInt("p"), o.getInt("u")) to o.getString("e")
        }
    } catch (_: Throwable) {
        null
    }

    fun rememberedText(): String? = remembered()?.let { (m, e) -> methodText(m.masque, m.profile, m.mtu) + " · " + e }

    fun methodText(masque: Boolean, profile: Int, mtu: Int): String =
        if (masque) "MASQUE" else profileName(profile) + " · MTU " + mtu

    fun currentMethodText(): String? = if (!isActive()) null else methodText(currentMasque, currentProfile, currentMtu)

    // ---- import and export

    // entiny: a standard wireguard config ([Interface] PrivateKey and Address, [Peer] PublicKey and Endpoint) replaces the registered account, for networks where the api itself is blocked
    fun importConfig(text: String): Boolean {
        val values = HashMap<String, String>()
        for (raw in text.lines()) {
            val line = raw.substringBefore('#').trim()
            val i = line.indexOf('=')
            if (i <= 0) continue
            val key = line.substring(0, i).trim().lowercase()
            val value = line.substring(i + 1).trim()
            if (key == "address") values[key] = (values[key]?.let { "$it," } ?: "") + value else values[key] = value
        }
        val priv = values["privatekey"] ?: return false
        val peer = values["publickey"] ?: return false
        val addresses = values["address"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: return false
        val v4 = addresses.firstOrNull { !it.contains(':') }
        val v6 = addresses.firstOrNull { it.contains(':') }
        if (v4 == null && v6 == null) return false
        if (isAvailable() && runCatching { call("publicKey", priv) }.isFailure) return false
        handler.post {
            stopNow()
            clearAccount()
            prefs.edit().putString("priv", priv).putString("peer", peer).putString("v4", v4.orEmpty()).putString("v6", v6.orEmpty())
                .putString("endpoint", values["endpoint"]).putBoolean("imported", true).apply()
            if (shouldRun()) startNow(false)
        }
        return true
    }

    fun exportConfig(): String? {
        val priv = prefs.getString("priv", null) ?: return null
        val address = listOfNotNull(addressV4()?.let { if (it.contains('/')) it else "$it/32" }, addressV6()?.let { if (it.contains('/')) it else "$it/128" }).joinToString(", ")
        return "[Interface]\nPrivateKey = $priv\nAddress = $address\nDNS = 1.1.1.1\nMTU = $currentMtu\n\n[Peer]\nPublicKey = ${peerKey()}\nAllowedIPs = 0.0.0.0/0, ::/0\nEndpoint = ${endpoint() ?: "162.159.192.1:2408"}\n"
    }

    fun isImported(): Boolean = prefs.getBoolean("imported", false)

    // ---- tunnel

    private fun candidates(): List<String> {
        val r = java.util.Random()
        val all = ArrayList<String>()
        endpoint()?.let { all.add(it) }
        all.add("162.159.192.1:2408")
        val ports = PORTS.shuffled()
        for (i in 0 until 40) {
            val range = V4_RANGES[i % V4_RANGES.size]
            all.add(range + (1 + r.nextInt(254)) + ":" + ports[(i * 7) % ports.size])
        }
        if (hasIpv6()) {
            for (i in 0 until 8) {
                val host = V6_RANGES[i % V6_RANGES.size] + Integer.toHexString(1 + r.nextInt(0xfffe))
                all.add("[$host]:" + ports[(i * 5) % ports.size])
            }
        }
        return all.distinct()
    }

    private fun methods(): List<WarpMethod> {
        val awg = engine() == "amneziawg"
        val mode = InuConfig.WARP_MODE.value
        val wg = when (mode) {
            1 -> listOf(PROFILE_PLAIN)
            2 -> if (awg) listOf(PROFILE_QUIC, PROFILE_JUNK, PROFILE_DNS) else listOf(PROFILE_PLAIN)
            3 -> emptyList()
            else -> if (awg) listOf(PROFILE_PLAIN, PROFILE_QUIC, PROFILE_JUNK, PROFILE_DNS) else listOf(PROFILE_PLAIN)
        }
        val list = ArrayList<WarpMethod>()
        // entiny: inside another vpn the packets carry its headers too, so the tunnel starts one mtu step lower
        val firstMtu = if (externalVpn()) MTUS[1] else MTUS[0]
        wg.forEach { list.add(WarpMethod(false, it, firstMtu)) }
        if (mode == 0 || mode == 3) list.add(WarpMethod(true, PROFILE_PLAIN, 0))
        return list
    }

    private fun startNow(smart: Boolean): Boolean {
        if (active) return true
        if (!isAvailable()) {
            status = Status.UNAVAILABLE
            notifyUi()
            return false
        }
        val order = methods()
        // entiny: the method and endpoint that last worked on this network go first, so a known network connects without a scan
        remembered()?.let { (method, ep) ->
            if (order.any { it.masque == method.masque && it.profile == method.profile }) {
                status = Status.SCANNING
                notifyUi()
                val ok = if (method.masque) startMasque(smart, ep) else hasAccount() && tryEndpoint(ep, method, smart, verified = true)
                if (ok) return finish(true)
            }
        }
        for (method in order) {
            if (!shouldRun() && !smart) return false
            val ok = if (method.masque) startMasque(smart, null) else scanWireguard(method, smart)
            if (ok) return finish(true)
        }
        if (++failedScans >= 2 && !isImported() && accountGone()) {
            failedScans = 0
            clearAccount()
            if (register() && order.any { !it.masque }) {
                for (method in order.filter { !it.masque }) if (scanWireguard(method, smart)) return finish(true)
            }
        }
        return finish(false)
    }

    private fun finish(ok: Boolean): Boolean {
        if (ok) {
            failedScans = 0
            return true
        }
        status = Status.FAILED
        notifyUi()
        return false
    }

    // entiny: an account cloudflare deleted or banned answers 401, 403 or 404; only then is a new one registered
    private fun accountGone(): Boolean {
        val id = deviceId() ?: return false
        val token = prefs.getString("token", null) ?: return false
        return try {
            api("GET", "$REG_URL/$id", null, token, CLIENT_VERSION)
            false
        } catch (e: Throwable) {
            val m = e.message.orEmpty()
            m == "HTTP 401" || m == "HTTP 403" || m == "HTTP 404"
        }
    }

    private fun scanWireguard(method: WarpMethod, smart: Boolean): Boolean {
        if (!hasAccount() && !register()) return false
        status = Status.SCANNING
        notifyUi()
        endpoint()?.let { saved -> if (tryEndpoint(saved, method, smart)) return true }
        if (!shouldRun() && !smart) return false
        val ranked = probe(candidates(), method)
        lastProbe = ranked
        for ((endpoint, ms) in ranked.take(5)) {
            if (!shouldRun() && !smart) return false
            if (tryEndpoint(endpoint, method, smart)) {
                probeMs = ms
                return true
            }
        }
        if (ranked.isEmpty()) {
            for (endpoint in candidates().take(6)) {
                if (!shouldRun() && !smart) return false
                if (tryEndpoint(endpoint, method, smart)) return true
            }
        }
        return false
    }

    private fun probe(endpoints: List<String>, method: WarpMethod): List<Pair<String, Long>> = try {
        val raw = call(
            "probeEx", prefs.getString("priv", "")!!, peerKey(), prefs.getString("v4", "")!!, prefs.getString("v6", "")!!,
            endpoints.joinToString(","), PROBE_TIMEOUT_MS, profileSpec(method.profile), method.mtu.toLong(),
        ) as? String
        raw.orEmpty().split(';').mapNotNull { part ->
            val bits = part.split('|')
            if (bits.size == 2) bits[0] to (bits[1].toLongOrNull() ?: 9_999L) else null
        }
    } catch (e: Throwable) {
        FileLog.e(e)
        emptyList()
    }

    private fun startWireguard(endpoint: String, method: WarpMethod, smart: Boolean): Boolean {
        try {
            val since = System.currentTimeMillis() / 1000 - 1
            val began = System.currentTimeMillis()
            val bound = (call(
                "startEx", prefs.getString("priv", "")!!, peerKey(), prefs.getString("v4", "")!!, prefs.getString("v6", "")!!,
                endpoint, port.toLong(), user(), password(), profileSpec(method.profile), method.mtu.toLong(),
            ) as Number).toInt()
            val deadline = began + HANDSHAKE_WAIT_MS
            while (System.currentTimeMillis() < deadline) {
                if ((call("lastHandshake") as Number).toLong() >= since) {
                    onConnected(bound, smart, System.currentTimeMillis() - began)
                    currentMasque = false
                    currentProfile = method.profile
                    currentMtu = method.mtu
                    prefs.edit().putString("endpoint", endpoint).putInt("jc", if (method.profile == PROFILE_PLAIN) 0 else 1).apply()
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

    // entiny: a handshake proves little when the path drops large packets, so a short download through the tunnel picks the mtu; smaller ones are tried until data flows
    private fun tryEndpoint(endpoint: String, method: WarpMethod, smart: Boolean, verified: Boolean = false): Boolean {
        if (verified) {
            if (!startWireguard(endpoint, method, smart)) return false
            remember(method, endpoint)
            return true
        }
        for (mtu in MTUS.filter { it <= method.mtu }) {
            val m = method.copy(mtu = mtu)
            if (!startWireguard(endpoint, m, smart)) return false
            if (transferWorks()) {
                remember(m, endpoint)
                return true
            }
            active = false
            runCatching { call("stop") }
        }
        // entiny: no mtu carried data, maybe the test host is what fails; the smallest mtu still beats no tunnel, but it is not remembered
        return startWireguard(endpoint, method.copy(mtu = MTUS.last()), smart)
    }

    private fun transferWorks(): Boolean = try {
        val p = (call("speedTest", VERIFY_BYTES, 8_000L) as String).split('|')
        (p[0].toLongOrNull() ?: 0L) >= VERIFY_BYTES / 4
    } catch (_: Throwable) {
        false
    }

    private fun onConnected(bound: Int, smart: Boolean, ms: Long) {
        port = bound
        active = true
        startedBySmart = smart
        connectedAt = System.currentTimeMillis()
        if (probeMs < 0) probeMs = ms
        status = Status.CONNECTED
        lastError = null
        applyProxy()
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
        if (keepProxy) {
            notifyUi()
            return
        }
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

    // entiny: a restart that keeps telegram pointed at the same local port, so its sockets just reconnect instead of the proxy settings flipping to direct and back
    private fun softRestart() {
        if (!active) return
        val smart = startedBySmart
        val oldPort = port
        keepProxy = true
        active = false
        val ok = try {
            startNow(smart)
        } finally {
            keepProxy = false
        }
        deadPings = 0
        tgStuckSince = 0L
        if (ok && port == oldPort) notifyUi() else applyProxy()
    }

    // entiny: a switch between wifi, mobile data or a vpn leaves the tunnel's udp socket on the old network; rebinding moves it without a new handshake scan
    private fun onNetworkChanged() {
        if (!active) return
        runCatching { call("rebind") }
        handler.postDelayed({
            if (active && !tunnelAlive()) softRestart()
        }, 2_500L)
    }

    private fun tunnelAlive(): Boolean = try {
        (call("ping", PROBE_TARGET, 4_000L) as Number).toLong() >= 0
    } catch (_: Throwable) {
        false
    }

    private fun watchNetwork() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        try {
            val cm = ApplicationLoader.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val previous = lastNetwork
                    lastNetwork = network
                    if (previous != null && previous != network) handler.post { onNetworkChanged() }
                }
            })
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    private fun shouldRun(): Boolean = InuConfig.WARP_ENABLED.value || startedBySmart

    @JvmStatic
    fun init() {
        if (InuConfig.WARP_ENABLED.value) handler.post { startNow(false) }
        if (!watching) {
            watching = true
            watchNetwork()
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
            prefs.edit().remove("endpoint").remove("jc").remove("m_endpoint").remove("net_" + networkKey()).apply()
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
                softRestart()
                return
            }
            // entiny: telegram stuck connecting while the phone is online means the tunnel may be dead before the handshake goes stale; two failed pings through it restart it
            if (connected() || !online()) {
                tgStuckSince = 0L
                deadPings = 0
                return
            }
            val t = System.currentTimeMillis()
            if (tgStuckSince == 0L) tgStuckSince = t
            if (t - tgStuckSince < STUCK_CHECK_MS) return
            if (tunnelAlive()) {
                deadPings = 0
                tgStuckSince = t
            } else if (++deadPings >= 2) {
                softRestart()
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
            if (active) {
                softRestart()
                return@post
            }
            startNow(startedBySmart || !InuConfig.WARP_ENABLED.value)
        }
    }

    fun runInBackground(block: () -> Unit) {
        Thread({ runCatching(block).onFailure { FileLog.e(it) } }, "inu-warp-details").start()
    }
}
