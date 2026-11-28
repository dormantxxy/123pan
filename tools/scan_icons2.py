# -*- coding: utf-8 -*-
import io, os, glob
import xml.etree.ElementTree as ET

BASE = "/storage/emulated/0/MobiCode Studio/111图"
files = [
    "tab/tab_icon_home_choose.svg", "tab/tab_icon_home_unchoose.svg",
    "tab/tab_icon_transmission_choose.svg", "tab/tab_icon_transmission_unchoose.svg",
    "tab/tab_icon_user_choose_vip.svg", "tab/tab_icon_user_unchoose.svg",
    "vip/vip_secondary_tab_blue_icon.svg", "vip/vip_secondary_tab_golden_icon.svg",
    "返回/back.svg", "音频预览/icon_detail_audio_play.svg", "音频预览/icon_detail_audio_pause.svg",
    "我的界面/copy_link.svg", "我的界面/icon_points_svip_dark.svg", "我的界面/icon_user_set.svg",
    "文件夹/foler.svg",
]
for rel in files:
    fp = os.path.join(BASE, rel)
    s = io.open(fp, "r", encoding="utf-8").read()
    try:
        root = ET.fromstring(s)
    except Exception as e:
        print(rel, "PARSE_FAIL", e)
        continue
    tags = {}
    for el in root.iter():
        t = el.tag.split('}')[-1]
        tags[t] = tags.get(t, 0) + 1
    vb = root.get('viewBox')
    print("%-48s len=%-7d vb=%-16s tags=%s" % (rel, len(s), vb, ",".join("%s:%d" % (k, v) for k, v in sorted(tags.items()))))
