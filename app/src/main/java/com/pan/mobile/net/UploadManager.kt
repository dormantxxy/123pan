package com.pan.mobile.net

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * 上传管理 —— 移植旧工程 UploadManager.java 的 S3 分片上传链路
 *
 * 流程（与 app.js uploadFileBytes / 旧 Java 版一致）：
 *   1. create  POST /b/api/file/upload_request
 *        body {driveId:0,fileName,etag,size,parentFileId,type:0,duplicate:2,NotReuse:true}
 *        → data{Bucket,StorageNode,Key,UploadId,FileId,S3KeyFlag,Reuse}
 *   2. 列表分片 POST /b/api/file/s3_repare（单片）/ s3_list_upload_parts（多片）
 *        body {bucket,key,partNumberStart,partNumberEnd,uploadId,StorageNode}
 *        → data.presignedUrls{ 分片号 : URL }
 *   3. 逐片 PUT 到 presigned URL（记录已完成分片，可断点续传）
 *   4. complete POST /b/api/file/upload_complete/v2
 *        body {fileId,bucket,fileSize,key,isMultipart,uploadId,StorageNode,statuses?}
 *
 * 任务持久化在 prefs `pan_uploads`，重启后继续（原版 saveUploadTransfers/loadUploadTransfers）。
 * 并发上限 3（原版 UPLOAD_MAX_CONCURRENT）。
 */
object UploadManager {

    const val MAX_CONCURRENT = 3
    private const val PART_SIZE = 10L * 1024 * 1024      // 10MB 分片
    private const val PREF = "pan_uploads"

    enum class St { QUEUED, RUNNING, PAUSED, DONE, FAILED }

    class Up(
        val id: Long,
        var name: String,
        val rel: String,               // 文件夹上传时的相对路径（""=单文件）
        var size: Long,
        val dirId: Long,
        val uri: Uri?,
        val mediaPath: String?,        // 媒体库路径（file:// 用）
        val treeDocId: String?,        // SAF 文件夹上传用
        var st: St = St.QUEUED
    ) {
        @Volatile var done: Long = 0
        @Volatile var err: String? = null
        @Volatile var speed: Long = 0
        @Volatile var stop = false
        @Volatile var paused = false

        // 服务端会话
        @Volatile var fileId: Long = 0
        @Volatile var bucket: String = ""
        @Volatile var key: String = ""
        @Volatile var uploadId: String = ""
        @Volatile var node: String = ""
        @Volatile var s3KeyFlag: String = ""
        @Volatile var partCount: Int = 1
        /** 已完成分片号，逗号结尾（"1,2,"）—— 断点续传依据 */
        @Volatile var doneParts: String = ""

        val progress: Int
            get() = if (size > 0) ((done * 100) / size).toInt().coerceIn(0, 100) else 0

        val running: Boolean get() = st == St.RUNNING || st == St.QUEUED

        fun partsDone(): Set<Int> =
            doneParts.split(',').mapNotNull { it.trim().toIntOrNull() }.toSet()
    }

    val list = CopyOnWriteArrayList<Up>()
    private val pool = Executors.newFixedThreadPool(MAX_CONCURRENT)
    private val main = Handler(Looper.getMainLooper())
    /** 主线程 Handler（saveText 回调用，与 main 等价） */
    private val uiH = Handler(Looper.getMainLooper())
    private val seq = AtomicLong(System.currentTimeMillis())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun addListener(l: () -> Unit) {
        listeners.addIfAbsent(l)
    }

    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    private fun changed() {
        val snapshot = listeners.toList()
        main.post { snapshot.forEach { runCatching { it() } } }
    }

    // ==================== 入队 ====================

    fun addFile(ctx: Context, uri: Uri, dirId: Long, rel: String = ""): Up {
        val name = queryName(ctx.contentResolver, uri) ?: ("upload_" + System.currentTimeMillis())
        val size = querySize(ctx.contentResolver, uri)
        val u = Up(seq.incrementAndGet(), name, rel, size, dirId, uri, null, null)
        list.add(0, u)
        save(ctx)
        changed()
        kick(ctx)
        return u
    }

    fun addMedia(ctx: Context, path: String, dirId: Long, rel: String = ""): Up {
        val f = File(path)
        val u = Up(seq.incrementAndGet(), f.name, rel, f.length(), dirId, null, path, null)
        list.add(0, u)
        save(ctx)
        changed()
        kick(ctx)
        return u
    }

