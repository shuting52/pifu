package shuting.top.pifu.model

import android.graphics.Bitmap
import android.net.Uri

// ---------------------------------------------------------------- Skin package

enum class SkinFormat(val label: String, val ext: String) {
    BAIDU("百度输入法", "bds"),
    SOGOU("搜狗输入法", "ssf"),
    VIVO("vivo 输入法", "zip"),
    GENERIC("通用压缩包", "zip"),
}

enum class ImageRole(val label: String) {
    BACKGROUND("背景"),
    KEYCAP("按键"),
    KEYCAP_PRESSED("按下态"),
    CANDIDATE("候选栏"),
    ICON("图标/符号"),
    PREVIEW("预览图"),
    OTHER("其他"),
}

enum class EntryKind { IMAGE, CONFIG, AUDIO, OTHER }

data class SkinEntry(
    val path: String,
    val kind: EntryKind,
    val sizeBytes: Long,
    val compressedBytes: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val role: ImageRole = ImageRole.OTHER,
    val ext: String = "",
)

data class SkinPackageInfo(
    val fileName: String,
    val cachePath: String,
    val format: SkinFormat,
    val entries: List<SkinEntry>,
    val infoMap: Map<String, String>,
    val infoHasBom: Boolean,
    val totalBytes: Long,
    /** path → real decoded thumbnail (bounded inSampleSize, ARGB_8888, alpha kept). */
    val thumbnails: Map<String, Bitmap> = emptyMap(),
) {
    val imageEntries: List<SkinEntry> get() = entries.filter { it.kind == EntryKind.IMAGE }
    val configEntries: List<SkinEntry> get() = entries.filter { it.kind == EntryKind.CONFIG }
    val audioEntries: List<SkinEntry> get() = entries.filter { it.kind == EntryKind.AUDIO }
    val otherEntries: List<SkinEntry> get() = entries.filter { it.kind == EntryKind.OTHER }
    val originalName: String get() = infoMap["Name"].orEmpty()
    val pngEntries: List<SkinEntry> get() = imageEntries.filter { it.ext == "png" }
    val demoEntry: SkinEntry?
        get() = imageEntries.firstOrNull { it.path.substringAfterLast('/').equals("demo.png", ignoreCase = true) }
            ?: imageEntries.firstOrNull { it.role == ImageRole.PREVIEW }
}

/** Full-screen in-app lightbox item for a real PNG thumbnail from the base package. */
data class BaseThumbView(
    val path: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val bitmap: Bitmap,
)

data class ReplaceRecord(
    val path: String,
    val width: Int,
    val height: Int,
    val role: ImageRole,
    val before: Bitmap?,
    val after: Bitmap?,
    val sourceLabel: String,
)

data class ComposeResult(
    val filePath: String,
    val fileName: String,
    val sizeBytes: Long,
    val records: List<ReplaceRecord>,
    val skippedImages: Int,
    val notes: List<String>,
)

data class PreviewConcept(
    val id: String,
    val title: String,
    val subtitle: String,
    val prompt: String,
    val size: String,
    val bitmap: Bitmap,
    val confirmed: Boolean = false,
    val source: String = "",
)

/** v0.1.5: per-PNG batch generation (按底包 PNG 数量逐张生成). */
enum class BatchItemStatus(val label: String) {
    QUEUED("排队中"),
    GENERATING("生成中"),
    DONE("已完成"),
    ERROR("失败"),
}

data class BatchPngItem(
    val path: String,
    val role: ImageRole,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val skippedByDefault: Boolean = false,
    val skipReason: String = "",
    val selected: Boolean = true,
    val status: BatchItemStatus = BatchItemStatus.QUEUED,
    val bitmap: Bitmap? = null,
    val source: String = "",
    val error: String? = null,
    val outFile: String = "",
)

// ---------------------------------------------------------------- Reference image

data class ReferenceImage(
    val uri: Uri,
    val name: String,
    val thumb: Bitmap?,
    val width: Int = 0,
    val height: Int = 0,
)

// ---------------------------------------------------------------- Muse account pool

data class MuseAccount(
    val id: String,
    val email: String,
    val cookies: String,
    val savedAt: Long,
    val nextAction: String = "",
    val disabled: Boolean = false,
    val disabledReason: String = "", // "quota_full" | "manual" | ""
    val token: String = "",
    val isNew: Boolean = true,
)

data class AccountDiagnostic(
    val httpStatus: Int = 0,
    val summary: String = "",
    val at: Long = 0L,
    val email: String = "",
    val planLabel: String = "",
    val remainingPercent: Int? = null,
    val quotaStatus: String = "",
    val rawExcerpt: String = "",
)

// ---------------------------------------------------------------- Export history

data class ExportRecord(
    val id: String,
    val fileName: String,
    val targetKey: String,
    val targetLabel: String,
    val savedUri: String,
    val locationLabel: String,
    val sizeBytes: Long,
    val timestamp: Long,
)

// ---------------------------------------------------------------- Sound

enum class SoundRole(val label: String, val fileBase: String) {
    LETTER("字母键", "aj"),
    SPACE("空格", "ajkg"),
    BACKSPACE("退格", "ajsc"),
    ENTER("回车", "ajhc"),
}

enum class SoundPreset(val id: String, val label: String, val desc: String) {
    WATER_DROP("WaterDrop", "清透水滴", "清脆水滴 · 短促回弹"),
    CARTOON_TOY("CartoonToy", "元气积木", "木质积木 · 软萌弹力"),
    LIQUID_GLASS("LiquidGlass", "玻璃泡泡", "折射玻璃 · 清亮气泡"),
    MECHANICAL("MechanicalClick", "机械脆轴", "段落轴体 · 干脆利落"),
    TYPEWRITER("Typewriter", "复古打字机", "金属敲击 · 复古余韵"),
}

data class PcmClip(
    val samples: ShortArray,
    val sampleRate: Int = 44100,
    val label: String = "",
) {
    val durationMs: Long get() = if (sampleRate <= 0) 0L else samples.size * 1000L / sampleRate
}

sealed class SoundChoice {
    data class Preset(val preset: SoundPreset) : SoundChoice()
    data class Random(val preset: SoundPreset, val seed: Long) : SoundChoice()
    data class Custom(val clip: PcmClip, val fileName: String) : SoundChoice()
}

data class SoundSlotState(
    val role: SoundRole,
    val choice: SoundChoice,
    val clip: PcmClip? = null,
    val error: String? = null,
)

// ---------------------------------------------------------------- Muse generation

enum class MuseImageModel(val id: String, val label: String) {
    IMAGE_2("muse-image-2.0", "Muse Image 2"),
    IMAGE_1("muse-image-1.0", "Muse Image 1"),
}

data class MuseApiConfig(
    val apiKey: String = "",
    val baseUrl: String = "https://api.meta.ai/v1",
    val model: String = "muse-image-2.0",
)

// ---------------------------------------------------------------- Update

data class ReleaseNotes(
    val added: List<String> = emptyList(),
    val fixes: List<String> = emptyList(),
    val improvements: List<String> = emptyList(),
)

data class VersionManifest(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String = "",
    val notes: ReleaseNotes = ReleaseNotes(),
    val publishedAt: String = "",
)
