package com.pan.mobile.net

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * 跨盘模块（夸克 / UC）——移植旧工程 CrossPan.java + assets/crosspan.js 的核心逻辑，去掉 WebView 依赖。
 *
 * 流程：检测类型 → 提取候选 share code → sharepage/token 取 stoken → sharepage/detail 列目录 →
 *       file/download 取直链 → CDN 直连下载（浏览器 UA + Referer + 链路 Cookie）。
 *
 * 登录 Cookie 存在 prefs（crosspan）：cookie_quark / cookie_uc；大文件转存回自己网盘需要它。
 */
object CrossPan {

    data class Entry(
        val name: String,
        val size: Long,
        val isDir: Boolean,
        val fid: String,
        val ftoken: String,
        val disk: String,
        val directUrl: String = "",
        /** 目录展开用导航标识（百度=目录 path；为空时退回 fid） */
        val nav: String = ""
    )

    private const val API_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/122.0.0.0 Mobile Safari/537.36"
    const val DOWNLOAD_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "quark-cloud-drive/3.20.0 Chrome/112.0.5615.165 Electron/24.1.3.8 Safari/537.36 " +
            "Channel/pckk_other_ch"

    private val uiH = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(4)

    private var appCtx: Context? = null
    private val chainCookies = ConcurrentHashMap<String, String>()

    // 当前解析会话（resolve 成功后更新）
    @Volatile private var sessionType = ""
    @Volatile private var sessionKey = ""
    @Volatile private var sessionStoken = ""
    @Volatile private var sessionPwd = ""
    @Volatile private var sessionSource = ""

    fun setSourceLink(link: String) { sessionSource = link }

    fun init(ctx: Context) {
        if (appCtx == null) appCtx = ctx.applicationContext
    }


    private fun prefs() = appCtx?.getSharedPreferences("crosspan", Context.MODE_PRIVATE)

    /** 供自动拉起授权页使用（可能为 null） */
    fun appContextSafe(): Context? = appCtx

    /** 稳定的设备标识（百度等接口需要；持久化，一次生成长期复用） */
    fun deviceId(): String {
        val p = prefs()
        var v = p?.getString("devuid", "") ?: ""
        if (v.isBlank()) {
            v = java.util.UUID.randomUUID().toString().replace("-", "").uppercase() + "|PAN"
            p?.edit()?.putString("devuid", v)?.apply()
        }
        return v
    }

    fun cookieOf(type: String): String = prefs()?.getString("cookie_$type", "") ?: ""

    fun setCookie(type: String, raw: String) {
        prefs()?.edit()?.putString("cookie_$type", raw.trim())?.apply()
    }

    /** 登录令牌（天翼 accessToken 等），与 Cookie 分开存 */
    fun tokenOf(type: String): String = prefs()?.getString("token_$type", "") ?: ""

    fun setToken(type: String, raw: String) {
        prefs()?.edit()?.putString("token_$type", raw.trim())?.apply()
    }

    /** 通用 KV（天翼列目录 uuid 这类） */
    fun kvGet(k: String): String = prefs()?.getString(k, "") ?: ""

    fun kvSet(k: String, v: String) {
        prefs()?.edit()?.putString(k, v)?.apply()
    }

    // ==================== 识别 ====================

    fun detect(text: String): String {
        if (text.isBlank()) return ""
        if (Regex("(?i)quark\\.cn|myquark\\.cn|quark://|qkcloudlink://").containsMatchIn(text)) return "quark"
        if (Regex("(?i)drive\\.uc\\.cn|fast\\.uc\\.cn|ucdrive://|uclink2?:|ucweb:|ucpro:").containsMatchIn(text)) return "uc"
        if (Regex("(?i)lanzou[a-z]{0,2}\\.com").containsMatchIn(text)) return "lanzou"
        if (Regex("(?i)cloud\\.189\\.cn|189\\.cn|cloud189:|t\\.y\\.cn").containsMatchIn(text)) return "189"
        if (Regex("(?i)(?:yun|caiyun)\\.139\\.com|c\\.139\\.com|mcloud://|hecaiyun://|caiyun\\.feixin\\.10086\\.cn|dx\\.10086\\.cn").containsMatchIn(text)) return "mcloud"
        if (Regex("(?i)pan\\.baidu\\.com|yun\\.baidu\\.com|eyun\\.baidu\\.com|baiduyun://|bdnetdisk://").containsMatchIn(text)) return "baidu"
        return ""
    }

