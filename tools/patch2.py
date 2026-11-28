# -*- coding: utf-8 -*-
import io, os, sys, shutil

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"

def read(rel):
    with io.open(os.path.join(ROOT, rel), "r", encoding="utf-8") as f:
        return f.read()

def write(rel, s):
    p = os.path.join(ROOT, rel)
    if not os.path.exists(p + ".bak"):
        shutil.copyfile(p, p + ".bak")
    with io.open(p, "w", encoding="utf-8", newline="") as f:
        f.write(s)
    print("[OK] " + rel)

def patch(rel, old, new, count=1):
    s = read(rel)
    n = s.count(old)
    if n != count:
        print("[FAIL] %s: expected %d, found %d" % (rel, count, n))
        print("---- snippet ----")
        print(old[:400])
        sys.exit(1)
    s = s.replace(old, new, count)
    write(rel, s)

MINE = "app/src/main/java/com/pan/mobile/ui/PagesMine.kt"
MORE = "app/src/main/java/com/pan/mobile/ui/PagesMore.kt"

# ============ 1. PagesMine: 删除旧 DeviceActivity 类（迁至 DevicePages.kt） ============
s = read(MINE)
start_mark = "/**\n * 设备管理 —— 对应原版 #page-device"
end_mark = "/**\n * VIP —— 对应原版 #page-vip"
a = s.find(start_mark)
b = s.find(end_mark)
if a < 0 or b < 0 or b <= a:
    print("[FAIL] DeviceActivity boundaries: a=%d b=%d" % (a, b))
    sys.exit(1)
s = s[:a] + s[b:]
write(MINE, s)
print("[OK] DeviceActivity removed from PagesMine.kt")

# ============ 2. PagesMine: 重写 LogoffActivity ============
s = read(MINE)
start_mark = "/**\n * 注销账号 —— 对应原版 #page-logoff"
end_mark = "/**\n * 消息中心 —— 对应原版 #page-notice"
a = s.find(start_mark)
b = s.find(end_mark)
if a < 0 or b < 0 or b <= a:
    print("[FAIL] LogoffActivity boundaries: a=%d b=%d" % (a, b))
    sys.exit(1)

