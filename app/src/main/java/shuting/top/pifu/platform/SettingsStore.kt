package shuting.top.pifu.platform

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Local settings. API keys / anything secret go through EncryptedSharedPreferences
 * (Android Keystore, AES-256-GCM). Non-secret preferences stay in plain prefs.
 *
 * v0.1.1 hardening: on some vivo / OEM devices Android Keystore or Tink throws
 * (AEADBadTagException, KeyStoreException, "Keystore key generation failed", or
 * a corrupted keyset). Every read / write is now wrapped so a broken Keystore
 * can NEVER crash the app on launch: we fall back to app-private MODE_PRIVATE
 * SharedPreferences and keep working.
 */
object SettingsStore {
    private const val SECURE_NAME = "pifu_secure_v1"
    private const val PLAIN_NAME = "pifu_plain_v1"

    private const val K_API_KEY = "muse_api_key"
    private const val K_BASE_URL = "muse_api_base_url"
    private const val K_MODEL = "muse_api_model"
    private const val K_UPDATE_URL = "update_url"
    private const val K_BACKDROP = "backdrop_style"
    private const val K_SKIN_NAME = "skin_name"
    private const val K_STYLE_PROMPT = "style_prompt"
    private const val K_STYLE_PRESET = "style_preset"
    private const val K_IMAGE_MODEL = "image_model"
    private const val K_KEYCAP_PRESET = "keycap_preset"
    private const val K_ACTIVE_ACCOUNT = "active_account_id"
    private const val K_LAST_UPDATE_CHECK = "last_update_check_at"

    const val DEFAULT_BASE_URL = "https://api.meta.ai/v1"
    const val DEFAULT_UPDATE_URL =
        "https://github.com/shuting52/pifu/releases/latest/download/version.json"

    @Volatile private var secure: SharedPreferences? = null
    @Volatile private var secureBroken: Boolean = false
    @Volatile private var secureFallback: SharedPreferences? = null
    @Volatile private var plain: SharedPreferences? = null

    private fun fallbackPrefs(ctx: Context): SharedPreferences? = runCatching {
        secureFallback ?: ctx.applicationContext
            .getSharedPreferences(SECURE_NAME + "_fallback", Context.MODE_PRIVATE)
            .also { secureFallback = it }
    }.getOrNull()

    private fun secureOf(ctx: Context): SharedPreferences {
        secure?.let { return it }
        if (secureBroken) {
            fallbackPrefs(ctx)?.let { return it }
        }
        synchronized(this) {
            secure?.let { return it }
            if (!secureBroken) {
                val app = ctx.applicationContext
                val created = runCatching {
                    val key = MasterKey.Builder(app)
                        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                        .build()
                    EncryptedSharedPreferences.create(
                        app,
                        SECURE_NAME,
                        key,
                        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                    )
                }.getOrNull()
                if (created != null) {
                    secure = created
                    return created
                }
                secureBroken = true
            }
            // Keystore unusable (rare OEM issue) → keep the app working with app-private plain prefs.
            val fb = runCatching {
                ctx.applicationContext.getSharedPreferences(SECURE_NAME + "_fallback", Context.MODE_PRIVATE)
            }.getOrNull()
            if (fb != null) secureFallback = fb
            return fb ?: error("SharedPreferences unavailable")
        }
    }

    /** Read from encrypted prefs; if anything throws, permanently fall back to plain prefs. */
    private fun <T> secureRead(ctx: Context, default: T, block: (SharedPreferences) -> T): T {
        val prefs = runCatching { secureOf(ctx) }.getOrNull()
        if (prefs != null) {
            val v = runCatching { block(prefs) }.getOrNull()
            if (v != null) return v
            // Encrypted prefs created but unreadable → mark broken and retry with fallback once.
            secureBroken = true
            secure = null
        }
        val fb = fallbackPrefs(ctx) ?: return default
        return runCatching { block(fb) }.getOrDefault(default)
    }

    private fun secureWrite(ctx: Context, block: (SharedPreferences) -> Unit) {
        val prefs = runCatching { secureOf(ctx) }.getOrNull()
        if (prefs != null) {
            if (runCatching { block(prefs) }.isSuccess) return
            secureBroken = true
            secure = null
        }
        fallbackPrefs(ctx)?.let { fb -> runCatching { block(fb) } }
    }

    private val delegates = HashMap<String, SharedPreferences>()

    /** Extra encrypted prefs files (e.g. the Muse account pool). Never throws. */
    @Synchronized
    fun secureDelegate(ctx: Context, name: String): SharedPreferences {
        delegates[name]?.let { return it }
        val app = ctx.applicationContext
        val created = runCatching {
            val key = MasterKey.Builder(app)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                app,
                name,
                key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }.getOrNull() ?: runCatching {
            app.getSharedPreferences(name + "_fallback", Context.MODE_PRIVATE)
        }.getOrElse {
            app.getSharedPreferences("pifu_fallback_" + name.hashCode(), Context.MODE_PRIVATE)
        }
        delegates[name] = created
        return created
    }

