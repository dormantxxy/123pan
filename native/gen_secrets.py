#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""pansec 字符串池加密生成器（两段独立 RC4，双表密钥）
用法: python3 gen_secrets.py   → 输出 pansec_secrets.h（同目录）
"""
import os

SECRETS = [
    # ---- 协议端点/参数（核心机密） ----
    ("K_pan",          "https://pan.baidu.com"),
    ("K_pcs",          "https://d.pcs.baidu.com/rest/2.0/pcs/file"),
    ("K_pcs_q",        "?app_id=250528&method=locatedownload&check_blue=1&es=1&esl=1"),
    ("K_ver_q1",       "&ver=4.0&dtype=1&err_ver=1.0&ehps=1&eck=1&vip=0&clienttype=17"),
    ("K_ver_q2",       "&version=2.2.91.74"),
    ("K_tail_q",       "&channel=0&version_app=12.1.3&apn_id=0_-1&freeisp=0&queryfree=0"),
    ("K_use1",         "&use=1"),
    ("K_use0",         "&use=0"),
    ("K_devuid_q",     "&devuid="),
    ("K_cuid_q",       "&cuid="),
    ("K_rand_q",       "&rand="),
    ("K_time_q",       "&time="),
    ("K_dirs",         "/解析"),
    ("K_dirt",         "/解析/t"),
    ("K_home",         "https://pan.baidu.com/disk/home"),
    ("K_s1",           "https://pan.baidu.com/s/1"),
    ("K_verify",       "/share/verify?surl="),
    ("K_ch_q",         "&channel=chunlei&web=1&app_id=250528&clienttype=0"),
    ("K_and_t",        "&t="),
    ("K_list",         "/share/list?web=5&app_id=250528&channel=chunlei&clienttype=5&desc=1&showempty=0&page=1&num=200&order=time&shorturl="),
    ("K_root1",        "&root=1"),
    ("K_root0",        "&root=0&dir="),
    ("K_pwd_q",        "&pwd="),
    ("K_bds_q",        "&bdstoken="),
    ("K_shortinfo",    "/api/shorturlinfo?web=5&app_id=250528&channel=chunlei&clienttype=5&shorturl="),
    ("K_extract_new",  "&requestSource=extract-new"),
    ("K_tmpl",         "/api/gettemplatevariable?fields="),
    ("K_tmpl_q",       "&clienttype=0&app_id=250528&web=1"),
    ("K_fields",       "[\"bdstoken\"]"),
    ("K_api_list",     "/api/list?dir="),
    ("K_list1_q",      "&showempty=0&web=1&page=1&num=1"),
    ("K_order50_q",    "&order=time&desc=1&showempty=0&web=1&page=1&num=50"),
    ("K_order20_q",    "&order=time&desc=1&showempty=0&web=1&page=1&num=20"),
    ("K_create",       "/api/create?a=commit&bdstoken="),
    ("K_transfer",     "/share/transfer?shareid="),
    ("K_from_q",       "&from="),
    ("K_transfer_q",   "&ondup=newcopy"),
    ("K_filemanager",  "/api/filemanager?opera=rename&async=2&onnest=fail&bdstoken="),
    ("K_search",       "/api/search?key="),
    ("K_search_q",     "&app_id=250528&web=1&page=1&num=50"),
    ("K_block",        "[]"),
    ("K_fsidlist",     "fsidlist="),
    ("K_filelist",     "filelist="),
    ("K_isdir_q",      "&isdir=1&block_list="),
    ("K_vcode_tail",   "&vcode=&vcode_str="),
    ("K_pwd_body",     "pwd="),
    ("K_ua_web",       "netdisk;12.1.3;android-android;12;JSbridge4.4.0;jointBridge;1.1.0;"),
    ("K_ua_p2sp",      "netdisk;P2SP;2.2.91.74;netdisk;12.1.3;"),
    ("K_ua_p2sp2",     ";android-android;12;JSbridge4.4.0;jointBridge;1.1.0;"),
    ("K_f_result",     "result"),
    ("K_f_bdstoken",   "bdstoken"),
    ("K_f_errno",      "errno"),
    ("K_f_show_msg",   "show_msg"),
    ("K_f_errmsg",     "errmsg"),
    ("K_f_randsk",     "randsk"),
    ("K_f_shareid",    "shareid"),
    ("K_f_uk",         "uk"),
    ("K_f_extra",      "extra"),
    ("K_f_to",         "to"),
    ("K_f_urls",       "urls"),
    ("K_f_url",        "url"),
    ("K_f_dstime",     "dstime"),
    ("K_f_sign",       "sign"),
    ("K_f_expires",    "expires"),
    ("K_f_r",          "r"),
    ("K_f_md5",        "md5"),
    ("K_f_fsid",       "fs_id"),
    ("K_f_isdir",      "isdir"),
    ("K_f_name",       "server_filename"),
    ("K_f_path",       "path"),
    ("K_f_size",       "size"),
    ("K_f_list",       "list"),
    ("K_f_dlink",      "dlink"),
    ("K_f_shareuk",    "shareuk"),
    ("K_f_sekey",      "sekey"),
    ("K_baidu_s",      "baidu.com/s/"),
    ("K_cls",          "com/pan/mobile/net/BaiduPan"),
    ("K_path_q",       "&path="),
    ("K_fid_q",        "&fid="),
    ("K_dstime_q",     "&dstime="),
    ("K_rtsh_q",       "&rt=sh&sign="),
    ("K_expires_q",    "&expires="),
    ("K_chkv_q",       "&chkv=0&chkbd=0&chkpc=&dp-callid=0"),
    ("K_vipq",         "&vip=0&file_type=0&devuid="),
    ("K_shq",          "&clienttype=17&sh=1&ver=4.0&dtype=1&err_ver=1.0&ehps=1&eck=1"),
    ("K_bdclnd",       "BDCLND="),
    ("K_ctype",        "application/x-www-form-urlencoded"),
    # ---- 用户提示文案（全部加密，防语义泄漏） ----
    ("K_m03",          "bdstoken 获取失败（登录态可能已失效，请重新登录）"),
    ("K_m04",          "{\"err\":\"百度网盘取链失败：安全校验未通过\"}"),
    ("K_m05",          "{\"err\":\"百度网盘解析失败：安全校验未通过\"}"),
    ("K_m06",          "不存在"),
    ("K_m07",          "可稍后重试"),
    ("K_m08",          "已存在"),
    ("K_m09",          "提取码校验未通过（提取码可能不对，或分享已失效）"),
    ("K_m10",          "改名失败"),
    ("K_m11",          "无法识别百度网盘分享码"),
    ("K_m12",          "未登录/空间不足/权限不够"),
    ("K_m13",          "百度列目录失败（errno="),
    ("K_m14",          "百度取链参数不全（shareid/fsid），请重新解析该分享后重试"),
    ("K_m15",          "百度快速通道失败（"),
    ("K_m16",          "百度网盘取链失败：安全校验未通过"),
    ("K_m17",          "百度网盘需先点右上角「登录」（会打开分享页，提取码校验也一并完成）"),
    ("K_m18",          "百度网盘：分享为空"),
    ("K_m19",          "转存后没等到文件（目录 "),
    ("K_m20",          "转存失败"),
    ("K_m21",          "转存被拒（文件已存在），且没能定位到网盘里的同文件："),
    ("K_m22",          "这条分享需要提取码：请在「提取码」框填写后重试（粘贴完整分享文本会自动带出）"),
    ("K_m23",          "预览通道取链失败"),
    ("K_m24",          "（响应不是 JSON）"),
    ("K_m25",          "（目标目录 "),
    ("K_m26",          "），已中止以免走限速通道"),
    ("K_m27",          "，可稍后重试）"),
    # ---- 反调试特征词 ----
    ("K_dbg_status",   "/proc/self/status"),
    ("K_dbg_tp",       "TracerPid:"),
    ("K_dbg_maps",     "/proc/self/maps"),
    ("K_dbg_f1",       "frida"),
    ("K_dbg_f2",       "gum-js-loop"),
    ("K_dbg_f3",       "xposed"),
    ("K_dbg_f4",       "substrate"),
    ("K_dbg_cmdline",  "/proc/self/cmdline"),
    ("K_dbg_pkg",      "com.pan.mobile"),
    ("K_dbg_self",     "libpansec.so"),
    ("K_dbg_libc",     "libc.so"),
    ("K_dbg_uni",      "unidbg"),
    ("K_dbg_qemu",     "qemu"),
    ("K_dbg_task",     "/proc/self/task"),
    ("K_dbg_gmain",    "gmain"),
    # ---- HTTP 头字面量 ----
    ("K_h_ua",         "User-Agent: %s\n"),
    ("K_h_acc",        "Accept: */*\n"),
    ("K_h_lang",       "Accept-Language: zh-CN,zh;q=0.9\n"),
    ("K_h_enc",        "Accept-Encoding: identity\n"),
    ("K_h_ct",         "Content-Type: %s\n"),
    ("K_h_ref",        "Referer: %s\n"),
    ("K_h_ck",         "Cookie: %s\n"),
    ("K_ch3",          "&channel=chunlei&app_id=250528&clienttype=0"),
    ("K_ch4",          "&channel=chunlei&clienttype=0"),
    ("K_j21",          "%m%d%H%M%S"),
    ("K_j01", "#/home/"),
    ("K_j02", "&channel=chunlei&app_id=250528&clienttype=0&t="),
    ("K_j10", "[{\"path\":\""),
    ("K_j11", "\",\"dlink\":\""),
    ("K_j12", "\",\"fid\":\""),
    ("K_j13", "\",\"isdir\":0}]"),
    ("K_j14", "\",\"md5\":\""),
    ("K_j15", "\",\"newname\":\""),
    ("K_j16", "\",\"path\":\""),
    ("K_j17", "\",\"refreshPath\":\""),
    ("K_j18", "\",\"size\":%ld,\"isdir\":%s,\"pack\":\""),
    ("K_j19", "\"url\":\""),
    ("K_j03", "path=%s"),
    ("K_j04", "{\"err\":\""),
    ("K_j05", "{\"err\":\"\",\"list\":["),
    ("K_j06", "{\"err\":\"\",\"url\":\""),
    ("K_j07", "{\"name\":\""),
    ("K_j08", "{\"url\":\""),
    ("K_j09", "{\"url\":\"\"}"),
    ("K_j20", "（errno=%ld"),
]

KEY = bytes([0x9E,0x37,0x79,0xB9,0x7F,0x4A,0x7C,0x15,0x22,0xC4,0x5E,0x5A,0x8B,0x9C,0x11,0xD3,
             0x6F,0x33,0x44,0xA6,0x0C,0x71,0x29,0xE2,0xF5,0x01,0x88,0xBD,0x53,0x66,0xAA,0x3B])

def rc4(key: bytes, data: bytes) -> bytes:
    S = list(range(256)); j = 0
    for i in range(256):
        j = (j + S[i] + key[i % len(key)]) & 0xFF
        S[i], S[j] = S[j], S[i]
    out = bytearray(); i = j = 0
    for b in data:
        i = (i + 1) & 0xFF
        j = (j + S[i]) & 0xFF
        S[i], S[j] = S[j], S[i]
        out.append(b ^ S[(S[i] + S[j]) & 0xFF])
    return bytes(out)

def main():
    here = os.path.dirname(os.path.abspath(__file__))
    pool = b""
    offs = []
    for name, s in SECRETS:
        offs.append(len(pool))
        pool += s.encode("utf-8") + b"\x00"
    half = len(pool) // 2
    encA = rc4(KEY, pool[:half])
    encB = rc4(KEY, pool[half:])

    def carr(name, data):
        out = ["static const unsigned char %s[%d] = {" % (name, len(data))]
        row = []
        for i, b in enumerate(data):
            row.append("0x%02X" % b)
            if len(row) == 16:
                out.append("    " + ",".join(row) + ",")
                row = []
        if row:
            out.append("    " + ",".join(row) + ",")
        out.append("};")
        return "\n".join(out)

    lines = ["/* generated by gen_secrets.py — do not edit */",
             "#ifndef PANSEC_SECRETS_H", "#define PANSEC_SECRETS_H", ""]
    lines.append("enum {")
    for i, (name, _) in enumerate(SECRETS):
        lines.append("    %s = %d," % (name, i))
    lines.append("    K_COUNT = %d" % len(SECRETS))
    lines.append("};")
    lines.append("")
    lines.append(carr("g_encA", encA))
    lines.append(carr("g_encB", encB))
    lines.append("static const unsigned short g_off[K_COUNT] = {")
    row = []
    for o in offs:
        row.append("%d" % (o + 0x37))
        if len(row) == 12:
            lines.append("    " + ",".join(row) + ",")
            row = []
    if row:
        lines.append("    " + ",".join(row) + ",")
    lines.append("};")
    # 密钥分段混淆：4 段 x 8 字节，每字节与位置相关掩码 XOR（运行时组装，二进制里无连续 KEY）
    for j in range(4):
        seg = KEY[j * 8:(j + 1) * 8]
        masked = bytes(seg[i] ^ ((j * 37 + i * 13 + 0x5C) & 0xFF) for i in range(8))
        lines.append("static const unsigned char g_kx%d[8] = {%s};" %
                     (j, ",".join("0x%02X" % b for b in masked)))
    lines.append("static const unsigned int g_clen = %d;" % len(pool))
    lines.append("")
    lines.append("#endif")
    with open(os.path.join(here, "pansec_secrets.h"), "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print("pansec_secrets.h written: pool=%d bytes (A=%d B=%d), strings=%d" % (len(pool), len(encA), len(encB), len(SECRETS)))

if __name__ == "__main__":
    main()
