package shuting.top.pifu

import android.app.Application

/**
 * 淑婷制作机 Application。
 * v0.1.1：把 CrashGuard 装在 onCreate 的第一行，之后任何初始化异常都会落盘到
 * filesDir/crash_log.txt，下次启动一键复制。super.onCreate() 也兜底包住，
 * 绝不在显示界面之前硬崩。
 */
class PifuApp : Application() {
    override fun onCreate() {
        CrashGuard.install(this)
        CrashGuard.mark("Application.onCreate")
        runCatching { super.onCreate() }
            .onFailure { CrashGuard.mark("Application.super.onCreate 异常: ${it.javaClass.simpleName}: ${it.message}") }
        CrashGuard.mark("Application.onCreate 完成")
    }
}
