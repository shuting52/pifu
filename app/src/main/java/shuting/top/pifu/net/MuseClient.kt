package shuting.top.pifu.net

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import shuting.top.pifu.model.ImageRole
import shuting.top.pifu.model.MuseApiConfig
import shuting.top.pifu.model.MuseImageModel
import java.util.concurrent.TimeUnit

class MuseGenException(message: String) : Exception(message)

/**
 * Secondary fallback path: documented Meta Model API (`/v1/images/generations`)
 * with a user-supplied API key. Primary path is the logged-in Muse account
 * session (see MuseWebGenerator).
 */
object MuseClient {
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .callTimeout(210, TimeUnit.SECONDS)
            .build()
    }

    private val JSON = "application/json; charset=utf-8".toMediaType()

    data class ApiImageResult(val bitmap: Bitmap, val revisedPrompt: String)

    suspend fun generateWithApiKey(cfg: MuseApiConfig, prompt: String, size: String): ApiImageResult =
        withContext(Dispatchers.IO) {
            if (cfg.apiKey.isBlank()) throw MuseGenException("还没有配置 Muse API Key。可以在「设置 → API Key 备用通道」填写，或先登录 Muse 账号用网页会话生成。")
            val base = cfg.baseUrl.trim().trimEnd('/').ifBlank { "https://api.meta.ai/v1" }
            val url = "$base/images/generations"
            val payload = JSONObject()
                .put("model", cfg.model.ifBlank { "muse-image-2.0" })
                .put("prompt", prompt)
                .put("n", 1)
                .put("size", size)
                .put("response_format", "b64_json")
                .put("output_format", "png")
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${cfg.apiKey.trim()}")
                .header("Accept", "application/json")
                .post(payload.toString().toRequestBody(JSON))
                .build()
            val (code, body) = try {
                client.newCall(req).execute().use { it.code to (it.body?.string().orEmpty()) }
            } catch (e: Exception) {
                throw MuseGenException("连接 $url 失败：${e.message ?: e.javaClass.simpleName}")
            }
            if (code !in 200..299) {
                val msg = runCatching {
                    val j = JSONObject(body)
                    val err = j.optJSONObject("error")
                    err?.optString("message")?.takeIf { it.isNotBlank() }
                        ?: j.optString("message").takeIf { it.isNotBlank() }
                        ?: j.optString("error").takeIf { it.isNotBlank() }
                }.getOrNull() ?: body.take(240)
                val hint = when (code) {
                    401, 403 -> "API Key 无效或已过期"
                    404 -> "接口地址不存在（请检查 Base URL）"
                    429 -> "请求太频繁或额度不足"
                    else -> "服务返回错误"
                }
                throw MuseGenException("HTTP $code · $hint：$msg")
            }
            parseImageResponse(body, cfg.apiKey.trim())
        }

    private fun parseImageResponse(body: String, apiKey: String): ApiImageResult {
        val root = try { JSONObject(body) } catch (_: Throwable) { throw MuseGenException("响应不是 JSON：${body.take(200)}") }
        val data = root.optJSONArray("data") ?: throw MuseGenException("响应里没有 data：${body.take(200)}")
        if (data.length() == 0) throw MuseGenException("响应里没有图片")
        val item = data.optJSONObject(0) ?: throw MuseGenException("响应 data[0] 为空")
        val revised = item.optString("revised_prompt", "")
        val b64 = item.optString("b64_json", "").trim()
        val bytes: ByteArray = if (b64.isNotEmpty()) {
            try { Base64.decode(b64, Base64.DEFAULT) } catch (_: Throwable) { throw MuseGenException("图片 base64 解码失败") }
        } else {
            val url = item.optString("url", "").trim()
            if (url.isEmpty()) throw MuseGenException("响应里没有 b64_json 或 url")
            val req = Request.Builder().url(url).header("Authorization", "Bearer $apiKey").build()
            val dl = runCatching { client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.bytes() else null } }.getOrNull()
            dl ?: throw MuseGenException("下载图片 url 失败")
        }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: throw MuseGenException("返回内容无法解码为图片")
        return ApiImageResult(bmp, revised)
    }

    // ------------------------------------------------------------ Prompts

    fun buildStylePrompt(presetId: String): String = when (presetId) {
        "WaterDrop" -> "清透水滴风格：透明水滴质感按键，清澈通透的高光折射，柔和蓝白渐变背景，干净清爽"
        "CartoonToy" -> "元气积木风格：圆润木质积木按键，马卡龙暖色配色，可爱软萌的立体阴影与高光"
        "MechanicalClick" -> "机械脆轴风格：深色金属键帽，精密机械轴体装饰，冷冽高光与科技感"
        "Typewriter" -> "复古打字机风格：奶油白圆键帽配金属边框，复古纸张纹理与暖色灯光"
        else -> "LiquidGlass 液态折射玻璃风格：清透磨砂玻璃按键，顶部白色高光描边，大圆角，柔和极光渐变背景，干净精致"
    }

    fun buildConceptPrompt(
        concept26: Boolean,
        stylePrompt: String,
        referenceCount: Int,
        model: MuseImageModel,
    ): String {
        val layout = if (concept26) {
            "安卓手机输入法 26 键中文拼音全键盘皮肤设计效果图：三行字母按键 + 底部空格、回车、退格、符号功能键，横向构图，完整键盘界面居中展示"
        } else {
            "安卓手机输入法 9 键九宫格中文输入法皮肤设计效果图：左侧 3×4 九宫格大按键，右侧功能键列，底部空格与回车行，完整键盘界面居中展示"
        }
        val ref = if (referenceCount > 0) "，配色与质感参考随单提供的 $referenceCount 张效果图风格" else ""
        return "【模型】请使用 ${model.id}（${model.label}）生成。\n【画面】$layout。\n【风格】$stylePrompt$ref。\n【要求】高清、按键边缘清晰、玻璃质感通透、无多余文字、无水印、无手机边框。"
    }

    fun buildImageEditPrompt(basePrompt: String, concept: String): String =
        "$basePrompt\n【画面类型】$concept"

    /** v0.1.5: targeted prompt for ONE base-package PNG asset (filename + role + exact W×H aspect). */
    fun buildBatchAssetPrompt(
        stylePrompt: String,
        path: String,
        role: ImageRole,
        width: Int,
        height: Int,
        model: MuseImageModel,
    ): String {
        val fileName = path.substringAfterLast('/')
        val dir = path.substringBeforeLast('/', "").ifBlank { "res/" }
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val aspect = w.toFloat() / h.toFloat()
        val orient = when {
            aspect > 1.25f -> "横向宽幅"
            aspect < 0.8f -> "竖向长幅"
            else -> "方形 / 近方形"
        }
        val g = gcd(w, h)
        val ratio = "${w / g}:${h / g}"
        val roleHint = when (role) {
            ImageRole.BACKGROUND -> "整幅键盘背景（铺满画面、不要出现明显单个主体，便于作为底图）"
            ImageRole.KEYCAP -> "单个按键键帽素材（主体居中、圆角轮廓清晰、边缘干净）"
            ImageRole.KEYCAP_PRESSED -> "按键按下态素材（比常态略深、带柔和内阴影，主体居中、圆角轮廓清晰）"
            ImageRole.CANDIDATE -> "候选栏背景条（横向条形，可留出文字空间）"
            ImageRole.ICON -> "小图标 / 符号素材（主体居中、简洁清晰）"
            ImageRole.PREVIEW -> "皮肤整体预览效果图（完整键盘界面居中展示）"
            ImageRole.OTHER -> "皮肤组件素材（按文件名与目标尺寸构图，主体居中）"
        }
        val style = stylePrompt.ifBlank { buildStylePrompt("LiquidGlass") }
        return "【模型】请使用 ${model.id}（${model.label}）生成。\n" +
            "【画面】安卓手机输入法皮肤底包中的这一张 PNG 素材：文件名 $fileName（目录 $dir，分类：${role.label}）。" +
            "画面用途：$roleHint。目标尺寸 ${w}×${h} 像素，宽高比 $ratio（约 ${String.format(java.util.Locale.ROOT, "%.2f", aspect)}:1，$orient 构图）。\n" +
            "【风格】$style。\n" +
            "【要求】只生成这一张素材，按 ${w}×${h} 的比例构图，主体居中，高清、边缘清晰、玻璃质感通透、无多余文字、无水印、无手机边框。"
    }

    private fun gcd(a: Int, b: Int): Int {
        var x = a.coerceAtLeast(1)
        var y = b.coerceAtLeast(1)
        while (y != 0) {
            val t = x % y
            x = y
            y = t
        }
        return x.coerceAtLeast(1)
    }
}