    private fun plainOf(ctx: Context): SharedPreferences? {
        plain?.let { return it }
        synchronized(this) {
            plain?.let { return it }
            val p = runCatching {
                ctx.applicationContext.getSharedPreferences(PLAIN_NAME, Context.MODE_PRIVATE)
            }.getOrNull()
            if (p != null) plain = p
            return p
        }
    }

    private fun <T> plainRead(ctx: Context, default: T, block: (SharedPreferences) -> T): T {
        val p = runCatching { plainOf(ctx) }.getOrNull() ?: return default
        return runCatching { block(p) }.getOrDefault(default)
    }

    private fun plainWrite(ctx: Context, block: (SharedPreferences) -> Unit) {
        val p = runCatching { plainOf(ctx) }.getOrNull() ?: return
        runCatching { block(p) }
    }

    fun getApiKey(ctx: Context): String =
        secureRead(ctx, "") { it.getString(K_API_KEY, "").orEmpty() }
    fun setApiKey(ctx: Context, v: String) =
        secureWrite(ctx) { it.edit().putString(K_API_KEY, v.trim()).apply() }

    fun getBaseUrl(ctx: Context): String =
        plainRead(ctx, DEFAULT_BASE_URL) { it.getString(K_BASE_URL, DEFAULT_BASE_URL).orEmpty() }
            .ifBlank { DEFAULT_BASE_URL }
    fun setBaseUrl(ctx: Context, v: String) =
        plainWrite(ctx) { it.edit().putString(K_BASE_URL, v.trim()).apply() }

    fun getApiModel(ctx: Context): String =
        plainRead(ctx, "muse-image-2.0") { it.getString(K_MODEL, "muse-image-2.0").orEmpty() }
            .ifBlank { "muse-image-2.0" }
    fun setApiModel(ctx: Context, v: String) =
        plainWrite(ctx) { it.edit().putString(K_MODEL, v.trim()).apply() }

    fun getImageModel(ctx: Context): String =
        plainRead(ctx, "muse-image-2.0") { it.getString(K_IMAGE_MODEL, "muse-image-2.0").orEmpty() }
            .ifBlank { "muse-image-2.0" }
    fun setImageModel(ctx: Context, v: String) =
        plainWrite(ctx) { it.edit().putString(K_IMAGE_MODEL, v.trim()).apply() }

    fun getUpdateUrl(ctx: Context): String =
        plainRead(ctx, DEFAULT_UPDATE_URL) { it.getString(K_UPDATE_URL, DEFAULT_UPDATE_URL).orEmpty() }
            .ifBlank { DEFAULT_UPDATE_URL }
    fun setUpdateUrl(ctx: Context, v: String) =
        plainWrite(ctx) { it.edit().putString(K_UPDATE_URL, v.trim()).apply() }

    /** v0.1.3: timestamp of the last update check, used to throttle the launch auto-check. */
    fun getLastUpdateCheckAt(ctx: Context): Long =
        plainRead(ctx, 0L) { it.getLong(K_LAST_UPDATE_CHECK, 0L) }
    fun setLastUpdateCheckAt(ctx: Context, v: Long) =
        plainWrite(ctx) { it.edit().putLong(K_LAST_UPDATE_CHECK, v).apply() }

    fun getBackdrop(ctx: Context): Int =
        plainRead(ctx, 0) { it.getInt(K_BACKDROP, 0).coerceIn(0, 1) }
    fun setBackdrop(ctx: Context, v: Int) =
        plainWrite(ctx) { it.edit().putInt(K_BACKDROP, v).apply() }

    fun getSkinName(ctx: Context): String =
        plainRead(ctx, "") { it.getString(K_SKIN_NAME, "").orEmpty() }
    fun setSkinName(ctx: Context, v: String) =
        plainWrite(ctx) { it.edit().putString(K_SKIN_NAME, v).apply() }

    fun getStylePrompt(ctx: Context): String =
        plainRead(ctx, "") { it.getString(K_STYLE_PROMPT, "").orEmpty() }
    fun setStylePrompt(ctx: Context, v: String) =
        plainWrite(ctx) { it.edit().putString(K_STYLE_PROMPT, v).apply() }

    fun getStylePreset(ctx: Context): String =
        plainRead(ctx, "LiquidGlass") { it.getString(K_STYLE_PRESET, "LiquidGlass").orEmpty() }
            .ifBlank { "LiquidGlass" }
    fun setStylePreset(ctx: Context, v: String) =
        plainWrite(ctx) { it.edit().putString(K_STYLE_PRESET, v).apply() }

    fun getKeycapPreset(ctx: Context): String =
        plainRead(ctx, "") { it.getString(K_KEYCAP_PRESET, "").orEmpty() }
    fun setKeycapPreset(ctx: Context, v: String) =
        plainWrite(ctx) { it.edit().putString(K_KEYCAP_PRESET, v.trim()).apply() }

    fun getActiveAccountId(ctx: Context): String =
        plainRead(ctx, "") { it.getString(K_ACTIVE_ACCOUNT, "").orEmpty() }
    fun setActiveAccountId(ctx: Context, v: String) =
        plainWrite(ctx) { it.edit().putString(K_ACTIVE_ACCOUNT, v).apply() }
}
