#!/usr/bin/env python3
import re

with open("app/src/main/java/com/pan/mobile/net/PanApi.kt", "r") as f:
    content = f.read()

old = '''    fun shareDir(
        shareKey: String,
        pwd: String,
        parentFileId: String,
        cb: (list: List<PanFile>, err: String?) -> Unit
    ) {
        val withPwd = shareKey.indexOf('-') < 0 && pwd.isNotEmpty()
        var q = ApiClient.WEB_HOST + "/b/api/share/get?ShareKey=" + URLEncoder.encode(shareKey, "UTF-8") +
            "&parentFileId=" + URLEncoder.encode(parentFileId, "UTF-8") +
            "&Page=1&limit=200&next=0&orderBy=file_name&orderDirection=asc&event=homeListFile"
        if (withPwd) q += "&SharePwd=" + URLEncoder.encode(pwd, "UTF-8")
        ApiClient.get(q, true) { r ->
            val d = r.json()
            if (d != null && d.optInt("code", -1) == 0) {
                val arr = d.optJSONObject("data")?.optJSONArray("InfoList")
                val out = ArrayList<PanFile>()
                if (arr != null) {
                    for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(PanFile.from(it)) }
                }
                cb(out, null)
            } else {
                cb(emptyList(), d?.optString("message", "") ?: (r.error ?: "分享不存在、已失效或提取码错误"))
            }
        }
    }'''

new = '''    fun shareDir(
        shareKey: String,
        pwd: String,
        parentFileId: String,
        cb: (list: List<PanFile>, err: String?) -> Unit
    ) {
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
    }'''

if old in content:
    content = content.replace(old, new)
    with open("app/src/main/java/com/pan/mobile/net/PanApi.kt", "w") as f:
        f.write(content)
    print("shareDir OK")
else:
    print("OLD NOT FOUND - checking content...")
    # Try to find shareDir function
    idx = content.find("fun shareDir(")
    if idx >= 0:
        print(content[idx:idx+200])