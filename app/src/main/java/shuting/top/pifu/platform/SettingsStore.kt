package shuting.top.pifu.platform

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Local settings. API keys / anything secret go through EncryptedSharedPreferences
 * (Android Keystore, AES-256-GCM). Non-secret preferences stay in plain prefs.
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
    private const val K_ACTIVE_ACCOUNT = "active_account_id"

    const val DEFAULT_BASE_URL = "https://api.meta.ai/v1"
    const val DEFAULT_UPDATE_URL =
        "https://github.com/shuting52/ime-skin-maker/releases/latest/download/version.json"

    @Volatile private var secure: SharedPreferences? = null
    @Volatile private var secureFallback: SharedPreferences? = null
    @Volatile private var plain: SharedPreferences? = null

    private fun secureOf(ctx: Context): SharedPreferences {
        secure?.let { return it }
        synchronized(this) {
            secure?.let { return it }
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
            // Keystore unusable (rare OEM issue) → keep the app working with app-private plain prefs.
            val fb = app.getSharedPreferences(SECURE_NAME + "_fallback", Context.MODE_PRIVATE)
            secureFallback = fb
            return fb
        }
    }

    private val delegates = HashMap<String, SharedPreferences>()

    /** Extra encrypted prefs files (e.g. the Muse account pool). */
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
        }.getOrNull() ?: app.getSharedPreferences(name + "_fallback", Context.MODE_PRIVATE)
        delegates[name] = created
        return created
    }

    private fun plainOf(ctx: Context): SharedPreferences {
        plain?.let { return it }
        synchronized(this) {
            plain?.let { return it }
            val p = ctx.applicationContext.getSharedPreferences(PLAIN_NAME, Context.MODE_PRIVATE)
            plain = p
            return p
        }
    }

    fun getApiKey(ctx: Context): String = secureOf(ctx).getString(K_API_KEY, "").orEmpty()
    fun setApiKey(ctx: Context, v: String) = secureOf(ctx).edit().putString(K_API_KEY, v.trim()).apply()

    fun getBaseUrl(ctx: Context): String =
        plainOf(ctx).getString(K_BASE_URL, DEFAULT_BASE_URL).orEmpty().ifBlank { DEFAULT_BASE_URL }
    fun setBaseUrl(ctx: Context, v: String) = plainOf(ctx).edit().putString(K_BASE_URL, v.trim()).apply()

    fun getApiModel(ctx: Context): String =
        plainOf(ctx).getString(K_MODEL, "muse-image-2.0").orEmpty().ifBlank { "muse-image-2.0" }
    fun setApiModel(ctx: Context, v: String) = plainOf(ctx).edit().putString(K_MODEL, v.trim()).apply()

    fun getImageModel(ctx: Context): String =
        plainOf(ctx).getString(K_IMAGE_MODEL, "muse-image-2.0").orEmpty().ifBlank { "muse-image-2.0" }
    fun setImageModel(ctx: Context, v: String) = plainOf(ctx).edit().putString(K_IMAGE_MODEL, v.trim()).apply()

    fun getUpdateUrl(ctx: Context): String =
        plainOf(ctx).getString(K_UPDATE_URL, DEFAULT_UPDATE_URL).orEmpty().ifBlank { DEFAULT_UPDATE_URL }
    fun setUpdateUrl(ctx: Context, v: String) = plainOf(ctx).edit().putString(K_UPDATE_URL, v.trim()).apply()

    fun getBackdrop(ctx: Context): Int = plainOf(ctx).getInt(K_BACKDROP, 0)
    fun setBackdrop(ctx: Context, v: Int) = plainOf(ctx).edit().putInt(K_BACKDROP, v).apply()

    fun getSkinName(ctx: Context): String =
        plainOf(ctx).getString(K_SKIN_NAME, "").orEmpty()
    fun setSkinName(ctx: Context, v: String) = plainOf(ctx).edit().putString(K_SKIN_NAME, v).apply()

    fun getStylePrompt(ctx: Context): String =
        plainOf(ctx).getString(K_STYLE_PROMPT, "").orEmpty()
    fun setStylePrompt(ctx: Context, v: String) = plainOf(ctx).edit().putString(K_STYLE_PROMPT, v).apply()

    fun getStylePreset(ctx: Context): String =
        plainOf(ctx).getString(K_STYLE_PRESET, "LiquidGlass").orEmpty().ifBlank { "LiquidGlass" }
    fun setStylePreset(ctx: Context, v: String) = plainOf(ctx).edit().putString(K_STYLE_PRESET, v).apply()

    fun getActiveAccountId(ctx: Context): String =
        plainOf(ctx).getString(K_ACTIVE_ACCOUNT, "").orEmpty()
    fun setActiveAccountId(ctx: Context, v: String) =
        plainOf(ctx).edit().putString(K_ACTIVE_ACCOUNT, v).apply()
}
