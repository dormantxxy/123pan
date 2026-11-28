# -*- coding: utf-8 -*-
import io, os, sys, shutil

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"

def patch(rel, old, new, count=1):
    p = os.path.join(ROOT, rel)
    with io.open(p, "r", encoding="utf-8") as f:
        s = f.read()
    n = s.count(old)
    if n != count:
        print("[FAIL] %s: expected %d, found %d" % (rel, count, n))
        print("---- snippet ----")
        print(old[:300])
        sys.exit(1)
    if not os.path.exists(p + ".bak"):
        shutil.copyfile(p, p + ".bak")
    s = s.replace(old, new, count)
    with io.open(p, "w", encoding="utf-8", newline="") as f:
        f.write(s)
    print("[OK] %s" % rel)

# ============ 1. PageActivity 头部：标题绝对居中 ============
old_head = """        // ---- 头部（.rc-head 等价：白底 + 1px 分隔线）----
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
            // 沉浸：头部绘制到状态栏下，内容加状态栏高度内边距（不被遮挡）
            setPadding(dp(8f), statusBarH, dp(12f), 0)
        }
        val back = TextView(this).apply {
            text = "‹"
            gravity = Gravity.CENTER
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 26f * d)
            setPadding(0, 0, 0, dp(3f))
            isClickable = true
            setOnClickListener { finish() }
        }
        head.addView(back, LinearLayout.LayoutParams(dp(40f), dp(52f)))

        val titleView = TextView(this).apply {
            text = title()
            gravity = Gravity.CENTER
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        head.addView(titleView, LinearLayout.LayoutParams(0, dp(52f), 1f))

        headerRight = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(headerRight, LinearLayout.LayoutParams(WRAP, dp(52f)))
        root.addView(head, LinearLayout.LayoutParams(MATCH, WRAP))"""

new_head = """        // ---- 头部（.rc-head 等价：白底 + 1px 分隔线）----
        // 用户要求：标题在整个顶栏内绝对居中（不受返回键 / 右侧按钮宽度影响）
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
            // 沉浸：头部绘制到状态栏下，内容加状态栏高度内边距（不被遮挡）
            setPadding(0, statusBarH, 0, 0)
        }
        val headBar = FrameLayout(this)
        val back = TextView(this).apply {
            text = "‹"
            gravity = Gravity.CENTER
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 26f * d)
            setPadding(0, 0, 0, dp(3f))
            isClickable = true
            setOnClickListener { finish() }
        }
        headBar.addView(back, FrameLayout.LayoutParams(dp(40f), MATCH).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            leftMargin = dp(6f)
        })

        val titleView = TextView(this).apply {
            text = title()
            gravity = Gravity.CENTER
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        headBar.addView(titleView, FrameLayout.LayoutParams(WRAP, MATCH).apply {
            gravity = Gravity.CENTER
        })

        headerRight = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headBar.addView(headerRight, FrameLayout.LayoutParams(WRAP, MATCH).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            rightMargin = dp(12f)
        })
        head.addView(headBar, LinearLayout.LayoutParams(MATCH, dp(52f)))
        root.addView(head, LinearLayout.LayoutParams(MATCH, WRAP))"""

patch("app/src/main/java/com/pan/mobile/ui/PageActivity.kt", old_head, new_head)

# ============ 2. PageActivity.coverRow：把「获取验证码」按钮引用交出去（倒计时用） ============
old = """    /** cover 表单行：左标签 + 右输入框[+获取验证码按钮]（原版 .mine-row：padding 14 16） */
    protected fun coverRow(label: String, et: EditText, onSend: (() -> Unit)?): LinearLayout {"""
new = """    /** cover 表单行：左标签 + 右输入框[+获取验证码按钮]（原版 .mine-row：padding 14 16） */
    protected fun coverRow(
        label: String,
        et: EditText,
        onSend: (() -> Unit)?,
        sendBtnRef: ((TextView) -> Unit)? = null
    ): LinearLayout {"""
patch("app/src/main/java/com/pan/mobile/ui/PageActivity.kt", old, new)

old = """        if (onSend != null) {
            r.addView(TextView(this).apply {
                text = "获取验证码"
                gravity = Gravity.CENTER
                setTextColor(0xFF2B6DE8.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
                setPadding(dp(10f), 0, dp(10f), 0)
                isClickable = true
                setOnClickListener { onSend() }
            }, LinearLayout.LayoutParams(WRAP, dp(46f)))
        }"""
new = """        if (onSend != null) {
            val sendBtn = TextView(this).apply {
                text = "获取验证码"
                gravity = Gravity.CENTER
                setTextColor(0xFF2B6DE8.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
                setPadding(dp(10f), 0, dp(10f), 0)
                isClickable = true
                setOnClickListener { onSend() }
            }
            sendBtnRef?.invoke(sendBtn)
            r.addView(sendBtn, LinearLayout.LayoutParams(WRAP, dp(46f)))
        }"""
patch("app/src/main/java/com/pan/mobile/ui/PageActivity.kt", old, new)

# ============ 3. TopBar：row 改 FrameLayout ============
old = """        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        root.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))"""
new = """        val row = FrameLayout(ctx)
        root.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))"""
