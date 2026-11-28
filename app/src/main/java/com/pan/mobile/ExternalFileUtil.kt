package com.pan.mobile

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream

/** 外部打开文件的原地保存（不经过上传队列）。 */
object ExternalFileUtil {

    fun write(context: Context, uriString: String, bytes: ByteArray): Boolean {
        if (uriString.isEmpty()) return false
        val uri = Uri.parse(uriString)

        // 1) file:// 或能映射到真实路径的 content://（文件管理器 / MediaStore）
        val real = resolveWritableFile(context, uri)
        if (real != null) {
            try {
                FileOutputStream(real).use { it.write(bytes) }
                return true
            } catch (t: Throwable) {
                // 继续尝试 ContentResolver（某些 provider 需要走它）
            }
        }

        // 2) ContentResolver 直接写；部分 provider 支持 "rwt"
        val resolver = context.contentResolver
        for (mode in arrayOf("w", "rwt")) {
            try {
                val os = resolver.openOutputStream(uri, mode) ?: continue
                os.use { it.write(bytes) }
                return true
            } catch (t: Throwable) {
                // try next mode
            }
        }
        throw SecurityException("没有写入权限（外部文件只授予了读取权限）")
    }

    fun writeText(context: Context, uriString: String, text: String): Boolean =
        write(context, uriString, text.toByteArray(Charsets.UTF_8))

    /** 尽量把 content:// 映射成可写的真实文件路径（依赖 MANAGE_EXTERNAL_STORAGE）。 */
    private fun resolveWritableFile(context: Context, uri: Uri): File? {
        try {
            if (uri.scheme == "file") {
                val p = uri.path ?: return null
                return File(p)
            }
            if (uri.scheme != "content") return null

            // externalstorage provider: documentId = "primary:Download/xxx.xlsx"
            try {
                val docId = DocumentsContract.getDocumentId(uri)
                if (uri.authority == "com.android.externalstorage.documents" && docId.contains(':')) {
                    val parts = docId.split(':', limit = 2)
                    val volume = parts[0]
                    val rel = parts[1]
                    val base = if (volume == "primary") Environment.getExternalStorageDirectory()
                    else File("/storage", volume)
                    return File(base, rel)
                }
            } catch (ig: Throwable) { }

            // MediaStore / Downloads provider: query DATA
            try {
                context.contentResolver.query(
                    uri,
                    arrayOf(MediaStore.MediaColumns.DATA),
                    null, null, null
                )?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(MediaStore.MediaColumns.DATA)
                        if (idx >= 0) {
                            val p = c.getString(idx)
                            if (!p.isNullOrEmpty()) return File(p)
                        }
                    }
                }
            } catch (ig: Throwable) { }

            // 有些 provider 的 path 本身就是真实路径
            val p = uri.path
            if (!p.isNullOrEmpty() && p.startsWith("/")) {
                val f = File(p)
                if (f.exists() || f.parentFile?.exists() == true) return f
            }
        } catch (t: Throwable) { }
        return null
    }
}
