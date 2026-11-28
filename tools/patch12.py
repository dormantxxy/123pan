# -*- coding: utf-8 -*-
import io, os, sys

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"

def read(rel):
    return io.open(os.path.join(ROOT, rel), "r", encoding="utf-8").read()

def write(rel, s):
    io.open(os.path.join(ROOT, rel), "w", encoding="utf-8", newline="").write(s)
    print("[OK] " + rel)

def patch(rel, old, new, count=1):
    s = read(rel)
    n = s.count(old)
    if n != count:
        print("[FAIL] %s: expected %d, found %d" % (rel, count, n))
        print(old[:300]); sys.exit(1)
    write(rel, s.replace(old, new, count))

PANAPI = "app/src/main/java/com/pan/mobile/net/PanApi.kt"
FILES = "app/src/main/java/com/pan/mobile/ui/FilesFragment.kt"
MANIFEST = "app/src/main/AndroidManifest.xml"

# 1. PanApi 压缩包云解压接口
patch(PANAPI,
'''    /** 原版 buildVcodeCands：3 host × ops × 3 参数名（passport/phoneNo/mobile）直连兜底 */''',
'''    // ==================== 压缩包云解压（官方 archive/file 协议） ====================

    private const val ARCH_API = "https://api.123pan.cn/b/api/restful/goapi/v1/archive/file/"

    /** 发起压缩包列表解析：GET archive/file/list?fileId=xx → data.taskId */
    fun archList(fileId: Long, cb: (taskId: String?, msg: String?) -> Unit) {
        ApiClient.get(ARCH_API + "list?fileId=" + fileId, true) { r ->
            val d = r.json()
            if (d != null && d.optInt("code", -1) == 0) {
                val data = d.optJSONObject("data")
                val tid = data?.optString("taskId", "") ?: ""
                if (tid.isNotEmpty()) cb(tid, null)
                else cb(null, "不支持的压缩文件类型，无法进行解压")
            } else {
                cb(null, d?.optString("message", "") ?: (r.error ?: "无法解析"))
            }
        }
    }

    /** 查询解析/解压状态：state 2=完成 3=失败 */
    fun archStatus(
        fileId: Long,
        taskId: String,
        taskType: Int,
        cb: (state: Int, data: JSONObject?, msg: String?) -> Unit
    ) {
        val q = "status?fileId=" + fileId + "&taskId=" + URLEncoder.encode(taskId, "UTF-8") +
            "&taskType=" + taskType
        ApiClient.get(ARCH_API + q, true) { r ->
            val d = r.json()
            if (d != null && d.optInt("code", -1) == 0 && d.optJSONObject("data") != null) {
                val data = d.optJSONObject("data")!!
                cb(data.optInt("state", -1), data, null)
            } else {
                cb(-1, null, d?.optString("message", "") ?: (r.error ?: "未知错误"))
            }
        }
    }

    /** 提交云端解压：POST archive/file/uncompress {fileId,targetFileId,taskId,list} */
    fun archUncompress(
        fileId: Long,
        targetId: Long,
        taskId: String,
        list: JSONArray,
        cb: (ok: Boolean, msg: String) -> Unit
    ) {
        val body = JSONObject()
            .put("fileId", fileId)
            .put("targetFileId", targetId)
            .put("taskId", taskId)
            .put("list", list)
            .toString()
        ApiClient.post(ARCH_API + "uncompress", body, true) { r ->
            val d = r.json()
            if (d != null && d.optInt("code", -1) == 0) cb(true, "已提交云端解压")
            else cb(false, d?.optString("message", "") ?: (r.error ?: "解压失败"))
        }
    }

    /** 原版 buildVcodeCands：3 host × ops × 3 参数名（passport/phoneNo/mobile）直连兜底 */''')

# 2. FilesFragment：压缩包预览路由
patch(FILES,
'''    private fun isPreviewable(f: PanFile): Boolean {
        val ext = f.ext
        return ext in PanFile.EXT_IMAGE || ext in PanFile.EXT_VIDEO ||
            ext in PanFile.EXT_TEXT || ext in PanFile.EXT_AUDIO ||
            ext in PanFile.EXT_PDF || ext in PanFile.EXT_DOC ||
            ext in PanFile.EXT_XLS || ext in PanFile.EXT_PPT
    }''',
'''    private fun isPreviewable(f: PanFile): Boolean {
        val ext = f.ext
        return ext in PanFile.EXT_IMAGE || ext in PanFile.EXT_VIDEO ||
            ext in PanFile.EXT_TEXT || ext in PanFile.EXT_AUDIO ||
            ext in PanFile.EXT_PDF || ext in PanFile.EXT_DOC ||
            ext in PanFile.EXT_XLS || ext in PanFile.EXT_PPT ||
            isArchiveName(f.name)
    }

    /** 原版 isArchOtherExt：zip/rar/7z/tar/gz/bz2/cab/arj/lzh/ace/iso/tgz + tar.* */
    private fun isArchiveName(name: String): Boolean {
        val n = name.lowercase()
        if (n.endsWith(".tar.gz") || n.endsWith(".tar.bz2") || n.endsWith(".tar.xz")) return true
        val e = n.substringAfterLast('.', "")
        return e in setOf("zip", "rar", "7z", "tar", "gz", "bz2", "cab", "arj", "lzh", "ace", "iso", "tgz")
    }''')

patch(FILES,
'''    private fun openPreview(f: PanFile) {
        val ctx = requireContext()
        val ext = f.ext
        val kind = when {''',
'''    private fun openPreview(f: PanFile) {
        val ctx = requireContext()
        val ext = f.ext
        // 压缩包：原版 previewArchiveOther —— 云解压协议，不需要下载直链
        if (isArchiveName(f.name)) {
            hideToolbar()
            ZipPreviewActivity.start(ctx, f.fileId, f.name, dirId)
            return
        }
        val kind = when {''')

# 3. Manifest 注册 ZipPreviewActivity
patch(MANIFEST,
'''        <activity android:name="com.pan.mobile.ui.MainDeviceActivity" android:exported="false" />''',
'''        <activity android:name="com.pan.mobile.ui.MainDeviceActivity" android:exported="false" />
        <activity
            android:name="com.pan.mobile.ui.ZipPreviewActivity"
            android:exported="false"
            android:configChanges="orientation|screenSize|keyboardHidden|uiMode|density|fontScale|locale|layoutDirection" />''')

print("ALL OK")
