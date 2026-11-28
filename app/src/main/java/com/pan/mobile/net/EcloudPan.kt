package com.pan.mobile.net

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID

/**
 * 天翼云盘（cloud.189.cn / h5.cloud.189.cn）
 *
 * 协议（2026-10-18 从 h5.cloud.189.cn 官方前端源码 + 真包 + 真链实测，逐字段验证）：
 *   0) 所有 api.cloud.189.cn 请求都要**签名头**（这就是之前 InvalidArgument 的根因）：
 *        AccessToken（匿名时空串）/ Timestamp(ms) / Sign-Type: 1
 *        Signature = md5( 排序后的 "k=v" 用 & 拼接 )，集合 = {AccessToken, Timestamp} ∪ 请求参数
 *        另带 X-Request-ID(32hex)、Referer: https://h5.cloud.189.cn/
 *      真包验证：md5("AccessToken=&Timestamp=1792280630128&shareCode=abc123XYZ")==dd9afbf3317b92470ee08581101c6263 ✅
 *   1) 分享信息：POST /open/share/getShareInfoByCodeV2.action  ~ shareCode=<码>
 *      → fileId / fileName / fileSize / isFolder / needAccessCode / shareMode（**没有 shareId**）
 *   2) ★shareId 的真正来源：POST /open/share/checkAccessCode.action ~ shareCode=<码>&accessCode=<访问码>
 *      → {"res_code":0,"success":true,"shareId":12415122592136}（错码/无码时 success=false 且无 shareId）
 *   3) 列目录：GET /open/share/listShareDir.action
 *      ~ uuid & **shareId** & fileId & shareMode & isFolder=true|false & iconOption=5 & pageSize=30 & pageNum=1 [& accessCode=]
 *      （实测：缺 shareId / 缺 isFolder 都会 InvalidArgument）→ fileListAO.folderList / fileList
 *   4) 取直链（★实测两条路）：
 *      · 网页域 https://cloud.189.cn/api/open/file/getFileDownloadUrl.action ~ fileId & dt=1 [& shareId=]
 *        带**登录 Cookie** 即回 fileDownloadUrl（不需要签名/accessToken）——首选
 *      · api 域同路径要签名 + accessToken，匿名会拒："date/accessToken/sessionKey/signature is null"——退路
 * 登录：可见 WebView（桌面 UA）打开 cloud.189.cn/web/main → 免密登录，自动读 localStorage.accessToken + Cookie。
 */
object EcloudPan {

    private const val API = "https://api.cloud.189.cn"
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    private val uiH = Handler(Looper.getMainLooper())

    /** 最近一次失败原因（服务端 res_message / errorMsg 原文） */
    @Volatile
    private var lastErr = ""

    private class Info(
        val fileId: String,
        val name: String,
        val size: Long,
        val isFolder: Boolean,
        val needCode: Boolean,
        val shareMode: String
    )

    private val infoCache = HashMap<String, Info>()

    /** code -> shareId（数字 id，由 checkAccessCode 下发） */
    private val sidCache = HashMap<String, String>()

    /** 多种分享链接形式（含 App 深链兑底） */
    fun shareCode(text: String): String {
        // 深链优先：先看参数（code/shareCode/surl/token），再看路径末段
        val deep = fromDeepLink(text)
        if (deep.isNotBlank()) return deep
        for (p in PATS) {
            val m = p.find(text)?.groupValues?.get(1)
            if (!m.isNullOrBlank() && !isNoise(m)) return m
        }
        return ""
    }

    /** 全部候选码（按可信度排序）：深链解析结果 + 各正则命中 —— 用于「一个不行就试下一个」 */
    private fun allCands(text: String): List<String> {
        val out = ArrayList<String>()
        val deep = fromDeepLink(text)
        if (deep.isNotBlank() && !isNoise(deep)) out.add(deep)
        for (p in PATS) {
            for (m in p.findAll(text)) {
                val v = m.groupValues[1]
                if (v.isNotBlank() && !isNoise(v) && !looksLikePayload(v) && !out.contains(v)) out.add(v)
            }
        }
        return out
    }

