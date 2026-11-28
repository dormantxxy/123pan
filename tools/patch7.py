# -*- coding: utf-8 -*-
import io, os, sys, shutil

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"

def read(rel):
    return io.open(os.path.join(ROOT, rel), "r", encoding="utf-8").read()

def write(rel, s):
    p = os.path.join(ROOT, rel)
    if not os.path.exists(p + ".bak2"):
        shutil.copyfile(p, p + ".bak2")
    io.open(p, "w", encoding="utf-8", newline="").write(s)
    print("[OK] " + rel)

def patch(rel, old, new, count=1):
    s = read(rel)
    n = s.count(old)
    if n == 0 and s.count(new) >= 1:
        print("[SKIP] " + rel + " (already applied)")
        return
    if n != count:
        print("[FAIL] %s: expected %d, found %d" % (rel, count, n))
        print(old[:400])
        sys.exit(1)
    write(rel, s.replace(old, new, count))

DEV = "app/src/main/java/com/pan/mobile/ui/DevicePages.kt"
PAGE = "app/src/main/java/com/pan/mobile/ui/PageActivity.kt"
PANAPI = "app/src/main/java/com/pan/mobile/net/PanApi.kt"
MINE = "app/src/main/java/com/pan/mobile/ui/PagesMine.kt"

# ============ 1. MainDeviceActivity 崩溃修复：ScrollView child 必须用 FrameLayout.LayoutParams ============
patch(DEV,
'''        (container.parent as? android.widget.ScrollView)?.isFillViewport = true
        container.layoutParams = LinearLayout.LayoutParams(MATCH, MATCH)''',
'''        (container.parent as? android.widget.ScrollView)?.isFillViewport = true
        container.layoutParams = FrameLayout.LayoutParams(MATCH, MATCH)''')

# ============ 2. PageActivity 补 Session.init（二级页单独恢复时） ============
patch(PAGE,
'''    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStatusBar()''',
'''    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 二级页可能被系统单独恢复（Activity 栈重建）→ 确保 Session 已初始化
        com.pan.mobile.net.Session.init(this)
        setStatusBar()''')

# ============ 3. PanApi.sendVcodeWithCaptcha 完整重写（op=6 专用 legacy 通道 + V2 通道 + buildVcodeCands 兜底） ============
s = read(PANAPI)
start = s.find("    /**\n     * 短信验证码发码 —— 1:1 移植原版 extVcodeSendWithCaptcha：")
end = s.rfind("}\n")  # object 结尾
if start < 0 or end <= start:
    print("[FAIL] sendVcodeWithCaptcha boundaries: start=%d end=%d" % (start, end))
    sys.exit(1)
