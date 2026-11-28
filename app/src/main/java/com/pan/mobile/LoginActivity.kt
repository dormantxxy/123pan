package com.pan.mobile

import android.content.Intent
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.pan.mobile.net.Accounts
import com.pan.mobile.net.Api
import com.pan.mobile.net.ApiClient
import com.pan.mobile.net.Session
import com.pan.mobile.net.PanApi
import com.pan.mobile.ui.AliyunCaptcha
import org.json.JSONObject
import kotlin.math.min

/**
 * 登录页 —— 1:1 复刻原版 WebView 的 #page-login（样式取自 assets/style.css）。
 *
 * 协议（搬自 app.js）：
 *   账号密码登录：POST sign_in {type:1, passport, password}
 *   短信验证码登录：POST sign_in {type:3, passport, vcode}
 *   发码：POST https://user.123pan.cn/api/user/get_vcode {passport, operation, step, event, ...}
 */
class LoginActivity : AppCompatActivity() {

    private val D get() = resources.displayMetrics.density
    private fun dp(v: Int) = (v * D + 0.5f).toInt()

    private val cPrimary = 0xFF4F7CFF.toInt()
    private val cPrimary2 = 0xFF6C5CE7.toInt()
    private val cText = 0xFF1A2332.toInt()
    private val cTextSecondary = 0xFF6B7A8F.toInt()
    private val cTextMuted = 0xFF9AA8BB.toInt()
    private val cSurfaceSecondary = 0xFFF6F8FC.toInt()
    private val cBorder = 0xFFE8ECF3.toInt()
    private val cError = 0xFFE74C5E.toInt()

    private lateinit var pwdPanel: View
    private lateinit var smsPanel: View
    private lateinit var tabPwd: TextView
    private lateinit var tabSms: TextView
    private lateinit var pwdMsg: TextView
    private lateinit var smsMsg: TextView
    private lateinit var userEd: EditText
    private lateinit var passEd: EditText
    private lateinit var loginBtn: TextView
    private lateinit var phoneEd: EditText
    private lateinit var codeEd: EditText
    private lateinit var sendBtn: TextView

    private val smsHandler = Handler(Looper.getMainLooper())
    private var smsLeft = 0
    private val smsTick = object : Runnable {
        override fun run() {
            if (smsLeft <= 0) {
                sendBtn.isEnabled = true
                sendBtn.alpha = 1f
                sendBtn.text = "获取验证码"
                return
            }
            sendBtn.text = smsLeft.toString() + "s后重发"
            smsLeft--
            smsHandler.postDelayed(this, 1000)
        }
    }
    private val captchaHelper by lazy { AliyunCaptcha(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Session.init(this)
        setContentView(buildUi())
        try {
            window.statusBarColor = 0xFFFFFFFF.toInt()
            var f = window.decorView.systemUiVisibility
            f = f or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            window.decorView.systemUiVisibility = f
        } catch (ig: Throwable) {
            // 忽略
        }
        selectTab(true)
    }

    private fun roundRect(fill: Int, radius: Float, strokePx: Int = 0, strokeColor: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radius
            if (strokePx > 0) setStroke(strokePx, strokeColor)
        }

    private fun gradientRect(radius: Float): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(cPrimary, cPrimary2)).apply {
            cornerRadius = radius
        }

