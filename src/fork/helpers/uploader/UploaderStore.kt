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
    const val WORKFLOW_B64 = "bmFtZTogZW50aW55LXVwbG9hZApydW4tbmFtZTogdXBsb2FkICR7eyBpbnB1dHMucmVxdWVzdF9pZCB9fQoKb246CiAgd29ya2Zsb3dfZGlzcGF0Y2g6CiAgICBpbnB1dHM6CiAgICAgIHVybDoKICAgICAgICBkZXNjcmlwdGlvbjogZGlyZWN0IGRvd25sb2FkIGxpbmsKICAgICAgICByZXF1aXJlZDogdHJ1ZQogICAgICBmaWxlX25hbWU6CiAgICAgICAgZGVzY3JpcHRpb246IG9wdGlvbmFsIGZpbGUgbmFtZQogICAgICAgIHJlcXVpcmVkOiBmYWxzZQogICAgICAgIGRlZmF1bHQ6ICIiCiAgICAgIGNoYXRfaWQ6CiAgICAgICAgZGVzY3JpcHRpb246IHRlbGVncmFtIGNoYXQgdGhhdCByZWNlaXZlcyB0aGUgZmlsZQogICAgICAgIHJlcXVpcmVkOiB0cnVlCiAgICAgIHJlcXVlc3RfaWQ6CiAgICAgICAgZGVzY3JpcHRpb246IGlkIHRoZSBhcHAgdXNlcyB0byBtYXRjaCB0aGUgZmlsZQogICAgICAgIHJlcXVpcmVkOiB0cnVlCgpwZXJtaXNzaW9uczoKICBjb250ZW50czogcmVhZAoKam9iczoKICB1cGxvYWQ6CiAgICBydW5zLW9uOiB1YnVudHUtbGF0ZXN0CiAgICB0aW1lb3V0LW1pbnV0ZXM6IDkwCiAgICBlbnY6CiAgICAgIFVSTDogJHt7IGlucHV0cy51cmwgfX0KICAgICAgRklMRV9OQU1FOiAke3sgaW5wdXRzLmZpbGVfbmFtZSB9fQogICAgICBDSEFUX0lEOiAke3sgaW5wdXRzLmNoYXRfaWQgfX0KICAgICAgUkVRVUVTVF9JRDogJHt7IGlucHV0cy5yZXF1ZXN0X2lkIH19CiAgICAgIEJPVF9UT0tFTjogJHt7IHNlY3JldHMuQk9UX1RPS0VOIH19CiAgICAgIFRHX0FQSV9JRDogJHt7IHNlY3JldHMuVEdfQVBJX0lEIH19CiAgICAgIFRHX0FQSV9IQVNIOiAke3sgc2VjcmV0cy5UR19BUElfSEFTSCB9fQogICAgc3RlcHM6CiAgICAgIC0gbmFtZTogSGlkZSB0aGUgbGluayBmcm9tIHRoZSBsb2cKICAgICAgICBydW46IGVjaG8gIjo6YWRkLW1hc2s6OiRVUkwiCgogICAgICAtIG5hbWU6IFN0YXJ0IGEgbG9jYWwgQm90IEFQSSBzZXJ2ZXIKICAgICAgICBydW46IHwKICAgICAgICAgIG1rZGlyIC1wICIkUlVOTkVSX1RFTVAvZGwiICIkUlVOTkVSX1RFTVAvdGciCiAgICAgICAgICBkb2NrZXIgcnVuIC1kIC0tbmFtZSBib3RhcGkgLXAgODA4MTo4MDgxIFwKICAgICAgICAgICAgLWUgVEVMRUdSQU1fQVBJX0lEPSIkVEdfQVBJX0lEIiAtZSBURUxFR1JBTV9BUElfSEFTSD0iJFRHX0FQSV9IQVNIIiAtZSBURUxFR1JBTV9MT0NBTD0xIFwKICAgICAgICAgICAgLXYgIiRSVU5ORVJfVEVNUC9kbDovZGwiIC12ICIkUlVOTkVSX1RFTVAvdGc6L3Zhci9saWIvdGVsZWdyYW0tYm90LWFwaSIgXAogICAgICAgICAgICBhaW9ncmFtL3RlbGVncmFtLWJvdC1hcGk6bGF0ZXN0CgogICAgICAtIG5hbWU6IERvd25sb2FkIHRoZSBmaWxlCiAgICAgICAgaWQ6IGRsCiAgICAgICAgcnVuOiB8CiAgICAgICAgICBzZXQgLWUKICAgICAgICAgIGNkICIkUlVOTkVSX1RFTVAvZGwiCiAgICAgICAgICBuYW1lPSIkRklMRV9OQU1FIgogICAgICAgICAgaWYgWyAteiAiJG5hbWUiIF07IHRoZW4KICAgICAgICAgICAgbmFtZT0iJChjdXJsIC1zSUwgLS1tYXgtdGltZSAzMCAiJFVSTCIgfCB0ciAtZCAnXHInIHwgZ3JlcCAtaSAnXmNvbnRlbnQtZGlzcG9zaXRpb246JyB8IHRhaWwgLTEgfCBzZWQgLW4gJ3MvLipmaWxlbmFtZVwqXD89XChVVEYtOCciJyciJ1wpXD8iXD9cKFteIjtdKlwpIlw/LiovXDIvaXAnKSIKICAgICAgICAgIGZpCiAgICAgICAgICBpZiBbIC16ICIkbmFtZSIgXTsgdGhlbgogICAgICAgICAgICBuYW1lPSIkKGJhc2VuYW1lICIke1VSTCUlXD8qfSIpIgogICAgICAgICAgZmkKICAgICAgICAgIG5hbWU9IiQocHJpbnRmICclcycgIiRuYW1lIiB8IHB5dGhvbjMgLWMgJ2ltcG9ydCBzeXMsdXJsbGliLnBhcnNlLHJlOyBuPXVybGxpYi5wYXJzZS51bnF1b3RlKHN5cy5zdGRpbi5yZWFkKCkpLnN0cmlwKCk7IG49cmUuc3ViKHIiW1xcLzoqP1wiPD58JGBdIiwiXyIsbik7IHByaW50KG5bOjEyMF0gb3IgImZpbGUiKScpIgogICAgICAgICAgaWYgY29tbWFuZCAtdiBhcmlhMmMgPi9kZXYvbnVsbCAyPiYxOyB0aGVuCiAgICAgICAgICAgIGFyaWEyYyAtcSAteCAxNiAtcyAxNiAtayAxTSAtLW1heC10cmllcz01IC0tcmV0cnktd2FpdD0zIC1vICIkbmFtZSIgIiRVUkwiCiAgICAgICAgICBlbHNlCiAgICAgICAgICAgIGN1cmwgLUwgLS1mYWlsIC0tcmV0cnkgNSAtbyAiJG5hbWUiICIkVVJMIgogICAgICAgICAgZmkKICAgICAgICAgIHNpemU9JChzdGF0IC1jICVzICIkbmFtZSIpCiAgICAgICAgICBpZiBbICIkc2l6ZSIgLWVxIDAgXTsgdGhlbiBlY2hvICJyZWFzb249ZW1wdHkgZmlsZSIgPj4gIiRHSVRIVUJfT1VUUFVUIjsgZXhpdCAxOyBmaQogICAgICAgICAgaWYgWyAiJHNpemUiIC1ndCAyMDk3MTUyMDAwIF07IHRoZW4gZWNobyAicmVhc29uPWZpbGUgaXMgbGFyZ2VyIHRoYW4gMjAwMCBNQiIgPj4gIiRHSVRIVUJfT1VUUFVUIjsgZXhpdCAxOyBmaQogICAgICAgICAgZWNobyAibmFtZT0kbmFtZSIgPj4gIiRHSVRIVUJfT1VUUFVUIgogICAgICAgICAgZWNobyAic2l6ZT0kc2l6ZSIgPj4gIiRHSVRIVUJfT1VUUFVUIgoKICAgICAgLSBuYW1lOiBVcGxvYWQgdG8gVGVsZWdyYW0KICAgICAgICBlbnY6CiAgICAgICAgICBOQU1FOiAke3sgc3RlcHMuZGwub3V0cHV0cy5uYW1lIH19CiAgICAgICAgcnVuOiB8CiAgICAgICAgICBzZXQgLWUKICAgICAgICAgIGZvciBpIGluICQoc2VxIDEgMzApOyBkbwogICAgICAgICAgICBjdXJsIC1zICJodHRwOi8vbG9jYWxob3N0OjgwODEvYm90JEJPVF9UT0tFTi9nZXRNZSIgfCBncmVwIC1xICcib2siOnRydWUnICYmIGJyZWFrCiAgICAgICAgICAgIHNsZWVwIDIKICAgICAgICAgIGRvbmUKICAgICAgICAgIGNhcHRpb249IiNlbnRpbnlfdXAgJFJFUVVFU1RfSUQKICAgICAgICAgICROQU1FIgogICAgICAgICAgcmVzdWx0PSQoY3VybCAtcyAtLW1heC10aW1lIDMwMDAgImh0dHA6Ly9sb2NhbGhvc3Q6ODA4MS9ib3QkQk9UX1RPS0VOL3NlbmREb2N1bWVudCIgXAogICAgICAgICAgICAtRiBjaGF0X2lkPSIkQ0hBVF9JRCIgXAogICAgICAgICAgICAtRiBkaXNhYmxlX2NvbnRlbnRfdHlwZV9kZXRlY3Rpb249dHJ1ZSBcCiAgICAgICAgICAgIC0tZm9ybS1zdHJpbmcgY2FwdGlvbj0iJGNhcHRpb24iIFwKICAgICAgICAgICAgLS1mb3JtLXN0cmluZyBkb2N1bWVudD0iZmlsZTovLy9kbC8kTkFNRSIpCiAgICAgICAgICBlY2hvICIkcmVzdWx0IiB8IGdyZXAgLXEgJyJvayI6dHJ1ZScgfHwgeyBlY2hvICIkcmVzdWx0IiB8IGhlYWQgLWMgMzAwOyBleGl0IDE7IH0KCiAgICAgIC0gbmFtZTogVGVsbCB0aGUgYXBwIGl0IGZhaWxlZAogICAgICAgIGlmOiBmYWlsdXJlKCkKICAgICAgICBlbnY6CiAgICAgICAgICBSRUFTT046ICR7eyBzdGVwcy5kbC5vdXRwdXRzLnJlYXNvbiB9fQogICAgICAgIHJ1bjogfAogICAgICAgICAgcmVhc29uPSIkUkVBU09OIgogICAgICAgICAgWyAteiAiJHJlYXNvbiIgXSAmJiByZWFzb249InNlZSB0aGUgcnVuIGxvZyIKICAgICAgICAgIGN1cmwgLXMgImh0dHBzOi8vYXBpLnRlbGVncmFtLm9yZy9ib3QkQk9UX1RPS0VOL3NlbmRNZXNzYWdlIiBcCiAgICAgICAgICAgIC0tZGF0YS11cmxlbmNvZGUgY2hhdF9pZD0iJENIQVRfSUQiIFwKICAgICAgICAgICAgLS1kYXRhLXVybGVuY29kZSB0ZXh0PSIjZW50aW55X2ZhaWwgJFJFUVVFU1RfSUQKICAgICAgICAgICRyZWFzb24iID4gL2Rldi9udWxsIHx8IHRydWUKCiAgICAgIC0gbmFtZTogQ2xlYW4gdXAKICAgICAgICBpZjogYWx3YXlzKCkKICAgICAgICBydW46IHwKICAgICAgICAgIGRvY2tlciBybSAtZiBib3RhcGkgPiAvZGV2L251bGwgMj4mMSB8fCB0cnVlCiAgICAgICAgICBybSAtcmYgIiRSVU5ORVJfVEVNUC9kbCIK"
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
