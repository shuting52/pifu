package shuting.top.pifu.skin

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import shuting.top.pifu.model.ImageRole
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * v0.1.2: 5 built-in selectable keycap style presets.
 *
 * Each preset carries:
 *  - a tailored muse-image-2.0 style prompt (auto-filled into the 工坊 prompt box)
 *  - real color / bevel / shading parameters used by [renderForRole] to compose
 *    keycap assets into a base package locally — so the user can build a skin
 *    completely offline (no Muse account needed) with real plump keycap shapes.
 *  - a live rendered Compose/Bitmap thumbnail ([thumbnail]) shown in the 工坊 tab.
 */
enum class KeycapShape { ROUND_RECT, CIRCLE }

data class KeycapPreset(
    val id: String,
    val name: String,
    val tagline: String,
    val stylePrompt: String,
    val soundPresetId: String,
    val trayTop: Int,
    val trayBottom: Int,
    val keyTop: Int,
    val keyBottom: Int,
    val textColor: Int,
    val accents: List<Int>,
    val bevelFrac: Float = 0.13f,
    val cornerFrac: Float = 0.30f,
    val glossAlpha: Int = 140,
    val shadowAlpha: Int = 80,
    val specularRim: Boolean = false,
    val metalRim: Int? = null,
    val shape: KeycapShape = KeycapShape.ROUND_RECT,
    val serifLettering: Boolean = false,
)

