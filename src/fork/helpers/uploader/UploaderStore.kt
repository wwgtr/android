package desu.inugram.helpers.uploader

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import desu.inugram.helpers.InuPrefs
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.FileLog
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// entiny: everything the uploader keeps on the device; the github token is sealed with a keystore key that never leaves the phone
object UploaderStore {
    const val REPO_NAME = "entiny-uploader"
    const val WORKFLOW_FILE = "upload.yml"
    const val WORKFLOW_B64 = "bmFtZTogZW50aW55LXVwbG9hZApydW4tbmFtZTogdXBsb2FkICR7eyBpbnB1dHMucmVxdWVzdF9pZCB9fQoKb246CiAgd29ya2Zsb3dfZGlzcGF0Y2g6CiAgICBpbnB1dHM6CiAgICAgIHVybDoKICAgICAgICBkZXNjcmlwdGlvbjogZGlyZWN0IGRvd25sb2FkIGxpbmsKICAgICAgICByZXF1aXJlZDogdHJ1ZQogICAgICBmaWxlX25hbWU6CiAgICAgICAgZGVzY3JpcHRpb246IG9wdGlvbmFsIGZpbGUgbmFtZQogICAgICAgIHJlcXVpcmVkOiBmYWxzZQogICAgICAgIGRlZmF1bHQ6ICIiCiAgICAgIGNoYXRfaWQ6CiAgICAgICAgZGVzY3JpcHRpb246IHRlbGVncmFtIGNoYXQgdGhhdCByZWNlaXZlcyB0aGUgZmlsZQogICAgICAgIHJlcXVpcmVkOiB0cnVlCiAgICAgIHJlcXVlc3RfaWQ6CiAgICAgICAgZGVzY3JpcHRpb246IGlkIHRoZSBhcHAgdXNlcyB0byBtYXRjaCB0aGUgZmlsZQogICAgICAgIHJlcXVpcmVkOiB0cnVlCgpwZXJtaXNzaW9uczoKICBjb250ZW50czogcmVhZAoKam9iczoKICB1cGxvYWQ6CiAgICBydW5zLW9uOiB1YnVudHUtbGF0ZXN0CiAgICB0aW1lb3V0LW1pbnV0ZXM6IDkwCiAgICBlbnY6CiAgICAgIFVSTDogJHt7IGlucHV0cy51cmwgfX0KICAgICAgRklMRV9OQU1FOiAke3sgaW5wdXRzLmZpbGVfbmFtZSB9fQogICAgICBDSEFUX0lEOiAke3sgaW5wdXRzLmNoYXRfaWQgfX0KICAgICAgUkVRVUVTVF9JRDogJHt7IGlucHV0cy5yZXF1ZXN0X2lkIH19CiAgICAgIEJPVF9UT0tFTjogJHt7IHNlY3JldHMuQk9UX1RPS0VOIH19CiAgICAgIFRHX0FQSV9JRDogJHt7IHNlY3JldHMuVEdfQVBJX0lEIH19CiAgICAgIFRHX0FQSV9IQVNIOiAke3sgc2VjcmV0cy5UR19BUElfSEFTSCB9fQogICAgc3RlcHM6CiAgICAgIC0gbmFtZTogSGlkZSB0aGUgbGluayBmcm9tIHRoZSBsb2cKICAgICAgICBydW46IGVjaG8gIjo6YWRkLW1hc2s6OiRVUkwiCgogICAgICAtIG5hbWU6IFRlbGwgdGhlIGNoYXQgaXQgc3RhcnRlZAogICAgICAgIHJ1bjogfAogICAgICAgICAgY3VybCAtcyAiaHR0cHM6Ly9hcGkudGVsZWdyYW0ub3JnL2JvdCRCT1RfVE9LRU4vc2VuZE1lc3NhZ2UiIFwKICAgICAgICAgICAgLS1kYXRhLXVybGVuY29kZSBjaGF0X2lkPSIkQ0hBVF9JRCIgXAogICAgICAgICAgICAtLWRhdGEtdXJsZW5jb2RlIHRleHQ9IuKPsyAjZW50aW55X3dhaXQgJFJFUVVFU1RfSUQiID4gL2Rldi9udWxsIHx8IHRydWUKCiAgICAgIC0gbmFtZTogU3RhcnQgYSBsb2NhbCBCb3QgQVBJIHNlcnZlcgogICAgICAgIHJ1bjogfAogICAgICAgICAgbWtkaXIgLXAgIiRSVU5ORVJfVEVNUC9kbCIgIiRSVU5ORVJfVEVNUC90ZyIKICAgICAgICAgIGRvY2tlciBydW4gLWQgLS1uYW1lIGJvdGFwaSAtcCA4MDgxOjgwODEgXAogICAgICAgICAgICAtZSBURUxFR1JBTV9BUElfSUQ9IiRUR19BUElfSUQiIC1lIFRFTEVHUkFNX0FQSV9IQVNIPSIkVEdfQVBJX0hBU0giIC1lIFRFTEVHUkFNX0xPQ0FMPTEgXAogICAgICAgICAgICAtdiAiJFJVTk5FUl9URU1QL2RsOi9kbCIgLXYgIiRSVU5ORVJfVEVNUC90ZzovdmFyL2xpYi90ZWxlZ3JhbS1ib3QtYXBpIiBcCiAgICAgICAgICAgIGFpb2dyYW0vdGVsZWdyYW0tYm90LWFwaTpsYXRlc3QKCiAgICAgIC0gbmFtZTogRG93bmxvYWQgdGhlIGZpbGUKICAgICAgICBpZDogZGwKICAgICAgICBydW46IHwKICAgICAgICAgIHNldCAtZQogICAgICAgICAgY2QgIiRSVU5ORVJfVEVNUC9kbCIKICAgICAgICAgIG5hbWU9IiRGSUxFX05BTUUiCiAgICAgICAgICBpZiBbIC16ICIkbmFtZSIgXTsgdGhlbgogICAgICAgICAgICBuYW1lPSIkKGN1cmwgLXNJTCAtLW1heC10aW1lIDMwICIkVVJMIiB8IHRyIC1kICdccicgfCBncmVwIC1pICdeY29udGVudC1kaXNwb3NpdGlvbjonIHwgdGFpbCAtMSB8IHNlZCAtbiAncy8uKmZpbGVuYW1lXCpcPz1cKFVURi04JyInJyInXClcPyJcP1woW14iO10qXCkiXD8uKi9cMi9pcCcpIgogICAgICAgICAgZmkKICAgICAgICAgIGlmIFsgLXogIiRuYW1lIiBdOyB0aGVuCiAgICAgICAgICAgIG5hbWU9IiQoYmFzZW5hbWUgIiR7VVJMJSVcPyp9IikiCiAgICAgICAgICBmaQogICAgICAgICAgbmFtZT0iJChwcmludGYgJyVzJyAiJG5hbWUiIHwgcHl0aG9uMyAtYyAnaW1wb3J0IHN5cyx1cmxsaWIucGFyc2UscmU7IG49dXJsbGliLnBhcnNlLnVucXVvdGUoc3lzLnN0ZGluLnJlYWQoKSkuc3RyaXAoKTsgbj1yZS5zdWIociJbXFwvOio/XCI8PnwkYF0iLCJfIixuKTsgcHJpbnQobls6MTIwXSBvciAiZmlsZSIpJykiCiAgICAgICAgICBpZiBjb21tYW5kIC12IGFyaWEyYyA+L2Rldi9udWxsIDI+JjE7IHRoZW4KICAgICAgICAgICAgYXJpYTJjIC1xIC14IDE2IC1zIDE2IC1rIDFNIC0tbWF4LXRyaWVzPTUgLS1yZXRyeS13YWl0PTMgLW8gIiRuYW1lIiAiJFVSTCIKICAgICAgICAgIGVsc2UKICAgICAgICAgICAgY3VybCAtTCAtLWZhaWwgLS1yZXRyeSA1IC1vICIkbmFtZSIgIiRVUkwiCiAgICAgICAgICBmaQogICAgICAgICAgc2l6ZT0kKHN0YXQgLWMgJXMgIiRuYW1lIikKICAgICAgICAgIGlmIFsgIiRzaXplIiAtZXEgMCBdOyB0aGVuIGVjaG8gInJlYXNvbj1lbXB0eSBmaWxlIiA+PiAiJEdJVEhVQl9PVVRQVVQiOyBleGl0IDE7IGZpCiAgICAgICAgICBpZiBbICIkc2l6ZSIgLWd0IDIwOTcxNTIwMDAgXTsgdGhlbiBlY2hvICJyZWFzb249ZmlsZSBpcyBsYXJnZXIgdGhhbiAyMDAwIE1CIiA+PiAiJEdJVEhVQl9PVVRQVVQiOyBleGl0IDE7IGZpCiAgICAgICAgICBlY2hvICJuYW1lPSRuYW1lIiA+PiAiJEdJVEhVQl9PVVRQVVQiCiAgICAgICAgICBlY2hvICJzaXplPSRzaXplIiA+PiAiJEdJVEhVQl9PVVRQVVQiCgogICAgICAtIG5hbWU6IFVwbG9hZCB0byBUZWxlZ3JhbQogICAgICAgIGVudjoKICAgICAgICAgIE5BTUU6ICR7eyBzdGVwcy5kbC5vdXRwdXRzLm5hbWUgfX0KICAgICAgICBydW46IHwKICAgICAgICAgIHNldCAtZQogICAgICAgICAgZm9yIGkgaW4gJChzZXEgMSAzMCk7IGRvCiAgICAgICAgICAgIGN1cmwgLXMgImh0dHA6Ly9sb2NhbGhvc3Q6ODA4MS9ib3QkQk9UX1RPS0VOL2dldE1lIiB8IGdyZXAgLXEgJyJvayI6dHJ1ZScgJiYgYnJlYWsKICAgICAgICAgICAgc2xlZXAgMgogICAgICAgICAgZG9uZQogICAgICAgICAgY2FwdGlvbj0iI2VudGlueV91cCAkUkVRVUVTVF9JRAogICAgICAgICAgJE5BTUUiCiAgICAgICAgICByZXN1bHQ9JChjdXJsIC1zIC0tbWF4LXRpbWUgMzAwMCAiaHR0cDovL2xvY2FsaG9zdDo4MDgxL2JvdCRCT1RfVE9LRU4vc2VuZERvY3VtZW50IiBcCiAgICAgICAgICAgIC1GIGNoYXRfaWQ9IiRDSEFUX0lEIiBcCiAgICAgICAgICAgIC1GIGRpc2FibGVfY29udGVudF90eXBlX2RldGVjdGlvbj10cnVlIFwKICAgICAgICAgICAgLS1mb3JtLXN0cmluZyBjYXB0aW9uPSIkY2FwdGlvbiIgXAogICAgICAgICAgICAtLWZvcm0tc3RyaW5nIGRvY3VtZW50PSJmaWxlOi8vL2RsLyROQU1FIikKICAgICAgICAgIGVjaG8gIiRyZXN1bHQiIHwgZ3JlcCAtcSAnIm9rIjp0cnVlJyB8fCB7IGVjaG8gIiRyZXN1bHQiIHwgaGVhZCAtYyAzMDA7IGV4aXQgMTsgfQoKICAgICAgLSBuYW1lOiBUZWxsIHRoZSBhcHAgaXQgZmFpbGVkCiAgICAgICAgaWY6IGZhaWx1cmUoKQogICAgICAgIGVudjoKICAgICAgICAgIFJFQVNPTjogJHt7IHN0ZXBzLmRsLm91dHB1dHMucmVhc29uIH19CiAgICAgICAgcnVuOiB8CiAgICAgICAgICByZWFzb249IiRSRUFTT04iCiAgICAgICAgICBbIC16ICIkcmVhc29uIiBdICYmIHJlYXNvbj0ic2VlIHRoZSBydW4gbG9nIgogICAgICAgICAgY3VybCAtcyAiaHR0cHM6Ly9hcGkudGVsZWdyYW0ub3JnL2JvdCRCT1RfVE9LRU4vc2VuZE1lc3NhZ2UiIFwKICAgICAgICAgICAgLS1kYXRhLXVybGVuY29kZSBjaGF0X2lkPSIkQ0hBVF9JRCIgXAogICAgICAgICAgICAtLWRhdGEtdXJsZW5jb2RlIHRleHQ9IiNlbnRpbnlfZmFpbCAkUkVRVUVTVF9JRAogICAgICAgICAgJHJlYXNvbiIgPiAvZGV2L251bGwgfHwgdHJ1ZQoKICAgICAgLSBuYW1lOiBDbGVhbiB1cAogICAgICAgIGlmOiBhbHdheXMoKQogICAgICAgIHJ1bjogfAogICAgICAgICAgZG9ja2VyIHJtIC1mIGJvdGFwaSA+IC9kZXYvbnVsbCAyPiYxIHx8IHRydWUKICAgICAgICAgIHJtIC1yZiAiJFJVTk5FUl9URU1QL2RsIgo="
    private const val KEY_ALIAS = "inu_uploader"

