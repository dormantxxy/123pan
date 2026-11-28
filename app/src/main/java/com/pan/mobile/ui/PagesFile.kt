package com.pan.mobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.pan.mobile.R
import com.pan.mobile.model.PanFile
import com.pan.mobile.net.PanApi
import org.json.JSONObject

/**
 * 回收站 —— 对应原版 #page-recycle / loadRecycle / renderRecycle / doRecycleOp / recycleClearAll
 *
 * 列表： GET list?...&trashed=true&orderBy=file_id&orderDirection=desc&limit=500
 * 还原： POST /a/api/file/trash  {RequestSource:null,driveId:0,event:'restore',
 *        fileTrashInfoList:[{FileId}],operatePlace:1,operation:false,safeBox:false}
 * 彻底删除： POST /a/api/file/delete  {RequestSource:null,event:'delete',fileIdList:[id],operatePlace:1}
 * 清空：  POST /a/api/file/trash_delete_all  {RequestSource:null,event:'clear'}（code 7301 也算成功）
 */
class RecycleActivity : PageActivity() {

    override fun title(): String = "回收站"

    private lateinit var listBox: LinearLayout

    override fun buildContent(container: LinearLayout) {
        // 头部右侧：清空
        headerRight.addView(TextView(this).apply {
            text = "清空"
            gravity = Gravity.CENTER
            setTextColor(0xFFE5484D.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(dp(14f), dp(5f), dp(14f), dp(5f))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFFFDECEC.toInt())
                cornerRadius = dp(999f).toFloat()
            }
            isClickable = true
            setOnClickListener { clearAll() }
        }, LinearLayout.LayoutParams(WRAP, WRAP))

        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(listBox, LinearLayout.LayoutParams(MATCH, WRAP))
        load()
    }

    private fun load() {
        listBox.removeAllViews()
        listBox.addView(TextView(this).apply {
            text = "加载中..."
            gravity = Gravity.CENTER
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            setPadding(0, dp(40f), 0, 0)
        }, LinearLayout.LayoutParams(MATCH, WRAP))

        PanApi.recycleList { list, err ->
            if (isFinishing) return@recycleList
            listBox.removeAllViews()
            if (list.isEmpty()) {
                listBox.addView(emptyView(err ?: "回收站是空的"), LinearLayout.LayoutParams(MATCH, WRAP))
                return@recycleList
            }
            list.forEach { f ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(0xFFFFFFFF.toInt())
                        cornerRadius = dp(14f).toFloat()
                        setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt())
                    }
                    setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
                }
                val icon = android.widget.ImageView(this).apply {
                    setImageResource(PanFile.iconOf(f))
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                }
                card.addView(icon, LinearLayout.LayoutParams(dp(32f), dp(32f)).apply { rightMargin = dp(10f) })
                val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                info.addView(TextView(this).apply {
                    text = f.name
                    setTextColor(0xFF1A2332.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                }, LinearLayout.LayoutParams(MATCH, WRAP))
                info.addView(TextView(this).apply {
                    text = if (f.isDir) "文件夹" else PanFile.fmtSize(f.size)
                    setTextColor(0xFF9AA8BB.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 11f * d)
                    setPadding(0, dp(2f), 0, 0)
                }, LinearLayout.LayoutParams(MATCH, WRAP))
                card.addView(info, LinearLayout.LayoutParams(0, WRAP, 1f))
                val btns = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                }
                btns.addView(recycleMiniBtn("还原", false) { restore(f) },
                    LinearLayout.LayoutParams(dp(64f), dp(28f)).apply { bottomMargin = dp(6f) })
                btns.addView(recycleMiniBtn("删除", true) { hardDelete(f) },
                    LinearLayout.LayoutParams(dp(64f), dp(28f)))
                card.addView(btns, LinearLayout.LayoutParams(WRAP, WRAP))
                listBox.addView(card, LinearLayout.LayoutParams(MATCH, WRAP).apply {
                    bottomMargin = dp(10f)
                })
            }
        }
    }

    /** 原版 .mini-btn：h28 padding 0 12 radius14 12px */
    private fun recycleMiniBtn(text: String, danger: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextColor(if (danger) 0xFFE5484D.toInt() else 0xFF4F7CFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
            setPadding(dp(12f), 0, dp(12f), 0)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(if (danger) 0xFFFDECEC.toInt() else 0xFFE8EEFF.toInt())
                cornerRadius = dp(14f).toFloat()
            }
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun actionBtn(text: String, color: Int, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
            setPadding(dp(12f), dp(4f), dp(12f), dp(4f))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0x00000000)
                cornerRadius = dp(14f).toFloat()
                setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt())
            }
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun restore(f: PanFile) {
        PanApi.recycleRestore(f.fileId) { ok, msg ->
            if (isFinishing) return@recycleRestore
            toast(if (ok) "已恢复" else (if (msg.isEmpty()) "操作失败" else msg))
            if (ok) { FileState.needRefresh = true; load() }
        }
    }

    private fun hardDelete(f: PanFile) {
        Dialogs.confirm(this, "彻底删除「" + f.name + "」？删除后不可恢复。", danger = true, okText = "删除") {
            PanApi.recycleDelete(listOf(f.fileId)) { ok, msg ->
                if (isFinishing) return@recycleDelete
                toast(if (ok) "已彻底删除" else (if (msg.isEmpty()) "操作失败" else msg))
                if (ok) load()
            }
        }
    }

    private fun clearAll() {
        Dialogs.confirm(this, "确认清空回收站？所有文件将被彻底删除且不可恢复。", danger = true, okText = "清空") {
            PanApi.recycleClearAll { ok, msg ->
                if (isFinishing) return@recycleClearAll
                toast(if (ok) "回收站已清空" else (if (msg.isEmpty()) "清空失败" else msg))
                if (ok) load()
            }
        }
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }
}

