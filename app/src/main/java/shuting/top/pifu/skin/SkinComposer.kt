package shuting.top.pifu.skin

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import shuting.top.pifu.model.ComposeResult
import shuting.top.pifu.model.EntryKind
import shuting.top.pifu.model.ImageRole
import shuting.top.pifu.model.PcmClip
import shuting.top.pifu.model.ReplaceRecord
import shuting.top.pifu.model.SkinPackageInfo
import shuting.top.pifu.model.SoundRole
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 1:1 native Bitmap/Canvas compositor + repacker.
 *  - Every .png keeps its exact original pixel dimensions.
 *  - Generated concepts are cover-cropped into each asset; keycap/candidate/icon
 *    assets keep the original alpha channel (DST_IN) so transparency survives.
 *  - default.css / layout configs are copied byte-for-byte (CRLF preserved).
 *  - Info.txt Name is updated in place (BOM + CRLF preserved).
 *  - Sounds are written as real PCM WAV / AIFF for the aj / ajkg / ajsc / ajhc roles.
 *  - Repacked through WindowsZipWriter (MS-DOS create_system, stored dirs, deflated files).
 */
object SkinComposer {
    private const val THUMB_MAX = 168

    fun sanitizeAscii(raw: String, ext: String): String {
        val base = raw.trim().removeSuffix(".$ext").replace(Regex("[^A-Za-z0-9._-]+"), "-")
            .trim('-', '.', '_').ifBlank { "ShutingPifu-Skin" }.take(64)
        return "$base.$ext"
    }