    fun displayName(type: String): String = when (type) {
        "quark" -> "夸克"
        "uc" -> "UC"
        "mcloud" -> "移动云盘"
        "feiji" -> "小飞机网盘"
        "ilanzou" -> "蓝奏云优享版"
        "lanzou" -> "蓝奏云"
        "guangya" -> "光鸭云盘"
        "baidu" -> "百度网盘"
        "189" -> "天翼云盘"
        else -> type.ifBlank { "跨盘" }
    }

    fun candidates(text: String): List<String> {
        val out = ArrayList<String>()
        fun add(v: String?) {
            if (v != null && v.isNotBlank() && !out.contains(v)) out.add(v)
        }
        val src = decodeSoft(text)
        val r1 = Regex(
            "(?:pwd_id|pwdId|share_id|shareId|share_key|shareKey|share_token|shareCode)[^A-Za-z0-9]{1,10}([A-Za-z0-9_-]{6,64})",
            RegexOption.IGNORE_CASE
        )
        r1.findAll(src).forEach { add(it.groupValues[1]) }
        val r2 = Regex(
            "(?:/s/|/t/|shareCode=|sharecode=)([A-Za-z0-9_-]{4,64})",
            RegexOption.IGNORE_CASE
        )
        r2.findAll(src).forEach { add(it.groupValues[1]) }
        val rLanzou = Regex("(?i)lanzou[a-z]{0,2}\\.com/(?:tp/)?([A-Za-z0-9_-]{4,64})")
        rLanzou.findAll(src).forEach { add(it.groupValues[1]) }
        // 移动云盘：/w/i/<id>、/m/a/s/<id>、/m/i?<id>（手机端分享页就是这种）、linkId=<id>
        val rMcloud = Regex("(?i)(?:/w/i/|/m/a/s/|/m/i[?/]|linkId=|linkID=)([A-Za-z0-9_-]{4,64})")
        rMcloud.findAll(src).forEach { add(it.groupValues[1]) }
        // 百度网盘：surl=<码> / /s/<码>（r2 已盖 /s/）；天翼云盘：code=<码>
        Regex("(?i)surl=([A-Za-z0-9_-]{4,64})").findAll(src).forEach { add(it.groupValues[1]) }
        Regex("(?i)code=([A-Za-z0-9_-]{6,64})").findAll(src).forEach { add(it.groupValues[1]) }
        val r32 = Regex(
            "(?:quark|qkcloudlink|uclink2?|ucweb|ucpro)://[^/]*/([0-9a-f]{32})",
            RegexOption.IGNORE_CASE
        )
        r32.findAll(src).forEach { add(it.groupValues[1]) }
        val r12 = Regex("(?:^|[^0-9a-f])([0-9a-f]{12})(?![0-9a-f])", RegexOption.IGNORE_CASE)
        r12.findAll(src).forEach { add(it.groupValues[1]) }
        // 移动云盘深链兜底：mcloud://…?xxx 或 #/m/i?xxx 这类，直接取 URL 里 8~32 位的字母数字段
        if (detect(text) == "mcloud" && out.isEmpty()) {
            val tail = text.substringAfter("://", text)
            Regex("[A-Za-z0-9]{8,32}").findAll(tail).forEach { add(it.value) }
            Regex("[?&#/]([A-Za-z0-9]{8,32})").findAll(text).forEach { add(it.groupValues[1]) }
        }
        // 移动云盘深链：mcloud://sharelink?linkID=xxx / mcloud://outLinks?xxx / hecaiyun://…
        Regex("(?i)(?:sharelink|outlinks)[/?#]*(?:[^?]*?[?&#])?(?:linkI[Dd]|id|code)=([A-Za-z0-9_-]{4,64})").findAll(src).forEach { add(it.groupValues[1]) }
        // 移动云盘深链兜底：mcloud://… 或 #/m/i?xxx 这类，直接取 URL 里 8~32 位的字母数字段
        if (detect(text) == "mcloud" && out.isEmpty()) {
            val tail = text.substringAfter("://", text)
            Regex("[A-Za-z0-9]{8,32}").findAll(tail).forEach { add(it.value) }
            Regex("[?&#/]([A-Za-z0-9]{8,32})").findAll(text).forEach { add(it.groupValues[1]) }
        }
        // 天翼深链兜底：cloud189://… / 任意 189 host 的末段
        if (detect(text) == "189" && out.isEmpty()) {
            Regex("(?i)(?:cloud189|ecloud)://[^\\s]*?[/?=]([A-Za-z0-9_-]{6,32})").findAll(src).forEach { add(it.groupValues[1]) }
            Regex("(?i)189\\.cn/[^\\s/?#]*?([A-Za-z0-9_-]{6,32})").findAll(src).forEach { add(it.groupValues[1]) }
            if (out.isEmpty()) Regex("[A-Za-z0-9_-]{8,32}").findAll(src.substringAfter("://", src)).forEach { add(it.value) }
        }
        // 百度深链兜底
        if (detect(text) == "baidu" && out.isEmpty()) {
            Regex("(?i)(?:surl=|/s/1?)([A-Za-z0-9_-]{4,32})").findAll(src).forEach { add(it.groupValues[1]) }
            if (out.isEmpty()) Regex("[A-Za-z0-9_-]{6,32}").findAll(src.substringAfter("://", src)).forEach { add(it.value) }
        }
        // ★ 百度 bdnetdisk 深链：surl 才是分享码本体；
        //   shareid/shareuk 是数字 id（会被通用规则抓成候选 → 列目录 errno=140「啊哦，链接出错了」）
        if (detect(text) == "baidu") {
            val s1 = Regex("(?i)surl=([A-Za-z0-9_-]{4,64})").find(src)?.groupValues?.get(1)
            if (!s1.isNullOrBlank()) {
                out.remove(s1)
                out.add(0, s1)
                out.removeAll { it != s1 && it.matches(Regex("^[0-9]{6,}$")) }
            }
        }
        return out
    }

