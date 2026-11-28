import sys
sys.path.insert(0,'tools')
from px import read_png
w,h,ch,px=read_png(sys.argv[1])
step=int(sys.argv[2]) if len(sys.argv)>2 else 60
print('size %dx%d'%(w,h))
for y in range(0,h,step):
    row=[]
    for x in range(0,w,step):
        o=(y*w+x)*ch
        row.append('%02X%02X%02X'%(px[o],px[o+1],px[o+2]))
    print('%4d %s'%(y,' '.join(row)))
