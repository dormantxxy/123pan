# -*- coding: utf-8 -*-
import io, os, sys, shutil, re

ROOT = "/storage/emulated/0/MobiCode Studio/Projects/PanNative"

def read(rel):
    with io.open(os.path.join(ROOT, rel), "r", encoding="utf-8") as f:
        return f.read()

def write(rel, s):
    p = os.path.join(ROOT, rel)
    if not os.path.exists(p + ".bak"):
        shutil.copyfile(p, p + ".bak")
    with io.open(p, "w", encoding="utf-8", newline="") as f:
        f.write(s)
    print("[OK] " + rel)

def patch(rel, old, new, count=1):
    s = read(rel)
    n = s.count(old)
    if n != count:
        print("[FAIL] %s: expected %d, found %d" % (rel, count, n))
        print(old[:300])
        sys.exit(1)
    write(rel, s.replace(old, new, count))

PANAPI = "app/src/main/java/com/pan/mobile/net/PanApi.kt"

patch(PANAPI,
'''    /** 设备下线（免验证码尝试）： POST /b/api/user/kick_device body {del_derive}，多 host（原版 kickDevice 第一步） */''',
'''    /** 主设备信息：GET device_list → data.masterDevice / MasterDevice（原版 openMainDevicePage） */
    fun deviceMaster(cb: (name: String?, isCurrent: Boolean) -> Unit) {
        ApiClient.get(V2 + "/b/api/user/device_list?operateType=2&event=deviceManagement", true) { r ->
            val d = r.json()
            val data = d?.optJSONObject("data") ?: d
            val md = data?.optJSONObject("masterDevice") ?: data?.optJSONObject("MasterDevice")
            if (md == null) {
                cb(null, false)
            } else {
                val name = md.optString("device_name", md.optString("deviceName", ""))
                val curRaw = md.opt("cur_device")
                val isCur = when {
                    curRaw == null -> md.optBoolean("isCurrent", false)
                    curRaw is Boolean -> curRaw
                    else -> curRaw.toString() == "1" || curRaw.toString().equals("true", true)
                }
                cb(name.ifEmpty { null }, isCur)
            }
        }
    }

    /** 设备下线（免验证码尝试）： POST /b/api/user/kick_device body {del_derive}，多 host（原版 kickDevice 第一步） */''')

print("---- 自检 ----")
mine = read("app/src/main/java/com/pan/mobile/ui/PagesMine.kt")
checks = [
    ("旧 deviceKindIcon 残留", "deviceKindIcon" in mine),
    ("旧 DeviceActivity 类残留", "class DeviceActivity : PageActivity()" in mine),
    ("Logoff 新布局", "注销账号重要提示" in mine),
    ("ChangePhone codeSendBtn", "requestSmsCode(this, ph, 4, codeSendBtn" in mine),
    ("ChangePwd codeSendBtn", "requestPwdVcode(this, ph, codeSendBtn" in mine),
]
for k, v in checks:
    print("%s: %s" % (k, v))

# Logoff 片段打印
i = mine.find("class LogoffActivity")
print("---- Logoff snippet ----")
print(mine[i:i+900])

# 所有 PageActivity 子类
import glob
files = glob.glob(os.path.join(ROOT, "app/src/main/java/com/pan/mobile/**/*.kt"), recursive=True)
print("---- PageActivity subclasses ----")
for fp in files:
    src = io.open(fp, "r", encoding="utf-8").read()
    for m in re.finditer(r"class\s+(\w+)\s*:\s*PageActivity\(\)", src):
        print(os.path.basename(fp), "->", m.group(1))

print("DONE")
