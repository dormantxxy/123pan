package com.pan.mobile.ui

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.pan.mobile.R
import com.pan.mobile.model.PanFile
import com.pan.mobile.net.PanApi
import com.pan.mobile.net.Session
import org.json.JSONArray
import org.json.JSONObject

/**
 * 压缩包云解压预览 —— 完整移植原版 previewArchiveOther / archLoadList / pollArchStatus / doArchUncompress：
 *   GET  archive/file/list?fileId=xx             → data.taskId
 *   GET  archive/file/status?fileId&taskId&taskType=1|2 → state 2=完成 / 3=失败
 *   POST archive/file/uncompress {fileId,targetFileId,taskId,list}
 * UI：居中标题顶栏 + VIP 横幅 + 卡片化文件列表 + 底部主操作按钮（现代化样式）。
 */
class ZipPreviewActivity : Activity() {

    companion object {
        const val EXTRA_FILE_ID = "file_id"
        const val EXTRA_NAME = "name"
        const val EXTRA_PARENT_ID = "parent_id"
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private val ARCH_ERR = mapOf(
            6001 to "未知错误", 6002 to "解压失败", 6003 to "解压密码错误",
            6004 to "创建文件失败", 7001 to "压缩包已损坏，无法解压",
            7002 to "文件已被删除", 7003 to "文件已被禁用"
        )
        fun start(ctx: android.content.Context, fileId: Long, name: String, parentId: Long) {
            val i = android.content.Intent(ctx, ZipPreviewActivity::class.java)
            i.putExtra(EXTRA_FILE_ID, fileId)
            i.putExtra(EXTRA_NAME, name)
            i.putExtra(EXTRA_PARENT_ID, parentId)
            ctx.startActivity(i)
        }
    }