object KeycapPresets {
    val all: List<KeycapPreset> = listOf(
        KeycapPreset(
            id = "blocks",
            name = "元气积木",
            tagline = "芒果黄托盘 · 棉花糖白键帽",
            stylePrompt = "【模型】请使用 muse-image-2.0（Muse Image 2）生成。\n" +
                "元气积木风格键帽：芒果黄积木托盘背景，饱满圆润的棉花糖白键帽，青蓝、橙红、薄荷绿糖果色点缀键，" +
                "厚实立体倒角、柔和暖色投影与圆润高光，童趣可爱、明亮欢快，安卓输入法 26/9 键皮肤效果图，高清、边缘清晰、无水印。",
            soundPresetId = "CartoonToy",
            trayTop = 0xFFFFF3C9.toInt(),
            trayBottom = 0xFFFFDE85.toInt(),
            keyTop = 0xFFFFFFFF.toInt(),
            keyBottom = 0xFFFFE7D0.toInt(),
            textColor = 0xFF5B3A1E.toInt(),
            accents = listOf(0xFFFFB02E.toInt(), 0xFF46D5E8.toInt(), 0xFFFF6B5E.toInt(), 0xFF7BE0A2.toInt()),
            bevelFrac = 0.17f,
            cornerFrac = 0.27f,
            glossAlpha = 120,
            shadowAlpha = 95,
        ),
        KeycapPreset(
            id = "waterdrop",
            name = "清透水滴",
            tagline = "冰清水蓝 · 通透露珠键帽",
            stylePrompt = "【模型】请使用 muse-image-2.0（Muse Image 2）生成。\n" +
                "清透水滴风格键帽：浅冰蓝水波纹托盘背景，晶莹通透的露珠/水滴质感透明键帽，内部折射柔和高光与细小气泡，" +
                "水润清亮、浅蓝白清新配色，安卓输入法 26/9 键皮肤效果图，高清、玻璃通透、无水印。",
            soundPresetId = "WaterDrop",
            trayTop = 0xFFE9FBFF.toInt(),
            trayBottom = 0xFFC4EEFA.toInt(),
            keyTop = 0xFFF6FEFF.toInt(),
            keyBottom = 0xFFA6E2F1.toInt(),
            textColor = 0xFF1E6E86.toInt(),
            accents = listOf(0xFF7FE3FF.toInt(), 0xFFBEEFFF.toInt(), 0xFF6FD0E8.toInt(), 0xFFDAF7FF.toInt()),
            bevelFrac = 0.12f,
            cornerFrac = 0.42f,
            glossAlpha = 200,
            shadowAlpha = 55,
            specularRim = true,
        ),
        KeycapPreset(
            id = "liquidglass",
            name = "液态银白",
            tagline = "清透磨砂 · 1px 镜面描边胶囊",
            stylePrompt = "【模型】请使用 muse-image-2.0（Muse Image 2）生成。\n" +
                "液态银白 Liquid Glass 风格键帽：清透磨砂银白玻璃胶囊键帽，每颗键帽带 1px 镜面白色高光描边与柔和折射，" +
                "浅灰蓝珍珠渐变背景，大圆角、干净高级、极简明亮，安卓输入法 26/9 键皮肤效果图，高清、无水印。",
            soundPresetId = "LiquidGlass",
            trayTop = 0xFFF6F9FD.toInt(),
            trayBottom = 0xFFDCE5F0.toInt(),
            keyTop = 0xFFFFFFFF.toInt(),
            keyBottom = 0xFFC8D4E4.toInt(),
            textColor = 0xFF2A3442.toInt(),
            accents = listOf(0xFF8FD3FF.toInt(), 0xFFF2F7FF.toInt(), 0xFFB8C6D8.toInt(), 0xFFCDEBFF.toInt()),
            bevelFrac = 0.11f,
            cornerFrac = 0.36f,
            glossAlpha = 180,
            shadowAlpha = 60,
            specularRim = true,
        ),
        KeycapPreset(
            id = "typewriter",
            name = "复古打字机",
            tagline = "暖象牙圆键帽 · 深金属边",
            stylePrompt = "【模型】请使用 muse-image-2.0（Muse Image 2）生成。\n" +
                "复古打字机风格键帽：暖象牙白圆形键帽，深铜色金属包边与铆钉质感，经典衬线字体，胡桃木暖色托盘背景，" +
                "复古信纸纹理、暖色灯光，优雅怀旧，安卓输入法 26/9 键皮肤效果图，高清、无水印。",
            soundPresetId = "Typewriter",
            trayTop = 0xFF8E6E52.toInt(),
            trayBottom = 0xFF5E4534.toInt(),
            keyTop = 0xFFFFF8E8.toInt(),
            keyBottom = 0xFFE6D6BA.toInt(),
            textColor = 0xFF2B241E.toInt(),
            accents = listOf(0xFFF0E2C6.toInt(), 0xFFE2CFAF.toInt(), 0xFFFFF8E8.toInt(), 0xFFD9C7A6.toInt()),
            bevelFrac = 0.14f,
            cornerFrac = 0.50f,
            glossAlpha = 85,
            shadowAlpha = 90,
            metalRim = 0xFF6E5B45.toInt(),
            shape = KeycapShape.CIRCLE,
            serifLettering = true,
        ),
        KeycapPreset(
            id = "pudding",
            name = "奶油布丁",
            tagline = "蜜桃奶油 · 焦糖软阴影",
            stylePrompt = "【模型】请使用 muse-image-2.0（Muse Image 2）生成。\n" +
                "奶油布丁风格键帽：蜜桃奶油色圆润布丁块键帽，焦糖色柔和立体投影，奶油白与浅杏色配色，温润细腻的柔光高光，" +
                "软糯香甜、治愈系，安卓输入法 26/9 键皮肤效果图，高清、无水印。",
            soundPresetId = "LiquidGlass",
            trayTop = 0xFFFFF3E6.toInt(),
            trayBottom = 0xFFFFDCC2.toInt(),
            keyTop = 0xFFFFF7EC.toInt(),
            keyBottom = 0xFFF0C7A3.toInt(),
            textColor = 0xFF7A4A2B.toInt(),
            accents = listOf(0xFFFFD1A8.toInt(), 0xFFFFE8CC.toInt(), 0xFFF5B48A.toInt(), 0xFFFFF7EC.toInt()),
            bevelFrac = 0.16f,
            cornerFrac = 0.40f,
            glossAlpha = 140,
            shadowAlpha = 85,
        ),
    )

    fun byId(id: String?): KeycapPreset? = all.firstOrNull { it.id == id }

    // ---------------------------------------------------------------- color helpers