new_funcs = '''    /**
     * 短信验证码发码 —— 1:1 移植原版 extVcodeSendWithCaptcha / sendVcodeLegacy / buildVcodeCands：
     *   · operation=6（踢设备）：固定走 get_vcode + traceless 通道（3 host × 4 body），不发 V2；
     *   · 其它 operation：先 get_vCodeV2（platform h5 + 阿里云无痕 captcha），失败后走
     *     buildVcodeCands（3 host × ops × 3 参数名 passport/phoneNo/mobile）直连兜底。
     */
    fun sendVcodeWithCaptcha(
        phone: String,
        operation: Int,
        captcha: String,
        cb: (ok: Boolean, msg: String) -> Unit
    ) {
        if (operation == 6) {
            sendVcodeLegacy(phone, operation, captcha, true, cb)
            return
        }
        var lastMsg = ""
        fun onOk() = cb(true, "验证码已发送，请注意查收")
        fun onFail(m: String) = cb(false, if (m.isNotEmpty()) m else lastMsg.ifEmpty { "请稍后重试" })

        fun legacyFallback() {
            val cands = buildVcodeCands(phone, listOf(operation, null, 4))
            var ci = 0
            fun nextC() {
                if (ci >= cands.size) { onFail(""); return }
                val c = cands[ci++]
                ApiClient.postH5(c.first, c.second, true) { r ->
                    val d = r.json()
                    val code = d?.optInt("code", -1) ?: -1
                    if (d != null && (code == 0 || code == 200)) {
                        val tl = d.optJSONObject("data")?.optJSONObject("traceless")
                        if (tl != null && tl.optInt("code", -1) != 0 && tl.optInt("code", -1) != 200) {
                            lastMsg = "需要安全验证，请稍后重试"
                            nextC()
                        } else onOk()
                    } else {
                        val m = d?.optString("message", "") ?: ""
                        if (m.isNotEmpty() && lastMsg.isEmpty()) lastMsg = m
                        nextC()
                    }
                }
            }
            nextC()
        }

        val body = JSONObject()
            .put("operation", operation).put("passport", phone)
            .put("platformAttr", "web").put("captcha", captcha)
            .put("sceneId", "nqiwjmw1")
        ApiClient.postH5("https://api.123278.com/b/api/user/get_vCodeV2", body.toString(), true) { r ->
            val d = r.json()
            val c = d?.optInt("code", -1) ?: -1
            if (d != null && (c == 0 || c == 200)) { onOk(); return@postH5 }
            val m = d?.optString("message", "") ?: ""
            if (m.isNotEmpty()) {
                if (c != -1 && c != 0 && c != 200) { onFail(m); return@postH5 }
                lastMsg = m
            }
            legacyFallback()
        }
    }

    /** 原版 sendVcodeLegacy：get_vcode + traceless（实测适合 operation=6 踢设备），3 host × 4 body */
    private fun sendVcodeLegacy(
        phone: String,
        operation: Int,
        captcha: String,
        onlySelf: Boolean,
        cb: (ok: Boolean, msg: String) -> Unit
    ) {
        val urls = listOf(
            "https://user.123pan.cn/api/user/get_vcode",
            "https://api.123278.com/api/user/get_vcode",
            "https://api.123pan.cn/api/user/get_vcode"
        )
        val bodies = listOf(
            JSONObject().put("passport", phone).put("operation", operation).put("step", 1)
                .put("event", 2).put("operateType", 0).put("aliVersion", 2).put("traceless", captcha),
            JSONObject().put("passport", phone).put("operation", 2).put("step", 1)
                .put("event", 2).put("operateType", 0).put("aliVersion", 2).put("traceless", captcha),
            JSONObject().put("passport", phone).put("operation", operation).put("step", 1)
                .put("event", 2).put("traceless", captcha),
            JSONObject().put("passport", phone).put("traceless", captcha)
        )
        var ui = 0
        var bi = 0
        var lastMsg = ""
        fun next() {
            if (ui >= urls.size) {
                cb(false, "发码失败：" + lastMsg.ifEmpty { "请稍后重试" })
                return
            }
            if (bi >= bodies.size) { ui++; bi = 0; next(); return }
            val b = bodies[bi++]
            ApiClient.postH5(urls[ui], b.toString(), true) { r ->
                val d = r.json()
                val c = d?.optInt("code", -1) ?: -1
                if (d != null && c == 0) {
                    val tl = d.optJSONObject("data")?.optJSONObject("traceless")
                    if (tl != null && tl.optInt("code", -1) != 0 && tl.optInt("code", -1) != 200) {
                        val m = d.optString("message", "")
                        if (m.isNotEmpty()) lastMsg = m
                        next()
                    } else {
                        cb(true, "验证码已发送，请注意查收")
                    }
                } else {
                    val m = d?.optString("message", "") ?: ""
                    if (m.isNotEmpty() && lastMsg.isEmpty()) lastMsg = m
                    next()
                }
            }
        }
        next()
    }

    /** 原版 buildVcodeCands：3 host × ops × 3 参数名（passport/phoneNo/mobile）直连兜底 */
    private fun buildVcodeCands(phone: String, ops: List<Int?>): List<Pair<String, String>> {
        val hosts = listOf("https://user.123pan.cn", "https://api.123278.com", "https://api.123pan.cn")
        val names = listOf("passport", "phoneNo", "mobile")
        val out = ArrayList<Pair<String, String>>()
        hosts.forEach { h ->
            ops.forEach { op ->
                names.forEach { n ->
                    val b = JSONObject().put(n, phone)
                    if (op != null) b.put("operation", op)
                    out.add(h + "/api/user/get_vcode" to b.toString())
                }
            }
        }
        return out
    }
'''
s = s[:start] + new_funcs + "}\n"
write(PANAPI, s)
print("[OK] sendVcodeWithCaptcha rewritten")