patch("app/src/main/java/com/pan/mobile/ui/TopBar.kt", old, new)

# ============ 4. TopBar.applyMode：标题绝对居中 ============
old = """    private fun applyMode() {
        val row = root.getChildAt(0) as LinearLayout
        row.removeAllViews()
        if (mode == 0) {
            // #topbar.search-mode：padding 8px 15px 4px；实色白底；无下边框；搜索页底部圆角
            // 沉浸：顶栏绘制到状态栏下，内容加状态栏高度内边距（不被遮挡）
            root.setBackgroundColor(0xFFFFFFFF.toInt())
            root.setPadding(dp(15f), dp(8f) + statusBarH, dp(15f), dp(4f))
            row.gravity = Gravity.CENTER_VERTICAL
            row.addView(searchBar, LinearLayout.LayoutParams(MATCH, dp(44f)))
        } else {
            // #topbar：#header-height 52px；rgba(255,255,255,.92)；padding 0 20px
            root.setBackgroundColor(0xEBFFFFFF.toInt())
            root.setPadding(dp(20f), statusBarH, dp(20f), 0)
            row.gravity = Gravity.CENTER
            // 标题左右各一个 weight-1 占位，保证标题严格居中（.center-title justify-content:center）
            row.addView(View(ctx), LinearLayout.LayoutParams(0, dp(52f), 1f))
            val lp = LinearLayout.LayoutParams(WRAP, dp(52f))
            row.addView(titleView, lp)
            row.addView(View(ctx), LinearLayout.LayoutParams(0, dp(52f), 1f))
            // 右侧动作绝对贴 right（原版 #top-actions position:absolute; right:14px）
            row.addView(actionsBox, LinearLayout.LayoutParams(WRAP, dp(52f)))
        }"""
new = """    private fun applyMode() {
        val row = root.getChildAt(0) as FrameLayout
        row.removeAllViews()
        if (mode == 0) {
            // #topbar.search-mode：padding 8px 15px 4px；实色白底；无下边框；搜索页底部圆角
            // 沉浸：顶栏绘制到状态栏下，内容加状态栏高度内边距（不被遮挡）
            root.setBackgroundColor(0xFFFFFFFF.toInt())
            root.setPadding(dp(15f), dp(8f) + statusBarH, dp(15f), dp(4f))
            row.addView(searchBar, FrameLayout.LayoutParams(MATCH, dp(44f)))
        } else {
            // #topbar：#header-height 52px；rgba(255,255,255,.92)
            root.setBackgroundColor(0xEBFFFFFF.toInt())
            root.setPadding(0, statusBarH, 0, 0)
            // 标题绝对居中（原版 #topbar.center-title justify-content:center）
            row.addView(titleView, FrameLayout.LayoutParams(WRAP, dp(52f)).apply {
                gravity = Gravity.CENTER
            })
            // 右侧动作绝对贴 right（原版 #top-actions position:absolute; right:14px）
            row.addView(actionsBox, FrameLayout.LayoutParams(WRAP, dp(52f)).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                rightMargin = dp(14f)
            })
        }"""
patch("app/src/main/java/com/pan/mobile/ui/TopBar.kt", old, new)

# ============ 5. AliyunCaptcha.requestSmsCode：阶段提示 + 60s 倒计时 ============
old = """/**
 * 各二级页「发短信验证码」统一入口 —— 1:1 原版 extRequestSmsCode：
 *   先阿里云无痕验证拿凭证，再 get_vCodeV2（带 captcha）发码。
 *   operation：2=登录 4=更换手机 6=退出设备 12=绑定主设备 13=注销。
 */
fun requestSmsCode(
    ctx: Context,
    phone: String,
    operation: Int,
    cb: (ok: Boolean, msg: String) -> Unit
) {
    val cap = AliyunCaptcha(ctx)
    cap.verify(
        onResult = { captcha ->
            PanApi.sendVcodeWithCaptcha(phone, operation, captcha) { ok, msg ->
                cap.release()
                cb(ok, msg)
            }
        },
        onError = { msg ->
            cap.release()
            cb(false, msg)
        }
    )
}"""
new = """/**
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
}"""
patch("app/src/main/java/com/pan/mobile/ui/AliyunCaptcha.kt", old, new)

# ============ 6. NeteaseCaptcha.requestPwdVcode：阶段提示 + 60s 倒计时 ============
old = """/**
 * 设置密码「发短信验证码」入口 —— 原版 doPwdGetCode：网易易盾验证拿 validate，
 * 再走官方 get_vcode（android 头，body 带 validate）发码。
 */
fun requestPwdVcode(
    ctx: Context,
    phone: String,
    cb: (ok: Boolean, msg: String) -> Unit
) {
    val cap = NeteaseCaptcha(ctx)
    cap.verify(
        onResult = { validate ->
            PanApi.sendPwdVcode(phone, validate) { ok, msg ->
                cap.release()
                cb(ok, msg)
            }
        },
        onError = { msg ->
            cap.release()
            cb(false, msg)
        }
    )
}"""
new = """/**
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
}"""
patch("app/src/main/java/com/pan/mobile/ui/NeteaseCaptcha.kt", old, new)

print("ALL OK")
