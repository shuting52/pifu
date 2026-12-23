package shuting.top.pifu.platform

import android.content.Context
import android.webkit.CookieManager
import org.json.JSONArray
import org.json.JSONObject
import shuting.top.pifu.model.MuseAccount
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 淑婷制作机 · Muse 账号池（与画布同款思路）。
 *  - 标题始终是真实登录邮箱，缺失时显示「待读取邮箱」并允许手动补全（绝不写「账号 1/2/3」）。
 *  - Cookie 快照只在 EncryptedSharedPreferences（Android Keystore）里。
 *  - 同一邮箱再次登录会原地更新旧条目，不产生重复。
 *  - 诊断只报告真实 HTTP 结果，不编造额度数字。
 */
object AccountStore {
    private const val PREF_SECURE = "pifu_accounts_v1"
    private const val KEY_ACCOUNTS = "accounts_json"

    val MUSE_ORIGINS = listOf(
        "https://muse.ai",
        "https://www.muse.ai",
        "https://auth.muse.ai",
    )

    private fun securePrefs(ctx: Context) = SettingsStore.secureDelegate(ctx, PREF_SECURE)

    fun newId(prefix: String): String = "$prefix-${UUID.randomUUID().toString().take(8)}"

    fun loadAccounts(ctx: Context): MutableList<MuseAccount> {
        val raw = runCatching { securePrefs(ctx).getString(KEY_ACCOUNTS, null) }.getOrNull()
        val out = mutableListOf<MuseAccount>()
        if (raw.isNullOrBlank()) return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    MuseAccount(
                        id = o.optString("id", newId("acc")),
                        email = o.optString("email", ""),
                        cookies = o.optString("cookies", ""),
                        savedAt = o.optLong("savedAt", 0L),
                        nextAction = o.optString("nextAction", ""),
                        disabled = o.optBoolean("disabled", false),
                        disabledReason = o.optString("disabledReason", ""),
                        token = o.optString("token", ""),
                        isNew = o.optBoolean("isNew", false),
                    )
                )
            }
        } catch (_: Throwable) { /* corrupted → empty */ }
        return out
    }

    fun saveAccounts(ctx: Context, accounts: List<MuseAccount>) {
        val arr = JSONArray()
        for (a in accounts) {
            arr.put(
                JSONObject()
                    .put("id", a.id)
                    .put("email", a.email)
                    .put("cookies", a.cookies)
                    .put("savedAt", a.savedAt)
                    .put("nextAction", a.nextAction)
                    .put("disabled", a.disabled)
                    .put("disabledReason", a.disabledReason)
                    .put("token", a.token)
                    .put("isNew", a.isNew)
            )
        }
        runCatching { securePrefs(ctx).edit().putString(KEY_ACCOUNTS, arr.toString()).apply() }
    }

    fun activeAccountId(ctx: Context): String = SettingsStore.getActiveAccountId(ctx)

    fun setActiveAccountId(ctx: Context, id: String) = SettingsStore.setActiveAccountId(ctx, id)

    fun currentAccount(ctx: Context, accounts: List<MuseAccount>): MuseAccount? {
        if (accounts.isEmpty()) return null
        val id = activeAccountId(ctx)
        return accounts.firstOrNull { it.id == id && !it.disabled }
            ?: accounts.firstOrNull { !it.disabled }
            ?: accounts.firstOrNull { it.id == id }
            ?: accounts.first()
    }

    fun normalizeEmail(raw: String?): String = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()

    data class UpsertResult(val account: MuseAccount, val updatedExisting: Boolean, val accounts: MutableList<MuseAccount>)

    /** Insert or update by email (case-insensitive). Duplicate logins update the existing entry in place. */
    fun upsertAccount(ctx: Context, email: String, cookies: String, nextAction: String, token: String = ""): UpsertResult {
        val accounts = loadAccounts(ctx)
        val cleanEmail = email.trim()
        val norm = normalizeEmail(cleanEmail)
        // v0.1.2: when the email could not be read yet (「待读取邮箱」), update the existing
        // email-less entry in place instead of piling up duplicates on every login.
        val existingIdx = if (norm.isNotEmpty()) {
            accounts.indexOfFirst { normalizeEmail(it.email) == norm }
        } else {
            accounts.indexOfFirst { it.email.isBlank() }
        }
        val now = System.currentTimeMillis()
        val account: MuseAccount
        val updated: Boolean
        if (existingIdx >= 0) {
            val prev = accounts[existingIdx]
            account = prev.copy(
                email = cleanEmail,
                cookies = cookies,
                savedAt = now,
                nextAction = nextAction.ifBlank { prev.nextAction },
                token = token.ifBlank { prev.token },
                disabled = false,
                disabledReason = "",
                isNew = prev.isNew || (now - prev.savedAt > 12 * 3600_000L),
            )
            accounts[existingIdx] = account
            updated = true
        } else {
            account = MuseAccount(
                id = newId("acc"),
                email = cleanEmail,
                cookies = cookies,
                savedAt = now,
                nextAction = nextAction,
                token = token,
                isNew = true,
            )
            accounts.add(account)
            updated = false
        }
        // Only one entry should carry the "NEW" badge: the one just saved.
        val normalized = accounts.map { it.copy(isNew = it.id == account.id) }.toMutableList()
        saveAccounts(ctx, normalized)
        setActiveAccountId(ctx, account.id)
        return UpsertResult(account, updated, normalized)
    }

    fun update(ctx: Context, accounts: MutableList<MuseAccount>, id: String, transform: (MuseAccount) -> MuseAccount): MutableList<MuseAccount> {
        val idx = accounts.indexOfFirst { it.id == id }
        if (idx >= 0) accounts[idx] = transform(accounts[idx])
        saveAccounts(ctx, accounts)
        return accounts
    }

    fun deleteAccount(ctx: Context, accounts: MutableList<MuseAccount>, id: String): MutableList<MuseAccount> {
        accounts.removeAll { it.id == id }
        saveAccounts(ctx, accounts)
        if (activeAccountId(ctx) == id) {
            setActiveAccountId(ctx, accounts.firstOrNull { !it.disabled }?.id ?: accounts.firstOrNull()?.id.orEmpty())
        }
        return accounts
    }

    fun clearAll(ctx: Context) {
        saveAccounts(ctx, emptyList())
        setActiveAccountId(ctx, "")
        runCatching {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        }
    }

    /** Merge cookies across muse.ai / www.muse.ai / auth.muse.ai (name last wins). */
    fun snapshotCookies(): String {
        val jar = LinkedHashMap<String, String>()
        val cm = CookieManager.getInstance()
        for (origin in MUSE_ORIGINS) {
            val raw = runCatching { cm.getCookie(origin) }.getOrNull().orEmpty()
            for (piece in raw.split(";")) {
                val t = piece.trim()
                val eq = t.indexOf('=')
                if (eq <= 0) continue
                jar[t.substring(0, eq).trim()] = t.substring(eq + 1).trim()
            }
        }
        return jar.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    /** v0.1.4: true when the WebView CookieManager holds at least one cookie for https://muse.ai/. */
    fun hasMuseCookies(): Boolean {
        val raw = runCatching { CookieManager.getInstance().getCookie("https://muse.ai/") }.getOrNull().orEmpty()
        if (raw.isBlank()) return false
        return raw.split(";").any { piece ->
            val t = piece.trim()
            t.indexOf('=') > 0
        }
    }

    /** Write a stored account's cookie snapshot into the WebView cookie jar. */
    fun applyCookies(cookies: String) {
        val cm = CookieManager.getInstance()
        for (origin in MUSE_ORIGINS) {
            val current = runCatching { cm.getCookie(origin) }.getOrNull().orEmpty()
            if (current.isNotEmpty()) {
                for (piece in current.split(";")) {
                    val eq = piece.trim().indexOf('=')
                    if (eq <= 0) continue
                    val name = piece.trim().substring(0, eq).trim()
                    cm.setCookie(origin, "$name=; Max-Age=0; Path=/")
                    cm.setCookie(origin, "$name=; Max-Age=0; Path=/; Domain=.muse.ai")
                }
            }
            if (cookies.isNotBlank()) {
                for (piece in cookies.split(";")) {
                    val t = piece.trim()
                    if (t.isEmpty() || t.indexOf('=') <= 0) continue
                    cm.setCookie(origin, "$t; Path=/")
                }
            }
        }
        runCatching { cm.flush() }
    }

    fun clearWebViewCookies() {
        val cm = CookieManager.getInstance()
        for (origin in MUSE_ORIGINS) {
            val current = runCatching { cm.getCookie(origin) }.getOrNull().orEmpty()
            if (current.isEmpty()) continue
            for (piece in current.split(";")) {
                val eq = piece.trim().indexOf('=')
                if (eq <= 0) continue
                val name = piece.trim().substring(0, eq).trim()
                cm.setCookie(origin, "$name=; Max-Age=0; Path=/")
                cm.setCookie(origin, "$name=; Max-Age=0; Path=/; Domain=.muse.ai")
            }
        }
        runCatching { cm.flush() }
    }

    fun formatTime(ms: Long): String =
        if (ms <= 0) "—" else SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(ms))

    fun isNewBadge(a: MuseAccount): Boolean = a.isNew && System.currentTimeMillis() - a.savedAt < 24 * 3600_000L
}
