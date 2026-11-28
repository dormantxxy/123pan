package com.pan.mobile.ui

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.pan.mobile.net.CrossPan
import com.pan.mobile.net.McloudPan

/**
 * 跨盘「一键获取授权」页（用户手动触发、界面可见），服务 移动云盘 / 天翼云盘 / 百度网盘。
 *
 * 2026-10-18 重做要点：
 *   · **只加载 http(s) 页面**：深链（mcloud://sharelink…、hecaiyun://…）一律先规范化，
 *     否则 WebView 拿到非 http 地址就是白屏（用户报的问题）；
 *   · 顶栏标题与「刷新/保存/手动」按钮**同一行、同高、垂直居中**；
 *   · 天翼：用**桌面 UA** 打开 cloud.189.cn/web/main（免密登录页实测可渲染），
 *     登录后读 localStorage.accessToken（api 签名要用）+ Cookie；
 *   · 百度：未登录时直接开 wappass 一键登录页（实测可渲染，tpl=netdisk）；
 *   · 移动云盘：读完 authorization（Cookie / localStorage / XHR 钩子）即可，分享解析其实已免登录。
 */
class AuthCaptureActivity : Activity() {

    companion object {
        const val EXTRA_TYPE = "type"      // "mcloud" | "189" | "baidu"
        const val EXTRA_LINK = "link"
        /** 拿到授权后的回调（同进程） */
        var onDone: (() -> Unit)? = null
    }

    private val ui = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var done = false
    private var type = "mcloud"