    fun addSafFile(ctx: Context, docUri: Uri, name: String, size: Long, dirId: Long, treeId: String, rel: String = ""): Up {
        val u = Up(seq.incrementAndGet(), name, rel, size, dirId, docUri, null, treeId)
        list.add(0, u)
        save(ctx)
        changed()
        kick(ctx)
        return u
    }

    /** 离线下载完成后在传输页显示为一条「已完成」记录 */
    fun addOffline(ctx: Context, name: String, size: Long, statusUrl: String): Up {
        val u = Up(seq.incrementAndGet(), name, "", size, 0L, null, null, null)
        u.st = St.DONE
        u.done = size
        u.err = statusUrl    // 复用 err 字段存直链，UI 上作为「离线」标记
        list.add(0, u)
        changed()
        return u
    }

    // ==================== 控制 ====================

    fun pauseAll(ctx: Context) {
        list.forEach { if (it.running) { it.paused = true; it.st = St.PAUSED } }
        save(ctx)
        changed()
    }

    fun resumeAll(ctx: Context) {
        list.forEach { if (it.st == St.PAUSED || it.st == St.FAILED) { it.paused = false; it.st = St.QUEUED; it.err = null } }
        save(ctx)
        changed()
        kick(ctx)
    }

    fun cancelAll(ctx: Context) {
        list.forEach { if (it.running || it.st == St.PAUSED) { it.stop = true; it.paused = false; it.st = St.FAILED; it.err = "已取消" } }
        save(ctx)
        changed()
    }

    fun clearDone(ctx: Context) {
        list.removeAll { it.st == St.DONE || it.st == St.FAILED }
        save(ctx)
        changed()
    }

    fun remove(ctx: Context, id: Long) {
        list.firstOrNull { it.id == id }?.let { if (!it.running) list.remove(it) }
        save(ctx)
        changed()
    }

    fun pause(ctx: Context, id: Long) {
        list.firstOrNull { it.id == id }?.let {
            if (it.running) {
                it.paused = true
                it.st = St.PAUSED
                save(ctx)
                changed()
            }
        }
    }

    fun resume(ctx: Context, id: Long) {
        list.firstOrNull { it.id == id }?.let {
            if (it.st == St.PAUSED || it.st == St.FAILED) {
                it.paused = false
                it.err = null
                it.st = St.QUEUED
                changed()
                kick(ctx)
            }
        }
    }

    fun cancel(ctx: Context, id: Long) {
        list.firstOrNull { it.id == id }?.let {
            it.stop = true
            it.paused = false
            if (it.st == St.QUEUED || it.st == St.PAUSED) {
                it.st = St.FAILED
                it.err = "已取消"
            }
            save(ctx)
            changed()
        }
    }

    private fun activeCount(): Int = list.count { it.st == St.RUNNING }

    private fun kick(ctx: Context) {
        val appCtx = ctx.applicationContext
        while (activeCount() < MAX_CONCURRENT) {
            val next = list.firstOrNull { it.st == St.QUEUED && !it.stop } ?: break
            next.st = St.RUNNING
            pool.execute { run(appCtx, next) }
        }
        changed()
    }

    // ==================== 文件夹上传按需建目录 / 文本直接保存 ====================

    private val dirIds = ConcurrentHashMap<String, Long>()

    private val dirLock = Any()

    /** rel 为空直接当前目录；否则逐级创建/复用目录（缓存 + 锁，防并发重复建目录） */
    private fun resolveParent(u: Up): Long {
        if (u.rel.isBlank()) return u.dirId
        val segs = u.rel.split('/').filter { it.isNotEmpty() }
        var cur = u.dirId
        var path = ""
        for (seg in segs) {
            path = if (path.isEmpty()) seg else "$path/$seg"
            val key = u.dirId.toString() + "|" + path
            val cached = dirIds[key]
            cur = if (cached != null) cached else synchronized(dirLock) {
                dirIds[key] ?: run {
                    var id = mkdirSync(cur, seg)
                    if (id <= 0) id = cur   // 建目录失败：回退父目录（原版 ensureDir）
                    dirIds[key] = id
                    id
                }
            }
        }
        return cur
    }

    /** 清空目录缓存（每次新文件夹上传批次开始时调用，避免复用已删除的旧目录 id） */
    fun clearDirCache() {
        synchronized(dirLock) { dirIds.clear() }
    }