/**
 * 我的分享 —— 对应原版 #page-shares / openMyShares / renderSharesList / doCancelShare
 *
 * 列表： GET /b/api/share/list?driveId=0&limit=500&next=0&orderBy=fileId&orderDirection=desc
 *        &event=shareListFile&operateType=1
 * 取消： POST /b/api/share/delete {driveId:0,shareInfoList:[{shareId}],isPayShare:0,
 *        event:'shareCancel',operatePlace:2}
 * 链接格式： https://www.123pan.com/s/<ShareKey>
 */
class SharesActivity : PageActivity() {

    override fun title(): String = "我的分享"

    private lateinit var listBox: LinearLayout

    override fun buildContent(container: LinearLayout) {
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(listBox, LinearLayout.LayoutParams(MATCH, WRAP))
        load()
    }

    private fun load() {
        listBox.removeAllViews()
        PanApi.shareList { list, err ->
            if (isFinishing) return@shareList
            listBox.removeAllViews()
            if (list.isEmpty()) {
                listBox.addView(emptyView(err ?: "还没有分享"), LinearLayout.LayoutParams(MATCH, WRAP))
                return@shareList
            }
            list.forEach { o -> listBox.addView(buildCard(o), LinearLayout.LayoutParams(MATCH, WRAP).apply {
                bottomMargin = dp(6f)
            }) }
        }
    }

    private fun buildCard(o: JSONObject): LinearLayout {
        val key = o.optString("ShareKey", o.optString("shareKey", ""))
        val name = o.optString("ShareName", o.optString("shareName", "分享"))
        val sid = o.optLong("ShareId", o.optLong("shareId", 0L))
        val expire = o.optString("Expiration", o.optString("expiration", ""))
        val count = o.optInt("FileNum", o.optInt("fileNum", 0))

        // 原版 .share-item：横向 flex，左信息列 + 右纵向小按钮组（.share-item-btns column gap6）
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = dp(14f).toFloat()
                setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt())
            }
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        }
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        info.addView(TextView(this).apply {
            text = name
            setTextColor(0xFF1A2332.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        val metaSb = StringBuilder()
        if (count > 0) metaSb.append(count).append(" 个文件")
        if (expire.isNotEmpty()) {
            if (metaSb.isNotEmpty()) metaSb.append("  ·  ")
            metaSb.append("有效期至 ").append(expire.replace("T", " ").take(19))
        }
        if (key.isNotEmpty()) {
            if (metaSb.isNotEmpty()) metaSb.append("  ·  ")
            metaSb.append("提取码 ").append(if (key.contains('-')) key.substringAfter('-') else "无")
        }
        info.addView(TextView(this).apply {
            text = metaSb.toString()
            setTextColor(0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
            setPadding(0, dp(3f), 0, 0)
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        card.addView(info, LinearLayout.LayoutParams(0, WRAP, 1f))

        val btns = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        btns.addView(miniBtn("复制链接", false) {
            val link = "https://www.123pan.com/s/" + key.ifEmpty { "" }
            copy(link.ifEmpty { "（无链接）" })
        }, LinearLayout.LayoutParams(WRAP, dp(28f)).apply { bottomMargin = dp(6f) })
        btns.addView(miniBtn("取消分享", true) {
            Dialogs.confirm(this, "确认取消分享「" + name + "」？取消后链接将立即失效。",
                danger = true, okText = "取消分享") {
                PanApi.shareCancel(sid) { ok, msg ->
                    if (isFinishing) return@shareCancel
                    toast(if (ok) "已取消分享" else ("取消失败：" + msg))
                    if (ok) load()
                }
            }
        }, LinearLayout.LayoutParams(WRAP, dp(28f)))
        card.addView(btns, LinearLayout.LayoutParams(WRAP, WRAP))
        return card
    }

    /** 原版 .mini-btn：h28 padding 0 12 radius14 12px */
    private fun miniBtn(text: String, danger: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextColor(if (danger) 0xFFE5484D.toInt() else 0xFF4F7CFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
            setPadding(dp(12f), 0, dp(12f), 0)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(if (danger) 0xFFFDECEC.toInt() else 0xFFE8EEFF.toInt())
                cornerRadius = dp(14f).toFloat()
            }
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun actionBtn(text: String, color: Int, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(dp(14f), dp(6f), dp(14f), dp(6f))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0x00000000)
                cornerRadius = dp(14f).toFloat()
                setStroke(Math.max(1, dp(1f)), 0xFFE8ECF3.toInt())
            }
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun copy(text: String) {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("share", text))
            toast("链接已复制")
        } catch (t: Throwable) {
            toast("复制失败")
        }
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }
}