    private val PATS = listOf(
        Regex("(?i)cloud\\.189\\.cn/web/share\\?[^\\s]*code=([A-Za-z0-9]+)"),
        Regex("(?i)(?:cloud|h5\\.cloud|m\\.cloud)\\.189\\.cn/t/([A-Za-z0-9]+)"),
        Regex("(?i)cloud\\.189\\.cn/s/([A-Za-z0-9_-]+)"),
        Regex("(?i)[?&](?:code|shareCode|shareId|surl)=([A-Za-z0-9]{6,})"),
        // 深链：cloud189://share?code=xxx / cloud189://webShare/xxx / ecloud://…
        Regex("(?i)(?:cloud189|ecloud)://[^\\s]*?[/?=]([A-Za-z0-9_-]{6,32})"),
        // 短链
        Regex("(?i)(?:t\\.y\\.cn|189\\.cn)/([A-Za-z0-9_-]{5,32})")
    )

    /** 依次尝试候选码（最多 4 个），找到第一个能解析的 */
    private class Found(val code: String, val info: Info)

    private fun findFirst(cands: List<String>): Found? {
        for (c in cands.take(4)) {
            val i = shareInfo(c)
            if (i != null) return Found(c, i)
        }
        return null
    }

    /** cloud189://share?code=xxx 、cloud189://C189Share/xxxxx 这类深链的解析 */
    private fun fromDeepLink(text: String): String {
        val m = Regex("(?i)(?:cloud189|ecloud)://([^\\s]+)").find(text)?.groupValues?.get(1).orEmpty()
        if (m.isBlank()) return ""
        for (k in listOf("shareCode", "code", "surl", "token", "linkId", "id")) {
            val v = Regex("(?i)[?&#]" + k + "=([A-Za-z0-9_-]{4,64})").find(m)?.groupValues?.get(1)
            if (!v.isNullOrBlank() && !isNoise(v) && !looksLikePayload(v)) return v
        }
        val segs = m.substringBefore('?').substringBefore('#').split('/').filter { it.isNotBlank() }
        for (s in segs.reversed()) {
            val v = s.substringBefore('.').trim()
            if (v.length >= 6 && Regex("^[A-Za-z0-9_-]+$").matches(v) && !isNoise(v) &&
                !looksLikePayload(v)
            ) return v
        }
        return ""
    }

