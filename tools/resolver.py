#!/usr/bin/env python3
"""Maven 依赖解析器（Android）— 带重试/限速/版本区间处理"""
import os, sys, json, re, time, urllib.request, urllib.error
from xml.etree import ElementTree as ET

GOOGLE  = 'https://dl.google.com/dl/android/maven2/'
CENTRAL = 'https://repo1.maven.org/maven2/'
ROOT  = '/data/user/0/cn.chengnm.mobicode/files/deps'
CACHE = ROOT + '/cache'
os.makedirs(CACHE, exist_ok=True)
NS = '{http://maven.apache.org/POM/4.0.0}'

DROP_A = re.compile(r'(-lint|-compose|-samples|-testing|-ktx)$')
DROP_G = ('androidx.compose', 'androidx.test', 'android.arch', 'org.jetbrains.kotlin')

# 版本区间 → 固定版本（避免 aapt2/javac 拿到 [x] 这种非法版本号）
RANGE_FIX = {
    'appcompat-resources': '1.6.1',
}

def fix_ver(a, v):
    if a in RANGE_FIX: return RANGE_FIX[a]
    if v and (v.startswith('[') or v.startswith('(')):
        inner = v.strip('[]()').split(',')[0].strip()
        return inner or '1.0.0'
    return v

def _get(rel, dest, tries=4):
    if os.path.exists(dest) and os.path.getsize(dest) > 0:
        return dest
    for i in range(tries):
        for base in (GOOGLE, CENTRAL):
            try:
                urllib.request.urlretrieve(base + rel, dest)
                if os.path.getsize(dest) > 0:
                    time.sleep(0.08)          # 限速，避免被 reset
                    return dest
            except urllib.error.HTTPError:
                continue
            except Exception:
                time.sleep(0.6 * (i + 1))
    return None

def _rel(g, a, v, ext):
    return '%s/%s/%s/%s-%s.%s' % (g.replace('.','/'), a, v, a, v, ext)

def pom(g, a, v):
    return _get(_rel(g, a, v, 'pom'), '%s/%s-%s.pom' % (CACHE, a, v))

def vkey(v):
    if not v: return (0,)
    v = v.strip('[]()').split(',')[0].strip()
    nums = tuple(int(x) for x in re.findall(r'\d+', v)[:4])
    pre = 0 if re.search(r'(alpha|beta|rc|snapshot)', v, re.I) else 1
    return nums + (pre,)

def parse(g, a, v):
    p = pom(g, a, v)
    if not p: return None, []
    try: r = ET.parse(p).getroot()
    except Exception: return None, []
    props = {}
    for pr in r.iter(NS + 'properties'):
        for c in pr: props[c.tag.replace(NS,'')] = (c.text or '').strip()
    def sub(s):
        if not s: return s
        for k, val in props.items(): s = s.replace('${%s}' % k, val)
        return s
    pkg = r.findtext(NS + 'packaging') or 'aar'
    out = []
    deps_el = r.find(NS + 'dependencies')      # 只看 project 直属，跳过 dependencyManagement
    if deps_el is not None:
        for d in deps_el.findall(NS + 'dependency'):
            dg = sub(d.findtext(NS + 'groupId'))
            da = sub(d.findtext(NS + 'artifactId'))
            dv = fix_ver(da, sub(d.findtext(NS + 'version')))
            opt = (d.findtext(NS + 'optional') or '').lower() == 'true'
            sc  = (d.findtext(NS + 'scope') or 'compile').lower()
            if not dg or not da or not dv: continue
            if opt or sc in ('test','provided','system'): continue
            out.append((dg, da, dv))
    return pkg, out

def resolve(roots):
    best = {}; queue = list(roots); visited = set()
    while queue:
        g, a, v = queue.pop(0)
        if not g or not a: continue
        if DROP_A.search(a) or g in DROP_G: continue
        v = fix_ver(a, v)
        key = '%s:%s' % (g, a); k = vkey(v)
        prev = best.get(key)
        if prev and prev[0] >= k: continue
        pkg, deps = parse(g, a, v)
        if pkg is None:
            best[key] = (k, v, 'jar'); continue
        best[key] = (k, v, pkg)
        for dg, da, dv in deps:
            if DROP_A.search(da) or dg in DROP_G: continue
            dk = '%s:%s' % (dg, da); pb = best.get(dk)
            if pb and pb[0] >= vkey(dv): continue
            if (dg, da, dv) in visited: continue
            visited.add((dg, da, dv)); queue.append((dg, da, dv))
    return {k: {'version': x[1], 'packaging': x[2]} for k, x in best.items()}

if __name__ == '__main__':
    roots = [tuple(s.split(':')[:3]) for s in sys.argv[1:]]
    print(json.dumps(resolve(roots), indent=1, sort_keys=True))
