package desu.inugram.helpers.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import desu.inugram.helpers.InuPrefs
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// entiny: a device-bound sealed box; the AES key lives in the android keystore and never leaves it, so a value sealed here cannot be forged by editing prefs nor copied to another device
object SecureBox {
    private const val ALIAS = "inu_sec_box"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return gen.generateKey()
    }

    fun seal(text: String): String? = try {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = cipher.iv + cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        Base64.encodeToString(data, Base64.NO_WRAP)
    } catch (e: Throwable) {
        null
    }

    fun open(stored: String?): String? {
        val s = stored ?: return null
        return try {
            val data = Base64.decode(s, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
            String(cipher.doFinal(data, 12, data.size - 12), Charsets.UTF_8)
        } catch (e: Throwable) {
            null
        }
    }
}

// entiny: a clock that resists setting the device date backwards: it takes the max of device time, telegram server time, and a sealed high-water mark it keeps, so once real time has passed a point it cannot be walked back
object SecureClock {
    private val prefs by lazy { InuPrefs.of("inugram_clock") }

    fun now(): Long {
        val device = System.currentTimeMillis()
        val server = serverMillis()
        val stored = storedHigh()
        val best = maxOf(device, server, stored)
        if (best > stored) SecureBox.seal(best.toString())?.let { prefs.edit().putString("hw", it).apply() }
        return best
    }

    private fun serverMillis(): Long {
        for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            if (!UserConfig.getInstance(a).isClientActivated) continue
            val t = try { ConnectionsManager.getInstance(a).getCurrentTimeMillis() } catch (e: Throwable) { 0L }
            if (t > 0L) return t
        }
        return 0L
    }

    private fun storedHigh(): Long = SecureBox.open(prefs.getString("hw", null))?.toLongOrNull() ?: 0L
}
