package shuting.top.pifu.skin

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import shuting.top.pifu.model.EntryKind
import shuting.top.pifu.model.ImageRole
import shuting.top.pifu.model.SkinEntry
import shuting.top.pifu.model.SkinFormat
import shuting.top.pifu.model.SkinPackageInfo
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.math.roundToInt

/** Real ZIP inspection of IME skin packages ( .bds / .ssf / .zip ). */
object SkinPackageParser {
    private val IMAGE_EXTS = setOf("png", "jpg", "jpeg", "webp")
    private val CONFIG_EXTS = setOf("ini", "til", "cnd", "pop", "css", "json", "txt", "xml", "cfg")
    private val AUDIO_EXTS = setOf("aiff", "aif", "ogg", "wav", "mp3", "m4a", "flac")

    fun extOf(path: String): String = path.substringAfterLast('/').substringAfterLast('.', "").lowercase(Locale.ROOT)

    fun classifyRole(path: String): ImageRole {
        val base = path.substringAfterLast('/').lowercase(Locale.ROOT)
        return when {
            base.startsWith("demo") || base.contains("preview") || base.contains("thumb") -> ImageRole.PREVIEW
            base == "bg.png" || base.startsWith("bj.") || base.contains("frame_static") ||
                base.contains("background") || base.startsWith("bg_") || base.contains("_bg.") ||
                base == "bar.png" || base.contains("code_bg") -> ImageRole.BACKGROUND
            base.contains("cand") -> ImageRole.CANDIDATE
            base.endsWith("_p.png") || base.contains("_pressed") || base.contains("press") -> ImageRole.KEYCAP_PRESSED
            base.contains("key") || base.contains("anjian") || base.contains("mech") ||
                base.startsWith("letter") || base.startsWith("space") || base.startsWith("digit") ||
                base.startsWith("fn") || base.startsWith("accent") -> ImageRole.KEYCAP
            base.contains("more") || base.contains("sym") || base.contains("input") ||
                base.contains("hint") || base.contains("help") || base.contains("logo") ||
                base.contains("icon") -> ImageRole.ICON
            else -> ImageRole.OTHER
        }
    }

    fun displayName(ctx: Context, uri: Uri): String {
        runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "base-package.zip"
    }

