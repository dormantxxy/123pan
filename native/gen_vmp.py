#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""pansec VMP 字节码生成器
把关键协议节点的 URL/参数组装编译为自定义栈式字节码，opcode 置换 + RC4 加密 + CRC 校验，
输出 pansec_vm.h（供 pansec.c 的解释器执行）。
"""
import os

# ---- 与 gen_secrets.py 的 KEY 保持一致 ----
KEY = bytes([0x9E,0x37,0x79,0xB9,0x7F,0x4A,0x7C,0x15,0x22,0xC4,0x5E,0x5A,0x8B,0x9C,0x11,0xD3,
             0x6F,0x33,0x44,0xA6,0x0C,0x71,0x29,0xE2,0xF5,0x01,0x88,0xBD,0x53,0x66,0xAA,0x3B])

# opcode 语义（内部编号）
OP_PUSH, OP_LOAD, OP_CONCAT, OP_CALL, OP_RET = 0, 1, 2, 3, 4
# RAW -> OP 的置换表（16 槽，前 5 槽打乱）
OPMAP = [2, 0, 4, 1, 3, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15]
RAW = {op: OPMAP.index(op) for op in range(16)}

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

def key_for(prog_id: int) -> bytes:
    return bytes((KEY[i] ^ ((0x11 + prog_id * 7) & 0xFF)) & 0xFF for i in range(32))

def asm(instrs):
    """instrs: list of tuples -> bytes"""
    out = bytearray()
    for it in instrs:
        op = it[0]
        if op == "PUSH":
            out += bytes([RAW[OP_PUSH], it[1] & 0xFF, (it[1] >> 8) & 0xFF])
        elif op == "LOAD":
            out += bytes([RAW[OP_LOAD], it[1] & 0xFF])
        elif op == "CONCAT":
            out += bytes([RAW[OP_CONCAT], it[1] & 0xFF])
        elif op == "CALL":
            out += bytes([RAW[OP_CALL], it[1] & 0xFF, it[2] & 0xFF])
        elif op == "RET":
            out += bytes([RAW[OP_RET]])
        else:
            raise ValueError(op)
    return bytes(out)

# ---- 关键节点程序 ----
# 常量名使用 gen_secrets.py 的枚举名（K_*），由 C 侧 S(id) 取用
PROGRAMS = [
    # 0: /share/verify?surl=..&t=..&channel=chunlei&web=1&app_id=250528&clienttype=0
    ("g_vm0", [
        ("PUSH", "K_pan"), ("PUSH", "K_verify"),
        ("LOAD", 0), ("CALL", 0, 1),
        ("PUSH", "K_and_t"), ("CALL", 1, 0), ("PUSH", "K_ch_q"),
        ("CONCAT", 6), ("RET",),
    ]),
    # 1: /share/list?...shorturl=<s0>&root=1
    ("g_vm1", [
        ("PUSH", "K_pan"), ("PUSH", "K_list"),
        ("LOAD", 0), ("CALL", 0, 1),
        ("PUSH", "K_root1"),
        ("CONCAT", 4), ("RET",),
    ]),
    # 2: /share/list?...shorturl=<s0>&root=0&dir=<dir>
    ("g_vm2", [
        ("PUSH", "K_pan"), ("PUSH", "K_list"),
        ("LOAD", 0), ("CALL", 0, 1),
        ("PUSH", "K_root0"), ("LOAD", 1), ("CALL", 0, 1),
        ("CONCAT", 5), ("RET",),
    ]),
    # 3: /api/shorturlinfo?...shorturl=<s1>&requestSource=extract-new
    ("g_vm3", [
        ("PUSH", "K_pan"), ("PUSH", "K_shortinfo"),
        ("LOAD", 0), ("CALL", 0, 1),
        ("PUSH", "K_extract_new"),
        ("CONCAT", 4), ("RET",),
    ]),
    # 4: /api/gettemplatevariable?fields=["bdstoken"]&clienttype=0&app_id=250528&web=1
    ("g_vm4", [
        ("PUSH", "K_pan"), ("PUSH", "K_tmpl"),
        ("PUSH", "K_fields"), ("CALL", 0, 1),
        ("PUSH", "K_tmpl_q"),
        ("CONCAT", 4), ("RET",),
    ]),
    # 5: locatedownload(use=1, path) —— 核心“预览通道”取链 URL
    ("g_vm5", [
        ("PUSH", "K_pcs"), ("PUSH", "K_pcs_q"),
        ("PUSH", "K_path_q"), ("LOAD", 0), ("CALL", 0, 1),
        ("PUSH", "K_ver_q1"), ("PUSH", "K_ver_q2"),
        ("PUSH", "K_time_q"), ("CALL", 1, 0),
        ("PUSH", "K_rand_q"), ("CALL", 2, 0),
        ("PUSH", "K_devuid_q"), ("LOAD", 1), ("CALL", 0, 1),
        ("PUSH", "K_tail_q"),
        ("PUSH", "K_cuid_q"), ("LOAD", 1), ("CALL", 0, 1),
        ("PUSH", "K_use1"),
        ("CONCAT", 16), ("RET",),
    ]),
    # 6: locatedownload(use=0, dlink 参数) —— 兜底通道
    ("g_vm6", [
        ("PUSH", "K_pcs"), ("PUSH", "K_pcs_q"),
        ("PUSH", "K_path_q"), ("LOAD", 0), ("CALL", 0, 1),
        ("PUSH", "K_fid_q"), ("LOAD", 1), ("CALL", 0, 1),
        ("PUSH", "K_dstime_q"), ("LOAD", 2), ("CALL", 0, 1),
        ("PUSH", "K_rtsh_q"), ("LOAD", 3), ("CALL", 0, 1),
        ("PUSH", "K_expires_q"), ("LOAD", 4), ("CALL", 0, 1),
        ("PUSH", "K_chkv_q"),
        ("LOAD", 6),
        ("PUSH", "K_vipq"), ("LOAD", 5), ("CALL", 0, 1),
        ("PUSH", "K_shq"), ("PUSH", "K_ver_q2"),
        ("PUSH", "K_time_q"), ("CALL", 1, 0),
        ("PUSH", "K_rand_q"), ("CALL", 2, 0),
        ("PUSH", "K_tail_q"),
        ("PUSH", "K_cuid_q"), ("LOAD", 5), ("CALL", 0, 1),
        ("PUSH", "K_use0"),
        ("CONCAT", 26), ("RET",),
    ]),
]

def const_id(name):
    # 从 gen_secrets 动态取枚举值（保持同步）
    import importlib.util
    here = os.path.dirname(os.path.abspath(__file__))
    spec = importlib.util.spec_from_file_location("gs", os.path.join(here, "gen_secrets.py"))
    gs = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(gs)
    for i, (n, _) in enumerate(gs.SECRETS):
        if n == name:
            return i
    raise KeyError(name)

def main():
    here = os.path.dirname(os.path.abspath(__file__))
    # 先确保 gen_secrets 已生成（直接读其 SECRETS 定义）
    lines = ["/* generated by gen_vmp.py — do not edit */",
             "#ifndef PANSEC_VM_H", "#define PANSEC_VM_H", ""]
    lines.append("static const unsigned char g_opmap[16] = {%s};" % ",".join(str(x) for x in OPMAP))
    lines.append("")
    for pid, (arr, prog) in enumerate(PROGRAMS):
        code = bytearray()
        for it in prog:
            if it[0] == "PUSH":
                code += bytes([RAW[OP_PUSH], const_id(it[1]) & 0xFF, (const_id(it[1]) >> 8) & 0xFF])
            elif it[0] == "LOAD":
                code += bytes([RAW[OP_LOAD], it[1] & 0xFF])
            elif it[0] == "CONCAT":
                code += bytes([RAW[OP_CONCAT], it[1] & 0xFF])
            elif it[0] == "CALL":
                code += bytes([RAW[OP_CALL], it[1] & 0xFF, it[2] & 0xFF])
            elif it[0] == "RET":
                code += bytes([RAW[OP_RET]])
        enc = rc4(key_for(pid), bytes(code))
        crc = 0
        for b in code:
            crc = (crc * 31 + b) & 0xFFFF
        rows = []
        row = []
        for b in enc:
            row.append("0x%02X" % b)
            if len(row) == 16:
                rows.append("    " + ",".join(row) + ",")
                row = []
        if row:
            rows.append("    " + ",".join(row) + ",")
        lines.append("static const unsigned char %s[%d] = {" % (arr, len(enc)))
        lines.extend(rows)
        lines.append("};")
        lines.append("static const unsigned int %s_len = %d;" % (arr, len(enc)))
        lines.append("static const unsigned int %s_crc = %d;" % (arr, crc))
        lines.append("")
    lines.append("#endif")
    with open(os.path.join(here, "pansec_vm.h"), "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print("pansec_vm.h written: %d programs" % len(PROGRAMS))

if __name__ == "__main__":
    main()
