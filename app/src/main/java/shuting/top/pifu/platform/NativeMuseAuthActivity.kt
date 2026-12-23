package shuting.top.pifu.platform

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject
import shuting.top.pifu.net.MuseHttp
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * App 内唯一的登录 WebView：加载 https://muse.ai/ 完成邮箱验证码登录。
 *  - 抓取登录邮箱（只读 email 输入框 / fetch 响应 / 页面文本；绝不读取密码或验证码）
 *  - 抓取 Next-Action 请求头
 *  - 登录成功后静默把 Cookie 快照存入账号池并自动返回
 *  - 重新登录指定账号时：清空 WebView 旧会话（干净会话）→ 尽量预填邮箱 →
 *    如果最终登录的是另一个邮箱，阻断保存并提示不一致
 *
 * v0.1.2 修复「已登录却不自动返回」：
 *  - 只要任一已确认登录信号成立就存 Cookie + 邮箱探测 + 静默 finish()：
 *    ① 页面出现可见聊天输入框 (textarea / contenteditable / placeholder 含 消息·Message·Ask)
 *       且 URL 在 muse.ai 且不是 /login、/auth、/signin 等登录页；
 *    ② 真实 200 OK 会话探测：/api/me、/api/auth/session、/api/profile 任一返回有效用户/邮箱 JSON；
 *    ③ 登录后落到 muse.ai 非登录页且 Cookie 里存在 auth/session 类名字（稳定停留 6 秒后才生效；
 *       绝不会在还停在登录页时自动关闭）。
 *  - 保留「我已登录，返回」小胶囊作为 DOM 变化时的兜底。
 *  - 悬浮按钮用 WindowInsets.statusBars ∪ displayCutout 留足顶部间距，不贴状态栏/挖孔。
 */
class NativeMuseAuthActivity : ComponentActivity() {
    companion object {
        const val EXTRA_EXPECTED_EMAIL = "expected_email"
    }

    private var webView: WebView? = null
    private val handler = Handler(Looper.getMainLooper())
    private val finished = AtomicBoolean(false)
    private val checking = AtomicBoolean(false)

    private var expectedEmail: String = ""
    @Volatile private var capturedEmail: String = ""
    private var nextAction: String = ""
    private var pageLoaded = false
    private var prefilled = false
    private var mismatchWarned = false
    private var mismatchActive = false

    // ---- JS probe state (logged-in detection)
    @Volatile private var jsProbeSeen = false
    @Volatile private var jsOnMuse = false
    @Volatile private var jsLoginUrl = false
    @Volatile private var jsEmailInput = false
    @Volatile private var jsLoginCta = false
    @Volatile private var jsComposer = false
    private var pageSettledAt = 0L
    private var lastLoggedInAt = 0L
    private var lastApiProbeAt = 0L