    private fun pressScale(v: View, to: Float = 0.97f) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> view.animate().scaleX(to).scaleY(to).setDuration(90).start()
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> view.animate().scaleX(1f).scaleY(1f).setDuration(90).start()
            }
            false
        }
    }

    private fun label(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(12).toFloat())
        setTextColor(cTextSecondary)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private fun input(hint: String, pwd: Boolean = false, phone: Boolean = false): EditText =
        EditText(this).apply {
            this.hint = hint
            setHintTextColor(cTextMuted)
            setTextColor(cText)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(15).toFloat())
            background = roundRect(cSurfaceSecondary, dp(10).toFloat(), dp(2), cBorder)
            setPadding(dp(16), 0, dp(16), 0)
            isSingleLine = true
            if (pwd) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            if (phone) inputType = InputType.TYPE_CLASS_PHONE
            typeface = Typeface.DEFAULT
        }

    private fun primaryButton(text: String): TextView = TextView(this).apply {
        this.text = text
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(16).toFloat())
        setTextColor(0xFFFFFFFF.toInt())
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        background = gradientRect(dp(10).toFloat())
        isClickable = true
        pressScale(this)
    }

    private fun panel(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundRect(0xFFFFFFFF.toInt(), dp(20).toFloat(), dp(1), 0x0F4F7CFF)
        setPadding(dp(24), dp(28), dp(24), dp(24))
    }

    private fun buildUi(): View {
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels

        val root = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFFFFFFFF.toInt(), 0xFFF0F4FF.toInt())
            )
        }

        val scroll = ScrollView(this).apply { isFillViewport = true }
        root.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(col, FrameLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT))

        val side = dp(24)
        val wrapW = min(dp(360), screenW - side * 2)
        val lpCol = FrameLayout.LayoutParams(wrapW, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = min((screenH * 0.10f).toInt(), dp(76))
            bottomMargin = dp(24)
        }
        col.layoutParams = lpCol

        val logo = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val logo1 = TextView(this).apply {
            text = "123"
            setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(30).toFloat())
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = -0.017f
        }
        // 原版 .login-logo：123 为主色渐变（background-clip:text），云盘 span 为普通文字色
        logo1.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v.width > 0 && v.height > 0) {
                (v as TextView).paint.shader = LinearGradient(
                    0f, 0f, v.width.toFloat(), v.height.toFloat(),
                    cPrimary, cPrimary2, Shader.TileMode.CLAMP
                )
                v.invalidate()
            }
        }
        logo.addView(logo1, LinearLayout.LayoutParams(WRAP, WRAP))
        logo.addView(TextView(this).apply {
            text = "云盘"
            setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(30).toFloat())
            setTextColor(cText)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        col.addView(logo, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) })

        val sub = TextView(this).apply {
            text = "安全、快捷的云端存储"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(13).toFloat())
            setTextColor(cTextSecondary)
        }
        col.addView(sub, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(20) })

        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundRect(0x1F4F7CFF, dp(999).toFloat())
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        tabPwd = tabView("账号登录")
        tabSms = tabView("验证码登录")
        tabs.addView(tabPwd, LinearLayout.LayoutParams(0, WRAP, 1f))
        tabs.addView(tabSms, LinearLayout.LayoutParams(0, WRAP, 1f))
        col.addView(tabs, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(20) })
        tabPwd.setOnClickListener { selectTab(true) }
        tabSms.setOnClickListener { selectTab(false) }

        val p1 = panel()
        userEd = input("手机号 / 邮箱")
        passEd = input("请输入密码", pwd = true)
        p1.addView(label("账号"), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(5) })
        p1.addView(userEd, LinearLayout.LayoutParams(MATCH, dp(48)).apply { bottomMargin = dp(16) })
        p1.addView(label("密码"), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(5) })
        p1.addView(passEd, LinearLayout.LayoutParams(MATCH, dp(48)).apply { bottomMargin = dp(16) })
        loginBtn = primaryButton("登 录")
        p1.addView(loginBtn, LinearLayout.LayoutParams(MATCH, dp(48)))
        pwdMsg = msgView()
        p1.addView(pwdMsg, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) })
        pwdPanel = p1
        col.addView(p1, LinearLayout.LayoutParams(MATCH, WRAP))

        val p2 = panel()
        val rowPhone = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        phoneEd = input("请输入手机号", phone = true)
        sendBtn = TextView(this).apply {
            text = "获取验证码"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(14).toFloat())
            setTextColor(cPrimary)
            background = roundRect(0x00000000, dp(10).toFloat(), dp(2), cPrimary)
            setPadding(dp(16), 0, dp(16), 0)
            isClickable = true
            pressScale(this)
        }
        rowPhone.addView(phoneEd, LinearLayout.LayoutParams(0, dp(48), 1f))
        rowPhone.addView(sendBtn, LinearLayout.LayoutParams(WRAP, dp(48)).apply { leftMargin = dp(10) })
        codeEd = input("请输入验证码", phone = true)
        p2.addView(label("手机号"), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(5) })
        p2.addView(rowPhone, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(16) })
        p2.addView(label("验证码"), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(5) })
        p2.addView(codeEd, LinearLayout.LayoutParams(MATCH, dp(48)).apply { bottomMargin = dp(16) })
        val smsLoginBtn = primaryButton("登 录")
        p2.addView(smsLoginBtn, LinearLayout.LayoutParams(MATCH, dp(48)))
        smsMsg = msgView()
        p2.addView(smsMsg, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) })
        smsPanel = p2
        p2.visibility = View.GONE
        col.addView(p2, LinearLayout.LayoutParams(MATCH, WRAP))

        loginBtn.setOnClickListener { doLogin() }
        sendBtn.setOnClickListener { sendCode() }
        smsLoginBtn.setOnClickListener { doSmsLogin() }

        return root
    }

    private fun tabView(text: String): TextView = TextView(this).apply {
        this.text = text
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(14).toFloat())
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setPadding(0, dp(10), 0, dp(10))
        isClickable = true
    }

    private fun msgView(): TextView = TextView(this).apply {
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(12).toFloat())
        setTextColor(cTextSecondary)
    }

    private fun selectTab(pwd: Boolean) {
        pwdPanel.visibility = if (pwd) View.VISIBLE else View.GONE
        smsPanel.visibility = if (pwd) View.GONE else View.VISIBLE
        styleTab(tabPwd, pwd)
        styleTab(tabSms, !pwd)
    }

    private fun styleTab(t: TextView, active: Boolean) {
        if (active) {
            t.setTextColor(0xFFFFFFFF.toInt())
            t.background = gradientRect(dp(999).toFloat())
        } else {
            t.setTextColor(cTextSecondary)
            t.background = null
        }
    }

    private fun doLogin() {
        val u = userEd.text.toString().trim()
        val p = passEd.text.toString()
        if (u.isEmpty() || p.isEmpty()) {
            showMsg(pwdMsg, "请输入账号和密码", true)
            return
        }
        loginBtn.isEnabled = false
        loginBtn.alpha = 0.6f
        showMsg(pwdMsg, "登录中...", false)

        val body = JSONObject()
            .put("type", 1)
            .put("passport", u)
            .put("password", p)
            .toString()

        ApiClient.post(Api.signIn, body, false) { r ->
            loginBtn.isEnabled = true
            loginBtn.alpha = 1f
            val d = r.json()
            var tok = ""
            if (d != null) {
                val data = d.optJSONObject("data")
                if (data != null) {
                    tok = data.optString("token", "")
                    if (tok.isEmpty()) tok = data.optString("authorization", "")
                }
            }
            if (tok.startsWith("Bearer ")) tok = tok.substring(7)
            if (tok.isNotEmpty()) {
                if (addMode) {
                    Accounts.upsert(u, tok, p)
                    Toast.makeText(this, "账号已添加", Toast.LENGTH_SHORT).show()
                    finish()
                } else {
                    Session.save(tok, u, p)
                    startActivity(Intent(this, MainActivity::class.java))
                    finish()
                }
            } else {
                val m = d?.optString("message", "") ?: ""
                val code = d?.optInt("code", -1) ?: -1
                showMsg(
                    pwdMsg,
                    if (m.isNotEmpty()) m else "登录失败[code=$code]，请检查账号密码",
                    true
                )
            }
        }
    }

    private fun sendCode() {
        val ph = phoneEd.text.toString().trim()
        if (ph.length != 11 || !ph.startsWith("1")) {
            showMsg(smsMsg, "请输入正确的11位手机号", true)
            return
        }
        if (!sendBtn.isEnabled) return
        sendBtn.isEnabled = false
        sendBtn.alpha = 0.6f
        showMsg(smsMsg, "安全验证中…", false)
        captchaHelper.verify(
            onResult = { validate ->
                showMsg(smsMsg, "验证码发送中…", false)
                PanApi.sendVcodeWithCaptcha(ph, 2, validate) { ok, msg ->
                    if (ok) {
                        showMsg(smsMsg, "验证码已发送，请注意查收", false)
                        smsLeft = 60
                        smsTick.run()
                    } else {
                        showMsg(smsMsg, "发码失败：" + msg, true)
                        sendBtn.isEnabled = true
                        sendBtn.alpha = 1f
                    }
                }
            },
            onError = { m ->
                showMsg(smsMsg, m, true)
                sendBtn.isEnabled = true
                sendBtn.alpha = 1f
            }
        )
    }

    private fun doSmsLogin() {
        val ph = phoneEd.text.toString().trim()
        val code = codeEd.text.toString().trim()
        if (ph.length != 11 || !ph.startsWith("1")) {
            showMsg(smsMsg, "请输入正确的11位手机号", true)
            return
        }
        if (code.length < 4) {
            showMsg(smsMsg, "请输入验证码", true)
            return
        }
        showMsg(smsMsg, "登录中…", false)
        val body = JSONObject().put("type", 3).put("passport", ph).put("vcode", code).toString()
        ApiClient.post(Api.signIn, body, false) { r ->
            val d = r.json()
            var tok = ""
            d?.optJSONObject("data")?.let { data ->
                tok = data.optString("token", "")
                if (tok.isEmpty()) tok = data.optString("authorization", "")
            }
            if (tok.startsWith("Bearer ")) tok = tok.substring(7)
            if (tok.isNotEmpty()) {
                if (addMode) {
                    Accounts.upsert(ph, tok, "")
                    Toast.makeText(this, "账号已添加", Toast.LENGTH_SHORT).show()
                    finish()
                } else {
                    Session.save(tok, ph, "")
                    startActivity(Intent(this, MainActivity::class.java))
                    finish()
                }
            } else {
                val m = d?.optString("message", "") ?: ""
                showMsg(smsMsg, if (m.isNotEmpty()) m else "验证码登录失败，请检查验证码", true)
            }
        }
    }

    private fun showMsg(tv: TextView, s: String, error: Boolean) {
        tv.setTextColor(if (error) cError else cTextSecondary)
        tv.text = s
    }

    override fun onDestroy() {
        super.onDestroy()
        smsHandler.removeCallbacksAndMessages(null)
        captchaHelper.release()
    }

    companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

        /** 添加账号模式：登录成功后只入账号列表并返回，不切换当前账号 */
        const val EXTRA_ADD = "add"
    }

    private val addMode: Boolean get() = intent?.getBooleanExtra(EXTRA_ADD, false) ?: false
}