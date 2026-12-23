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
 * v0.1.3 修复「验证码还没输入就判定登录成功的假验证」：
 *  - 彻底移除「有 Cookie + 不在登录页 ≥6s 就自动完成」的盲猜捷径（OTP 验证码页面会设置
 *    临时 session/csrf Cookie 且隐藏邮箱输入框，v0.1.2 因此误判已登录）。
 *  - JS 探针明确检测任何「待完成的登录 / 验证码 UI」：
 *    · autocomplete=one-time-code、inputmode=numeric、type=password、type=email，
 *      以及 name/id/placeholder 含 code / otp / verify / pin / 验证码 / 邮箱 / email 的输入框；
 *    · 可见按钮/文字含 Verify / Resend / Send code / Sign in / Log in / Continue with /
 *      验证 / 重新发送 / 获取验证码 / 登录 / 注册 / 6-digit / 6 位；
 *    只要存在任意一项 → authPending=true，永不自动完成。
 *  - 自动返回必须同时满足「严格正向登录证明」：
 *    ① MuseHttp.probeSession() 返回 HTTP 200 且是真实已登录用户记录（有效 email，或
 *       id/userId + authenticated 标记；匿名 {} / null / guest 会话不算）；
 *    ② JS 探针确认页面上没有任何登录 / 验证码输入 UI。
 *  - 手动「我已登录，返回」同样只认真实 probeSession()；未真正登录时诚实提示
 *    「尚未检测到登录态，请先完成验证码登录」，绝不保存假会话。
 *  - 自动返回时保存经校验的真实邮箱与 Cookie。
 *  - 悬浮按钮用 WindowInsets.statusBars ∪ displayCutout 留足顶部间距，不贴状态栏/挖孔。
 */
