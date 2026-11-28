# -*- coding: utf-8 -*-
"""第二批图标：tab / vip / back / audio / 我的界面 / 文件夹 —— SVG -> VectorDrawable"""
import io, os, re
import xml.etree.ElementTree as ET

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"
BASE = "/storage/emulated/0/MobiCode Studio/111图"
OUT = os.path.join(ROOT, "tools/svg_xml2")
os.makedirs(OUT, exist_ok=True)

WANTED = [
    ("tab/tab_icon_home_choose.svg", "tab_home_choose"),
    ("tab/tab_icon_home_unchoose.svg", "tab_home_unchoose"),
    ("tab/tab_icon_transmission_choose.svg", "tab_transmission_choose"),
    ("tab/tab_icon_transmission_unchoose.svg", "tab_transmission_unchoose"),
    ("tab/tab_icon_user_choose_vip.svg", "tab_user_choose"),
    ("tab/tab_icon_user_unchoose.svg", "tab_user_unchoose"),
    ("vip/vip_secondary_tab_blue_icon.svg", "vip_blue"),
    ("vip/vip_secondary_tab_golden_icon.svg", "vip_gold"),
    ("返回/back.svg", "back"),
    ("音频预览/icon_detail_audio_play.svg", "audio_play"),
    ("音频预览/icon_detail_audio_pause.svg", "audio_pause"),
    ("我的界面/copy_link.svg", "ic_mine_dlink"),
    ("我的界面/icon_points_svip_dark.svg", "mine_quota"),
    ("我的界面/icon_user_set.svg", "btn_top_set"),
    ("文件夹/foler.svg", "foler"),
]

def local(tag):
    return tag.split('}')[-1]

def parse_color(c, gradients, opacity=1.0):
    if c is None:
        return None
    c = c.strip()
    if c == 'none':
        return '#00000000'
    m = re.match(r'url\(#([^)]+)\)', c)
    if m:
        stops = gradients.get(m.group(1))
        c = stops[0] if stops else '#000000'
    if c.startswith('#'):
        h = c[1:]
        if len(h) == 3:
            h = ''.join(ch * 2 for ch in h)
        if len(h) == 6:
            return '#%02X%s' % (int(round(opacity * 255)), h.upper())
        if len(h) == 8:
            return '#' + h.upper()
    m = re.match(r'rgba?\(([^)]+)\)', c)
    if m:
        parts = [p.strip() for p in m.group(1).split(',')]
        if len(parts) >= 3:
            r, g, b = int(parts[0]), int(parts[1]), int(parts[2])
            a = float(parts[3]) if len(parts) > 3 else 1.0
            return '#%02X%02X%02X%02X' % (int(a * opacity * 255), r, g, b)
    named = {'white': '#FFFFFFFF', 'black': '#FF000000', 'red': '#FFFF0000',
             'currentColor': '#FF1A2332', 'transparent': '#00000000'}
    return named.get(c, '#FF1A2332')

def get_gradients(root):
    grads = {}
    for el in root.iter():
        if local(el.tag) in ('linearGradient', 'radialGradient'):
            gid = el.get('id')
            if not gid:
                continue
            stops = [st.get('stop-color', '#000000') for st in el if local(st.tag) == 'stop']
            if stops:
                grads[gid] = stops
    return grads

def rect_path(x, y, w, h, rx=0, ry=0):
    if rx <= 0 and ry <= 0:
        return "M%.2f,%.2f H%.2f V%.2f H%.2f Z" % (x, y, x + w, y + h, x)
    rx = rx or ry
    ry = ry or rx
    return ("M%.2f,%.2f H%.2f A%.2f,%.2f 0 0 1 %.2f,%.2f V%.2f "
            "A%.2f,%.2f 0 0 1 %.2f,%.2f H%.2f A%.2f,%.2f 0 0 1 %.2f,%.2f V%.2f "
            "A%.2f,%.2f 0 0 1 %.2f,%.2f Z") % (
        x + rx, y, x + w - rx, rx, ry, x + w, y + ry, y + h - ry,
        rx, ry, x + w - rx, y + h, x + rx, rx, ry, x, y + h - ry,
        y + ry, rx, ry, x + rx, y)

def circle_path(cx, cy, r):
    return "M%.2f,%.2f A%.2f,%.2f 0 1 0 %.2f,%.2f A%.2f,%.2f 0 1 0 %.2f,%.2f Z" % (
        cx - r, cy, r, r, cx + r, cy, r, r, cx - r, cy)

def ellipse_path(cx, cy, rx, ry):
    return "M%.2f,%.2f A%.2f,%.2f 0 1 0 %.2f,%.2f A%.2f,%.2f 0 1 0 %.2f,%.2f Z" % (
        cx - rx, cy, rx, ry, cx + rx, cy, rx, ry, cx - rx, cy)

def fnum(v, d=0.0):
    try:
        return float(v)
    except Exception:
        return d

