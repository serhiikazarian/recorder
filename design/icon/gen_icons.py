import math, json, sys, os
OUT = sys.argv[1]

def f(v): return ('%.2f' % v).rstrip('0').rstrip('.')
def circ(cx, cy, r): return f"M{f(cx-r)},{f(cy)}a{f(r)},{f(r)} 0 1,1 {f(2*r)},0a{f(r)},{f(r)} 0 1,1 {f(-2*r)},0Z"
def ell(cx, cy, rx, ry): return f"M{f(cx-rx)},{f(cy)}a{f(rx)},{f(ry)} 0 1,1 {f(2*rx)},0a{f(rx)},{f(ry)} 0 1,1 {f(-2*rx)},0Z"
def rr(x, y, w, h, r):
    r = min(r, w/2, h/2)
    return (f"M{f(x+r)},{f(y)}H{f(x+w-r)}A{f(r)},{f(r)} 0 0,1 {f(x+w)},{f(y+r)}V{f(y+h-r)}"
            f"A{f(r)},{f(r)} 0 0,1 {f(x+w-r)},{f(y+h)}H{f(x+r)}A{f(r)},{f(r)} 0 0,1 {f(x)},{f(y+h-r)}"
            f"V{f(y+r)}A{f(r)},{f(r)} 0 0,1 {f(x+r)},{f(y)}Z")

# fills: '#RRGGBB' / ('#RRGGBB', alpha) / ('lin', x1,y1,x2,y2, [(off,color,alpha)]) / ('rad', cx,cy,r, stops)
RED_L, RED, RED_D = '#F2695C', '#E5483A', '#C93427'
WHITE = '#FFFFFF'

def lin(x1, y1, x2, y2, *stops): return ('lin', x1, y1, x2, y2, list(stops))
def rad(cx, cy, r, *stops): return ('rad', cx, cy, r, list(stops))
def S(o, c, a=1.0): return (o, c, a)
def P(d, fill=None, stroke=None, sw=0, evenodd=False, alpha=1.0): return dict(d=d, fill=fill, stroke=stroke, sw=sw, eo=evenodd, alpha=alpha)

def gloss_red(y1, y2): return lin(0, y1, 0, y2, S(0, RED_L), S(1, RED_D))
def sheen(cx, cy, r, a=0.32): return rad(cx, cy, r, S(0, WHITE, a), S(1, WHITE, 0))
def chrome_v(y1, y2): return lin(0, y1, 0, y2, S(0, '#F7F7F9'), S(0.55, '#C9CAD0'), S(1, '#8D8E96'))

DARK_BG = [P(rr(0, 0, 108, 108, 0), lin(0, 0, 0, 108, S(0, '#2A2A2F'), S(1, '#111113'))),
           P(rr(0, 0, 108, 108, 0), sheen(34, 26, 70, 0.10))]
RED_BG = [P(rr(0, 0, 108, 108, 0), lin(0, 18, 0, 90, S(0, RED_L), S(1, RED_D))),
          P(rr(0, 0, 108, 108, 0), sheen(36, 28, 64, 0.26))]

concepts = {}

# ---------- A: handheld dictaphone ----------
fg = []
fg.append(P(rr(37.5, 24, 35, 63, 11), ('#000000', 0.30)))                     # drop shadow
fg.append(P(rr(36.5, 21.5, 35, 63, 11), chrome_v(21.5, 84.5)))               # body
fg.append(P(rr(38, 23, 32, 60, 9.5), lin(0, 23, 0, 83, S(0, '#FDFDFE'), S(1, '#B4B5BC'))))  # face
fg.append(P(rr(39.5, 26, 3, 52, 1.5), lin(0, 26, 0, 78, S(0, WHITE, 0.9), S(1, WHITE, 0))))  # edge glint
fg.append(P(rr(42, 27.5, 24, 12.5, 4), '#232327'))                           # grille
for row, y in enumerate((30.6, 33.75, 36.9)):
    for col in range(5):
        x = 46 + col*4 + (2 if row == 1 else 0) - (1 if row == 1 else 0)
        if row == 1 and col == 4: continue
        fg.append(P(circ(46 + col*4 if row != 1 else 48.0 + col*4, y, 1.05), '#6C6C74'))