    private val d get() = resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * d + 0.5f).toInt()

    private val statusBarH: Int by lazy {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        if (id > 0) runCatching { resources.getDimensionPixelSize(id) }.getOrDefault(0) else 0
    }

    private var fileId = 0L
    private var zipName = ""
    private var parentId = 0L
    private var taskId = ""
    private var entries: JSONArray? = null
    private val stack = ArrayList<JSONObject>()
    private val selected = LinkedHashMap<String, JSONObject>()
    private val ui = Handler(Looper.getMainLooper())
    private var retry = 0

    private lateinit var listBox: LinearLayout
    private lateinit var mainBtn: TextView
    private lateinit var selAllBtn: TextView
    private lateinit var vipText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Session.init(this)
        fileId = intent.getLongExtra(EXTRA_FILE_ID, 0L)
        zipName = intent.getStringExtra(EXTRA_NAME) ?: "压缩包"
        parentId = intent.getLongExtra(EXTRA_PARENT_ID, 0L)
        setStatusBar()
        buildUi()
        refreshVip()
        loadList()
    }

    private fun setStatusBar() {
        try {
            val w = window
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            w.statusBarColor = 0xFFFFFFFF.toInt()
            var flags = w.decorView.systemUiVisibility
            flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            w.decorView.systemUiVisibility = flags
        } catch (ig: Throwable) { }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF5F7FB.toInt())
        }

        // ---- 顶栏：✕ / 标题居中 / 全选 ----
        val header = FrameLayout(this).apply {
            setBackgroundColor(0xFFFFFFFF.toInt())
            // 用户要求整体上移 20dp：直接减少顶部内边距，避免负 translation 被白条裁剪遮挡
            setPadding(0, Math.max(0, statusBarH - dp(28f)), 0, 0)
            clipChildren = false
        }
        val exit = ImageView(this).apply {
            setImageResource(R.drawable.back)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(9f), dp(9f), dp(9f), dp(9f))
            isClickable = true
            setOnClickListener { finish() }
        }
        header.addView(exit, FrameLayout.LayoutParams(dp(40f), dp(52f)).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            leftMargin = dp(6f)
        })
        val title = TextView(this).apply {
            text = zipName
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            setPadding(dp(4f), 0, 0, 0)
        }
        header.addView(title, FrameLayout.LayoutParams(MATCH, MATCH).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            leftMargin = dp(68f); rightMargin = dp(96f)
        })
        selAllBtn = TextView(this).apply {
            text = "全选"
            gravity = Gravity.CENTER
            setTextColor(0xFF2F6BFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(13f), 0, dp(13f), 0)
            background = GradientDrawable().apply {
                setColor(0xFFEAF1FF.toInt())
                cornerRadius = dp(9f).toFloat()
            }
            isClickable = true
            setOnClickListener { toggleAll() }
        }
        header.addView(selAllBtn, FrameLayout.LayoutParams(WRAP, dp(30f)).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            rightMargin = dp(18f)
        })
        root.addView(header, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(10f) })

        // ---- VIP 横幅 ----
        val banner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13f), dp(10f), dp(13f), dp(10f))
            background = GradientDrawable().apply {
                setColor(0xFFFFF8E8.toInt())
                cornerRadius = dp(12f).toFloat()
                setStroke(Math.max(1, dp(1f)), 0x59E7A93B)
            }
        }
        banner.addView(TextView(this).apply {
            text = "VIP"
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 9f * d)
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
            background = GradientDrawable().apply {
                setColor(0xFFE7A93B.toInt())
                cornerRadius = dp(6f).toFloat()
            }
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(9f) })
        vipText = TextView(this).apply {
            text = "尊敬的用户，您还不是vip用户，暂不支持云解压特权"
            setTextColor(0xFFA8741A.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12.5f * d)
        }
        banner.addView(vipText, LinearLayout.LayoutParams(0, WRAP, 1f))
        root.addView(banner, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            leftMargin = dp(18f); rightMargin = dp(18f); bottomMargin = dp(10f)
        })

        // ---- 文件列表 ----
        val sv = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
        }
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sv.addView(listBox, ViewGroup.LayoutParams(MATCH, WRAP))
        root.addView(sv, LinearLayout.LayoutParams(MATCH, 0, 1f))

        // ---- 底部按钮 ----
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
            setPadding(dp(18f), dp(10f), dp(18f), dp(14f))
        }
        mainBtn = TextView(this).apply {
            text = "取消"
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF4F7CFF.toInt(), 0xFF6C5CE7.toInt())
            ).apply { cornerRadius = dp(12f).toFloat() }
            isClickable = true
            setOnClickListener {
                if (mainBtn.text == "取消") { finish(); return@setOnClickListener }
                if (selected.isEmpty()) doUncompress(parentId) else pickTarget()
            }
        }
        bottom.addView(mainBtn, LinearLayout.LayoutParams(MATCH, dp(46f)))
        root.addView(bottom, LinearLayout.LayoutParams(MATCH, WRAP))

        setContentView(root)
    }

    /** 用户要求：系统返回键逐级返回；顶部 ✕ 按钮直接关闭 */
    override fun onBackPressed() {
        if (stack.isNotEmpty()) {
            stack.removeAt(stack.size - 1)
            render()
        } else {
            super.onBackPressed()
        }
    }

    private fun refreshVip() {
        PanApi.userInfo { data ->
            if (isFinishing) return@userInfo
            var vip = data?.optBoolean("isVip", false) == true || data?.optBoolean("IsVip", false) == true
            val level = data?.optInt("vipLevel", data?.optInt("VipLevel", 0) ?: 0) ?: 0
            if (level > 0) vip = true
            vipText.text = if (vip) "尊敬的VIP，您正在尊享文件云解压特权"
            else "尊敬的用户，您还不是vip用户，暂不支持云解压特权"
        }
    }

    private fun showMsg(msg: String, error: Boolean = false) {
        listBox.removeAllViews()
        listBox.addView(TextView(this).apply {
            text = msg
            gravity = Gravity.CENTER
            setTextColor(if (error) 0xFFE5484D.toInt() else 0xFF8A93A3.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13.5f * d)
            setLineSpacing(dp(6f).toFloat(), 1f)
            setPadding(dp(18f), dp(40f), dp(18f), dp(40f))
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        mainBtn.text = "取消"
    }

    private fun loadList() {
        showMsg("正在云端解析压缩包...（不消耗下载流量）")
        PanApi.archList(fileId) { tid, msg ->
            if (isFinishing) return@archList
            if (tid == null) {
                showMsg("无法解析：" + (msg ?: "不支持的压缩文件类型，无法进行解压"), true)
            } else {
                taskId = tid
                retry = 0
                pollStatus(1, 0)
            }
        }
    }

    private fun pollStatus(taskType: Int, tries: Int) {
        if (tries > 80) { showMsg("云端处理超时，请稍后重试", true); return }
        PanApi.archStatus(fileId, taskId, taskType) { state, data, msg ->
            if (isFinishing) return@archStatus
            when (state) {
                2 -> {
                    if (taskType == 1) {
                        entries = data?.optJSONArray("list") ?: JSONArray()
                        render()
                    } else {
                        toast("文件解压成功")
                        finish()
                    }
                }
                3 -> {
                    if (taskType == 1 && retry < 2) {
                        retry++
                        showMsg("正在重新解析压缩包...（第 " + (retry + 1) + " 次尝试）")
                        ui.postDelayed({ loadList() }, 700)
                    } else {
                        showMsg("处理失败：" + archErr(data?.optInt("errCode", 0) ?: 0, data?.optString("errMsg", "") ?: ""), true)
                    }
                }
                else -> ui.postDelayed({ pollStatus(taskType, tries + 1) }, 900)
            }
        }
    }

    private fun archErr(code: Int, fallback: String): String = ARCH_ERR[code] ?: fallback.ifEmpty { "错误码 $code" }

    private fun currentEntries(): List<JSONObject> {
        val arr = if (stack.isEmpty()) entries else stack.last().optJSONArray("childFiles")
        val out = ArrayList<JSONObject>()
        if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        return out
    }

    private fun pathOf(e: JSONObject): String {
        val name = e.optString("fileName", "")
        return if (stack.isEmpty()) name else stack.joinToString("/") { it.optString("fileName", "") } + "/" + name
    }

    private fun render() {
        listBox.removeAllViews()
        if (stack.isNotEmpty()) {
            val back = TextView(this).apply {
                text = "‹ 返回上级"
                setTextColor(0xFF2F6BFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 13.5f * d)
                setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(dp(20f), dp(12f), dp(20f), dp(12f))
                isClickable = true
                setOnClickListener { stack.removeAt(stack.size - 1); render() }
            }
            listBox.addView(back, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        val cur = currentEntries()
        val dirs = cur.filter { it.optInt("fileType", 0) == 1 }
        val files = cur.filter { it.optInt("fileType", 0) != 1 }
        val view = dirs + files
        if (view.isEmpty()) {
            listBox.addView(TextView(this).apply {
                text = if (stack.isEmpty()) "压缩包内没有文件" else "此文件夹为空"
                gravity = Gravity.CENTER
                setTextColor(0xFF8A93A3.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 13.5f * d)
                setPadding(0, dp(40f), 0, 0)
            }, LinearLayout.LayoutParams(MATCH, WRAP))
            updateBottom()
            return
        }
        view.forEach { e ->
            val isDir = e.optInt("fileType", 0) == 1
            val path = pathOf(e)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
                background = GradientDrawable().apply {
                    setColor(0xFFFFFFFF.toInt())
                    cornerRadius = dp(14f).toFloat()
                }
                isClickable = true
            }
            val icon = ImageView(this).apply {
                setImageResource(PanFile.iconOfName(e.optString("fileName", "")))
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            row.addView(icon, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { rightMargin = dp(11f) })
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(TextView(this).apply {
                text = e.optString("fileName", "")
                setTextColor(0xFF1A2332.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            }, LinearLayout.LayoutParams(MATCH, WRAP))
            val sz = if (isDir) "文件夹" else PanFile.fmtSize(archSizeOf(e))
            val tm = e.optString("createTime", "").replace("T", " ").take(16)
            info.addView(TextView(this).apply {
                text = if (tm.isNotEmpty()) tm + " · " + sz else sz
                setTextColor(0xFF9AA3B2.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 11.5f * d)
                setPadding(0, dp(3f), 0, 0)
            }, LinearLayout.LayoutParams(MATCH, WRAP))
            row.addView(info, LinearLayout.LayoutParams(0, WRAP, 1f))
            if (isDir) {
                row.addView(TextView(this).apply {
                    text = "›"
                    setTextColor(0xFFB0B6C2.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f * d)
                }, LinearLayout.LayoutParams(WRAP, WRAP))
                row.setOnClickListener {
                    val kids = e.optJSONArray("childFiles")
                    if (kids == null || kids.length() == 0) { toast("该文件夹为空"); return@setOnClickListener }
                    stack.add(e)
                    render()
                }
            } else {
                val on = selected.containsKey(path)
                val ck = TextView(this).apply {
                    text = if (on) "✓" else ""
                    gravity = Gravity.CENTER
                    setTextColor(0xFFFFFFFF.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        if (on) {
                            setColor(0xFF4F7CFF.toInt())
                            setStroke(Math.max(1, dp(1.5f)), 0xFF4F7CFF.toInt())
                        } else {
                            setColor(0x00000000)
                            setStroke(Math.max(1, dp(1.5f)), 0x400F172A)
                        }
                    }
                }
                row.addView(ck, LinearLayout.LayoutParams(dp(22f), dp(22f)))
                row.setOnClickListener {
                    if (selected.containsKey(path)) selected.remove(path) else selected[path] = e
                    render()
                }
            }
            listBox.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply {
                leftMargin = dp(14f); rightMargin = dp(14f); bottomMargin = dp(6f)
            })
        }
        updateBottom()
    }

    private fun archSizeOf(e: JSONObject): Long {
        val kids = e.optJSONArray("childFiles")
        if (kids != null && kids.length() > 0) {
            var sum = 0L
            for (i in 0 until kids.length()) kids.optJSONObject(i)?.let { sum += archSizeOf(it) }
            return sum
        }
        return e.optLong("fileSize", 0L)
    }

    private fun currentFiles(): List<JSONObject> = currentEntries().filter { it.optInt("fileType", 0) != 1 }

    private fun toggleAll() {
        val files = currentFiles()
        if (files.isEmpty()) { toast("当前目录没有可勾选的文件"); return }
        val allOn = files.all { selected.containsKey(pathOf(it)) }
        files.forEach { if (allOn) selected.remove(pathOf(it)) else selected[pathOf(it)] = it }
        render()
    }

    private fun updateBottom() {
        val files = currentFiles()
        val allOn = files.isNotEmpty() && files.all { selected.containsKey(pathOf(it)) }
        selAllBtn.text = if (allOn) "取消全选" else "全选"
        mainBtn.text = if (selected.isEmpty()) "全部解压" else "解压到"
    }

    private fun copyEntry(e: JSONObject): JSONObject {
        val o = JSONObject()
        val it = e.keys()
        while (it.hasNext()) {
            val k = it.next()
            when (k) {
                "__depth", "__parents", "__path" -> {}
                "childFiles" -> {
                    val kids = e.optJSONArray(k)
                    if (kids != null && kids.length() > 0) {
                        val na = JSONArray()
                        for (i in 0 until kids.length()) kids.optJSONObject(i)?.let { na.put(copyEntry(it)) }
                        o.put(k, na)
                    }
                }
                else -> o.put(k, e.opt(k))
            }
        }
        return o
    }

    private fun buildSubmitList(): JSONArray {
        val out = JSONArray()
        if (selected.isEmpty()) {
            currentEntries().forEach { out.put(copyEntry(it)) }
            return out
        }
        val keys = selected.keys.toList()
        keys.forEachIndexed { idx, key ->
            val covered = keys.any { other -> other != key && key.startsWith(other + "/") }
            if (covered) return@forEachIndexed
            val e = selected[key] ?: return@forEachIndexed
            val o = copyEntry(e)
            if (e.optInt("fileType", 0) != 1) o.remove("childFiles")
            out.put(o)
        }
        return out
    }

    private fun pickTarget() {
        MovePickerDialog.show(
            this, "解压到", "选择要解压到的文件夹（点「确定解压」解压到当前目录）",
            "确定解压", emptyList()
        ) { targetId ->
            doUncompress(targetId)
        }
    }

    private fun doUncompress(targetId: Long) {
        val list = buildSubmitList()
        if (list.length() == 0) { toast("压缩包内没有可解压的文件"); return }
        toast("正在提交解压...")
        PanApi.archUncompress(fileId, targetId, taskId, list) { ok, msg ->
            if (isFinishing) return@archUncompress
            if (ok) {
                toast("已提交云端解压，完成后会出现在" + (if (targetId != 0L) "所选目录" else "当前目录"))
                finish()
            } else {
                toast(msg)
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