    fun compose(
        base: SkinPackageInfo,
        skinName: String,
        concept26: Bitmap?,
        concept9: Bitmap?,
        sounds: Map<SoundRole, PcmClip>,
        outputDir: File,
        outputName: String,
        keycapPreset: KeycapPreset? = null,
        /** v0.1.5: per-PNG generated PNG files (entry path → saved exact W×H PNG path). */
        perAssetFiles: Map<String, String> = emptyMap(),
    ): ComposeResult {
        val files = SkinPackageParser.readAllEntries(File(base.cachePath))
        val meta = base.entries.associateBy { it.path }
        val notes = ArrayList<String>()
        val records = ArrayList<ReplaceRecord>()
        val outEntries = ArrayList<WindowsZipWriter.Entry>()
        val dirs = LinkedHashSet<String>()
        var skippedImages = 0
        val skipDetails = ArrayList<String>()
        fun skipNote(skipPath: String, reason: String) {
            skippedImages += 1
            if (skipDetails.size < 8) skipDetails.add("$skipPath（$reason）")
        }

        if (perAssetFiles.isNotEmpty()) {
            notes.add("已使用逐张生成的 ${perAssetFiles.size} 张 PNG 精确 1:1 写回底包（其余未生成的 PNG 保持原样）。")
        } else if (concept26 == null && concept9 == null) {
            if (keycapPreset != null) {
                notes.add("没有已确认的 AI 预览图：已按内置键帽预设「${keycapPreset.name}」本地渲染全部图片（离线，无需登录 Muse）。")
            } else {
                notes.add("没有已确认的预览图，底包图片按原样复制（未替换）。")
            }
        }

        for ((rawPath, bytes) in files) {
            val path = rawPath.replace('\\', '/')
            val name = path.substringAfterLast('/')
            val lower = name.lowercase(Locale.ROOT)
            val ext = SkinPackageParser.extOf(path)
            val info = meta[path]
            var finalBytes: ByteArray? = bytes

            when (info?.kind ?: EntryKind.OTHER) {
                EntryKind.IMAGE -> {
                    val role = info?.role ?: SkinPackageParser.classifyRole(path)
                    val perAssetFile = perAssetFiles[path]
                    if (!perAssetFile.isNullOrBlank()) {
                        val pf = File(perAssetFile)
                        val w = if ((info?.width ?: 0) > 0) info!!.width else 0
                        val h = if ((info?.height ?: 0) > 0) info!!.height else 0
                        if (!pf.exists() || pf.length() <= 0L) {
                            skipNote(path, "逐张生成文件不存在")
                        } else {
                            // The saved per-asset PNG was already cover-cropped/masked to exact w×h RGBA.
                            finalBytes = pf.readBytes()
                            val perThumb = runCatching { thumbFile(pf.absolutePath) }.getOrNull()
                            val beforeThumb = base.thumbnails[path]?.let { th ->
                                runCatching { th.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
                            }
                            records.add(
                                ReplaceRecord(
                                    path = path, width = w, height = h, role = role,
                                    before = beforeThumb, after = perThumb,
                                    sourceLabel = "逐张生成 · 精确 ${w}×${h}",
                                )
                            )
                        }
                    } else {
                        val src: Bitmap?
                        val srcLabel: String
                        if (role == ImageRole.BACKGROUND || role == ImageRole.PREVIEW) {
                            src = concept26 ?: concept9
                            srcLabel = if (concept26 != null) "26键概念图 · 背景" else "9键概念图 · 背景"
                        } else {
                            val wide = info != null && info.height > 0 && info.width.toFloat() / info.height >= 1.35f
                            src = if (wide) (concept26 ?: concept9) else (concept9 ?: concept26)
                            srcLabel = if (wide) "26键概念图" else "9键概念图"
                        }
                        val usePreset = src == null && keycapPreset != null
                        if (src == null && !usePreset) {
                            skipNote(path, "没有可用概念图")
                        } else {
                            val original = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
                            if (original == null) {
                                skipNote(path, "原图无法解码")
                            } else {
                                val w = if ((info?.width ?: 0) > 0) info!!.width else original.width
                                val h = if ((info?.height ?: 0) > 0) info!!.height else original.height
                                val after = try {
                                    if (src != null) {
                                        renderReplacement(original, src, role, w, h)
                                    } else {
                                        renderPresetReplacement(original, keycapPreset!!, role, w, h)
                                    }
                                } catch (_: Throwable) { null }
                                if (after == null) {
                                    skipNote(path, "合成失败")
                                } else {
                                    finalBytes = encodePng(after)
                                    records.add(
                                        ReplaceRecord(
                                            path = path, width = w, height = h, role = role,
                                            before = thumb(original), after = thumb(after),
                                            sourceLabel = if (src != null) srcLabel else "内置键帽 · ${keycapPreset?.name}",
                                        )
                                    )
                                    after.recycle()
                                }
                                original.recycle()
                            }
                        }
                    }
                }
                EntryKind.AUDIO -> {
                    val role = audioRoleOf(name)
                    val clip = if (role != null) sounds[role] else null
                    if (role != null && clip != null && clip.samples.isNotEmpty()) {
                        when (ext) {
                            "wav" -> finalBytes = SoundStudio.toWav(clip)
                            "aiff", "aif" -> finalBytes = SoundStudio.toAiff(clip)
                            "ogg", "mp3", "m4a", "flac" -> {
                                finalBytes = null
                                notes.add("跳过 $path：设备端无法编码 .$ext，已写入同名 PCM 音效供输入法回退")
                            }
                        }
                    }
                }
                EntryKind.CONFIG -> {
                    if (lower == "info.txt") {
                        finalBytes = updateInfoTxt(bytes, skinName)
                    }
                }
                else -> { /* copy verbatim */ }
            }

            val data = finalBytes ?: continue
            val parent = path.substringBeforeLast('/', "")
            if (parent.isNotEmpty()) {
                val parts = parent.split('/')
                var acc = ""
                for (p in parts) {
                    acc = if (acc.isEmpty()) p else "$acc/$p"
                    dirs.add(acc)
                }
            }
            outEntries.add(WindowsZipWriter.Entry(path, data))
        }

        // Windows-style ordering: directories first (stored), then files (deflated).
        val zipEntries = ArrayList<WindowsZipWriter.Entry>()
        dirs.sorted().forEach { zipEntries.add(WindowsZipWriter.Entry(it, ByteArray(0), isDir = true)) }
        zipEntries.addAll(outEntries)

        outputDir.mkdirs()
        val safeName = sanitizeAscii(outputName, outputName.substringAfterLast('.', "zip").lowercase(Locale.ROOT))
        val outFile = File(outputDir, safeName)
        BufferedOutputStream(FileOutputStream(outFile)).use { out ->
            WindowsZipWriter.write(out, zipEntries)
        }
        if (safeName != outputName) notes.add("输出文件名已规范为纯 ASCII：$safeName")
        if (skippedImages > 0) {
            notes.add(
                if (skippedImages <= skipDetails.size) "跳过 ${skippedImages} 张 PNG：${skipDetails.joinToString("；")}"
                else "共跳过 ${skippedImages} 张 PNG（原样保留）：${skipDetails.joinToString("；")} 等"
            )
        }
        return ComposeResult(
            filePath = outFile.absolutePath,
            fileName = safeName,
            sizeBytes = outFile.length(),
            records = records,
            skippedImages = skippedImages,
            notes = notes,
        )
    }

    /**
     * v0.1.2 offline path: draw a real keycap / backdrop from the built-in preset's
     * color + bevel + shading parameters at the asset's exact w×h, then keep the
     * original asset's alpha silhouette (transparent corners stay transparent).
     */
    private fun renderPresetReplacement(original: Bitmap, preset: KeycapPreset, role: ImageRole, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val label = when (role) {
            ImageRole.KEYCAP, ImageRole.KEYCAP_PRESSED -> "A"
            else -> null
        }
        val drawn = KeycapPresets.renderForRole(preset, role, w, h, label)
        val canvas = Canvas(out)
        canvas.drawBitmap(drawn, 0f, 0f, null)
        drawn.recycle()
        if (role != ImageRole.BACKGROUND && role != ImageRole.PREVIEW) {
            val mask = Paint()
            mask.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            mask.isAntiAlias = true
            canvas.drawBitmap(original, null, Rect(0, 0, w, h), mask)
        }
        return out
    }

    /**
     * v0.1.5: fit an arbitrary generated bitmap to exact w×h RGBA (cover-crop, then apply
     * the original asset's alpha silhouette for non-background assets). Always returns a new
     * ARGB_8888 bitmap; the source is not recycled.
     */
    fun fitExact(source: Bitmap, original: Bitmap?, role: ImageRole, w: Int, h: Int): Bitmap {
        val outW = w.coerceAtLeast(1)
        val outH = h.coerceAtLeast(1)
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG or Paint.ANTI_ALIAS_FLAG)
        val sw = source.width.coerceAtLeast(1)
        val sh = source.height.coerceAtLeast(1)
        val dstAspect = outW.toFloat() / outH.toFloat()
        val srcAspect = sw.toFloat() / sh.toFloat()
        val srcRect: Rect
        if (srcAspect > dstAspect) {
            val cw = (sh * dstAspect).roundToInt().coerceIn(1, sw)
            val left = (sw - cw) / 2
            srcRect = Rect(left, 0, left + cw, sh)
        } else {
            val ch = (sw / dstAspect).roundToInt().coerceIn(1, sh)
            val top = (sh - ch) / 2
            srcRect = Rect(0, top, sw, top + ch)
        }
        canvas.drawBitmap(source, srcRect, RectF(0f, 0f, outW.toFloat(), outH.toFloat()), paint)
        if (role != ImageRole.BACKGROUND && role != ImageRole.PREVIEW && original != null) {
            val mask = Paint()
            mask.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            mask.isAntiAlias = true
            mask.isFilterBitmap = true
            canvas.drawBitmap(original, null, Rect(0, 0, outW, outH), mask)
        }
        return out
    }