    private val prefs by lazy { InuPrefs.of("inugram_uploader") }

    class Request(
        val id: String, val url: String, val target: Long, val targetTitle: String, var status: String,
        val time: Long, var runUrl: String? = null, var reason: String? = null, var fileName: String? = null,
    ) {
        fun json(): JSONObject = JSONObject().put("id", id).put("url", url).put("target", target).put("targetTitle", targetTitle)
            .put("status", status).put("time", time).put("run", runUrl).put("reason", reason).put("name", fileName)

        companion object {
            fun from(o: JSONObject) = Request(
                o.optString("id"), o.optString("url"), o.optLong("target"), o.optString("targetTitle"), o.optString("status"),
                o.optLong("time"), o.optString("run").takeIf { it.isNotEmpty() && it != "null" }, o.optString("reason").takeIf { it.isNotEmpty() && it != "null" },
                o.optString("name").takeIf { it.isNotEmpty() && it != "null" },
            )
        }
    }

    var login: String?
        get() = prefs.getString("login", null)
        set(v) = prefs.edit().putString("login", v).apply()
    var branch: String
        get() = prefs.getString("branch", "main") ?: "main"
        set(v) = prefs.edit().putString("branch", v).apply()
    var repoReady: Boolean
        get() = prefs.getBoolean("repo_ready", false)
        set(v) = prefs.edit().putBoolean("repo_ready", v).apply()
    var secretsReady: Boolean
        get() = prefs.getBoolean("secrets_ready", false)
        set(v) = prefs.edit().putBoolean("secrets_ready", v).apply()
    var botUsername: String?
        get() = prefs.getString("bot_username", null)
        set(v) = prefs.edit().putString("bot_username", v).apply()
    var workflowHash: Int
        get() = prefs.getInt("workflow_hash", 0)
        set(v) = prefs.edit().putInt("workflow_hash", v).apply()
    var tested: Boolean
        get() = prefs.getBoolean("tested", false)
        set(v) = prefs.edit().putBoolean("tested", v).apply()

    fun botId(): Long = botToken()?.substringBefore(':')?.toLongOrNull() ?: 0L

    fun ready(): Boolean = token() != null && repoReady && secretsReady && botToken() != null

    fun token(): String? = open("gh")
    fun setToken(v: String?) = seal("gh", v)
    fun botToken(): String? = open("bot")
    fun setBotToken(v: String?) = seal("bot", v)

    fun reset() {
        prefs.edit().clear().apply()
    }

    // ---- requests

    fun requests(): MutableList<Request> = try {
        val arr = JSONArray(prefs.getString("requests", "[]"))
        MutableList(arr.length()) { Request.from(arr.getJSONObject(it)) }
    } catch (_: Throwable) {
        ArrayList()
    }

    fun save(list: List<Request>) {
        val arr = JSONArray()
        list.sortedByDescending { it.time }.take(50).forEach { arr.put(it.json()) }
        prefs.edit().putString("requests", arr.toString()).apply()
    }

    fun update(id: String, block: (Request) -> Unit): Request? {
        val list = requests()
        val r = list.firstOrNull { it.id == id } ?: return null
        block(r)
        save(list)
        return r
    }

    // ---- keystore

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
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
