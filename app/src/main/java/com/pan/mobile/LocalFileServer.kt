package com.pan.mobile

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 本地文件 HTTP 服务：给外部打开的文件生成一个 http://127.0.0.1 地址。
 *
 * 注意：不再复制到 cache，直接原位读取：
 *   · file:// → 直接读原文件；
 *   · content:// → 通过 ContentResolver 的 ParcelFileDescriptor 原位读取（支持 Range）。
 */
object LocalFileServer {

    private data class Entry(
        val file: File?,
        val uri: Uri?,
        val resolver: ContentResolver?,
        val mime: String
    )

    private var server: ServerSocket? = null
    private var port = 0
    private val entries = ConcurrentHashMap<String, Entry>()

    @Synchronized
    private fun ensureStarted(): Int {
        if (server != null && !server!!.isClosed && port > 0) return port
        val ss = ServerSocket(0, 24, InetAddress.getByName("127.0.0.1"))
        server = ss
        port = ss.localPort
        Thread {
            while (true) {
                try {
                    val socket = ss.accept()
                    Thread { handle(socket) }.apply { isDaemon = true }.start()
                } catch (e: Exception) {
                    break
                }
            }
        }.apply { isDaemon = true }.start()
        return port
    }

    fun urlFor(file: File, mime: String): String {
        val p = ensureStarted()
        val token = UUID.randomUUID().toString().replace("-", "")
        entries[token] = Entry(file, null, null, mime)
        return "http://127.0.0.1:" + p + "/f/" + token
    }

    fun urlForUri(resolver: ContentResolver, uri: Uri, mime: String): String {
        val p = ensureStarted()
        val token = UUID.randomUUID().toString().replace("-", "")
        entries[token] = Entry(null, uri, resolver, mime)
        return "http://127.0.0.1:" + p + "/f/" + token
    }

    private fun handle(socket: Socket) {
        try {
            socket.soTimeout = 30000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), "ISO-8859-1"))
            val request = reader.readLine() ?: return
            val parts = request.split(" ")
            val method = parts.getOrNull(0) ?: "GET"
            val path = parts.getOrNull(1) ?: ""
            var range: String? = null
            var count = 0
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty() || count++ > 60) break
                val idx = line.indexOf(':')
                if (idx > 0 && line.substring(0, idx).trim().equals("Range", true)) {
                    range = line.substring(idx + 1).trim()
                }
            }
            val token = path.substringAfter("/f/", "").substringBefore('?')
            val entry = entries[token]
            if (entry == null) {
                writeError(socket, 404, "not found")
                return
            }
            val total = fileSize(entry)
            if (total <= 0) {
                writeError(socket, 404, "empty file")
                return
            }
            var start = 0L
            var end = total - 1
            var partial = false
            if (!range.isNullOrEmpty() && range.startsWith("bytes=")) {
                val spec = range.substring(6).substringBefore(',')
                val a = spec.substringBefore('-', "")
                val b = spec.substringAfter('-', "")
                if (a.isNotEmpty()) start = a.toLongOrNull() ?: 0L
                if (b.isNotEmpty()) end = b.toLongOrNull() ?: end
                if (start < 0) start = 0
                if (end >= total) end = total - 1
                if (start > end) start = 0
                partial = true
            }
            val length = if (end >= start) end - start + 1 else 0L
            val out = BufferedOutputStream(socket.getOutputStream())
            val head = StringBuilder()
            head.append("HTTP/1.1 ").append(if (partial) "206 Partial Content" else "200 OK").append("\r\n")
            head.append("Content-Type: ").append(entry.mime).append("\r\n")
            head.append("Content-Length: ").append(length).append("\r\n")
            head.append("Accept-Ranges: bytes\r\n")
            if (partial) head.append("Content-Range: bytes ").append(start).append("-").append(end).append("/").append(total).append("\r\n")
            head.append("Access-Control-Allow-Origin: *\r\n")
            head.append("Cache-Control: no-store\r\n")
            head.append("Connection: close\r\n\r\n")
            out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
            if (!method.equals("HEAD", true) && length > 0) {
                if (entry.file != null) {
                    RandomAccessFile(entry.file, "r").use { raf ->
                        raf.seek(start)
                        val buf = ByteArray(64 * 1024)
                        var left = length
                        while (left > 0) {
                            val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            left -= n
                        }
                    }
                } else {
                    val pfd = entry.resolver?.openFileDescriptor(entry.uri!!, "r")
                    if (pfd != null) {
                        try {
                            if (start > 0) Os.lseek(pfd.fileDescriptor, start, OsConstants.SEEK_SET)
                            val buf = ByteArray(64 * 1024)
                            var left = length
                            while (left > 0) {
                                val n = Os.read(pfd.fileDescriptor, buf, 0, minOf(buf.size.toLong(), left).toInt())
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                left -= n
                            }
                        } finally {
                            pfd.close()
                        }
                    }
                }
            }
            out.flush()
            out.close()
        } catch (e: Exception) {
            // 播放器拖动/关闭时断开属正常
        } finally {
            try { socket.close() } catch (ig: Throwable) { }
        }
    }

    private fun fileSize(entry: Entry): Long {
        if (entry.file != null) return entry.file.length()
        return try {
            val pfd: ParcelFileDescriptor? = entry.resolver?.openFileDescriptor(entry.uri!!, "r")
            var size = pfd?.statSize ?: -1L
            pfd?.close()
            if (size <= 0) {
                val afd = entry.resolver?.openAssetFileDescriptor(entry.uri!!, "r")
                if (afd != null) {
                    size = afd.length
                    afd.close()
                }
            }
            size
        } catch (t: Throwable) {
            -1L
        }
    }

    private fun writeError(socket: Socket, code: Int, msg: String) {
        try {
            val body = msg.toByteArray(Charsets.UTF_8)
            val head = "HTTP/1.1 $code Error\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
            val os = socket.getOutputStream()
            os.write(head.toByteArray(Charsets.ISO_8859_1))
            os.write(body)
            os.flush()
        } catch (ig: Throwable) { }
    }
}