    /**
     * 同步建目录：POST upload_request type=1（1:1 原版 mkdirForUpload）：
     *   duplicate=1 + NotReuse=false；优先取 data.fileId 再 data.FileId；
     *   接口未返回 id 则列父目录找同名目录复用；失败返回 0（由 resolveParent 回退父目录）。
     */
    private fun mkdirSync(parentFileId: Long, name: String): Long {
        return try {
            val body = JSONObject()
                .put("driveId", 0)
                .put("etag", "")
                .put("fileName", name)
                .put("parentFileId", parentFileId)
                .put("size", 0)
                .put("type", 1)
                .put("duplicate", 1)
                .put("NotReuse", false)
                .put("event", "newCreateFolder")
                .put("operateType", "2")
                .toString()
            val d = JSONObject(ApiClient.postSync(Api.mkdir, body, true).trim())
            val data = d.optJSONObject("data")
            if (data != null) {
                val nid = data.optLong("fileId", data.optLong("FileId", 0L))
                if (nid > 0) return nid
            }
            // 同名已存在：列父目录找同名复用（避免重复建目录）
            val lp = Api.list + "?driveId=0&limit=200&next=0&orderBy=file_name" +
                "&orderDirection=asc&parentFileId=$parentFileId" +
                "&trashed=false&Page=1&OnlyLookAbnormalFile=0"
            val lr = JSONObject(ApiClient.getSync(lp, true).trim())
            val arr = lr.optJSONObject("data")?.optJSONArray("InfoList")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val it = arr.optJSONObject(i) ?: continue
                    val nm = it.optString("FileName", it.optString("fileName", ""))
                    if (name == nm) {
                        val fid = it.optLong("FileId", it.optLong("fileId", 0L))
                        if (fid > 0) return fid
                    }
                }
            }
            0L
        } catch (t: Throwable) {
            0L
        }
    }

    /** 文本 MD5（原版 _saveText 的 etag 语义：文本字节 MD5 十六进制） */
    private fun md5Hex(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("MD5")
        val d = md.digest(bytes)
        val sb = StringBuilder()
        d.forEach { b -> sb.append(String.format("%02x", b)) }
        return sb.toString()
    }

    /**
     * 文本直接保存（照原版 _saveText 四步，不经过传输页队列）：
     *   upload_request(duplicate=2) → s3_upload_object/auth → PUT → upload_complete/v2
     */
    fun saveText(
        ctx: Context,
        name: String,
        parentId: Long,
        text: String,
        cb: (ok: Boolean, msg: String) -> Unit
    ) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        pool.execute {
            try {
                val b1 = JSONObject()
                    .put("driveId", 0)
                    .put("fileName", name)
                    .put("etag", md5Hex(bytes))
                    .put("size", bytes.size.toLong())
                    .put("parentFileId", parentId)
                    .put("type", 0)
                    .put("duplicate", 2)
                    .toString()
                val d1 = json(ApiClient.postSync(Api.mkdir, b1, true), "创建上传")
                if (d1.optInt("code", -1) != 0) {
                    uiH.post { cb(false, d1.optString("message", "创建上传失败")) }
                    return@execute
                }
                val data = d1.optJSONObject("data") ?: run {
                    uiH.post { cb(false, "创建上传无数据") }; return@execute
                }
                val fid = data.optLong("FileId", data.optLong("fileId", 0L))
                val reuse = data.optBoolean("Reuse", false)
                val infoId = data.optJSONObject("Info")?.optLong("FileId", 0L) ?: 0L
                if (reuse && infoId > 0) {
                    uiH.post { cb(true, "") }
                    return@execute
                }
                val bucket = data.optString("Bucket", "")
                val key = data.optString("Key", "")
                val upid = data.optString("UploadId", "")
                val node = data.optString("StorageNode", "")
                if (key.isEmpty()) {
                    uiH.post { cb(false, "upload_request 未返回上传会话") }
                    return@execute
                }
                val b2 = JSONObject().put("bucket", bucket).put("key", key)
                    .put("partNumberStart", 1).put("partNumberEnd", 2)
                    .put("uploadId", upid).put("StorageNode", node).toString()
                val d2 = json(ApiClient.postSync(Api.s3Auth, b2, true), "取上传地址")
                if (d2.optInt("code", -1) != 0) {
                    uiH.post { cb(false, d2.optString("message", "上传鉴权失败")) }; return@execute
                }
                val urls = d2.optJSONObject("data")?.optJSONObject("presignedUrls")
                var putUrl = urls?.optString("1", "") ?: ""
                if (putUrl.isEmpty() && urls != null) {
                    val keysIt = urls.keys()
                    while (keysIt.hasNext()) { val v = urls.optString(keysIt.next(), ""); if (v.isNotEmpty()) { putUrl = v; break } }
                }
                if (putUrl.isEmpty()) {
                    uiH.post { cb(false, "未取到上传地址") }; return@execute
                }
                val put = URL(putUrl).openConnection() as HttpURLConnection
                put.connectTimeout = 30000
                put.readTimeout = 120000
                put.requestMethod = "PUT"
                put.doOutput = true
                put.setFixedLengthStreamingMode(bytes.size)
                put.outputStream.use { it.write(bytes) }
                val code = put.responseCode
                put.disconnect()
                if (code < 200 || code >= 300) {
                    uiH.post { cb(false, "上传数据失败：HTTP $code") }; return@execute
                }
                val b3 = JSONObject().put("fileId", fid).put("bucket", bucket)
                    .put("fileSize", bytes.size.toLong()).put("key", key)
                    .put("isMultipart", false).put("uploadId", upid).put("StorageNode", node).toString()
                val d3 = json(ApiClient.postSync(Api.uploadComplete, b3, true), "上传收尾")
                if (d3.optInt("code", -1) != 0) {
                    uiH.post { cb(false, "收尾失败：" + d3.optString("message", "")) }; return@execute
                }
                uiH.post { cb(true, "") }
            } catch (e: Exception) {
                uiH.post { cb(false, e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    // ==================== 上传执行 ====================

    private class Cancelled : Exception()
    private class Paused : Exception()

    private fun run(ctx: Context, u: Up) {
        u.err = null
        try {
            // ---- 1) create ----
            // 文件夹上传：上传到该文件时按需创建目录（原版 UploadManager.java，同一目录只建一次）
            val targetParent = resolveParent(u)
            val etag = md5Of(ctx, u)
            if (u.stop) throw Cancelled()
            if (u.paused) throw Paused()

            val create = JSONObject()
                .put("driveId", 0)
                .put("fileName", u.name)
                .put("etag", etag)
                .put("size", u.size)
                .put("parentFileId", targetParent)
                .put("type", 0)
                .put("duplicate", 2)
                .toString()
            val r1 = ApiClient.postSync(Api.mkdir, create, true)
            val d1 = json(r1, "创建上传")
            if (d1.optInt("code", -1) != 0) {
                val msg = d1.optString("message", "")
                // 同名冲突：自动改名重试一次（原版 duplicate:2 一般不会走到这里）
                if (msg.contains("已存在") || msg.contains("重复")) {
                    u.name = uniqueName(u.name)
                    throw RetryOnce()
                }
                throw IllegalStateException("创建上传失败：" + msg)
            }
            val data = d1.optJSONObject("data") ?: throw IllegalStateException("创建上传无数据")
            u.fileId = data.optLong("FileId", data.optLong("fileId", 0L))
            u.bucket = data.optString("Bucket", "")
            u.key = data.optString("Key", "")
            u.uploadId = data.optString("UploadId", "")
            u.node = data.optString("StorageNode", "")
            u.s3KeyFlag = data.optString("S3KeyFlag", "")
            val reuse = data.optBoolean("Reuse", false)
            val infoFileId = data.optJSONObject("Info")?.optLong("FileId", 0L) ?: 0L
            if (reuse && infoFileId > 0) {
                // 秒传：原版只有同时返回 Reuse 且 Info.FileId>0 才算落地（否则按真实上传继续）
                u.done = u.size
                u.st = St.DONE
                save(ctx)
                changed()
                kick(ctx)
                return
            }
            if (u.key.isEmpty()) {
                throw IllegalStateException("upload_request 未返回上传会话（Key 为空）")
            }

            // ---- 2) 整对象上传：s3_upload_object/auth + PUT 全量 + upload_complete/v2 ----
            val putUrl = requestWholeAuth(u) ?: throw IllegalStateException("未取到上传地址")
            putWholeObject(ctx, u, putUrl)

            // ---- 3) complete ----
            val done = JSONObject()
                .put("fileId", u.fileId)
                .put("bucket", u.bucket)
                .put("fileSize", u.size)
                .put("key", u.key)
                .put("isMultipart", false)
                .put("uploadId", u.uploadId)
                .put("StorageNode", u.node)
            val r4 = ApiClient.postSync(Api.uploadComplete, done.toString(), true)
            val d4 = json(r4, "上传收尾")
            if (d4.optInt("code", -1) != 0) {
                throw IllegalStateException("上传收尾失败：" + d4.optString("message", ""))
            }
            u.done = u.size
            u.speed = 0
            u.st = St.DONE
            save(ctx)
            changed()
            kick(ctx)
        } catch (c: Cancelled) {
            u.st = St.FAILED
            u.err = "已取消"
            u.speed = 0
            save(ctx)
            changed()
            kick(ctx)
        } catch (p: Paused) {
            u.st = St.PAUSED
            u.speed = 0
            save(ctx)
            changed()
        } catch (rt: RetryOnce) {
            u.st = St.QUEUED
            save(ctx)
            main.postDelayed({ kick(ctx) }, 300)
        } catch (e: Exception) {
            u.st = St.FAILED
            u.err = e.message ?: e.javaClass.simpleName
            u.speed = 0
            save(ctx)
            changed()
            kick(ctx)
        }
    }

    private class RetryOnce : Exception()

    /** 安全解析 JSON：服务器返回非 JSON（如错误网页/空响应）时给出可读错误，避免 org.json 异常串穿到任务状态 */
    private fun json(raw: String?, what: String): JSONObject {
        if (raw.isNullOrBlank()) throw IllegalStateException(what + "：服务器无响应")
        return try {
            JSONObject(raw.trim())
        } catch (e: Exception) {
            throw IllegalStateException(what + "：返回非JSON内容（" + raw.take(80) + "）")
        }
    }


    private fun firstPresigned(urls: JSONObject?, want: Int): String? {
        if (urls == null) return null
        urls.optString(want.toString(), "").takeIf { it.isNotEmpty() }?.let { return it }
        val keys = urls.keys()
        while (keys.hasNext()) {
            val v = urls.optString(keys.next(), "")
            if (v.isNotEmpty()) return v
        }
        return null
    }

    /** 直传分片：PUT 二进制 */
    /** 整对象上传鉴权：s3_upload_object/auth（原版小文件路径；无需分片） */
    private fun requestWholeAuth(u: Up): String? {
        val body = JSONObject()
            .put("bucket", u.bucket).put("key", u.key)
            .put("partNumberStart", 1).put("partNumberEnd", 2)
            .put("uploadId", u.uploadId).put("StorageNode", u.node)
            .toString()
        val d = json(ApiClient.postSync(Api.s3Auth, body, true), "取上传地址")
        if (d.optInt("code", -1) != 0) return null
        val urls = d.optJSONObject("data")?.optJSONObject("presignedUrls") ?: return null
        return firstPresigned(urls, 1)
    }

    /** PUT 全量文件（流式，支持进度/取消/暂停） */
    private fun putWholeObject(ctx: Context, u: Up, url: String) {
        val ins: InputStream = when {
            u.mediaPath != null -> File(u.mediaPath).inputStream()
            u.uri != null -> ctx.contentResolver.openInputStream(u.uri) ?: throw IllegalStateException("读取本地文件失败")
            else -> throw IllegalStateException("读取本地文件失败")
        }
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 30000
        conn.readTimeout = 120000
        conn.requestMethod = "PUT"
        conn.doOutput = true
        conn.setFixedLengthStreamingMode(u.size)
        var sent = 0L
        val buf = ByteArray(262144)
        var lastTick = System.currentTimeMillis()
        var lastBytes = 0L
        try {
            conn.outputStream.use { os ->
                ins.use { input ->
                    while (sent < u.size) {
                        if (u.stop) throw Cancelled()
                        if (u.paused) throw Paused()
                        val n = input.read(buf)
                        if (n <= 0) throw IllegalStateException("读取上传源失败")
                        os.write(buf, 0, n)
                        sent += n
                        u.done = sent
                        val now = System.currentTimeMillis()
                        if (now - lastTick >= 500) {
                            u.speed = ((sent - lastBytes) * 1000L) / maxOf(1L, now - lastTick)
                            lastTick = now
                            lastBytes = sent
                            changed()
                        }
                    }
                }
            }
        } finally {
            // 注意：必须在读取 responseCode 之后再断开，否则报 Socket is closed
        }
        val code = conn.responseCode
        runCatching { conn.disconnect() }
        if (code < 200 || code >= 300) throw IllegalStateException("上传数据失败：HTTP $code")
    }

    // ==================== 本地读取 ====================

    private fun readRange(ctx: Context, u: Up, offset: Long, len: Long): ByteArray? {
        return try {
            val ins: InputStream = when {
                u.mediaPath != null -> File(u.mediaPath).inputStream()
                u.uri != null -> ctx.contentResolver.openInputStream(u.uri) ?: return null
                else -> return null
            }
            ins.use { input ->
                var skipped = 0L
                while (skipped < offset) {
                    val s = input.skip(offset - skipped)
                    if (s <= 0) break
                    skipped += s
                }
                val out = ByteArray(len.toInt())
                var read = 0
                while (read < out.size) {
                    val n = input.read(out, read, out.size - read)
                    if (n <= 0) break
                    read += n
                }
                if (read == out.size) out else out.copyOf(read)
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun md5Of(ctx: Context, u: Up): String {
        return try {
            val md = MessageDigest.getInstance("MD5")
            val ins: InputStream = when {
                u.mediaPath != null -> File(u.mediaPath).inputStream()
                u.uri != null -> ctx.contentResolver.openInputStream(u.uri) ?: return ""
                else -> return ""
            }
            ins.use { input ->
                val buf = ByteArray(256 * 1024)
                var n = input.read(buf)
                while (n > 0) {
                    md.update(buf, 0, n)
                    n = input.read(buf)
                }
            }
            md.digest().joinToString("") { String.format("%02x", it) }
        } catch (e: Exception) {
            ""
        }
    }

    private fun uniqueName(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) {
            name.substring(0, dot) + "_" + System.currentTimeMillis() % 100000 + name.substring(dot)
        } else {
            name + "_" + System.currentTimeMillis() % 100000
        }
    }

    private fun queryName(cr: ContentResolver, uri: Uri): String? =
        try {
            cr.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0 && c.moveToFirst()) c.getString(i) else null
            }
        } catch (e: Exception) {
            null
        }

    private fun querySize(cr: ContentResolver, uri: Uri): Long =
        try {
            cr.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex(OpenableColumns.SIZE)
                if (i >= 0 && c.moveToFirst()) c.getLong(i) else 0L
            } ?: 0L
        } catch (e: Exception) {
            0L
        }

    // ==================== 持久化 ====================

    fun save(ctx: Context) {
        try {
            val arr = JSONArray()
            list.forEach { u ->
                arr.put(
                    JSONObject()
                        .put("id", u.id)
                        .put("name", u.name)
                        .put("rel", u.rel)
                        .put("size", u.size)
                        .put("dir", u.dirId)
                        .put("uri", u.uri?.toString() ?: "")
                        .put("media", u.mediaPath ?: "")
                        .put("tree", u.treeDocId ?: "")
                        .put("st", u.st.name)
                        .put("done", u.done)
                        .put("err", u.err ?: "")
                        .put("fileId", u.fileId)
                        .put("bucket", u.bucket)
                        .put("key", u.key)
                        .put("uploadId", u.uploadId)
                        .put("node", u.node)
                        .put("s3KeyFlag", u.s3KeyFlag)
                        .put("partCount", u.partCount)
                        .put("doneParts", u.doneParts)
                )
            }
            ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putString("tasks", arr.toString()).apply()
        } catch (ig: Throwable) {
            // 忽略
        }
    }

    fun load(ctx: Context) {
        if (list.isNotEmpty()) return
        try {
            val s = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getString("tasks", "") ?: ""
            if (s.isEmpty()) return
            val arr = JSONArray(s)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val u = Up(
                    o.optLong("id"),
                    o.optString("name"),
                    o.optString("rel"),
                    o.optLong("size"),
                    o.optLong("dir"),
                    o.optString("uri").takeIf { it.isNotEmpty() }?.let { Uri.parse(it) },
                    o.optString("media").takeIf { it.isNotEmpty() },
                    o.optString("tree").takeIf { it.isNotEmpty() }
                )
                u.done = o.optLong("done")
                u.err = o.optString("err").takeIf { it.isNotEmpty() }
                u.fileId = o.optLong("fileId")
                u.bucket = o.optString("bucket")
                u.key = o.optString("key")
                u.uploadId = o.optString("uploadId")
                u.node = o.optString("node")
                u.s3KeyFlag = o.optString("s3KeyFlag")
                u.partCount = o.optInt("partCount", 1)
                u.doneParts = o.optString("doneParts")
                // 上次未完成的 → 恢复成排队/暂停
                u.st = when (o.optString("st")) {
                    St.DONE.name -> St.DONE
                    St.RUNNING.name -> St.PAUSED
                    St.QUEUED.name -> St.QUEUED
                    else -> St.PAUSED
                }
                list.add(u)
            }
            changed()
        } catch (ig: Throwable) {
            // 忽略
        }
    }
}
