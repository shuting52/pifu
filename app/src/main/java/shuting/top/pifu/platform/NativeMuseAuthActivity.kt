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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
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

    private val ticker = object : Runnable {
        override fun run() {
            if (finished.get()) return
            webView?.evaluateJavascript("window.__pifuMuseProbe && window.__pifuMuseProbe()", null)
            if (!prefilled && expectedEmail.isNotBlank()) tryPrefillEmail()
            checkNow()
            handler.postDelayed(this, 1800)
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
            // ONLY a discreet 36dp translucent floating × close pill in the top-right corner.
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 8.dp, end = 10.dp)
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color(0x55FFFFFF))
                    .clickable { finish() },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "×",
                    color = Color(0xE6FFFFFF),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Light,
                )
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
                if (url != null && isMuseUrl(url)) handler.postDelayed({ checkNow() }, 800)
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
        if (mismatchWarned) return
        mismatchWarned = true
        Toast.makeText(
            this,
            "当前登录的是 $other，这个账号需要重新登录 $expectedEmail（邮箱不一致，不会保存）",
            Toast.LENGTH_LONG,
        ).show()
        handler.postDelayed({ mismatchWarned = false }, 6000)
    }

    private fun checkNow() {
        if (finished.get() || checking.get()) return
        val cookie = AccountStore.snapshotCookies()
        if (cookie.isBlank()) return
        checking.set(true)
        thread(name = "pifu-muse-auth-check") {
            val probe = MuseHttp.fetchMe(cookie)
            handler.post {
                checking.set(false)
                if (!finished.get()) handleProbe(probe.status, probe.ok && MuseHttp.hasVerifiedUser(probe.body), MuseHttp.extractEmailDeep(probe.body), cookie)
            }
        }
    }

    private fun handleProbe(status: Int, verified: Boolean, probeEmailRaw: String?, cookie: String) {
        val probeEmail = probeEmailRaw?.takeIf { MuseHttp.isValidUserEmail(it) }
        if (probeEmail != null) handleEmail(probeEmail)
        if (!(status in 200..299 && (verified || probeEmail != null))) return
        val email = probeEmail ?: capturedEmail.takeIf { it.isNotBlank() } ?: expectedEmail.takeIf { it.isNotBlank() && capturedEmail.isNotBlank() }
        if (email == null) return
        if (expectedEmail.isNotBlank() && !email.equals(expectedEmail, ignoreCase = true)) {
            warnMismatch(email)
            return
        }
        finishWithAccount(email, cookie)
    }

    private fun finishWithAccount(email: String, cookie: String) {
        if (!finished.compareAndSet(false, true)) return
        val finalCookie = AccountStore.snapshotCookies().ifBlank { cookie }
        if (finalCookie.isBlank()) {
            finished.set(false)
            return
        }
        val result = AccountStore.upsertAccount(applicationContext, email, finalCookie, nextAction)
        Toast.makeText(
            this,
            if (result.updatedExisting) "已更新账号：$email" else "登录成功：$email",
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
              } catch(e){}
            };
            window.__pifuMuseProbe();
          } catch(e){}
        })();
    """.trimIndent()
}
