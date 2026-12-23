package shuting.top.pifu

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 淑婷制作机 · 全局崩溃捕手（v0.1.1 新增）。
 *
 * - 在 `PifuApp.onCreate()` 里最先安装（早于一切初始化）。
 * - 任何线程的未捕获异常都会把「完整堆栈 + 机型/系统/版本/阶段/最近轨迹」写进
 *   `filesDir/crash_log.txt`（纯文本，UTF-8），然后照常交给系统处理。
 * - 下次启动时 `MainActivity` 先读这份日志，展示一个纯文本的「报错日志」安全页：
 *   可以一键「复制报错日志」或「忽略继续」进入正常界面。
 * - 这里的一切写入/读取都用 runCatching 包住：CrashGuard 自己永远不能把 App 弄崩。
 */
object CrashGuard {
    private const val LOG_NAME = "crash_log.txt"
    private const val PREV_LOG_NAME = "crash_log.prev.txt"
    private const val MAX_LOG_CHARS = 200_000

    private val installed = AtomicBoolean(false)
    private val handling = AtomicBoolean(false)
    private val crumbs = ArrayDeque<String>()

    @Volatile var currentStage: String = "启动"
        private set

    /** 安装全局未捕获异常处理器（幂等）。 */
    fun install(context: Context) {
        val app = runCatching { context.applicationContext ?: context }.getOrNull() ?: return
        if (!installed.compareAndSet(false, true)) return
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { writeCrash(app, thread, throwable) }
            try {
                previous?.uncaughtException(thread, throwable)
                    ?: run {
                        android.os.Process.killProcess(android.os.Process.myPid())
                        kotlin.system.exitProcess(10)
                    }
            } catch (_: Throwable) {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    /** 记录当前进行到哪一步（会写进崩溃日志，方便一眼看出卡在哪一行）。 */
    fun mark(stage: String) {
        currentStage = stage
        runCatching {
            synchronized(crumbs) {
                crumbs.addLast("${timeNow("HH:mm:ss.SSS")} · $stage")
                while (crumbs.size > 24) crumbs.removeFirst()
            }
        }
    }

    private fun timeNow(pattern: String): String =
        runCatching { SimpleDateFormat(pattern, Locale.US).format(Date()) }.getOrDefault("")

    private fun breadcrumbs(): List<String> = runCatching {
        synchronized(crumbs) { crumbs.toList() }
    }.getOrDefault(emptyList())

    private fun writeCrash(app: Context, thread: Thread, throwable: Throwable) {
        if (!handling.compareAndSet(false, true)) return
        val text = buildCrashText(app, thread, throwable)
        val dir = app.filesDir
        val f = File(dir, LOG_NAME)
        runCatching {
            if (f.exists() && f.length() > 0) f.copyTo(File(dir, PREV_LOG_NAME), overwrite = true)
        }
        f.writeText(text.take(MAX_LOG_CHARS), Charsets.UTF_8)
    }

    private fun buildCrashText(app: Context, thread: Thread, throwable: Throwable): String {
        val sw = StringWriter()
        runCatching { PrintWriter(sw).use { pw -> throwable.printStackTrace(pw) } }
        val versionName = runCatching {
            val pm = app.packageManager
            @Suppress("DEPRECATION")
            pm.getPackageInfo(app.packageName, 0).versionName
        }.getOrNull() ?: "?"
        return buildString {
            appendLine("【淑婷制作机 · 崩溃记录】v$versionName")
            appendLine("时间: ${timeNow("yyyy-MM-dd HH:mm:ss")}")
            appendLine("机型: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("设备: brand=${Build.BRAND} device=${Build.DEVICE} hardware=${Build.HARDWARE}")
            appendLine("应用: ${app.packageName}")
            appendLine("线程: ${thread.name} (id=${thread.id})")
            appendLine("阶段: $currentStage")
            appendLine("异常: ${throwable.javaClass.name}")
            appendLine("消息: ${throwable.message ?: "(无)"}")
            appendLine()
            appendLine("—— 堆栈 ——")
            append(sw.toString())
            val crumbs = breadcrumbs()
            if (crumbs.isNotEmpty()) {
                appendLine()
                appendLine("—— 最近轨迹 ——")
                crumbs.forEach { appendLine("  $it") }
            }
        }
    }

    private fun logFile(context: Context): File? =
        runCatching { File(context.applicationContext.filesDir, LOG_NAME) }.getOrNull()

    fun hasPendingCrash(context: Context): Boolean = runCatching {
        val f = logFile(context)
        f != null && f.exists() && f.length() > 0
    }.getOrDefault(false)

    fun readPendingCrash(context: Context): String? = runCatching {
        val f = logFile(context)
        if (f != null && f.exists() && f.length() > 0) f.readText(Charsets.UTF_8) else null
    }.getOrNull()

    /** 用户点了「忽略继续」：清掉这次待展示的日志（上一份仍保留在 crash_log.prev.txt）。 */
    fun clearPendingCrash(context: Context) {
        runCatching { logFile(context)?.delete() }
    }

    fun copyToClipboard(context: Context, text: String): Boolean = runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("淑婷制作机崩溃日志", text))
        true
    }.getOrDefault(false)
}
