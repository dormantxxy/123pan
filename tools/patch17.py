# -*- coding: utf-8 -*-
import io, os, sys

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"

def read(rel): return io.open(os.path.join(ROOT, rel), "r", encoding="utf-8").read()
def write(rel, s):
    io.open(os.path.join(ROOT, rel), "w", encoding="utf-8", newline="").write(s)
    print("[OK] " + rel)
def patch(rel, old, new, count=1):
    s = read(rel); n = s.count(old)
    if n != count:
        print("[FAIL] %s expected %d found %d" % (rel, count, n)); print(old[:300]); sys.exit(1)
    write(rel, s.replace(old, new, count))

# ============ 0. 转换 icon_file_delete / icon_points_vip ============
sys.path.insert(0, os.path.join(ROOT, "tools"))
import convert_icons2 as c2

for src, dst in [
    ("/storage/emulated/0/MobiCode Studio/111图/删除/icon_file_delete.svg", "icon_file_delete"),
    ("/storage/emulated/0/MobiCode Studio/111图/icon_points_vip.svg", "mine_quota"),
]:
    xml = c2.convert(src)
    if not xml:
        print("[FAIL] convert " + src); sys.exit(1)
    io.open(os.path.join(ROOT, "app/src/main/res/drawable", dst + ".xml"), "w", encoding="utf-8", newline="").write(xml)
    print("[XML] " + dst)

# ============ 1. 文档预览标题：跑马灯 + 返回图标后小间隔、限制在按钮前 ============
OFF = "app/src/main/java/com/pan/mobile/OfficePreviewActivity.kt"
patch(OFF,
'''        bar.addView(TextView(this).apply {
            text = title.ifBlank { "文档预览" }
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, 0, 0)
            setTextColor(0xFF22252B.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
        }, LinearLayout.LayoutParams(0, dp(44f), 1f))''',
'''        bar.addView(TextView(this).apply {
            text = title.ifBlank { "文档预览" }
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, 0, 0)
            setTextColor(0xFF22252B.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isSelected = true
            setHorizontallyScrolling(true)
        }, LinearLayout.LayoutParams(0, dp(44f), 1f).apply { rightMargin = dp(8f) })''')

TXT = "app/src/main/java/com/pan/mobile/TextPreviewActivity.kt"
patch(TXT,
'''        titleView = TextView(this).apply {
            text = title.ifBlank { "文本" }
            setTextColor(colFg)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
            setPadding(dp(4f), 0, 0, 0)
        }
        bar.addView(titleView, LinearLayout.LayoutParams(0, dp(44f), 1f))''',
'''        titleView = TextView(this).apply {
            text = title.ifBlank { "文本" }
            setTextColor(colFg)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isSelected = true
            setHorizontallyScrolling(true)
            setPadding(dp(4f), 0, 0, 0)
        }
        bar.addView(titleView, LinearLayout.LayoutParams(0, dp(44f), 1f).apply { rightMargin = dp(8f) })''')

PDF = "app/src/main/java/com/pan/mobile/PdfPreviewActivity.kt"
patch(PDF,
'''        bar.addView(TextView(this).apply {
            text = title.ifBlank { "PDF 预览" }
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, 0, 0)
            setTextColor(0xFF1A2332.toInt())
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * d)
        }, LinearLayout.LayoutParams(0, dp(44f), 1f))''',
'''        bar.addView(TextView(this).apply {
            text = title.ifBlank { "PDF 预览" }
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, 0, 0)
            setTextColor(0xFF1A2332.toInt())
            maxLines = 1
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isSelected = true
            setHorizontallyScrolling(true)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * d)
        }, LinearLayout.LayoutParams(0, dp(44f), 1f).apply { rightMargin = dp(8f) })''')

# ============ 2. ZipPreview 顶栏：去掉负位移（防白条遮挡），用 padding 上移 ============
ZIP = "app/src/main/java/com/pan/mobile/ui/ZipPreviewActivity.kt"
patch(ZIP,
'''        val header = FrameLayout(this).apply {
            setBackgroundColor(0xFFFFFFFF.toInt())
            setPadding(0, statusBarH, 0, 0)
            clipChildren = false
        }''',
'''        val header = FrameLayout(this).apply {
            setBackgroundColor(0xFFFFFFFF.toInt())
            // 用户要求整体上移 20dp：直接减少顶部内边距，避免负 translation 被白条裁剪遮挡
            setPadding(0, Math.max(0, statusBarH - dp(20f)), 0, 0)
            clipChildren = false
        }''')
