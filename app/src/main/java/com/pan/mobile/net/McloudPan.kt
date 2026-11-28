package com.pan.mobile.net

import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 移动云盘（yun.139.com / caiyun.139.com / 短链 c.139.com、l.yun.139.com）
 *
 * 协议（2026-10-18 用真机 WebView + 已登录会话实测确认）：
 *   · 列目录：POST share-kd-njs.yun.139.com/yun-share/richlifeApp/devapp/IOutLink/getOutLinkInfoV6
 *   · 取直链：POST .../IOutLink/dlFromOutLinkV3
 *   · 请求/响应体：AES-128-CBC/PKCS7，key = PVGDwmcvfs1uV3d1，随机 16 字节 IV 前置再 Base64
 *   · ★【重要】分享解析**不需要登录**：实测不带 Authorization、account 传空串也能正常返回
 *     （返回 desc=外链不存在 说明鉴权已通过，只是链接无效）。
 *     若用户粘贴了 Authorization（形如 Basic base64("pc:手机号:token")）则顺带带上，账号用于 body。
 * 与蓝奏云一致的行为：识别 → 跳转 → 自动解析（不再强制登录）。
 */
object McloudPan {

    private const val AES_KEY = "PVGDwmcvfs1uV3d1"
    private const val URL_INFO =
        "https://share-kd-njs.yun.139.com/yun-share/richlifeApp/devapp/IOutLink/getOutLinkInfoV6"
    private const val URL_DL =
        "https://share-kd-njs.yun.139.com/yun-share/richlifeApp/devapp/IOutLink/dlFromOutLinkV3"
    /** 与网页版一致的移动端 UA */
    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    private val uiH = Handler(Looper.getMainLooper())

    /** 从分享链接/文本里取分享码（linkID=、/w/i/<id>、/m/a/s/<id>、mcloud://sharelink?params=<base64>…） */
    fun shareId(text: String): String {
        // 0) ★实测深链格式：mcloud://sharelink?params=eyJsaW5rIjoi…（base64 里套 JSON，link 字段才是真分享码）
        val b64 = fromParamsB64(text)
        if (b64.isNotBlank()) return b64
        // 1) 显式参数优先（深链里多半是 linkID=xxx）
        for (k in listOf("linkID", "linkId", "linkid", "shareId", "shareCode", "surl", "code", "id", "token")) {
            val v = Regex("(?i)[?&#]" + k + "=([A-Za-z0-9_-]{4,64})").find(text)?.groupValues?.get(1)
            if (!v.isNullOrBlank() && !isNoise(v)) return v
        }
        for (p in PATS) {
            val m = p.find(text)?.groupValues?.get(1)
            if (!m.isNullOrBlank() && !isNoise(m)) return m
        }
        // 2) 深链路径末段：mcloud://sharelink/<id> / hecaiyun://launch/<id>
        val deep = Regex("(?i)(?:mcloud|hecaiyun)://([^\\s]+)").find(text)?.groupValues?.get(1)
        if (!deep.isNullOrBlank()) {
            val segs = deep.substringBefore('?').substringBefore('#').split('/').filter { it.isNotBlank() }
            for (s in segs.reversed()) {
                val v = s.substringBefore('.').trim()
                if (v.length >= 6 && Regex("^[A-Za-z0-9_-]+$").matches(v) && !isNoise(v)) return v
            }
        }
        return ""
    }

    private val PATS = listOf(
        Regex("(?i)/(?:w/i|m/a/s|m/i)[/?]([A-Za-z0-9_-]{4,64})"),
        Regex("(?i)/(?:share|outlink|link)[/?]([A-Za-z0-9_-]{6,64})")
    )

    /**
     * 解 `?params=<base64>`（里面 JSON 形如 {"link":"xxx","passwd":"…"}）。
     * 拿不到就返回空串。
     */
    private fun fromParamsB64(text: String): String {
        val obj = paramsJson(text) ?: return ""
        // 1) 精确键优先（避免把 shareType/shareMode 这类小数字当成码）
        for (k in listOf(
            "link", "linkID", "linkId", "linkid", "shareLink", "shareCode", "shareUrl",
            "linkUrl", "url", "code", "token"
        )) {
            val v = obj.optString(k, "").trim()
            if (v.isBlank()) continue
            if (v.startsWith("http", true)) {
                val u = shareId(v)
                if (u.isNotBlank()) return u
                continue
            }
            if (v.length >= 6 && !isNoise(v)) return v
        }
        // 2) 宽松兑底：键名含 link/share/code/id/token 且值够长
        val it = obj.keys()
        while (it.hasNext()) {
            val k = it.next()
            val kl = k.lowercase()
            if (kl.contains("pwd") || kl.contains("pass")) continue
            val v = obj.optString(k, "").trim()
            if (v.length < 6) continue
            if (v.startsWith("http", true)) {
                val u = shareId(v)
                if (u.isNotBlank()) return u
                continue
            }
            if ((kl.contains("link") || kl.contains("share") || kl.contains("code") ||
                    kl == "id" || kl.contains("token")) && !isNoise(v)
            ) return v
        }
        return ""
    }