# ============ 4. mailCode / optionMail：改用原版 EXT_API = api.123pan.cn ============
patch(PANAPI,
'''        ApiClient.get(V2 + "/api/get/mail_code?mail=" + URLEncoder.encode(mail, "UTF-8"), true) { r ->
            done(r.json()) {
                ApiClient.post(V2 + "/api/get/mail_code", JSONObject().put("mail", mail).toString(), true) { r2 ->
                    done(r2.json()) {
                        ApiClient.post(V2 + "/api/get/mail_code", JSONObject().put("email", mail).toString(), true) { r3 ->''',
'''        ApiClient.get(ApiClient.API + "/api/get/mail_code?mail=" + URLEncoder.encode(mail, "UTF-8"), true) { r ->
            done(r.json()) {
                ApiClient.post(ApiClient.API + "/api/get/mail_code", JSONObject().put("mail", mail).toString(), true) { r2 ->
                    done(r2.json()) {
                        ApiClient.post(ApiClient.API + "/api/get/mail_code", JSONObject().put("email", mail).toString(), true) { r3 ->''')

patch(PANAPI,
'''    /** 更换邮箱： POST /api/option/mail {mail,code} */
    fun optionMail(mail: String, code: String, cb: (ok: Boolean, msg: String) -> Unit) {
        val body = JSONObject().put("mail", mail).put("code", code).toString()
        ApiClient.post(V2 + "/api/option/mail", body, true) { r ->
            val d = r.json()
            if (d != null && d.optInt("code", -1) == 0) cb(true, "邮箱操作成功")
            else cb(false, "操作失败：" + (d?.optString("message", "") ?: (r.error ?: "")))
        }
    }''',
'''    /** 更换邮箱： POST EXT_API /api/option/mail（原版 doEmailSave 两套 body 变体） */
    fun optionMail(mail: String, code: String, cb: (ok: Boolean, msg: String) -> Unit) {
        val bodies = listOf(
            JSONObject().put("mail", mail).put("code", code).toString(),
            JSONObject().put("Mail", mail).put("Code", code).toString()
        )
        var i = 0
        var last = ""
        fun next() {
            if (i >= bodies.size) { cb(false, "操作失败：" + last.ifEmpty { "接口不可用" }); return }
            ApiClient.post(ApiClient.API + "/api/option/mail", bodies[i++], true) { r ->
                val d = r.json()
                if (d != null && d.optInt("code", -1) == 0) cb(true, "邮箱操作成功")
                else { last = d?.optString("message", "") ?: (r.error ?: ""); next() }
            }
        }
        next()
    }''')

