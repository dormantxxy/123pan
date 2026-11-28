package com.pan.mobile.model

import com.pan.mobile.R
import org.json.JSONObject

/**
 * 云盘文件项 —— 对应 /b/api/file/list/new 返回的 InfoList 元素。
 */
data class PanFile(
    val fileId: Long,
    val name: String,
    val type: Int,          // 1 = 文件夹，0 = 文件
    val size: Long,
    val parentFileId: Long,
    val category: Int,
    val updateAt: String,
    val etag: String = "",
    val s3keyFlag: String = ""
) {
    val isDir: Boolean get() = type == 1

    val ext: String
        get() = name.substringAfterLast('.', "").lowercase()

    companion object {

        fun from(o: JSONObject): PanFile = PanFile(
            fileId = o.optLong("FileId"),
            name = o.optString("FileName"),
            type = o.optInt("Type"),
            size = o.optLong("Size"),
            parentFileId = o.optLong("ParentFileId"),
            category = o.optInt("Category"),
            updateAt = o.optString("UpdateAt"),
            etag = o.first("Etag", "etag", "ETag"),
            s3keyFlag = o.first(
                "S3KeyFlag", "S3keyFlag", "S3keyflag", "s3keyFlag", "s3KeyFlag",
                "s3Keyflag", "S3KEYFLAG", "s3keyflag"
            )
        )

        /** 从 JSON 中取第一个非空字段（兼容分享列表返回的各种大小写） */
        private fun JSONObject.first(vararg keys: String): String {
            for (k in keys) {
                val v = optString(k, "")
                if (v.isNotEmpty()) return v
            }
            return ""
        }

        /** 可预览的图片扩展名 */
        val EXT_IMAGE = setOf("jpg", "jpeg", "jpe", "jfif", "pjpeg", "png", "apng", "gif", "bmp", "webp", "heic", "heif", "avif", "ico", "svg")
        val EXT_VIDEO = setOf("mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "m4v", "3gp", "mpeg", "mpg", "ts", "rmvb")
        val EXT_AUDIO = setOf("mp3", "flac", "wav", "aac", "ogg", "m4a", "wma", "ape", "opus")
        val EXT_TEXT = setOf("txt", "md", "log", "json", "xml", "yml", "yaml", "ini", "cfg", "conf", "csv", "java", "kt", "js", "css", "html", "htm", "py", "c", "cpp", "h", "sh", "bat", "sql")
        val EXT_PDF = setOf("pdf")
        val EXT_DOC = setOf("doc", "docx", "wps", "odt")
        val EXT_XLS = setOf("xls", "xlsx", "ods", "csv")
        val EXT_PPT = setOf("ppt", "pptx", "odp")

        /** 按文件名取图标（传输卡片用：任务里只存了文件名） */
        fun iconOfName(name: String): Int {
            val n = name.lowercase()
            if (!n.contains('.')) return R.drawable.foler
            val e = n.substringAfterLast('.', "")
            return when (e) {
                "pdf" -> R.drawable.pdf_file
                "doc", "docx" -> R.drawable.word_file
                "xls", "xlsx" -> R.drawable.excel_file
                "ppt", "pptx" -> R.drawable.ppt_file
                "zip", "rar", "7z", "tar", "gz", "bz2", "xz" -> R.drawable.zip_file
                "apk", "xapk" -> R.drawable.apk_file
                "ipa" -> R.drawable.ipa_file
                "exe", "msi" -> R.drawable.exe_file
                "psd" -> R.drawable.psd_file
                "ai" -> R.drawable.ai_file
                "ae" -> R.drawable.ae_file
                "eps" -> R.drawable.eps_file
                "swf" -> R.drawable.flash_file
                "ttf", "otf", "woff", "woff2" -> R.drawable.font_file
                "key" -> R.drawable.keynote_file
                "numbers" -> R.drawable.numbers_file
                "pages" -> R.drawable.pages_file
                "html", "htm" -> R.drawable.html_file
                "txt", "md", "log" -> R.drawable.txt_file
                else -> when {
                    e in EXT_IMAGE -> R.drawable.image_file
                    e in EXT_VIDEO -> R.drawable.video_file
                    e in EXT_AUDIO -> R.drawable.audio_file
                    else -> R.drawable.unknown_file
                }
            }
        }

        /** 文件类型图标（对应原版 appicons.js 的 iconForName） */
        fun iconOf(f: PanFile): Int {
            if (f.isDir) return R.drawable.foler
            return when (f.ext) {
                "pdf" -> R.drawable.pdf_file
                "doc", "docx" -> R.drawable.word_file
                "xls", "xlsx" -> R.drawable.excel_file
                "ppt", "pptx" -> R.drawable.ppt_file
                "zip", "rar", "7z", "tar", "gz", "bz2", "xz" -> R.drawable.zip_file
                "apk", "xapk" -> R.drawable.apk_file
                "ipa" -> R.drawable.ipa_file
                "exe", "msi" -> R.drawable.exe_file
                "psd" -> R.drawable.psd_file
                "ai" -> R.drawable.ai_file
                "ae" -> R.drawable.ae_file
                "eps" -> R.drawable.eps_file
                "swf" -> R.drawable.flash_file
                "ttf", "otf", "woff", "woff2" -> R.drawable.font_file
                "key" -> R.drawable.keynote_file
                "numbers" -> R.drawable.numbers_file
                "pages" -> R.drawable.pages_file
                "html", "htm" -> R.drawable.html_file
                "txt", "md", "log" -> R.drawable.txt_file
                else -> when {
                    f.ext in EXT_IMAGE -> R.drawable.image_file
                    f.ext in EXT_VIDEO -> R.drawable.video_file
                    f.ext in EXT_AUDIO -> R.drawable.audio_file
                    else -> R.drawable.unknown_file
                }
            }
        }

        /** 人类可读体积（对应 app.js fmtSize） */
        fun fmtSize(b: Long): String = when {
            b < 0 -> ""
            b < 1024 -> "$b B"
            b < 1048576 -> String.format("%.1f KB", b / 1024.0)
            b < 1073741824L -> String.format("%.1f MB", b / 1048576.0)
            else -> String.format("%.2f GB", b / 1073741824.0)
        }
    }
}