package desu.inugram.helpers.uploader

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.net.URLEncoder

// entiny: the few github calls the uploader needs; Proxy.NO_PROXY keeps the leak guard's selector from blackholing them
object GitHubApi {
    // entiny: the public client id of github cli, used for the device login so no oauth app has to be registered
    private const val CLIENT_ID = "178c6fc778ccc68e1d6a"
    private const val API = "https://api.github.com"

    class Response(val code: Int, val body: String, val location: String? = null) {
        val ok get() = code in 200..299
        fun json(): JSONObject = runCatching { JSONObject(body) }.getOrDefault(JSONObject())
    }

    class Failure(message: String) : Exception(message)

    // entiny: github answers a renamed or moved repository with 307/308 to its new address; HttpURLConnection never re-sends a PUT or POST there, so redirects are followed here with the same method, body and token
    private fun request(method: String, url: String, body: String?, token: String?, form: Boolean = false): Response {
        var target = url
        repeat(5) {
            val r = requestOnce(method, target, body, token, form)
            if (r.code !in setOf(301, 302, 303, 307, 308) || r.location.isNullOrEmpty()) return r
            val next = URL(URL(target), r.location).toString()
            if (!next.startsWith("https://")) return r
            target = next
        }
        return requestOnce(method, target, body, token, form)
    }