fg.append(P(rr(42, 43.5, 24, 14, 3), '#121214'))                             # screen
bars = [2.5, 5, 8.5, 6, 10, 7, 4, 6.5, 3]
for i, h in enumerate(bars):
    fg.append(P(rr(44.6 + i*2.2, 50.5 - h/2, 1.4, h, 0.7), RED_L))
fg.append(P(circ(54, 71, 9.6), lin(0, 61.4, 0, 80.6, S(0, '#7E7F87'), S(1, '#D9DAE0'))))  # bezel
fg.append(P(circ(54, 71, 8), gloss_red(63, 79)))                             # REC button
fg.append(P(ell(54, 67.6, 5.2, 3.0), lin(0, 64.6, 0, 70.6, S(0, WHITE, 0.62), S(1, WHITE, 0))))  # sheen
mono = []
d = rr(36.5, 21.5, 35, 63, 11) + rr(42, 27.5, 24, 12.5, 4) + rr(42, 43.5, 24, 14, 3) + circ(54, 71, 9.8)
mono.append(P(d, WHITE, evenodd=True))
for row, y in enumerate((30.6, 33.75, 36.9)):
    for col in range(5):
        if row == 1 and col == 4: continue
        mono.append(P(circ(46 + col*4 if row != 1 else 48.0 + col*4, y, 1.15), WHITE))
for i, h in enumerate(bars):
    mono.append(P(rr(44.6 + i*2.2, 50.5 - h/2, 1.4, h, 0.7), WHITE))
mono.append(P(circ(54, 71, 7.2), WHITE))
concepts['A'] = dict(scale=0.84, name='Dictaphone', bg=DARK_BG, fg=fg, mono=mono)

# ---------- B: studio microphone ----------
fg = []
fg.append(P('M39,49V57A15,15 0 0,0 69,57V49', None, stroke=lin(0, 49, 0, 72, S(0, '#9C9DA4'), S(1, '#E4E5EA')), sw=3.6))  # yoke
fg.append(P(rr(52, 71, 4, 9, 1.2), chrome_v(71, 80)))                       # stem
fg.append(P(rr(41, 79.5, 26, 5, 2.5), chrome_v(79.5, 84.5)))                # base
fg.append(P(rr(39.5, 21, 31, 45, 15.5), ('#000000', 0.30)))                 # shadow
fg.append(P(rr(38.5, 19, 31, 45, 15.5), lin(38.5, 0, 69.5, 0, S(0, '#C3392C'), S(0.32, '#F47A6C'), S(0.7, RED), S(1, '#A82A1F'))))  # head
# grille slits
cx, top, bot, R = 54, 19, 64, 15.5
for y in [24.5 + i*2.9 for i in range(14)]:
    if 38.8 <= y <= 45.2: continue
    if y < top + R: dy = top + R - y
    elif y > bot - R: dy = y - (bot - R)
    else: dy = 0
    if dy >= R - 2: continue
    hw = math.sqrt(R*R - dy*dy) - 4.2
    if hw < 3: continue
    fg.append(P(rr(cx - hw, y - 0.7, 2*hw, 1.4, 0.7), ('#5A140D', 0.45)))
fg.append(P(rr(37.5, 38.6, 33, 7, 2.2), chrome_v(38.6, 45.6)))               # band
fg.append(P(rr(42.5, 23.5, 4.2, 13, 2.1), lin(0, 23.5, 0, 36.5, S(0, WHITE, 0.75), S(1, WHITE, 0))))  # glint
fg.append(P(rr(42.5, 48, 4.2, 11, 2.1), lin(0, 48, 0, 59, S(0, WHITE, 0.35), S(1, WHITE, 0))))
mono = []
d = rr(38.5, 19, 31, 45, 15.5) + rr(37, 37.4, 34, 1.4, 0.7) + rr(37, 46.2, 34, 1.4, 0.7)
for y in [24.5 + i*2.9 for i in range(14)]:
    if 36 <= y <= 48: continue
    if y < top + R: dy = top + R - y
    elif y > bot - R: dy = y - (bot - R)
    else: dy = 0
    if dy >= R - 2: continue
    hw = math.sqrt(R*R - dy*dy) - 4.2
    if hw < 3: continue
    d += rr(cx - hw, y - 0.7, 2*hw, 1.4, 0.7)