# ============ 5. modifyPassport：补原版全部 5 通道（含 {passport,vcode} 变体） ============
patch(PANAPI,
'''    /** 更换手机号： POST /api/user/modify_passport {new_passport,new_vcode,new_timestamp} */
    fun modifyPassport(newPhone: String, code: String, cb: (ok: Boolean, msg: String) -> Unit) {
        val ts = System.currentTimeMillis() / 1000
        val body = JSONObject()
            .put("new_passport", newPhone).put("new_vcode", code).put("new_timestamp", ts)
            .toString()
        val urls = listOf(
            V2 + "/api/user/modify_passport",
            V2 + "/b/api/user/modify_passport",
            ApiClient.API + "/api/user/modify_passport"
        )
        var i = 0
        fun next() {
            if (i >= urls.size) { cb(false, "更换失败"); return }
            val u = urls[i++]
            ApiClient.post(u, body, true) { r ->
                val d = r.json()
                if (d != null && d.optInt("code", -1) == 0) cb(true, "手机号码更改成功") else next()
            }
        }
        next()
    }''',
'''    /** 更换手机号：POST /api/user/modify_passport（原版 doPhoneSave 多 host × 多 body） */
    fun modifyPassport(newPhone: String, code: String, cb: (ok: Boolean, msg: String) -> Unit) {
        val ts = System.currentTimeMillis() / 1000
        val urls = listOf(
            V2 + "/api/user/modify_passport",
            V2 + "/b/api/user/modify_passport",
            ApiClient.API + "/api/user/modify_passport"
        )
        val bodies = listOf(
            JSONObject().put("new_passport", newPhone).put("new_vcode", code).put("new_timestamp", ts).toString(),
            JSONObject().put("passport", newPhone).put("vcode", code).toString()
        )
        var ui = 0
        var bi = 0
        var last = ""
        fun next() {
            if (ui >= urls.size) { cb(false, last.ifEmpty { "更换失败" }); return }
            if (bi >= bodies.size) { ui++; bi = 0; next(); return }
            ApiClient.post(urls[ui], bodies[bi++], true) { r ->
                val d = r.json()
                if (d != null && d.optInt("code", -1) == 0) cb(true, "手机号码更改成功")
                else { last = d?.optString("message", "") ?: (r.error ?: ""); next() }
            }
        }
        next()
    }''')

# ============ 6. logoffConfirm：补原版 4 通道（含 api.123pan.cn + 小写 passport 变体） ============
patch(PANAPI,
'''    /** 确认注销： POST /api/user/log_off body {Vcode,Passport,Timestamp[,validate:1]}，多 host × 多 body（原版 doLogoffConfirm） */
    fun logoffConfirm(phone: String, code: String, cb: (ok: Boolean, msg: String) -> Unit) {
        val ts = System.currentTimeMillis() / 1000
        val urls = listOf(
            V2 + "/api/user/log_off",
            V2 + "/b/api/user/log_off",
            ApiClient.API + "/api/user/log_off"
        )
        val bodies = listOf(
            JSONObject().put("Vcode", code).put("Passport", phone).put("Timestamp", ts).put("validate", 1),
            JSONObject().put("Vcode", code).put("Passport", phone).put("Timestamp", ts)
        )
        var ui = 0
        var bi = 0
        var last = ""
        fun next() {
            if (ui >= urls.size) { cb(false, last.ifEmpty { "注销失败" }); return }
            if (bi >= bodies.size) { ui++; bi = 0; next(); return }
            val b = bodies[bi++]
            ApiClient.post(urls[ui], b.toString(), true) { r ->
                val d = r.json()
                if (d != null && d.optInt("code", -1) == 0) cb(true, "注销成功")
                else { last = d?.optString("message", "") ?: (r.error ?: ""); next() }
            }
        }
        next()
    }''',
'''    /** 确认注销： POST /api/user/log_off（原版 doLogoffConfirm 4 组抓包组合） */
    fun logoffConfirm(phone: String, code: String, cb: (ok: Boolean, msg: String) -> Unit) {
        val ts = System.currentTimeMillis() / 1000
        val urls = listOf(
            V2 + "/api/user/log_off",
            V2 + "/b/api/user/log_off",
            ApiClient.API + "/api/user/log_off"
        )
        val bodies = listOf(
            JSONObject().put("Vcode", code).put("Passport", phone).put("Timestamp", ts).put("validate", 1),
            JSONObject().put("Vcode", code).put("Passport", phone).put("Timestamp", ts),
            JSONObject().put("Vcode", code).put("passport", phone)
        )
        var ui = 0
        var bi = 0
        var last = ""
        fun next() {
            if (ui >= urls.size) { cb(false, last.ifEmpty { "注销失败" }); return }
            if (bi >= bodies.size) { ui++; bi = 0; next(); return }
            val b = bodies[bi++]
            ApiClient.post(urls[ui], b.toString(), true) { r ->
                val d = r.json()
                if (d != null && d.optInt("code", -1) == 0) cb(true, "注销成功")
                else { last = d?.optString("message", "") ?: (r.error ?: ""); next() }
            }
        }
        next()
    }''')

