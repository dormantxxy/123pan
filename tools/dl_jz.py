# -*- coding: utf-8 -*-
import urllib.request, os
base = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"
out = os.path.join(base, "deps/jiaozivideoplayer.aar")
urls = [
    "https://mirrors.tencent.com/nexus/repository/maven-public/cn/jzvd/jiaozivideoplayer/7.7.0/jiaozivideoplayer-7.7.0.aar",
    "https://repo1.maven.org/maven2/cn/jzvd/jiaozivideoplayer/7.7.0/jiaozivideoplayer-7.7.0.aar",
    "https://maven.aliyun.com/repository/public/cn/jzvd/jiaozivideoplayer/7.7.0/jiaozivideoplayer-7.7.0.aar",
]
for u in urls:
    try:
        print("try", u)
        req = urllib.request.Request(u, headers={"User-Agent": "Mozilla/5.0"})
        data = urllib.request.urlopen(req, timeout=90).read()
        open(out, "wb").write(data)
        print("OK", len(data))
        break
    except Exception as e:
        print("FAIL", type(e).__name__, e)
