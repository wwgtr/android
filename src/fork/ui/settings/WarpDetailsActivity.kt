package desu.inugram.ui.settings

import android.view.View
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.proxy.WarpHelper
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import java.util.Locale

// entiny: everything the in-app warp tunnel can tell: state, live traffic and speed, endpoint and handshakes, the cloudflare exit, latency to telegram, the account and its keys
class WarpDetailsActivity : SettingsPageActivity(), NotificationCenter.NotificationCenterDelegate {
    private val values = LinkedHashMap<Int, Pair<String, String>>()
    private var lastRx = -1L
    private var lastTx = -1L
    private var lastSample = 0L
    private var downRate = 0.0
    private var upRate = 0.0
    private var trace: Map<String, String>? = null
    private var pings = LinkedHashMap<String, Long?>()
    private var speed: Double? = null
    private var speedRunning = false
    private var account = WarpHelper.account()

    private val ticker = object : Runnable {
        override fun run() {
            sample()
            listView?.adapter?.update(false)
            AndroidUtilities.runOnUIThread(this, 1_000)
        }
    }

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuWarpDetails)

    override fun onFragmentCreate(): Boolean {
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.proxySettingsChanged)
        loadRemote()
        return super.onFragmentCreate()
    }

    override fun onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.proxySettingsChanged)
        AndroidUtilities.cancelRunOnUIThread(ticker)
        super.onFragmentDestroy()
    }

    override fun onResume() {
        super.onResume()
        AndroidUtilities.cancelRunOnUIThread(ticker)
        AndroidUtilities.runOnUIThread(ticker)
    }

    override fun onPause() {
        super.onPause()
        AndroidUtilities.cancelRunOnUIThread(ticker)
    }

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        if (id == NotificationCenter.proxySettingsChanged) listView?.adapter?.update(true)
    }

    private fun loadRemote() {
        WarpHelper.runInBackground {
            val acc = WarpHelper.refreshAccount()
            AndroidUtilities.runOnUIThread { if (acc != null) account = acc; listView?.adapter?.update(true) }
        }
        if (!WarpHelper.isActive()) return
        WarpHelper.runInBackground {
            val t = WarpHelper.trace()
            AndroidUtilities.runOnUIThread { trace = t; listView?.adapter?.update(true) }
        }
        WarpHelper.runInBackground {
            val results = LinkedHashMap<String, Long?>()
            for ((name, target) in DCS) results[name] = WarpHelper.ping(target)
            AndroidUtilities.runOnUIThread { pings = results; listView?.adapter?.update(true) }
        }
    }

    private fun sample() {
        val stats = WarpHelper.stats() ?: return
        val now = System.currentTimeMillis()
        if (lastRx >= 0 && now > lastSample) {
            val seconds = (now - lastSample) / 1000.0
            downRate = (stats.rx - lastRx).coerceAtLeast(0) / seconds
            upRate = (stats.tx - lastTx).coerceAtLeast(0) / seconds
        }
        lastRx = stats.rx
        lastTx = stats.tx
        lastSample = now
    }

    private fun s(res: Int) = LocaleController.getString(res)

    private fun bytes(v: Long): String = AndroidUtilities.formatFileSize(v)

    private fun rate(v: Double): String = AndroidUtilities.formatFileSize(v.toLong()) + "/s"

    private fun duration(sec: Long): String {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val ss = sec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, ss) else String.format(Locale.US, "%02d:%02d", m, ss)
    }

    private fun row(items: ArrayList<UItem>, key: Int, title: String, value: String?) {
        val v = value?.takeIf { it.isNotBlank() } ?: "—"
        values[key] = title to v
        items.add(UItem.asButton(key, title, v))
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        values.clear()
        val active = WarpHelper.isActive()
        val stats = if (active) WarpHelper.stats() else null
        val dash = "—"

        items.add(UItem.asHeader(s(R.string.InuWarpDetailsState)))
        row(items, R_STATUS, s(R.string.InuWarpStatus), WarpHelper.statusText())
        row(items, R_ROUTE, s(R.string.InuActiveRoute), WarpHelper.routeText())
        row(items, R_UPTIME, s(R.string.InuWarpUptime), if (active && WarpHelper.connectedAt > 0) duration((System.currentTimeMillis() - WarpHelper.connectedAt) / 1000) else dash)
        row(items, R_ENGINE, s(R.string.InuWarpEngine), WarpHelper.engine())
        row(items, R_MODE, s(R.string.InuWarpMode), if (WarpHelper.junk() > 0) s(R.string.InuWarpModeHidden) + " · jc " + WarpHelper.junk() else s(R.string.InuWarpModePlain))
        row(items, R_SOCKS, s(R.string.InuWarpSocks), if (active) "127.0.0.1:" + WarpHelper.port() else dash)
        row(items, R_HANDSHAKE, s(R.string.InuWarpHandshake), stats?.handshakeSec?.takeIf { it > 0 }?.let { LocaleController.formatString(R.string.InuWarpSecondsAgo, (System.currentTimeMillis() / 1000 - it).coerceAtLeast(0)) })
        row(items, R_HANDSHAKE_TIME, s(R.string.InuWarpHandshakeSpeed), WarpHelper.probeMs.takeIf { it >= 0 }?.let { "$it ms" })
        row(items, R_KEEPALIVE, s(R.string.InuWarpKeepalive), stats?.keepalive?.takeIf { it > 0 }?.let { "$it s" })
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(s(R.string.InuWarpDetailsTraffic)))
        row(items, R_DOWN_RATE, s(R.string.InuWarpDownRate), if (active) rate(downRate) else dash)
        row(items, R_UP_RATE, s(R.string.InuWarpUpRate), if (active) rate(upRate) else dash)
        row(items, R_RX, s(R.string.InuWarpReceived), stats?.let { bytes(it.rx) })
        row(items, R_TX, s(R.string.InuWarpSent), stats?.let { bytes(it.tx) })
        row(items, R_SPEED, s(R.string.InuWarpSpeedTest), when {
            speedRunning -> s(R.string.InuWarpTesting)
            speed != null -> String.format(Locale.US, "%.1f Mbps", speed)
            else -> s(R.string.InuWarpTapToTest)
        })
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(s(R.string.InuWarpDetailsEndpoint)))
        val endpoint = stats?.endpoint?.takeIf { it.isNotEmpty() } ?: WarpHelper.endpoint()
        row(items, R_ENDPOINT, s(R.string.InuWarpEndpoint), endpoint)
        row(items, R_CANDIDATES, s(R.string.InuWarpFastest), WarpHelper.lastProbe.take(3).joinToString("\n") { "${it.first} · ${it.second} ms" }.ifEmpty { null })
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(s(R.string.InuWarpDetailsExit)))
        val t = trace
        row(items, R_EXIT_IP, s(R.string.InuWarpExitIp), t?.get("ip"))
        row(items, R_COLO, s(R.string.InuWarpColo), t?.get("colo"))
        row(items, R_LOC, s(R.string.InuWarpLocation), t?.get("loc"))
        row(items, R_WARP_STATE, "WARP", t?.get("warp"))
        row(items, R_PROTO, s(R.string.InuWarpProtocol), t?.let { listOfNotNull(it["http"], it["tls"]).joinToString(" · ") })
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(s(R.string.InuWarpDetailsLatency)))
        for ((index, entry) in DCS.withIndex()) {
            val value = pings[entry.first]
            row(items, R_PING_BASE + index, entry.first, if (!pings.containsKey(entry.first)) dash else value?.let { "$it ms" } ?: s(R.string.InuWarpUnreachable))
        }
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(s(R.string.InuWarpDetailsAccount)))
        val acc = account
        row(items, R_DEVICE_ID, s(R.string.InuWarpDeviceId), WarpHelper.deviceId())
        row(items, R_ACCOUNT_TYPE, s(R.string.InuWarpAccountType), acc?.optString("account_type"))
        row(items, R_WARP_PLUS, "WARP+", acc?.let { if (it.optBoolean("warp_plus")) s(R.string.InuWarpYes) else s(R.string.InuWarpNo) })
        row(items, R_DATA, s(R.string.InuWarpPremiumData), acc?.optLong("premium_data")?.takeIf { it > 0 }?.let { bytes(it) })
        row(items, R_QUOTA, s(R.string.InuWarpQuota), acc?.optLong("quota")?.takeIf { it > 0 }?.let { bytes(it) })
        row(items, R_REFERRALS, s(R.string.InuWarpReferrals), acc?.optInt("referral_count")?.toString())
        row(items, R_LICENSE, s(R.string.InuWarpLicense), acc?.optString("license")?.takeIf { it.isNotEmpty() }?.let { if (it.length > 8) it.take(4) + "••••" + it.takeLast(4) else it })
        row(items, R_CLIENT_ID, "Client ID", WarpHelper.clientId())
        row(items, R_V4, "IPv4", WarpHelper.addressV4())
        row(items, R_V6, "IPv6", WarpHelper.addressV6())
        row(items, R_PUB, s(R.string.InuWarpPublicKey), WarpHelper.publicKey())
        row(items, R_PEER, s(R.string.InuWarpPeerKey), WarpHelper.peerKey())
        items.add(UItem.asShadow(s(R.string.InuWarpTapToCopy)))

        items.add(UItem.asButton(B_OPTIMIZE, R.drawable.msg_retry, s(R.string.InuWarpOptimize)))
        items.add(UItem.asButton(B_RECONNECT, R.drawable.msg_photo_switch2, s(R.string.InuWarpReconnect)))
        items.add(UItem.asButton(B_REFRESH, R.drawable.msg_reset, s(R.string.InuWarpRefresh)))
        items.add(UItem.asButton(B_LICENSE, R.drawable.msg_premium_liststar, s(R.string.InuWarpEnterLicense)))
        items.add(UItem.asButton(B_COPY_ALL, R.drawable.msg_copy, s(R.string.InuWarpCopyAll)))
        items.add(UItem.asButton(B_RESET, R.drawable.msg_delete, s(R.string.InuWarpReset)).red())
        items.add(UItem.asShadow(null))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            R_SPEED -> {
                if (speedRunning || !WarpHelper.isActive()) return
                speedRunning = true
                listView?.adapter?.update(true)
                WarpHelper.runInBackground {
                    val result = WarpHelper.speedTest(10_000_000L)
                    AndroidUtilities.runOnUIThread { speed = result; speedRunning = false; listView?.adapter?.update(true) }
                }
            }

            B_OPTIMIZE -> {
                WarpHelper.rescan()
                BulletinFactory.of(this).createSimpleBulletin(R.raw.info, s(R.string.InuWarpOptimizing)).show()
            }

            B_RECONNECT -> WarpHelper.reconnect()

            B_REFRESH -> {
                trace = null
                pings = LinkedHashMap()
                listView?.adapter?.update(true)
                loadRemote()
            }

            B_LICENSE -> showInputDialog(this, s(R.string.InuWarpEnterLicense), s(R.string.InuWarpLicenseHint)) { key ->
                if (key.isBlank()) return@showInputDialog false
                WarpHelper.runInBackground {
                    val ok = WarpHelper.applyLicense(key)
                    AndroidUtilities.runOnUIThread {
                        account = WarpHelper.account()
                        listView?.adapter?.update(true)
                        val b = BulletinFactory.of(this)
                        (if (ok) b.createSimpleBulletin(R.raw.done, s(R.string.InuWarpLicenseOk)) else b.createErrorBulletin(s(R.string.InuWarpLicenseFailed))).show()
                    }
                }
                true
            }

            B_COPY_ALL -> {
                val text = values.values.joinToString("\n") { "${it.first}: ${it.second}" }
                AndroidUtilities.addToClipboard(text)
                BulletinFactory.of(this).createCopyBulletin(s(R.string.InuWarpCopied)).show()
            }

            B_RESET -> {
                WarpHelper.resetAccount()
                account = null
                listView?.adapter?.update(true)
            }

            else -> values[item.id]?.let { (_, value) ->
                if (value == "—") return
                AndroidUtilities.addToClipboard(value)
                BulletinFactory.of(this).createCopyBulletin(s(R.string.InuWarpCopied)).show()
            }
        }
    }

    companion object {
        private val DCS = listOf(
            "DC1 · Miami" to "149.154.175.53:443",
            "DC2 · Amsterdam" to "149.154.167.51:443",
            "DC3 · Miami" to "149.154.175.100:443",
            "DC4 · Amsterdam" to "149.154.167.91:443",
            "DC5 · Singapore" to "91.108.56.130:443",
        )
        private val R_STATUS = InuUtils.generateId()
        private val R_ROUTE = InuUtils.generateId()
        private val R_UPTIME = InuUtils.generateId()
        private val R_ENGINE = InuUtils.generateId()
        private val R_MODE = InuUtils.generateId()
        private val R_SOCKS = InuUtils.generateId()
        private val R_HANDSHAKE = InuUtils.generateId()
        private val R_HANDSHAKE_TIME = InuUtils.generateId()
        private val R_KEEPALIVE = InuUtils.generateId()
        private val R_DOWN_RATE = InuUtils.generateId()
        private val R_UP_RATE = InuUtils.generateId()
        private val R_RX = InuUtils.generateId()
        private val R_TX = InuUtils.generateId()
        private val R_SPEED = InuUtils.generateId()
        private val R_ENDPOINT = InuUtils.generateId()
        private val R_CANDIDATES = InuUtils.generateId()
        private val R_EXIT_IP = InuUtils.generateId()
        private val R_COLO = InuUtils.generateId()
        private val R_LOC = InuUtils.generateId()
        private val R_WARP_STATE = InuUtils.generateId()
        private val R_PROTO = InuUtils.generateId()
        private val R_DEVICE_ID = InuUtils.generateId()
        private val R_ACCOUNT_TYPE = InuUtils.generateId()
        private val R_WARP_PLUS = InuUtils.generateId()
        private val R_DATA = InuUtils.generateId()
        private val R_QUOTA = InuUtils.generateId()
        private val R_REFERRALS = InuUtils.generateId()
        private val R_LICENSE = InuUtils.generateId()
        private val R_CLIENT_ID = InuUtils.generateId()
        private val R_V4 = InuUtils.generateId()
        private val R_V6 = InuUtils.generateId()
        private val R_PUB = InuUtils.generateId()
        private val R_PEER = InuUtils.generateId()
        private val B_OPTIMIZE = InuUtils.generateId()
        private val B_RECONNECT = InuUtils.generateId()
        private val B_REFRESH = InuUtils.generateId()
        private val B_LICENSE = InuUtils.generateId()
        private val B_COPY_ALL = InuUtils.generateId()
        private val B_RESET = InuUtils.generateId()
        private const val R_PING_BASE = 46_000
    }
}
