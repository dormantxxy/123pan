package com.pan.mobile.ui

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.view.Window
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import com.pan.mobile.net.PanApi

/**
 * 阿里云无痕验证码封装 —— 1:1 复刻原版 app.js 的 ensureAliyunCaptcha / ensureCaptchaReady。
 *
 * 场景：SceneId = "nqiwjmw1"、mode=popup、前缀 prefix="1gkapk"（见原版 index.html 的
 * window.AliyunCaptchaConfig 与 app.js 的 initAliyunCaptcha 参数）。
 *
 * 实现：全屏透明 Dialog 承载一个 WebView，HTML + JS 内联（不落 assets），
 * 由 JS 动态加载阿里云 SDK（https://o.alicdn.com/captcha-frontend/aliyunCaptcha/AliyunCaptcha.js）。
 *
 * 流程：
 *   onPageFinished → NativeCaptcha.prepare()（加载 SDK + init，实例就绪后 dispatch("ready")）
 *   原生收到 ready → NativeCaptcha.start() → startTracelessVerification()
 *   无痕通过 / 滑块通过 → captchaVerifyCallback(p) → dispatch("result", p)（p 是 validate 凭证，长度 ≥100）
 *
 * 状态栏：走 Bars.dialog 统一处理（透明 + DRAWS_SYSTEM_BAR_BACKGROUNDS + 深色图标），
 * 弹窗出现时状态栏透出下层页面，不再变黑。
 */
class AliyunCaptcha(private val ctx: Context) {

    private val main = Handler(Looper.getMainLooper())

    private var dialog: Dialog? = null
    private var web: WebView? = null
    private var onResult: ((String) -> Unit)? = null
    private var onError: ((String) -> Unit)? = null
    private var timeoutTask: Runnable? = null
    private var finishing = false

    private inner class JsBridge {
        @JavascriptInterface
        fun dispatch(method: String, arg: String) {
            main.post { handle(method, arg) }
        }
    }

    /** 触发无痕验证；成功回调 validate 凭证，失败回调用户可读文案。 */
    fun verify(onResult: (String) -> Unit, onError: (String) -> Unit) {
        if (dialog != null) { dismiss(); }
        this.onResult = onResult
        this.onError = onError
        finishing = false

        val w = buildWebView()
        val d = Dialog(ctx)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        d.setContentView(
            w,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        Bars.dialog(d)   // 统一状态栏：透明 + DRAWS_SYSTEM_BAR_BACKGROUNDS + 深色图标
        d.setCancelable(true)
        d.setOnCancelListener { fail("验证已取消，请重试") }
        d.show()
        dialog = d

        timeoutTask = Runnable { fail("验证已取消，请重试") }
        main.postDelayed(timeoutTask!!, 30000)

        w.loadDataWithBaseURL("https://www.123pan.com/", CAPTCHA_HTML, "text/html", "utf-8", null)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildWebView(): WebView {
        val w = WebView(ctx)
        w.setBackgroundColor(Color.TRANSPARENT)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.allowFileAccess = true
        w.settings.mediaPlaybackRequiresUserGesture = false
        w.addJavascriptInterface(JsBridge(), "NativeCaptchaBridge")
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                eval("window.NativeCaptcha && NativeCaptcha.prepare();")
            }
        }
        web = w
        return w
    }

    private fun eval(js: String) {
        main.post {
            if (web != null && dialog != null) {
                try { web?.evaluateJavascript(js, null) } catch (t: Throwable) { /* 忽略 */ }
            }
        }
    }

    private fun handle(method: String, arg: String) {
        when (method) {
            "ready" -> eval("window.NativeCaptcha && NativeCaptcha.start();")
            "result" -> {
                val p = arg ?: ""
                if (p.isNotEmpty()) {
                    done()
                    onResult?.invoke(p)
                } else {
                    fail("安全验证未通过，请重试")
                }
            }
            "error" -> fail(translate(arg))
        }
    }

    private fun translate(code: String): String = when (code) {
        "SECURITY_LOAD_FAIL" -> "安全组件加载失败，请重试"
        "SECURITY_UNAVAILABLE" -> "安全验证不可用，请稍后重试"
        "INIT_FAIL" -> "安全组件初始化失败"
        "TRIGGER_FAIL" -> "验证触发失败，请重试"
        "NOT_READY" -> "安全组件未就绪，请重试"
        "CANCEL" -> "安全验证未通过，请重试"
        else -> if (code.isEmpty()) "安全验证不可用，请稍后重试" else code
    }

    private fun done() {
        timeoutTask?.let { main.removeCallbacks(it) }
        timeoutTask = null
        finishing = true
        dismiss()
    }

    private fun fail(msg: String) {
        timeoutTask?.let { main.removeCallbacks(it) }
        timeoutTask = null
        finishing = true
        dismiss()
        onError?.invoke(msg)
    }

    private fun dismiss() {
        web = null
        val d = dialog
        dialog = null
        try { d?.dismiss() } catch (t: Throwable) { /* 忽略 */ }
    }

