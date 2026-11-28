package com.pan.mobile.net

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.zip.GZIPInputStream

/**
 * 蓝奏云「下载前取链」专用工具 —— 只服务跨盘下载里 disk == "lanzou" 的任务。
 *
 * 背景：蓝奏的 /file/xxx 直链在缺少 down_ip Cookie、或命中 WAF 时，会返回 acw_sc__v2 挑战页
 *      （HTML，且常被 gzip 压缩）。旧实现直接把它写盘 → 下载得到的「文件」只有几 KB，
 *      与网页上显示的大小/内容完全不一致。
 *
 * 这里把浏览器会自动做的三件事在本地重放一遍：
 *   1) 带上 down_ip=1（+ 已经算出的 acw_sc__v2）；
 *   2) 响应里出现 arg1 挑战 → 本地算出 acw_sc__v2 → 带上重试；
 *   3) 跟随 30x，拿到真正的 CDN 直链。
 *
 * 隔离说明：本文件不被 123 云盘（非 cross 任务）与 夸克/UC（cross 且 disk != lanzou）
 *      的下载路径引用，二者的行为与改动前完全一致。
 */
object LanzouFetch {

    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    /** 与蓝奏挑战页 JS 里的数组完全一致（0xf,0x23,0x1d,...） */
    private val POS = intArrayOf(
        15, 35, 29, 24, 33, 16, 1, 38, 10, 9, 19, 31, 40, 27, 22, 23, 25, 13, 6, 11,
        39, 18, 20, 8, 14, 21, 32, 26, 2, 30, 7, 4, 17, 5, 3, 28, 34, 37, 12, 36
    )
    private const val MASK = "3000176000856006061501533003690027800375"

    /** 蓝奏 /file 页的镜像域名（API 下发的 dom 可能是已停解析的死域，如 developer4.lanrar.com） */
    private val FILE_MIRRORS = listOf(
        "www.lanzoue.com", "www.lanzoui.com", "www.lanzoux.com",
        "www.lanzouw.com", "www.lanzouu.com", "www.lanzouo.com", "www.lanzouy.com"
    )

    /** 把主机换成第 nth 个镜像域（保留原始路径/查询）；越界或同域返回 null */
    private fun swapFileHost(u: String, nth: Int): String? {
        if (nth >= FILE_MIRRORS.size) return null
        val uri = runCatching { URI(u) }.getOrNull() ?: return null
        val host = uri.host ?: return null
        val target = FILE_MIRRORS[nth]
        if (host == target) return null
        val path = uri.rawPath ?: return null
        val sb = StringBuilder()
        sb.append(uri.scheme ?: "https").append("://").append(target)
        if (uri.port > 0) sb.append(':').append(uri.port)
        sb.append(path)
        if (!uri.rawQuery.isNullOrEmpty()) sb.append('?').append(uri.rawQuery)
        return sb.toString()
    }

    @Volatile
    private var acw: String = ""

    /** 蓝奏下载请求应带的 Cookie（CrossPan.buildDownloadCookie 在 type=="lanzou" 时读它） */
    fun cookieHeader(): String =
        if (acw.isEmpty()) "down_ip=1" else "down_ip=1; acw_sc__v2=$acw"

    /** 下载请求的 Referer：用真实域名（原来写死 www.lanzou.com，风控会按域名关联拦截） */
    fun refererOf(url: String): String {
        val h = runCatching { URI(url).host }.getOrNull()
        return if (h.isNullOrBlank()) "https://www.lanzoux.com/" else "https://$h/"
    }

