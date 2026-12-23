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
 *      验证 / 重新发送 / 获取验证码 / 登录 / 注册 / 6-digit / 6 位 / 查收邮箱；
 *    只要存在任意一项 → authPending=true，永不自动完成。
 *
 * v0.1.4 修真登录被误拦（兼容 Muse 对话主页）：
 *  - 根因：真实 muse.ai 是 Next.js App Router 应用，/api/me 等 REST 端点返回 404/307/HTML，
 *    v0.1.3 只认 probeSession() 的 HTTP 200 JSON 用户记录，导致已登录的对话主页被误拦。
 *  - 保留严格的 authPending 闸门（登录 / 验证码 UI 存在时永不自动完成、永不手动保存）。
 *  - 新增真实对话工作区识别 hasChatUi：底部输入框（textarea / contenteditable，或
 *    placeholder/aria-label 含 消息 / Message / Ask / 输入）、消息线程 DOM
 *    （[data-testid*=message]、[role=log]、main 内 ≥2 条对话），或 语音/麦克风按钮 + 「+」按钮。
 *  - 自动返回条件：authPending == false 且 onMuse 且（probeSessionConfirmed 或
 *    hasChatUi 且 muse.ai 有 Cookie）；hasChatUi 需 1.2s 稳定去抖后才会自动完成。
 *  - 邮箱解析顺序：本次登录表单输入的邮箱（typedEmail）→ fetch spy / self.__next_f /
 *    __NEXT_DATA__ / DOM 文本发现的邮箱 → 可选的 probeSession() 结果；都没有时保存为
 *    「待读取邮箱」，绝不丢已输入的邮箱。
 *  - 手动「我已登录，返回」：authPending 时提示「请先完成邮箱/验证码登录」；否则
 *    hasChatUi / probeSessionConfirmed / 有效 Cookie 任一成立即保存并返回。
 *  - 重新登录邮箱锁定保持：确认登录了不同邮箱时阻断保存并提示不一致；邮箱无法从 JS
 *    状态提取但登录表单已预填 expectedEmail 时，在确认 hasChatUi 后按 expectedEmail 保存。
 *  - 悬浮按钮用 WindowInsets.statusBars ∪ displayCutout 留足顶部间距，不贴状态栏/挖孔。
 */
class NativeMuseAuthActivity : ComponentActivity() {
    companion object {
        const val EXTRA_EXPECTED_EMAIL = "expected_email"
        private const val API_PROBE_THROTTLE_MS = 5000L
        private const val TICKER_MS = 1200L
        /** hasChatUi must stay true this long before auto-return (guards mid-redirect flashes). */
        private const val CHAT_UI_STABLE_MS = 1200L
    }

    private var webView: WebView? = null
    private val handler = Handler(Looper.getMainLooper())
    private val finished = AtomicBoolean(false)
    private val checking = AtomicBoolean(false)

    private var expectedEmail: String = ""
    /** v0.1.4: email typed into the login form's email input during this session (highest priority). */
    @Volatile private var typedEmail: String = ""
    /** v0.1.4: email discovered via fetch spy / self.__next_f / __NEXT_DATA__ / DOM text. */
    @Volatile private var discoveredEmail: String = ""
    /** v0.1.4: email from a successful strict MuseHttp.probeSession() (optional, non-blocking). */
    @Volatile private var probeEmail: String = ""
    @Volatile private var probeSessionConfirmed = false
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
    /** v0.1.4: real logged-in Muse chat workspace DOM recognised (authPending == false). */
    @Volatile private var jsHasChatUi = false
    private var lastApiProbeAt = 0L
    /** Timestamp when hasChatUi continuously became true; 0 = not currently stable. */
    private var chatUiSince = 0L

