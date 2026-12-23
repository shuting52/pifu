package shuting.top.pifu.platform

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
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
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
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
import org.json.JSONTokener
import shuting.top.pifu.net.MuseHttp

/** v0.1.5: hands a bitmap captured from the visible live Muse session back to MainActivity. */
object MuseSessionCapture {
    var pending: Bitmap? = null
}

/**
 * v0.1.5 「查看实时会话」: a visible in-app WebView on https://muse.ai/ using the active
 * account's saved cookies. The user can see the real chat (including any generated image),
 * and tap 「抓回最新生成图」 to pull the latest large generated image straight back into
 * 淑婷制作机 without spending another generation.
 */
class MuseSessionActivity : ComponentActivity() {
    companion object {
        const val EXTRA_COOKIE = "cookie"
        const val EXTRA_ACCOUNT = "account"
        const val EXTRA_URL = "url"
    }

    private var webView: WebView? = null
    private val handler = Handler(Looper.getMainLooper())
    private var capturing = false
    private var cookie: String = ""
    private var accountLabel: String = ""
    private var startUrl: String = "https://muse.ai/"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cookie = intent.getStringExtra(EXTRA_COOKIE).orEmpty()
        accountLabel = intent.getStringExtra(EXTRA_ACCOUNT).orEmpty().ifBlank { "待读取邮箱" }
        val extraUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        if (extraUrl.startsWith("https://muse.ai") || extraUrl.startsWith("https://www.muse.ai")) startUrl = extraUrl
        AccountStore.applyCookies(cookie)
        setContent {
            BackHandler {
                val wv = webView
                if (wv != null && wv.canGoBack()) wv.goBack() else finish()
            }
            Box(Modifier.fillMaxSize().background(Color(0xFFFBFDFF))) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFFFFFFFF))
                            .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Muse 实时会话", color = Color(0xFF1E2430), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Text(accountLabel, color = Color(0xFF6B7280), fontSize = 10.5.sp, maxLines = 1)
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFF8FC4FF))
                                .border(1.dp, Color(0xFFFFFFFF), RoundedCornerShape(50))
                                .clickable { captureLatest() }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("抓回最新生成图", color = Color(0xFF102A4C), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.padding(3.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xEEFFFFFF))
                                .border(1.dp, Color(0x331E2430), RoundedCornerShape(50))
                                .clickable { finish() }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("关闭", color = Color(0xFF1E2430), fontSize = 12.sp)
                        }
                    }
                    AndroidView(
                        factory = { createWebView() },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val wv = WebView(this)
        wv.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        wv.setBackgroundColor(android.graphics.Color.WHITE)
        val s = wv.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.loadsImagesAutomatically = true
        s.mediaPlaybackRequiresUserGesture = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        s.javaScriptCanOpenWindowsAutomatically = true
        s.userAgentString = MuseHttp.UA
        s.allowFileAccess = false
        s.allowContentAccess = false
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
            flush()
        }
        wv.addJavascriptInterface(object {
            @JavascriptInterface
            fun onImage(b64: String) {
                handler.post { finishWithImage(b64) }
            }

            @JavascriptInterface
            fun onError(msg: String) {
                handler.post {
                    capturing = false
                    Toast.makeText(this@MuseSessionActivity, "取回图片失败：$msg", Toast.LENGTH_SHORT).show()
                }
            }
        }, "PifuLive")
        wv.webChromeClient = WebChromeClient()
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                view?.evaluateJavascript(LIVE_JS, null)
            }
        }
        webView = wv
        wv.loadUrl(startUrl)
        return wv
    }

    private fun captureLatest() {
        val wv = webView ?: return
        if (capturing) {
            Toast.makeText(this, "正在取回最新生成图…", Toast.LENGTH_SHORT).show()
            return
        }
        capturing = true
        Toast.makeText(this, "正在查找最新生成图…", Toast.LENGTH_SHORT).show()
        handler.postDelayed({
            if (capturing) {
                capturing = false
                Toast.makeText(this, "取回超时：请确认会话里已显示生成好的图片后再试", Toast.LENGTH_LONG).show()
            }
        }, 20_000L)
        wv.evaluateJavascript(LIVE_JS + "; (window.__pifuLiveLatest ? window.__pifuLiveLatest() : '')") { raw ->
            val src = unescape(raw)
            if (src.isBlank()) {
                capturing = false
                Toast.makeText(this, "当前会话里还没找到已生成的大图（先打开/滚动到生成结果再试）", Toast.LENGTH_LONG).show()
                return@evaluateJavascript
            }
            val srcJson = JSONObject.quote(src)
            wv.evaluateJavascript("window.__pifuLiveFetch ? window.__pifuLiveFetch($srcJson) : 'no-helper'", null)
        }
    }

    private fun finishWithImage(b64: String) {
        if (!capturing) return
        val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()
        val bmp = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        if (bmp == null) {
            capturing = false
            Toast.makeText(this, "取回失败：图片解码失败", Toast.LENGTH_SHORT).show()
            return
        }
        capturing = false
        MuseSessionCapture.pending = bmp
        setResult(RESULT_OK, Intent().putExtra("ok", true))
        finish()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        runCatching { webView?.destroy() }
        webView = null
        super.onDestroy()
    }

    private fun unescape(raw: String?): String {
        if (raw == null) return ""
        val t = raw.trim()
        if (t == "null" || t.isEmpty()) return ""
        return try {
            if (t.startsWith("\"")) (JSONTokener(t).nextValue() as? String) ?: t else t
        } catch (_: Throwable) { t }
    }

    private val LIVE_JS = """
        (function(){
          try {
            if (window.__pifuLiveReady) return 'ok';
            function lower(s){ return String(s || '').toLowerCase(); }
            function srcOf(img){ return img.currentSrc || img.src || ''; }
            function looksAvatar(img){
              var m = lower((img.className || '') + ' ' + (img.alt || '') + ' ' + (img.getAttribute('data-testid') || '') + ' ' + (img.id || ''));
              return /avatar|emoji|profile|favicon|logo\b|icon\b|badge|reaction/.test(m);
            }
            window.__pifuLiveLatest = function(){
              try {
                var best = '', bestScore = -1;
                var imgs = document.querySelectorAll('img');
                for (var i = 0; i < imgs.length; i++) {
                  var img = imgs[i];
                  if (!img || !img.src) continue;
                  var w = img.naturalWidth || 0, h = img.naturalHeight || 0;
                  if (w < 180 || h < 100) continue;
                  if (looksAvatar(img)) continue;
                  if (img.closest && img.closest('header, nav, aside')) continue;
                  if (!img.complete) continue;
                  var s = srcOf(img);
                  if (!s) continue;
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
            window.__pifuLiveFetch = function(src){
              try {
                if (!src) return 'err';
                function deliver(dataUrl){
                  try {
                    var i = String(dataUrl || '').indexOf(',');
                    if (i >= 0 && window.PifuLive) window.PifuLive.onImage(String(dataUrl).substring(i + 1));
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
                        c.getContext('2d').drawImage(im, 0, 0);
                        deliver(c.toDataURL('image/png'));
                      } catch(e){ if (window.PifuLive) window.PifuLive.onError(String(e)); }
                    };
                    im.onerror = function(){ if (window.PifuLive) window.PifuLive.onError('canvas-load-failed'); };
                    im.src = src;
                  } catch(e){ if (window.PifuLive) window.PifuLive.onError(String(e)); }
                }
                fetch(src, {credentials: 'include'}).then(function(r){
                  if (!r.ok) throw new Error('HTTP ' + r.status);
                  return r.blob();
                }).then(function(blob){
                  try {
                    var fr = new FileReader();
                    fr.onloadend = function(){ deliver(fr.result || ''); };
                    fr.onerror = function(){ viaCanvas(); };
                    fr.readAsDataURL(blob);
                  } catch(e){ viaCanvas(); }
                }).catch(function(e){
                  viaCanvas();
                  try { if (window.PifuLive) window.PifuLive.onError(String(e)); } catch(e2){}
                });
                return 'fetching';
              } catch(e){ return 'err'; }
            };
            window.__pifuLiveReady = true;
            return 'ok';
          } catch(e){ return 'err'; }
        })();
    """.trimIndent()
}
