package shuting.top.pifu.net

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import shuting.top.pifu.model.AccountDiagnostic
import shuting.top.pifu.model.MuseAccount
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Cookie-authenticated HTTP against muse.ai.
 * Mirrors the canvas client's 5-hop redirect handling:
 *   - 301/302/303/307/308 followed manually
 *   - Set-Cookie merged into the active Cookie header on every hop
 *   - loop detection keyed by (URL + cookie header), so a 307 → same URL with a
 *     refreshed cookie is progress, not a loop
 *   - only https://muse.ai / *.muse.ai followed (never auth.muse.ai / off-domain)
 */
object MuseHttp {
    const val ORIGIN = "https://muse.ai"
    const val UA = "Mozilla/5.0 (Linux; Android 13; V2219A) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private const val REDIRECT_MAX_HOPS = 5
    private val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private val longClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .callTimeout(200, TimeUnit.SECONDS)
            .build()
    }

    data class HttpResult(
        val ok: Boolean,
        val status: Int,
        val body: String,
        val finalUrl: String,
        val redirects: Int = 0,
        val error: String = "",
        val setCookies: List<String> = emptyList(),
        val redirectLoop: Boolean = false,
        val redirectLimitReached: Boolean = false,
    )

    private fun normalizeMuseUrl(raw: String): String? = try {
        val u = URL(raw.trim())
        if (u.protocol.lowercase() != "https") null else {
            val host = (u.host ?: "").lowercase()
            if (host.isEmpty()) null else {
                val port = if (u.port == -1 || u.port == 443) "" else ":${u.port}"
                val path = u.path?.takeIf { it.isNotEmpty() } ?: "/"
                val query = u.query?.let { "?$it" } ?: ""
                "https://$host$port$path$query"
            }
        }
    } catch (_: Exception) { null }

    private fun resolveRedirect(base: String, location: String): String? = try {
        normalizeMuseUrl(URL(URL(base), location.trim()).toString())
    } catch (_: Exception) { null }

    private fun hostAllowed(host: String): Boolean {
        val h = host.lowercase()
        if (h == "auth.muse.ai" || h.endsWith(".auth.muse.ai")) return false
        return h == "muse.ai" || h.endsWith(".muse.ai")
    }

    private fun parseHttpDateMs(raw: String): Long? = try {
        val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("GMT")
        fmt.isLenient = false
        fmt.parse(raw)?.time
    } catch (_: Exception) { null }

    /** Merge Set-Cookie into a Cookie header (max-age<=0 / past expires deletes; off-domain ignored). */
    fun mergeSetCookies(cookieHeader: String, setCookies: List<String>): String {
        val jar = LinkedHashMap<String, String>()
        for (piece in cookieHeader.split(";")) {
            val t = piece.trim()
            if (t.isEmpty()) continue
            val eq = t.indexOf('=')
            if (eq <= 0) continue
            val name = t.substring(0, eq).trim()
            if (name.isNotEmpty()) jar[name] = t.substring(eq + 1).trim()
        }
        val now = System.currentTimeMillis()
        for (raw in setCookies) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val parts = line.split(";")
            val nv = parts[0]
            val eq = nv.indexOf('=')
            if (eq <= 0) continue
            val name = nv.substring(0, eq).trim()
            val value = nv.substring(eq + 1).trim()
            if (name.isEmpty()) continue
            var expired = value.isEmpty()
            var domainOk = true
            for (i in 1 until parts.size) {
                val attr = parts[i].trim()
                val low = attr.lowercase()
                when {
                    low.startsWith("max-age=") -> {
                        val secs = attr.substring(8).trim().toLongOrNull()
                        if (secs != null && secs <= 0L) expired = true
                    }
                    low.startsWith("domain=") -> {
                        val d = attr.substring(7).trim().lowercase().trimStart('.')
                        if (d.isNotEmpty() && d != "muse.ai" && !d.endsWith(".muse.ai")) domainOk = false
                    }
                    low.startsWith("expires=") -> {
                        val ms = parseHttpDateMs(attr.substring(8).trim())
                        if (ms != null && ms <= now) expired = true
                    }
                }
            }
            if (!domainOk) continue
            if (expired) jar.remove(name) else jar[name] = value
        }
        return jar.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun fetch(
        url: String,
        method: String = "GET",
        body: String? = null,
        contentType: String? = null,
        cookieHeader: String = "",
        token: String = "",
        extraHeaders: Map<String, String> = emptyMap(),
        maxHops: Int = REDIRECT_MAX_HOPS,
    ): HttpResult {
        val initialUrl = normalizeMuseUrl(url)
            ?: return HttpResult(false, 0, "", url, error = "只允许 https://muse.ai 或 *.muse.ai")
        val activeHeaders = LinkedHashMap<String, String>()
        var hasUa = false
        var hasOrigin = false
        var hasReferer = false
        var hasAuth = false
        for ((k, v) in extraHeaders) {
            val low = k.lowercase()
            if (low == "cookie" || low == "host" || low == "content-length" ||
                low == "accept-encoding" || low == "connection"
            ) continue
            activeHeaders[k] = v
            when (low) {
                "user-agent" -> hasUa = true
                "origin" -> hasOrigin = true
                "referer" -> hasReferer = true
                "authorization" -> hasAuth = true
            }
        }
        if (!hasUa) activeHeaders["User-Agent"] = UA
        if (!hasOrigin) activeHeaders["Origin"] = ORIGIN
        if (!hasReferer) activeHeaders["Referer"] = "$ORIGIN/"
        if (cookieHeader.isNotBlank()) activeHeaders["Cookie"] = cookieHeader
        if (token.isNotBlank() && !hasAuth) activeHeaders["Authorization"] = "Bearer $token"
        if (contentType != null) activeHeaders["Content-Type"] = contentType

        var activeMethod = method.uppercase()
        var activeBody = body
        var currentUrl = initialUrl
        var redirects = 0
        val visited = LinkedHashMap<String, String>()
        visited[currentUrl] = activeHeaders["Cookie"] ?: ""
        val allSetCookies = ArrayList<String>()

        try {
            while (true) {
                val builder = Request.Builder().url(currentUrl)
                for ((k, v) in activeHeaders) builder.header(k, v)
                val sendsBody = activeBody != null && activeMethod != "GET" && activeMethod != "HEAD"
                val requestBody = if (sendsBody) {
                    val ct = activeHeaders.entries
                        .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                        ?.value?.takeIf { it.isNotBlank() } ?: "text/plain;charset=UTF-8"
                    activeBody!!.toByteArray(Charsets.UTF_8).toRequestBody(ct.toMediaType())
                } else null
                builder.method(activeMethod, requestBody)

                client.newCall(builder.build()).execute().use { resp ->
                    val code = resp.code
                    val setCookies = resp.headers("Set-Cookie")
                    if (setCookies.isNotEmpty()) {
                        for (sc in setCookies) if (allSetCookies.size < 32) allSetCookies.add(sc)
                        val before = activeHeaders["Cookie"] ?: ""
                        val merged = mergeSetCookies(before, setCookies)
                        if (merged != before) activeHeaders["Cookie"] = merged
                    }
                    val nextCookie = activeHeaders["Cookie"] ?: ""
                    val location = resp.header("Location") ?: ""
                    val resolvedUrl = resp.request.url.toString()
                    val text = if (code in REDIRECT_STATUSES) "" else (resp.body?.string() ?: "")

                    if (code in REDIRECT_STATUSES && location.isNotBlank()) {
                        val target = resolveRedirect(resolvedUrl, location)
                        val targetHost = try { URL(target ?: "https://invalid.local").host?.lowercase().orEmpty() } catch (_: Exception) { "" }
                        if (target != null && hostAllowed(targetHost)) {
                            if (visited.containsKey(target) && visited[target] == nextCookie) {
                                return HttpResult(false, code, "", resolvedUrl, redirects, "检测到循环跳转", allSetCookies, redirectLoop = true)
                            }
                            if (redirects >= maxHops) {
                                return HttpResult(false, code, "", resolvedUrl, redirects, "重定向超过 $maxHops 跳", allSetCookies, redirectLimitReached = true)
                            }
                            // 303 (and 301/302 for non-GET) → GET without body; 307/308 keep method + body.
                            if (code == 303 || ((code == 301 || code == 302) && activeMethod != "GET" && activeMethod != "HEAD")) {
                                activeMethod = "GET"
                                activeBody = null
                                activeHeaders.keys.filter {
                                    it.equals("Content-Type", ignoreCase = true) ||
                                        it.equals("Content-Length", ignoreCase = true) ||
                                        it.equals("Next-Action", ignoreCase = true)
                                }.forEach { activeHeaders.remove(it) }
                            }
                            currentUrl = target
                            visited[target] = nextCookie
                            redirects += 1
                        } else {
                            return HttpResult(false, code, "", resolvedUrl, redirects, "重定向到站外或 auth 主机，已停止", allSetCookies)
                        }
                    } else {
                        return HttpResult(code in 200..399, code, text, resolvedUrl, redirects, "", allSetCookies)
                    }
                }
            }
        } catch (e: Exception) {
            return HttpResult(false, 0, "", currentUrl, redirects, e.message ?: e.javaClass.simpleName, allSetCookies)
        }
    }

    // ------------------------------------------------------------ Email helpers

    private val EMAIL_RE = Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
    private val EMAIL_SCAN = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val EMAIL_KEYS = listOf("email", "email_address", "emailAddress", "user_email", "userEmail", "contact_email", "login_email", "mail")

    fun isValidUserEmail(raw: String?): Boolean {
        val e = raw?.trim().orEmpty()
        if (e.length !in 5..120 || !EMAIL_RE.matches(e)) return false
        val low = e.lowercase()
        val blocked = listOf("noreply", "no-reply", "example.com", "example.org", "sentry", "wixpress", "@muse.ai", "@email.", "@images.")
        if (blocked.any { low.contains(it) }) return false
        if (low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".webp") || low.endsWith(".svg")) return false
        return true
    }

    fun extractEmailDeep(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        try {
            val node: Any? = when {
                text.startsWith("{") -> JSONObject(text)
                text.startsWith("[") -> JSONArray(text)
                else -> null
            }
            if (node != null) {
                val found = searchJson(node, 0)
                if (found != null && isValidUserEmail(found)) return found
            }
        } catch (_: Throwable) { /* not json */ }
        for (m in EMAIL_SCAN.findAll(text).take(40)) {
            val e = m.value.trimEnd('.', ',', ';', '"', '\'')
            if (isValidUserEmail(e)) return e
        }
        return null
    }

    private fun searchJson(node: Any?, depth: Int): String? {
        if (depth > 7 || node == null) return null
        when (node) {
            is JSONObject -> {
                for (k in EMAIL_KEYS) {
                    if (node.has(k) && !node.isNull(k)) {
                        val v = node.optString(k, "").trim()
                        if (isValidUserEmail(v)) return v
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = node.opt(k)
                    if (v is JSONObject || v is JSONArray) {
                        val r = searchJson(v, depth + 1)
                        if (r != null) return r
                    }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val v = node.opt(i)
                    if (v is JSONObject || v is JSONArray) {
                        val r = searchJson(v, depth + 1)
                        if (r != null) return r
                    }
                }
            }
        }
        return null
    }

    // ------------------------------------------------------------ v0.1.3 strict session proof

    private fun nonFakeId(raw: String): Boolean {
        val s = raw.trim().lowercase()
        if (s.isEmpty() || s == "null" || s == "0" || s == "false" || s == "undefined" || s == "none") return false
        if (s == "guest" || s == "anonymous" || s == "anon" || s == "guest_user" || s == "guestuser") return false
        if (s.startsWith("guest_") || s.startsWith("guest-") || s.startsWith("anon_") || s.startsWith("anon-") || s.startsWith("anonymous")) return false
        return true
    }

    private val AUTH_FLAG_KEYS = listOf(
        "authenticated", "isAuthenticated", "is_authenticated",
        "loggedIn", "isLoggedIn", "logged_in", "is_logged_in",
    )

    private fun isGuestMarker(o: JSONObject): Boolean {
        for (k in listOf("guest", "isGuest", "is_guest", "anonymous", "isAnonymous", "is_anonymous")) {
            if (o.has(k) && !o.isNull(k) && o.optBoolean(k, false)) return true
        }
        for (k in listOf("role", "type", "kind", "userType", "user_type", "accountType", "account_type")) {
            val t = o.optString(k, "").trim().lowercase()
            if (t == "guest" || t == "anonymous" || t == "anon") return true
        }
        return false
    }

    /** A single object that really looks like an authenticated user record. */
    private fun looksLikeRealUserRecord(o: JSONObject): Boolean {
        if (o.length() == 0 || isGuestMarker(o)) return false
        // An explicit logged-out flag on the record itself must never count as logged in.
        for (k in AUTH_FLAG_KEYS) {
            if (o.has(k) && !o.isNull(k) && !o.optBoolean(k, false)) return false
        }
        for (k in EMAIL_KEYS) {
            if (o.has(k) && !o.isNull(k)) {
                val v = o.optString(k, "").trim()
                if (isValidUserEmail(v)) return true
            }
        }
        var hasId = false
        for (k in listOf("id", "user_id", "userId", "uid")) {
            if (o.has(k) && !o.isNull(k)) {
                val v = o.opt(k)?.toString()?.trim().orEmpty()
                if (nonFakeId(v)) { hasId = true; break }
            }
        }
        val authFlag = AUTH_FLAG_KEYS.any { o.optBoolean(it, false) }
        return hasId && authFlag
    }

    /**
     * v0.1.3: strict positive authentication proof for a Muse session response.
     * Requires a non-empty JSON object carrying a REAL user record: a valid user email,
     * or a real id/userId paired with an authenticated flag. Anonymous `{}` / `null` /
     * guest / logged-out payloads always return false.
     */
    fun verifySessionBody(raw: String?, email: String? = null): Boolean {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text == "null" || text == "{}" || text == "[]") return false
        return try {
            val root = when {
                text.startsWith("{") -> JSONObject(text)
                text.startsWith("[") -> JSONArray(text).optJSONObject(0) ?: return false
                else -> return false
            }
            if (root.length() == 0) return false
            fun checkObj(o: JSONObject, depth: Int): Boolean {
                if (depth > 3 || o.length() == 0) return false
                if (isGuestMarker(o)) return false
                if (looksLikeRealUserRecord(o)) return true
                val keys = o.keys()
                while (keys.hasNext()) {
                    val v = o.opt(keys.next())
                    if (v is JSONObject && checkObj(v, depth + 1)) return true
                }
                return false
            }
            if (checkObj(root, 0)) return true
            for (k in listOf("users", "accounts", "sessions", "data")) {
                val arr = root.optJSONArray(k) ?: continue
                for (i in 0 until minOf(arr.length(), 8)) {
                    val o = arr.optJSONObject(i) ?: continue
                    if (checkObj(o, 1)) return true
                }
            }
            false
        } catch (_: Throwable) { false }
    }

    fun hasVerifiedUser(raw: String): Boolean {
        if (raw.isBlank()) return false
        return try {
            val root = JSONObject(raw)
            fun looksLikeUser(o: JSONObject): Boolean {
                for (k in listOf("id", "user_id", "userId", "uid", "email", "username", "handle")) {
                    val v = o.optString(k, "").trim()
                    if (v.isNotEmpty() && v != "null" && v != "0" && v != "false") return true
                }
                if (o.optBoolean("authenticated", false) || o.optBoolean("loggedIn", false)) return true
                for (k in listOf("name", "display_name", "displayName")) {
                    val v = o.optString(k, "").trim()
                    if (v.isNotEmpty() && v != "null") return true
                }
                return false
            }
            for (k in listOf("user", "profile", "account", "data", "me", "viewer", "currentUser", "session")) {
                val nested = root.optJSONObject(k)
                if (nested != null && nested.length() > 0 && looksLikeUser(nested)) return true
            }
            for (k in listOf("id", "user_id", "userId", "uid", "email", "username", "handle")) {
                val v = root.optString(k, "").trim()
                if (v.isNotEmpty() && v != "null" && v != "0" && v != "false") return true
            }
            false
        } catch (_: Throwable) { false }
    }

    /** Legacy /api/me probe used by the WebView login screen. */
    fun fetchMe(cookie: String): HttpResult {
        if (cookie.isBlank()) return HttpResult(false, 0, "", "", error = "没有 Cookie")
        return fetch("$ORIGIN/api/me", cookieHeader = cookie, extraHeaders = mapOf("Accept" to "application/json"))
    }

    data class SessionProbe(
        val ok: Boolean,
        val status: Int,
        val body: String,
        val endpoint: String,
        val error: String = "",
        val email: String = "",
    )

    /**
     * v0.1.3: strict real session check across /api/me, /api/auth/session and /api/profile.
     * Only HTTP 200 + a REAL authenticated user record (valid email, or real id + authenticated
     * flag) counts as logged in. Anonymous `{}` / `null` / guest sessions — such as the temporary
     * session while the OTP screen is still pending — are NEVER treated as logged in.
     */
    fun probeSession(cookie: String): SessionProbe {
        if (cookie.isBlank()) return SessionProbe(false, 0, "", "", "没有 Cookie")
        val endpoints = listOf("/api/me", "/api/auth/session", "/api/profile")
        var last = SessionProbe(false, 0, "", endpoints.first(), "无响应")
        for (ep in endpoints) {
            val r = fetch("$ORIGIN$ep", cookieHeader = cookie, extraHeaders = mapOf("Accept" to "application/json"))
            val email = extractEmailDeep(r.body)?.takeIf { isValidUserEmail(it) }
            val verified = r.status == 200 && verifySessionBody(r.body, email)
            if (verified) return SessionProbe(true, r.status, r.body, ep, "", email.orEmpty())
            last = SessionProbe(false, r.status, r.body, ep, r.error)
        }
        return last
    }

    // ------------------------------------------------------------ Session / quota

    private data class QuotaFields(
        val plan: String = "",
        val remainingPercent: Int? = null,
        val quotaStatus: String = "",
    )

    /** Deep-scan arbitrary Muse JSON for quota/subscription numbers (never fabricates values). */
    private fun extractQuota(raw: String?): QuotaFields {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || !text.startsWith("{")) return QuotaFields()
        return try {
            extractQuotaFromNode(JSONObject(text), 0) ?: QuotaFields()
        } catch (_: Throwable) { QuotaFields() }
    }

    private fun extractQuotaFromNode(node: Any?, depth: Int): QuotaFields? {
        if (depth > 7 || node == null) return null
        when (node) {
            is JSONObject -> {
                val state = node.optString("state", "")
                val percentUsed = when {
                    node.has("percentUsed") && !node.isNull("percentUsed") -> node.optDouble("percentUsed", Double.NaN)
                    node.has("percent_used") && !node.isNull("percent_used") -> node.optDouble("percent_used", Double.NaN)
                    else -> Double.NaN
                }
                val status = node.optString("quotaStatus", "").ifBlank { node.optString("quota_status", "") }
                if (!percentUsed.isNaN() || status.isNotBlank() || state.equals("UNLIMITED", true)) {
                    val unlimited = state.equals("UNLIMITED", true)
                    val remaining = if (percentUsed.isNaN() || unlimited) null else (100.0 - percentUsed).toInt().coerceIn(0, 100)
                    val plan = node.optString("subscriptionType", "").ifBlank { node.optString("plan", "") }
                        .ifBlank { node.optString("planName", "") }.ifBlank { node.optString("usageRowLabel", "") }
                    if (plan.isNotBlank() || remaining != null || status.isNotBlank() || unlimited) {
                        return QuotaFields(plan, remaining, status.ifBlank { if (unlimited) "UNLIMITED" else "" })
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val v = node.opt(keys.next())
                    if (v is JSONObject || v is JSONArray) {
                        val r = extractQuotaFromNode(v, depth + 1)
                        if (r != null) return r
                    }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val r = extractQuotaFromNode(node.opt(i), depth + 1)
                    if (r != null) return r
                }
            }
        }
        return null
    }

    /**
     * Real session / quota diagnostic for an account (cookies only, no fake numbers).
     * Probes GET /api/me first, then identity + quota endpoints until one answers.
     */
    fun probeAccount(account: MuseAccount): AccountDiagnostic {
        val now = System.currentTimeMillis()
        if (account.cookies.isBlank()) {
            return AccountDiagnostic(0, "本地没有保存登录 Cookie，请重新登录", now, account.email)
        }
        val me = fetchMe(account.cookies)
        val email = me.takeIf { it.ok }?.let { extractEmailDeep(it.body) }
        val verified = me.ok && hasVerifiedUser(me.body)
        var quota = me.takeIf { it.ok }?.let { extractQuota(it.body) } ?: QuotaFields()
        var lastStatus = me.status

        if (me.status == 0) {
            return AccountDiagnostic(0, "网络错误（${me.error.ifBlank { "连接失败" }}）", now, account.email)
        }
        if (me.status == 401 || me.status == 403) {
            return AccountDiagnostic(me.status, "HTTP ${me.status} · 登录已失效，请重新登录", now, account.email)
        }
        if (me.status in 300..399 || me.redirectLoop) {
            return AccountDiagnostic(me.status, "HTTP ${me.status} · 跳转到登录页（会话已过期）", now, account.email)
        }

        // Look for real quota fields when /api/me didn't carry them.
        if (quota.remainingPercent == null && quota.quotaStatus.isBlank() && quota.plan.isBlank()) {
            val endpoints = listOf("/api/auth/session", "/api/profile", "/api/subscription", "/api/quota", "/api/usage", "/api/billing")
            for (ep in endpoints) {
                val r = fetch("$ORIGIN$ep", cookieHeader = account.cookies, extraHeaders = mapOf("Accept" to "application/json"))
                if (r.status != 0) lastStatus = r.status
                if (r.ok) {
                    val q = extractQuota(r.body)
                    if (q.remainingPercent != null || q.quotaStatus.isNotBlank() || q.plan.isNotBlank()) {
                        quota = q
                        break
                    }
                }
            }
        }

        val summary = buildString {
            if (verified) {
                append("HTTP ${me.status} · 会话有效")
                if (!email.isNullOrBlank()) append(" · $email")
            } else if (me.ok) {
                append("HTTP ${me.status} · 未登录（返回了匿名会话）")
            } else {
                append("HTTP $lastStatus · 服务端异常，稍后再试")
            }
            if (quota.plan.isNotBlank()) append(" · 方案 ${quota.plan}")
            if (quota.quotaStatus.isNotBlank()) append(" · ${quota.quotaStatus}")
            quota.remainingPercent?.let { append(" · 剩余 $it%") }
        }
        return AccountDiagnostic(
            httpStatus = me.status,
            summary = summary,
            at = now,
            email = email ?: account.email,
            planLabel = quota.plan,
            remainingPercent = quota.remainingPercent,
            quotaStatus = quota.quotaStatus,
            rawExcerpt = me.body.take(400),
        )
    }

    /** Download a URL (muse.ai / blob) with the given cookie header. */
    fun download(url: String, cookieHeader: String = ""): ByteArray? {
        return try {
            val b = Request.Builder().url(url)
                .header("User-Agent", UA)
            if (cookieHeader.isNotBlank()) b.header("Cookie", cookieHeader)
            longClient.newCall(b.build()).execute().use { r ->
                if (!r.isSuccessful) null else r.body?.bytes()
            }
        } catch (_: Throwable) { null }
    }
}