    /**
     * 把分享直链换成「可直接下载的地址」。
     * 失败一律抛异常 → 由任务层标记为失败（绝不把网页当成文件落盘）。
     */
    fun resolve(url: String): String {
        var round = 0
        while (round < 3) {
            var cur = url
            var hop = 0
            var hostFix = 0
            while (hop < 6) {
                val c = (URL(cur).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 20000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", UA)
                    setRequestProperty("Accept", "*/*")
                    setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
                    setRequestProperty("Accept-Encoding", "identity")
                    setRequestProperty("Cookie", cookieHeader())
                    setRequestProperty("Referer", refererOf(url))
                }
                try {
                    c.connect()
                } catch (e: java.net.UnknownHostException) {
                    // ★蓝奏 API 下发的 dom 可能已停解析（实测 developer4.lanrar.com 已死）
                    //   → 换成可达镜像域，同一 /file/ 路径重试
                    runCatching { c.disconnect() }
                    val sw = swapFileHost(cur, hostFix++)
                    if (sw == null) throw e
                    cur = sw
                    hop++
                    continue
                }
                val code = c.responseCode

                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: ""
                    c.disconnect()
                    if (loc.isBlank()) throw IllegalStateException("蓝奏云直链跳转地址为空")
                    cur = abs(cur, loc)
                    hop++
                    continue
                }

                val ctype = (c.getHeaderField("Content-Type") ?: "").lowercase()
                val cenc = (c.getHeaderField("Content-Encoding") ?: "").lowercase()
                val maybeText = ctype.contains("html") || ctype.contains("text") || cenc.contains("gzip")
                if (code in 200..299 && !maybeText) {
                    c.disconnect()
                    return cur          // 已经是真文件，交给原下载逻辑
                }

                val head = (if (code in 200..299) c.inputStream else c.errorStream)
                    ?.use { readHead(it, 65536) }
                c.disconnect()
                val text = decode(head ?: ByteArray(0), cenc)
                val arg1 = Regex("arg1\\s*=\\s*'([^']+)'").find(text)?.groupValues?.get(1)
                if (arg1 != null) {
                    acw = acwScV2(arg1)  // 过挑战成功，带新 Cookie 重来一轮
                    round++
                    break
                }
                if (code !in 200..299) throw IllegalStateException("蓝奏云下载失败：HTTP $code")
                if (ctype.contains("html")) {
                    throw IllegalStateException("蓝奏云返回的是网页而不是文件：" + brief(text))
                }
                return cur
            }
            if (hop >= 6) throw IllegalStateException("蓝奏云直链跳转次数过多")
        }
        throw IllegalStateException("蓝奏云风控校验未通过（acw_sc__v2）")
    }

    /** acw_sc__v2 = 按 POS 重排 arg1，再与 MASK 逐字节异或（与参考实现一致） */
    fun acwScV2(arg1: String): String {
        val out = CharArray(POS.size)
        for (i in arg1.indices) {
            val ch = arg1[i]
            for (j in POS.indices) if (POS[j] == i + 1) out[j] = ch
        }
        val arg2 = String(out)
        val sb = StringBuilder()
        var i = 0
        while (i + 1 < arg2.length && i + 1 < MASK.length) {
            val a = arg2.substring(i, i + 2).toIntOrNull(16)
            val b = MASK.substring(i, i + 2).toIntOrNull(16)
            if (a != null && b != null) sb.append((a xor b).toString(16).padStart(2, '0'))
            i += 2
        }
        return sb.toString()
    }

    private fun abs(base: String, loc: String): String {
        if (loc.startsWith("http://") || loc.startsWith("https://")) return loc
        return runCatching { URI(base).resolve(loc).toString() }.getOrDefault(loc)
    }

    private fun readHead(ins: InputStream, max: Int): ByteArray {
        val buf = ByteArray(max)
        var n = 0
        while (n < max) {
            val r = ins.read(buf, n, max - n)
            if (r <= 0) break
            n += r
        }
        return buf.copyOf(n)
    }

    /** 响应体可能是 gzip（蓝奏的 WAF 页无视 Accept-Encoding 也常回 gzip），必要时先解压 */
    private fun decode(raw: ByteArray, cenc: String): String {
        var b = raw
        val gz = cenc.contains("gzip") ||
            (b.size > 2 && b[0] == 0x1F.toByte() && b[1] == 0x8B.toByte())
        if (gz) {
            b = runCatching {
                GZIPInputStream(ByteArrayInputStream(b)).use { readHead(it, 131072) }
            }.getOrDefault(b)
        }
        return String(b, Charsets.UTF_8)
    }

    private fun brief(text: String): String =
        text.replace(Regex("\\s+"), " ").trim().take(60)
}