    private val composerFallback = Runnable {
        if (finished.get() || !jsComposer) return@Runnable
        if (expectedEmail.isNotBlank() || mismatchActive) return@Runnable
        val cookie = AccountStore.snapshotCookies()
        if (cookie.isBlank()) return@Runnable
        finishWithAccount(capturedEmail.takeIf { it.isNotBlank() }?.also { handleEmail(it) } ?: "", cookie)
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (finished.get()) return
            webView?.evaluateJavascript("window.__pifuMuseProbe && window.__pifuMuseProbe()", null)
            if (!prefilled && expectedEmail.isNotBlank()) tryPrefillEmail()
            checkNow()
            handler.postDelayed(this, 1200)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.parseColor("#0B0B0F")),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.parseColor("#0B0B0F")),
        )
        expectedEmail = intent.getStringExtra(EXTRA_EXPECTED_EMAIL)?.trim().orEmpty()
        // Clean session for every login / relogin so one account never leaks into another.
        AccountStore.clearWebViewCookies()
        setContent {
            AuthScreen()
        }
    }

    @Composable
    private fun AuthScreen() {
        BackHandler {
            val wv = webView
            if (wv != null && wv.canGoBack()) wv.goBack() else finish()
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0B0B0F)),
        ) {
            AndroidView(
                factory = { createWebView() },
                modifier = Modifier.fillMaxSize(),
            )
            // Floating controls: discreet 「我已登录，返回」 pill + 36dp × close button.
            // WindowInsets.statusBars ∪ displayCutout keeps them comfortably below the
            // vivo status bar / punch-hole (never clipping battery/time icons).
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout))
                    .padding(top = 14.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0x80000000))
                        .border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(50))
                        .clickable { onManualReturn() }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "我已登录，返回",
                        color = Color(0xF2FFFFFF),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color(0x80000000))
                        .border(1.dp, Color(0x40FFFFFF), CircleShape)
                        .clickable { finish() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "×",
                        color = Color(0xF2FFFFFF),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Light,
                    )
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val wv = WebView(this)
        wv.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        wv.setBackgroundColor(AndroidColor.parseColor("#0B0B0F"))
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
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
        }
        wv.addJavascriptInterface(object {
            @JavascriptInterface
            fun onEmail(email: String) {
                handler.post { handleEmail(email) }
            }

            @JavascriptInterface
            fun onNextAction(action: String) {
                handler.post { if (action.isNotBlank()) nextAction = action.trim().take(200) }
            }

            @JavascriptInterface
            fun onProbeState(json: String) {
                handler.post { handleProbeState(json) }
            }
        }, "PifuMuseAuth")

        wv.webChromeClient = WebChromeClient()
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                return false
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                pageLoaded = true
                if (view != null) view.evaluateJavascript(SPY_JS, null)
                if (url != null && isMuseUrl(url)) handler.postDelayed({ checkNow() }, 700)
            }
        }
        webView = wv
        wv.loadUrl("https://muse.ai/")
        return wv
    }

    private fun isMuseUrl(url: String): Boolean {
        return try {
            val host = android.net.Uri.parse(url).host?.lowercase().orEmpty()
            host == "muse.ai" || host.endsWith(".muse.ai")
        } catch (_: Throwable) { false }
    }

    private fun tryPrefillEmail() {
        if (expectedEmail.isBlank()) return
        val wv = webView ?: return
        if (!pageLoaded) return
        val esc = expectedEmail.replace("\\", "\\\\").replace("'", "\\'").replace("\"", "\\\"")
        val js = """
            (function(){
              try {
                var target = '$esc';
                var inputs = document.querySelectorAll('input[type="email"], input[name*="email" i], input[id*="email" i], input[autocomplete="email"], input[type="text"]');
                for (var i = 0; i < inputs.length; i++) {
                  var el = inputs[i];
                  if (el.offsetParent === null) continue;
                  var v = (el.value || '').trim();
                  if (v.toLowerCase() === target.toLowerCase()) return 'same';
                  var setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
                  if (setter) setter.call(el, target); else el.value = target;
                  el.dispatchEvent(new Event('input', {bubbles:true}));
                  el.dispatchEvent(new Event('change', {bubbles:true}));
                  return 'filled';
                }
                return 'no-input';
              } catch(e) { return 'err'; }
            })();
        """.trimIndent()
        wv.evaluateJavascript(js) { r ->
            if (r != null && (r.contains("filled") || r.contains("same"))) prefilled = true
        }
    }

    private fun handleEmail(raw: String) {
        val e = raw.trim()
        if (!MuseHttp.isValidUserEmail(e)) return
        if (expectedEmail.isNotBlank()) {
            if (e.equals(expectedEmail, ignoreCase = true)) {
                if (capturedEmail.isBlank()) capturedEmail = e
            } else {
                warnMismatch(e)
            }
            return
        }
        if (capturedEmail.isBlank()) capturedEmail = e
    }

    private fun warnMismatch(other: String) {
        if (expectedEmail.isNotBlank() && !other.equals(expectedEmail, ignoreCase = true)) {
            mismatchActive = true
        }
        if (mismatchWarned) return
        mismatchWarned = true
        Toast.makeText(
            this,
            "当前登录的是 $other，这个账号需要重新登录 $expectedEmail（邮箱不一致，不会保存）",
            Toast.LENGTH_LONG,
        ).show()
        handler.postDelayed({ mismatchWarned = false }, 6000)
    }

    private fun handleProbeState(json: String) {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return
        jsProbeSeen = true
        jsOnMuse = o.optBoolean("onMuse", false)
        jsLoginUrl = o.optBoolean("loginUrl", false)
        jsEmailInput = o.optBoolean("emailInput", false)
        jsLoginCta = o.optBoolean("loginCta", false)
        val composerNow = o.optBoolean("composer", false) && jsOnMuse && !jsLoginUrl && !jsEmailInput && !jsLoginCta
        val wasComposer = jsComposer
        jsComposer = composerNow
        val now = System.currentTimeMillis()
        if (composerNow) {
            if (lastLoggedInAt == 0L) lastLoggedInAt = now
            if (!wasComposer) {
                // Fast direct finish for a fresh login if the API email probe is slow.
                handler.removeCallbacks(composerFallback)
                handler.postDelayed(composerFallback, 2600L)
                checkNow()
            }
        } else {
            lastLoggedInAt = 0L
            handler.removeCallbacks(composerFallback)
        }
        if (jsOnMuse && !jsLoginUrl && !jsEmailInput && !jsLoginCta) {
            if (pageSettledAt == 0L) pageSettledAt = now
        } else {
            pageSettledAt = 0L
        }
    }

    private fun onManualReturn() {
        val cookie = AccountStore.snapshotCookies()
        if (cookie.isBlank()) {
            Toast.makeText(this, "还没有检测到登录 Cookie，请先在页面里完成 Muse 登录", Toast.LENGTH_SHORT).show()
            return
        }
        checkNow(manual = true)
    }

    private fun hasAuthCookie(cookie: String): Boolean {
        val authHints = listOf("session", "token", "auth", "jwt", "sb-", "supabase", "refresh", "access", "uid", "user_id", "userid", "login")
        val ignores = listOf("_ga", "_gid", "_gat", "__cf_bm", "cf_clearance", "next_locale", "_gcl_")
        return cookie.split(";").any { piece ->
            val eq = piece.indexOf('=')
            if (eq <= 0) return@any false
            val name = piece.substring(0, eq).trim()
            val value = piece.substring(eq + 1).trim()
            if (name.isEmpty() || value.isEmpty() || value == "deleted" || value == "null" || value == "undefined") return@any false
            val low = name.lowercase()
            authHints.any { low.contains(it) } && ignores.none { low.contains(it) }
        }
    }

    private fun checkNow(manual: Boolean = false) {
        if (finished.get() || checking.get()) return
        val cookie = AccountStore.snapshotCookies()
        if (cookie.isBlank()) {
            if (manual) Toast.makeText(this, "还没有检测到登录 Cookie，请先在页面里完成 Muse 登录", Toast.LENGTH_SHORT).show()
            return
        }
        val now = System.currentTimeMillis()
        val composerSignal = jsComposer
        val cookieAuth = hasAuthCookie(cookie)
        val settledMs = if (pageSettledAt > 0L) now - pageSettledAt else 0L
        // Only after the page has settled on a real muse.ai non-login page (≥6s) — never on the login screen.
        val cookieFallback = cookieAuth && pageSettledAt > 0L && settledMs >= 6000L
        val manualSignal = manual && cookieAuth
        val fastSignal = composerSignal || cookieFallback || manualSignal
        if (!fastSignal && now - lastApiProbeAt < 4500L) return
        lastApiProbeAt = now
        checking.set(true)
        thread(name = "pifu-muse-auth-check") {
            val probe = MuseHttp.probeSession(cookie)
            handler.post {
                checking.set(false)
                if (finished.get()) return@post
                val probeEmail = MuseHttp.extractEmailDeep(probe.body)?.takeIf { MuseHttp.isValidUserEmail(it) }
                if (probeEmail != null) handleEmail(probeEmail)
                val verified = probe.ok && (MuseHttp.hasVerifiedUser(probe.body) || probeEmail != null)
                val confirmed = verified || composerSignal || cookieFallback || manualSignal
                if (!confirmed) {
                    if (manual) Toast.makeText(this, "还没有检测到已登录的 Muse 会话，请先在页面里完成登录", Toast.LENGTH_SHORT).show()
                    return@post
                }
                val knownEmail = probeEmail ?: capturedEmail.takeIf { it.isNotBlank() }
                if (expectedEmail.isNotBlank() && knownEmail != null && !knownEmail.equals(expectedEmail, ignoreCase = true)) {
                    warnMismatch(knownEmail)
                    return@post
                }
                // Strict email-locked relogin: wait for real email evidence unless the user tapped 「我已登录，返回」。
                if (expectedEmail.isNotBlank() && knownEmail == null && !manual) return@post
                if (mismatchActive) return@post
                val resolved = knownEmail ?: expectedEmail.takeIf { it.isNotBlank() } ?: ""
                finishWithAccount(resolved, cookie)
            }
        }
    }

    private fun finishWithAccount(email: String, cookie: String) {
        if (!finished.compareAndSet(false, true)) return
        val finalCookie = AccountStore.snapshotCookies().ifBlank { cookie }
        if (finalCookie.isBlank()) {
            finished.set(false)
            return
        }
        val result = AccountStore.upsertAccount(applicationContext, email, finalCookie, nextAction)
        val label = email.ifBlank { "待读取邮箱" }
        Toast.makeText(
            this,
            if (result.updatedExisting) "已更新账号：$label" else "登录成功：$label",
            Toast.LENGTH_SHORT,
        ).show()
        handler.postDelayed({ if (!isFinishing) finish() }, 350)
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(ticker)
        handler.postDelayed(ticker, 1000)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
        handler.removeCallbacks(composerFallback)
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        handler.removeCallbacks(composerFallback)
        runCatching { webView?.destroy() }
        webView = null
        super.onDestroy()
    }

    private val SPY_JS = """
        (function(){
          try {
            if (window.__pifuMuseSpyInstalled) { if (window.__pifuMuseProbe) window.__pifuMuseProbe(); return; }
            window.__pifuMuseSpyInstalled = true;
            var emailRe = /[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g;
            var bad = /(noreply|no-reply|example\.|sentry|wixpress|@muse\.ai|@email\.|\.png|\.jpg|\.webp|\.svg)/i;
            function report(email){
              try { if (email && !bad.test(email) && window.PifuMuseAuth) window.PifuMuseAuth.onEmail(String(email)); } catch(e){}
            }
            function scan(text){
              try {
                if (!text || text.length > 400000) return;
                var m = text.match(emailRe);
                if (!m) return;
                for (var i = 0; i < m.length && i < 8; i++) { if (!bad.test(m[i])) { report(m[i]); break; } }
              } catch(e){}
            }
            function visible(el){
              try {
                if (!el || el.disabled) return false;
                var r = el.getBoundingClientRect();
                if (r.width <= 0 || r.height <= 0) return false;
                var st = window.getComputedStyle ? window.getComputedStyle(el) : null;
                if (st && (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0')) return false;
                return true;
              } catch(e){ return false; }
            }
            try {
              var orig = window.fetch;
              if (orig) {
                window.fetch = function(input, init){
                  try {
                    var a = '';
                    if (init && init.headers) {
                      var h = init.headers;
                      if (typeof h.get === 'function') a = h.get('Next-Action') || h.get('next-action') || '';
                      else a = h['Next-Action'] || h['next-action'] || '';
                    }
                    if (!a && input && input.headers && typeof input.headers.get === 'function') a = input.headers.get('Next-Action') || input.headers.get('next-action') || '';
                    if (a) { window.__pifuNextAction = String(a); if (window.PifuMuseAuth) window.PifuMuseAuth.onNextAction(String(a)); }
                  } catch(e){}
                  var p = orig.apply(this, arguments);
                  try {
                    p.then(function(res){
                      try {
                        var u = (typeof input === 'string') ? input : ((input && input.url) || '');
                        var ct = (res.headers && res.headers.get && res.headers.get('content-type')) || '';
                        if (/muse\.ai|^\/api|\/actions/.test(u) || /json/i.test(ct)) {
                          res.clone().text().then(scan).catch(function(){});
                        }
                      } catch(e){}
                    }).catch(function(){});
                  } catch(e){}
                  return p;
                };
              }
            } catch(e){}
            window.__pifuMuseProbe = function(){
              try {
                var inputs = document.querySelectorAll('input[type="email"], input[name*="email" i], input[id*="email" i], input[autocomplete="email"]');
                for (var i = 0; i < inputs.length; i++) { var v = (inputs[i].value || '').trim(); if (v) report(v); }
                scan((document.body && document.body.innerText) ? document.body.innerText.slice(0, 20000) : '');
                if (window.__pifuNextAction && window.PifuMuseAuth) window.PifuMuseAuth.onNextAction(window.__pifuNextAction);
                fetch('/api/me', {credentials:'include', headers:{'accept':'application/json'}}).then(function(r){ return r.text(); }).then(scan).catch(function(){});
                fetch('/api/profile', {credentials:'include', headers:{'accept':'application/json'}}).then(function(r){ return r.text(); }).then(scan).catch(function(){});
                // ---- v0.1.2 logged-in state probe
                var state = {url: location.href, host: location.hostname || '', path: location.pathname || '', onMuse: false, loginUrl: false, emailInput: false, loginCta: false, composer: false};
                try {
                  var host = (location.hostname || '').toLowerCase();
                  state.onMuse = /(^|\.)muse\.ai$/.test(host) && !/^auth\./.test(host);
                  var pth = (location.pathname || '') + (location.search || '');
                  state.loginUrl = /\/(login|signin|sign-in|signup|sign-up|auth|register|verify|otp)(\/|$|\?)/i.test(pth) || /^auth\./i.test(host);
                  var emailInputs = document.querySelectorAll('input[type="email"], input[name*="email" i], input[id*="email" i], input[autocomplete="email"]');
                  for (var ei = 0; ei < emailInputs.length; ei++) { if (visible(emailInputs[ei])) { state.emailInput = true; break; } }
                  var btns = document.querySelectorAll('button, a, [role="button"]');
                  for (var bi = 0; bi < btns.length && bi < 120; bi++) {
                    var bt = (btns[bi].innerText || btns[bi].getAttribute('aria-label') || '').trim();
                    if (bt.length > 0 && bt.length < 30 && /^(log ?in|sign ?in|sign ?up|get started|登录|登入|注册|登錄)$/i.test(bt) && visible(btns[bi])) { state.loginCta = true; break; }
                  }
                  var comp = document.querySelectorAll('textarea, [contenteditable="true"], input[type="text"], input[type="search"], input:not([type])');
                  for (var ci = 0; ci < comp.length; ci++) {
                    var el = comp[ci];
                    if (!visible(el)) continue;
                    var tag = (el.tagName || '').toUpperCase();
                    var isCE = el.getAttribute && el.getAttribute('contenteditable') === 'true';
                    var ph = (el.getAttribute('placeholder') || el.getAttribute('aria-label') || el.getAttribute('data-placeholder') || '') + ' ' + (el.getAttribute('data-testid') || '');
                    if (tag === 'TEXTAREA' || isCE || tag === 'INPUT') {
                      if (/消息|message|ask|发送|输入|说点什么|anything/i.test(ph)) { state.composer = true; break; }
                      if ((tag === 'TEXTAREA' || isCE) && !state.loginUrl && !state.emailInput && !state.loginCta) { state.composer = true; break; }
                    }
                  }
                } catch(e){}
                try { if (window.PifuMuseAuth && window.PifuMuseAuth.onProbeState) window.PifuMuseAuth.onProbeState(JSON.stringify(state)); } catch(e){}
              } catch(e){}
            };
            window.__pifuMuseProbe();
          } catch(e){}
        })();
    """.trimIndent()
}
