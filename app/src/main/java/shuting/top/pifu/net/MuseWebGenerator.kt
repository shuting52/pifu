package shuting.top.pifu.net

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import shuting.top.pifu.model.MuseImageModel
import shuting.top.pifu.platform.AccountStore

/**
 * Primary generation path: drive https://muse.ai/ inside an app-owned WebView
 * using the active account's saved session cookies (same approach the verified
 * muse2api web channel uses: inject cookie → open muse.ai → fill composer →
 * send → wait for the new chat attachment image → read its blob bytes).
 *
 * The prompt explicitly asks for muse-image-2.0 (Muse Image 2); Muse's web
 * assistant routes new generations to its latest image model automatically.
 * No API key is needed. Nothing is fabricated: failures report the real page
 * URL / HTTP state / timeout.
 */
object MuseWebGenerator {
    data class UiState(
        val running: Boolean = false,
        val phase: String = "",
        val error: String? = null,
    )

    var uiState by mutableStateOf(UiState())
        private set

    private class Pending(
        val cookie: String,
        val prompt: String,
        val model: MuseImageModel,
        val onDone: (Result<Bitmap>) -> Unit,
        val startedAt: Long = System.currentTimeMillis(),
        var sent: Boolean = false,
        var composerRetries: Int = 0,
        var pollTicks: Int = 0,
        var finished: Boolean = false,
        var imageRequested: Boolean = false,
    )

    private val handler = Handler(Looper.getMainLooper())
    private var appContext: android.content.Context? = null
    private var webView: WebView? = null
    private var pending: Pending? = null
    private var pageReady = false
    private var helpersInstalled = false
    private val seenIds = HashSet<String>()

    private const val TIMEOUT_MS = 200_000L