    /** Cover-crop the generated concept to w×h, mask by the original alpha when appropriate. */
    private fun renderReplacement(original: Bitmap, source: Bitmap, role: ImageRole, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG or Paint.ANTI_ALIAS_FLAG)
        val sw = source.width
        val sh = source.height
        val dstAspect = w.toFloat() / h
        val srcAspect = sw.toFloat() / sh
        val srcRect: Rect
        if (srcAspect > dstAspect) {
            val cw = (sh * dstAspect).roundToInt().coerceIn(1, sw)
            val left = (sw - cw) / 2
            srcRect = Rect(left, 0, left + cw, sh)
        } else {
            val ch = (sw / dstAspect).roundToInt().coerceIn(1, sh)
            val top = (sh - ch) / 2
            srcRect = Rect(0, top, sw, top + ch)
        }
        canvas.drawBitmap(source, srcRect, RectF(0f, 0f, w.toFloat(), h.toFloat()), paint)
        if (role == ImageRole.KEYCAP_PRESSED) {
            val overlay = Paint()
            overlay.color = 0x2EFFFFFF
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), overlay)
            // pressed keycaps also get a soft bottom shade for depth
            val shade = Paint()
            shade.color = 0x1A000000
            canvas.drawRect(0f, h * 0.72f, w.toFloat(), h.toFloat(), shade)
        }
        if (role != ImageRole.BACKGROUND && role != ImageRole.PREVIEW) {
            // Keep the original asset's alpha silhouette (transparent corners stay transparent).
            val mask = Paint()
            mask.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            mask.isAntiAlias = true
            canvas.drawBitmap(original, null, Rect(0, 0, w, h), mask)
        }
        return out
    }

    private fun encodePng(bmp: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    /** Memory-safe thumbnail decoded straight from a saved PNG file. */
    private fun thumbFile(path: String): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= THUMB_MAX || bounds.outHeight / (sample * 2) >= THUMB_MAX) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(path, opts) ?: return null
        val dm = max(decoded.width, decoded.height)
        if (dm > THUMB_MAX) {
            val scale = THUMB_MAX.toFloat() / dm
            val tw = (decoded.width * scale).roundToInt().coerceAtLeast(1)
            val th = (decoded.height * scale).roundToInt().coerceAtLeast(1)
            val scaled = runCatching { Bitmap.createScaledBitmap(decoded, tw, th, true) }.getOrNull()
            if (scaled != null && scaled !== decoded) {
                decoded.recycle()
                return scaled
            }
        }
        return decoded
    }

    private fun thumb(src: Bitmap): Bitmap? {
        if (src.width <= 0 || src.height <= 0) return null
        val scale = THUMB_MAX.toFloat() / max(src.width, src.height)
        val w = (src.width * scale).roundToInt().coerceAtLeast(1)
        val h = (src.height * scale).roundToInt().coerceAtLeast(1)
        return runCatching {
            // Always return an independent copy so recycling the full-size bitmap
            // (or the original asset) never invalidates a preview thumbnail.
            if (w == src.width && h == src.height) src.copy(Bitmap.Config.ARGB_8888, true)
            else Bitmap.createScaledBitmap(src, w, h, true)?.copy(Bitmap.Config.ARGB_8888, false)
        }.getOrNull()
    }

    fun audioRoleOf(fileName: String): SoundRole? {
        val base = fileName.substringBeforeLast('.').lowercase(Locale.ROOT)
        return when {
            base == "ajhc" || base.startsWith("ajhc") -> SoundRole.ENTER
            base == "ajkg" || base.startsWith("ajkg") -> SoundRole.SPACE
            base == "ajsc" || base.startsWith("ajsc") -> SoundRole.BACKSPACE
            base == "aj" || base.startsWith("aj_") || base.startsWith("aj-") || base == "aj" -> SoundRole.LETTER
            else -> null
        }
    }

    /** Update `Name=` in Info.txt preserving UTF-8 BOM and CRLF line endings. */
    fun updateInfoTxt(original: ByteArray, skinName: String): ByteArray {
        val hasBom = original.size >= 3 && original[0] == 0xEF.toByte() && original[1] == 0xBB.toByte() && original[2] == 0xBF.toByte()
        val text = String(original, Charsets.UTF_8).removePrefix("\uFEFF")
        val lines = text.split(Regex("\\r?\\n")).toMutableList()
        // drop trailing empty line(s) from split; they are re-added below
        while (lines.isNotEmpty() && lines.last().isEmpty()) lines.removeAt(lines.size - 1)
        val cleanName = skinName.trim().ifBlank { "ShutingPifu Skin" }.replace(Regex("[\\r\\n]+"), " ")
        var replaced = false
        for (i in lines.indices) {
            val t = lines[i].trimStart()
            if (t.startsWith("Name=", ignoreCase = true)) {
                lines[i] = "Name=$cleanName"
                replaced = true
            }
        }
        if (!replaced) lines.add(0, "Name=$cleanName")
        val outText = lines.joinToString("\r\n") + "\r\n"
        val out = ByteArrayOutputStream()
        if (hasBom) out.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
        out.write(outText.toByteArray(Charsets.UTF_8))
        return out.toByteArray()
    }
}