patch(ZIP, '''        exit.translationY = -dp(20f).toFloat()\n''', '')
patch(ZIP, '''        selAllBtn.translationY = -dp(20f).toFloat()\n''', '')
patch(ZIP, '''        title.translationY = -dp(20f).toFloat()\n''', '')

# ============ 3. 回收站：清空按钮化 + 列表紧凑居中 ============
REC = "app/src/main/java/com/pan/mobile/ui/PagesFile.kt"
patch(REC,
'''        headerRight.addView(TextView(this).apply {
            text = "清空"
            setTextColor(0xFFE5484D.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
            isClickable = true
            setOnClickListener { clearAll() }
        }, LinearLayout.LayoutParams(WRAP, WRAP))''',
'''        headerRight.addView(TextView(this).apply {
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
        }, LinearLayout.LayoutParams(WRAP, WRAP))''')

patch(REC,
'''                    setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
                }
                val top = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val icon = android.widget.ImageView(this).apply { setImageResource(PanFile.iconOf(f)) }
                top.addView(icon, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply {
                    rightMargin = dp(12f)
                })
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                col.addView(TextView(this).apply {
                    text = f.name
                    setTextColor(0xFF1A2332.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * d)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                }, LinearLayout.LayoutParams(MATCH, WRAP))
                col.addView(TextView(this).apply {
                    text = if (f.isDir) "文件夹" else PanFile.fmtSize(f.size)
                    setTextColor(0xFF9AA8BB.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
                }, LinearLayout.LayoutParams(MATCH, WRAP))
                top.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
                card.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))

                // 操作：还原 / 彻底删除
                val btns = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                }
                btns.addView(actionBtn("还原", 0xFF4F7CFF.toInt()) { restore(f) },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(8f) })
                btns.addView(actionBtn("彻底删除", 0xFFE5484D.toInt()) { hardDelete(f) },
                    LinearLayout.LayoutParams(WRAP, WRAP))
                card.addView(btns, LinearLayout.LayoutParams(MATCH, WRAP).apply {
                    topMargin = dp(10f)
                })''',
'''                    setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                }
                val top = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val icon = android.widget.ImageView(this).apply {
                    setImageResource(PanFile.iconOf(f))
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                }
                top.addView(icon, LinearLayout.LayoutParams(dp(32f), dp(32f)).apply {
                    rightMargin = dp(10f)
                })
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                col.addView(TextView(this).apply {
                    text = f.name
                    setTextColor(0xFF1A2332.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f * d)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                }, LinearLayout.LayoutParams(MATCH, WRAP))
                col.addView(TextView(this).apply {
                    text = if (f.isDir) "文件夹" else PanFile.fmtSize(f.size)
                    setTextColor(0xFF9AA8BB.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, 11f * d)
                    setPadding(0, dp(2f), 0, 0)
                }, LinearLayout.LayoutParams(MATCH, WRAP))
                top.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
                card.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))

                // 操作：还原 / 彻底删除（居中，按钮紧凑）
                val btns = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                }
                btns.addView(actionBtn("还原", 0xFF4F7CFF.toInt()) { restore(f) },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(10f) })
                btns.addView(actionBtn("彻底删除", 0xFFE5484D.toInt()) { hardDelete(f) },
                    LinearLayout.LayoutParams(WRAP, WRAP))
                card.addView(btns, LinearLayout.LayoutParams(MATCH, WRAP).apply {
                    topMargin = dp(8f)
                })''')

patch(REC,
'''            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * d)
            setPadding(dp(14f), dp(6f), dp(14f), dp(6f))''',
'''            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * d)
            setPadding(dp(12f), dp(4f), dp(12f), dp(4f))''')

# ============ 4. 我的分享：按原版 .share-item 横向布局重写 ============
s = read(REC)
start = s.find("    private fun buildCard(o: JSONObject): LinearLayout {")
end = s.find("    private fun actionBtn(text: String, color: Int, onClick: () -> Unit): TextView =")
if start < 0 or end <= start:
    print("[FAIL] Shares buildCard boundaries %d %d" % (start, end)); sys.exit(1)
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

# ============ 5. 传输列表：删除按钮用 icon_file_delete ============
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