    /** 深链 base64 参数里可能带的提取码 */
    fun deepPwd(text: String): String {
        val obj = paramsJson(text) ?: return ""
        val it = obj.keys()
        while (it.hasNext()) {
            val k = it.next()
            val kl = k.lowercase()
            if (kl.contains("pwd") || kl.contains("pass") || kl.contains("accesscode")) {
                val v = obj.optString(k, "").trim()
                if (v.isNotBlank() && v.length <= 16) return v
            }
        }
        return ""
    }

    /** 解出 params 里的 JSON（不是 JSON 就返回 null） */
    private fun paramsJson(text: String): JSONObject? {
        val m = Regex("(?i)[?&]params=([A-Za-z0-9_\\-+/=%]+)").find(text) ?: return null
        var b = m.groupValues[1]
        if (b.contains("%")) {
            b = try {
                java.net.URLDecoder.decode(b, "UTF-8")
            } catch (ig: Throwable) {
                b
            }
        }
        val raw = try {
            val pad = (4 - b.length % 4) % 4
            String(Base64.decode(b + "=".repeat(pad), Base64.DEFAULT), Charsets.UTF_8)
        } catch (e: Throwable) {
            ""
        }
        if (raw.isBlank()) return null
        return try {
            JSONObject(raw)
        } catch (e: Throwable) {
            null
        }
    }

    /** 深链里的噪音词（不能当分享码，linkID=sharelink 就是这么来的） */
    private fun isNoise(s: String): Boolean {
        val t = s.lowercase()
        return t == "sharelink" || t == "outlinks" || t == "outlink" || t == "share" || t == "sharing" ||
            t == "index" || t == "main" || t == "html" || t == "wap" || t == "web" || t == "home" ||
            t == "open" || t == "download" || t == "launch" || t == "mcloud" || t == "hecaiyun" || t == "link"
    }

    /** 全部候选码（界面 key 之外的兑底：把源文本里可能的 id 都捞出来） */
    fun allCands(text: String): List<String> {
        val out = ArrayList<String>()
        val b64 = fromParamsB64(text)
        if (b64.isNotBlank()) out.add(b64)
        val one = shareId(text)
        if (one.isNotBlank()) out.add(one)
        for (k in listOf("linkID", "linkId", "id", "code", "token", "surl", "shareId")) {
            for (m in Regex("(?i)[?&#]" + k + "=([A-Za-z0-9_-]{4,64})").findAll(text)) {
                val v = m.groupValues[1]
                if (!isNoise(v) && !out.contains(v)) out.add(v)
            }
        }
        return out
    }

    /** 是否已配置 Authorization（跨盘页「登录」里粘贴/自动抓取的）—— 现在仅作可选增强 */
    fun hasAuth(): Boolean = CrossPan.cookieOf("mcloud").isNotBlank()