    private val ticker = object : Runnable {
        override fun run() {
            if (finished.get()) return
            webView?.evaluateJavascript("window.__pifuMuseProbe && window.__pifuMuseProbe()", null)
            if (!prefilled && expectedEmail.isNotBlank()) tryPrefillEmail()
            evaluateNow()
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
                handler.post { handleDiscoveredEmail(email) }
            }

            /** v0.1.4: value currently typed into the login form's email input. */
            @JavascriptInterface
            fun onTypedEmail(email: String) {
                handler.post { handleTypedEmail(email) }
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

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                // v0.1.4: a new document invalidates the previous probe until SPY_JS reports again.
                jsProbeSeen = false
                jsAuthPending = true
                jsHasChatUi = false
                jsComposer = false
                chatUiSince = 0L
                pageLoaded = false
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                pageLoaded = true
                if (view != null) view.evaluateJavascript(SPY_JS, null)
                if (url != null && isMuseUrl(url)) handler.postDelayed({ evaluateNow() }, 700)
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

    private fun handleTypedEmail(raw: String) {
        val e = raw.trim()
        if (!MuseHttp.isValidUserEmail(e)) return
        typedEmail = e
        if (expectedEmail.isNotBlank()) {
            if (e.equals(expectedEmail, ignoreCase = true)) {
                mismatchActive = false
            } else {
                warnMismatch(e, conclusive = true)
            }
        }
    }

    private fun handleDiscoveredEmail(raw: String) {
        val e = raw.trim()
        if (!MuseHttp.isValidUserEmail(e)) return
        if (expectedEmail.isNotBlank() && !e.equals(expectedEmail, ignoreCase = true)) {
            warnMismatch(e, conclusive = false)
            return
        }
        if (discoveredEmail.isBlank()) discoveredEmail = e
    }

    private fun warnMismatch(other: String, conclusive: Boolean = true) {
        if (expectedEmail.isNotBlank() && !other.equals(expectedEmail, ignoreCase = true)) {
            if (conclusive) mismatchActive = true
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
        val chatUi = o.optBoolean("hasChatUi", false) && jsOnMuse && !pending
        jsHasChatUi = chatUi
        val now = System.currentTimeMillis()
        if (!chatUi) {
            chatUiSince = 0L
        } else if (chatUiSince == 0L) {
            // Start the 1.2s stability debounce; re-evaluate once it elapses.
            chatUiSince = now
            handler.postDelayed({ evaluateNow() }, CHAT_UI_STABLE_MS + 80)
        }
        if (!pending && jsOnMuse) {
            if (jsComposer && !wasComposer) launchApiProbe()
            evaluateNow()
        }
    }

    private fun toastNotLoggedIn() {
        Toast.makeText(this, "尚未检测到登录态，请先完成验证码登录", Toast.LENGTH_SHORT).show()
    }

    private fun isAuthPendingNow(): Boolean =
        !jsProbeSeen || jsAuthPending || jsLoginUrl || jsEmailInput || jsOtpInput || jsLoginCta

    private fun onManualReturn() {
        if (finished.get()) return
        if (isAuthPendingNow() || !jsOnMuse) {
            Toast.makeText(this, "请先完成邮箱/验证码登录", Toast.LENGTH_SHORT).show()
            return
        }
        val cookie = AccountStore.snapshotCookies()
        val allowed = jsHasChatUi || probeSessionConfirmed || cookie.isNotBlank()
        if (!allowed || cookie.isBlank()) {
            toastNotLoggedIn()
            return
        }
        completeFinish()
    }

    /** Main-thread periodic evaluation: launch throttled API probe, then apply auto-return rule. */
    private fun evaluateNow() {
        if (finished.get()) return
        if (isAuthPendingNow() || !jsOnMuse) return
        launchApiProbe()
        maybeAutoFinish()
    }

    private fun launchApiProbe() {
        val cookie = AccountStore.snapshotCookies()
        if (cookie.isBlank()) return
        val now = System.currentTimeMillis()
        if (now - lastApiProbeAt < API_PROBE_THROTTLE_MS) return
        if (!checking.compareAndSet(false, true)) return
        lastApiProbeAt = now
        thread(name = "pifu-muse-auth-check") {
            val probe = MuseHttp.probeSession(cookie)
            val em = probe.email.takeIf { MuseHttp.isValidUserEmail(it) }
                ?: MuseHttp.extractEmailDeep(probe.body)?.takeIf { MuseHttp.isValidUserEmail(it) }
            val verified = probe.ok && em != null && MuseHttp.verifySessionBody(probe.body, em)
            handler.post {
                checking.set(false)
                if (finished.get()) return@post
                if (verified && em != null) {
                    probeSessionConfirmed = true
                    probeEmail = em
                    if (expectedEmail.isNotBlank()) {
                        if (em.equals(expectedEmail, ignoreCase = true)) {
                            mismatchActive = false
                            handleDiscoveredEmail(em)
                        } else {
                            mismatchActive = true
                            warnMismatch(em, conclusive = true)
                        }
                    } else {
                        handleDiscoveredEmail(em)
                    }
                    if (!isAuthPendingNow() && jsOnMuse) maybeAutoFinish()
                } else {
                    probeSessionConfirmed = false
                }
            }
        }
    }

    /** Email resolution order (v0.1.4): typed login email → discovered JS state → probeSession. */
    private fun resolveBestEmail(): String {
        typedEmail.takeIf { MuseHttp.isValidUserEmail(it) }?.let { return it }
        discoveredEmail.takeIf { MuseHttp.isValidUserEmail(it) }?.let { return it }
        probeEmail.takeIf { MuseHttp.isValidUserEmail(it) }?.let { return it }
        return ""
    }

    private fun maybeAutoFinish() {
        if (finished.get()) return
        if (isAuthPendingNow() || !jsOnMuse) return
        val apiConfirmed = probeSessionConfirmed
        val chatReady = jsHasChatUi && AccountStore.hasMuseCookies() &&
            chatUiSince > 0L && System.currentTimeMillis() - chatUiSince >= CHAT_UI_STABLE_MS
        if (!apiConfirmed && !chatReady) return
        completeFinish()
    }

    private fun completeFinish() {
        if (finished.get()) return
        if (isAuthPendingNow() || !jsOnMuse) return
        val cookie = AccountStore.snapshotCookies()
        if (cookie.isBlank()) return
        val bestEmail = resolveBestEmail()
        if (expectedEmail.isNotBlank()) {
            if (bestEmail.isNotBlank() && !bestEmail.equals(expectedEmail, ignoreCase = true)) {
                mismatchActive = true
                warnMismatch(bestEmail, conclusive = true)
                return
            }
            if (mismatchActive) return
        }
        val emailToSave = when {
            bestEmail.isNotBlank() -> bestEmail
            expectedEmail.isNotBlank() && jsHasChatUi -> expectedEmail
            else -> ""
        }
        finishWithAccount(emailToSave, cookie)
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
                var emailReInput = /^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/;
                var emailInputs = document.querySelectorAll('input[type="email"], input[name*="email" i], input[id*="email" i], input[autocomplete="email"], input[placeholder*="邮箱"], input[placeholder*="email" i], input[aria-label*="email" i]');
                for (var i = 0; i < emailInputs.length; i++) {
                  if (!visible(emailInputs[i])) continue;
                  var v = (emailInputs[i].value || '').trim();
                  if (v && emailReInput.test(v)) {
                    try { if (window.PifuMuseAuth && window.PifuMuseAuth.onTypedEmail) window.PifuMuseAuth.onTypedEmail(v); } catch(e){}
                  }
                }
                scan((document.body && document.body.innerText) ? document.body.innerText.slice(0, 20000) : '');
                try {
                  var nd = document.getElementById('__NEXT_DATA__');
                  if (nd && nd.textContent) scan(nd.textContent);
                } catch(e){}
                try {
                  if (window.__next_f && typeof window.__next_f.length === 'number') {
                    for (var ni = 0; ni < window.__next_f.length && ni < 80; ni++) {
                      var chunk = window.__next_f[ni];
                      var cs = '';
                      try { cs = (typeof chunk === 'string') ? chunk : JSON.stringify(chunk); } catch(e){ cs = ''; }
                      if (cs && cs.indexOf('@') >= 0) scan(cs);
                    }
                  }
                } catch(e){}
                if (window.__pifuNextAction && window.PifuMuseAuth) window.PifuMuseAuth.onNextAction(window.__pifuNextAction);
                fetch('/api/me', {credentials:'include', headers:{'accept':'application/json'}}).then(function(r){ return r.text(); }).then(scan).catch(function(){});
                fetch('/api/profile', {credentials:'include', headers:{'accept':'application/json'}}).then(function(r){ return r.text(); }).then(scan).catch(function(){});
                // ---- v0.1.4 logged-in state probe: strict authPending gate + real chat workspace signals
                var state = {url: location.href, host: '', path: '', onMuse: false, loginUrl: false, emailInput: false, otpInput: false, passwordInput: false, loginCta: false, authPending: true, composer: false, hasChatUi: false, isLoggedIn: false};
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
                  var kwBtn = /(verify|resend|send code|sign ?in|log ?in|continue with|验证|重新发送|获取验证码|登录|登入|注册|6[\s-]?digit|6\s*位|查收邮箱)/i;
                  var btns = document.querySelectorAll('button, a, [role="button"], [type="submit"], label');
                  for (var bi = 0; bi < btns.length && bi < 180; bi++) {
                    var bel = btns[bi];
                    if (!onScreen(bel)) continue;
                    var bt = ((bel.innerText || bel.textContent || '') + ' ' + (bel.getAttribute('aria-label') || '')).trim();
                    if (bt.length > 0 && bt.length < 60 && kwBtn.test(bt)) { state.loginCta = true; authPending = true; break; }
                  }
                  var bodyText = (document.body && document.body.innerText) ? document.body.innerText.slice(0, 14000) : '';
                  if (/6[\s-]?digit|6\s*位|enter (the |your )?(6[\s-]?digit )?(verification |login |security )?code|we (just )?sent|check your (email|inbox)|verify your (email|account)|sign in to continue|log in to continue|验证码|重新发送|获取验证码|查收邮箱/i.test(bodyText)) {
                    state.otpInput = true; authPending = true;
                  }
                  // ---- positive chat workspace signals (only when NO auth UI is pending)
                  var compOk = false, chatThread = false;
                  if (state.onMuse && !authPending) {
                    var vh = window.innerHeight || document.documentElement.clientHeight || 0;
                    var compEls = document.querySelectorAll('textarea, [contenteditable="true"], input');
                    for (var ci = 0; ci < compEls.length && ci < 120; ci++) {
                      var cel = compEls[ci];
                      if (!visible(cel)) continue;
                      var ctag = (cel.tagName || '').toUpperCase();
                      if (ctag === 'INPUT') {
                        var cty = (cel.getAttribute('type') || 'text').toLowerCase();
                        if (cty === 'hidden' || cty === 'checkbox' || cty === 'radio' || cty === 'file' || cty === 'submit' || cty === 'button') continue;
                      }
                      var isCE = cel.getAttribute && cel.getAttribute('contenteditable') === 'true';
                      var cph = (cel.getAttribute('placeholder') || cel.getAttribute('aria-label') || cel.getAttribute('data-placeholder') || '') + ' ' + (cel.getAttribute('data-testid') || '');
                      var cr = cel.getBoundingClientRect();
                      var nearBottom = vh > 0 && cr.top >= vh * 0.35;
                      if ((ctag === 'TEXTAREA' || isCE || ctag === 'INPUT') && /消息|message|ask|发送|输入|说点什么|anything/i.test(cph)) { compOk = true; break; }
                      if ((ctag === 'TEXTAREA' || isCE) && nearBottom) { compOk = true; break; }
                    }
                    var threadEls = document.querySelectorAll('[data-testid*="message" i], [role="log"]');
                    for (var mi = 0; mi < threadEls.length && mi < 40; mi++) {
                      if (visible(threadEls[mi])) { chatThread = true; break; }
                    }
                    if (!chatThread) {
                      var mainEl = document.querySelector('main');
                      if (mainEl && visible(mainEl)) {
                        var turns = mainEl.querySelectorAll('[class*="message" i], [class*="bubble" i], [data-testid*="message" i], article, [role="article"]');
                        var turnCount = 0;
                        for (var ti = 0; ti < turns.length && ti < 60; ti++) {
                          var tn = turns[ti];
                          if (!visible(tn)) continue;
                          if (((tn.innerText || tn.textContent || '').trim()).length > 0) { turnCount++; if (turnCount >= 2) break; }
                        }
                        if (turnCount >= 2) chatThread = true;
                      }
                    }
                    if (!chatThread) {
                      var micBtn = false, plusBtn = false;
                      var hdrBtns = document.querySelectorAll('button, [role="button"]');
                      for (var hi = 0; hi < hdrBtns.length && hi < 240; hi++) {
                        var hb = hdrBtns[hi];
                        if (!visible(hb)) continue;
                        var hLab = ((hb.getAttribute('aria-label') || '') + ' ' + (hb.getAttribute('title') || '') + ' ' + (hb.innerText || '')).trim();
                        if (hLab.length < 60 && /voice|microphone|\bmic\b|语音|麦克风|说话|record/i.test(hLab)) micBtn = true;
                        var hTxt = (hb.innerText || '').trim();
                        if (hTxt === '+' || hTxt === '＋' || /^(add|plus|添加|新建|\+)$/i.test((hb.getAttribute('aria-label') || '').trim())) plusBtn = true;
                      }
                      if (micBtn && (plusBtn || compOk)) chatThread = true;
                    }
                  }
                  state.composer = compOk;
                  state.authPending = authPending;
                  state.hasChatUi = !!state.onMuse && !authPending && (compOk || chatThread);
                  state.isLoggedIn = !!state.onMuse && !authPending;
                } catch(e){ state.authPending = true; state.isLoggedIn = false; state.hasChatUi = false; }
                try { if (window.PifuMuseAuth && window.PifuMuseAuth.onProbeState) window.PifuMuseAuth.onProbeState(JSON.stringify(state)); } catch(e){}
              } catch(e){}
            };
            window.__pifuMuseProbe();
          } catch(e){}
        })();
    """.trimIndent()
}