# ============ 7. deviceMaster：补 EXT_API 兜底 ============
patch(PANAPI,
'''    /** 主设备信息：GET device_list → data.masterDevice / MasterDevice（原版 openMainDevicePage） */
    fun deviceMaster(cb: (name: String?, isCurrent: Boolean) -> Unit) {
        ApiClient.get(V2 + "/b/api/user/device_list?operateType=2&event=deviceManagement", true) { r ->
            val d = r.json()
            val data = d?.optJSONObject("data") ?: d
            val md = data?.optJSONObject("masterDevice") ?: data?.optJSONObject("MasterDevice")
            if (md == null) {
                cb(null, false)
            } else {
                val name = md.optString("device_name", md.optString("deviceName", ""))
                val curRaw = md.opt("cur_device")
                val isCur = when {
                    curRaw == null -> md.optBoolean("isCurrent", false)
                    curRaw is Boolean -> curRaw
                    else -> curRaw.toString() == "1" || curRaw.toString().equals("true", true)
                }
                cb(name.ifEmpty { null }, isCur)
            }
        }
    }''',
'''    /** 主设备信息：GET device_list → data.masterDevice / MasterDevice（原版 openMainDevicePage 双 host） */
    fun deviceMaster(cb: (name: String?, isCurrent: Boolean) -> Unit) {
        val urls = listOf(
            V2 + "/b/api/user/device_list?operateType=2&event=deviceManagement",
            ApiClient.API + "/api/user/device_list"
        )
        var i = 0
        fun next() {
            if (i >= urls.size) { cb(null, false); return }
            ApiClient.get(urls[i++], true) { r ->
                val d = r.json()
                val data = d?.optJSONObject("data") ?: d
                val md = data?.optJSONObject("masterDevice") ?: data?.optJSONObject("MasterDevice")
                if (md == null) { next(); return@get }
                val name = md.optString("device_name", md.optString("deviceName", ""))
                val curRaw = md.opt("cur_device")
                val isCur = when {
                    curRaw == null -> md.optBoolean("isCurrent", false)
                    curRaw is Boolean -> curRaw
                    else -> curRaw.toString() == "1" || curRaw.toString().equals("true", true)
                }
                cb(name.ifEmpty { null }, isCur)
            }
        }
        next()
    }''')

# ============ 8. deviceList：原版 4 通道 fallback ============
patch(PANAPI,
'''    fun deviceList(cb: (list: List<JSONObject>, err: String?) -> Unit) {
        ApiClient.get(V2 + "/b/api/user/device_list?operateType=2&event=deviceManagement", true) { r ->
            val d = r.json()
            val data = d?.optJSONObject("data") ?: d
            val arr = data?.optJSONArray("DeviceS") ?: data?.optJSONArray("deviceS")
                ?: data?.optJSONArray("list") ?: data?.optJSONArray("List")
                ?: data?.optJSONArray("deviceList") ?: data?.optJSONArray("DeviceList")
            val out = ArrayList<JSONObject>()
            if (arr != null) {
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
            }
            cb(out, if (d == null) (r.error ?: "加载失败") else null)
        }
    }''',
'''    fun deviceList(cb: (list: List<JSONObject>, err: String?) -> Unit) {
        val urls = listOf(
            V2 + "/b/api/user/device_list?operateType=2&event=deviceManagement",
            ApiClient.API + "/api/user/device_list",
            ApiClient.API + "/api/user/device_list?type=1",
            ApiClient.API + "/api/user/web_device_list",
            ApiClient.API + "/api/restful/goapi/v1/user/device/list"
        )
        var i = 0
        var lastErr = ""
        fun next() {
            if (i >= urls.size) { cb(emptyList(), lastErr.ifEmpty { "加载失败" }); return }
            ApiClient.get(urls[i++], true) { r ->
                val d = r.json()
                if (d == null) { lastErr = r.error ?: "加载失败"; next(); return@get }
                val data = d.optJSONObject("data") ?: d
                val arr = data.optJSONArray("DeviceS") ?: data.optJSONArray("deviceS")
                    ?: data.optJSONArray("list") ?: data.optJSONArray("List")
                    ?: data.optJSONArray("deviceList") ?: data.optJSONArray("DeviceList")
                if (arr == null) { lastErr = d.optString("message", "加载失败"); next(); return@get }
                val out = ArrayList<JSONObject>()
                for (j in 0 until arr.length()) arr.optJSONObject(j)?.let { out.add(it) }
                cb(out, null)
            }
        }
        next()
    }''')