new_logoff = '''/**
 * 注销账号 —— 对应原版 #page-logoff / doLogoffGetCode / doLogoffConfirm
 * 布局：重要提示卡（红色标题 + 3 条说明）+ 校验身份卡（手机号 / 验证码+获取验证码）+ 红色确认注销按钮 + msg
 */
class LogoffActivity : PageActivity() {

    override fun title(): String = "注销账号"

    private lateinit var phoneEt: EditText
    private lateinit var codeEt: EditText
    private lateinit var msg: TextView
    private lateinit var sendBtn: TextView

    override fun buildContent(container: LinearLayout) {
        // 重要提示卡（原版 .mine-card-box + card-inner-title color:#E5484D）
        val tipCard = card()
        tipCard.addView(TextView(this).apply {
            text = "注销账号重要提示"
            setTextColor(0xFFE5484D.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * d)
            setPadding(dp(16f), dp(14f), dp(16f), 0)
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        tipCard.addView(TextView(this).apply {
            text = "1.注销账号后，您的云盘内文件将全部清空，并且将无法使用原账号密码登录。\\n" +
                "2.注销账号后，您的分享链接将全部失效，导致无法转存之前分享的文件。\\n" +
                "3.注销账号后，此账号内的123云盘资产和权益都要被清除，包括但不限于VIP权益，容量购买，积分，存储的文件等。"
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setLineSpacing(dp(6f).toFloat(), 1f)
            setPadding(dp(16f), dp(8f), dp(16f), dp(14f))
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        container.addView(tipCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12f) })

        // 校验身份卡
        val formCard = card()
        formCard.addView(TextView(this).apply {
            text = "校验身份"
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * d)
            setPadding(dp(16f), dp(14f), dp(16f), 0)
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        phoneEt = coverInput("请输入绑定的手机号", phone = true)
        formCard.addView(coverRow("手机号", phoneEt, null), LinearLayout.LayoutParams(MATCH, WRAP))
        codeEt = coverInput("短信验证码", phone = true)
        formCard.addView(coverRow("验证码", codeEt, { sendCode() }, { sendBtn = it }),
            LinearLayout.LayoutParams(MATCH, WRAP))
        container.addView(formCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12f) })

        // 确认注销（原版红色按钮）
        val confirmBtn = TextView(this).apply {
            text = "确认注销"
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = GradientDrawable().apply {
                setColor(0xFFE5484D.toInt())
                cornerRadius = dp(10f).toFloat()
            }
            isClickable = true
            setOnClickListener { confirm() }
        }
        container.addView(confirmBtn, LinearLayout.LayoutParams(MATCH, dp(48f)))

        msg = TextView(this).apply {
            setTextColor(0xFF6B7A8F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setLineSpacing(dp(6f).toFloat(), 1f)
        }
        container.addView(msg, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12f) })

        // 原版 openLogoffPage：先填 pfinfo.phone，再 fillPhoneFromServer
        val u = Session.user
        if (u.length == 11 && u.startsWith("1")) phoneEt.setText(u)
        else PanApi.userInfo { data ->
            if (isFinishing) return@userInfo
            val pp = data?.optString("Passport", data?.optString("passport", "") ?: "") ?: ""
            if (pp.isNotEmpty() && phoneEt.text.isEmpty()) phoneEt.setText(pp)
        }
    }

    private fun sendCode() {
        val ph = phoneEt.text.toString().trim()
        if (!Regex("^1\\\\d{10}$").matches(ph)) {
            msg.text = "请输入正确的11位手机号"
            toast("请输入正确的手机号")
            return
        }
        if (!sendBtn.isEnabled) return
        requestSmsCode(this, ph, 13, sendBtn, { t -> msg.text = t }) { _, _ -> }
    }

    private fun confirm() {
        val ph = phoneEt.text.toString().trim()
        val code = codeEt.text.toString().trim()
        if (!Regex("^1\\\\d{10}$").matches(ph)) { toast("请输入绑定的手机号"); return }
        if (code.isEmpty()) { toast("请输入验证码"); return }
        Dialogs.confirm(this, "注销后账号将永久删除且无法恢复，确认注销？", danger = true, okText = "确认注销") {
            PanApi.logoffConfirm(ph, code) { ok, text ->
                if (isFinishing) return@logoffConfirm
                if (ok) {
                    toast("注销成功")
                    Session.clear()
                    val i = Intent(this, com.pan.mobile.LoginActivity::class.java)
                    i.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    startActivity(i)
                    finish()
                } else {
                    msg.text = "注销失败：" + text
                    toast("注销失败")
                }
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}

'''
s = s[:a] + new_logoff + s[b:]
write(MINE, s)
print("[OK] LogoffActivity rewritten")

# ============ 3. ChangePhoneActivity：发码按钮 + 倒计时 + 提示 ============
patch(MINE,
'''        card.addView(coverRow("新手机验证码", codeEt) {
            val ph = newEt.text.toString().trim()
            if (ph.length != 11) { toast("请输入正确的新手机号"); return@coverRow }
            requestSmsCode(this, ph, 4) { ok, t -> toast(t) }
        }, LinearLayout.LayoutParams(MATCH, WRAP))''',
'''        card.addView(coverRow("新手机验证码", codeEt, {
            val ph = newEt.text.toString().trim()
            if (ph.length != 11) { toast("请输入正确的新手机号"); return@coverRow }
            requestSmsCode(this, ph, 4, codeSendBtn, { t -> msg.text = t }) { _, _ -> }
        }, { codeSendBtn = it }), LinearLayout.LayoutParams(MATCH, WRAP))''')

patch(MINE,
'''    private lateinit var newEt: EditText
    private lateinit var codeEt: EditText
    private lateinit var msg: TextView
    private lateinit var saveBtn: TextView''',
'''    private lateinit var newEt: EditText
    private lateinit var codeEt: EditText
    private lateinit var msg: TextView
    private lateinit var saveBtn: TextView
    private lateinit var codeSendBtn: TextView''')

patch(MINE,
'''        PanApi.modifyPassport(ph, code) { ok, m ->
            if (isFinishing) return@modifyPassport
            saveBtn.isEnabled = true; saveBtn.alpha = 1f
            toast(m)
            if (ok) finish()
        }''',
'''        PanApi.modifyPassport(ph, code) { ok, m ->
            if (isFinishing) return@modifyPassport
            saveBtn.isEnabled = true; saveBtn.alpha = 1f
            if (ok) {
                toast("手机号码更改成功")
                finish()
            } else {
                toast("更换失败")
                msg.text = "更换失败：" + m
            }
        }''')

