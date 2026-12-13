package desu.inugram.helpers.security

import android.content.pm.ApplicationInfo
import android.os.Debug
import android.util.Base64
import org.telegram.messenger.ApplicationLoader
import java.io.File

// entiny: detects an active reverse-engineering / instrumentation environment and lets the app refuse to run its protected logic there; every tool signature is xor-obfuscated so the plaintext names (frida, xposed, package ids, ...) are not greppable in the dex
object AnalysisGuard {
    private const val K = 0x5A

    private fun d(s: String): String {
        val b = Base64.decode(s, Base64.NO_WRAP)
        for (i in b.indices) b[i] = (b[i].toInt() xor K).toByte()
        return String(b, Charsets.UTF_8)
    }

    // entiny: substrings looked for in /proc/self/maps and class/stack probes
    private val MAPS = arrayOf("PCgzPjs=", "PTs+PT8u", "PS83dzApdzY1NSo=", "NjM4KDMoLw==", "ICM9Mykx", "Iio1KT8+", "NikqNSk/Pg==", "KS84KS4oOy4/", "KD90PCgzPjt0KT8oLD8o")
    private val XCLASS = "Pj90KDU4LHQ7ND4oNTM+dCIqNSk/PnQCKjUpPz4YKDM+PT8="
    private val APPS = arrayOf("OTU3dC41KjA1MjQtL3Q3Oz0zKTE=", "MzV0PTMuMi84dCwsOGhqbGp0Nzs9Mykx", "NSg9dDYpKjUpPz50Nzs0Oz0/KA==", "Pj90KDU4LHQ7ND4oNTM+dCIqNSk/PnQzNCkuOzY2Pyg=", "ODM0dDcudCo2Lyk=", "OTU3dD03OzM2dDI/Oz01NXQ7KjE/PjMuNSg=", "OTU3dDcoMzEpNXQ7KjEoPyo7OTE/KA==", "OTU3dDQwNjs4KXQpMjUtMDssOw==", "OTU3dDxqIms+dDY1PTw1Ig==", "NzU/dCkyMyAvMS90KigzLDM2Pz0/PnQ7KjM=", "OTU3dC4/KDcvIg==")

    // entiny: HARD signals -> active analysis of THIS process right now; very low false-positive, so these block
    fun active(): Boolean = debugger() || debuggable() || tracer() || mapsHit() || xposed()

    private fun debugger(): Boolean = try {
        Debug.isDebuggerConnected() || Debug.waitingForDebugger()
    } catch (e: Throwable) {
        false
    }

    // entiny: the official release is built debuggable=false, so a debuggable copy is a repackage
    private fun debuggable(): Boolean = try {
        (ApplicationLoader.applicationContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    } catch (e: Throwable) {
        false
    }

    private fun tracer(): Boolean = try {
        File("/proc/self/status").readLines()
            .firstOrNull { it.startsWith("TracerPid:") }
            ?.substringAfter(':')?.trim()?.toIntOrNull()?.let { it > 0 } ?: false
    } catch (e: Throwable) {
        false
    }

    private fun mapsHit(): Boolean = try {
        val maps = File("/proc/self/maps").readText().lowercase()
        MAPS.any { maps.contains(d(it)) }
    } catch (e: Throwable) {
        false
    }

    private fun xposed(): Boolean {
        try {
            Class.forName(d(XCLASS))
            return true
        } catch (e: Throwable) {
        }
        return try {
            Throwable().stackTrace.any {
                val c = it.className
                c.contains("xposed", true) || c.contains("lsposed", true) || c.contains("edxposed", true)
            }
        } catch (e: Throwable) {
            false
        }
    }

    // entiny: SOFT signal -> a reverse-engineering / hooking / apk-editor / log-reader app is merely installed; high false-positive (many users keep these), so this is owner-gated and off by default, and is best-effort on android 11+ without the all-packages query
    fun reAppsPresent(): Boolean {
        val pm = ApplicationLoader.applicationContext.packageManager
        for (enc in APPS) {
            try {
                pm.getPackageInfo(d(enc), 0)
                return true
            } catch (e: Throwable) {
            }
        }
        return false
    }
}
