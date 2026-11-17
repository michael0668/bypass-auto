import math
from PIL import Image, ImageDraw

W = 512
SS = 6
S = W * SS
U = S / 108.0

def P(x, y):
    return x * U, y * U

def cubic(p0, p1, p2, p3, n=140):
    pts = []
    for i in range(n + 1):
        t = i / n
        mt = 1 - t
        pts.append((
            mt**3*p0[0] + 3*mt*mt*t*p1[0] + 3*mt*t*t*p2[0] + t**3*p3[0],
            mt**3*p0[1] + 3*mt*mt*t*p1[1] + 3*mt*t*t*p2[1] + t**3*p3[1],
        ))
    return pts

def ribbon(pts, half):
    left, right = [], []
    n = len(pts)
    for i, (x, y) in enumerate(pts):
        if i == 0:
            dx, dy = pts[1][0] - x, pts[1][1] - y
        elif i == n - 1:
            dx, dy = x - pts[i - 1][0], y - pts[i - 1][1]
        else:
            dx, dy = pts[i + 1][0] - pts[i - 1][0], pts[i + 1][1] - pts[i - 1][1]
        L = math.hypot(dx, dy) or 1.0
        nx, ny = -dy / L * half, dx / L * half
        left.append((x * U + nx * U, y * U + ny * U))
        right.append((x * U - nx * U, y * U - ny * U))
    return left + right[::-1]

# 108 空间几何，弧完全位于电池上方，不重叠
ARC_L = (29.5, 54.4)
ARC_TOP = 36.4
ARC_R = (75.8, 54.4)
BATT = (32.2, 56.6, 67.6, 71.6)
NUB = (69.6, 61.0, 73.0, 67.8)
HEAD = [(75.8, 62.9), (71.3, 53.9), (80.3, 53.9)]
LW = 4.76

def render(bg, batt, arc):
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([0, 0, S - 1, S - 1], radius=int(24 * U), fill=bg)

    raw = cubic((ARC_L[0], ARC_L[1]), (ARC_L[0], ARC_TOP + 5), (40.5, ARC_TOP), (52.6, ARC_TOP))
    raw += cubic((52.6, ARC_TOP), (64.7, ARC_TOP), (ARC_R[0], ARC_TOP + 5), (ARC_R[0], ARC_R[1]))[1:]
    d.polygon(ribbon(raw, LW / 2), fill=arc)

    sx, sy = P(*ARC_L)
    r = LW / 2 * U
    d.ellipse([sx - r, sy - r, sx + r, sy + r], fill=arc)

    d.polygon([P(*p) for p in HEAD], fill=arc)

    x0, y0, x1, y1 = [P(v, 0)[0] if i % 2 == 0 else P(0, v)[1] for i, v in enumerate(BATT)]
    d.rounded_rectangle([x0, y0, x1, y1], radius=int(5.4 * U), outline=batt, width=int(LW * U))

    nx0, ny0, nx1, ny1 = [P(v, 0)[0] if i % 2 == 0 else P(0, v)[1] for i, v in enumerate(NUB)]
    d.rounded_rectangle([nx0, ny0, nx1, ny1], radius=int(1.4 * U), fill=batt)

    return img.resize((W, W), Image.BOX)

def circle(img):
    mask = Image.new("L", (W, W), 0)
    ImageDraw.Draw(mask).ellipse([0, 0, W - 1, W - 1], fill=255)
    out = Image.new("RGBA", (W, W), (0, 0, 0, 0))
    out.paste(img, (0, 0), mask)
    return out

dark = render((11, 21, 32, 255), (242, 245, 247, 255), (45, 212, 191, 255))
light = render((234, 247, 243, 255), (10, 26, 40, 255), (13, 148, 136, 255))

pad = 28
board = Image.new("RGB", (W * 2 + pad * 3, W * 2 + pad * 3), (222, 226, 230))
board.paste(circle(dark), (pad, pad), circle(dark))
board.paste(circle(light), (W + pad * 2, pad), circle(light))
board.paste(dark, (pad, W + pad * 2), dark)
board.paste(light, (W + pad * 2, W + pad * 2), light)
board.save("/home/michael/repos/oplus-bypass-auto/icon-preview.png")
print("ok")
