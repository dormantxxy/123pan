package com.pan.mobile.net

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import com.pan.mobile.model.PanFile
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * 传输任务（下载 / 上传）—— 对应原版「传输」页的真实任务列表。
 *
 * 下载：支持 暂停 / 继续（Range 断点续传）/ 取消。
 *   Android 10+ 落盘系统「下载」目录（MediaStore，IS_PENDING 对齐）；
 *   Android 9- 落盘应用私有下载目录。
 *
 * 上传任务随后与 UploadManager 一起接入（kind=1）。
 */
object Tasks {

    private const val PREF = "pan_tasks"

    enum class St { QUEUED, RUNNING, PAUSED, DONE, FAILED }

    const val KIND_DOWNLOAD = 0
    const val KIND_UPLOAD = 1

    /** 百度预览通道分块大小：官方 App 抓包实测 256KB/块（大跨度 Range 会被 CDN 403 hitcode:104） */
    private const val BAIDU_CHUNK = 262144L

    class Task(
        val id: Long,
        val fileId: Long,
        val name: String,
        var size: Long,
        val kind: Int,
        val parentFileId: Long = 0L
    ) {
        @Volatile var url: String = ""
        @Volatile var done: Long = 0
        @Volatile var st: St = St.QUEUED
        @Volatile var err: String? = null
        @Volatile var speed: Long = 0
        @Volatile var stop: Boolean = false           // 取消
        @Volatile var paused: Boolean = false

        /** 跨盘（夸克/UC）下载标记与所属网盘 */
        @Volatile var cross: Boolean = false
        @Volatile var disk: String = ""

        /** 百度下载重试次数（预览通道 CDN 失败后自动重试 / 刷新直链） */
        @Volatile var baiduTries: Int = 0

        /** 下载落盘位置 */
        @Volatile var uri: Uri? = null
        @Volatile var file: File? = null

        val progress: Int
            get() = if (size > 0) ((done * 100) / size).toInt().coerceIn(0, 100) else 0

        val running: Boolean get() = st == St.RUNNING || st == St.QUEUED
    }

    /** 最新任务在前 */
    val list = CopyOnWriteArrayList<Task>()

    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private val seq = AtomicLong(System.currentTimeMillis())

    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun addListener(l: () -> Unit) {
        listeners.addIfAbsent(l)
    }

    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    /** 最近一次使用的应用上下文（通知 + 持久化用） */
    private var appCtx: Context? = null
    private var lastSave = 0L

