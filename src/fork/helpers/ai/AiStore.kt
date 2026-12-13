package desu.inugram.helpers.ai

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import desu.inugram.helpers.InuPrefs
import org.telegram.messenger.FileLog
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// entiny: holds the user's own Google AI Studio (Gemini) key, encrypted in the android keystore like the bot token, plus the chosen model
object AiStore {
    private const val KEY_ALIAS = "inu_ai_key"
    private const val DEFAULT_MODEL = "gemini-2.5-flash"
    private val prefs by lazy { InuPrefs.of("inugram_ai") }

    fun apiKey(): String? = open("key")?.takeIf { it.isNotBlank() }

    fun setApiKey(value: String?) = seal("key", value?.trim()?.takeIf { it.isNotEmpty() })

    fun model(): String = prefs.getString("model", DEFAULT_MODEL)?.takeIf { it.isNotBlank() } ?: DEFAULT_MODEL

    fun setModel(value: String) = prefs.edit().putString("model", value.trim().ifBlank { DEFAULT_MODEL }).apply()

    fun ready(): Boolean = apiKey() != null

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return gen.generateKey()
    }

    private fun seal(name: String, value: String?) {
        if (value == null) {
            prefs.edit().remove(name).apply()
            return
        }
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val data = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            prefs.edit().putString(name, Base64.encodeToString(data, Base64.NO_WRAP)).apply()
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    private fun open(name: String): String? {
        val stored = prefs.getString(name, null) ?: return null
        return try {
            val data = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
            String(cipher.doFinal(data, 12, data.size - 12), Charsets.UTF_8)
        } catch (e: Throwable) {
            FileLog.e(e)
            null
        }
    }
}