    fun parseUri(ctx: Context, uri: Uri, fileName: String): SkinPackageInfo {
        val dir = File(ctx.cacheDir, "skinmaker/base").apply { mkdirs() }
        val safe = fileName.replace(Regex("[^A-Za-z0-9._\\-\\u4e00-\\u9fa5]"), "_")
        val out = File(dir, safe)
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            out.outputStream().use { output -> input.copyTo(output, 128 * 1024) }
        } ?: throw IllegalStateException("无法读取所选底包")
        return parseFile(out, fileName)
    }

    private const val THUMB_MAX_EDGE = 200

    fun parseFile(file: File, fileName: String): SkinPackageInfo {
        val entries = ArrayList<SkinEntry>()
        val thumbnails = LinkedHashMap<String, Bitmap>()
        var infoMap: Map<String, String> = emptyMap()
        var infoHasBom = false
        var total = 0L
        var looksSogou = false
        var looksBaidu = false
        var looksVivo = false

        ZipInputStream(BufferedInputStream(FileInputStream(file))).use { zis ->
            while (true) {
                val e = zis.nextEntry ?: break
                val name = e.name.replace('\\', '/')
                if (e.isDirectory || name.endsWith("/")) continue
                val bytes = readEntry(zis)
                total += bytes.size
                val ext = extOf(name)
                val lower = name.lowercase(Locale.ROOT)
                val base = lower.substringAfterLast('/')
                if (base == "phonetheme.ini" || base == "sound_android.ini" || lower.startsWith("default/")) looksSogou = true
                if (lower.startsWith("res/anim.ini") || lower.startsWith("port/") || base == "anjian.png") looksBaidu = true
                if (lower.contains("vivo")) looksVivo = true

                when {
                    ext in IMAGE_EXTS -> {
                        var w = 0
                        var h = 0
                        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }
                        w = opts.outWidth.coerceAtLeast(0)
                        h = opts.outHeight.coerceAtLeast(0)
                        entries.add(
                            SkinEntry(
                                path = name, kind = EntryKind.IMAGE, sizeBytes = bytes.size.toLong(),
                                compressedBytes = e.compressedSize, width = w, height = h,
                                role = classifyRole(name), ext = ext,
                            )
                        )
                        // v0.1.2: real decoded thumbnail (bounded inSampleSize → zero OOM) for
                        // every .png entry, demo.png included; kept in memory for the frosted gallery.
                        if (ext == "png" && w > 0 && h > 0) {
                            runCatching { decodeThumbnail(bytes, w, h) }.getOrNull()?.let { th ->
                                thumbnails[name] = th
                            }
                        }
                    }
                    ext in CONFIG_EXTS -> {
                        if (base == "info.txt") {
                            infoHasBom = bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
                            val text = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
                            val map = LinkedHashMap<String, String>()
                            text.split(Regex("\\r?\\n")).forEach { line ->
                                val i = line.indexOf('=')
                                if (i > 0 && !line.trimStart().startsWith("#")) {
                                    map[line.substring(0, i).trim()] = line.substring(i + 1).trim()
                                }
                            }
                            infoMap = map
                        }
                        entries.add(
                            SkinEntry(
                                path = name, kind = EntryKind.CONFIG, sizeBytes = bytes.size.toLong(),
                                compressedBytes = e.compressedSize, ext = ext,
                            )
                        )
                    }
                    ext in AUDIO_EXTS -> entries.add(
                        SkinEntry(
                            path = name, kind = EntryKind.AUDIO, sizeBytes = bytes.size.toLong(),
                            compressedBytes = e.compressedSize, ext = ext,
                        )
                    )
                    else -> entries.add(
                        SkinEntry(
                            path = name, kind = EntryKind.OTHER, sizeBytes = bytes.size.toLong(),
                            compressedBytes = e.compressedSize, ext = ext,
                        )
                    )
                }
            }
        }
        val ext = extOf(fileName)
        val format = when {
            ext == "bds" || looksBaidu -> SkinFormat.BAIDU
            ext == "ssf" || looksSogou -> SkinFormat.SOGOU
            looksVivo -> SkinFormat.VIVO
            else -> SkinFormat.GENERIC
        }
        return SkinPackageInfo(
            fileName = fileName,
            cachePath = file.absolutePath,
            format = format,
            entries = entries,
            infoMap = infoMap,
            infoHasBom = infoHasBom,
            totalBytes = total,
            thumbnails = thumbnails,
        )
    }

    /** Decode a memory-safe ARGB_8888 thumbnail (max edge ≈ 200–260px, alpha preserved). */
    private fun decodeThumbnail(bytes: ByteArray, w: Int, h: Int): Bitmap? {
        val maxEdge = maxOf(w, h).coerceAtLeast(1)
        var sample = 1
        while (maxEdge / (sample * 2) >= THUMB_MAX_EDGE) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        val dm = maxOf(decoded.width, decoded.height)
        val cap = (THUMB_MAX_EDGE * 1.3f).toInt()
        if (dm > cap) {
            val scale = cap.toFloat() / dm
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

    private fun readEntry(zis: ZipInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = zis.read(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** Read all file entries of the package into memory (path → bytes). */
    fun readAllEntries(file: File): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        ZipInputStream(BufferedInputStream(FileInputStream(file))).use { zis ->
            while (true) {
                val e = zis.nextEntry ?: break
                val name = e.name.replace('\\', '/')
                if (e.isDirectory || name.endsWith("/")) continue
                out.add(name to readEntry(zis))
            }
        }
        return out
    }
}