# ============ 4. ChangePwdActivity：发码按钮 + 倒计时 + 校验/提示 ============
patch(MINE,
'''        card.addView(coverRow("短信验证码", codeEt) {
            val ph = phoneEt.text.toString().trim()
            if (ph.length != 11) { toast("请输入正确的11位手机号"); return@coverRow }
            requestPwdVcode(this, ph) { ok, t -> toast(t) }
        }, LinearLayout.LayoutParams(MATCH, WRAP))''',
'''        card.addView(coverRow("短信验证码", codeEt, {
            val ph = phoneEt.text.toString().trim()
            if (ph.length != 11) { toast("请输入正确的11位手机号"); return@coverRow }
            requestPwdVcode(this, ph, codeSendBtn, { t -> msg.text = t }) { _, _ -> }
        }, { codeSendBtn = it }), LinearLayout.LayoutParams(MATCH, WRAP))''')

patch(MINE,
'''    private lateinit var phoneEt: EditText
    private lateinit var codeEt: EditText
    private lateinit var p1Et: EditText
    private lateinit var p2Et: EditText
    private lateinit var msg: TextView
    private lateinit var saveBtn: TextView''',
'''    private lateinit var phoneEt: EditText
    private lateinit var codeEt: EditText
    private lateinit var p1Et: EditText
    private lateinit var p2Et: EditText
    private lateinit var msg: TextView
    private lateinit var saveBtn: TextView
    private lateinit var codeSendBtn: TextView''')

patch(MINE,
'''        when {
            ph.length != 11 -> toast("请输入正确的手机号")
            code.length < 4 -> toast("请输入验证码")
            p1.length < 6 -> toast("新密码至少 6 位")
            p1 != p2 -> toast("两次输入的密码不一致")
            else -> {
                saveBtn.isEnabled = false; saveBtn.alpha = 0.6f
                PanApi.forgetPwd(ph, code, p1, p2) { ok, m ->
                    if (isFinishing) return@forgetPwd
                    saveBtn.isEnabled = true; saveBtn.alpha = 1f
                    toast(m)
                    if (ok) finish()
                }
            }
        }''',
'''        when {
            ph.length != 11 -> toast("请输入正确的手机号")
            !Regex("^\\\\d{6}$").matches(code) -> toast("请输入6位短信验证码")
            p1.length < 6 -> toast("新密码至少 6 位")
            p1 != p2 -> toast("两次输入的密码不一致")
            else -> {
                saveBtn.isEnabled = false; saveBtn.alpha = 0.6f
                PanApi.forgetPwd(ph, code, p1, p2) { ok, m ->
                    if (isFinishing) return@forgetPwd
                    saveBtn.isEnabled = true; saveBtn.alpha = 1f
                    if (ok) {
                        toast("密码设置成功")
                        msg.text = "密码设置成功"
                        msg.postDelayed({ if (!isFinishing) finish() }, 800)
                    } else {
                        toast("设置失败")
                        msg.text = "设置失败：" + m
                    }
                }
            }
        }''')

# ============ 5. ChangeMailActivity：发码提示对齐原版 ============
patch(MINE,
'''    private fun doGetCode() {
        val mail = mailEt.text.toString().trim()
        if (mail.isEmpty()) { toast("请输入邮箱"); return }
        PanApi.mailCode(mail) { ok, t -> toast(t) }
    }''',
'''    private fun doGetCode() {
        val mail = mailEt.text.toString().trim()
        if (mail.isEmpty()) { toast("请输入邮箱"); return }
        PanApi.mailCode(mail) { ok, t ->
            if (isFinishing) return@mailCode
            if (ok) {
                toast("验证码已发送")
                msg.text = "验证码已发送至邮箱"
            } else {
                msg.text = t
            }
        }
    }''')

# ============ 6. MultiForm 弹窗统一 Bars.dialog（防状态栏黑条） ============
s = read(MINE)
old = '''        w?.setLayout(MATCH, WRAP)
        w?.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        d.show()'''
