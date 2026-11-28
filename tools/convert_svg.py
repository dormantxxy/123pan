# -*- coding: utf-8 -*-
"""SVG -> Android VectorDrawable（v2：继承父级 fill/stroke；渐变取首色；忽略滤镜）"""
import io, os, re
import xml.etree.ElementTree as ET

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"
SVG_DIR = "/storage/emulated/0/PanNative-icons/app-icons"
OUT_DIR = os.path.join(ROOT, "tools/svg_xml")

WANTED = {
    "ae_file": "ae_file", "ai_file": "ai_file", "apk_file": "apk_file",
    "audio_file": "audio_file", "bottom_action_vip": "bottom_action_vip",
    "compressed_package": "compressed_package", "eps_file": "eps_file",
    "excel_file": "excel_file", "exe_file": "exe_file", "flash_file": "flash_file",
    "font_file": "font_file", "html_file": "html_file", "icon_audio_file": "icon_audio_file",
    "icon_bt": "icon_bt", "image_file": "image_file", "ipa_file": "ipa_file",
    "keynote_file": "keynote_file", "numbers_file": "numbers_file", "pages_file": "pages_file",
    "pdf_file": "pdf_file", "ppt_file": "ppt_file", "psd_file": "psd_file",
    "save_file": "save_file", "txt_file": "txt_file", "unknown_file": "unknown_file",
    "video_file": "video_file", "word_file": "word_file", "zip_file": "zip_file",
    "btn-top-set": "btn_top_set", "mine-cache-size": "mine_cache_size",
    "mine-clear-cache": "mine_clear_cache", "mine-quota": "mine_quota",
}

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
            stops = []
            for st in el:
                if local(st.tag) == 'stop':
                    stops.append(st.get('stop-color', '#000000'))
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

def fnum(v, default=0.0):
    try:
        return float(v)
    except Exception:
        return default

def convert(name):
    root = ET.fromstring(io.open(os.path.join(SVG_DIR, name + ".svg"), "r", encoding="utf-8").read())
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
            walk(child, st)

    walk(root, {'fill': root.get('fill', 'black')})
    if not paths:
        return None
    lines = ['<vector xmlns:android="http://schemas.android.com/apk/res/android"',
             '    android:width="24dp" android:height="24dp"',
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

os.makedirs(OUT_DIR, exist_ok=True)
ok = 0
for src, dst in WANTED.items():
    xml = convert(src)
    if not xml:
        print("[SKIP] " + src)
        continue
    io.open(os.path.join(OUT_DIR, dst + ".xml"), "w", encoding="utf-8", newline="").write(xml)
    ok += 1
    print("[OK] %s -> %s.xml" % (src, dst))
print("converted:", ok)