mono.append(P(d, WHITE, evenodd=True))
mono.append(P('M39,49V57A15,15 0 0,0 69,57V49', None, stroke=WHITE, sw=3.6))
mono.append(P(rr(52, 71, 4, 9, 1.2), WHITE))
mono.append(P(rr(41, 79.5, 26, 5, 2.5), WHITE))
concepts['B'] = dict(scale=0.80, name='Studio mic', bg=DARK_BG, fg=fg, mono=mono)

# ---------- C: cassette ----------
fg = []
X, Y, W, H = 23, 31, 62, 44
fg.append(P(rr(X + 1, Y + 2.5, W, H, 6), ('#5A120B', 0.40)))               # shadow
fg.append(P(rr(X, Y, W, H, 6), lin(0, Y, 0, Y + H, S(0, '#FFFFFF'), S(1, '#D3D4DA'))))  # shell
fg.append(P(rr(28, 35, 52, 26, 4), '#1D1D21'))                              # label
fg.append(P(rr(28, 35, 52, 4.2, 2), RED))                                   # label stripe
fg.append(P(rr(34, 41.5, 40, 15, 7.5), '#0B0B0D'))                          # window
fg.append(P(circ(44, 49, 6.6), '#5B3426'))                                  # tape pack L
fg.append(P(circ(64, 49, 4.6), '#5B3426'))                                  # tape pack R
for c in (44, 64):
    fg.append(P(circ(c, 49, 3.3), '#F4F4F6'))
    fg.append(P(circ(c, 49, 1.5), '#1D1D21'))
fg.append(P(rr(34, 41.5, 40, 6.5, 3.2), lin(0, 41.5, 0, 48, S(0, WHITE, 0.22), S(1, WHITE, 0))))  # glass glint
fg.append(P('M36,75L39.5,66.5H68.5L72,75Z', lin(0, 66.5, 0, 75, S(0, '#C2C3CA'), S(1, '#9C9DA5'))))  # head area
for c in (45, 63):
    fg.append(P(circ(c, 71, 1.5), '#2A2A2F'))
for (sx, sy) in ((26.5, 34.5), (81.5, 34.5), (26.5, 71.5), (81.5, 71.5)):
    fg.append(P(circ(sx, sy, 1.1), '#A6A7AE'))
fg.append(P(rr(25, 32.5, 58, 2.2, 1.1), (WHITE, 0.8)))
mono = []
d = rr(X, Y, W, H, 6) + rr(34, 41.5, 40, 15, 7.5) + 'M36,75L39.5,66.5H68.5L72,75Z'
mono.append(P(d, WHITE, evenodd=True))
mono.append(P(rr(28, 36.2, 52, 1.8, 0.9), ('#FFFFFF', 0)))  # placeholder (invisible)
for c, r in ((44, 6.0), (64, 4.4)):
    mono.append(P(circ(c, 49, r) + circ(c, 49, 1.7), WHITE, evenodd=True))
for c in (45, 63):
    mono.append(P(circ(c, 71.5, 1.5), WHITE))
mono = [m for m in mono if not (isinstance(m['fill'], tuple) and m['fill'][1] == 0)]
concepts['C'] = dict(scale=0.90, name='Cassette', bg=RED_BG, fg=fg, mono=mono)

# ---------- emitters ----------
def hexa(c, a):
    return '#%02X%s' % (round(a*255), c[1:].upper())