    private fun blend(a: Int, b: Int, t: Float): Int {
        val tt = t.coerceIn(0f, 1f)
        val ar = (a ushr 16) and 0xFF; val ag = (a ushr 8) and 0xFF; val ab = a and 0xFF
        val br = (b ushr 16) and 0xFF; val bg = (b ushr 8) and 0xFF; val bb = b and 0xFF
        val r = (ar + (br - ar) * tt).roundToInt().coerceIn(0, 255)
        val g = (ag + (bg - ag) * tt).roundToInt().coerceIn(0, 255)
        val bl = (ab + (bb - ab) * tt).roundToInt().coerceIn(0, 255)
        return Color.argb(255, r, g, bl)
    }

    private fun lighten(c: Int, f: Float): Int = blend(c, Color.WHITE, f)
    private fun darken(c: Int, f: Float): Int = blend(c, Color.BLACK, f)
    private fun withAlpha(c: Int, a: Int): Int = Color.argb(a.coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))

    // ---------------------------------------------------------------- public rendering

    /** Real rendered thumbnail (plump keycap keyboard scene) for the 工坊 preset card. */
    fun thumbnail(p: KeycapPreset, width: Int = 360, height: Int = 200): Bitmap {
        val safeW = width.coerceIn(64, 1024)
        val safeH = height.coerceIn(64, 1024)
        val bmp = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawTray(canvas, p, safeW.toFloat(), safeH.toFloat(), withKeys = true)
        return bmp
    }

    /**
     * Render one skin asset (w×h, exact original pixel size) from the preset's real
     * color / bevel / shading parameters. The caller masks it with the original
     * asset alpha channel so the base package silhouette is preserved.
     */
    fun renderForRole(p: KeycapPreset, role: ImageRole, w: Int, h: Int, label: String? = null): Bitmap {
        val safeW = w.coerceAtLeast(1)
        val safeH = h.coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val wf = safeW.toFloat()
        val hf = safeH.toFloat()
        when (role) {
            ImageRole.BACKGROUND -> drawTray(canvas, p, wf, hf, withKeys = false)
            ImageRole.PREVIEW -> drawTray(canvas, p, wf, hf, withKeys = true)
            ImageRole.KEYCAP, ImageRole.KEYCAP_PRESSED -> {
                val pressed = role == ImageRole.KEYCAP_PRESSED
                val m = min(wf, hf) * 0.035f
                drawKeycap(
                    canvas, p, RectF(m, m, wf - m, hf - m),
                    label ?: "A", accent = null, pressed = pressed,
                )
            }
            ImageRole.CANDIDATE -> drawCandidateBar(canvas, p, wf, hf)
            ImageRole.ICON -> {
                val m = min(wf, hf) * 0.10f
                drawKeycap(canvas, p, RectF(m, m, wf - m, hf - m), label ?: "", accent = p.accents.firstOrNull(), pressed = false)
            }
            else -> {
                val m = min(wf, hf) * 0.05f
                drawKeycap(canvas, p, RectF(m, m, wf - m, hf - m), label ?: "", accent = null, pressed = false)
            }
        }
        return bmp
    }

    // ---------------------------------------------------------------- internals

    private fun drawTray(canvas: Canvas, p: KeycapPreset, w: Float, h: Float, withKeys: Boolean) {
        val clip = Path().apply {
            addRoundRect(RectF(0f, 0f, w, h), h * 0.14f, h * 0.14f, Path.Direction.CW)
        }
        val save = canvas.save()
        canvas.clipPath(clip)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, 0f, h, p.trayTop, p.trayBottom, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, bg)
        // soft luminous glow blobs
        val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        val c0 = p.accents.firstOrNull() ?: Color.WHITE
        glow.shader = RadialGradient(w * 0.15f, h * 0.12f, w * 0.55f, withAlpha(c0, 90), withAlpha(c0, 0), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, glow)
        glow.shader = RadialGradient(w * 0.9f, h * 0.85f, w * 0.6f, withAlpha(Color.WHITE, 130), withAlpha(Color.WHITE, 0), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, glow)

        if (withKeys) {
            val padX = w * 0.07f
            val gap = w * 0.022f
            val keyH = h * 0.205f
            val topY = h * 0.085f
            val rowGap = h * 0.055f
            val colW = (w - padX * 2f - gap * 3f) / 4f
            val rows = listOf(
                listOf("Q" to 0, "W" to 1, "E" to 0, "R" to 2),
                listOf("A" to 3, "S" to 0, "D" to 1, "F" to 0),
            )
            rows.forEachIndexed { r, cols ->
                val y = topY + r * (keyH + rowGap)
                cols.forEachIndexed { c, (letter, accIdx) ->
                    val x = padX + c * (colW + gap)
                    val accent = if (accIdx == 0) null else p.accents[accIdx % p.accents.size]
                    drawKeycap(canvas, p, RectF(x, y, x + colW, y + keyH), letter, accent, pressed = false, textScale = 0.40f)
                }
            }
            // bottom row: symbol key + spacebar + enter key
            val y3 = topY + 2 * (keyH + rowGap)
            val smallW = colW * 0.82f
            drawKeycap(canvas, p, RectF(padX, y3, padX + smallW, y3 + keyH), "123", p.accents[1 % p.accents.size], false, textScale = 0.28f)
            val spaceL = padX + smallW + gap
            val spaceR = w - padX - smallW - gap
            drawKeycap(canvas, p, RectF(spaceL, y3, spaceR, y3 + keyH), "", null, false)
            drawKeycap(canvas, p, RectF(w - padX - smallW, y3, w - padX, y3 + keyH), "↵", p.accents[2 % p.accents.size], false, textScale = 0.40f)
        }
        canvas.restoreToCount(save)
        // subtle rounded border
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (min(w, h) * 0.015f).coerceAtLeast(1f)
            color = withAlpha(Color.WHITE, 170)
        }
        canvas.drawRoundRect(RectF(0.8f, 0.8f, w - 0.8f, h - 0.8f), h * 0.14f, h * 0.14f, border)
    }

    private fun drawKeycap(
        canvas: Canvas,
        p: KeycapPreset,
        r: RectF,
        label: String,
        accent: Int?,
        pressed: Boolean,
        textScale: Float = 0.42f,
    ) {
        val w = r.width()
        val h = r.height()
        if (w <= 0f || h <= 0f) return
        val minDim = min(w, h)
        val bevel = (minDim * p.bevelFrac).coerceAtLeast(1.5f)
        val corner = (minDim * p.cornerFrac).coerceIn(0f, minDim * 0.5f)

        // soft drop shadow (caramel / cool shadow depending on preset)
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(p.shadowAlpha, 46, 34, 24)
            maskFilter = BlurMaskFilter((bevel * 0.85f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
        }
        val shDrop = if (pressed) bevel * 0.22f else bevel * 0.55f
        val shRect = RectF(r.left + minDim * 0.03f, r.top + shDrop, r.right - minDim * 0.03f, r.bottom + shDrop * 0.35f)
        if (p.shape == KeycapShape.CIRCLE) canvas.drawOval(shRect, shadowPaint) else canvas.drawRoundRect(shRect, corner, corner, shadowPaint)

        val faceTop = accent ?: p.keyTop
        val faceBottom = if (accent != null) darken(accent, 0.24f) else p.keyBottom
        val sideTop = darken(faceBottom, 0.10f)
        val sideBottom = darken(faceBottom, 0.36f)

        // side wall / base
        val sidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, r.top, 0f, r.bottom, sideTop, sideBottom, Shader.TileMode.CLAMP)
        }
        if (p.shape == KeycapShape.CIRCLE) canvas.drawOval(r, sidePaint) else canvas.drawRoundRect(r, corner, corner, sidePaint)

        // top face (pressed key sits lower with less visible side wall)
        val drop = if (pressed) bevel * 0.42f else 0f
        val face = RectF(r.left, r.top + drop, r.right, r.bottom - (if (pressed) bevel * 0.30f else bevel * 0.92f))
        if (face.bottom - face.top < minDim * 0.25f) face.bottom = face.top + minDim * 0.25f
        val faceCorner = (corner * 0.9f).coerceAtMost(min(w, face.height()) * 0.5f)
        val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, face.top, 0f, face.bottom,
                lighten(faceTop, 0.12f), faceBottom, Shader.TileMode.CLAMP,
            )
        }
        if (p.shape == KeycapShape.CIRCLE) canvas.drawOval(face, facePaint) else canvas.drawRoundRect(face, faceCorner, faceCorner, facePaint)

        // glossy top highlight band
        val gloss = RectF(
            face.left + face.width() * 0.09f,
            face.top + face.height() * 0.06f,
            face.right - face.width() * 0.09f,
            face.top + face.height() * 0.46f,
        )
        val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, gloss.top, 0f, gloss.bottom,
                Color.argb((p.glossAlpha * if (pressed) 0.6f else 1f).toInt(), 255, 255, 255),
                Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP,
            )
        }
        if (p.shape == KeycapShape.CIRCLE) canvas.drawOval(gloss, glossPaint) else canvas.drawRoundRect(gloss, faceCorner * 0.75f, faceCorner * 0.75f, glossPaint)

        // specular rim (liquid glass) or dark metallic rim (typewriter)
        p.metalRim?.let { rim ->
            val mp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (minDim * 0.055f).coerceAtLeast(1.5f)
                color = rim
            }
            val inset = mp.strokeWidth / 2f
            val rr = RectF(r.left + inset, r.top + inset, r.right - inset, r.bottom - inset)
            if (p.shape == KeycapShape.CIRCLE) canvas.drawOval(rr, mp) else canvas.drawRoundRect(rr, corner, corner, mp)
        }
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (minDim * 0.028f).coerceAtLeast(1.2f)
            color = if (p.specularRim) Color.argb(235, 255, 255, 255) else Color.argb(120, 255, 255, 255)
        }
        if (p.shape == KeycapShape.CIRCLE) canvas.drawOval(face, rimPaint) else canvas.drawRoundRect(face, faceCorner, faceCorner, rimPaint)

        // lettering
        if (label.isNotEmpty()) {
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = p.textColor
                textAlign = Paint.Align.CENTER
                textSize = (face.height() * textScale).coerceAtLeast(6f)
                typeface = if (p.serifLettering) Typeface.create(Typeface.SERIF, Typeface.BOLD)
                else Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                isFakeBoldText = !p.serifLettering
            }
            val fm = tp.fontMetrics
            val cy = face.centerY() - (fm.ascent + fm.descent) / 2f
            val sp = Paint(tp).apply { color = Color.argb(60, 40, 24, 12) }
            canvas.drawText(label, face.centerX(), cy + tp.textSize * 0.05f, sp)
            canvas.drawText(label, face.centerX(), cy, tp)
        }
    }

    private fun drawCandidateBar(canvas: Canvas, p: KeycapPreset, w: Float, h: Float) {
        val pad = min(w, h) * 0.05f
        val r = RectF(pad, pad, w - pad, h - pad)
        val corner = r.height() * 0.44f
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, r.top, 0f, r.bottom, lighten(p.keyTop, 0.1f), p.keyBottom, Shader.TileMode.CLAMP)
        }
        canvas.drawRoundRect(r, corner, corner, bg)
        val gloss = RectF(r.left + r.width() * 0.02f, r.top + r.height() * 0.08f, r.right - r.width() * 0.02f, r.top + r.height() * 0.48f)
        val gp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, gloss.top, 0f, gloss.bottom, Color.argb(p.glossAlpha, 255, 255, 255), Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP)
        }
        canvas.drawRoundRect(gloss, corner * 0.7f, corner * 0.7f, gp)
        val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (r.height() * 0.05f).coerceAtLeast(1.2f)
            color = if (p.specularRim) Color.argb(225, 255, 255, 255) else Color.argb(120, 255, 255, 255)
        }
        canvas.drawRoundRect(r, corner, corner, rim)
    }
}
