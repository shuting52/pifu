package shuting.top.pifu.platform

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.view.inputmethod.InputMethodManager
import org.json.JSONArray
import org.json.JSONObject
import shuting.top.pifu.model.ExportRecord
import java.io.File

/** Direct apply to installed IMEs + public Downloads + one-tap persistent SAF folder. */
object ImeApplier {
    data class ImeTarget(
        val key: String,
        val label: String,
        val ext: String,
        val packages: List<String>,
        val dirHint: String,
        val note: String,
    )

    val TARGETS = listOf(
        ImeTarget(
            key = "baidu", label = "百度输入法", ext = "bds",
            packages = listOf("com.baidu.input", "com.baidu.input_vivo"),
            dirHint = "Documents/BaiduInput/skins",
            note = "导出 .bds 后点「保存并应用到输入法」会定向唤起百度输入法导入；也可在 百度输入法 → 我的 → 皮肤 → 本地皮肤 选择。",
        ),
        ImeTarget(
            key = "sogou", label = "搜狗输入法", ext = "ssf",
            packages = listOf("com.sohu.inputmethod.sogou", "com.sohu.inputmethod.sogou.vivo"),
            dirHint = "Documents/SogouInput/skins",
            note = "导出 .ssf 后点「保存并应用到输入法」会定向唤起搜狗输入法导入；定制版若不接收，请到 我的皮肤 → 本地导入。",
        ),
        ImeTarget(
            key = "vivo", label = "vivo 输入法", ext = "zip",
            packages = listOf("com.vivo.ai.ime", "com.vivo.inputmethod"),
            dirHint = "Documents/vivoime/skins",
            note = "vivo 出厂输入法部分版本限制本地皮肤导入：已导出皮肤包并尝试唤起，若无法直接导入请到 vivo 输入法 → 皮肤 中手动选择文件。",
        ),
        ImeTarget(
            key = "generic", label = "通用 / 其他输入法", ext = "zip",
            packages = emptyList(),
            dirHint = "Download/灵镜皮肤",
            note = "通用 ZIP 皮肤包，适用于其他支持本地皮肤导入的输入法。",
        ),
    )

    fun targetOf(key: String): ImeTarget = TARGETS.firstOrNull { it.key == key } ?: TARGETS.first()

    data class Detected(val installed: Boolean, val packageName: String, val active: Boolean)

    fun detect(ctx: Context, target: ImeTarget): Detected {
        val pm = ctx.packageManager
        var installedPkg: String? = null
        for (pkg in target.packages) {
            val ok = runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess
            if (ok) { installedPkg = pkg; break }
        }
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        val activePkg = runCatching {
            imm?.enabledInputMethodList?.map { it.packageName }?.firstOrNull { p -> installedPkg != null && p == installedPkg }
        }.getOrNull()
        return Detected(installedPkg != null, installedPkg ?: "", activePkg != null)
    }

    // ------------------------------------------------------------ Save targets

