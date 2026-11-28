package com.pan.mobile

import android.app.Activity
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import com.pan.mobile.model.PanFile
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * 外部打开入口：文件管理器/浏览器/其它 App 用 ACTION_VIEW 打开
 * xls、xlsx、txt、html、docx、pptx、pdf、音频、视频等文件时进入这里。
 *
 * 流程：content:// 或 file:// → 复制到 cache → 本地 HTTP 服务（支持 Range）
 *       → 按扩展名交给现有预览 Activity（它们统一按 URL 加载）。
 */
class ExternalOpenActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri: Uri? = when (intent?.action) {
            Intent.ACTION_VIEW -> intent?.data
            Intent.ACTION_SEND -> @Suppress("DEPRECATION") intent?.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
            else -> null
        }
        if (uri == null) {
            toast("没有可打开的文件")
            finish()
            return
        }
        try {
            openUri(uri)
        } catch (e: Throwable) {
            toast("打开失败：" + (e.message ?: e.javaClass.simpleName))
            finish()
        }
    }

    private fun openUri(uri: Uri) {
        val resolver = contentResolver
        val name = queryName(resolver, uri) ?: uri.lastPathSegment ?: "file"
        var ext = name.substringAfterLast('.', "").lowercase()
        val mime = resolver.getType(uri) ?: intent?.type ?: guessMime(name)
        if (ext.isEmpty()) ext = extFromMime(mime)
        if (ext.isEmpty()) {
            toast("无法识别文件类型")
            finish()
            return
        }
        // 不进缓存：file:// 直接读原文件，content:// 用 ContentResolver 原位读取
        val displayName = if (name.substringAfterLast('.', "").isEmpty()) "$name.$ext" else name
        val mimeType = mime ?: guessMime(name) ?: "application/octet-stream"
        val file = if (uri.scheme == "file" && !uri.path.isNullOrEmpty()) File(uri.path!!) else null
        val url = if (file != null) LocalFileServer.urlFor(file, mimeType)
        else LocalFileServer.urlForUri(contentResolver, uri, mimeType)
        if (uri.scheme == "content") {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (ig: Throwable) { }
        }
        when {
            ext == "xls" || ext == "xlsx" -> XlsxPreviewActivity.start(this, url, displayName, ext, 0L, uri.toString())
            ext in PanFile.EXT_TEXT -> TextPreviewActivity.start(this, url, displayName, 0L, uri.toString())
            ext == "docx" || ext == "wps" || ext == "pptx" -> OfficePreviewActivity.start(this, url, displayName, ext, 0L)
            ext == "pdf" -> PdfPreviewActivity.start(this, url, displayName)
            ext in PanFile.EXT_AUDIO -> AudioPreviewActivity.start(this, url, displayName)
            // 视频直接给原始 file:// / content://，避免本地 HTTP 服务多一层转发造成卡顿
            ext in PanFile.EXT_VIDEO -> VideoPreviewActivity.start(this, uri.toString(), displayName)
            ext in PanFile.EXT_IMAGE -> ImagePreviewActivity.start(this, url, displayName)
            else -> {
                toast("暂不支持打开 .$ext 文件")
                finish()
                return
            }
        }
        finish()
    }

    private fun queryName(resolver: ContentResolver, uri: Uri): String? {
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return c.getString(idx)
                }
            }
        } catch (ig: Throwable) { }
        return null
    }

    private fun guessMime(name: String): String? {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
    }

    private fun extFromMime(mime: String?): String {
        if (mime == null) return ""
        return when {
            mime == "application/pdf" -> "pdf"
            mime == "application/vnd.ms-excel" -> "xls"
            mime == "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "xlsx"
            mime == "application/msword" -> "doc"
            mime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
            mime == "application/vnd.ms-powerpoint" -> "ppt"
            mime == "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> "pptx"
            mime.startsWith("text/plain") -> "txt"
            mime.startsWith("text/html") -> "html"
            mime.startsWith("audio/") -> "mp3"
            mime.startsWith("video/") -> "mp4"
            mime.startsWith("image/") -> "png"
            else -> ""
        }
    }

    private fun toast(s: String) {
        try { Toast.makeText(this, s, Toast.LENGTH_SHORT).show() } catch (ig: Throwable) { }
    }
}