    /** 长 hex 二进制块（App 深链里的加密参数）——不是分享码 */
    private fun looksLikePayload(s: String): Boolean =
        s.length >= 64 && s.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }

    /** 天翼 App 内部深链：cloud189://app/<hex>（XXTEA 加密，见 decodeAppDeepLink） */
    fun isAppEncryptedLink(text: String): Boolean =
        Regex("(?i)(?:cloud189|ecloud)://[^\\s]*[/=][0-9A-Fa-f]{64,}").containsMatchIn(text)

    // ==================== App 深链解码（官方 APK 逆向） ====================
    // 官方 v8.7.2：com.cn21.ecloud.activity.login.FromThirdAppActivity → com.cn21.ecloud.domain.urlrouter.a.b(String)
    //   hex → bytes → o1.a(bytes, "cloud#2018".getBytes()) → String
    //   o1 就是标准 XXTEA：delta=0x9E3779B9、轮数=6+52/(n+1)、小端 int 打包、密钥补足 4 个 int、
    //   解密后取最后一个 int 作为明文长度。
    //   实测：cloud189://app/<432hex> → "openShareFile?account=..&shareId=..&fileId=..&name=..&size=..&md5=.."

    private const val XTEA_DELTA = -0x61c88647   // 0x9E3779B9
    private const val APP_DEEP_KEY = "cloud#2018"

    /** 解 App 深链，返回解密后的查询串（不是这种深链/解不开 → null） */
    private fun decodeAppDeepLink(text: String): String? {
        val m = Regex("(?i)(?:cloud189|ecloud)://app/([0-9A-Fa-f]{16,})").find(text) ?: return null
        val hx = m.groupValues[1]
        if (hx.length % 2 != 0) return null
        val data = ByteArray(hx.length / 2)
        for (i in data.indices) {
            val hi = Character.digit(hx[i * 2], 16)
            val lo = Character.digit(hx[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            data[i] = ((hi shl 4) or lo).toByte()
        }
        val plain = xxteaDecrypt(data, APP_DEEP_KEY.toByteArray(Charsets.UTF_8)) ?: return null
        return String(plain, Charsets.UTF_8)
    }

    /** 小端打包：bytes → int[]（withLen=true 时末尾再放一个“原始字节数”） */
    private fun bytesToInts(b: ByteArray, withLen: Boolean): IntArray {
        val n = b.size / 4 + (if (b.size % 4 != 0) 1 else 0)
        val v = IntArray(if (withLen) n + 1 else n)
        if (withLen) v[n] = b.size
        for (i in b.indices) {
            v[i shr 2] = v[i shr 2] or ((b[i].toInt() and 0xff) shl ((i and 3) shl 3))
        }
        return v
    }

    /** XXTEA 解密（与官方 o1.a([B[B)[B 等价） */
    private fun xxteaDecrypt(data: ByteArray, key: ByteArray): ByteArray? {
        val v = bytesToInts(data, false)
        var k = bytesToInts(key, false)
        if (k.size < 4) k = k.copyOf(4)
        val n = v.size - 1
        if (n < 1) return null
        var y = v[0]
        var sum = (6 + 52 / (n + 1)) * XTEA_DELTA
        while (sum != 0) {
            val e = (sum ushr 2) and 3
            for (p in n downTo 1) {
                val z = v[p - 1]
                val mx = (((z ushr 5) xor (y shl 2)) + ((y ushr 3) xor (z shl 4))) xor
                    ((sum xor y) + (k[(p and 3) xor e] xor z))
                y = v[p] - mx
                v[p] = y
            }
            val z = v[n]
            val mx = (((z ushr 5) xor (y shl 2)) + ((y ushr 3) xor (z shl 4))) xor
                ((sum xor y) + (k[e] xor z))
            y = v[0] - mx
            v[0] = y
            sum -= XTEA_DELTA
        }
        // 明文长度 = 最后一个 int（官方就是这么截的）
        val len = v[v.size - 1]
        if (len <= 0 || len > v.size * 4) return null
        val out = ByteArray(len)
        for (i in 0 until len) {
            out[i] = ((v[i shr 2] ushr ((i and 3) shl 3)) and 0xff).toByte()
        }
        return out
    }

    /** 从 "a=b&c=d" 里取值（深链明文是个查询串） */
    private fun qsGet(qs: String, k: String): String {
        val m = Regex("(?i)(?:^|[?&])" + Regex.escape(k) + "=([^&]*)").find(qs) ?: return ""
        return try {
            java.net.URLDecoder.decode(m.groupValues[1], "UTF-8")
        } catch (e: Throwable) {
            m.groupValues[1]
        }
    }

    /** 深链里常见的噪音词，不能当分享码 */
    private fun isNoise(s: String): Boolean {
        val t = s.lowercase()
        return t == "share" || t == "sharing" || t == "webshare" || t == "sharelink" ||
            t == "index" || t == "main" || t == "html" || t == "wap" || t == "web" ||
            t == "home" || t == "open" || t == "download"
    }

    /** 从「复制链接」文本里抽访问码：访问码：a5am / 提取码：xxxx / 密码:xxxx */
    fun pwdOf(text: String): String {
        val m = Regex("(?i)(?:访问码|提取码|访问密码|密码|pwd|password)\\s*[:：]?\\s*([A-Za-z0-9]{2,12})")
            .find(text)?.groupValues?.get(1)
        return m.orEmpty()
    }

    fun hasCookie(): Boolean = CrossPan.cookieOf("189").isNotBlank()

    fun hasToken(): Boolean = CrossPan.tokenOf("189").isNotBlank()

    /** pdir 为空/"0"=分享根，否则为文件夹 fileId */
    fun resolve(
        sourceUrl: String,
        key: String,
        pwd0: String,
        pdir: String,
        cb: (List<CrossPan.Entry>, String?) -> Unit
    ) {
        // ★★ 天翼 App 内部深链：cloud189://app/<hex> → 本地 XXTEA 解密（无需登录/无需抓包）
        val appPlain = decodeAppDeepLink(sourceUrl)
        if (appPlain != null) {
            val sid = qsGet(appPlain, "shareId")
            val fid = qsGet(appPlain, "fileId")
            val nm = qsGet(appPlain, "name")
            val sz = qsGet(appPlain, "size").toLongOrNull() ?: 0L
            if (sid.isNotBlank() && fid.isNotBlank()) {
                // shareId 记下来（取链要），也落盘（传输页可能在另一个会话里取链）
                CrossPan.kvSet("sid_189_app", sid)
                uiH.post {
                    cb(
                        listOf(CrossPan.Entry(nm.ifBlank { "未命名文件" }, sz, false, fid, sid, "189", "")),
                        null
                    )
                }
            } else {
                uiH.post { cb(emptyList(), "天翼深链已解开，但缺少 shareId/fileId（原文：" + appPlain.take(80) + "）") }
            }
            return
        }
        // 候选码列表：界面给的 key + 从源文本抽到的全部候选（深链里到底哪个是分享码，不再靠赌）
        val cands = ArrayList<String>()
        if (key.isNotBlank() && !isNoise(key)) cands.add(key)
        for (c in allCands(sourceUrl)) if (!cands.contains(c)) cands.add(c)
        if (cands.isEmpty()) {
            val tip = if (isAppEncryptedLink(sourceUrl))
                "这条是天翼 App 的内部深链（加密参数，第三方无法解开），请改用分享页里的「复制链接」（https://cloud.189.cn/t/… 这种）"
            else "无法识别天翼云盘分享码（原链接：" + sourceUrl.take(60) + "）"
            cb(emptyList(), tip)
            return
        }
        // 访问码优先用界面里填的；没填就从「复制链接」文本里抽（访问码：xxxx）
        val pwd = if (pwd0.isNotBlank()) pwd0 else pwdOf(sourceUrl)
        Thread {
            try {
                val f = findFirst(cands)
                if (f == null) {
                    uiH.post {
                        cb(
                            emptyList(),
                            "天翼云盘：分享不存在或已失效（已试 " + cands.take(4).joinToString("/") + " " + lastErr + "）"
                        )
                    }
                    return@Thread
                }
                val code = f.code
                val info = f.info
                if (info.needCode && pwd.isBlank()) {
                    uiH.post { cb(emptyList(), "该天翼分享需要访问码，请在上方「提取码」框填写后重试") }
                    return@Thread
                }
                val sid = shareIdOf(code, pwd)
                if (sid.isBlank()) {
                    uiH.post {
                        cb(
                            emptyList(),
                            "天翼云盘：访问码校验未通过或分享已失效（code=" + code + " 访问码=" +
                                (if (pwd.isBlank()) "空" else pwd) + " " + lastErr + "）"
                        )
                    }
                    return@Thread
                }
                // 单文件分享：直接给一个条目（下载还要登录，见 downloadUrl）
                if ((pdir.isBlank() || pdir == "0") && !info.isFolder) {
                    uiH.post { cb(listOf(CrossPan.Entry(info.name, info.size, false, info.fileId, "", "189", "")), null) }
                    return@Thread
                }
                val dirId = if (pdir.isBlank() || pdir == "0") info.fileId else pdir
                val list = listDir(sid, dirId, info.shareMode, pwd)
                if (list == null) {
                    uiH.post {
                        cb(
                            emptyList(),
                            "天翼列目录失败（" + lastErr.ifBlank { "接口拒绝" } + "）［shareId=" + sid +
                                " fileId=" + dirId + " 访问码=" + (if (pwd.isBlank()) "空" else pwd) + "］"
                        )
                    }
                    return@Thread
                }
                if (list.isEmpty()) uiH.post { cb(emptyList(), "天翼云盘：文件夹为空") }
                else uiH.post { cb(list, null) }
            } catch (e: Throwable) {
                uiH.post { cb(emptyList(), "天翼云盘解析失败：" + (e.message ?: e.javaClass.simpleName)) }
            }
        }.start()
    }

    /**
     * 取直链。★实测：官网前端明确要已登录（匿名返回 date/accessToken/sessionKey/signature is null）。
     * 有 Cookie 但没有 accessToken 时也试一次（失败会把服务端原文带回来）。
     */
    fun downloadUrl(entry: CrossPan.Entry, cb: (String?, String?) -> Unit) {
        if (entry.fid.isBlank()) {
            cb(null, "天翼云盘参数缺失，请重新解析")
            return
        }
        if (!hasCookie() && !hasToken()) {
            cb(null, "天翼下载需要登录：点右上角「登录」→ 网页里登录一次（本机号码免密登录）即可")
            return
        }
        Thread {
            try {
                val code = CrossPan.sessionKey()
                var sid = if (code.isNotBlank()) shareIdOf(code, CrossPan.sessionPwd()) else ""
                // App 深链解出来的条目：shareId 直接放在 entry.ftoken 里
                if (sid.isBlank() && entry.ftoken.isNotBlank()) sid = entry.ftoken
                if (sid.isBlank()) sid = CrossPan.kvGet("sid_189_app")
                var url = ""
                var err = ""
                // ① 网页域（★实测：只要登录 Cookie 就能取链，不需要签名/accessToken）
                if (hasCookie()) {
                    val q = "fileId=" + enc(entry.fid) + "&dt=1" +
                        (if (sid.isNotBlank()) "&shareId=" + enc(sid) else "")
                    val t = webGet("/api/open/file/getFileDownloadUrl.action?" + q)
                    url = parseUrl(t)
                    if (url.isBlank()) err = errText(t)
                }
                // ② api 域（签名 + accessToken）作为退路
                if (url.isBlank() && hasToken()) {
                    val params = LinkedHashMap<String, String>()
                    params["fileId"] = entry.fid
                    params["dt"] = "1"
                    if (sid.isNotBlank()) params["shareId"] = sid
                    val t = apiGet("/open/file/getFileDownloadUrl.action", params)
                    url = parseUrl(t)
                    if (url.isBlank() && err.isBlank()) err = errText(t)
                }
                if (url.isNotBlank()) uiH.post { cb(url, null) }
                else uiH.post { cb(null, "天翼云盘取链失败：" + err.ifBlank { "登录态可能已失效，请重新登录" }) }
            } catch (e: Throwable) {
                uiH.post { cb(null, "天翼云盘取链失败：" + (e.message ?: e.javaClass.simpleName)) }
            }
        }.start()
    }

    private fun parseUrl(t: String): String = try {
        val j = JSONObject(t)
        j.optString("fileDownloadUrl", "").ifBlank { j.optString("downloadUrl", "") }
    } catch (e: Throwable) {
        ""
    }

    private fun errText(t: String): String = try {
        val j = JSONObject(t)
        j.optString("res_message", "").ifBlank { j.optString("errorMsg", "") }.ifBlank { t.take(120) }
    } catch (e: Throwable) {
        t.take(120)
    }

    /** 网页域（cloud.189.cn/api）——带登录 Cookie，无需签名 */
    private fun webGet(pathQuery: String): String {
        val conn = (URL("https://cloud.189.cn" + pathQuery).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json;charset=UTF-8")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("Referer", "https://cloud.189.cn/")
            setRequestProperty("User-Agent", UA)
            val ck = CrossPan.cookieOf("189")
            if (ck.isNotBlank()) setRequestProperty("Cookie", ck)
        }
        return readAll(conn)
    }

    // ==================== 内部 ====================

    /** 分享信息（带缓存） */
    private fun shareInfo(code: String): Info? {
        infoCache[code]?.let { return it }
        val data = LinkedHashMap<String, String>()
        data["shareCode"] = code
        var t = apiPost("/open/share/getShareInfoByCodeV2.action", data)
        // 令牌失效/粘错 → 清掉令牌按匿名重试一次（列目录匿名可行）
        if (t.isNotBlank() && needTokenFallback(t) && CrossPan.tokenOf("189").isNotBlank()) {
            CrossPan.setToken("189", "")
            t = apiPost("/open/share/getShareInfoByCodeV2.action", data)
        }
        if (t.isBlank()) return null
        return try {
            val j = JSONObject(t)
            val rc = j.optString("res_code", "-1")
            if (rc != "0") {
                lastErr = "res_code=" + rc + " " + j.optString("res_message", "")
                return null
            }
            val o = j.optJSONObject("fileInfoAO") ?: j
            val fid = o.optString("fileId", j.optString("fileId", ""))
            if (fid.isBlank()) {
                lastErr = "响应缺少 fileId"
                return null
            }
            val info = Info(
                fid,
                o.optString("fileName", j.optString("fileName", "未命名")),
                o.optString("fileSize", j.optString("fileSize", "0")).toLongOrNull() ?: 0L,
                o.optBoolean("isFolder", false) || o.optInt("isFolder", 0) == 1,
                o.optInt("needAccessCode", 0) == 1,
                o.optString("shareMode", j.optString("shareMode", "1")).ifBlank { "1" }
            )
            infoCache[code] = info
            info
        } catch (e: Throwable) {
            lastErr = "响应解析失败(" + t.take(80) + ")"
            null
        }
    }

    /** ★shareId 只能从 checkAccessCode 拿（正确访问码时回落 shareId） */
    private fun shareIdOf(code: String, pwd: String): String {
        sidCache[code]?.let { if (it.isNotBlank()) return it }
        // 持久化：下载可能在另一个会话（传输页）里发起，缓存不能只在内存
        CrossPan.kvGet("sid_189_" + code).let { if (it.isNotBlank()) { sidCache[code] = it; return it } }
        val data = LinkedHashMap<String, String>()
        data["shareCode"] = code
        data["accessCode"] = pwd
        val t = apiPost("/open/share/checkAccessCode.action", data)
        if (t.isBlank()) return ""
        return try {
            val j = JSONObject(t)
            val sid = j.optString("shareId", "")
            if (j.optString("res_code", "-1") != "0") {
                lastErr = "checkAccessCode res_code=" + j.optString("res_code") + " " + j.optString("res_message", "")
                return ""
            }
            // ★实测：访问码**正确**时响应里没有 success 字段（只有 shareId）；只有错误时才回 success:false
            if (sid.isBlank()) {
                lastErr = "checkAccessCode 未返回 shareId（success=" + j.optBoolean("success", false) + "，访问码不对或分享已失效）"
                return ""
            }
            sidCache[code] = sid
            CrossPan.kvSet("sid_189_" + code, sid)
            sid
        } catch (e: Throwable) {
            lastErr = "checkAccessCode 解析失败(" + t.take(80) + ")"
            ""
        }
    }

    /** 令牌类错误（粘错/过期）→ 触发一次匿名重试 */
    private fun needTokenFallback(t: String): Boolean {
        val s = t.lowercase()
        return s.contains("invalidaccesstoken") || s.contains("invalidsessionkey") ||
            s.contains("invalidtoken") || s.contains("invalid signature") ||
            s.contains("accesstoken is invalid") || s.contains("令牌")
    }

    /** listShareDir（参数与官网 H5 完全一致；shareId/isFolder 都必带） */
    private fun listDir(shareId: String, fileId: String, shareMode: String, pwd: String): List<CrossPan.Entry>? {
        val params = LinkedHashMap<String, String>()
        params["uuid"] = deviceUuid()
        params["shareId"] = shareId
        params["fileId"] = fileId
        params["shareMode"] = shareMode.ifBlank { "1" }
        params["isFolder"] = "true"
        params["iconOption"] = "5"
        params["pageSize"] = "30"
        params["pageNum"] = "1"
        if (pwd.isNotBlank()) params["accessCode"] = pwd
        val t = apiGet("/open/share/listShareDir.action", params)
        if (t.isBlank()) return null
        return try {
            val j = JSONObject(t)
            if (j.optString("res_code", "-1") != "0") {
                lastErr = "res_code=" + j.optString("res_code") + " " + j.optString("res_message", "")
                return null
            }
            val ao = j.optJSONObject("fileListAO") ?: return emptyList()
            val out = ArrayList<CrossPan.Entry>()
            ao.optJSONArray("folderList")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", o.optString("fileId", ""))
                    if (id.isNotBlank()) out.add(
                        CrossPan.Entry(
                            o.optString("name", o.optString("fileName", "文件夹")),
                            0L, true, id, "", "189", ""
                        )
                    )
                }
            }
            ao.optJSONArray("fileList")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", o.optString("fileId", ""))
                    val nm = o.optString("name", o.optString("fileName", ""))
                    val sz = o.optString("size", o.optString("fileSize", "0")).toLongOrNull() ?: 0L
                    out.add(CrossPan.Entry(nm.ifBlank { id }, sz, false, id, "", "189", ""))
                }
            }
            out
        } catch (e: Throwable) {
            lastErr = "响应解析失败(" + t.take(80) + ")"
            null
        }
    }

    // ==================== 签名 + HTTP ====================

    private fun md5(s: String): String {
        val d = MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder()
        for (b in d) sb.append(String.format("%02x", b))
        return sb.toString()
    }

    /** Signature = md5( 排序后的 k=v 以 & 拼接 )，集合 = {AccessToken, Timestamp} ∪ 参数 */
    private fun signature(params: Map<String, String>): String {
        val items = params.entries.map { it.key + "=" + it.value }
        return md5(items.sorted().joinToString("&"))
    }

    private fun baseHeaders(conn: HttpURLConnection) {
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("Accept", "application/json;charset=UTF-8")
        conn.setRequestProperty("Accept-Encoding", "identity")
        conn.setRequestProperty("Referer", "https://h5.cloud.189.cn/")
        conn.setRequestProperty("User-Agent", UA)
        conn.setRequestProperty("X-Request-ID", UUID.randomUUID().toString().replace("-", ""))
        val ck = CrossPan.cookieOf("189")
        if (ck.isNotBlank()) conn.setRequestProperty("Cookie", ck)
    }

    private fun readAll(conn: HttpURLConnection): String = try {
        val s = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        s?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
    } catch (e: Throwable) {
        lastErr = "响应读取异常：" + (e.message ?: e.javaClass.simpleName)
        ""
    } finally {
        runCatching { conn.disconnect() }
    }

    private fun apiGet(path: String, params: LinkedHashMap<String, String>): String {
        val token = CrossPan.tokenOf("189")
        val ts = System.currentTimeMillis().toString()
        val signMap = LinkedHashMap<String, String>()
        signMap["AccessToken"] = token
        signMap["Timestamp"] = ts
        signMap.putAll(params)
        val sig = signature(signMap)
        val q = params.entries.joinToString("&") { enc(it.key) + "=" + enc(it.value) }
        val conn = (URL(API + path + "?" + q).openConnection() as HttpURLConnection).apply {
            baseHeaders(this)
            setRequestProperty("AccessToken", token)
            setRequestProperty("Timestamp", ts)
            setRequestProperty("Signature", sig)
            setRequestProperty("Sign-Type", "1")
        }
        return readAll(conn)
    }

    private fun apiPost(path: String, data: LinkedHashMap<String, String>): String {
        val token = CrossPan.tokenOf("189")
        val ts = System.currentTimeMillis().toString()
        val signMap = LinkedHashMap<String, String>()
        signMap["AccessToken"] = token
        signMap["Timestamp"] = ts
        signMap.putAll(data)
        val sig = signature(signMap)
        val body = data.entries.joinToString("&") { enc(it.key) + "=" + enc(it.value) }
        val conn = (URL(API + path).openConnection() as HttpURLConnection).apply {
            baseHeaders(this)
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("AccessToken", token)
            setRequestProperty("Timestamp", ts)
            setRequestProperty("Signature", sig)
            setRequestProperty("Sign-Type", "1")
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        } catch (e: Throwable) {
            lastErr = "请求发送异常：" + (e.message ?: e.javaClass.simpleName)
            runCatching { conn.disconnect() }
            return ""
        }
        return readAll(conn)
    }

    /** 列目录用的 uuid（官网 H5 持久化在 localStorage；这里也持久化） */
    private fun deviceUuid(): String {
        val k = "uuid_189"
        var v = CrossPan.kvGet(k)
        if (v.isBlank()) {
            v = UUID.randomUUID().toString().replace("-", "")
            CrossPan.kvSet(k, v)
        }
        return v
    }

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")
}