    /** Save to public Downloads/灵镜皮肤 via MediaStore (Android 10+ needs no storage permission). */
    fun saveToDownloads(ctx: Context, fileName: String, mime: String, bytes: ByteArray): Pair<Uri, String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/灵镜皮肤")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = ctx.contentResolver.insert(collection, values)
                ?: throw IllegalStateException("无法在下载目录创建文件")
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: throw IllegalStateException("无法写入下载文件")
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            ctx.contentResolver.update(uri, done, null, null)
            return uri to "下载/灵镜皮肤/$fileName"
        }
        // Android 8/9 fallback: app-specific external Downloads (no permission needed).
        val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "灵镜皮肤").apply { mkdirs() }
        val f = File(dir, fileName)
        f.writeBytes(bytes)
        return Uri.fromFile(f) to f.absolutePath
    }

    // ------------------------------------------------------------ SAF tree

    fun persistTree(ctx: Context, uri: Uri): Boolean {
        return runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            true
        }.getOrDefault(false)
    }

    fun treeLabel(ctx: Context, uri: Uri): String {
        return runCatching {
            val id = DocumentsContract.getTreeDocumentId(uri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(uri, id)
            ctx.contentResolver.query(docUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: uri.lastPathSegment ?: uri.toString()
        }.getOrDefault(uri.toString())
    }

    fun writeToTree(ctx: Context, treeUri: Uri, fileName: String, mime: String, bytes: ByteArray): Uri? {
        return runCatching {
            val resolver = ctx.contentResolver
            val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val treeDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
            var existing: Uri? = null
            resolver.query(
                childrenUri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1)
                    if (name == fileName) {
                        val docId = c.getString(0)
                        existing = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        break
                    }
                }
            }
            if (existing != null) {
                resolver.openOutputStream(existing!!, "wt")?.use { it.write(bytes) }
                    ?: throw IllegalStateException("无法写入目标文件夹")
                return existing
            }
            val created = DocumentsContract.createDocument(resolver, treeDocUri, mime, fileName)
                ?: throw IllegalStateException("目标文件夹不允许创建文件")
            resolver.openOutputStream(created, "wt")?.use { it.write(bytes) }
                ?: throw IllegalStateException("无法写入目标文件夹")
            created
        }.getOrNull()
    }

    // ------------------------------------------------------------ Apply

    /** Launch the target IME (or generic viewer) with the saved skin file. Returns an honest message. */
    fun applyToIme(ctx: Context, uri: Uri, mime: String, target: ImeTarget): Pair<Boolean, String> {
        val detected = detect(ctx, target)
        val base = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (detected.installed && detected.packageName.isNotEmpty()) {
            val targeted = Intent(base).setPackage(detected.packageName)
            if (runCatching { ctx.startActivity(targeted) }.isSuccess) {
                return true to "已唤起 ${target.label}（${detected.packageName}）导入皮肤"
            }
        }
        if (runCatching { ctx.startActivity(Intent.createChooser(base, "选择输入法导入皮肤").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) {
            return true to "已打开系统选择器，请选择要导入的输入法（或文件管理器）"
        }
        return false to "未找到可接收皮肤包的应用，请到 ${target.label} 设置中手动导入：${target.dirHint}"
    }

    fun mimeFor(ext: String): String = when (ext) {
        "zip" -> "application/zip"
        else -> "application/octet-stream"
    }

    // ------------------------------------------------------------ History

    private const val PREF = "pifu_export_history_v1"
    private const val KEY = "history_json"

    fun loadHistory(ctx: Context): MutableList<ExportRecord> {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, null)
        val out = mutableListOf<ExportRecord>()
        if (raw.isNullOrBlank()) return out
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    ExportRecord(
                        id = o.optString("id"),
                        fileName = o.optString("fileName"),
                        targetKey = o.optString("targetKey"),
                        targetLabel = o.optString("targetLabel"),
                        savedUri = o.optString("savedUri"),
                        locationLabel = o.optString("locationLabel"),
                        sizeBytes = o.optLong("sizeBytes", 0L),
                        timestamp = o.optLong("timestamp", 0L),
                    )
                )
            }
        }
        return out
    }

    fun saveHistory(ctx: Context, list: List<ExportRecord>) {
        val arr = JSONArray()
        for (r in list) {
            arr.put(
                JSONObject()
                    .put("id", r.id).put("fileName", r.fileName)
                    .put("targetKey", r.targetKey).put("targetLabel", r.targetLabel)
                    .put("savedUri", r.savedUri).put("locationLabel", r.locationLabel)
                    .put("sizeBytes", r.sizeBytes).put("timestamp", r.timestamp)
            )
        }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    fun deleteSavedFile(ctx: Context, uriString: String) {
        runCatching {
            val uri = Uri.parse(uriString)
            if (uri.scheme == "content") ctx.contentResolver.delete(uri, null, null)
            else if (uri.scheme == "file") File(uri.path ?: return).delete()
        }
    }

    fun openUri(ctx: Context, uriString: String, mime: String, target: ImeTarget): Pair<Boolean, String> {
        val uri = Uri.parse(uriString)
        return applyToIme(ctx, uri, mime, target)
    }
}
