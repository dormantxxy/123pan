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
 * 网易易盾验证码封装（行为验证码）—— 1:1 复刻原版 app.js 的 ensureNECaptcha / getPwdCaptchaValidate。
 *
 * 场景：captchaId = "006272c25a2d4d6382cb2fec7e097c4b"（设置密码发码专用）。
 *
 * 实现：全屏透明 Dialog 承载 WebView，HTML + JS 内联，由 JS 动态加载易盾 SDK
 * （https://cstaticdun.126.net/load.min.js）：
 *   initNECaptcha(config, onInit(inst), onError) —— 三回调式，inst.verify() 触发验证；
 *   用户完成滑块 → onVerify(err, r) → r.validate 即凭证。
 *
 * 状态栏：走 Bars.dialog 统一处理，弹窗出现时状态栏透出下层页面，不再变黑。
 */
class NeteaseCaptcha(private val ctx: Context) {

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

    /** 触发易盾验证；成功回调 validate 凭证，失败回调用户可读文案。 */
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
        Bars.dialog(d)
        d.setCancelable(true)
        d.setOnCancelListener { fail("用户取消验证") }
        d.show()
        dialog = d

        timeoutTask = Runnable { fail("验证已取消，请重试") }
        main.postDelayed(timeoutTask!!, 60000)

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
                eval("window.NativeCap && NativeCap.prepare();")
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
            "ready" -> eval("window.NativeCap && NativeCap.start();")
            "result" -> {
                val p = arg ?: ""
                if (p.isNotEmpty()) {
                    done()
                    onResult?.invoke(p)
                } else {
                    fail("安全验证未通过")
                }
            }
            "error" -> fail(translate(arg))
        }
    }

    private fun translate(code: String): String = when (code) {
        "LOAD_FAIL" -> "安全组件加载失败，请重试"
        "VERIFY_FAIL" -> "安全验证未通过"
        "CANCEL" -> "用户取消验证"
        "INIT_FAIL" -> "安全组件初始化失败"
        "NOT_READY" -> "安全组件未就绪，请重试"
        "TRIGGER_FAIL" -> "验证触发失败，请重试"
        else -> if (code.isEmpty()) "安全验证未通过" else code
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

    fun release() {
        timeoutTask?.let { main.removeCallbacks(it) }
        timeoutTask = null
        dismiss()
    }

    companion object {
        /** 内联易盾验证页面（复刻原版 getPwdCaptchaValidate） */
        private val CAPTCHA_HTML = """<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<style>html,body{margin:0;padding:0;background:transparent;overflow:hidden;width:100%;height:100%}</style>
</head>
<body>
<div id="ne-captcha"></div>
<script>
var _inst = null;
function _send(m, a) { try { window.NativeCaptchaBridge.dispatch(m, a || ''); } catch (e) {} }
function _ensure(cb) {
  if (window.initNECaptcha) { cb(); return; }
  var s = document.createElement('script');
  s.src = 'https://cstaticdun.126.net/load.min.js';
  s.async = true;
  s.onload = function () { cb(); };
  s.onerror = function () { _send('error', 'LOAD_FAIL'); };
  document.head.appendChild(s);
}
window.NativeCap = {
  prepare: function () {
    if (_inst) { _send('ready', ''); return; }
    _ensure(function () {
      if (!window.initNECaptcha) return;
      window.initNECaptcha({
        captchaId: '006272c25a2d4d6382cb2fec7e097c4b',
        element: '#ne-captcha',
        mode: 'popup',
        width: '320px',
        apiVersion: 2,
        popupStyles: { position: 'fixed', top: '20%' },
        onVerify: function (err, r) {
          if (!err && r && r.validate) _send('result', r.validate);
          else _send('error', 'VERIFY_FAIL');
        },
        onClose: function () { _send('error', 'CANCEL'); }
      }, function (inst) {
        _inst = inst;
        _send('ready', '');
      }, function (er) {
        _send('error', 'INIT_FAIL');
      });
    });
  },
  start: function () {
    if (!_inst) { _send('error', 'NOT_READY'); return; }
    try { _inst.verify(); } catch (e) { _send('error', 'TRIGGER_FAIL'); }
  }
};
</script>
</body>
</html>"""
    }
}

/**
 * 设置密码「发短信验证码」入口 —— 原版 doPwdGetCode：网易易盾验证拿 validate，
 * 再走官方 get_vcode（android 头，body 带 validate）发码。
 * 提示阶段：安全验证中… → 验证码发送中… → 验证码已发送，请注意查收；成功后 60s 倒计时。
 */
fun requestPwdVcode(
    ctx: Context,
    phone: String,
    btn: android.widget.TextView? = null,
    setMsg: (String) -> Unit = {},
    cb: (ok: Boolean, msg: String) -> Unit
) {
    btn?.isEnabled = false
    setMsg("安全验证中…")
    val cap = NeteaseCaptcha(ctx)
    cap.verify(
        onResult = { validate ->
            setMsg("验证码发送中…")
            PanApi.sendPwdVcode(phone, validate) { ok, msg ->
                cap.release()
                if (ok) {
                    setMsg("验证码已发送，请注意查收")
                    startSmsCountdown(btn, 60)
                } else {
                    setMsg(msg)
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