    /** 释放 WebView / 对话框（Activity 销毁时调用），避免窗口泄漏。 */
    fun release() {
        timeoutTask?.let { main.removeCallbacks(it) }
        timeoutTask = null
        dismiss()
    }

    companion object {
        /** 内联的阿里云无痕验证页面（1:1 复刻原版 index.html 的 cap-el/cap-btn + app.js 的 initAliyunCaptcha） */
        private val CAPTCHA_HTML = """<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<style>html,body{margin:0;padding:0;background:transparent;overflow:hidden;width:100%;height:100%}</style>
</head>
<body>
<div id="cap-el" style="position:fixed;left:-9999px;width:1px;height:1px;overflow:hidden;"></div>
<button id="cap-btn" type="button" style="display:none"></button>
<script>
window.AliyunCaptchaConfig = { region: 'cn', prefix: '1gkapk' };
var _inst = null;
var _preparing = false;
var _readySent = false;

function _brid() { return window.NativeCaptchaBridge; }
function _send(m, a) { try { var b = _brid(); if (b && b.dispatch) b.dispatch(m, a || ''); } catch (e) {} }
function _ok() { return { captchaResult: true, bizResult: true }; }
function _no() { return { captchaResult: false, bizResult: false }; }

function _ensure(cb) {
  if (window.initAliyunCaptcha) { cb(); return; }
  var s = document.createElement('script');
  s.src = 'https://o.alicdn.com/captcha-frontend/aliyunCaptcha/AliyunCaptcha.js';
  s.async = true;
  s.onload = function () { cb(); };
  s.onerror = function () { _send('error', 'SECURITY_LOAD_FAIL'); };
  document.head.appendChild(s);
}

function _init() {
  if (!window.initAliyunCaptcha) { _send('error', 'SECURITY_LOAD_FAIL'); return; }
  try {
    window.initAliyunCaptcha({
      SceneId: 'nqiwjmw1',
      mode: 'popup',
      element: '#cap-el',
      button: '#cap-btn',
      captchaVerifyCallback: function (p) {
        if (p && typeof p === 'string' && p.length >= 100) {
          _send('result', p);
          return _ok();
        }
        _send('error', 'CANCEL');
        return _no();
      },
      onBizResultCallback: function () {},
      getInstance: function (i) {
        _inst = i;
        if (!_readySent) { _readySent = true; _send('ready', ''); }
      },
      onError: function (e) { _send('error', 'SECURITY_UNAVAILABLE'); },
      slideStyle: { width: 360, height: 40 },
      language: 'cn'
    });
  } catch (e) { _send('error', 'INIT_FAIL'); }
}

window.NativeCaptcha = {
  prepare: function () {
    if (_inst) {
      if (!_readySent) { _readySent = true; _send('ready', ''); }
      return;
    }
    if (_preparing) return;
    _preparing = true;
    _ensure(function () {
      if (!window.initAliyunCaptcha) return;
      _init();
    });
  },
  start: function () {
    if (!_inst) { _send('error', 'NOT_READY'); return; }
    try { _inst.startTracelessVerification(); }
    catch (e) { _send('error', 'TRIGGER_FAIL'); }
  }
};
</script>
</body>
</html>"""
    }
}

/**
 * 各二级页「发短信验证码」统一入口 —— 1:1 原版 extRequestSmsCode：
 *   提示阶段：安全验证中… → 验证码发送中… → 验证码已发送，请注意查收（失败：发码失败：xxx）
 *   发码成功后按钮进入 60s 倒计时（原版 startSmsCountdown）。
 *   operation：2=登录 4=更换手机 6=退出设备 12=绑定主设备 13=注销。
 */
fun requestSmsCode(
    ctx: Context,
    phone: String,
    operation: Int,
    btn: android.widget.TextView? = null,
    setMsg: (String) -> Unit = {},
    cb: (ok: Boolean, msg: String) -> Unit
) {
    btn?.isEnabled = false
    setMsg("安全验证中…")
    val cap = AliyunCaptcha(ctx)
    cap.verify(
        onResult = { captcha ->
            setMsg("验证码发送中…")
            PanApi.sendVcodeWithCaptcha(phone, operation, captcha) { ok, msg ->
                cap.release()
                if (ok) {
                    setMsg("验证码已发送，请注意查收")
                    startSmsCountdown(btn, 60)
                } else {
                    setMsg("发码失败：" + msg)
                    btn?.isEnabled = true
                }
                cb(ok, msg)
            }
        },
        onError = { msg ->
            cap.release()
            setMsg(msg)
            btn?.isEnabled = true
            cb(false, msg)
        }
    )
}

/** 原版 startSmsCountdown：按钮禁用并显示「Ns后重发」，N 秒后恢复「获取验证码」 */
fun startSmsCountdown(btn: android.widget.TextView?, seconds: Int = 60) {
    if (btn == null) return
    btn.isEnabled = false
    var left = seconds
    val tick = object : Runnable {
        override fun run() {
            if (left <= 0) {
                btn.isEnabled = true
                btn.text = "获取验证码"
                return
            }
            btn.text = left.toString() + "s后重发"
            left--
            btn.postDelayed(this, 1000)
        }
    }
    btn.post(tick)
}