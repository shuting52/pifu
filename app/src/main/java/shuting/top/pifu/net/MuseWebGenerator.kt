package shuting.top.pifu.net

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import shuting.top.pifu.model.MuseImageModel
import shuting.top.pifu.platform.AccountStore
import kotlin.coroutines.resume

/**
 * Primary generation path: drive https://muse.ai/ inside an app-owned WebView
 * using the active account's saved session cookies.
 *
 * v0.1.5 fixes (from the user's live vivo screenshots):
 *  1. STRICT SERIALIZATION: every job goes through a [Mutex]-guarded queue — a 26-key
 *     job and a 9-key job (or a per-PNG batch) NEVER hit the same muse.ai session
 *     concurrently. Callers may enqueue freely; jobs run one at a time and each
 *     callback fires exactly once.
 *  2. REAL MOBILE LAYOUT: the hidden WebView is hosted at 390×844 dp (not 1×1 px), so
 *     `getBoundingClientRect()` / visibility checks behave exactly like a visible
 *     phone browser. Cookies are applied + flushed before every load.
 *  3. ROBUST COMPOSER FINDER: waits up to 25 s after page load (retry every 500 ms)
 *     for a real hydrated composer (textarea / contenteditable / role=textbox, or an
 *     input whose placeholder/aria-label mentions 消息/Message/Ask/输入…). The page
 *     title is never used to reject a valid composer.
 *  4. REACT-COMPATIBLE INPUT: native value setter + InputEvent for textarea/input;
 *     execCommand('insertText') / textContent + beforeinput/input for contenteditable;
 *     visible Send button click (aria-label Send/发送) or Enter key dispatch, with
 *     verification/retry if the composer still holds the prompt.
 *  5. NEW <img> CAPTURE: snapshots all existing img.src before sending, then polls
 *     for a NEW large loaded image (naturalWidth ≥ 180 && naturalHeight ≥ 100, not an
 *     avatar/icon), and extracts its pixels via in-page fetch(credentials:'include')
 *     → FileReader/canvas first, falling back to OkHttp with Muse cookies.
 *  6. 抓回最新生成图: [recoverLatest] pulls the latest generated image from the
 *     current Muse conversation with one tap (uses the same hidden WebView).
 *
 * Nothing is fabricated: failures report the real page URL / title / timeout.
 */
object MuseWebGenerator {
    data class UiState(
        val running: Boolean = false,
        val phase: String = "",
        val error: String? = null,
    )

    var uiState by mutableStateOf(UiState())
        private set

    private class GenJob(
        val cookie: String,
        val prompt: String,
        val model: MuseImageModel,
        val recoverOnly: Boolean,
        val onDone: (Result<Bitmap>) -> Unit,
    ) {
        var finished: Boolean = false
        var coroutine: Job? = null
    }

    private data class LoadEvent(val url: String, val error: String?)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobMutex = Mutex()
    private val queue = ArrayList<GenJob>()
    private var activeJob: GenJob? = null

    private var appContext: Context? = null
    private var webView: WebView? = null
    private var pageSignal: CompletableDeferred<LoadEvent>? = null
    private var imageSignal: CompletableDeferred<Bitmap>? = null
    private var helpersInstalled = false
    private var lastPageCookie: String = ""

    private const val LOAD_TIMEOUT_MS = 35_000L
    private const val COMPOSER_WAIT_MS = 25_000L
    private const val TIMEOUT_MS = 200_000L
    private const val VIEW_WIDTH_DP = 390
    private const val VIEW_HEIGHT_DP = 844

    fun prepare(context: Context) {
        if (appContext == null) appContext = context.applicationContext ?: context
    }

    /** Current hidden-session URL (used by the visible 查看实时会话 viewer to open the same conversation). */
    fun currentUrl(): String = runCatching { webView?.url }.getOrNull().orEmpty()