class NativeMuseAuthActivity : ComponentActivity() {
    companion object {
        const val EXTRA_EXPECTED_EMAIL = "expected_email"
        private const val API_PROBE_THROTTLE_MS = 3500L
        private const val TICKER_MS = 1200L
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

    // ---- JS probe state (strict logged-in detection)
    @Volatile private var jsProbeSeen = false
    @Volatile private var jsOnMuse = false
    @Volatile private var jsLoginUrl = false
    @Volatile private var jsEmailInput = false
    @Volatile private var jsOtpInput = false
    @Volatile private var jsLoginCta = false
    /** true whenever ANY pending auth / OTP / login UI is visible on the page. */
    @Volatile private var jsAuthPending = true
    @Volatile private var jsComposer = false
    private var lastApiProbeAt = 0L

    private val ticker = object : Runnable {
        override fun run() {
            if (finished.get()) return
            webView?.evaluateJavascript("window.__pifuMuseProbe && window.__pifuMuseProbe()", null)
            if (!prefilled && expectedEmail.isNotBlank()) tryPrefillEmail()
            checkNow()
            handler.postDelayed(this, TICKER_MS)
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
        jsOtpInput = o.optBoolean("otpInput", false)
        jsLoginCta = o.optBoolean("loginCta", false)
        val pending = o.optBoolean("authPending", false) || jsLoginUrl || jsEmailInput || jsOtpInput || jsLoginCta
        jsAuthPending = pending
        val wasComposer = jsComposer
        jsComposer = o.optBoolean("composer", false) && jsOnMuse && !pending
        // Composer just appeared after the auth UI cleared: immediately run a strict API probe.
        if (jsComposer && !wasComposer) checkNow()
    }

    private fun toastNotLoggedIn() {
        Toast.makeText(this, "尚未检测到登录态，请先完成验证码登录", Toast.LENGTH_SHORT).show()
    }

    private fun onManualReturn() {
        val cookie = AccountStore.snapshotCookies()
        if (cookie.isBlank()) {
            toastNotLoggedIn()
            return
        }
        checkNow(manual = true)
    }

    private fun checkNow(manual: Boolean = false) {
        if (finished.get() || checking.get()) return
        val cookie = AccountStore.snapshotCookies()
        if (cookie.isBlank()) {
            if (manual) toastNotLoggedIn()
            return
        }
        val now = System.currentTimeMillis()
        if (!manual && now - lastApiProbeAt < API_PROBE_THROTTLE_MS) return
        lastApiProbeAt = now
        checking.set(true)
        thread(name = "pifu-muse-auth-check") {
            val probe = MuseHttp.probeSession(cookie)
            handler.post {
                checking.set(false)
                if (finished.get()) return@post
                val probeEmail = probe.email.takeIf { MuseHttp.isValidUserEmail(it) }
                    ?: MuseHttp.extractEmailDeep(probe.body)?.takeIf { MuseHttp.isValidUserEmail(it) }
                val verified = probe.ok && probeEmail != null && MuseHttp.verifySessionBody(probe.body, probeEmail)
                // Strict positive proof: a REAL authenticated user record AND no visible login/OTP UI.
                val pageClear = jsProbeSeen && jsOnMuse && !jsAuthPending && !jsLoginUrl && !jsEmailInput && !jsOtpInput
                val confirmed = verified && (manual || pageClear)
                if (!confirmed) {
                    if (manual) toastNotLoggedIn()
                    return@post
                }
                val knownEmail = probeEmail ?: return@post
                handleEmail(knownEmail)
                if (expectedEmail.isNotBlank() && !knownEmail.equals(expectedEmail, ignoreCase = true)) {
                    warnMismatch(knownEmail)
                    return@post
                }
                if (mismatchActive) return@post
                finishWithAccount(knownEmail, cookie)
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
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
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
            // visible AND inside the current viewport (an off-screen footer/newsletter input or link
            // must not be mistaken for a pending login / OTP UI)
            function onScreen(el){
              try {
                if (!visible(el)) return false;
                var r = el.getBoundingClientRect();
                var vw = window.innerWidth || document.documentElement.clientWidth || 0;
                var vh = window.innerHeight || document.documentElement.clientHeight || 0;
                if (vw > 0 && (r.right <= 0 || r.left >= vw)) return false;
                if (vh > 0 && (r.bottom <= 0 || r.top >= vh)) return false;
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
                var emailInputs = document.querySelectorAll('input[type="email"], input[name*="email" i], input[id*="email" i], input[autocomplete="email"]');
                for (var i = 0; i < emailInputs.length; i++) { var v = (emailInputs[i].value || '').trim(); if (v) report(v); }
                scan((document.body && document.body.innerText) ? document.body.innerText.slice(0, 20000) : '');
                if (window.__pifuNextAction && window.PifuMuseAuth) window.PifuMuseAuth.onNextAction(window.__pifuNextAction);
                fetch('/api/me', {credentials:'include', headers:{'accept':'application/json'}}).then(function(r){ return r.text(); }).then(scan).catch(function(){});
                fetch('/api/profile', {credentials:'include', headers:{'accept':'application/json'}}).then(function(r){ return r.text(); }).then(scan).catch(function(){});
                // ---- v0.1.3 strict logged-in state probe
                var state = {url: location.href, host: '', path: '', onMuse: false, loginUrl: false, emailInput: false, otpInput: false, passwordInput: false, loginCta: false, authPending: true, composer: false, isLoggedIn: false};
                try {
                  var host = (location.hostname || '').toLowerCase();
                  state.host = host;
                  var pth = (location.pathname || '') + (location.search || '');
                  state.path = pth;
                  state.onMuse = /(^|\.)muse\.ai$/.test(host) && !/^auth\./.test(host);
                  state.loginUrl = /\/(login|signin|sign-in|signup|sign-up|auth|register|verify|otp)(\/|$|\?)/i.test(pth) || /^auth\./i.test(host);
                  // ---- ANY pending auth / OTP / verification-code UI → NEVER logged in
                  var authPending = !!state.loginUrl;
                  var kwInput = /code|otp|verify|pin|验证码|邮箱|email/i;
                  var allInputs = document.querySelectorAll('input, textarea');
                  for (var ii = 0; ii < allInputs.length; ii++) {
                    var iel = allInputs[ii];
                    if (!onScreen(iel)) continue;
                    var ac = (iel.getAttribute('autocomplete') || '').toLowerCase();
                    var im = (iel.getAttribute('inputmode') || '').toLowerCase();
                    var ty = (iel.getAttribute('type') || 'text').toLowerCase();
                    if (ty === 'hidden' || ty === 'submit' || ty === 'button' || ty === 'checkbox' || ty === 'radio' || ty === 'file') continue;
                    var meta = ((iel.getAttribute('name') || '') + ' ' + (iel.getAttribute('id') || '') + ' ' + (iel.getAttribute('placeholder') || '') + ' ' + (iel.getAttribute('aria-label') || ''));
                    if (ac === 'one-time-code') { state.otpInput = true; authPending = true; }
                    if (ty === 'email' || /邮箱|email/i.test(meta)) { state.emailInput = true; authPending = true; }
                    if (ty === 'password') { state.passwordInput = true; authPending = true; }
                    if (im === 'numeric') { state.otpInput = true; authPending = true; }
                    if (kwInput.test(meta)) { state.otpInput = true; authPending = true; }
                  }
                  var kwBtn = /(verify|resend|send code|sign ?in|log ?in|continue with|验证|重新发送|获取验证码|登录|登入|注册|6[\s-]?digit|6\s*位)/i;
                  var btns = document.querySelectorAll('button, a, [role="button"], [type="submit"], label');
                  for (var bi = 0; bi < btns.length && bi < 180; bi++) {
                    var bel = btns[bi];
                    if (!onScreen(bel)) continue;
                    var bt = ((bel.innerText || bel.textContent || '') + ' ' + (bel.getAttribute('aria-label') || '')).trim();
                    if (bt.length > 0 && bt.length < 60 && kwBtn.test(bt)) { state.loginCta = true; authPending = true; break; }
                  }
                  var bodyText = (document.body && document.body.innerText) ? document.body.innerText.slice(0, 14000) : '';
                  if (/6[\s-]?digit|6\s*位|enter (the |your )?(6[\s-]?digit )?(verification |login |security )?code|we (just )?sent|check your (email|inbox)|verify your (email|account)|sign in to continue|log in to continue|验证码|重新发送|获取验证码/i.test(bodyText)) {
                    state.otpInput = true; authPending = true;
                  }
                  var comp = document.querySelectorAll('textarea, [contenteditable="true"], input[type="text"], input[type="search"], input:not([type])');
                  if (!authPending) {
                    for (var ci = 0; ci < comp.length; ci++) {
                      var el = comp[ci];
                      if (!onScreen(el)) continue;
                      var tag = (el.tagName || '').toUpperCase();
                      var isCE = el.getAttribute && el.getAttribute('contenteditable') === 'true';
                      var ph = (el.getAttribute('placeholder') || el.getAttribute('aria-label') || el.getAttribute('data-placeholder') || '') + ' ' + (el.getAttribute('data-testid') || '');
                      if (tag === 'TEXTAREA' || isCE || tag === 'INPUT') {
                        if (/消息|message|ask|发送|输入|说点什么|anything/i.test(ph)) { state.composer = true; break; }
                        if ((tag === 'TEXTAREA' || isCE)) { state.composer = true; break; }
                      }
                    }
                  }
                  state.authPending = authPending;
                  state.isLoggedIn = !!state.onMuse && !authPending;
                } catch(e){ state.authPending = true; state.isLoggedIn = false; }
                try { if (window.PifuMuseAuth && window.PifuMuseAuth.onProbeState) window.PifuMuseAuth.onProbeState(JSON.stringify(state)); } catch(e){}
              } catch(e){}
            };
            window.__pifuMuseProbe();
          } catch(e){}
        })();
    """.trimIndent()
}
