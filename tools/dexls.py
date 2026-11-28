#!/usr/bin/env python3
"""列出 dex 里的类名（直接解析 class_defs）"""
import struct, sys

def uleb(b, o):
    r=0; s=0
    while True:
        x=b[o]; o+=1; r |= (x & 0x7f) << s
        if not (x & 0x80): break
        s += 7
    return r, o

def classes(path):
    b=open(path,'rb').read()
    g=lambda o: struct.unpack_from('<I', b, o)[0]
    str_size, str_off = g(56), g(60)
    type_size, type_off = g(64), g(68)
    cls_size, cls_off = g(96), g(100)

    strings=[]
    for i in range(str_size):
        o=g(str_off+i*4); _,o=uleb(b,o)
        e=b.index(b'\0',o); strings.append(b[o:e].decode('utf-8','replace'))
    types=[g(type_off+i*4) for i in range(type_size)]
    tname=lambda i: strings[types[i]]
    out=[]
    for i in range(cls_size):
        cidx=struct.unpack_from('<I', b, cls_off+i*32)[0]
        out.append(tname(cidx))
    return out

if __name__=='__main__':
    for p in sys.argv[1:]:
        cs=classes(p)
        pan=[c for c in cs if 'pan/mobile' in c]
        print("=== %s: %d 个类 ===" % (p.split('/')[-1], len(cs)))
        print("  com/pan/mobile 类: %d" % len(pan))
        for c in pan[:15]: print("    ", c)
        print("  前 5 个类:", cs[:5])
        print()