    @SuppressLint("SetJavaScriptEnabled")
    fun attach(context: Context, existing: WebView? = null): WebView {
        webView?.let { return it }
        appContext = context.applicationContext ?: context
        val wv = existing ?: WebView(context)
        configureWebView(wv)
        webView = wv
        return wv
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(wv: WebView) {
        val dm = wv.resources.displayMetrics
        val wPx = (VIEW_WIDTH_DP * dm.density).toInt().coerceAtLeast(VIEW_WIDTH_DP)
        val hPx = (VIEW_HEIGHT_DP * dm.density).toInt().coerceAtLeast(VIEW_HEIGHT_DP)
        if (wv.parent == null) {
            wv.layoutParams = ViewGroup.LayoutParams(wPx, hPx)
        }
        wv.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        val s = wv.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.loadsImagesAutomatically = true
        s.mediaPlaybackRequiresUserGesture = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        s.javaScriptCanOpenWindowsAutomatically = true
        s.useWideViewPort = false
        s.loadWithOverviewMode = false
        s.setSupportZoom(false)
        s.builtInZoomControls = false
        s.displayZoomControls = false
        s.userAgentString = MuseHttp.UA
        s.allowFileAccess = false
        s.allowContentAccess = false
        wv.isClickable = false
        wv.isFocusable = false
        wv.isFocusableInTouchMode = false
        wv.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
        }
        wv.addJavascriptInterface(object {
            @JavascriptInterface
            fun onImage(b64: String) {
                scope.launch { handleImageCallback(b64) }
            }

            @JavascriptInterface
            fun onError(msg: String) {
                // Polling continues; the fetch path falls back to OkHttp with Muse cookies.
            }
        }, "PifuWeb")
        wv.webChromeClient = WebChromeClient()
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (!url.isNullOrBlank()) {
                    pageSignal?.complete(LoadEvent(url, null))
                }
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                super.onReceivedError(view, request, error)
                if (request != null && request.isForMainFrame) {
                    val u = request.url?.toString().orEmpty()
                    pageSignal?.complete(LoadEvent(u, "网络错误 ${error?.errorCode ?: 0}：${error?.description ?: "unknown"}"))
                }
            }
        }
    }

    private fun isMuseUrl(url: String): Boolean = try {
        val host = android.net.Uri.parse(url).host?.lowercase().orEmpty()
        host == "muse.ai" || host.endsWith(".muse.ai")
    } catch (_: Throwable) { false }

    private fun isLoginUrl(url: String): Boolean {
        if (url.isBlank()) return false
        return try {
            val u = android.net.Uri.parse(url)
            val host = u.host?.lowercase().orEmpty()
            val path = (u.path ?: "").lowercase()
            if (host.startsWith("auth.")) return true
            if (host == "accounts.google.com" || host == "www.facebook.com") return true
            val p = if (path.endsWith("/")) path else "$path/"
            Regex("^/(login|signin|sign-in|signup|sign-up|auth|register|verify|otp)/").containsMatchIn(p)
        } catch (_: Throwable) { false }
    }

    /** Enqueue a generation job; jobs are strictly serialized via [jobMutex]. */
    fun generate(
        cookie: String,
        prompt: String,
        model: MuseImageModel,
        onDone: (Result<Bitmap>) -> Unit,
    ) {
        if (cookie.isBlank()) {
            onDone(Result.failure(Exception("当前账号没有可用的登录 Cookie，请重新登录")))
            return
        }
        enqueue(GenJob(cookie, prompt, model, recoverOnly = false, onDone = onDone))
    }

    /** Pull the latest generated image from the current Muse conversation (1 tap). */
    fun recoverLatest(cookie: String, onDone: (Result<Bitmap>) -> Unit) {
        if (cookie.isBlank()) {
            onDone(Result.failure(Exception("当前账号没有可用的登录 Cookie，请重新登录")))
            return
        }
        enqueue(GenJob(cookie, "", MuseImageModel.IMAGE_2, recoverOnly = true, onDone = onDone))
    }

    private fun enqueue(job: GenJob) {
        queue.add(job)
        uiState = UiState(running = true, phase = if (job.recoverOnly) "等待从 Muse 会话抓回最新生成图…" else "任务已加入队列…")
        job.coroutine = scope.launch {
            try {
                jobMutex.withLock {
                    if (job.finished) return@launch
                    val result = runJob(job)
                    completeJob(job, result)
                }
            } catch (_: CancellationException) {
                completeJob(job, Result.failure(Exception("已取消生成")))
            } catch (t: Throwable) {
                completeJob(job, Result.failure(Exception(t.message ?: t.javaClass.simpleName)))
            }
        }
    }

    /** Cancel the active job and every queued job; each callback receives 「已取消生成」 once. */
    fun cancel() {
        val jobs = queue.toList()
        if (jobs.isEmpty()) {
            uiState = UiState(running = false, phase = "", error = null)
            return
        }
        jobs.forEach { it.coroutine?.cancel() }
        jobs.forEach { if (!it.finished) completeJob(it, Result.failure(Exception("已取消生成"))) }
        queue.clear()
        pageSignal?.cancel()
        pageSignal = null
        imageSignal?.cancel()
        imageSignal = null
        activeJob = null
        uiState = UiState(running = false, phase = "", error = null)
    }

    private fun completeJob(job: GenJob, result: Result<Bitmap>) {
        if (job.finished) return
        job.finished = true
        queue.remove(job)
        val wasActive = activeJob === job
        if (wasActive) activeJob = null
        if (wasActive) {
            val err = result.exceptionOrNull()?.message
            val cancelled = err?.contains("已取消") == true
            uiState = when {
                queue.isNotEmpty() -> UiState(running = true, phase = "下一张任务排队中…", error = null)
                result.isSuccess -> UiState(running = false, phase = "生成完成", error = null)
                cancelled -> UiState(running = false, phase = "", error = null)
                else -> UiState(running = false, phase = "", error = err)
            }
        }
        job.onDone(result)
    }

    private suspend fun runJob(job: GenJob): Result<Bitmap> {
        activeJob = job
        return try {
            val ctx = appContext ?: return Result.failure(Exception("网页会话未初始化"))
            uiState = UiState(running = true, phase = "正在注入账号 Cookie…")
            // Wait briefly for MainActivity's Compose host to create the WebView with the Activity context.
            var wv = webView
            if (wv == null) {
                val waitHost = SystemClock.uptimeMillis() + 3_000L
                while (webView == null && SystemClock.uptimeMillis() < waitHost) {
                    delay(60)
                }
                wv = webView
            }
            if (wv == null) {
                wv = runCatching { attach(ctx) }.getOrNull()
                    ?: return Result.failure(Exception("网页会话初始化失败"))
            }
            // Wait briefly for the hidden host to attach the WebView to the window.
            val attachDeadline = SystemClock.uptimeMillis() + 4_000L
            while (!wv.isAttachedToWindow && SystemClock.uptimeMillis() < attachDeadline) {
                delay(80)
            }
            ensureMobileLayout(wv)
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(wv, true)
            AccountStore.applyCookies(job.cookie)
            runCatching { cm.flush() }
            delay(150)

            // ---- load muse.ai with the account session (recoverLatest reuses the current conversation page when possible)
            val existingUrl = wv.url.orEmpty()
            val canReusePage = job.recoverOnly && lastPageCookie == job.cookie && isMuseUrl(existingUrl) && !isLoginUrl(existingUrl)
            if (!canReusePage) {
                uiState = UiState(running = true, phase = "正在打开 muse.ai（注入账号会话）…")
                val signal = CompletableDeferred<LoadEvent>()
                pageSignal = signal
                helpersInstalled = false
                lastPageCookie = ""
                wv.loadUrl("https://muse.ai/")
                val ev = withTimeoutOrNull(LOAD_TIMEOUT_MS) { signal.await() }
                    ?: return Result.failure(Exception("Muse 页面加载超时（${LOAD_TIMEOUT_MS / 1000} 秒）"))
                if (ev.error != null) return Result.failure(Exception("Muse 页面加载失败：${ev.error}"))
                if (isLoginUrl(ev.url)) {
                    return Result.failure(Exception("当前账号登录已失效（被跳转到登录页），请重新登录后再生成"))
                }
                if (!isMuseUrl(ev.url)) {
                    return Result.failure(Exception("Muse 页面被重定向到其他站点（${ev.url.take(160)}），可能登录已失效，请重新登录后再试"))
                }
                lastPageCookie = job.cookie
            } else {
                uiState = UiState(running = true, phase = "正在当前 Muse 会话里查找最新生成图…")
            }
            evalJs(wv, ENSURE_HELPERS_JS)
            helpersInstalled = true

            if (job.recoverOnly) return runRecover(wv, job)

            // ---- wait for the hydrated composer: retry every 500 ms up to 25 s
            uiState = UiState(running = true, phase = "正在寻找 Muse 输入框…")
            val composerDeadline = SystemClock.uptimeMillis() + COMPOSER_WAIT_MS
            var composerFound = false
            var lastInfo = "{}"
            while (SystemClock.uptimeMillis() < composerDeadline) {
                evalJs(wv, ENSURE_HELPERS_JS)
                val has = evalJs(wv, "(window.__pifuHasComposer && window.__pifuHasComposer()) ? 'yes' : 'no'")
                if (has.contains("yes")) {
                    composerFound = true
                    break
                }
                lastInfo = evalJs(wv, "window.__pifuPageInfo ? window.__pifuPageInfo() : '{}'")
                val detail = parseObj(lastInfo)
                val curUrl = detail?.optString("url", "").orEmpty()
                if (detail?.optBoolean("loggedOut", false) == true || isLoginUrl(curUrl)) {
                    return Result.failure(Exception("Muse 登录已失效（页面跳转到登录页），请重新登录账号后再生成"))
                }
                delay(500)
            }
            if (!composerFound) {
                val detail = parseObj(lastInfo)
                val title = detail?.optString("title", "").orEmpty()
                val url = detail?.optString("url", "").orEmpty()
                return Result.failure(
                    Exception("未找到 Muse 输入框（已等待 ${COMPOSER_WAIT_MS / 1000} 秒，页面可能未登录或结构变化）。当前页面：$title $url")
                )
            }

            // ---- snapshot existing images BEFORE sending
            evalJs(wv, "window.__pifuMark ? window.__pifuMark() : 'err'")
            delay(150)

            // ---- set text + send (React-compatible; JS retries click/Enter only if composer still holds prompt)
            uiState = UiState(running = true, phase = "正在发送提示词（${job.model.label}）…")
            val promptJson = JSONObject.quote(job.prompt)
            val sendRes = evalJs(wv, "window.__pifuSend ? window.__pifuSend($promptJson) : 'no-helper'")
            if (!sendRes.contains("sent")) {
                val retry = evalJs(wv, ENSURE_HELPERS_JS + "; window.__pifuSend ? window.__pifuSend($promptJson) : 'no-helper'")
                if (!retry.contains("sent")) {
                    return Result.failure(Exception("发送提示词失败：Muse 输入框没有响应（$retry）"))
                }
            }
            uiState = UiState(running = true, phase = "已发送提示词，等待 ${job.model.label} 生成（最长约 ${TIMEOUT_MS / 1000} 秒）…")

            // ---- poll for a NEW large generated image
            val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
            var tick = 0
            val failedSrcAt = HashMap<String, Long>()
            while (SystemClock.uptimeMillis() < deadline) {
                if (job.finished) return Result.failure(Exception("已取消生成"))
                delay(1500)
                tick++
                if (tick % 3 == 0) {
                    // reinstall helpers if the SPA did a full document reload
                    evalJs(wv, ENSURE_HELPERS_JS)
                }
                val raw = evalJs(wv, "window.__pifuPoll ? window.__pifuPoll() : '[]'")
                val arr = parseArr(raw)
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val src = o.optString("src", "")
                        if (src.isBlank()) continue
                        if (!o.optBoolean("complete", false)) continue
                        val lastTry = failedSrcAt[src]
                        if (lastTry != null && SystemClock.uptimeMillis() - lastTry < 12_000L) continue
                        uiState = UiState(running = true, phase = "已发现新生成图片，正在取回原图…")
                        val bmp = fetchImage(wv, src, job.cookie)
                        if (bmp != null) return Result.success(bmp)
                        failedSrcAt[src] = SystemClock.uptimeMillis()
                    }
                }
                // If the prompt is still sitting in the composer (send didn't go through), retry it.
                if (tick == 6 || tick == 14) {
                    val st = parseObj(evalJs(wv, "window.__pifuSendState ? window.__pifuSendState() : '{}'"))
                    if (st?.optBoolean("pending", false) == true) {
                        uiState = UiState(running = true, phase = "提示词似乎还没发出，正在重新发送…")
                        evalJs(wv, "window.__pifuMark ? window.__pifuMark() : 'err'")
                        evalJs(wv, "window.__pifuSend ? window.__pifuSend($promptJson) : 'no-helper'")
                        uiState = UiState(running = true, phase = "已发送提示词，等待 ${job.model.label} 生成（最长约 ${TIMEOUT_MS / 1000} 秒）…")
                    }
                }
                if (tick % 5 == 0) {
                    val d = parseObj(evalJs(wv, "window.__pifuPageInfo ? window.__pifuPageInfo() : '{}'"))
                    val u = d?.optString("url", "").orEmpty()
                    if (d?.optBoolean("loggedOut", false) == true || isLoginUrl(u)) {
                        return Result.failure(Exception("Muse 登录已失效，请重新登录账号后再生成"))
                    }
                }
            }
            Result.failure(
                Exception(
                    "等待生成超时（${TIMEOUT_MS / 1000} 秒）。可能 Muse 网页端正在排队或页面结构变化，" +
                        "请稍后重试；也可以点「查看实时会话」看看账号里是否已经生成，再点「抓回最新生成图」。"
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(Exception(t.message ?: t.javaClass.simpleName))
        }
    }

    private suspend fun runRecover(wv: WebView, job: GenJob): Result<Bitmap> {
        uiState = UiState(running = true, phase = "正在从 Muse 会话抓回最新生成图…")
        val deadline = SystemClock.uptimeMillis() + 20_000L
        var src = ""
        while (SystemClock.uptimeMillis() < deadline) {
            if (job.finished) return Result.failure(Exception("已取消生成"))
            val raw = evalJs(wv, "window.__pifuLatest ? window.__pifuLatest() : ''")
            if (raw.startsWith("http") || raw.startsWith("data:image") || raw.startsWith("blob:")) {
                src = raw
                break
            }
            delay(700)
        }
        if (src.isBlank()) {
            return Result.failure(
                Exception("当前 Muse 会话里没有找到已生成的大图（可以点「查看实时会话」进入会话并打开生成结果后再抓回）")
            )
        }
        val bmp = fetchImage(wv, src, job.cookie)
        return if (bmp != null) {
            Result.success(bmp)
        } else {
            Result.failure(Exception("找到了最新生成图的地址，但取回原图失败（可能是会话已过期或图片链接需要登录）"))
        }
    }

    private suspend fun fetchImage(wv: WebView, src: String, accountCookie: String): Bitmap? {
        val trimmed = src.trim()
        if (trimmed.startsWith("data:image")) {
            val idx = trimmed.indexOf(',')
            if (idx > 0) {
                val bytes = runCatching { Base64.decode(trimmed.substring(idx + 1), Base64.DEFAULT) }.getOrNull()
                val bmp = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                if (bmp != null) return bmp
            }
            return null
        }
        // 1) in-page fetch with credentials (works for session-authenticated / blob URLs) → base64 → FileReader/canvas
        val signal = CompletableDeferred<Bitmap>()
        imageSignal = signal
        val srcJson = JSONObject.quote(trimmed)
        val fetchRes = evalJs(wv, "window.__pifuFetchImage ? window.__pifuFetchImage($srcJson) : 'no-helper'")
        var result: Bitmap? = null
        if (fetchRes.contains("fetching")) {
            result = withTimeoutOrNull(12_000L) { signal.await() }
        }
        if (imageSignal === signal) imageSignal = null
        if (result != null) return result

        // 2) native OkHttp fallback with Muse cookies
        val cookie = runCatching { CookieManager.getInstance().getCookie(trimmed) }.getOrNull().orEmpty()
            .ifBlank { runCatching { AccountStore.snapshotCookies() }.getOrNull().orEmpty() }
            .ifBlank { accountCookie }
        val bytes = withContext(Dispatchers.IO) { MuseHttp.download(trimmed, cookie) }
        if (bytes != null) {
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (bmp != null) return bmp
        }
        return null
    }

    private fun handleImageCallback(b64: String) {
        val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull() ?: return
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return
        imageSignal?.complete(bmp)
    }

    private fun ensureMobileLayout(wv: WebView) {
        val dm = wv.resources.displayMetrics
        val w = (VIEW_WIDTH_DP * dm.density).toInt().coerceAtLeast(VIEW_WIDTH_DP)
        val h = (VIEW_HEIGHT_DP * dm.density).toInt().coerceAtLeast(VIEW_HEIGHT_DP)
        if (wv.width < w / 2 || wv.height < h / 2) {
            runCatching {
                wv.measure(
                    View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
                )
                wv.layout(0, 0, w, h)
            }
        }
    }

    private suspend fun evalJs(wv: WebView, js: String): String = suspendCancellableCoroutine { cont ->
        try {
            wv.evaluateJavascript(js) { raw ->
                if (cont.isActive) cont.resume(unescape(raw))
            }
        } catch (_: Throwable) {
            if (cont.isActive) cont.resume("")
        }
    }

    private fun parseObj(raw: String): JSONObject? {
        val t = raw.trim()
        if (!t.startsWith("{")) return null
        return runCatching { JSONObject(t) }.getOrNull()
    }

    private fun parseArr(raw: String): JSONArray? {
        val t = raw.trim()
        if (!t.startsWith("[")) return null
        return runCatching { JSONArray(t) }.getOrNull()
    }

    private fun unescape(raw: String?): String {
        if (raw == null) return ""
        val t = raw.trim()
        if (t == "null" || t.isEmpty()) return ""
        return try {
            if (t.startsWith("\"")) (JSONTokener(t).nextValue() as? String) ?: t else t
        } catch (_: Throwable) { t }
    }

    private val ENSURE_HELPERS_JS = """
        (function(){
          try {
            if (window.__pifuHelpersReady && window.__pifuHasComposer && window.__pifuMark && window.__pifuPoll && window.__pifuSend && window.__pifuFetchImage && window.__pifuLatest) return 'ok';
            function inViewport(el){
              try {
                if (!el) return false;
                var r = el.getBoundingClientRect();
                if (r.width <= 0 || r.height <= 0) return false;
                var st = window.getComputedStyle ? window.getComputedStyle(el) : null;
                if (st && (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0')) return false;
                return true;
              } catch(e){ return false; }
            }
            function lower(s){ return String(s || '').toLowerCase(); }
            function metaOf(el){
              return lower((el.getAttribute('placeholder')||'') + ' ' + (el.getAttribute('aria-label')||'') + ' ' + (el.getAttribute('data-placeholder')||'') + ' ' + (el.getAttribute('data-testid')||'') + ' ' + (el.getAttribute('role')||'') + ' ' + (el.getAttribute('name')||''));
            }
            function findComposer(){
              try {
                var keyword = /消息|message|ask|输入|说点什么|anything|type|prompt|问|聊|send a message/;
                var list = document.querySelectorAll('textarea, [contenteditable="true"], [role="textbox"], input[type="text"], input:not([type])');
                var best = null, bestScore = -1;
                for (var i = 0; i < list.length; i++) {
                  var el = list[i];
                  if (!inViewport(el)) continue;
                  if (el.disabled || el.readOnly) continue;
                  var tag = (el.tagName || '').toUpperCase();
                  var meta = metaOf(el);
                  var isCE = el.getAttribute && el.getAttribute('contenteditable') === 'true';
                  var isRoleBox = el.getAttribute && el.getAttribute('role') === 'textbox';
                  var score = 0;
                  if (keyword.test(meta)) score += 10;
                  if (tag === 'TEXTAREA') score += 5;
                  if (isCE || isRoleBox) score += 4;
                  if (tag === 'INPUT') {
                    var ty = lower(el.getAttribute('type') || 'text');
                    if (ty && ty !== 'text') continue;
                    if (/search|搜索|email|邮箱/.test(meta)) continue;
                    if (!keyword.test(meta)) continue;
                    score += 1;
                  }
                  if (tag === 'TEXTAREA' || isCE || isRoleBox) {
                    var r = el.getBoundingClientRect();
                    var vh = window.innerHeight || (document.documentElement && document.documentElement.clientHeight) || 844;
                    if (vh > 0 && r.top > vh * 0.35) score += 3;
                  }
                  if (score > bestScore) { bestScore = score; best = el; }
                }
                return best;
              } catch(e){ return null; }
            }
            function findSend(){
              try {
                var btns = document.querySelectorAll('button, [role="button"], input[type="submit"]');
                var best = null, bestScore = -1;
                var comp = findComposer();
                for (var i = 0; i < btns.length; i++) {
                  var b = btns[i];
                  if (!inViewport(b) || b.disabled) continue;
                  var label = lower((b.getAttribute('aria-label')||'') + ' ' + (b.getAttribute('title')||'') + ' ' + (b.getAttribute('data-testid')||'') + ' ' + (b.innerText||'') + ' ' + (b.value||''));
                  if (/resend|重新发送|send code|获取验证码/.test(label)) continue;
                  var score = -1;
                  if (/发送|send|submit/.test(label)) score = 10;
                  else if (b.getAttribute('type') === 'submit') score = 6;
                  else if (/arrow|up|提交/.test(label)) score = 4;
                  else if (comp && b.querySelector && b.querySelector('svg')) {
                    try {
                      var br = b.getBoundingClientRect();
                      var cr = comp.getBoundingClientRect();
                      var dx = Math.abs((br.left + br.width/2) - (cr.right - 6));
                      var dy = Math.abs((br.top + br.height/2) - (cr.top + cr.height/2));
                      if (dx < 90 && dy < 70 && br.width <= 110 && br.height <= 110) score = 2;
                    } catch(e){}
                  }
                  if (score > bestScore) { bestScore = score; best = b; }
                }
                if (bestScore >= 2) return best;
                return null;
              } catch(e){ return null; }
            }
            function setVal(el, text){
              try { el.focus(); } catch(e){}
              var tag = (el.tagName || '').toUpperCase();
              if (tag === 'TEXTAREA' || tag === 'INPUT') {
                var proto = tag === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                var desc = Object.getOwnPropertyDescriptor(proto, 'value');
                if (desc && desc.set) desc.set.call(el, text); else el.value = text;
                try { el.dispatchEvent(new InputEvent('input', {bubbles:true, cancelable:false, data:text, inputType:'insertText'})); }
                catch(e){ try { el.dispatchEvent(new Event('input', {bubbles:true})); } catch(e2){} }
                try { el.dispatchEvent(new Event('change', {bubbles:true})); } catch(e){}
              } else {
                try {
                  var range = document.createRange(); range.selectNodeContents(el);
                  var sel = window.getSelection(); sel.removeAllRanges(); sel.addRange(range);
                } catch(e){}
                var ok = false;
                try { ok = document.execCommand('insertText', false, text); } catch(e){ ok = false; }
                var got = (el.innerText || el.textContent || '');
                if (!ok || got.indexOf(text.slice(0, 10)) < 0) {
                  try {
                    el.textContent = text;
                    try { el.dispatchEvent(new InputEvent('beforeinput', {bubbles:true, cancelable:true, inputType:'insertText', data:text})); } catch(e){}
                    try { el.dispatchEvent(new InputEvent('input', {bubbles:true, cancelable:false, inputType:'insertText', data:text})); }
                    catch(e){ el.dispatchEvent(new Event('input', {bubbles:true})); }
                  } catch(e){}
                }
                try { el.dispatchEvent(new Event('change', {bubbles:true})); } catch(e){}
              }
            }
            function textOf(el){
              if (!el) return '';
              if (el.value !== undefined && (el.tagName === 'TEXTAREA' || el.tagName === 'INPUT')) return String(el.value || '');
              return String(el.innerText || el.textContent || '');
            }
            function pressEnter(el){
              try {
                if (!el) return;
                el.focus();
                var types = ['keydown','keypress','keyup'];
                for (var i = 0; i < types.length; i++) {
                  try { el.dispatchEvent(new KeyboardEvent(types[i], {key:'Enter', code:'Enter', keyCode:13, which:13, bubbles:true, cancelable:true})); } catch(e){}
                }
              } catch(e){}
            }
            function looksAvatar(img){
              var m = lower((img.className || '') + ' ' + (img.alt || '') + ' ' + (img.getAttribute('data-testid') || '') + ' ' + (img.id || ''));
              return /avatar|emoji|profile|favicon|logo\b|icon\b|badge|reaction/.test(m);
            }
            function isBigImage(img){
              try {
                if (!img || !img.src) return false;
                var w = img.naturalWidth || 0, h = img.naturalHeight || 0;
                if (w < 180 || h < 100) return false;
                if (looksAvatar(img)) return false;
                if (img.closest && img.closest('header, nav, aside')) return false;
                return true;
              } catch(e){ return false; }
            }
            function srcOf(img){ return img.currentSrc || img.src || ''; }
            window.__pifuHasComposer = function(){
              try { return !!findComposer(); } catch(e){ return false; }
            };
            window.__pifuMark = function(){
              try {
                var seen = {};
                var imgs = document.querySelectorAll('img');
                for (var i = 0; i < imgs.length; i++) {
                  var s = srcOf(imgs[i]);
                  if (s) seen[s] = true;
                }
                var nodes = document.querySelectorAll('[data-testid^="hatch-chat-attachment-presentation-"]');
                for (var j = 0; j < nodes.length; j++) {
                  var id = nodes[j].getAttribute('data-testid');
                  if (id) seen['id:' + id] = true;
                }
                window.__pifuSeen = seen;
                try { sessionStorage.setItem('__pifuSeen', JSON.stringify(seen)); } catch(e){}
                return 'ok';
              } catch(e){ return 'err'; }
            };
            window.__pifuSendState = function(){
              try {
                var el = findComposer();
                var p = window.__pifuLastPrompt || '';
                var txt = textOf(el);
                var pending = !!(el && p && txt.indexOf(p.slice(0, 12)) >= 0);
                return JSON.stringify({pending: pending, hasComposer: !!el, hasSend: !!findSend(), len: txt.length});
              } catch(e){ return '{}'; }
            };
            window.__pifuSend = function(prompt){
              try {
                var el = findComposer();
                if (!el) return 'no-composer';
                if (!window.__pifuSeen) {
                  try { window.__pifuSeen = JSON.parse(sessionStorage.getItem('__pifuSeen') || '{}'); }
                  catch(e){ window.__pifuSeen = {}; }
                }
                window.__pifuLastPrompt = prompt;
                window.__pifuSendLog = [];
                var needle = prompt.slice(0, 14);
                function stillHasPrompt(){
                  var cur = findComposer() || el;
                  return textOf(cur).indexOf(needle) >= 0;
                }
                function attempt(n){
                  try {
                    var cur = findComposer() || el;
                    if (n === 0) {
                      setVal(cur, prompt);
                      window.__pifuSendLog.push('set@0');
                    } else {
                      if (!stillHasPrompt()) { window.__pifuSendLog.push('cleared@' + n); return; }
                      setVal(cur, prompt);
                      window.__pifuSendLog.push('reset@' + n);
                    }
                  } catch(e){ window.__pifuSendLog.push('seterr:' + e); }
                  try {
                    var b = findSend();
                    if (b && !b.disabled) {
                      b.click();
                      window.__pifuSendLog.push('click@' + n);
                    } else {
                      pressEnter(findComposer() || el);
                      window.__pifuSendLog.push('enter@' + n);
                    }
                  } catch(e){ window.__pifuSendLog.push('senderr:' + e); }
                }
                attempt(0);
                setTimeout(function(){ attempt(1); }, 900);
                setTimeout(function(){ attempt(2); }, 2200);
                return 'sent';
              } catch(e){ return 'err:' + e; }
            };
            window.__pifuPoll = function(){
              try {
                if (!window.__pifuSeen) {
                  try { window.__pifuSeen = JSON.parse(sessionStorage.getItem('__pifuSeen') || '{}'); }
                  catch(e){ window.__pifuSeen = {}; }
                }
                var out = [];
                var imgs = document.querySelectorAll('img');
                for (var i = 0; i < imgs.length; i++) {
                  var img = imgs[i];
                  var s = srcOf(img);
                  if (!s) continue;
                  if (window.__pifuSeen[s]) continue;
                  if (!isBigImage(img)) continue;
                  var w = img.naturalWidth || 0, h = img.naturalHeight || 0;
                  if (!(img.complete && w > 0 && h > 0)) continue;
                  out.push({src: s, w: w, h: h, complete: true});
                }
                var atts = document.querySelectorAll('[data-testid^="hatch-chat-attachment-presentation-"] a[href], [data-testid^="hatch-chat-attachment-presentation-"] img');
                for (var k = 0; k < atts.length; k++) {
                  var a = atts[k];
                  var href = '';
                  if (a.tagName === 'A') href = a.href || '';
                  else {
                    var p = a.closest ? a.closest('a[href]') : null;
                    if (p) href = p.href || '';
                  }
                  if (!href || !/^https?:|^blob:/.test(href) || window.__pifuSeen[href]) continue;
                  if (out.some(function(o){ return o.src === href; })) continue;
                  if (/\.(png|jpe?g|webp|gif)(\?|$)/i.test(href) || /^blob:/.test(href)) out.push({src: href, w: 0, h: 0, complete: true});
                }
                return JSON.stringify(out);
              } catch(e){ return '[]'; }
            };
            window.__pifuFetchImage = function(src){
              try {
                if (!src) return 'err';
                function deliverBase64(dataUrl){
                  try {
                    var i = String(dataUrl || '').indexOf(',');
                    if (i >= 0 && window.PifuWeb) window.PifuWeb.onImage(String(dataUrl).substring(i + 1));
                  } catch(e){}
                }
                function viaCanvas(){
                  try {
                    var im = new Image();
                    im.crossOrigin = 'anonymous';
                    im.onload = function(){
                      try {
                        var c = document.createElement('canvas');
                        c.width = im.naturalWidth || im.width; c.height = im.naturalHeight || im.height;
                        var ctx = c.getContext('2d');
                        ctx.drawImage(im, 0, 0);
                        deliverBase64(c.toDataURL('image/png'));
                      } catch(e){ if (window.PifuWeb) window.PifuWeb.onError(String(e)); }
                    };
                    im.onerror = function(){ if (window.PifuWeb) window.PifuWeb.onError('canvas-load-failed'); };
                    im.src = src;
                  } catch(e){}
                }
                fetch(src, {credentials: 'include'}).then(function(r){
                  if (!r.ok) throw new Error('HTTP ' + r.status);
                  return r.blob();
                }).then(function(blob){
                  try {
                    var fr = new FileReader();
                    fr.onloadend = function(){ deliverBase64(fr.result || ''); };
                    fr.onerror = function(){ viaCanvas(); };
                    fr.readAsDataURL(blob);
                  } catch(e){ viaCanvas(); }
                }).catch(function(e){
                  viaCanvas();
                  try { if (window.PifuWeb) window.PifuWeb.onError(String(e)); } catch(e2){}
                });
                return 'fetching';
              } catch(e){ return 'err'; }
            };
            window.__pifuLatest = function(){
              try {
                var best = '', bestScore = -1;
                var imgs = document.querySelectorAll('img');
                for (var i = 0; i < imgs.length; i++) {
                  var img = imgs[i];
                  if (!isBigImage(img)) continue;
                  var s = srcOf(img);
                  if (!s) continue;
                  var w = img.naturalWidth || 0, h = img.naturalHeight || 0;
                  if (!img.complete) continue;
                  var rect = img.getBoundingClientRect();
                  if (rect.width < 40 || rect.height < 40) continue;
                  var attach = 0;
                  try {
                    if (img.closest && img.closest('[data-testid*="attachment" i], [class*="attachment" i], [class*="message" i], [role="log"]')) attach = 2000;
                  } catch(e){}
                  var score = attach + Math.min(w * h / 2000, 3000) + 100 + (rect.width >= 100 ? 200 : 0);
                  if (score > bestScore) { bestScore = score; best = s; }
                }
                return best;
              } catch(e){ return ''; }
            };
            window.__pifuPageInfo = function(){
              try {
                var t = (document.body && document.body.innerText) ? document.body.innerText.slice(0, 4000) : '';
                var emailInput = document.querySelector('input[type="email"]');
                var loggedOut = !!emailInput && inViewport(emailInput) ||
                  (/(登录|sign in|log in)/i.test(t) && !!emailInput);
                return JSON.stringify({
                  url: location.href,
                  title: document.title || '',
                  loggedOut: !!loggedOut,
                  composer: !!findComposer(),
                  vw: window.innerWidth || 0,
                  vh: window.innerHeight || 0
                });
              } catch(e){ return '{}'; }
            };
            window.__pifuHelpersReady = true;
            return 'ok';
          } catch(e){ return 'err:' + e; }
        })();
    """.trimIndent()
}