    private fun requestOnce(method: String, url: String, body: String?, token: String?, form: Boolean): Response {
        val conn = URL(url).openConnection(Proxy.NO_PROXY) as HttpURLConnection
        conn.instanceFollowRedirects = false
        try {
            conn.requestMethod = method
            conn.connectTimeout = 20_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("Accept", if (url.startsWith(API)) "application/vnd.github+json" else "application/json")
            conn.setRequestProperty("User-Agent", "WWGTR-uploader")
            if (url.startsWith(API)) conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            if (token != null) conn.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", if (form) "application/x-www-form-urlencoded" else "application/json; charset=UTF-8")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            return Response(code, stream?.bufferedReader()?.use { it.readText() }.orEmpty(), conn.getHeaderField("Location"))
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(v: String) = URLEncoder.encode(v, "UTF-8")

    // ---- device login

    class DeviceCode(val deviceCode: String, val userCode: String, val verificationUri: String, val interval: Int, val expiresIn: Int)

    fun deviceCode(): DeviceCode {
        val r = request("POST", "https://github.com/login/device/code", "client_id=$CLIENT_ID&scope=${enc("repo workflow")}", null, form = true)
        val j = r.json()
        if (!r.ok || !j.has("device_code")) throw Failure("device code: HTTP ${r.code}")
        return DeviceCode(j.getString("device_code"), j.getString("user_code"), j.optString("verification_uri", "https://github.com/login/device"), j.optInt("interval", 5), j.optInt("expires_in", 900))
    }

    // entiny: returns the token, null while the user has not approved yet, or throws when the code expired or was denied
    fun pollToken(deviceCode: String): String? {
        val r = request(
            "POST", "https://github.com/login/oauth/access_token",
            "client_id=$CLIENT_ID&device_code=${enc(deviceCode)}&grant_type=${enc("urn:ietf:params:oauth:grant-type:device_code")}", null, form = true,
        )
        val j = r.json()
        j.optString("access_token").takeIf { it.isNotEmpty() }?.let { return it }
        return when (j.optString("error")) {
            "authorization_pending", "slow_down" -> null
            "" -> throw Failure("HTTP ${r.code}")
            else -> throw Failure(j.optString("error"))
        }
    }

    // ---- account and repo

    fun login(token: String): String {
        val r = request("GET", "$API/user", null, token)
        if (!r.ok) throw Failure("user: HTTP ${r.code}")
        return r.json().getString("login")
    }

    // entiny: creates the repo or reuses it when it already exists; returns the default branch
    fun ensureRepo(token: String, owner: String, name: String = UploaderStore.repoName, private: Boolean = true): String {
        val create = request("POST", "$API/user/repos", JSONObject().put("name", name).put("private", private).put("auto_init", true)
            .put("description", "WWGTR tools").put("has_issues", false).put("has_wiki", false).put("has_projects", false).toString(), token)
        if (create.ok) return create.json().optString("default_branch", "main")
        val get = request("GET", "$API/repos/$owner/$name", null, token)
        if (!get.ok) throw Failure("repo: HTTP ${create.code}/${get.code}")
        return get.json().optString("default_branch", "main")
    }

    fun repoExists(token: String, owner: String, name: String): Boolean = request("GET", "$API/repos/$owner/$name", null, token).ok

    fun setPrivate(token: String, owner: String, name: String, private: Boolean) {
        val r = request("PATCH", "$API/repos/$owner/$name", JSONObject().put("private", private).toString(), token)
        if (!r.ok) throw Failure("visibility: HTTP ${r.code}")
    }

    fun rename(token: String, owner: String, from: String, to: String): Boolean =
        request("PATCH", "$API/repos/$owner/$from", JSONObject().put("name", to).put("description", "WWGTR tools").toString(), token).ok

    fun cancelRun(token: String, owner: String, id: Long): Boolean =
        request("POST", "$API/repos/$owner/${UploaderStore.repoName}/actions/runs/$id/cancel", null, token).ok

    fun deleteRun(token: String, owner: String, id: Long): Boolean =
        request("DELETE", "$API/repos/$owner/${UploaderStore.repoName}/actions/runs/$id", null, token).ok

    fun putWorkflow(token: String, owner: String, branch: String) {
        val path = "$API/repos/$owner/${UploaderStore.repoName}/contents/.github/workflows/${UploaderStore.WORKFLOW_FILE}"
        val existing = request("GET", "$path?ref=${enc(branch)}", null, token)
        val sha = if (existing.ok) existing.json().optString("sha") else null
        val body = JSONObject().put("message", "add uploader workflow").put("content", UploaderStore.WORKFLOW_B64).put("branch", branch)
        if (!sha.isNullOrEmpty()) body.put("sha", sha)
        val r = request("PUT", path, body.toString(), token)
        if (!r.ok) throw Failure("workflow: HTTP ${r.code}")
    }

    fun deleteSecret(token: String, owner: String, name: String) {
        request("DELETE", "$API/repos/$owner/${UploaderStore.repoName}/actions/secrets/$name", null, token)
    }

    fun putSecret(token: String, owner: String, name: String, value: String) {
        val base = "$API/repos/$owner/${UploaderStore.repoName}/actions/secrets"
        val key = request("GET", "$base/public-key", null, token)
        if (!key.ok) throw Failure("secret key: HTTP ${key.code}")
        val kj = key.json()
        val sealed = SecretSealer.seal(kj.getString("key"), value)
        val r = request("PUT", "$base/$name", JSONObject().put("encrypted_value", sealed).put("key_id", kj.getString("key_id")).toString(), token)
        if (!r.ok) throw Failure("secret $name: HTTP ${r.code}")
    }

    // ---- runs

    fun dispatch(token: String, owner: String, branch: String, inputs: JSONObject) {
        val r = request(
            "POST", "$API/repos/$owner/${UploaderStore.repoName}/actions/workflows/${UploaderStore.WORKFLOW_FILE}/dispatches",
            JSONObject().put("ref", branch).put("inputs", inputs).toString(), token,
        )
        if (!r.ok) throw Failure("dispatch: HTTP ${r.code}")
    }

    class Cleanup(val runs: Int, val icons: Int)

    // entiny: deletes every finished run and any icon a failed run left behind; runs still in progress are kept
    fun cleanup(token: String, owner: String, branch: String): Cleanup {
        val base = "$API/repos/$owner/${UploaderStore.repoName}"
        var runs = 0
        for (round in 0 until 10) {
            val r = request("GET", "$base/actions/runs?per_page=100&status=completed", null, token)
            val arr = r.json().optJSONArray("workflow_runs")
            if (!r.ok || arr == null || arr.length() == 0) break
            var removed = 0
            for (i in 0 until arr.length()) {
                val id = arr.getJSONObject(i).optLong("id")
                if (id != 0L && request("DELETE", "$base/actions/runs/$id", null, token).ok) removed++
            }
            runs += removed
            if (removed == 0) break
        }
        return Cleanup(runs, cleanIcons(token, base, branch))
    }

    private fun cleanIcons(token: String, base: String, branch: String): Int {
        val list = request("GET", "$base/contents/thumbs?ref=${enc(branch)}", null, token)
        if (!list.ok) return 0
        val arr = runCatching { org.json.JSONArray(list.body) }.getOrNull() ?: return 0
        var n = 0
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val body = JSONObject().put("message", "clean up").put("sha", o.optString("sha")).put("branch", branch).toString()
            if (request("DELETE", "$base/contents/${o.optString("path")}", body, token).ok) n++
        }
        return n
    }

    class Run(val id: Long, val title: String, val status: String, val conclusion: String?, val url: String, val seconds: Int)

    fun runs(token: String, owner: String): List<Run> {
        val r = request("GET", "$API/repos/$owner/${UploaderStore.repoName}/actions/runs?per_page=50", null, token)
        if (!r.ok) return emptyList()
        val arr = r.json().optJSONArray("workflow_runs") ?: return emptyList()
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        fun ms(v: String) = runCatching { fmt.parse(v)?.time ?: 0L }.getOrDefault(0L)
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            val started = ms(o.optString("run_started_at"))
            val updated = ms(o.optString("updated_at"))
            Run(
                o.optLong("id"), o.optString("display_title"), o.optString("status"),
                o.optString("conclusion").takeIf { c -> c.isNotEmpty() && c != "null" }, o.optString("html_url"),
                if (started > 0 && updated > started) ((updated - started) / 1000).toInt() else 0,
            )
        }
    }
}
