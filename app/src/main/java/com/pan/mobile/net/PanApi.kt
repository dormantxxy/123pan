package com.pan.mobile.net

import com.pan.mobile.model.PanFile
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * 业务接口封装 —— 逐条对应原版 app.js 的 api(...) 调用。
 *
 * 成功判定：code == 0。
 * 直链域名：大部分在 api.123pan.cn；离线下载 / 公告 / 设备 / 账号信息在 api.123278.com。
 */
object PanApi {

    private const val V2 = "https://api.123278.com"

    // ==================== 文件列表 ====================

    /**
     * 文件列表（app.js: api('GET', API.list + '?' + params, '', true, cb)）
     * 响应: d.data.InfoList / d.data.Total
     */
    fun fileList(
        parentFileId: Long,
        orderBy: String = "file_name",
        orderDir: String = "asc",
        keyword: String? = null,
        cb: (list: List<PanFile>, total: Long, err: String?) -> Unit
    ) {
        val params = StringBuilder()
            .append("driveId=0&limit=200&next=0")
            .append("&orderBy=").append(orderBy)
            .append("&orderDirection=").append(orderDir)
            .append("&parentFileId=").append(if (keyword.isNullOrEmpty()) parentFileId else 0L)
            .append("&trashed=false&Page=1&OnlyLookAbnormalFile=0")
        if (!keyword.isNullOrEmpty()) {
            params.append("&SearchData=").append(URLEncoder.encode(keyword, "UTF-8"))
        }
        ApiClient.get(Api.list + "?" + params.toString(), true) { r ->
            val d = r.json()
            if (d != null && d.optInt("code", -1) != 0 && d.optJSONObject("data") == null) {
                cb(emptyList(), 0L, d.optString("message", "加载失败"))
                return@get
            }
            val data = d?.optJSONObject("data")
            val arr = data?.optJSONArray("InfoList")
            val out = ArrayList<PanFile>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { out.add(PanFile.from(it)) }
                }
            }
            cb(out, data?.optLong("Total") ?: 0L, if (d == null) (r.error ?: "解析失败") else null)
        }
    }

    /** 目录选择器用：只取文件夹（orderBy=file_id / desc，与原版 loadPickerDir 一致） */
    fun dirList(parentFileId: Long, cb: (list: List<PanFile>, err: String?) -> Unit) {
        val params = "driveId=0&limit=200&next=0&orderBy=file_id&orderDirection=desc" +
            "&parentFileId=$parentFileId&trashed=false&Page=1&OnlyLookAbnormalFile=0"
        ApiClient.get(Api.list + "?" + params, true) { r ->
            val d = r.json()
            val arr = d?.optJSONObject("data")?.optJSONArray("InfoList")
            val out = ArrayList<PanFile>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { out.add(PanFile.from(it)) }
                }
            }
            cb(out, if (d == null) (r.error ?: "加载失败") else null)
        }
    }

    /** 用户信息（app.js API.userInfo） */
    fun userInfo(cb: (JSONObject?) -> Unit) {
        ApiClient.get(Api.userInfo, true) { r -> cb(r.json()?.optJSONObject("data")) }
    }

    /**
     * 取下载直链（app.js doDownload + buildDownloadBody + pickDownloadUrl）
     * 文件夹走 batch_download_info，文件走 download_info。
     *
     * 健壮性（对齐 1.0.120 + 修复“主页文件列表首次下载失败”）：
     *   · DownloadUrl/downloadUrl/url 之外，再兜底 dispatchList[0].prefix + downloadPath 拼接；
     *   · URL 合法性校验（必须以 http(s) 开头，兼容 // 协议相对）；
     *   · 拿到无效/拆分直链时自动重取一次（等价于重新建立下载任务）。
     */
    fun downloadUrl(f: PanFile, cb: (url: String?, msg: String?) -> Unit) {
        val url: String
        val body: String
        if (f.isDir) {
            url = Api.batchDownload
            body = JSONObject()
                .put("fileIdList", JSONArray().put(JSONObject().put("fileId", f.fileId)))
                .toString()
        } else {
            url = Api.download
            // 实测（2026-12）服务端强校验 FileName/Size/Etag，缺任一项返回
            // 400「请输入 FileName/Size/Etag」；全部给对后回 code=0 + DownloadUrl。
            // 必须用大写键名：小写 fileId/size/etag/s3keyFlag 会被服务端忽略。
            body = JSONObject()
                .put("driveId", 0)
                .put("fileId", f.fileId)
                .put("FileName", f.name)
                .put("Size", f.size)
                .put("Etag", f.etag)
                .put("S3KeyFlag", f.s3keyFlag)
                .toString()
        }
        fun attempt(round: Int) {
            ApiClient.post(url, body, true) { r ->
                val d = r.json()
                val link = pickDownloadLink(d)
                if (link != null) {
                    cb(link, null)
                    return@post
                }
                if (round == 0) {
                    attempt(1)   // 首次拿到无效/拆分直链 → 自动重取一次
                    return@post
                }
                cb(null, d?.optString("message", "") ?: (r.error ?: "获取下载链接失败"))
            }
        }
        attempt(0)
    }

    /** 从 download_info / share download 响应里取合法直链；取不到返回 null */
    private fun pickDownloadLink(d: JSONObject?): String? {
        var link = ""
        val data = d?.optJSONObject("data")
        if (data != null) {
            link = data.optString("DownloadUrl", "")
            if (link.isEmpty()) link = data.optString("downloadUrl", "")
            if (link.isEmpty()) link = data.optString("url", "")
            if (link.isEmpty()) {
                val prefix = data.optJSONArray("dispatchList")?.optJSONObject(0)?.optString("prefix", "") ?: ""
                val dpath = data.optString("downloadPath", "") ?: ""
                if (prefix.isNotEmpty() && dpath.isNotEmpty()) link = prefix + dpath
            }
        } else {
            val o = d?.optJSONArray("data")?.optJSONObject(0)
            if (o != null) {
                link = o.optString("DownloadUrl", "")
                if (link.isEmpty()) link = o.optString("url", "")
            }
        }
        link = link.trim()
        if (link.startsWith("http://") || link.startsWith("https://")) return link
        if (link.startsWith("//")) return "https:" + link
        return null
    }

    // ==================== 下载流量 / 每日任务 ====================

    /**
     * 下载前流量预检（官方 /api/file/download/traffic/check）。
     * body {"Fids":[fileId]} → data.balance（剩余字节）/ isTrafficExceeded。
     */
    fun trafficCheck(fileIds: List<Long>, cb: (balance: Long, exceeded: Boolean, err: String?) -> Unit) {
        val arr = JSONArray()
        fileIds.forEach { arr.put(it) }
        val body = JSONObject().put("Fids", arr).toString()
        ApiClient.post(Api.trafficCheck, body, true) { r ->
            val d = r.json()
            val data = d?.optJSONObject("data")
            if (d == null || data == null) {
                cb(0L, false, d?.optString("message", "") ?: (r.error ?: "流量查询失败"))
                return@post
            }
            cb(
                data.optLong("balance", data.optLong("originalRemainTraffic", 0L)),
                data.optBoolean("isTrafficExceeded", false),
                null
            )
        }
    }

    /** 每日任务（看广告领流量）单项 */
    data class TaskAction(
        val actionId: Int,
        val targetCount: Int,
        val progress: Int,
        val status: Int,        // 0=进行中 2=已完成
        val rewardBytes: Long
    ) {
        val done: Boolean get() = status == 2 || (targetCount > 0 && progress >= targetCount)
    }

    /**
     * 每日任务列表：GET /api/task/list
     * 返回按 actionId 倒序的 10 个「看广告」任务（前 5 个各 100MB 流量）。
     */
    fun taskList(cb: (actions: List<TaskAction>, groupName: String, err: String?) -> Unit) {
        ApiClient.get(Api.taskList, true) { r ->
            val d = r.json()
            val data = d?.optJSONObject("data")
            if (d == null || data == null) {
                cb(emptyList(), "", d?.optString("message", "") ?: (r.error ?: "任务加载失败"))
                return@get
            }
            val groupName = data.optJSONObject("group")?.optString("name", "") ?: ""
            val arr = data.optJSONArray("actions")
            val out = ArrayList<TaskAction>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val rw = o.optJSONArray("rewards")?.optJSONObject(0)
                    out.add(
                        TaskAction(
                            actionId = o.optInt("action_id", 0),
                            targetCount = o.optInt("target_count", 0),
                            progress = o.optInt("progress", 0),
                            status = o.optInt("status", 0),
                            rewardBytes = rw?.optLong("reward_num", 0L) ?: 0L
                        )
                    )
                }
            }
            out.sortByDescending { it.actionId }
            cb(out, groupName, null)
        }
    }

    // ==================== 新建 / 重命名 / 删除 / 移动 ====================

    /** 新建文件夹： POST /b/api/file/upload_request（app.js doNewFolder） */
    fun mkdir(parentFileId: Long, name: String, cb: (ok: Boolean, msg: String) -> Unit) {
        val body = JSONObject()
            .put("driveId", 0)
            .put("etag", "")
            .put("fileName", name)
            .put("parentFileId", parentFileId)
            .put("size", 0)
            .put("type", 1)
            .put("duplicate", 1)
            .put("NotReuse", true)
            .put("event", "newCreateFolder")
            .put("operateType", "2")
            .toString()
        ApiClient.post(Api.mkdir, body, true) { r ->
            val d = r.json()
            cb(d?.optInt("code", -1) == 0, d?.optString("message", "") ?: (r.error ?: ""))
        }
    }

    // ==================== 个人中心（抓包接口，逐条照 app.js） ====================

    /** 获取短信验证码： POST get_vcode（多主机重试） */
    fun sendVcode(phone: String, operation: Int, cb: (ok: Boolean, msg: String) -> Unit) {
        val body = JSONObject()
            .put("passport", phone).put("operation", operation)
            .put("step", 1).put("event", 2).put("operateType", 0).put("aliVersion", 2)
            .toString()
        val urls = listOf(
            "https://user.123pan.cn/api/user/get_vcode",
            V2 + "/api/user/get_vcode",
            ApiClient.API + "/api/user/get_vcode"
        )
        var i = 0
        fun next() {
            if (i >= urls.size) { cb(false, "验证码发送失败"); return }
            val u = urls[i++]
            ApiClient.post(u, body, true) { r ->
                val d = r.json()
                if (d != null && d.optInt("code", -1) == 0) cb(true, "验证码已发送")
                else next()
            }
        }
        next()
    }

    /**
     * 设置密码发码（网易易盾 validate）—— 1:1 原版 sendPwdVcode：
     *   body {operateType:8, operation:1, passport:<number>, step:1, validate:<易盾凭证>}
     *   走 android 头（普通 ApiClient），多 host；data.VerifyUser=true 表示验证失败需重试。
     */
    fun sendPwdVcode(phone: String, validate: String, cb: (ok: Boolean, msg: String) -> Unit) {
        val body = JSONObject()
            .put("operateType", 8).put("operation", 1)
            .put("passport", phone.toLongOrNull() ?: 0L)
            .put("step", 1).put("validate", validate)
            .toString()
        val urls = listOf(
            V2 + "/api/user/get_vcode",
            ApiClient.API + "/api/user/get_vcode"
        )
        var i = 0
        fun next() {
            if (i >= urls.size) { cb(false, "发码失败，请稍后重试"); return }
            val u = urls[i++]
            ApiClient.post(u, body, true) { r ->
                val d = r.json()
                if (d != null && d.optInt("code", -1) == 0) {
                    val dd = d.optJSONObject("data")
                    if (dd != null && dd.optBoolean("VerifyUser", false)) {
                        cb(false, "验证失败，请重试")
                        return@post
                    }
                    val tc = dd?.optJSONObject("traceless")?.optInt("code", 0) ?: 0
                    if (tc != 0 && tc != 200) {
                        cb(false, "安全验证未通过，请重试")
                        return@post
                    }
                    cb(true, "验证码已发送")
                } else next()
            }
        }
        next()
    }

    /** 更换手机号：POST /api/user/modify_passport（原版 doPhoneSave 多 host × 多 body） */
    fun modifyPassport(newPhone: String, code: String, cb: (ok: Boolean, msg: String) -> Unit) {
        val ts = System.currentTimeMillis() / 1000
        val urls = listOf(
            V2 + "/api/user/modify_passport",
            V2 + "/b/api/user/modify_passport",
            ApiClient.API + "/api/user/modify_passport"
        )
        val bodies = listOf(
            JSONObject().put("new_passport", newPhone).put("new_vcode", code).put("new_timestamp", ts).toString(),
            JSONObject().put("passport", newPhone).put("vcode", code).toString()
        )
        var ui = 0
        var bi = 0
        var last = ""
        fun next() {
            if (ui >= urls.size) { cb(false, last.ifEmpty { "更换失败" }); return }
            if (bi >= bodies.size) { ui++; bi = 0; next(); return }
            ApiClient.post(urls[ui], bodies[bi++], true) { r ->
                val d = r.json()
                if (d != null && d.optInt("code", -1) == 0) cb(true, "手机号码更改成功")
                else { last = d?.optString("message", "") ?: (r.error ?: ""); next() }
            }
        }
        next()
    }

    /** 更换邮箱发码： GET ?mail= 失败则 POST {mail}/{email}（原版 doEmailGetCode 三通道） */
    fun mailCode(mail: String, cb: (ok: Boolean, msg: String) -> Unit) {
        var last = ""
        fun done(d: JSONObject?, next: () -> Unit) {
            if (d != null && d.optInt("code", -1) == 0) {
                cb(true, "验证码已发送至邮箱")
            } else {
                last = d?.optString("message", "") ?: ""
                next()
            }
        }
        ApiClient.get(ApiClient.API + "/api/get/mail_code?mail=" + URLEncoder.encode(mail, "UTF-8"), true) { r ->
            done(r.json()) {
                ApiClient.post(ApiClient.API + "/api/get/mail_code", JSONObject().put("mail", mail).toString(), true) { r2 ->
                    done(r2.json()) {
                        ApiClient.post(ApiClient.API + "/api/get/mail_code", JSONObject().put("email", mail).toString(), true) { r3 ->
                            done(r3.json()) {
                                cb(false, "验证码发送失败：" + (last.ifEmpty { "接口不可用" }))
                            }
                        }
                    }
                }
            }
        }
    }

    /** 更换邮箱： POST EXT_API /api/option/mail（原版 doEmailSave 两套 body 变体） */
    fun optionMail(mail: String, code: String, cb: (ok: Boolean, msg: String) -> Unit) {
        val bodies = listOf(
            JSONObject().put("mail", mail).put("code", code).toString(),
            JSONObject().put("Mail", mail).put("Code", code).toString()
        )
        var i = 0
        var last = ""
        fun next() {
            if (i >= bodies.size) { cb(false, "操作失败：" + last.ifEmpty { "接口不可用" }); return }
            ApiClient.post(ApiClient.API + "/api/option/mail", bodies[i++], true) { r ->
                val d = r.json()
                if (d != null && d.optInt("code", -1) == 0) cb(true, "邮箱操作成功")
                else { last = d?.optString("message", "") ?: (r.error ?: ""); next() }
            }
        }
        next()
    }

    /** 修改密码： POST /api/user/forget_pwd {vcode,passport,operateType:5,password,password2,timestamp} */
    fun forgetPwd(phone: String, code: String, p1: String, p2: String, cb: (ok: Boolean, msg: String) -> Unit) {
        val body = JSONObject()
            .put("vcode", code)
            .put("passport", phone.toLongOrNull() ?: 0L)
            .put("operateType", 5)
            .put("password", p1)
            .put("password2", p2)
            .put("timestamp", System.currentTimeMillis())
            .toString()
        val urls = listOf(V2 + "/api/user/forget_pwd", ApiClient.API + "/api/user/forget_pwd")
        var i = 0
        fun next() {
            if (i >= urls.size) { cb(false, "修改失败"); return }
            val u = urls[i++]
            ApiClient.post(u, body, true) { r ->
                val d = r.json()
                if (d != null && d.optInt("code", -1) == 0) cb(true, "密码修改成功") else next()
            }
        }
        next()
    }

    /** 重命名： POST /a/api/file/rename */
    fun rename(fileId: Long, name: String, cb: (ok: Boolean, msg: String) -> Unit) {
        val body = JSONObject().put("driveId", 0).put("fileId", fileId)
            .put("fileName", name).put("duplicate", 1).toString()
        ApiClient.post(Api.rename, body, true) { r ->
            val d = r.json()
            cb(d?.optInt("code", -1) == 0, d?.optString("message", "") ?: (r.error ?: ""))
        }
    }

    /** 删除（移入回收站）： POST /a/api/file/trash，event=intoRecycle */
    fun trash(fileIds: List<Long>, cb: (ok: Boolean, msg: String) -> Unit) {
        val arr = JSONArray()
        fileIds.forEach { id -> arr.put(JSONObject().put("FileId", id)) }
        val body = JSONObject()
            .put("RequestSource", JSONObject.NULL)
            .put("driveId", 0)
            .put("event", "intoRecycle")
            .put("fileTrashInfoList", arr)
            .put("operatePlace", 1)
            .put("operation", true)
            .toString()
        ApiClient.post(Api.trash, body, true) { r ->
            val d = r.json()
            cb(d?.optInt("code", -1) == 0, d?.optString("message", "") ?: (r.error ?: ""))
        }
    }

    /**
     * 移动： POST /b/api/file/mod_pid
     * 原版 body： { parentFileId, fileIdList: [{ FileId }] }
     */
    fun move(fileIds: List<Long>, toParentId: Long, cb: (ok: Boolean, msg: String) -> Unit) {
        val ids = JSONArray()
        fileIds.forEach { id -> ids.put(JSONObject().put("FileId", id)) }
        val body = JSONObject()
            .put("parentFileId", toParentId)
            .put("fileIdList", ids)
            .toString()
        ApiClient.post(Api.move, body, true) { r ->
            val d = r.json()
            cb(d?.optInt("code", -1) == 0, d?.optString("message", "") ?: (r.error ?: ""))
        }
    }

    /**
     * 复制：原版「临时分享 + 转存」实现（doCopyViaShare）
     * 步骤：share/create（临时 1 天）→ 解析 ShareKey → /b/api/file/copy/async 转存到目标目录
     */
    fun copyTo(
        items: List<PanFile>,
        toParentId: Long,
        cb: (ok: Boolean, msg: String) -> Unit
    ) {
        if (items.isEmpty()) {
            cb(false, "没有可复制的文件")
            return
        }
        val first = items[0]
        val ids = items.joinToString(",") { it.fileId.toString() }
        val shareBody = JSONObject()
            .put("driveId", 0)
            .put("expiration", shareExpiration(1))
            .put("fileIdList", ids)
            .put("shareName", first.name + if (items.size > 1) " 等${items.size}项" else "")
            .put("sharePwd", "")
            .put("event", "shareCreate")
            .put("fileNum", items.size)
            .put("renameVisible", false)
            .put("shareTypeValue", 1)
            .put("shareModality", 1)
            .put("operatePlace", 1)
            .put("trafficSwitch", true)
            .toString()
        ApiClient.post(Api.shareCreate, shareBody, true) { r ->
            val d = r.json()
            if (d == null || d.optInt("code", -1) != 0 || d.optJSONObject("data") == null) {
                cb(false, "创建临时分享失败：" + (d?.optString("message", "") ?: (r.error ?: "")))
                return@post
            }
            val dt = d.optJSONObject("data")
            val shareKey = dt?.optString("ShareKey", "") ?: ""
            if (shareKey.isEmpty()) {
                cb(false, "临时分享未返回 ShareKey")
                return@post
            }
            shareTransfer(shareKey, "", items, toParentId, cb)
        }
    }

    // ==================== 回收站 ====================

    /** 回收站列表（app.js loadRecycle） */
    fun recycleList(cb: (list: List<PanFile>, err: String?) -> Unit) {
        val params = "driveId=0&limit=500&next=0&orderBy=file_id&orderDirection=desc" +
            "&parentFileId=0&trashed=true&Page=1&OnlyLookAbnormalFile=0"
        ApiClient.get(Api.list + "?" + params, true) { r ->
            val d = r.json()
            val arr = d?.optJSONObject("data")?.optJSONArray("InfoList")
                ?: d?.optJSONObject("data")?.optJSONArray("Info")
            val out = ArrayList<PanFile>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { out.add(PanFile.from(it)) }
                }
            }
            cb(out, if (d == null) (r.error ?: "加载失败") else null)
        }
    }

    /** 还原： POST /a/api/file/trash（event=restore, operation=false, safeBox=false） */
    fun recycleRestore(fileId: Long, cb: (ok: Boolean, msg: String) -> Unit) {
        val arr = JSONArray().put(JSONObject().put("FileId", fileId))
        val body = JSONObject()
            .put("RequestSource", JSONObject.NULL)
            .put("driveId", 0)
            .put("event", "recycleRestore")
            .put("fileTrashInfoList", arr)
            .put("operatePlace", 1)
            .put("operation", false)
            .put("safeBox", false)
            .toString()
        ApiClient.post(Api.trash, body, true) { r ->
            val d = r.json()
            cb(d?.optInt("code", -1) == 0, d?.optString("message", "") ?: (r.error ?: ""))
        }
    }

    /** 彻底删除： POST /a/api/file/delete
     * 实测（对 https://api.123pan.cn/a/api/file/delete）：
     *   fileIdList 必须是「对象数组」 [{FileId: xxx}] —— 传数字数组 [xxx] 会返回
     *   `json: cannot unmarshal number into Go struct field FileApiFileDeleteReq.fileIdList of type dto.FileId`。
     *   成功返回 code=7301（已删除，系统释放空间需要一段时间）。
     */
    fun recycleDelete(fileIds: List<Long>, cb: (ok: Boolean, msg: String) -> Unit) {
        val ids = JSONArray()
        fileIds.forEach { id -> ids.put(JSONObject().put("FileId", id)) }
        val body = JSONObject()
            .put("RequestSource", JSONObject.NULL)
            .put("event", "recycleDelete")
            .put("fileIdList", ids)
            .put("operatePlace", 1)
            .toString()
        ApiClient.post(Api.trashDelete, body, true) { r ->
            val d = r.json()
            val c = d?.optInt("code", -1) ?: -1
            cb(c == 0 || c == 7301, d?.optString("message", "") ?: (r.error ?: ""))
        }
    }

    /** 清空回收站： POST /a/api/file/trash_delete_all（code 7301 也算成功） */
    fun recycleClearAll(cb: (ok: Boolean, msg: String) -> Unit) {
        val body = JSONObject()
            .put("RequestSource", JSONObject.NULL)
            .put("event", "recycleClear")
            .toString()
        ApiClient.post(Api.trashDeleteAll, body, true) { r ->
            val d = r.json()
            val c = d?.optInt("code", -1) ?: -1
            cb(c == 0 || c == 7301, d?.optString("message", "") ?: (r.error ?: ""))
        }
    }

    // ==================== 分享 ====================

    /**
     * 有效期字符串 —— 1:1 搬自原版 shareExpiration(expireValue)：
     *   4/null → 2099-12-12T08:00:00+08:00；1→+24h；2→+168h；3→+720h
     */
    fun shareExpiration(expireValue: Int): String {
        if (expireValue == 4 || expireValue <= 0) return "2099-12-12T08:00:00+08:00"
        val hours = when (expireValue) {
            1 -> 24L
            2 -> 168L
            else -> 720L
        }
        val d = java.util.Date(System.currentTimeMillis() + hours * 3600L * 1000L)
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'+08:00'", java.util.Locale.US)
        fmt.timeZone = java.util.TimeZone.getTimeZone("GMT+08:00")
        return fmt.format(d)
    }

    /**
     * 创建分享 —— 1:1 搬自原版 doCreateShare：
     *   pwdType: 1=随机提取码 2=无提取码 3=自定义提取码（4=直连走 doShareDirect）
     *   expireVal: 1=1天 2=7天 3=30天 4=永久有效
     * 回调（分享链接, 提取码, 错误）——链接拼装规则同原版 shareLinkList → userId → www
     */
    fun shareCreate(
        items: List<PanFile>,
        pwdType: Int,
        expireVal: Int,
        customPwd: String,
        cb: (link: String?, pwd: String?, err: String?) -> Unit
    ) {
        if (items.isEmpty()) {
            cb(null, null, "没有可分享的文件")
            return
        }
        val first = items[0]
        val ids = items.joinToString(",") { it.fileId.toString() }
        val body = JSONObject()
            .put("driveId", 0)
            .put("expiration", shareExpiration(expireVal))
            .put("fileIdList", ids)
            .put("shareName", first.name + if (items.size > 1) " 等${items.size}项" else "")
            .put("sharePwd", if (pwdType == 3) customPwd else "")
            .put("event", "shareCreate")
            .put("fileNum", items.size)
            .put("renameVisible", false)
            .put("shareTypeValue", pwdType)
            .put("shareModality", expireVal)
            .put("operatePlace", 1)
            .put("trafficSwitch", true)
            .toString()
        ApiClient.post(Api.shareCreate, body, true) { r ->
            val d = r.json()
            if (d == null || d.optInt("code", -1) != 0 || d.optJSONObject("data") == null) {
                cb(null, null, d?.optString("message", "") ?: (r.error ?: "创建分享失败"))
                return@post
            }
            val dt = d.optJSONObject("data")!!
            val shareKey = dt.optString("ShareKey", "")
            var key = shareKey
            var pwd = ""
            val dash = shareKey.indexOf('-')
            if (dash >= 0) {
                key = shareKey.substring(0, dash)
                pwd = shareKey.substring(dash + 1)
            }
            // 链接：shareLinkList.list[0] → standBy → userId.share → www
            var link = ""
            val sl = dt.optJSONObject("shareLinkList")
            if (sl != null) {
                val arr = sl.optJSONArray("list")
                if (arr != null && arr.length() > 0) link = arr.optString(0, "")
                if (link.isEmpty()) link = sl.optString("standBy", "")
            }
            if (link.isNotEmpty()) {
                link = link.replace("share.canary.123pan.cn", "share.123pan.cn")
            } else {
                val userId = dt.optString("UserId", dt.optString("userId", ""))
                link = if (userId.matches(Regex("\\d+")))
                    "https://$userId.share.123pan.cn/123pan/$shareKey"
                else
                    "https://www.123pan.com/s/$key"
            }
            val finalPwd = when (pwdType) {
                1 -> pwd
                3 -> customPwd
                else -> ""
            }
            cb(link, finalPwd, null)
        }
    }

    /** 我的分享列表： GET /b/api/share/list?...（openMyShares） */
    fun shareList(cb: (list: List<JSONObject>, err: String?) -> Unit) {
        val url = "/b/api/share/list?driveId=0&limit=500&next=0&orderBy=fileId" +
            "&orderDirection=desc&event=shareListFile&operateType=1"
        ApiClient.get(url, true) { r ->
            val d = r.json()
            val data = d?.optJSONObject("data")
            val arr = data?.optJSONArray("ShareInfoList")
                ?: data?.optJSONArray("InfoList")
                ?: data?.optJSONArray("list")
            val out = ArrayList<JSONObject>()
            if (arr != null) {
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
            }
            cb(out, if (d == null) (r.error ?: "加载失败") else null)
        }
    }

    /** 取消分享： POST /b/api/share/delete */
    fun shareCancel(shareId: Long, cb: (ok: Boolean, msg: String) -> Unit) {
        val arr = JSONArray().put(JSONObject().put("shareId", shareId))
        val body = JSONObject()
            .put("driveId", 0)
            .put("shareInfoList", arr)
            .put("isPayShare", 0)
            .put("event", "shareCancel")
            .put("operatePlace", 2)
            .toString()
        ApiClient.post("/b/api/share/delete", body, true) { r ->
            val d = r.json()
            cb(d?.optInt("code", -1) == 0, d?.optString("message", "") ?: (r.error ?: ""))
        }
    }

    /**
     * 分享内容列表： GET /b/api/share/get?ShareKey=…&parentFileId=…&event=homeListFile[&SharePwd=…]
     * 与原版一致：ShareKey 已含提取码时不再单传 SharePwd
     */
        fun shareDir(
        shareKey: String,
        pwd: String,
        parentFileId: String,
        cb: (list: List<PanFile>, err: String?) -> Unit
    ) {
        // 1:1 对应 1.0.120 loadShareDir：share_key=裸key + 始终带 SharePwd（可为空），单次请求
        val q = "/b/api/share/get?ShareKey=" + URLEncoder.encode(shareKey, "UTF-8") +
            "&SharePwd=" + URLEncoder.encode(pwd, "UTF-8") +
            "&parentFileId=" + URLEncoder.encode(parentFileId, "UTF-8") +
            "&Page=1&limit=200&next=0&orderBy=file_name&orderDirection=asc&event=homeListFile"
        ApiClient.get(ApiClient.withSign(q), true) { r ->
            val d = r.json()
            if (d != null && d.optInt("code", -1) == 0) {
                val arr = d.optJSONObject("data")?.optJSONArray("InfoList")
                val out = ArrayList<PanFile>()
                if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(PanFile.from(it)) }
                cb(out, null)
            } else {
                cb(emptyList(), d?.optString("message", "") ?: (r.error ?: "分享不存在、已失效或提取码错误"))
            }
        }
    }

    /** 分享文件的下载直链： POST /api/v2/share/download/info */
    /** 转存： POST /b/api/file/copy/async */
    fun shareTransfer(
        shareKey: String,
        pwd: String,
        items: List<PanFile>,
        toParentId: Long,
        cb: (ok: Boolean, msg: String) -> Unit
    ) {
        val dash = shareKey.indexOf('-')
        val arr = org.json.JSONArray()
        items.forEach { it ->
            arr.put(org.json.JSONObject()
                .put("file_id", it.fileId).put("file_name", it.name)
                .put("etag", it.etag).put("size", it.size)
                .put("parent_file_id", toParentId).put("drive_id", 0).put("type", it.type))
        }
        val body = org.json.JSONObject()
            .put("share_key", shareKey)
            .put("share_pwd", pwd)
            .put("current_level", 1).put("event", "transfer")
            .put("file_list", arr).toString()
        ApiClient.post(ApiClient.withSign("/b/api/file/copy/async"), body, true) { r ->
            val d = r.json()
            cb(d?.optInt("code", -1) == 0, d?.optString("message", "") ?: (r.error ?: ""))
        }
    }
    fun shareDownloadUrl(
        shareKey: String,
        pwd: String,
        f: PanFile,
        cb: (url: String?, msg: String?) -> Unit
    ) {
        // 1:1 原版 dlinkDownloadUrl / fetchShareDownloadUrl：
        //   POST /api/v2/share/download/info
        //   body: {ShareKey, FileID, S3keyFlag, Size, Etag}（S3keyFlag/Etag 是服务端强校验字段）
        //   resp: data.dispatchList[0].prefix + data.downloadPath 拼成直链
        val s3 = f.s3keyFlag
        val etag = f.etag
        if (s3.isEmpty() || etag.isEmpty()) {
            cb(null, "缺少下载参数（S3keyFlag / Etag），请刷新分享列表后重试")
            return
        }
        val body = JSONObject()
            .put("ShareKey", shareKey)
            .put("SharePwd", pwd)
            .put("FileID", f.fileId)
            .put("S3keyFlag", s3)
            .put("Size", f.size)
            .put("Etag", etag)
            .toString()
        ApiClient.post("/api/v2/share/download/info", body, true) { r ->
            val d = r.json()
            if (d != null && d.optInt("code", -1) != 0) {
                val m = d.optString("message", "").ifEmpty { d.optString("error", "") }
                cb(null, m.ifEmpty { (r.error ?: "下载接口返回 code=" + d.optInt("code", -1)) })
                return@post
            }
            val data = d?.optJSONObject("data")
            var link = data?.optString("DownloadUrl", "") ?: ""
            if (link.isEmpty()) link = data?.optString("downloadUrl", "") ?: ""
            if (link.isEmpty()) link = data?.optString("url", "") ?: ""
            if (link.isEmpty()) {
                val prefix = data?.optJSONArray("dispatchList")?.optJSONObject(0)?.optString("prefix", "") ?: ""
                val dpath = data?.optString("downloadPath", "") ?: ""
                if (prefix.isNotEmpty() && dpath.isNotEmpty()) link = prefix + dpath
            }
            if (link.isNotEmpty()) cb(link, null)
            else cb(null, d?.optString("message", "")?.ifEmpty { r.error ?: "接口未返回下载地址" })
        }
    }

    // ==================== 离线下载（api.123278.com） ====================

    /** 解析： POST /b/api/v2/offline_download/task/resolve  body {urls} */
    fun offlineResolve(url: String, cb: (resourceId: Long, fileIds: List<Long>, err: String?) -> Unit) {
        val body = JSONObject().put("urls", url).toString()
        ApiClient.post(V2 + "/b/api/v2/offline_download/task/resolve", body, true) { r ->
            val d = r.json()
            val data = d?.optJSONObject("data")
            val list = data?.optJSONArray("list")
            val first = list?.optJSONObject(0)
            val rid = first?.optLong("id", 0L) ?: 0L
            if (rid == 0L) {
                cb(0L, emptyList(), d?.optString("message", "") ?: (r.error ?: "解析失败"))
                return@post
            }
            val ids = ArrayList<Long>()
            val files = first?.optJSONArray("files")
            if (files != null) {
                for (i in 0 until files.length()) {
                    val id = files.optJSONObject(i)?.optLong("id", 0L) ?: 0L
                    if (id != 0L) ids.add(id)
                }
            }
            cb(rid, ids, null)
        }
    }

    /** 提交： POST /b/api/v2/offline_download/task/submit  body {resource_list:[{resource_id,select_file_id}]} */
    fun offlineSubmit(resourceId: Long, fileIds: List<Long>, cb: (ok: Boolean, msg: String) -> Unit) {
        val sel = JSONArray()
        fileIds.forEach { sel.put(it) }
        val res = JSONArray().put(
            JSONObject().put("resource_id", resourceId).put("select_file_id", sel)
        )
        val body = JSONObject().put("resource_list", res).toString()
        ApiClient.post(V2 + "/b/api/v2/offline_download/task/submit", body, true) { r ->
            val d = r.json()
            cb(d?.optInt("code", -1) == 0, d?.optString("message", "") ?: (r.error ?: ""))
        }
    }

    /** 已完成任务列表： POST /api/offline_download/task/list  body {page_size,current_page[,status_arr]} */
    fun offlineList(cb: (list: List<JSONObject>, err: String?) -> Unit) {
        val body = JSONObject()
            .put("page_size", 2000)
            .put("current_page", 1)
            .toString()
        ApiClient.post(V2 + "/api/offline_download/task/list", body, true) { r ->
            val d = r.json()
            val data = d?.optJSONObject("data") ?: d
            val arr = data?.optJSONArray("list")
            val out = ArrayList<JSONObject>()
            if (arr != null) {
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
            }
            cb(out, if (d == null) (r.error ?: "加载失败") else null)
        }
    }

    /** 删除离线任务： POST /api/offline_download/task/delete  body {task_ids:[…]} */
    fun offlineDelete(ids: List<Long>, cb: (ok: Boolean, msg: String) -> Unit) {
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        val body = JSONObject().put("task_ids", arr).toString()
        ApiClient.post(V2 + "/api/offline_download/task/delete", body, true) { r ->
            val d = r.json()
            cb(d?.optInt("code", -1) == 0, d?.optString("message", "") ?: (r.error ?: ""))
        }
    }

    // ==================== 注销账号 ====================

    /** 发送注销验证码： POST /api/user/get_vcode  body {phoneNo,operation:13} */
    fun logoffSendCode(phone: String, cb: (ok: Boolean, msg: String) -> Unit) {
        val body = JSONObject().put("phoneNo", phone).put("operation", 13).toString()
        ApiClient.post(V2 + "/api/user/get_vcode", body, true) { r ->
            val d = r.json()
            if (d?.optInt("code", -1) == 0) cb(true, "验证码已发送，请注意查收")
            else cb(false, d?.optString("message", "") ?: (r.error ?: "发码失败"))
        }
    }

    /** 确认注销： POST /api/user/log_off（原版 doLogoffConfirm 4 组抓包组合） */
    fun logoffConfirm(phone: String, code: String, cb: (ok: Boolean, msg: String) -> Unit) {
        val ts = System.currentTimeMillis() / 1000
        val urls = listOf(
            V2 + "/api/user/log_off",
            V2 + "/b/api/user/log_off",
            ApiClient.API + "/api/user/log_off"
        )
        val bodies = listOf(
            JSONObject().put("Vcode", code).put("Passport", phone).put("Timestamp", ts).put("validate", 1),
            JSONObject().put("Vcode", code).put("Passport", phone).put("Timestamp", ts),
            JSONObject().put("Vcode", code).put("passport", phone)
        )
        var ui = 0
        var bi = 0
        var last = ""
        fun next() {
            if (ui >= urls.size) { cb(false, last.ifEmpty { "注销失败" }); return }
            if (bi >= bodies.size) { ui++; bi = 0; next(); return }
            val b = bodies[bi++]
            ApiClient.post(urls[ui], b.toString(), true) { r ->
                val d = r.json()
                if (d != null && d.optInt("code", -1) == 0) cb(true, "注销成功")
                else { last = d?.optString("message", "") ?: (r.error ?: ""); next() }
            }
        }
        next()
    }

    // ==================== 公告 / 设备 / 账号 ====================

    /** 公告： GET https://api.123278.com/api/notice?page=1&page_size=100&type=255 */
    fun noticeList(cb: (list: List<JSONObject>, err: String?) -> Unit) {
        ApiClient.get(V2 + "/api/notice?page=1&page_size=100&type=255", true) { r ->
            val d = r.json()
            val data = d?.optJSONObject("data") ?: d
            val arr = data?.optJSONArray("list") ?: data?.optJSONArray("List")
                ?: data?.optJSONArray("notice_list") ?: data?.optJSONArray("NoticeList")
                ?: data?.optJSONArray("notices") ?: data?.optJSONArray("announcementList")
            val out = ArrayList<JSONObject>()
            if (arr != null) {
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
            }
            cb(out, if (d == null) (r.error ?: "加载失败") else null)
        }
    }

    /** 未读消息数： GET https://api.123278.com/api/notice?page=1&page_size=1&status=0&type=255 → data.count（原版 refreshNoticeBadge） */
    fun noticeUnread(cb: (n: Int) -> Unit) {
        ApiClient.get(V2 + "/api/notice?page=1&page_size=1&status=0&type=255", true) { r ->
            val d = r.json()
            val data = d?.optJSONObject("data") ?: d
            val n = data?.optInt("count", data?.optInt("Count", 0) ?: 0) ?: 0
            cb(n.coerceAtLeast(0))
        }
    }

    /** 设备列表： GET https://api.123278.com/b/api/user/device_list?operateType=2&event=deviceManagement
     *  实测返回 data.DeviceS（大写 S），字段：device_name/device_type/plat_form/login_type/ip/
     *  login_address/last_login_time/key/cur_device/img */
    fun deviceList(cb: (list: List<JSONObject>, err: String?) -> Unit) {
        val urls = listOf(
            V2 + "/b/api/user/device_list?operateType=2&event=deviceManagement",
            ApiClient.API + "/api/user/device_list",
            ApiClient.API + "/api/user/device_list?type=1",
            ApiClient.API + "/api/user/web_device_list",
            ApiClient.API + "/api/restful/goapi/v1/user/device/list"
        )
        var i = 0
        var lastErr = ""
        fun next() {
            if (i >= urls.size) { cb(emptyList(), lastErr.ifEmpty { "加载失败" }); return }
            ApiClient.get(urls[i++], true) { r ->
                val d = r.json()
                if (d == null) { lastErr = r.error ?: "加载失败"; next(); return@get }
                val data = d.optJSONObject("data") ?: d
                val arr = data.optJSONArray("DeviceS") ?: data.optJSONArray("deviceS")
                    ?: data.optJSONArray("list") ?: data.optJSONArray("List")
                    ?: data.optJSONArray("deviceList") ?: data.optJSONArray("DeviceList")
                if (arr == null) { lastErr = d.optString("message", "加载失败"); next(); return@get }
                val out = ArrayList<JSONObject>()
                for (j in 0 until arr.length()) arr.optJSONObject(j)?.let { out.add(it) }
                cb(out, null)
            }
        }
        next()
    }

    /** 主设备信息：GET device_list → data.masterDevice / MasterDevice（原版 openMainDevicePage 双 host） */
    fun deviceMaster(cb: (name: String?, isCurrent: Boolean) -> Unit) {
        val urls = listOf(
            V2 + "/b/api/user/device_list?operateType=2&event=deviceManagement",
            ApiClient.API + "/api/user/device_list"
        )
        var i = 0
        fun next() {
            if (i >= urls.size) { cb(null, false); return }
            ApiClient.get(urls[i++], true) { r ->
                val d = r.json()
                val data = d?.optJSONObject("data") ?: d
                val md = data?.optJSONObject("masterDevice") ?: data?.optJSONObject("MasterDevice")
                if (md == null) { next(); return@get }
                val name = md.optString("device_name", md.optString("deviceName", ""))
                val curRaw = md.opt("cur_device")
                val isCur = when {
                    curRaw == null -> md.optBoolean("isCurrent", false)
                    curRaw is Boolean -> curRaw
                    else -> curRaw.toString() == "1" || curRaw.toString().equals("true", true)
                }
                cb(name.ifEmpty { null }, isCur)
            }
        }
        next()
    }

    /** 设备下线（免验证码尝试）： POST /b/api/user/kick_device body {del_derive}，多 host（原版 kickDevice 第一步） */
    fun deviceKick(deviceId: String, cb: (ok: Boolean, msg: String) -> Unit) {
        val body = JSONObject().put("del_derive", deviceId).toString()
        val urls = listOf(
            V2 + "/b/api/user/kick_device",
            ApiClient.API + "/b/api/user/kick_device"
        )
        var i = 0
        val msgs = ArrayList<String>()
        fun next() {
            if (i >= urls.size) {
                cb(false, msgs.joinToString(" | ").ifEmpty { "接口暂不可用" })
                return
            }
            val u = urls[i++]
            ApiClient.post(u, body, true) { r ->
                val d = r.json()
                if (d != null && d.optInt("code", -1) == 0) {
                    cb(true, "该设备已退出登录")
                } else {
                    val m = d?.optString("message", "") ?: (r.error ?: "")
                    if (m.isNotEmpty()) msgs.add(m.take(80))
                    next()
                }
            }
        }
        next()
    }

    /** 设备下线（带验证码）： body {del_derive, v_code/vCode, passport}，多 host × 多 body（原版 doDvConfirm kick） */
    fun deviceKickVerify(deviceId: String, code: String, phone: String, cb: (ok: Boolean, msg: String) -> Unit) {
        val urls = listOf(
            V2 + "/b/api/user/kick_device",
            ApiClient.API + "/b/api/user/kick_device"
        )
        val bodies = listOf(
            JSONObject().put("del_derive", deviceId).put("v_code", code).put("passport", phone),
            JSONObject().put("del_derive", deviceId).put("vCode", code).put("passport", phone)
        )
        var ui = 0
        var bi = 0
        var last = ""
        fun next() {
            if (ui >= urls.size) { cb(false, last.ifEmpty { "接口不可用" }); return }
            if (bi >= bodies.size) { ui++; bi = 0; next(); return }
            val b = bodies[bi++]
            ApiClient.post(urls[ui], b.toString(), true) { r ->
                val d = r.json()
                if (d != null && d.optInt("code", -1) == 0) cb(true, "该设备已退出登录")
                else { last = d?.optString("message", "") ?: (r.error ?: ""); next() }
            }
        }
        next()
    }

    /** 绑定主设备： PUT /b/api/device/set body {vCode}，多 host（原版 doDvConfirm master） */
    fun deviceSetMaster(code: String, cb: (ok: Boolean, msg: String) -> Unit) {
        val body = JSONObject().put("vCode", code).toString()
        val urls = listOf(
            V2 + "/b/api/device/set",
            ApiClient.API + "/b/api/device/set",
            V2 + "/api/device/set"
        )
        var i = 0
        var last = ""
        fun next() {
            if (i >= urls.size) { cb(false, last.ifEmpty { "接口不可用" }); return }
            val u = urls[i++]
            ApiClient.request("PUT", u, body, true) { r ->
                val d = r.json()
                if (d != null && d.optInt("code", -1) == 0) cb(true, "绑定成功：本机已设为主设备")
                else { last = d?.optString("message", "") ?: (r.error ?: ""); next() }
            }
        }
        next()
    }

    /** 修改昵称等： POST /b/api/user/modify_info */
    fun userModifyInfo(fields: JSONObject, cb: (ok: Boolean, msg: String) -> Unit) {
        ApiClient.post(V2 + "/b/api/user/modify_info", fields.toString(), true) { r ->
            val d = r.json()
            cb(d?.optInt("code", -1) == 0, d?.optString("message", "") ?: (r.error ?: ""))
        }
    }

    // ==================== 登录记录 / 申诉 / 公告（扩展二级页） ====================

    /** 登录记录： GET https://api.123278.com/api/user/use_history?page=1&limit=20 */
    fun useHistory(cb: (days: List<JSONObject>, err: String?) -> Unit) {
        ApiClient.get(V2 + "/api/user/use_history?page=1&limit=20", true) { r ->
            val d = r.json()
            val data = d?.optJSONObject("data") ?: d
            val arr = data?.optJSONArray("list") ?: data?.optJSONArray("List")
                ?: data?.optJSONArray("history") ?: data?.optJSONArray("info")
            val out = ArrayList<JSONObject>()
            if (arr != null) {
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
            }
            cb(out, if (d == null) (r.error ?: "加载失败") else null)
        }
    }

    /** 我的申诉： POST https://api.123278.com/api/appeal/list  body {page,pageSize} */
    fun appealList(cb: (list: List<JSONObject>, err: String?) -> Unit) {
        val body = JSONObject().put("page", 1).put("pageSize", 200).toString()
        ApiClient.post(V2 + "/api/appeal/list", body, true) { r ->
            val d = r.json()
            val data = d?.optJSONObject("data") ?: d
            val arr = data?.optJSONArray("list") ?: data?.optJSONArray("List")
                ?: data?.optJSONArray("appealList") ?: data?.optJSONArray("records")
            val out = ArrayList<JSONObject>()
            if (arr != null) {
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
            }
            cb(out, if (d == null) (r.error ?: "加载失败") else null)
        }
    }

    /** 公告列表： GET https://api.123278.com/api/announcement/list?page=1&limit=30 */
    fun announceList(cb: (list: List<JSONObject>, err: String?) -> Unit) {
        ApiClient.get(V2 + "/api/announcement/list?page=1&limit=30", true) { r ->
            val d = r.json()
            val data = d?.optJSONObject("data") ?: d
            val arr = data?.optJSONArray("list") ?: data?.optJSONArray("List")
                ?: data?.optJSONArray("announcementList")
            val out = ArrayList<JSONObject>()
            if (arr != null) {
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
            }
            cb(out, if (d == null) (r.error ?: "加载失败") else null)
        }
    }

    /** 获取验证码 V2： POST /b/api/user/get_vCodeV2（短信/邮箱通用） */    /** 获取验证码 V2： POST /b/api/user/get_vCodeV2（短信/邮箱通用） */
    fun getVCodeV2(passport: String, cb: (ok: Boolean, msg: String) -> Unit) {
        val body = JSONObject().put("passport", passport).toString()
        ApiClient.post(V2 + "/b/api/user/get_vCodeV2", body, true) { r ->
            val d = r.json()
            cb(d?.optInt("code", -1) == 0, d?.optString("message", "") ?: (r.error ?: ""))
        }
    }

    /**
     * 短信验证码发码 —— 1:1 移植原版 extVcodeSendWithCaptcha / sendVcodeLegacy / buildVcodeCands：
     *   · operation=6（踢设备）：固定走 get_vcode + traceless 通道（3 host × 4 body），不发 V2；
     *   · 其它 operation：先 get_vCodeV2（platform h5 + 阿里云无痕 captcha），失败后走
     *     buildVcodeCands（3 host × ops × 3 参数名 passport/phoneNo/mobile）直连兜底。
     */
    fun sendVcodeWithCaptcha(
        phone: String,
        operation: Int,
        captcha: String,
        cb: (ok: Boolean, msg: String) -> Unit
    ) {
        if (operation == 6) {
            sendVcodeLegacy(phone, operation, captcha, true, cb)
            return
        }
        var lastMsg = ""
        fun onOk() = cb(true, "验证码已发送，请注意查收")
        fun onFail(m: String) = cb(false, if (m.isNotEmpty()) m else lastMsg.ifEmpty { "请稍后重试" })

        fun legacyFallback() {
            val cands = buildVcodeCands(phone, listOf(operation, null, 4))
            var ci = 0
            fun nextC() {
                if (ci >= cands.size) { onFail(""); return }
                val c = cands[ci++]
                ApiClient.postH5(c.first, c.second, true) { r ->
                    val d = r.json()
                    val code = d?.optInt("code", -1) ?: -1
                    if (d != null && (code == 0 || code == 200)) {
                        val tl = d.optJSONObject("data")?.optJSONObject("traceless")
                        if (tl != null && tl.optInt("code", -1) != 0 && tl.optInt("code", -1) != 200) {
                            lastMsg = "需要安全验证，请稍后重试"
                            nextC()
                        } else onOk()
                    } else {
                        val m = d?.optString("message", "") ?: ""
                        if (m.isNotEmpty() && lastMsg.isEmpty()) lastMsg = m
                        nextC()
                    }
                }
            }
            nextC()
        }

        val body = JSONObject()
            .put("operation", operation).put("passport", phone)
            .put("platformAttr", "web").put("captcha", captcha)
            .put("sceneId", "nqiwjmw1")
        ApiClient.postH5("https://api.123278.com/b/api/user/get_vCodeV2", body.toString(), true) { r ->
            val d = r.json()
            val c = d?.optInt("code", -1) ?: -1
            if (d != null && (c == 0 || c == 200)) { onOk(); return@postH5 }
            val m = d?.optString("message", "") ?: ""
            if (m.isNotEmpty()) {
                if (c != -1 && c != 0 && c != 200) { onFail(m); return@postH5 }
                lastMsg = m
            }
            legacyFallback()
        }
    }

    /** 原版 sendVcodeLegacy：get_vcode + traceless（实测适合 operation=6 踢设备），3 host × 4 body */
    private fun sendVcodeLegacy(
        phone: String,
        operation: Int,
        captcha: String,
        onlySelf: Boolean,
        cb: (ok: Boolean, msg: String) -> Unit
    ) {
        val urls = listOf(
            "https://user.123pan.cn/api/user/get_vcode",
            "https://api.123278.com/api/user/get_vcode",
            "https://api.123pan.cn/api/user/get_vcode"
        )
        val bodies = listOf(
            JSONObject().put("passport", phone).put("operation", operation).put("step", 1)
                .put("event", 2).put("operateType", 0).put("aliVersion", 2).put("traceless", captcha),
            JSONObject().put("passport", phone).put("operation", 2).put("step", 1)
                .put("event", 2).put("operateType", 0).put("aliVersion", 2).put("traceless", captcha),
            JSONObject().put("passport", phone).put("operation", operation).put("step", 1)
                .put("event", 2).put("traceless", captcha),
            JSONObject().put("passport", phone).put("traceless", captcha)
        )
        var ui = 0
        var bi = 0
        var lastMsg = ""
        fun next() {
            if (ui >= urls.size) {
                cb(false, lastMsg.ifEmpty { "请稍后重试" })
                return
            }
            if (bi >= bodies.size) { ui++; bi = 0; next(); return }
            val b = bodies[bi++]
            ApiClient.postH5(urls[ui], b.toString(), true) { r ->
                val d = r.json()
                val c = d?.optInt("code", -1) ?: -1
                if (d != null && c == 0) {
                    val tl = d.optJSONObject("data")?.optJSONObject("traceless")
                    if (tl != null && tl.optInt("code", -1) != 0 && tl.optInt("code", -1) != 200) {
                        val m = d.optString("message", "")
                        if (m.isNotEmpty()) lastMsg = m
                        next()
                    } else {
                        cb(true, "验证码已发送，请注意查收")
                    }
                } else {
                    val m = d?.optString("message", "") ?: ""
                    if (m.isNotEmpty() && lastMsg.isEmpty()) lastMsg = m
                    next()
                }
            }
        }
        next()
    }

    // ==================== 压缩包云解压（官方 archive/file 协议） ====================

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

    /** 原版 buildVcodeCands：3 host × ops × 3 参数名（passport/phoneNo/mobile）直连兜底 */
    private fun buildVcodeCands(phone: String, ops: List<Int?>): List<Pair<String, String>> {
        val hosts = listOf("https://user.123pan.cn", "https://api.123278.com", "https://api.123pan.cn")
        val names = listOf("passport", "phoneNo", "mobile")
        val out = ArrayList<Pair<String, String>>()
        hosts.forEach { h ->
            ops.forEach { op ->
                names.forEach { n ->
                    val b = JSONObject().put(n, phone)
                    if (op != null) b.put("operation", op)
                    out.add(h + "/api/user/get_vcode" to b.toString())
                }
            }
        }
        return out
    }
}
