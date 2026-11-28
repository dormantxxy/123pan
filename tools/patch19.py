# -*- coding: utf-8 -*-
import io, os, sys

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"

def read(rel): return io.open(os.path.join(ROOT, rel), "r", encoding="utf-8").read()
def write(rel, s): io.open(os.path.join(ROOT, rel), "w", encoding="utf-8", newline="").write(s); print("[OK] " + rel)
def patch(rel, old, new, count=1):
    s = read(rel); n = s.count(old)
    if n != count:
        print("[FAIL] %s expected %d found %d" % (rel, count, n)); print(old[:300]); sys.exit(1)
    write(rel, s.replace(old, new, count))

# ============ 1. 链接输入框：长按清空 + 单行横向滚动（接收分享/直链/跨盘共用） ============
PAGE = "app/src/main/java/com/pan/mobile/ui/PageActivity.kt"
patch(PAGE,
'''        isSingleLine = true
        maxLines = 1
        ellipsize = null
        setHorizontallyScrolling(false)''',
'''        isSingleLine = true
        maxLines = 1
        ellipsize = null
        // 用户要求：完整内容单行显示不换行（横向滚动），长按清空
        setHorizontallyScrolling(true)
        setOnLongClickListener { v ->
            (v as EditText).setText("")
            true
        }''')

# ============ 2. ZipPreview：顶部再上移 8dp + 系统返回逐级 ============
ZIP = "app/src/main/java/com/pan/mobile/ui/ZipPreviewActivity.kt"
patch(ZIP,
'''            setPadding(0, Math.max(0, statusBarH - dp(20f)), 0, 0)''',
'''            setPadding(0, Math.max(0, statusBarH - dp(28f)), 0, 0)''')
patch(ZIP,
'''    private fun refreshVip() {''',
'''    /** 用户要求：系统返回键逐级返回；顶部 ✕ 按钮直接关闭 */
    override fun onBackPressed() {
        if (stack.isNotEmpty()) {
            stack.removeAt(stack.size - 1)
            render()
        } else {
            super.onBackPressed()
        }
    }

    private fun refreshVip() {''')

# ============ 3. Text/HTML 预览标题与按钮同行（垂直居中） ============
TXT = "app/src/main/java/com/pan/mobile/TextPreviewActivity.kt"
patch(TXT,
'''        titleView = TextView(this).apply {
            text = title.ifBlank { "文本" }
            setTextColor(colFg)''',
'''        titleView = TextView(this).apply {
            text = title.ifBlank { "文本" }
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(colFg)''')

# ============ 4. 回收站：删除按钮（与还原同宽） ============
REC = "app/src/main/java/com/pan/mobile/ui/PagesFile.kt"
patch(REC,
'''                btns.addView(recycleMiniBtn("还原", false) { restore(f) },
                    LinearLayout.LayoutParams(WRAP, dp(28f)).apply { bottomMargin = dp(6f) })
                btns.addView(recycleMiniBtn("彻底删除", true) { hardDelete(f) },
                    LinearLayout.LayoutParams(WRAP, dp(28f)))''',
'''                btns.addView(recycleMiniBtn("还原", false) { restore(f) },
                    LinearLayout.LayoutParams(dp(64f), dp(28f)).apply { bottomMargin = dp(6f) })
                btns.addView(recycleMiniBtn("删除", true) { hardDelete(f) },
                    LinearLayout.LayoutParams(dp(64f), dp(28f)))''')

# ============ 5. 跨盘识别：扩展天翼 + 接收分享自动跳转 ============
CROSS = "app/src/main/java/com/pan/mobile/net/CrossPan.kt"
patch(CROSS,
'''    fun detect(text: String): String {
        if (text.isBlank()) return ""
        if (Regex("(?i)quark\\\\.cn|myquark\\\\.cn|quark://|qkcloudlink://").containsMatchIn(text)) return "quark"
        if (Regex("(?i)drive\\\\.uc\\\\.cn|fast\\\\.uc\\\\.cn|ucdrive://|uclink2?:|ucweb:|ucpro:").containsMatchIn(text)) return "uc"
        return ""
    }''',
'''    fun detect(text: String): String {
        if (text.isBlank()) return ""
        if (Regex("(?i)quark\\\\.cn|myquark\\\\.cn|quark://|qkcloudlink://").containsMatchIn(text)) return "quark"
        if (Regex("(?i)drive\\\\.uc\\\\.cn|fast\\\\.uc\\\\.cn|ucdrive://|uclink2?:|ucweb:|ucpro:").containsMatchIn(text)) return "uc"
        if (Regex("(?i)cloud\\\\.189\\\\.cn|189\\\\.cn|cloud189:|t\\\\.y\\\\.cn").containsMatchIn(text)) return "189"
        return ""
    }''')

SHARE = "app/src/main/java/com/pan/mobile/ui/PagesShare.kt"
patch(SHARE,
'''    private fun open() {
        val parsed = ShareKey.parse(linkEt.text.toString())
        if (parsed == null) { toast("请输入有效的分享链接或分享码"); return }
        key = parsed.key
        pwd = pwdEt.text.toString().trim().ifEmpty { parsed.pwd }
        stack.clear(); selected.clear()
        loadShareDir("0")
    }''',
'''    private fun open() {
        val raw = linkEt.text.toString().trim()
        // 用户要求：接收分享同时识别夸克/UC/天翼链接 → 跳转跨盘解析并自动填充链接/提取码
        val crossType = com.pan.mobile.net.CrossPan.detect(raw)
        if (crossType.isNotEmpty()) {
            val i = android.content.Intent(this, CrossPanActivity::class.java)
            i.putExtra(CrossPanActivity.EXTRA_LINK, raw)
            val m = Regex("(?i)[?&#]pwd[_=]([A-Za-z0-9]{1,16})").find(raw)
            val p = m?.groupValues?.getOrNull(1)
                ?: Regex("(?:提取码|密码)\\\\s*[:：]?\\\\s*([A-Za-z0-9]{1,16})").find(raw)?.groupValues?.getOrNull(1)
            if (!p.isNullOrEmpty()) i.putExtra(CrossPanActivity.EXTRA_PWD, p)
            startActivity(i)
            return
        }
        val parsed = ShareKey.parse(raw)
        if (parsed == null) { toast("请输入有效的分享链接或分享码"); return }
        key = parsed.key
        pwd = pwdEt.text.toString().trim().ifEmpty { parsed.pwd }
        stack.clear(); selected.clear()
        loadShareDir("0")
    }''')

# CrossPanActivity EXTRA_PWD + 自动填充
PXC = "app/src/main/java/com/pan/mobile/ui/PagesCross.kt"
patch(PXC,
'''    companion object { const val EXTRA_LINK = "extra_link" }''',
'''    companion object {
        const val EXTRA_LINK = "extra_link"
        const val EXTRA_PWD = "extra_pwd"
    }''')
patch(PXC,
'''        intent?.getStringExtra(EXTRA_LINK)?.takeIf { it.isNotBlank() }?.let { l -> linkEt.setText(l); type = CrossPan.detect(l) }''',
'''        intent?.getStringExtra(EXTRA_LINK)?.takeIf { it.isNotBlank() }?.let { l -> linkEt.setText(l); type = CrossPan.detect(l) }
        intent?.getStringExtra(EXTRA_PWD)?.takeIf { it.isNotBlank() }?.let { p -> pwdEt.setText(p) }''')

print("ALL OK")