def svg_layer(paths, pid, scale=1.0):
    defs, body = [], []
    for i, p in enumerate(paths):
        attrs = []
        def paint(v, key):
            if v is None: return f'{key}="none"'
            if isinstance(v, str): return f'{key}="{v}"'
            if v[0] in ('lin', 'rad'):
                gid = f'{pid}g{i}{key[0]}'
                stops = ''.join(f'<stop offset="{o}" stop-color="{c}" stop-opacity="{a}"/>' for o, c, a in v[-1])
                if v[0] == 'lin':
                    defs.append(f'<linearGradient id="{gid}" gradientUnits="userSpaceOnUse" x1="{v[1]}" y1="{v[2]}" x2="{v[3]}" y2="{v[4]}">{stops}</linearGradient>')
                else:
                    defs.append(f'<radialGradient id="{gid}" gradientUnits="userSpaceOnUse" cx="{v[1]}" cy="{v[2]}" r="{v[3]}">{stops}</radialGradient>')
                return f'{key}="url(#{gid})"'
            return f'{key}="{v[0]}" {key}-opacity="{v[1]}"'
        attrs.append(paint(p['fill'], 'fill'))
        if p['stroke'] is not None:
            attrs.append(paint(p['stroke'], 'stroke'))
            attrs.append(f'stroke-width="{p["sw"]}" stroke-linecap="round" stroke-linejoin="round"')
        if p['eo']: attrs.append('fill-rule="evenodd"')
        body.append(f'<path d="{p["d"]}" {" ".join(attrs)}/>')
    t = f'translate({f(54*(1-scale))},{f(54*(1-scale))}) scale({scale})'
    return f'<defs>{"".join(defs)}</defs><g transform="{t}">' + ''.join(body) + '</g>'

def vd_layer(paths, scale=1.0):
    out = ['<?xml version="1.0" encoding="utf-8"?>',
           '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
           '    xmlns:aapt="http://schemas.android.com/aapt"',
           '    android:width="108dp"', '    android:height="108dp"',
           '    android:viewportWidth="108"', '    android:viewportHeight="108">']
    if scale != 1.0:
        out.append(f'    <group android:pivotX="54" android:pivotY="54" android:scaleX="{scale}" android:scaleY="{scale}">')
    for p in paths:
        attrs = [f'android:pathData="{p["d"]}"']
        kids = []
        def paint(v, key):
            if v is None: return
            if isinstance(v, str): attrs.append(f'android:{key}="{v.upper()}"'); return
            if v[0] in ('lin', 'rad'):
                items = ''.join(f'\n                <item android:offset="{o}" android:color="{hexa(c, a)}" />' for o, c, a in v[-1])
                if v[0] == 'lin':
                    g = f'android:type="linear" android:startX="{v[1]}" android:startY="{v[2]}" android:endX="{v[3]}" android:endY="{v[4]}"'
                else:
                    g = f'android:type="radial" android:centerX="{v[1]}" android:centerY="{v[2]}" android:gradientRadius="{v[3]}"'
                kids.append(f'        <aapt:attr name="android:{key}">\n            <gradient {g}>{items}\n            </gradient>\n        </aapt:attr>')
                return
            attrs.append(f'android:{key}="{hexa(v[0], v[1])}"')
        paint(p['fill'], 'fillColor')
        if p['stroke'] is not None:
            paint(p['stroke'], 'strokeColor')
            attrs.append(f'android:strokeWidth="{p["sw"]}"')
            attrs.append('android:strokeLineCap="round"')
            attrs.append('android:strokeLineJoin="round"')
        if p['eo']: attrs.append('android:fillType="evenOdd"')
        a = '\n        '.join(attrs)
        if kids:
            out.append(f'    <path\n        {a}>\n' + '\n'.join(kids) + '\n    </path>')
        else:
            out.append(f'    <path\n        {a} />')
    if scale != 1.0: out.append('    </group>')
    out.append('</vector>')
    return '\n'.join(out) + '\n'

os.makedirs(OUT, exist_ok=True)
data = {}
for k, c in concepts.items():
    data[k] = dict(name=c['name'], bg=svg_layer(c['bg'], k+'b'), fg=svg_layer(c['fg'], k+'f', c['scale']), mono=svg_layer(c['mono'], k+'m', c['scale']))
    for layer in ('bg', 'fg', 'mono'):
        open(f'{OUT}/{k}_{layer}.xml', 'w').write(vd_layer(c[layer], 1.0 if layer == 'bg' else c['scale']))
json.dump(data, open(f'{OUT}/svg.json', 'w'))
print('ok')