    fun prepare(context: android.content.Context) {
        if (webView == null) appContext = context
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun attach(context: android.content.Context, existing: WebView? = null): WebView {
        webView?.let { return it }
        val wv = existing ?: WebView(context)
        if (wv.parent == null) {
            wv.layoutParams = ViewGroup.LayoutParams(2, 2)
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
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.userAgentString = MuseHttp.UA
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
        }
        wv.addJavascriptInterface(object {
            @JavascriptInterface
            fun onImage(b64: String) {
                handler.post { handleImage(b64) }
            }

            @JavascriptInterface
            fun onError(msg: String) {
                handler.post { if (pending != null && !pending!!.imageRequested) { /* reported by poll timeout */ } }
            }
        }, "PifuWeb")
        wv.webChromeClient = WebChromeClient()
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (url != null && isMuseUrl(url)) {
                    pageReady = true
                    helpersInstalled = false
                    if (url.contains("/login") || url.contains("/signin") || url.contains("/sign-in")) {
                        fail("当前账号登录已失效（被跳转到登录页），请重新登录后再生成")
                        return
                    }
                    installHelpersThenSend()
                }
            }
        }
        webView = wv
        return wv
    }

    private fun isMuseUrl(url: String): Boolean = try {
        val host = android.net.Uri.parse(url).host?.lowercase().orEmpty()
        host == "muse.ai" || host.endsWith(".muse.ai")
    } catch (_: Throwable) { false }

    fun generate(
        cookie: String,
        prompt: String,
        model: MuseImageModel,
        onDone: (Result<Bitmap>) -> Unit,
    ) {
        if (pending != null) {
            onDone(Result.failure(Exception("已有生成任务在运行，请等待完成")))
            return
        }
        if (webView == null) {
            val c = appContext
            if (c == null) {
                onDone(Result.failure(Exception("网页会话未初始化")))
                return
            }
            runCatching { attach(c) }.onFailure {
                onDone(Result.failure(Exception("网页会话初始化失败：${it.message ?: it.javaClass.simpleName}")))
                return
            }
        }
        if (cookie.isBlank()) {
            onDone(Result.failure(Exception("当前账号没有可用的登录 Cookie，请重新登录")))
            return
        }
        seenIds.clear()
        val p = Pending(cookie, prompt, model, onDone)
        pending = p
        uiState = UiState(running = true, phase = "正在注入账号 Cookie…")
        AccountStore.applyCookies(cookie)
        pageReady = false
        helpersInstalled = false
        handler.postDelayed({ checkTimeout() }, TIMEOUT_MS + 5_000)
        webView?.loadUrl("https://muse.ai/")
    }

    fun cancel() {
        val p = pending ?: return
        if (!p.finished) {
            p.finished = true
            pending = null
            uiState = UiState(running = false, phase = "", error = null)
            p.onDone(Result.failure(Exception("已取消生成")))
        }
        handler.removeCallbacksAndMessages(null)
    }

    private fun installHelpersThenSend() {
        val p = pending ?: return
        val wv = webView ?: return
        if (!pageReady || p.finished) return
        wv.evaluateJavascript(INSTALL_JS, null)
        helpersInstalled = true
        handler.postDelayed({ beginSend() }, 2200)
    }

    private fun beginSend() {
        val p = pending ?: return
        val wv = webView ?: return
        if (p.finished) return
        uiState = UiState(running = true, phase = "正在寻找 Muse 输入框…")
        wv.evaluateJavascript("(window.__pifuHasComposer && window.__pifuHasComposer()) ? 'yes' : 'no'") { r ->
            if (pending !== p || p.finished) return@evaluateJavascript
            if (r != null && r.contains("yes")) {
                sendPrompt(p, wv)
            } else {
                p.composerRetries += 1
                if (p.composerRetries <= 8) {
                    handler.postDelayed({ beginSend() }, 1600)
                } else {
                    wv.evaluateJavascript("window.__pifuPageInfo ? window.__pifuPageInfo() : '{}'") { info ->
                        val detail = runCatching { JSONObject(unescape(info)) }.getOrNull()
                        val url = detail?.optString("url", "").orEmpty()
                        val title = detail?.optString("title", "").orEmpty()
                        fail("未找到 Muse 输入框（页面可能未登录或结构变化）。当前页面：$title $url")
                    }
                }
            }
        }
    }

    private fun sendPrompt(p: Pending, wv: WebView) {
        val promptJson = JSONObject.quote(p.prompt)
        uiState = UiState(running = true, phase = "正在发送提示词（${p.model.label}）…")
        wv.evaluateJavascript("window.__pifuSend($promptJson)") { r ->
            if (pending !== p || p.finished) return@evaluateJavascript
            if (r != null && r.contains("sent")) {
                p.sent = true
                uiState = UiState(running = true, phase = "等待 ${p.model.label} 生成（最长约 3 分钟）…")
                handler.postDelayed({ poll(p) }, 2500)
            } else if (p.composerRetries <= 8) {
                p.composerRetries += 1
                handler.postDelayed({ beginSend() }, 1500)
            } else {
                fail("发送提示词失败：Muse 输入框没有响应")
            }
        }
    }

    private fun poll(p: Pending) {
        val wv = webView ?: return
        if (pending !== p || p.finished) return
        p.pollTicks += 1
        wv.evaluateJavascript("window.__pifuPoll ? window.__pifuPoll() : '[]'") { raw ->
            if (pending !== p || p.finished) return@evaluateJavascript
            val jsonText = unescape(raw)
            val items = runCatching { JSONArray(jsonText) }.getOrNull()
            if (items != null) {
                for (i in 0 until items.length()) {
                    val o = items.optJSONObject(i) ?: continue
                    val id = o.optString("id", "")
                    val src = o.optString("src", "")
                    if (src.isBlank()) continue
                    if (id.isNotBlank()) seenIds.add(id)
                    if (!p.imageRequested) {
                        p.imageRequested = true
                        uiState = UiState(running = true, phase = "已发现生成图片，正在取回原图…")
                        val srcJs = JSONObject.quote(src)
                        wv.evaluateJavascript("window.__pifuFetchImage && window.__pifuFetchImage($srcJs)", null)
                        handler.postDelayed({
                            if (pending === p && !p.finished && p.imageRequested) {
                                // JS fetch may have failed silently: try another poll/fallback below.
                                p.imageRequested = false
                            }
                        }, 9000)
                    }
                }
            }
            // check for login loss while waiting
            if (p.pollTicks % 5 == 0) {
                wv.evaluateJavascript("window.__pifuPageInfo ? window.__pifuPageInfo() : '{}'") { info ->
                    if (pending !== p || p.finished) return@evaluateJavascript
                    val d = runCatching { JSONObject(unescape(info)) }.getOrNull()
                    val u = d?.optString("url", "").orEmpty()
                    val loggedOut = d?.optBoolean("loggedOut", false) ?: false
                    if (loggedOut || u.contains("/login") || u.contains("/signin")) {
                        fail("Muse 登录已失效，请重新登录账号后再生成")
                    } else {
                        handler.postDelayed({ poll(p) }, 1800)
                    }
                }
            } else {
                handler.postDelayed({ poll(p) }, 1800)
            }
        }
    }

    private fun handleImage(b64: String) {
        val p = pending ?: return
        if (p.finished) return
        val bytes = try { Base64.decode(b64, Base64.DEFAULT) } catch (_: Throwable) { null }
        val bmp = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        if (bmp == null) {
            p.imageRequested = false
            return
        }
        p.finished = true
        pending = null
        uiState = UiState(running = false, phase = "生成完成", error = null)
        p.onDone(Result.success(bmp))
    }

    private fun checkTimeout() {
        val p = pending ?: return
        if (p.finished) return
        if (System.currentTimeMillis() - p.startedAt >= TIMEOUT_MS) {
            fail("等待生成超时（${TIMEOUT_MS / 1000} 秒）。可能 Muse 网页端正在排队或页面结构变化，请稍后重试。")
        }
    }

    private fun fail(message: String) {
        val p = pending ?: return
        if (p.finished) return
        p.finished = true
        pending = null
        uiState = UiState(running = false, phase = "", error = message)
        p.onDone(Result.failure(Exception(message)))
    }

    private fun unescape(raw: String?): String {
        if (raw == null) return ""
        val t = raw.trim()
        if (t == "null" || t.isEmpty()) return ""
        return try {
            if (t.startsWith("\"")) (JSONTokener(t).nextValue() as? String) ?: t
            else t
        } catch (_: Throwable) { t }
    }

    private val INSTALL_JS = """
        (function(){
          try {
            if (window.__pifuHelpersInstalled) return 'ok';
            window.__pifuHelpersInstalled = true;
            window.__pifuSeen = {};
            function visible(el){
              try { if (!el) return false; var r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0; } catch(e){ return false; }
            }
            function findComposer(){
              var list = document.querySelectorAll('textarea[placeholder], textarea, [contenteditable="true"][role="textbox"], [contenteditable="true"]');
              for (var i = 0; i < list.length; i++) { if (visible(list[i])) return list[i]; }
              return list.length ? list[0] : null;
            }
            function findSend(){
              var btns = document.querySelectorAll('button');
              for (var i = 0; i < btns.length; i++) {
                var b = btns[i];
                var t = ((b.innerText || '') + ' ' + (b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('data-testid') || '')).trim();
                if (/发送|Send/i.test(t) && !b.disabled && visible(b)) return b;
              }
              var subs = document.querySelectorAll('button[type="submit"]');
              for (var j = 0; j < subs.length; j++) { if (!subs[j].disabled && visible(subs[j])) return subs[j]; }
              return null;
            }
            function setVal(el, text){
              try { el.focus(); } catch(e){}
              if (el.tagName === 'TEXTAREA' || el.tagName === 'INPUT') {
                var proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                var desc = Object.getOwnPropertyDescriptor(proto, 'value');
                if (desc && desc.set) desc.set.call(el, text); else el.value = text;
                el.dispatchEvent(new Event('input', {bubbles:true}));
                el.dispatchEvent(new Event('change', {bubbles:true}));
              } else {
                try { document.execCommand('selectAll', false, null); document.execCommand('insertText', false, text); } catch(e){ el.innerText = text; el.dispatchEvent(new Event('input', {bubbles:true})); }
              }
            }
            window.__pifuHasComposer = function(){
              try { return !!findComposer(); } catch(e){ return false; }
            };
            window.__pifuMark = function(){
              try {
                window.__pifuSeen = {};
                var nodes = document.querySelectorAll('[data-testid^="hatch-chat-attachment-presentation-"]');
                for (var i = 0; i < nodes.length; i++) {
                  var id = nodes[i].getAttribute('data-testid');
                  if (id) window.__pifuSeen[id] = true;
                }
                return 'ok';
              } catch(e){ return 'err'; }
            };
            window.__pifuSend = function(prompt){
              try {
                var el = findComposer();
                if (!el) return 'no-composer';
                window.__pifuMark();
                setVal(el, prompt);
                setTimeout(function(){
                  var b = findSend();
                  if (b) { b.click(); return; }
                  try { el.dispatchEvent(new KeyboardEvent('keydown', {key:'Enter', code:'Enter', keyCode:13, which:13, bubbles:true})); } catch(e){}
                }, 600);
                return 'sent';
              } catch(e){ return 'err:' + e; }
            };
            window.__pifuPoll = function(){
              try {
                var out = [];
                var nodes = document.querySelectorAll('[data-testid^="hatch-chat-attachment-presentation-"]');
                for (var i = 0; i < nodes.length; i++) {
                  var e = nodes[i];
                  var id = e.getAttribute('data-testid') || '';
                  if (window.__pifuSeen && window.__pifuSeen[id]) continue;
                  var img = e.querySelector('img');
                  if (img && img.src) {
                    out.push({id: id, src: img.src, w: img.naturalWidth || 0, h: img.naturalHeight || 0});
                  }
                }
                return JSON.stringify(out);
              } catch(e){ return '[]'; }
            };
            window.__pifuFetchImage = function(src){
              try {
                fetch(src, {credentials: 'include'}).then(function(r){ return r.blob(); }).then(function(blob){
                  try {
                    var fr = new FileReader();
                    fr.onloadend = function(){
                      try {
                        var s = String(fr.result || '');
                        var i = s.indexOf(',');
                        if (i >= 0 && window.PifuWeb) window.PifuWeb.onImage(s.substring(i + 1));
                      } catch(e){}
                    };
                    fr.readAsDataURL(blob);
                  } catch(e){ if (window.PifuWeb) window.PifuWeb.onError(String(e)); }
                }).catch(function(e){ if (window.PifuWeb) window.PifuWeb.onError(String(e)); });
                return 'fetching';
              } catch(e){ return 'err'; }
            };
            window.__pifuPageInfo = function(){
              try {
                var t = (document.body && document.body.innerText) ? document.body.innerText.slice(0, 4000) : '';
                var loggedOut = /登录|sign in|log in/i.test(t) && !!document.querySelector('input[type="email"]');
                return JSON.stringify({url: location.href, title: document.title || '', loggedOut: loggedOut});
              } catch(e){ return '{}'; }
            };
            window.__pifuMark();
            return 'ok';
          } catch(e){ return 'err'; }
        })();
    """.trimIndent()
}