# ============ 9. ChangeMailActivity 重写：原版全宽白底输入框布局 ============
s = read(MINE)
start = s.find("class ChangeMailActivity : PageActivity() {")
end = s.find("/**\n * 设置密码 —— 原版 #page-pwd")
if start < 0 or end <= start:
    print("[FAIL] ChangeMailActivity boundaries: start=%d end=%d" % (start, end))
    sys.exit(1)
new_mail = '''class ChangeMailActivity : PageActivity() {

    override fun title(): String = "更换绑定邮箱"

    private lateinit var mailEt: EditText
    private lateinit var codeEt: EditText
    private lateinit var msg: TextView
    private lateinit var saveBtn: TextView

    override fun buildContent(container: LinearLayout) {
        // 原版 #page-email：全宽白底输入框（不是 mine-row 右对齐透明输入框）
        mailEt = mailInput("请输入邮箱")
        container.addView(mailEt, LinearLayout.LayoutParams(MATCH, dp(50f)).apply { bottomMargin = dp(12f) })

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        codeEt = mailInput("请输入验证码")
        row.addView(codeEt, LinearLayout.LayoutParams(0, dp(50f), 1f))
        row.addView(TextView(this).apply {
            text = "获取验证码"
            gravity = Gravity.CENTER
            setTextColor(0xFF2B6DE8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            setPadding(dp(16f), 0, dp(4f), 0)
            isClickable = true
            setOnClickListener { doGetCode() }
        }, LinearLayout.LayoutParams(WRAP, dp(50f)).apply { leftMargin = dp(6f) })
        container.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(16f) })

        saveBtn = primaryButton("保存") { doSave() }
        container.addView(saveBtn, LinearLayout.LayoutParams(MATCH, dp(48f)))

        msg = TextView(this).apply {
            setTextColor(0xFF6B7A8F.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setLineSpacing(dp(6f).toFloat(), 1f)
        }
        container.addView(msg, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12f) })

        PanApi.userInfo { data ->
            if (isFinishing) return@userInfo
            val mail = (data?.optString("Mail", "") ?: "").ifEmpty { data?.optString("mail", "") ?: "" }
            if (mail.isNotEmpty() && (mailEt.text?.isEmpty() ?: true)) mailEt.setText(mail)
        }
    }

    private fun mailInput(hint: String): EditText = EditText(this).apply {
        this.hint = hint
        setHintTextColor(0xFF9AA8BB.toInt())
        setTextColor(0xFF1A2332.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
        setPadding(dp(14f), 0, dp(14f), 0)
        isSingleLine = true
        background = GradientDrawable().apply {
            setColor(0xFFFFFFFF.toInt())
            cornerRadius = dp(12f).toFloat()
            setStroke(Math.max(1, dp(1f)), 0x407F7F7F)
        }
    }

    private fun doGetCode() {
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
    }

    private fun doSave() {
        val mail = mailEt.text.toString().trim()
        val code = codeEt.text.toString().trim()
        if (mail.isEmpty() || code.isEmpty()) { toast("请填写邮箱和验证码"); return }
        saveBtn.isEnabled = false; saveBtn.alpha = 0.6f
        PanApi.optionMail(mail, code) { ok, m ->
            if (isFinishing) return@optionMail
            saveBtn.isEnabled = true; saveBtn.alpha = 1f
            if (ok) {
                toast("邮箱操作成功")
                finish()
            } else {
                toast("操作失败")
                msg.text = m
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}

'''
s = s[:start] + new_mail + s[end:]
write(MINE, s)
print("[OK] ChangeMailActivity rewritten")

print("ALL OK")
