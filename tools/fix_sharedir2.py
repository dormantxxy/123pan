with open("app/src/main/java/com/pan/mobile/net/PanApi.kt", "r") as f:
    content = f.read()

# Find shareDir function
idx = content.find("fun shareDir(")
assert idx > 0, "shareDir not found"
# Find end - next "    fun " or "    // ==" after this
end = content.find("    /** 分享文件的下载直链", idx)
if end < 0: end = content.find("    // ==================== 离线下载", idx)
assert end > 0, "end of shareDir not found"

old = content[idx:end-1]  # -1 to remove leading spaces before next section

new = '''    fun shareDir(
        shareKey: String,
        pwd: String,
        parentFileId: String,
        cb: (list: List<PanFile>, err: String?) -> Unit
    ) {
        // 1:1 原版 loadShareDir: 先无pwd请求, 失败再带pwd重试
        fun attempt(withPwd: Boolean) {
            val base = "https://api.123pan.cn/b/api/share/get?ShareKey=" + URLEncoder.encode(shareKey, "UTF-8") +
                "&parentFileId=" + URLEncoder.encode(parentFileId, "UTF-8") +
                "&Page=1&limit=200&next=0&orderBy=file_name&orderDirection=asc&event=homeListFile"
            val q = if (withPwd && pwd.isNotEmpty()) base + "&SharePwd=" + URLEncoder.encode(pwd, "UTF-8") else base
            ApiClient.get(q, true) { r ->
                val d = r.json()
                if (d != null && d.optInt("code", -1) == 0) {
                    val arr = d.optJSONObject("data")?.optJSONArray("InfoList")
                    val out = ArrayList<PanFile>()
                    if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(PanFile.from(it)) }
                    cb(out, null)
                } else if (!withPwd && pwd.isNotEmpty()) {
                    attempt(true)
                } else {
                    cb(emptyList(), d?.optString("message", "") ?: (r.error ?: "分享不存在、已失效或提取码错误"))
                }
            }
        }
        attempt(shareKey.indexOf('-') < 0 && pwd.isNotEmpty())
    }
'''

content = content.replace(old, new)
with open("app/src/main/java/com/pan/mobile/net/PanApi.kt", "w") as f:
    f.write(content)
print("shareDir retry logic added")