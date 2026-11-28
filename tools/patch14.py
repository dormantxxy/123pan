# -*- coding: utf-8 -*-
import io, os, sys

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"
MINE = "app/src/main/java/com/pan/mobile/ui/MineFragment.kt"

def read(rel): return io.open(os.path.join(ROOT, rel), "r", encoding="utf-8").read()
def write(rel, s): io.open(os.path.join(ROOT, rel), "w", encoding="utf-8", newline="").write(s); print("[OK] " + rel)
def patch(rel, old, new, count=1):
    s = read(rel); n = s.count(old)
    if n != count:
        print("[FAIL] %s expected %d found %d" % (rel, count, n)); print(old[:300]); sys.exit(1)
    write(rel, s.replace(old, new, count))

patch(MINE,
'''    private fun renderAccount(user: String, sub: String, vip: Boolean, head: String = "") {''',
'''    private fun renderAccount(user: String, sub: String, vip: Boolean, vipKind: String = "", head: String = "") {''')

patch(MINE,
'''        // VIP 标志（原版 accountBadgeHtml：会员彩色 / 普通用户灰）
        nameRow.addView(TextView(ctx).apply {
            text = if (vip) "VIP" else "普通用户"
            setTextColor(if (vip) 0xFFF5A623.toInt() else 0xFF9AA8BB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 10f * d)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(6f), dp(1f), dp(6f), dp(1f))
            background = GradientDrawable().apply {
                setColor(if (vip) 0x1AF5A623 else 0x1A9AA8BB)
                cornerRadius = dp(6f).toFloat()
            }
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(8f) })''',
'''        // VIP 标志（111图/vip：蓝=VIP / 金=年费SVIP / 灰=普通用户）
        val vipRes = when {
            !vip -> R.drawable.vip_gray
            vipKind == "svip" -> R.drawable.vip_gold
            else -> R.drawable.vip_blue
        }
        nameRow.addView(ImageView(ctx).apply {
            setImageResource(vipRes)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
        }, LinearLayout.LayoutParams(WRAP, dp(16f)).apply { leftMargin = dp(8f) })''')

patch(MINE,
'''        if (cur != null) renderAccount(Session.user, "当前账号", cur.isVip, cur.head)''',
'''        if (cur != null) renderAccount(Session.user, "当前账号", cur.isVip, cur.vipKind, cur.head)''')

patch(MINE,
'''        renderAccount(Session.user, "当前账号", false, "")''',
'''        renderAccount(Session.user, "当前账号", false, "", "")''')

patch(MINE,
'''            renderAccount(user, "当前账号", vip, head)''',
'''            renderAccount(user, "当前账号", vip, vipKind, head)''')

print("ALL OK")
