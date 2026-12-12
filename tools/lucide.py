import re, sys, xml.etree.ElementTree as ET

NUM = re.compile(r'[-+]?(?:\d*\.\d+|\d+\.?)(?:[eE][-+]?\d+)?')

def tokens(d):
    i = 0
    out = []
    while i < len(d):
        c = d[i]
        if c.isalpha():
            out.append(c); i += 1
        elif c in ' ,\t\n':
            i += 1
        else:
            m = NUM.match(d, i)
            out.append(m.group(0)); i = m.end()
    return out

def normalize(d):
    t = tokens(d)
    res = []
    cmd = None
    k = 0
    arity = {'a': 7}
    i = 0
    while i < len(t):
        x = t[i]
        if x.isalpha():
            cmd = x; res.append(x); k = 0; i += 1; continue
        if cmd and cmd.lower() == 'a':
            pos = k % 7
            if pos in (3, 4):
                s = x
                flag, rest = s[0], s[1:]
                res.append(flag)
                k += 1
                if rest:
                    t.insert(i + 1, rest)
                i += 1
                continue
        res.append(x); k += 1; i += 1
    return ' '.join(res)

def shape_to_path(el):
    tag = el.tag.split('}')[-1]
    a = el.attrib
    f = lambda n, dflt=0: float(a.get(n, dflt))
    if tag == 'path':
        return normalize(a['d'])
    if tag == 'line':
        return 'M %g %g L %g %g' % (f('x1'), f('y1'), f('x2'), f('y2'))
    if tag == 'circle':
        cx, cy, r = f('cx'), f('cy'), f('r')
        return 'M %g %g a %g %g 0 1 0 %g 0 a %g %g 0 1 0 %g 0' % (cx - r, cy, r, r, 2 * r, r, r, -2 * r)
    if tag == 'rect':
        x, y, w, h = f('x'), f('y'), f('width'), f('height')
        rx = float(a.get('rx', a.get('ry', 0)))
        if rx == 0:
            return 'M %g %g h %g v %g h %g Z' % (x, y, w, h, -w)
        return ('M %g %g h %g a %g %g 0 0 1 %g %g v %g a %g %g 0 0 1 %g %g h %g a %g %g 0 0 1 %g %g v %g a %g %g 0 0 1 %g %g Z'
                % (x + rx, y, w - 2 * rx, rx, rx, rx, rx, h - 2 * rx, rx, rx, -rx, rx, -(w - 2 * rx), rx, rx, -rx, -rx, -(h - 2 * rx), rx, rx, rx, -rx))
    if tag in ('polyline', 'polygon'):
        pts = [float(v) for v in re.split(r'[\s,]+', a['points'].strip())]
        d = 'M %g %g' % (pts[0], pts[1]) + ''.join(' L %g %g' % (pts[j], pts[j + 1]) for j in range(2, len(pts), 2))
        return d + (' Z' if tag == 'polygon' else '')
    return None

def convert(src, color, fill=False):
    root = ET.parse(src).getroot()
    paths = []
    for el in root.iter():
        p = shape_to_path(el)
        if p:
            paths.append(p)
    body = ''.join(
        '\n    <path android:pathData="%s"%s\n        android:strokeColor="%s" android:strokeWidth="2"\n'
        '        android:strokeLineCap="round" android:strokeLineJoin="round" />' % (p, ' android:fillColor="%s"' % color if fill else '', color) for p in paths)
    return ('<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">%s\n</vector>\n' % body)

if __name__ == '__main__':
    src, out, color = sys.argv[1], sys.argv[2], sys.argv[3]
    open(out, 'w').write(convert(src, color, len(sys.argv) > 4 and sys.argv[4] == 'fill'))