def convert(fp):
    root = ET.fromstring(io.open(fp, "r", encoding="utf-8").read())
    vb = root.get('viewBox')
    if vb:
        parts = [float(x) for x in re.split(r'[\s,]+', vb.strip())]
        vw, vh = parts[2], parts[3]
    else:
        vw = fnum((root.get('width') or '24').replace('px', ''), 24)
        vh = fnum((root.get('height') or '24').replace('px', ''), 24)
    grads = get_gradients(root)
    paths = []

    def walk(el, inh):
        tag = local(el.tag)
        st = dict(inh)
        for key in ('fill', 'stroke', 'fill-opacity', 'stroke-opacity', 'stroke-width',
                    'stroke-linecap', 'stroke-linejoin', 'fill-rule'):
            if el.get(key) is not None:
                st[key] = el.get(key)
        if tag == 'path':
            d = el.get('d')
            if d:
                fo = fnum(st.get('fill-opacity', '1'), 1)
                so = fnum(st.get('stroke-opacity', '1'), 1)
                paths.append((d, parse_color(st.get('fill'), grads, fo),
                              parse_color(st.get('stroke'), grads, so), st.get('stroke-width'),
                              st.get('stroke-linecap'), st.get('stroke-linejoin'), st.get('fill-rule')))
        elif tag == 'rect':
            x, y = fnum(el.get('x')), fnum(el.get('y'))
            w, h = fnum(el.get('width')), fnum(el.get('height'))
            if w > 0 and h > 0:
                rx = fnum(el.get('rx'), fnum(el.get('ry')))
                ry = fnum(el.get('ry'), rx)
                fo = fnum(st.get('fill-opacity', '1'), 1)
                so = fnum(st.get('stroke-opacity', '1'), 1)
                paths.append((rect_path(x, y, w, h, rx, ry), parse_color(st.get('fill'), grads, fo),
                              parse_color(st.get('stroke'), grads, so), st.get('stroke-width'),
                              st.get('stroke-linecap'), st.get('stroke-linejoin'), st.get('fill-rule')))
        elif tag == 'circle':
            cx, cy, r = fnum(el.get('cx')), fnum(el.get('cy')), fnum(el.get('r'))
            if r > 0:
                fo = fnum(st.get('fill-opacity', '1'), 1)
                so = fnum(st.get('stroke-opacity', '1'), 1)
                paths.append((circle_path(cx, cy, r), parse_color(st.get('fill'), grads, fo),
                              parse_color(st.get('stroke'), grads, so), st.get('stroke-width'),
                              st.get('stroke-linecap'), st.get('stroke-linejoin'), st.get('fill-rule')))
        elif tag == 'ellipse':
            cx, cy = fnum(el.get('cx')), fnum(el.get('cy'))
            rx, ry = fnum(el.get('rx')), fnum(el.get('ry'))
            if rx > 0 and ry > 0:
                fo = fnum(st.get('fill-opacity', '1'), 1)
                so = fnum(st.get('stroke-opacity', '1'), 1)
                paths.append((ellipse_path(cx, cy, rx, ry), parse_color(st.get('fill'), grads, fo),
                              parse_color(st.get('stroke'), grads, so), st.get('stroke-width'),
                              st.get('stroke-linecap'), st.get('stroke-linejoin'), st.get('fill-rule')))
        for child in el:
            if local(child.tag) in ('defs', 'filter', 'clipPath', 'pattern', 'image', 'use', 'style', 'symbol'):
                continue
            walk(child, st)

    walk(root, {'fill': root.get('fill', 'black')})
    if not paths:
        return None
    lines = ['<vector xmlns:android="http://schemas.android.com/apk/res/android"',
             '    android:width="%gdp" android:height="%gdp"' % (vw, vh),
             '    android:viewportWidth="%g" android:viewportHeight="%g">' % (vw, vh)]
    for (d, fill, stroke, sw, linecap, linejoin, fillrule) in paths:
        attrs = ['android:pathData="%s"' % d.replace('"', '&quot;')]
        if fill:
            attrs.append('android:fillColor="%s"' % fill)
        if stroke and stroke != '#00000000':
            attrs.append('android:strokeColor="%s"' % stroke)
            if sw:
                attrs.append('android:strokeWidth="%s"' % sw)
            if linecap:
                attrs.append('android:strokeLineCap="%s"' % ('round' if linecap == 'round' else ('square' if linecap == 'square' else 'butt')))
            if linejoin:
                attrs.append('android:strokeLineJoin="%s"' % ('round' if linejoin == 'round' else ('bevel' if linejoin == 'bevel' else 'miter')))
        if fillrule == 'evenodd':
            attrs.append('android:fillType="evenOdd"')
        lines.append('    <path ' + ' '.join(attrs) + ' />')
    lines.append('</vector>')
    return '\n'.join(lines) + '\n'

ok = 0
for rel, name in WANTED:
    fp = os.path.join(BASE, rel)
    xml = convert(fp)
    if not xml:
        print("[SKIP] " + rel)
        continue
    io.open(os.path.join(OUT, name + ".xml"), "w", encoding="utf-8", newline="").write(xml)
    ok += 1
    print("[OK] %s -> %s.xml (%d bytes)" % (rel, name, len(xml)))
print("converted:", ok)

# vip_gray：vip_blue 的置灰版
blue = io.open(os.path.join(OUT, "vip_blue.xml"), "r", encoding="utf-8").read()
gray = re.sub(r'android:fillColor="#(?!00000000)[0-9A-Fa-f]{8}"', 'android:fillColor="#FFC9CFDA"', blue)
gray = re.sub(r'android:strokeColor="#(?!00000000)[0-9A-Fa-f]{8}"', 'android:strokeColor="#FFC9CFDA"', gray)
io.open(os.path.join(OUT, "vip_gray.xml"), "w", encoding="utf-8", newline="").write(gray)
print("[OK] vip_gray.xml")