new = '''        w?.setLayout(MATCH, WRAP)
        w?.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        d.show()
        Bars.dialog(d)'''
n = s.count(old)
if n != 2:
    print("[FAIL] MultiForm Bars.dialog: expected 2, found %d" % n)
    sys.exit(1)
s = s.replace(old, new)
write(MINE, s)
print("[OK] MultiForm dialogs -> Bars.dialog")

# ============ 7. PagesMore.kt：登录记录提示行 + 内置图标 ============
patch(MORE,
'''import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView''',
'''import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView''')

patch(MORE,
'''    override fun buildContent(container: LinearLayout) {
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
        load()
    }''',
'''    override fun buildContent(container: LinearLayout) {
        // 原版 #page-history rc-tip
        container.addView(TextView(this).apply {
            text = "以下是您最近3个月的登录记录，若存在异常登录记录，请尽快修改密码。"
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
            setLineSpacing(dp(6f).toFloat(), 1f)
            setPadding(0, 0, 0, dp(12f))
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
        load()
    }''')

patch(MORE,
'''    /** 原版设备类型 → 标签 + 图标（.li-icon 36×36 radius10 灰底） */
    private fun kind(raw: String): Pair<String, String> {
        val s = raw.lowercase()
        return when {
            s.contains("web") || s.contains("browser") || s.contains("chrome") ||
                s.contains("safari") || s.contains("edge") || s.contains("h5") ||
                s.contains("网页") || s.contains("浏览器") -> "网页" to "🌐"
            s.contains("pc") || s.contains("windows") || s.contains("linux") ||
                s.contains("desktop") || s.contains("电脑") || s.contains("桌面") -> "电脑" to "💻"
            s.contains("phone") || s.contains("iphone") || s.contains("android") ||
                s.contains("ios") || s.contains("mobile") || s.contains("手机") ||
                s.contains("平板") -> "手机" to "📱"
            else -> "未知设备" to "❓"
        }
    }''',
'''    /** 原版设备类型 → 标签 + 内置图标（.li-icon 36×36 radius10 灰底） */
    private fun kind(raw: String): Pair<String, Int> {
        val s = raw.lowercase()
        return when {
            s.contains("web") || s.contains("browser") || s.contains("chrome") ||
                s.contains("safari") || s.contains("edge") || s.contains("firefox") ||
                s.contains("h5") || s.contains("html") || s.contains("网页") ||
                s.contains("浏览器") || s.contains("小程序") || s.contains("mini") ->
                "网页" to R.drawable.ic_dev_web
            s.contains("pc") || s.contains("windows") || s.contains("macos") || s.contains("win") ||
                s.contains("linux") || s.contains("desktop") || s.contains("computer") ||
                s.contains("电脑") || s.contains("桌面") -> "电脑" to R.drawable.ic_dev_pc
            s.contains("phone") || s.contains("iphone") || s.contains("android") ||
                s.contains("ios") || s.contains("ipad") || s.contains("mobile") ||
                s.contains("app") || s.contains("手机") || s.contains("平板") -> "手机" to R.drawable.ic_dev_phone
            else -> "未知设备" to R.drawable.ic_dev_unknown
        }
    }''')

patch(MORE,
'''        val icon = TextView(this).apply {
            text = k.second
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f * d)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10f).toFloat()
                setColor(0x1A7F7F7F)
            }
        }
        top.addView(icon, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { rightMargin = dp(10f) })''',
'''        val iconWrap = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10f).toFloat()
                setColor(0x1A7F7F7F)
            }
        }
        iconWrap.addView(ImageView(this).apply {
            setImageResource(k.second)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, FrameLayout.LayoutParams(dp(20f), dp(20f), Gravity.CENTER))
        top.addView(iconWrap, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { rightMargin = dp(10f) })''')

# ============ 8. AndroidManifest 注册 MainDeviceActivity ============
patch("app/src/main/AndroidManifest.xml",
'''        <activity android:name="com.pan.mobile.ui.DeviceActivity" android:exported="false" />''',
'''        <activity android:name="com.pan.mobile.ui.DeviceActivity" android:exported="false" />
        <activity android:name="com.pan.mobile.ui.MainDeviceActivity" android:exported="false" />''')

print("ALL OK")