    /**
     * 列目录：pdir = "root" 或文件夹 caID（由 CrossPan.openDir 传入）。
     * 匿名可解析；有 Authorization 时带上（账号从它解出）。
     */
    fun resolve(
        sourceUrl: String,
        key: String,
        pwd: String,
        pdir: String,
        cb: (List<CrossPan.Entry>, String?) -> Unit
    ) {
        // 候选码：界面 key + 源文本里全部候选（一个不行就试下一个）
        val cands = ArrayList<String>()
        if (key.isNotBlank() && !isNoise(key)) cands.add(key)
        for (c in allCands(sourceUrl)) if (!cands.contains(c)) cands.add(c)
        if (cands.isEmpty()) {
            cb(emptyList(), "无法识别移动云盘分享码（原链接：" + sourceUrl.take(60) + "）")
            return
        }
        Thread {
            try {
                val authRaw = CrossPan.cookieOf("mcloud")
                val account = accountOf(authRaw)
                // 只有能解出账号的 Authorization 才带出去；粘错的垃圾串不要污染请求（匿名本来就能解析）
                val auth = if (account.isNotBlank()) authRaw else ""
                val pid = if (pdir.isBlank() || pdir == "0") "root" else pdir
                // 提取码：界面填的 → 深链 base64 里的
                val pwdX = if (pwd.isNotBlank()) pwd else deepPwd(sourceUrl)
                var data: JSONObject? = null
                var linkId = ""
                var lastDesc = ""
                for (c in cands.take(4)) {
                    linkId = c
                    val body = "{" +
                        "\"getOutLinkInfoReq\":{\"account\":\"" + account + "\",\"linkID\":\"" + c +
                        "\",\"passwd\":\"" + pwdX + "\",\"caSrt\":0,\"coSrt\":0,\"srtDr\":1,\"bNum\":1," +
                        "\"pCaID\":\"" + pid + "\",\"eNum\":200}," +
                        "\"commonAccountInfo\":{\"account\":\"" + account + "\",\"accountType\":1}}"
                    val text1 = postEncrypted(URL_INFO, body, auth)
                    val json = JSONObject(text1)
                    lastDesc = apiErr(json)
                    val d = json.optJSONObject("data")
                    if (d != null) {
                        data = d
                        break
                    }
                }
                val dataObj = data
                if (dataObj == null) {
                    // 服务端原文（desc）+ 我们实际发送的参数，便于定位
                    uiH.post {
                        cb(
                            emptyList(),
                            "移动云盘：" + lastDesc + "（已试 " + cands.take(4).joinToString("/") +
                                (if (account.isNotBlank()) "　account=" + account else "　匿名") + "）"
                        )
                    }
                    return@Thread
                }
                val out = ArrayList<CrossPan.Entry>()
                // 文件夹：caLst
                dataObj.optJSONArray("caLst")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("caID", o.optString("id", ""))
                        val nm = o.optString("caName", o.optString("name", "未命名文件夹"))
                        if (id.isNotBlank()) out.add(CrossPan.Entry(nm, 0L, true, id, "", "mcloud", ""))
                    }
                }
                // 文件：coLst
                dataObj.optJSONArray("coLst")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("coID", o.optString("id", ""))
                        val nm = o.optString("coName", o.optString("name", ""))
                        val sz = o.optString("coSize", o.optString("size", "0")).toLongOrNull() ?: 0L
                        val isDir = o.optInt("coType", 0) == 1 || o.optInt("resType", 0) == 1
                        out.add(CrossPan.Entry(nm.ifBlank { id }, sz, isDir, id, "", "mcloud", ""))
                    }
                }
                if (out.isEmpty()) {
                    uiH.post { cb(emptyList(), "移动云盘：分享为空或需提取码/已失效") }
                } else {
                    uiH.post { cb(out, null) }
                }
            } catch (e: Throwable) {
                uiH.post { cb(emptyList(), "移动云盘解析失败：" + (e.message ?: e.javaClass.simpleName)) }
            }
        }.start()
    }

    /** 取直链：entry.fid 即 coID */
    fun downloadUrl(entry: CrossPan.Entry, cb: (String?, String?) -> Unit) {
        val linkId = CrossPan.sessionKey()
        if (linkId.isBlank() || entry.fid.isBlank()) {
            cb(null, "移动云盘取链参数缺失，请重新解析")
            return
        }
        Thread {
            try {
                val authRaw = CrossPan.cookieOf("mcloud")
                val account = accountOf(authRaw)
                val auth = if (account.isNotBlank()) authRaw else ""
                val body = "{" +
                    "\"dlFromOutLinkReqV3\":{\"account\":\"" + account + "\",\"linkID\":\"" + linkId +
                    "\",\"coIDLst\":{\"item\":[\"" + entry.fid + "\"]}}," +
                    "\"commonAccountInfo\":{\"account\":\"" + account + "\",\"accountType\":1}}"
                val text = postEncrypted(URL_DL, body, auth)
                var url = ""
                try {
                    val d = JSONObject(text).optJSONObject("data")
                    if (d != null) url = d.optString("redrUrl", d.optString("downloadUrl", d.optString("url", "")))
                } catch (ig: Throwable) {
                }
                if (url.isBlank()) {
                    val m = Regex("\"(?:redrUrl|downloadUrl|url)\"\\s*:\\s*\"([^\"]+)\"").find(text)
                    url = m?.groupValues?.get(1).orEmpty()
                }
                if (url.isBlank()) {
                    val desc = try {
                        apiErr(JSONObject(text))
                    } catch (ig: Throwable) {
                        "分享可能已失效"
                    }
                    // 服务端最常回的就是「IP鉴权失败/用户账号鉴权失败」→ 取链需要登录态
                    val hint = if (desc.contains("鉴权")) "（取链需要登录：点右上角「登录」登录一次）" else ""
                    uiH.post { cb(null, "移动云盘取链失败：" + desc + hint) }
                } else {
                    uiH.post { cb(url, null) }
                }
            } catch (e: Throwable) {
                uiH.post { cb(null, "移动云盘取链失败：" + (e.message ?: e.javaClass.simpleName)) }
            }
        }.start()
    }

    // ==================== 内部 ====================

    private fun apiErr(json: JSONObject): String =
        json.optString("desc", json.optString("msg", json.optString("message", "接口返回异常")))
            .ifBlank { "接口返回异常" }

    /**
     * 从 Authorization 解出账号（手机号）。**宽容**：
     *   允许整行 "authorization: Basic xxx"、"authorization=Basic xxx"、带引号、URL 编码、缺 padding、
     *   甚至只有 base64 本体；解不开就返回空串（调用方按匿名处理，不再本地拦截报错）。
     *   实测网页版 Authorization = Basic base64("pc:手机号:token")，账号在第二段。
     */
    fun accountOf(auth: String): String {
        var s0 = auth.trim()
        if (s0.isBlank()) return ""
        s0 = s0.trim('"', '\'', ' ', '\n', '\r', '\t')
        s0 = s0.replace(Regex("(?i)^authorization\\s*[:=]\\s*"), "").trim()
        // Cookie 串里可能带 ; 分隔
        s0 = s0.substringBefore(';').trim()
        if (s0.contains("%")) {
            s0 = try {
                java.net.URLDecoder.decode(s0, "UTF-8")
            } catch (ig: Throwable) {
                s0
            }
        }
        val raw = s0.replace(Regex("(?i)^basic\\s+"), "").replace(Regex("\\s"), "").trim('"', '\'')
        if (raw.isBlank()) return ""
        fun b64(x: String): String = try {
            val pad = (4 - x.length % 4) % 4
            String(Base64.decode(x + "=".repeat(pad), Base64.DEFAULT), Charsets.UTF_8)
        } catch (ig: Throwable) {
            ""
        }
        val dec = b64(raw)
        if (dec.isBlank()) return ""
        // 1) 结构优先："pc:手机号:token"（或 "pc|手机号|token"）
        val head = dec.split('|').firstOrNull().orEmpty()
        val parts = head.split(':')
        if (parts.size >= 3) {
            val acc = parts[1].trim()
            if (acc.isNotBlank() && acc.length <= 32) return acc
        }
        // 2) 解码后的文本里找 11 位手机号
        Regex("1[3-9]\\d{9}").find(dec)?.let { return it.value }
        // 3) 再退：第一个像账号的段
        for (p in parts) {
            val t = p.trim()
            if (t.length in 5..32 && t.firstOrNull()?.isLetterOrDigit() == true) return t
        }
        return ""
    }

    /** AES-139 加密请求体 → POST → 解密响应 */
    private fun postEncrypted(url: String, plainBody: String, auth: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            requestMethod = "POST"
            doOutput = true
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json, text/plain, */*")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("Content-Type", "application/json;charset=UTF-8")
            setRequestProperty("hcy-cool-flag", "1")
            setRequestProperty("Referer", "https://yun.139.com/")
            setRequestProperty("User-Agent", MOBILE_UA)
            setRequestProperty("x-DeviceInfo", "||3|12.27.0|||||chrome 120.0.0.0|0X0|zh-cn|||")
            setRequestProperty("x-MM-Source", "0002")
            setRequestProperty("x-huawei-channelSrc", "10245500")
            if (auth.isNotBlank()) setRequestProperty("Authorization", auth.trim())
        }
        conn.outputStream.use { it.write(enc139(plainBody).toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val s = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = s?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        conn.disconnect()
        if (code !in 200..299) throw IllegalStateException("HTTP " + code)
        if (text.isBlank()) throw IllegalStateException("空响应")
        // 响应可能是明文 JSON（错误信息）→ 不解密，交给调用方展示服务端原文
        return try {
            dec139(text)
        } catch (e: Throwable) {
            if (text.trimStart().startsWith("{")) text
            else throw IllegalStateException("响应异常(" + text.take(80) + ")")
        }
    }

    private fun enc139(plain: String): String {
        val key = SecretKeySpec(AES_KEY.toByteArray(Charsets.UTF_8), "AES")
        val iv = ByteArray(16)
        SecureRandom().nextBytes(iv)
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(Cipher.ENCRYPT_MODE, key, IvParameterSpec(iv))
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        val all = ByteArray(iv.size + ct.size)
        System.arraycopy(iv, 0, all, 0, iv.size)
        System.arraycopy(ct, 0, all, iv.size, ct.size)
        return Base64.encodeToString(all, Base64.NO_WRAP)
    }

    private fun dec139(b64: String): String {
        val all = Base64.decode(b64.trim(), Base64.DEFAULT)
        if (all.size <= 16) throw IllegalStateException("响应过短")
        val key = SecretKeySpec(AES_KEY.toByteArray(Charsets.UTF_8), "AES")
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(Cipher.DECRYPT_MODE, key, IvParameterSpec(all.copyOfRange(0, 16)))
        return String(c.doFinal(all.copyOfRange(16, all.size)), Charsets.UTF_8)
    }
}
