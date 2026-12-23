package shuting.top.pifu.net

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import shuting.top.pifu.model.ReleaseNotes
import shuting.top.pifu.model.VersionManifest
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class UpdateException(message: String) : Exception(message)

/**
 * Built-in updater: checks version.json, compares versionCode, downloads the
 * APK with progress, verifies SHA-256, requests install permission and opens
 * the system installer via FileProvider. Because every release is signed with
 * the same permanent keystore, updates install in place without uninstalling.
 */
object AppUpdater {
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .callTimeout(300, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun certSha256(ctx: Context): String {
        return try {
            val pm = ctx.packageManager
            val info = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            val certs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val si = info.signingInfo
                if (si != null) {
                    if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
                } else null
            } else {
                @Suppress("DEPRECATION")
                info.signatures
            }
            val sig = certs?.firstOrNull() ?: return "—"
            val md = MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
            md.joinToString(":") { "%02X".format(it) }
        } catch (_: Throwable) { "—" }
    }

    suspend fun check(url: String): VersionManifest = withContext(Dispatchers.IO) {
        if (url.isBlank()) throw UpdateException("更新地址为空")
        val req = Request.Builder()
            .url(url.trim())
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache")
            .build()
        val (code, body) = try {
            client.newCall(req).execute().use { it.code to (it.body?.string().orEmpty()) }
        } catch (e: Exception) {
            throw UpdateException("连接更新服务器失败：${e.message ?: e.javaClass.simpleName}")
        }
        if (code !in 200..299) throw UpdateException("更新地址返回 HTTP $code（${url.take(80)}）")
        val o = try { JSONObject(body) } catch (_: Throwable) { throw UpdateException("version.json 不是合法 JSON") }
        val vc = o.optInt("versionCode", 0)
        val vn = o.optString("versionName", "")
        val apk = o.optString("apkUrl", "").ifBlank { o.optString("apk_url", "") }
        if (vc <= 0 || apk.isBlank()) throw UpdateException("version.json 缺少 versionCode 或 apkUrl")
        val notesObj = o.optJSONObject("notes") ?: o.optJSONObject("changelog")
        val resolvedNotes = ReleaseNotes(
            added = pickNotes(notesObj, o, arrayOf("added", "new", "features")),
            fixes = pickNotes(notesObj, o, arrayOf("fixes", "fix", "fixed")),
            improvements = pickNotes(notesObj, o, arrayOf("improvements", "optimize", "optimized", "changes")),
        )
        VersionManifest(
            versionCode = vc,
            versionName = vn,
            apkUrl = apk,
            sha256 = o.optString("sha256", "").trim().lowercase(),
            notes = resolvedNotes,
            publishedAt = o.optString("publishedAt", ""),
        )
    }

    private fun pickNotes(notesObj: JSONObject?, root: JSONObject, keys: Array<String>): List<String> {
        val sources = listOfNotNull(notesObj, root)
        for (src in sources) {
            for (k in keys) {
                val a: JSONArray = src.optJSONArray(k) ?: continue
                val out = ArrayList<String>()
                for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotBlank() }?.let { out.add(it) }
                if (out.isNotEmpty()) return out
            }
        }
        return emptyList()
    }

    suspend fun download(
        ctx: Context,
        manifest: VersionManifest,
        onProgress: (Int) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val outFile = File(dir, "pifu-update-${manifest.versionCode}.apk")
        val req = Request.Builder().url(manifest.apkUrl).header("Accept", "application/vnd.android.package-archive").build()
        try {
            downloadClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw UpdateException("下载 APK 失败：HTTP ${resp.code}")
                val body = resp.body ?: throw UpdateException("下载响应为空")
                val total = body.contentLength()
                val md = MessageDigest.getInstance("SHA-256")
                var read = 0L
                var lastPct = -1
                body.byteStream().use { input ->
                    outFile.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            md.update(buf, 0, n)
                            read += n
                            if (total > 0) {
                                val pct = ((read * 100) / total).toInt().coerceIn(0, 100)
                                if (pct != lastPct) { lastPct = pct; onProgress(pct) }
                            }
                        }
                    }
                }
                val digest = md.digest().joinToString("") { "%02x".format(it) }
                if (manifest.sha256.isNotBlank() && !digest.equals(manifest.sha256, ignoreCase = true)) {
                    outFile.delete()
                    throw UpdateException("APK SHA-256 校验失败：期望 ${manifest.sha256.take(16)}… 实际 ${digest.take(16)}…")
                }
                onProgress(100)
            }
        } catch (e: UpdateException) {
            throw e
        } catch (e: Exception) {
            throw UpdateException("下载失败：${e.message ?: e.javaClass.simpleName}")
        }
        outFile
    }

    fun canInstall(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.packageManager.canRequestPackageInstalls() else true

    fun openInstallPermission(ctx: Context) {
        val i = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${ctx.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(i) }.onFailure {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    fun installApk(ctx: Context, apk: File): Pair<Boolean, String> {
        if (!apk.exists()) return false to "APK 文件不存在，请重新下载"
        return try {
            val uri: Uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
            val i = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(i)
            true to "已打开系统安装器，直接覆盖安装即可（同一签名，无需卸载）"
        } catch (e: Exception) {
            false to "打开系统安装器失败：${e.message ?: e.javaClass.simpleName}"
        }
    }
}