    private fun dp(v: Float) = (v * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        // 沉浸状态栏：透明 + 绘制到状态栏下，图标跟随浅色顶栏（深色图标），不再出现黑条
        Bars.immersive(window)
        type = intent?.getStringExtra(EXTRA_TYPE).orEmpty().ifBlank { "mcloud" }
        val is189 = type == "189"
        val isBd = type == "baidu"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        val sbH = Bars.statusBarHeight(this)
        val barH = dp(48f)

        // ===== 顶栏：返回 + 标题 + 刷新/保存/手动 —— 全部同一行、同高、垂直居中 =====
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8f), sbH + dp(6f), dp(8f), dp(6f))
        }
        bar.addView(ImageView(this).apply {
            setImageResource(com.pan.mobile.R.drawable.back)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            isClickable = true
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(40f), barH))
        bar.addView(TextView(this).apply {
            text = when {
                is189 -> "天翼云盘登录"
                isBd -> "百度网盘登录"
                else -> "移动云盘登录"
            }
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * resources.displayMetrics.density)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            gravity = Gravity.CENTER_VERTICAL
            includeFontPadding = false
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }, LinearLayout.LayoutParams(0, barH, 1f).apply { leftMargin = dp(4f) })
        fun barBtn(t: String, cb: () -> Unit) = TextView(this).apply {
            text = t
            setTextColor(0xFF4F7CFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * resources.displayMetrics.density)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(dp(8f), 0, dp(8f), 0)
            isClickable = true
            setOnClickListener { cb() }
        }
        bar.addView(barBtn("刷新") { web?.reload() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, barH))
        bar.addView(barBtn("保存") { saveNow() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, barH))
        bar.addView(barBtn("手动") { manual() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, barH))
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(TextView(this).apply {
            text = when {
                is189 -> "网页里登录（本机号码可免密登录），拿到 accessToken/Cookie 后会自动返回"
                isBd -> "登录百度账号（可用本机号码一键登录），拿到 Cookie（BDUSS）后会自动返回"
                else -> "移动云盘分享已支持免登录解析；登录只是可选增强，拿到授权后会自动返回"
            }
            setTextColor(0xFF6B7A8F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * resources.displayMetrics.density)
            setPadding(dp(16f), dp(2f), dp(16f), dp(8f))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val w = WebView(this)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadsImagesAutomatically = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            // 统一用移动 UA（天翼登录走单独的登录入口，不再靠桌面 UA 硬开 /web/main）
            userAgentString = UA_MOBILE
        }
        try {
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        } catch (ig: Throwable) {
        }
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (type == "mcloud") view?.evaluateJavascript(HOOK_JS, null)
            }
        }
        w.webChromeClient = WebChromeClient()
        root.addView(w, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        web = w

        w.loadUrl(startUrl(intent?.getStringExtra(EXTRA_LINK).orEmpty()))

        ui.postDelayed({ poll() }, 1200)
        ui.postDelayed({
            if (!done) toast("未自动获取到，可点右上角「手动」粘贴")
        }, 90_000)
    }

    /** 选择要加载的页面：**只加载 http(s)**；深链一律规范化（白屏的根因就是直接 loadUrl(mcloud://…)） */
    private fun startUrl(link0: String): String {
        val link = link0.trim()
        val httpOk = link.startsWith("http://", true) || link.startsWith("https://", true)
        return when (type) {
            // 天翼：直接开「登录入口」端点（实测：手机 UA 下渲染出账号登录表单/短信验证登录；
            // 不要开 cloud.189.cn/web/main —— 它的登录框是个 iframe，手机上就是空白/看不到按钮）
            "189" -> "https://cloud.189.cn/api/portal/loginUrl.action?redirectURL=" +
                "https%3A%2F%2Fcloud.189.cn%2Fweb%2Fmain&defaultSaveName=3&defaultSaveNameCheck=uncheck"
            // 百度：分享链接（网页自己完成提取码校验拿 BDCLND）→ 否则一键登录页
            "baidu" -> if (httpOk && link.contains("baidu.com") &&
                (link.contains("/s/") || link.contains("surl="))
            ) link else "https://wappass.baidu.com/passport/?login&tpl=netdisk"
            // 移动云盘：http 分享页直接用；深链换成 /w/i/<id>；都没就开网页版首页
            else -> {
                if (httpOk && link.contains("139.com")) link
                else {
                    val id = runCatching { McloudPan.shareId(link) }.getOrDefault("")
                    if (id.isNotBlank()) "https://yun.139.com/w/i/" + id
                    else "https://yun.139.com/m/"
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        ui.removeCallbacksAndMessages(null)
        runCatching {
            web?.let { v ->
                v.stopLoading()
                (v.parent as? ViewGroup)?.removeView(v)
                v.destroy()
            }
        }
        web = null
    }

    private fun poll() {
        if (done) return
        val v = web ?: return
        when (type) {
            "189" -> check189(v)
            "baidu" -> checkBaidu()
            else -> checkMcloud(v)
        }
        ui.postDelayed({ poll() }, 800)
    }

    /** evaluateJavascript 回调的 raw 是 JSON 字符串（带引号），解析成纯文本 */
    private fun jsString(raw: String?): String {
        if (raw == null) return ""
        val t = raw.trim()
        if (t.isEmpty() || t == "null" || t == "undefined") return ""
        return try {
            (org.json.JSONTokener(t).nextValue() as? String).orEmpty()
        } catch (e: Throwable) {
            ""
        }
    }

    private fun cookieOf(url: String): String = try {
        CookieManager.getInstance().getCookie(url) ?: ""
    } catch (t: Throwable) {
        ""
    }

    /** 天翼：accessToken 在 cloud.189.cn 的 localStorage（api 签名要用），Cookie 是附带 */
    private fun check189(v: WebView) {
        val cks = ArrayList<String>()
        for (u in listOf("https://cloud.189.cn", "https://m.cloud.189.cn", "https://api.cloud.189.cn")) {
            val c = cookieOf(u)
            if (c.isNotBlank()) cks.add(c)
        }
        val ck = cks.joinToString("; ")
        val cur = v.url.orEmpty()
        val onLoginPage = cur.contains("open.e.189.cn") || cur.contains("login")
        v.evaluateJavascript(READ_HEAD_JS) { raw ->
            val head = jsString(raw)
            val token = Regex("\"accessToken\"\\s*:\\s*\"([^\"]+)\"").find(head)?.groupValues?.get(1).orEmpty()
            if (token.isNotBlank() && token.length > 8) {
                CrossPan.setToken("189", token)
                if (ck.length > 20) CrossPan.setCookie("189", ck)
                finishOk("天翼 accessToken 已保存")
                return@evaluateJavascript
            }
            // 只认真正的登录 Cookie（JSESSIONID 匿名浏览时也有，不能当登录态）
            if (ck.contains("COOKIE_LOGIN_USER=") && !onLoginPage) {
                CrossPan.setCookie("189", ck)
                // 实测：下载/取链只需要这个登录 Cookie（不需要 accessToken）
                finishOk("天翼登录 Cookie 已保存（列目录/取链都用它）")
            }
        }
    }

    /** 百度：直接读 WebView Cookie（BDUSS 是 HttpOnly；BDCLND 是分享提码凭据） */
    private fun checkBaidu() {
        val ck = cookieOf("https://pan.baidu.com")
        if (ck.isNotBlank() && (ck.contains("BDUSS=") || ck.contains("BDCLND="))) save(ck)
    }

    /** 移动云盘：authorization 在 Cookie / localStorage / XHR 头三处任一即可 */
    private fun checkMcloud(v: WebView) {
        val ck = cookieOf("https://yun.139.com")
        val fromCookie = Regex("(?i)(?:^|;\\s*)authorization=([^;]+)").find(ck)?.groupValues?.get(1).orEmpty()
        if (fromCookie.length > 20) {
            save(fromCookie)
            return
        }
        v.evaluateJavascript(READ_JS) { raw ->
            val a = jsString(raw)
            if (a.length > 20) save(a)
        }
    }

    /** 用户手动确认：把当前能读到的 Cookie / 授权存下并返回（保证不会卡在页面里） */
    private fun saveNow() {
        when (type) {
            "189" -> {
                val v = web
                if (v != null) {
                    check189(v)
                    // 给页面 800ms 完成一次 evaluate 回调；之后再给个提示
                    ui.postDelayed({ if (!done) toast("没读到 accessToken，请先在页面里完成登录，或用「手动」粘贴") }, 900)
                } else toast("没读到登录信息，请用「手动」粘贴")
            }
            "baidu" -> {
                val ck = cookieOf("https://pan.baidu.com")
                if (ck.length > 20) save(ck) else toast("没读到登录信息，请先在页面里登录，或用「手动」粘贴")
            }
            else -> {
                val ck = cookieOf("https://yun.139.com")
                val fromCookie = Regex("(?i)(?:^|;\\s*)authorization=([^;]+)").find(ck)?.groupValues?.get(1).orEmpty()
                if (fromCookie.length > 20) {
                    save(fromCookie)
                    return
                }
                val v = web
                if (v == null) {
                    toast("没读到授权，请用「手动」粘贴")
                    return
                }
                v.evaluateJavascript(READ_JS) { raw ->
                    val a = jsString(raw)
                    if (a.length > 20) save(a) else toast("没读到授权，请先在页面里登录，或用「手动」粘贴")
                }
            }
        }
    }

    private fun manual() {
        Dialogs.input(
            this,
            when (type) {
                "189" -> "天翼云盘 Cookie"
                "baidu" -> "百度网盘 Cookie"
                else -> "移动云盘 authorization"
            },
            if (type == "189") CrossPan.cookieOf("189") else CrossPan.cookieOf(type),
            when (type) {
                "189" -> "粘贴浏览器（或电脑 F12）里的完整 Cookie，需含 COOKIE_LOGIN_USER"
                "baidu" -> "粘贴电脑浏览器（已登录百度网盘）里的完整 Cookie，需含 BDUSS"
                else -> "粘贴任意一处：网页版请求头 authorization 的值（Basic xxx）或整个 Cookie 里的 authorization=…"
            }
        ) { v ->
            if (v.isNotBlank()) save(v)
        }
    }

    private fun save(auth: String) {
        if (done) return
        CrossPan.setCookie(type, auth.trim())
        val msg = when (type) {
            "189" -> "天翼 Cookie 已保存"
            "baidu" -> "百度 Cookie 已保存"
            else -> if (runCatching { McloudPan.accountOf(auth) }.getOrDefault("").isNotBlank())
                "移动云盘授权已保存" else "已保存；但没解析出手机号（移动云盘免登录也能解析，可忽略这条）"
        }
        finishOk(msg)
    }

    private fun finishOk(msg: String) {
        if (done) return
        done = true
        toast(msg)
        runCatching { onDone?.invoke() }
        finish()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    /** 移动云盘：authorization 可能藏在 localStorage / cookie / 被钩住的请求头 */
    private val READ_JS = """
(function(){
  try{
    var a = window.__pcAuth || '';
    if(!a){ try{ var s = localStorage.getItem('authorization'); if(s && String(s).length>20) a = String(s); }catch(e){} }
    if(!a){ try{ var m = document.cookie.match(/(?:^|;\s*)authorization=([^;]+)/); if(m) a = decodeURIComponent(m[1]); }catch(e){} }
    if(!a){
      for(var i=0;i<localStorage.length;i++){
        var v = localStorage.getItem(localStorage.key(i));
        if(v && String(v).indexOf('Basic ')==0 && String(v).length>20){ a = String(v); break; }
      }
    }
    return a || '';
  }catch(e){ return window.__pcAuth || ''; }
})()
"""

    /** 天翼：只认准 accessToken 这个键（api 签名要求的就是它；乱猜别的键反而会把令牌弄错） */
    private val READ_HEAD_JS = """
(function(){
  try{
    var a = localStorage.getItem('accessToken') || '';
    if(a) return '{"accessToken":"'+a+'"}';
    return '';
  }catch(e){ return ''; }
})()
"""

    private val HOOK_JS = """
(function(){
  try{
    window.__pcAuth = window.__pcAuth || '';
    if(window.__pcAuthHooked) return 'ok';
    window.__pcAuthHooked = 1;
    function grab(v){
      try{ var s=String(v); if(s.length>20) window.__pcAuth=s; }catch(e){}
    }
    var oSet = XMLHttpRequest.prototype.setRequestHeader;
    XMLHttpRequest.prototype.setRequestHeader = function(k,v){
      try{ if(String(k).toLowerCase()==='authorization') grab(v); }catch(e){}
      return oSet.apply(this, arguments);
    };
    var of = window.fetch;
    if(of){
      window.fetch = function(a,b){
        try{
          var h = (b && b.headers) || (a && a.headers);
          if(h){
            if(h.forEach){ h.forEach(function(v,k){ if(String(k).toLowerCase()==='authorization') grab(v); }); }
            else { for(var k in h){ if(String(k).toLowerCase()==='authorization') grab(h[k]); } }
          }
        }catch(e){}
        return of.apply(this, arguments);
      };
    }
    return 'hook-ok';
  }catch(e){ return 'hook-fail'; }
})()
"""

    private val UA_MOBILE =
        "Mozilla/5.0 (Linux; Android 13; Pixel 6) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    /** 天翼网页版在移动 UA 下会被拦到推广页；桌面 UA 才能拿到登录页 */
    private val UA_DESKTOP =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
}