    private fun decodeSoft(s0: String): String {
        var v = s0
        for (r in 0 until 6) {
            if (!v.contains("%")) break
            val prev = v
            try {
                v = java.net.URLDecoder.decode(v, "UTF-8")
            } catch (e: Exception) {
                v = v.replace(Regex("%(?![0-9A-Fa-f]{2})"), "%25")
                try {
                    v = java.net.URLDecoder.decode(v, "UTF-8")
                } catch (e2: Exception) {
                    break
                }
            }
            if (v == prev) break
        }
        return v
    }

    // ==================== 网络 ====================

    private fun request(
        method: String,
        url: String,
        body: String?,
        cookie: String,
        download: Boolean = false
    ): JSONObject? {
        val conn = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: Exception) {
            return null
        }
        try {
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.instanceFollowRedirects = true
            conn.requestMethod = method
            conn.setRequestProperty("user-agent", if (download) DOWNLOAD_UA else API_UA)
            conn.setRequestProperty("accept", if (download) "*/*" else "application/json, text/plain, */*")
            conn.setRequestProperty("accept-language", "zh-CN,zh;q=0.9")
            if (download) {
                conn.setRequestProperty("accept-encoding", "identity")
                conn.setRequestProperty("sec-fetch-dest", "empty")
                conn.setRequestProperty("sec-fetch-mode", "cors")
                conn.setRequestProperty("sec-fetch-site", "cross-site")
            }
            if (url.contains("uc.cn")) {
                conn.setRequestProperty("Origin", "https://drive.uc.cn")
                conn.setRequestProperty("Referer", "https://drive.uc.cn/")
            } else {
                conn.setRequestProperty("Origin", "https://pan.quark.cn")
                conn.setRequestProperty("Referer", "https://pan.quark.cn/")
            }
            if (cookie.isNotEmpty()) conn.setRequestProperty("Cookie", cookie)
            if (body != null) {
                conn.setRequestProperty("content-type", "application/json")
                conn.doOutput = true
            }
            if (body != null) conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            // ★实测：响应头就绪后再抓 Set-Cookie（早抓会漏，UC 的 __puus 恰在响应里下发）
            captureSetCookies(url, conn)
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            return try {
                JSONObject(text)
            } catch (e: Exception) {
                null
            }
        } catch (e: Exception) {
            return null
        } finally {
            try {
                conn.disconnect()
            } catch (ig: Throwable) {
            }
        }
    }

    private fun captureSetCookies(url: String, conn: HttpURLConnection) {
        try {
            val scs = conn.headerFields.entries
                .firstOrNull { it.key != null && it.key.equals("Set-Cookie", true) }?.value
                ?: return
            val type = when {
                url.contains("uc.cn") -> "uc"
                url.contains("quark.cn") -> "quark"
                else -> ""
            }
            val fresh = LinkedHashMap<String, String>()
            for (sc in scs) {
                val v = (sc ?: "").split(";")[0].trim()
                if (v.isEmpty()) continue
                val eq = v.indexOf('=')
                if (eq > 0) {
                    val k = v.substring(0, eq).trim()
                    if (k.isNotEmpty()) {
                        fresh[k] = v.substring(eq + 1).trim()
                        chainCookies[k] = v.substring(eq + 1).trim()
                    }
                }
            }
            // ★链路 Cookie（含 UC 下载回调必需的 __puus）固化进存储：
            //   ① CDN 下载要带它才不 403（require login/auth miss）② 重启后重试任务仍可用
            if (fresh.isNotEmpty() && type.isNotEmpty()) {
                val p = prefs() ?: return
                val old = p.getString("cookie_$type", "") ?: ""
                val pairs = LinkedHashMap<String, String>()
                for (seg in old.split(";")) {
                    val s2 = seg.trim()
                    if (s2.isEmpty()) continue
                    val eq2 = s2.indexOf('=')
                    if (eq2 > 0) pairs[s2.substring(0, eq2).trim()] = s2.substring(eq2 + 1).trim()
                }
                for ((k, v) in fresh) pairs[k] = v
                val sb = StringBuilder()
                for ((k, v) in pairs) {
                    if (sb.isNotEmpty()) sb.append("; ")
                    sb.append(k).append('=').append(v)
                }
                p.edit().putString("cookie_$type", sb.toString()).apply()
            }
        } catch (ig: Throwable) {
        }
    }

    fun buildDownloadCookie(type: String, url: String): String {
        // 蓝奏云走专用 Cookie（down_ip=1 + acw_sc__v2），不掺夸克/UC 的 chain cookie
        if (type == "lanzou") return LanzouFetch.cookieHeader()
        // 移动云盘：直链走 CDN，不需要把 Authorization 当 Cookie 带出去
        if (type == "mcloud") return ""
        // 百度 CDN：★实测必须带登录 Cookie（配合 Tasks 里的 App UA），否则一律 403
        if (type == "baidu") return cookieOf("baidu")
        val cb = StringBuilder(cookieOf(type))
        for ((k, v) in chainCookies) {
            if (cb.isNotEmpty()) cb.append("; ")
            cb.append(k).append('=').append(v)
        }
        return cb.toString()
    }

    // ==================== 解析分享 ====================

    fun sessionKey(): String = sessionKey

    fun sessionPwd(): String = sessionPwd

    /** 目录展开用的“导航标识”：夸克/UC/移动/天翼直接用 fid；百度需要目录 path（fid 是打包串） */
    fun navIdOf(e: Entry): String =
        if (e.disk == "baidu" && e.nav.isNotBlank()) e.nav else e.fid

    // ==================== 直链刷新（下载 403/404 兜底） ====================

    /** 已发出的跨盘直链 → 重新取链钩子（各网盘模块注册；Tasks 在下载被拒时调用） */
    private val refreshHooks = java.util.Collections.synchronizedMap(
        object : java.util.LinkedHashMap<String, (String) -> String?>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, (String) -> String?>): Boolean =
                size > 40
        }
    )

    fun registerRefresh(url: String, hook: (String) -> String?) {
        if (url.isNotBlank()) refreshHooks[url] = hook
    }

    /** 重新取链：拿不到新链返回 null（网络阻塞调用，勿在主线程使用） */
    fun refreshDownloadUrl(oldUrl: String): String? =
        try {
            refreshHooks[oldUrl]?.invoke(oldUrl)?.takeIf { it.isNotBlank() }
        } catch (t: Throwable) {
            null
        }

    fun resolve(
        type: String,
        key: String,
        pwd: String,
        pdir: String = "0",
        cb: (entries: List<Entry>, err: String?) -> Unit
    ) {
        if (key.isBlank() || type.isBlank()) {
            uiH.post { cb(emptyList(), "缺少分享码") }
            return
        }
        sessionType = type
        sessionKey = key
        sessionPwd = pwd
        if (type == "mcloud") {
            McloudPan.resolve(sessionSource.ifBlank { key }, key, pwd, pdir, cb)
            return
        }
        if (type == "189") {
            EcloudPan.resolve(sessionSource.ifBlank { key }, key, pwd, pdir, cb)
            return
        }
        if (type == "baidu") {
            BaiduPan.resolve(sessionSource.ifBlank { key }, key, pwd, pdir, cb)
            return
        }
        if (type == "lanzou") {
            LanzouPan.resolve(sessionSource.ifBlank { key }, key, pwd, cb)
            return
        }
        val host = if (type == "uc")
            "https://pc-api.uc.cn/1/clouddrive" else "https://drive-pc.quark.cn/1/clouddrive"
        val pr = if (type == "uc") "UCBrowser" else "ucpro"
        val tokenUrl = if (type == "uc") {
            "https://pc-api.uc.cn/1/clouddrive/share/sharepage/token?entry=ft&fr=pc&pr=UCBrowser"
        } else {
            "https://drive-pc.quark.cn/1/clouddrive/share/sharepage/token?pr=ucpro&fr=pc"
        }
        val tokenBody = if (type == "uc") {
            JSONObject().put("share_for_transfer", true).put("pwd_id", key).put("passcode", pwd).toString()
        } else {
            JSONObject().put("pwd_id", key).put("passcode", pwd).toString()
        }
        pool.execute {
            val cookie = cookieOf(type)
            val tk = request("POST", tokenUrl, tokenBody, cookie)
            val stoken = tk?.optJSONObject("data")?.optString("stoken", "") ?: ""
            if (stoken.isEmpty()) {
                uiH.post { cb(emptyList(), tk?.optString("message", "")?.ifBlank { "分享为空或需提取码/已失效" } ?: "分享为空或需提取码/已失效") }
                return@execute
            }
            sessionStoken = stoken
            val detailUrl = host + "/share/sharepage/detail?pr=$pr&fr=pc" +
                "&pwd_id=" + enc(key) + "&stoken=" + enc(stoken) + "&pdir_fid=" + enc(pdir) +
                "&force=0&_page=1&_size=200&_sort=file_type:asc&_fetch_banner=0&_fetch_share=0&_fetch_total=1"
            val detail = request("GET", detailUrl, null, cookie)
            val arr = detail?.optJSONObject("data")?.optJSONArray("list") ?: JSONArray()
            val list = ArrayList<Entry>()
            for (i in 0 until arr.length()) {
                val f = arr.optJSONObject(i) ?: continue
                val isDir = f.optBoolean("dir", false) || !f.optBoolean("file", true)
                list.add(
                    Entry(
                        f.optString("file_name", f.optString("name", "未命名")),
                        f.optLong("size", 0L),
                        isDir,
                        f.optString("fid", f.optString("file_id", "")),
                        f.optString("share_fid_token", ""),
                        type
                    )
                )
            }
            val error = if (list.isEmpty())
                (detail?.optString("message", "")?.ifBlank { "分享为空" }) else null
            uiH.post { cb(list, error) }
        }
    }

    fun openDir(pdir: String, cb: (entries: List<Entry>, err: String?) -> Unit) {
        resolve(sessionType, sessionKey, sessionPwd, pdir, cb)
    }

    // ==================== 取直链 ====================

    fun downloadUrl(entry: Entry, cb: (link: String?, err: String?) -> Unit) {
        if (entry.disk == "lanzou") { LanzouPan.downloadUrl(entry, cb); return }
        if (entry.disk == "mcloud") { McloudPan.downloadUrl(entry, cb); return }
        if (entry.disk == "189") { EcloudPan.downloadUrl(entry, cb); return }
        if (entry.disk == "baidu") { BaiduPan.downloadUrl(entry, cb); return }
        pool.execute {
            val host = if (entry.disk == "uc")
                "https://pc-api.uc.cn/1/clouddrive" else "https://drive-pc.quark.cn/1/clouddrive"
            val pr = if (entry.disk == "uc") "UCBrowser" else "ucpro"
            val bases = if (entry.disk == "quark") {
                listOf(host + "/file/download?pr=UCFR&fr=pc", host + "/file/download?pr=ucpro&fr=pc")
            } else {
                listOf(host + "/file/download?pr=UCFR&fr=pc", host + "/file/download?pr=UCBrowser&fr=pc")
            }
            val body = JSONObject()
                .put("fids", JSONArray().put(entry.fid))
                .put("pwd_id", sessionKey)
                .put("stoken", sessionStoken)
                .apply { if (entry.ftoken.isNotEmpty()) put("fids_token", JSONArray().put(entry.ftoken)) }
                .toString()
            var link = ""
            for (u in bases) {
                val d = request("POST", u, body, cookieOf(entry.disk), download = true)
                val arr = d?.optJSONArray("data") ?: JSONArray()
                if (arr.length() > 0) {
                    val o = arr.optJSONObject(0)
                    link = o?.optString("download_url", o?.optString("downloadUrl", "") ?: "") ?: ""
                }
                if (link.isNotEmpty()) break
            }
            uiH.post {
                if (link.isNotEmpty()) cb(link, null)
                else cb(null, "取链失败：文件较大时请在「我的」页粘贴" + (if (entry.disk == "quark") "夸克" else "UC") + " Cookie 后重试")
            }
        }
    }

    // ==================== CDN 下载 ====================

    fun startDownload(
        ctx: Context,
        url: String,
        name: String,
        size: Long,
        cb: (ok: Boolean, msg: String) -> Unit
    ) {
        if (url.isBlank()) {
            cb(false, "链接为空")
            return
        }
        pool.execute {
            var gcount = 0L
            var uri: Uri? = null
            var file: File? = null
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("user-agent", DOWNLOAD_UA)
                conn.setRequestProperty("accept", "*/*")
                conn.setRequestProperty("accept-language", "zh-CN,zh;q=0.9")
                conn.setRequestProperty("accept-encoding", "identity")
                conn.setRequestProperty("sec-fetch-dest", "empty")
                conn.setRequestProperty("sec-fetch-mode", "cors")
                conn.setRequestProperty("sec-fetch-site", "cross-site")
                conn.setRequestProperty("Referer", "https://pan.quark.cn/")
                conn.setRequestProperty("Origin", "https://pan.quark.cn")
                val ck = buildDownloadCookie("", url)
                if (ck.isNotEmpty()) conn.setRequestProperty("Cookie", ck)
                val code = conn.responseCode
                if (code < 200 || code >= 300) {
                    val hint = if (code == 412) "（CDN 拒绝，请刷新分享页后重试）"
                    else if (code == 401 || code == 403) "（登录态失效，请重新获取该网盘 Cookie）"
                    else ""
                    uiH.post { cb(false, "HTTP $code$hint") }
                    return@execute
                }
                val outName = name.ifBlank { "cross_" + System.currentTimeMillis() }
                val root = DownloadPaths.ensure()
                if (root != null) {
                    file = File(root, DownloadPaths.sanitize(outName))
                    uri = Uri.fromFile(file)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val cv = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, outName)
                        put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/123网盘")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                    if (uri == null) {
                        uiH.post { cb(false, "落盘失败") }
                        return@execute
                    }
                } else {
                    val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir
                    file = File(dir, outName)
                    uri = Uri.fromFile(file)
                }
                val out = if (file != null)
                    file!!.outputStream()
                else ctx.contentResolver.openOutputStream(uri!!)
                if (out == null) {
                    uiH.post { cb(false, "落盘失败") }
                    return@execute
                }
                conn.inputStream.use { ins ->
                    out.use { os ->
                        val buf = ByteArray(64 * 1024)
                        var n = ins.read(buf)
                        while (n > 0) {
                            os.write(buf, 0, n)
                            gcount += n
                            n = ins.read(buf)
                        }
                    }
                }
                if (file == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri != null) {
                    ctx.contentResolver.update(uri!!, ContentValues().apply {
                        put(MediaStore.Downloads.IS_PENDING, 0)
                    }, null, null)
                }
                uiH.post { cb(true, "") }
            } catch (e: Exception) {
                runCatching { if (uri != null) ctx.contentResolver.delete(uri, null, null) }
                uiH.post { cb(false, (e.message ?: e.javaClass.simpleName)) }
            }
        }
    }

    private fun enc(v: String): String = java.net.URLEncoder.encode(v, "UTF-8")
}
