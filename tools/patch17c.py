# -*- coding: utf-8 -*-
import io, os, sys

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"
REC = "app/src/main/java/com/pan/mobile/ui/PagesFile.kt"

def read(rel): return io.open(os.path.join(ROOT, rel), "r", encoding="utf-8").read()
def write(rel, s): io.open(os.path.join(ROOT, rel), "w", encoding="utf-8", newline="").write(s); print("[OK] " + rel)
def patch(rel, old, new, count=1):
    s = read(rel); n = s.count(old)
    if n != count:
        print("[FAIL] %s expected %d found %d" % (rel, count, n)); print(old[:300]); sys.exit(1)
    write(rel, s.replace(old, new, count))

# Shares buildCard（用 SharesActivity 之后的第二个 actionBtn 作为边界）
s = read(REC)
shares_pos = s.find("class SharesActivity")
start = s.find("    private fun buildCard(o: JSONObject): LinearLayout {", shares_pos)
end = s.find("    private fun actionBtn(text: String, color: Int, onClick: () -> Unit): TextView =", shares_pos)
if start < 0 or end <= start:
    print("[FAIL] Shares bounds %d %d" % (start, end)); sys.exit(1)
new_share = '''    private fun buildCard(o: JSONObject): LinearLayout {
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

'''
s = s[:start] + new_share + s[end:]
write(REC, s)
print("[OK] Shares buildCard rewritten")

# 传输列表删除图标
TF = "app/src/main/java/com/pan/mobile/ui/TransfersFragment.kt"
patch(TF,
'''            h.actions.removeAllViews()
            if (finished) {
                h.actions.addView(actionBtn(ctx, "删除") { onRowAction(row, "del") })
            } else {
                val paused = row.status == "已暂停"
                h.actions.addView(actionBtn(ctx, if (paused) "继续" else "暂停") {
                    onRowAction(row, if (paused) "resume" else "pause")
                })
                h.actions.addView(actionBtn(ctx, "删除") { onRowAction(row, "del") })
            }''',
'''            h.actions.removeAllViews()
            if (finished) {
                h.actions.addView(actionIcon(ctx, R.drawable.icon_file_delete) { onRowAction(row, "del") },
                    LinearLayout.LayoutParams(dp(34f), dp(34f)))
            } else {
                val paused = row.status == "已暂停"
                h.actions.addView(actionBtn(ctx, if (paused) "继续" else "暂停") {
                    onRowAction(row, if (paused) "resume" else "pause")
                })
                h.actions.addView(actionIcon(ctx, R.drawable.icon_file_delete) { onRowAction(row, "del") },
                    LinearLayout.LayoutParams(dp(34f), dp(34f)).apply { leftMargin = dp(2f) })
            }''')

patch(TF,
'''        private fun actionBtn(ctx: Context, label: String, onClick: () -> Unit): TextView =''',
'''        private fun actionIcon(ctx: Context, res: Int, onClick: () -> Unit): android.widget.ImageView =
            android.widget.ImageView(ctx).apply {
                setImageResource(res)
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                setPadding(dp(7f), dp(7f), dp(7f), dp(7f))
                isClickable = true
                setOnClickListener { onClick() }
            }

        private fun actionBtn(ctx: Context, label: String, onClick: () -> Unit): TextView =''')

print("ALL OK")