    private fun changed() {
        val snapshot = listeners.toList()
        main.post {
            snapshot.forEach { runCatching { it() } }
            appCtx?.let { c ->
                Notify.update(c)
                // 下载中保活：有进行中任务启动前台服务，全部结束则停服务
                runCatching {
                    val running = list.any { it.running }
                    val svc = Intent(c, com.pan.mobile.DownloadService::class.java)
                    if (running) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) c.startForegroundService(svc)
                        else c.startService(svc)
                    } else {
                        c.stopService(svc)
                    }
                }
                val now = System.currentTimeMillis()
                val terminal = list.any { it.st == St.DONE || it.st == St.FAILED }
                if (terminal || now - lastSave > 2500) {
                    lastSave = now
                    save(c)
                }
            }
        }
    }

    /** 启动时调用：绑定上下文、恢复上次的下载任务 */
    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        load(ctx)
    }

    fun save(ctx: Context) {
        try {
            val arr = org.json.JSONArray()
            list.forEach { t ->
                arr.put(
                    org.json.JSONObject()
                        .put("id", t.id)
                        .put("fileId", t.fileId)
                        .put("name", t.name)
                        .put("size", t.size)
                        .put("parentFileId", t.parentFileId)
                        .put("done", t.done)
                        .put("st", t.st.name)
                        .put("err", t.err ?: "")
                        .put("url", t.url)
                        .put("cross", t.cross)
                        .put("disk", t.disk)
                )
            }
            ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putString("tasks", arr.toString()).apply()
        } catch (ig: Throwable) {
            // 忽略
        }
    }

    private fun load(ctx: Context) {
        if (list.isNotEmpty()) return
        try {
            val s = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getString("tasks", "") ?: ""
            if (s.isEmpty()) return
            val arr = org.json.JSONArray(s)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val t = Task(
                    o.optLong("id"),
                    o.optLong("fileId"),
                    o.optString("name"),
                    o.optLong("size"),
                    KIND_DOWNLOAD,
                    o.optLong("parentFileId")
                )
                t.done = o.optLong("done")
                t.url = o.optString("url")
                t.err = o.optString("err").takeIf { it.isNotEmpty() }
                // ★跨盘信息必须持久化恢复：否则重启后蓝标签消失、续传/重试还会用错请求头（百度 403）
                t.cross = o.optBoolean("cross", false)
                t.disk = o.optString("disk", "")
                // 上次未完成的 → 暂停（直链会过期，需用户点「继续」重新取链）
                t.st = when (o.optString("st")) {
                    St.DONE.name -> St.DONE
                    St.FAILED.name -> St.FAILED
                    else -> St.PAUSED
                }
                list.add(t)
            }
            changed()
        } catch (ig: Throwable) {
            // 忽略
        }
    }

    fun downloads(): List<Task> = list.filter { it.kind == KIND_DOWNLOAD }

    fun uploads(): List<Task> = list.filter { it.kind == KIND_UPLOAD }

    // ==================== 入队 ====================

    /** 取直链后加入下载队列；返回任务（先返回占位任务，直链稍后就位） */
    fun enqueueDownload(ctx: Context, f: PanFile) {
        appCtx = ctx.applicationContext
        val t = Task(seq.incrementAndGet(), f.fileId, f.name, f.size, KIND_DOWNLOAD, f.parentFileId)
        t.st = St.QUEUED
        list.add(0, t)
        changed()
        PanApi.downloadUrl(f) { url, err ->
            if (url.isNullOrEmpty()) {
                t.st = St.FAILED
                t.err = err ?: "获取下载链接失败"
                changed()
                return@downloadUrl
            }
            t.url = url
            pool.execute { runDownload(ctx.applicationContext, t) }
            changed()
        }
    }

    fun enqueueNode(ctx: Context, t: Task) {
        list.add(0, t)
        changed()
    }

    /** 按已知直链直接入队下载（分享直链 / 直链解析用，不需要再走 download_info） */
    fun enqueueDirect(ctx: Context, name: String, size: Long, url: String, fileId: Long = 0L) {
        appCtx = ctx.applicationContext
        val t = Task(seq.incrementAndGet(), fileId, name, size, KIND_DOWNLOAD)
        t.url = url
        t.st = St.QUEUED
        list.add(0, t)
        changed()
        pool.execute { runDownload(ctx.applicationContext, t) }
    }

    /** 跨盘 CDN 直链入下载队列：使用 CrossPan 的 UA/Cookie，不经 123 鉴权 */
    fun enqueueCross(ctx: Context, name: String, size: Long, url: String, disk: String) {
        appCtx = ctx.applicationContext
        val t = Task(seq.incrementAndGet(), 0L, name, size, KIND_DOWNLOAD)
        t.url = url
        t.cross = true
        t.disk = disk
        t.st = St.QUEUED
        list.add(0, t)
        changed()
        pool.execute { runDownload(ctx.applicationContext, t) }
    }

    fun pause(id: Long) {
        val t = list.firstOrNull { it.id == id } ?: return
        if (t.st != St.RUNNING && t.st != St.QUEUED) return
        t.paused = true
        t.st = St.PAUSED
        changed()
    }

    fun resume(ctx: Context, id: Long) {
        appCtx = ctx.applicationContext
        val t = list.firstOrNull { it.id == id } ?: return
        if (t.st != St.PAUSED && t.st != St.FAILED) return
        t.paused = false
        t.err = null
        t.baiduTries = 0
        t.st = St.QUEUED
        changed()
        if (t.url.isEmpty()) {
            // 直链过期：重新取一次
            val f = PanFile(t.fileId, t.name, 0, t.size, 0L, 0, "", "", "")
            PanApi.downloadUrl(f) { url, err ->
                if (url.isNullOrEmpty()) {
                    t.st = St.FAILED
                    t.err = err ?: "获取下载链接失败"
                    changed()
                    return@downloadUrl
                }
                t.url = url
                pool.execute { runDownload(ctx.applicationContext, t) }
            }
        } else {
            pool.execute { runDownload(ctx.applicationContext, t) }
        }
    }

    fun cancel(ctx: Context, id: Long) {
        val t = list.firstOrNull { it.id == id } ?: return
        t.stop = true
        t.paused = false
        if (t.st == St.QUEUED || t.st == St.PAUSED) {
            t.st = St.FAILED
            t.err = "已取消"
            cleanupPartial(ctx.applicationContext, t)
            changed()
        }
    }

    fun remove(id: Long) {
        val t = list.firstOrNull { it.id == id } ?: return
        if (t.running) return
        list.remove(t)
        changed()
    }

    fun clearFinished() {
        list.removeAll { it.st == St.DONE || it.st == St.FAILED }
        changed()
    }

    fun pauseAll() {
        list.forEach { t ->
            if (t.kind == KIND_DOWNLOAD && (t.st == St.RUNNING || t.st == St.QUEUED)) {
                t.paused = true
                t.st = St.PAUSED
            }
        }
        changed()
    }

    fun resumeAll(ctx: Context) {
        appCtx = ctx.applicationContext
        list.filter { it.kind == KIND_DOWNLOAD && (it.st == St.PAUSED || it.st == St.FAILED) }
            .forEach { t -> resume(ctx, t.id) }
    }

    fun cancelAll(ctx: Context) {
        list.filter { it.kind == KIND_DOWNLOAD && (it.running || it.st == St.PAUSED) }
            .forEach { t -> cancel(ctx, t.id) }
    }

    // ==================== 下载执行 ====================

    private fun cleanupPartial(ctx: Context, t: Task) {
        try {
            val u = t.uri
            if (u != null) ctx.contentResolver.delete(u, null, null)
        } catch (ig: Throwable) {
            // 忽略
        }
        try {
            t.file?.delete()
        } catch (ig: Throwable) {
            // 忽略
        }
        t.uri = null
        t.file = null
        t.done = 0
    }

    private fun runDownload(ctx: Context, t: Task) {
        if (t.stop) return
        t.st = St.RUNNING
        t.err = null
        changed()

        // ★ 百度：预览通道只放行小块 Range（官方抓包 256KB/块）→ 走专用分块下载器
        if (t.cross && t.disk == "baidu" && t.size > 0) {
            runBaiduChunked(ctx, t)
            return
        }

        var handle: OutputTarget? = null
        try {
            val from = t.done
            // 蓝奏云独有：先把分享直链换成过风控后可下载的地址（123 与 夸克/UC 不走这里）
            if (t.cross && t.disk == "lanzou") t.url = LanzouFetch.resolve(t.url)
            val conn = (URL(t.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
                instanceFollowRedirects = true
                if (t.cross) {
                    if (t.disk == "lanzou") {
                        setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                        setRequestProperty("Referer", LanzouFetch.refererOf(t.url))
                    } else if (t.disk == "mcloud") {
                        // 移动云盘：直链由官方接口取到，用移动端浏览器 UA + 官方 Referer
                        setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13; Pixel 6) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")
                        setRequestProperty("Referer", "https://yun.139.com/")
                    } else if (t.disk == "189") {
                        // 天翼云盘：桌面浏览器 UA + 官方 Referer
                        setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                        setRequestProperty("Referer", "https://cloud.189.cn/")
                    } else if (t.disk == "baidu") {
                        // 百度 CDN：★实测必须 App UA + 登录 Cookie + 官方 Referer，否则 403/404（下载被拒）
                        setRequestProperty("User-Agent", "netdisk;P2SP;2.2.91.74;netdisk;12.1.3;android-android;12;JSbridge4.4.0;jointBridge;1.1.0;")
                        setRequestProperty("Referer", "https://pan.baidu.com/disk/home")
                    } else {
                        setRequestProperty("User-Agent", CrossPan.DOWNLOAD_UA)
                        if (t.disk == "uc") {
                            // ★实测：UC CDN 用 drive.uc.cn 的 Referer/Origin（对齐可用旧版实现）
                            setRequestProperty("Referer", "https://drive.uc.cn/")
                            setRequestProperty("Origin", "https://drive.uc.cn")
                        } else {
                            setRequestProperty("Referer", "https://pan.quark.cn/")
                            setRequestProperty("Origin", "https://pan.quark.cn")
                        }
                    }
                    setRequestProperty("accept", "*/*")
                    setRequestProperty("accept-language", "zh-CN,zh;q=0.9")
                    setRequestProperty("accept-encoding", "identity")
                    setRequestProperty("sec-fetch-dest", "empty")
                    setRequestProperty("sec-fetch-mode", "cors")
                    setRequestProperty("sec-fetch-site", "cross-site")
                    val ck = CrossPan.buildDownloadCookie(t.disk, t.url)
                    if (ck.isNotEmpty()) setRequestProperty("Cookie", ck)
                } else {
                    setRequestProperty("User-Agent", "123pan/v3.2.17(Android)")
                    setRequestProperty("authorization", if (Session.token.isNotEmpty()) "Bearer " + Session.token else "")
                    setRequestProperty("osversion", Session.osVersion)
                    setRequestProperty("loginuuid", Session.loginuuid)
                    setRequestProperty("platform", "android")
                    setRequestProperty("devicetype", android.os.Build.MODEL)
                    setRequestProperty("devicename", Session.deviceName)
                    setRequestProperty("app-version", "69")
                    setRequestProperty("x-app-version", "3.2.17")
                    setRequestProperty("Origin", "https://www.123pan.com")
                    setRequestProperty("Referer", "https://www.123pan.com/")
                }
                // ★ 百度预览通道（use=1）实测：不带 Range 的整文件 GET 会被 CDN 403
                //   （user is not authorized, hitcode:104）；必须带【有界】Range，from=0 也要发。
                when {
                    t.cross && t.disk == "baidu" && t.size > 0 && from < t.size ->
                        setRequestProperty("Range", "bytes=$from-" + (t.size - 1))
                    from > 0 -> setRequestProperty("Range", "bytes=$from-")
                }
            }
            conn.connect()
            val code = conn.responseCode
            // ★ 百度 403/404 兜底链：① 原链稍等重试一次（CDN 边缘抖动） ② 重新取链刷新直链后再试（过期/被标记）
            if (t.cross && t.disk == "baidu" && (code == 403 || code == 404) && t.baiduTries < 2) {
                runCatching { conn.disconnect() }
                t.baiduTries++
                if (t.baiduTries == 1) {
                    try { Thread.sleep(900) } catch (ig: Throwable) { }
                    runDownload(ctx, t)
                    return
                }
                val fresh = runCatching { CrossPan.refreshDownloadUrl(t.url) }.getOrNull()
                if (!fresh.isNullOrBlank() && fresh != t.url) {
                    t.url = fresh
                    t.err = null
                    changed()
                    runDownload(ctx, t)
                    return
                }
            }
            val resuming = code == 206 && from > 0
            if (!resuming) t.done = 0
            val total = if (conn.contentLengthLong > 0) {
                if (resuming) from + conn.contentLengthLong else conn.contentLengthLong
            } else {
                t.size
            }

            handle = openTarget(ctx, t, resuming)
            val target = handle ?: throw IllegalStateException("无法创建下载文件")
            target.seek(t.done)

            val out = target.stream()
            val buf = ByteArray(64 * 1024)
            var lastTick = System.currentTimeMillis()
            var lastBytes = t.done
            conn.inputStream.use { ins ->
                var n = ins.read(buf)
                while (n > 0) {
                    if (t.stop) {
                        out.flush()
                        throw CancelledException()
                    }
                    if (t.paused) {
                        out.flush()
                        throw PausedException()
                    }
                    out.write(buf, 0, n)
                    t.done += n
                    val now = System.currentTimeMillis()
                    if (now - lastTick >= 500) {
                        t.speed = ((t.done - lastBytes) * 1000L) / (now - lastTick)
                        lastTick = now
                        lastBytes = t.done
                        if (t.size <= 0 && total > 0) t.speed = t.speed
                        changed()
                    }
                    n = ins.read(buf)
                }
                out.flush()
            }
            conn.disconnect()
            target.finish(t.done)
            handle = null
            t.size = if (t.size > 0) t.size else t.done
            t.st = St.DONE
            t.speed = 0
            changed()
        } catch (c: CancelledException) {
            handle?.abort()
            t.st = St.FAILED
            t.err = "已取消"
            changed()
        } catch (p: PausedException) {
            handle?.keep()
            t.st = St.PAUSED
            t.speed = 0
            changed()
        } catch (e: Exception) {
            handle?.keep()
            t.st = St.FAILED
            // 部分异常（如 FileNotFoundException）的 message 就是一串 URL，直接展示没法看
            val m = e.message ?: e.javaClass.simpleName
            t.err = if (m.startsWith("http")) "下载被拒绝（403/404），链接可能已过期，请重新取链" else m
            t.speed = 0
            changed()
        }
    }

    /**
     * 百度分块下载（照官方 App 抓包）：
     *   · 预览通道只放行小块 Range（实测 >5MB 跨度直接 403 hitcode:104；官方 App 256KB/块、多块并发）
     *   · 4 路并发抓块、按顺序落盘（顺序写 → 暂停/续传语义与单流一致）
     *   · 块失败：①原链稍等重试 ②刷新直链后再试（每成功一块清零计数，防死循环）
     */
    private fun runBaiduChunked(ctx: Context, t: Task) {
        val size = t.size
        var pos = t.done
        var handle: OutputTarget? = null
        val workers = Executors.newFixedThreadPool(4) { r -> Thread(r).apply { isDaemon = true } }
        try {
            handle = openTarget(ctx, t, pos > 0) ?: throw IllegalStateException("无法创建下载文件")
            handle.seek(pos)
            val out = handle.stream()
            var lastTick = System.currentTimeMillis()
            var lastBytes = pos

            class Res(val off: Long, val data: ByteArray?, val err: String?)

            fun fetch(off: Long): Res {
                val span = minOf(BAIDU_CHUNK, size - off).toInt()
                val conn = try {
                    (URL(t.url).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 15000
                        readTimeout = 30000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", BaiduPan.downloadUA())
                        setRequestProperty("Accept", "*/*")
                        setRequestProperty("Accept-Encoding", "identity")
                        setRequestProperty("Referer", "https://pan.baidu.com/disk/home")
                        setRequestProperty("Range", "bytes=" + off + "-" + (off + span - 1))
                    }
                } catch (e: Exception) {
                    return Res(off, null, e.message ?: "连接失败")
                }
                try {
                    conn.connect()
                    val code = conn.responseCode
                    if (code != 200 && code != 206) return Res(off, null, "http " + code)
                    val buf = ByteArray(span)
                    var got = 0
                    conn.inputStream.use { ins ->
                        while (got < span) {
                            val n = ins.read(buf, got, span - got)
                            if (n <= 0) break
                            got += n
                        }
                    }
                    return if (got < span) Res(off, null, "连接提前结束") else Res(off, buf, null)
                } catch (e: Exception) {
                    return Res(off, null, e.message ?: e.javaClass.simpleName)
                } finally {
                    runCatching { conn.disconnect() }
                }
            }

            val futures = ArrayDeque<java.util.concurrent.Future<Res>>()
            var next = pos
            fun schedule() {
                while (futures.size < 4 && next < size) {
                    val off = next
                    next += minOf(BAIDU_CHUNK, size - off)
                    futures.addLast(workers.submit(java.util.concurrent.Callable { fetch(off) }))
                }
            }
            schedule()
            while (pos < size) {
                if (t.stop) { out.flush(); throw CancelledException() }
                if (t.paused) { out.flush(); throw PausedException() }
                var res: Res = try {
                    futures.removeFirst().get()
                } catch (e: Exception) {
                    Res(-1L, null, "取块失败")
                }
                if (res.data == null) {
                    // ① 原链稍等重试（CDN 边缘抖动）
                    var r2: Res? = null
                    if (t.baiduTries == 0) {
                        t.baiduTries = 1
                        try { Thread.sleep(900) } catch (ig: Throwable) { }
                        r2 = fetch(pos)
                    }
                    // ② 刷新直链后重试（直链过期 / 被 CDN 边缘标记）
                    if (r2?.data == null) {
                        t.baiduTries = 2
                        val fresh = runCatching { CrossPan.refreshDownloadUrl(t.url) }.getOrNull()
                        if (!fresh.isNullOrBlank() && fresh != t.url) {
                            t.url = fresh
                            t.err = null
                            changed()
                            r2 = fetch(pos)
                        }
                    }
                    if (r2?.data != null) res = r2!!
                }
                val data = res.data ?: throw IllegalStateException(res.err ?: "http 403")
                if (res.off != pos) throw IllegalStateException("块乱序")
                out.write(data, 0, data.size)
                pos += data.size
                t.done = pos
                t.baiduTries = 0
                val now = System.currentTimeMillis()
                if (now - lastTick >= 500) {
                    t.speed = ((pos - lastBytes) * 1000L) / (now - lastTick)
                    lastTick = now
                    lastBytes = pos
                    changed()
                }
                schedule()
            }
            out.flush()
            handle.finish(t.done)
            handle = null
            t.size = size
            t.st = St.DONE
            t.speed = 0
            changed()
        } catch (c: CancelledException) {
            handle?.abort()
            t.st = St.FAILED
            t.err = "已取消"
            changed()
        } catch (p: PausedException) {
            handle?.keep()
            t.st = St.PAUSED
            t.speed = 0
            changed()
        } catch (e: Exception) {
            handle?.keep()
            t.st = St.FAILED
            val m = e.message ?: e.javaClass.simpleName
            t.err = if (m.startsWith("http")) "下载被拒绝（403/404），链接可能已过期，请重新取链" else m
            t.speed = 0
            changed()
        } finally {
            runCatching { workers.shutdownNow() }
        }
    }

    private class CancelledException : Exception()
    private class PausedException : Exception()

    /** 落盘目标：MediaStore（Q+）或私有文件（API<29） */
    private interface OutputTarget {
        fun stream(): OutputStream
        fun seek(position: Long)
        fun finish(size: Long)
        fun keep()
        fun abort()
    }

    private class PrivateTarget(val f: File, val append: Boolean) : OutputTarget {
        private var fos: FileOutputStream? = null

        override fun stream(): OutputStream {
            val o = FileOutputStream(f, append)
            fos = o
            return o
        }

        override fun seek(position: Long) {
            // 私有文件用追加模式即可
        }

        override fun finish(size: Long) {
            runCatching { fos?.flush() }
            runCatching { fos?.close() }
            fos = null
        }

        override fun keep() {
            runCatching { fos?.flush() }
            runCatching { fos?.close() }
            fos = null
        }

        override fun abort() {
            keep()
            runCatching { f.delete() }
        }
    }

    private class MediaStoreTarget(
        val ctx: Context,
        val uri: Uri
    ) : OutputTarget {
        private var fos: FileOutputStream? = null
        private var pfd: android.os.ParcelFileDescriptor? = null

        override fun stream(): OutputStream {
            val p = ctx.contentResolver.openFileDescriptor(uri, "rw")
                ?: throw IllegalStateException("无法打开下载文件")
            pfd = p          // 必须持有 ParcelFileDescriptor，否则 fd 被 GC 关闭 → EBADF
            val o = FileOutputStream(p.fileDescriptor)
            fos = o
            return o
        }

        override fun seek(position: Long) {
            try {
                pfd?.let { android.system.Os.lseek(it.fileDescriptor, position, android.system.OsConstants.SEEK_SET) }
            } catch (ig: Throwable) {
                // 不支持定位：只能从头写
            }
        }

        override fun finish(size: Long) {
            keep()
            runCatching {
                val cv = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                ctx.contentResolver.update(uri, cv, null, null)
            }
        }

        override fun keep() {
            runCatching { fos?.flush() }
            runCatching { fos?.close() }
            runCatching { pfd?.close() }
            fos = null
            pfd = null
        }

        override fun abort() {
            keep()
            runCatching { ctx.contentResolver.delete(uri, null, null) }
        }
    }

    /** 打开/创建落盘目标；优先根目录/123网盘（原位可写），不可写再回退 MediaStore/私有目录 */
    /** 同名文件已存在时：在文件名**前面**加 1_/2_/3_…（用户要求：不覆盖，无限递增） */
    private fun uniqueName(dir: File, name: String): String {
        val base = DownloadPaths.sanitize(name)
        if (!File(dir, base).exists()) return base
        for (i in 1..9999) {
            val n = i.toString() + "_" + base
            if (!File(dir, n).exists()) return n
        }
        return base
    }

    /** MediaStore 版本的同名去重（同样加数字前缀） */
    private fun uniqueMediaName(ctx: Context, name: String): String {
        val rel = Environment.DIRECTORY_DOWNLOADS + "/" + Session.downloadSubDir + "/"
        try {
            for (i in 0..999) {
                val cand = if (i == 0) name else i.toString() + "_" + name
                val q = ctx.contentResolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Downloads._ID),
                    MediaStore.Downloads.DISPLAY_NAME + "=? AND " + MediaStore.Downloads.RELATIVE_PATH + "=?",
                    arrayOf(cand, rel), null
                )
                val exists = q?.use { it.count > 0 } ?: false
                if (!exists) return cand
            }
        } catch (ig: Throwable) {
        }
        return name
    }

    private fun openTarget(ctx: Context, t: Task, resuming: Boolean): OutputTarget? {
        val root = DownloadPaths.ensure()
        if (root != null) {
            val f = t.file ?: File(root, uniqueName(root, t.name))
            t.file = f
            return PrivateTarget(f, resuming && f.exists())
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var uri = t.uri
            if (uri == null) {
                val cv = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, uniqueMediaName(ctx, t.name))
                    put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                    put(MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/" + Session.downloadSubDir)
                }
                uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return null
                t.uri = uri
            }
            return MediaStoreTarget(ctx, uri)
        } else {
            val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir
            if (!dir.exists()) dir.mkdirs()
            val f = t.file ?: File(dir, uniqueName(dir, t.name))
            t.file = f
            return PrivateTarget(f, resuming && f.exists())
        }
    }
}
