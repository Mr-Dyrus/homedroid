"""
world.py -- the 3D set + the hero prop (a spinning top).

Model-first, PBR-ish look built from flat-shaded triangle soup:
warm key / cool rim lighting baked into vertex colours, painted-on brass and
cream trim, an additive floor reflection and dust motes.
"""
import numpy as np
from core import (Mesh, c, mixc, norm, lathe, disc, ellipsoid, cylinder, ribbon,
                  INK, TAU)

# ---------------------------------------------------------------- palette
PLUM      = c('#3D2E63')
PLUM_DK   = c('#221A3A')
BRASS     = c('#C79A3E')
BRASS_DK  = c('#8A6A24')
STEEL     = c('#AAB2C0')
CREAM_W   = c('#E9DFC6')
STONE     = c('#8A7862')
STONE_DK  = c('#2A241E')
FLOOR     = c('#171A24')

KEY  = norm(np.array([-0.45, 0.86, 0.55]))    # warm key, upper right-front
RIM  = norm(np.array([0.62, 0.30, -0.72]))    # cool rim, behind-left


def shade(col, n, key=1.0, amb=0.26, wrap=0.22):
    d = float(np.dot(norm(n), KEY))
    k = amb + (1 - amb) * max(0.0, (d + wrap) / (1 + wrap)) ** 1.15 * key
    col = col * k
    d2 = float(np.dot(norm(n), RIM))
    col = col + np.array([0.055, 0.075, 0.145]) * max(0.0, d2) ** 2.0
    return np.clip(col, 0, 1.45)


# ---------------------------------------------------------------- background
def background(h, w):
    y = np.linspace(0, 1, h)[:, None]
    top = np.array([0.008, 0.012, 0.026])
    mid = np.array([0.030, 0.040, 0.072])
    bot = np.array([0.011, 0.015, 0.026])
    t1 = np.clip(y / 0.46, 0, 1)
    t2 = np.clip((y - 0.46) / 0.54, 0, 1)
    imgy = (top * (1 - t1) + mid * t1) * (y < 0.46) + (mid * (1 - t2) + bot * t2) * (y >= 0.46)
    img = np.repeat(imgy[:, None, :], w, axis=1)
    # soft pool of light behind the subject
    xx = np.linspace(-1, 1, w)[None, :]
    r = np.sqrt((xx * 1.02) ** 2 + ((y - 0.40) * 1.5) ** 2)
    pool = (np.clip(1 - r / 0.95, 0, 1) ** 2.4)[..., None]
    return (img + pool * np.array([0.036, 0.041, 0.058])).astype(np.float32)


# ---------------------------------------------------------------- the top
TOP_PROFILE = [
    (0.002, 0.000), (0.020, 0.014), (0.048, 0.036), (0.086, 0.068),
    (0.126, 0.108), (0.156, 0.152), (0.169, 0.196), (0.166, 0.232),
    (0.146, 0.272), (0.111, 0.310), (0.070, 0.344), (0.038, 0.372),
    (0.026, 0.396), (0.024, 0.432), (0.032, 0.452), (0.024, 0.468),
    (0.010, 0.478), (0.001, 0.482),
]


def _densify(profile, step=0.011, hard=()):
    """resample a lathe profile finely so colour bands keep hard edges"""
    ys = list(np.arange(profile[0][1], profile[-1][1] + 1e-9, step))
    for h in hard:
        ys.append(h)
    ys = sorted(set(round(float(y), 5) for y in ys))
    P = np.array(profile, float)
    out = []
    for y in ys:
        r = float(np.interp(y, P[:, 1], P[:, 0]))
        out.append((r, y))
    return out


def _top_color(y):
    if y < 0.020:
        return STEEL
    if y < 0.036:
        return mixc(STEEL, PLUM_DK, (y - 0.020) / 0.016)
    if 0.186 < y < 0.212:
        return BRASS
    if 0.264 < y < 0.280:
        return CREAM_W
    if y > 0.376:
        return BRASS
    return mixc(PLUM_DK, PLUM, np.clip((y - 0.03) / 0.16, 0, 1))


def top_frame(origin, tilt, azimuth):
    O = np.asarray(origin, float)
    ca, sa = np.cos(tilt), np.sin(tilt)
    axis = np.array([sa * np.cos(azimuth), ca, sa * np.sin(azimuth)])
    e1 = norm(np.cross(axis, np.array([0.0, 0.0, 1.0])))
    if np.linalg.norm(np.cross(axis, np.array([0.0, 0.0, 1.0]))) < 1e-5:
        e1 = np.array([1.0, 0.0, 0.0])
    e2 = np.cross(axis, e1)
    return O, axis, e1, e2


def top_smear(origin, tilt, azimuth, seg=40, amt=1.0, y=0.199, r=0.1705):
    """additive rotational blur band at the top's equator"""
    m = Mesh()
    O, axis, e1, e2 = top_frame(origin, tilt, azimuth)
    for band, (yy, rr, br) in enumerate(((y - 0.016, r * 0.995, 0.30),
                                         (y, r, 1.0),
                                         (y + 0.016, r * 0.995, 0.30))):
        for i in range(seg):
            j = (i + 1) % seg
            a0 = TAU * i / seg
            a1 = TAU * j / seg
            p0 = O + axis * yy + (e1 * np.cos(a0) + e2 * np.sin(a0)) * rr
            p1 = O + axis * yy + (e1 * np.cos(a1) + e2 * np.sin(a1)) * rr
            p2 = O + axis * (yy + 0.008) + (e1 * np.cos(a1) + e2 * np.sin(a1)) * rr
            p3 = O + axis * (yy + 0.008) + (e1 * np.cos(a0) + e2 * np.sin(a0)) * rr
            col = PLUM * 0.0 + np.array([0.30, 0.26, 0.44]) * 0.10 * br * amt
            m.tri(p0, p1, p2, col)
            m.tri(p0, p2, p3, col)
    return m


def build_top(origin=(0, 0, 0), tilt=0.0, azimuth=0.0, spin=0.0, seg=36,
              sweep=0.55, dots=True, eye=None):
    """
    A lathe-built top. `tilt` leans the axis, `azimuth` sets the lean direction,
    `spin` is the current rotation. `sweep` is the shutter arc used to smear the
    painted dots into motion-blur streaks.
    """
    m = Mesh()
    O = np.asarray(origin, float)

    # local axis frame
    ca, sa = np.cos(tilt), np.sin(tilt)
    cz, sz = np.cos(azimuth), np.sin(azimuth)
    axis = np.array([sa * cz, ca, sa * sz])           # tilted up-axis
    e1 = norm(np.cross(axis, np.array([0.0, 0.0, 1.0])))
    if np.linalg.norm(np.cross(axis, np.array([0.0, 0.0, 1.0]))) < 1e-5:
        e1 = np.array([1.0, 0.0, 0.0])
    e2 = np.cross(axis, e1)

    def P(r, y, th):
        return O + axis * y + (e1 * np.cos(th) + e2 * np.sin(th)) * r

    prof = _densify(TOP_PROFILE, 0.0115,
                    hard=(0.018, 0.021, 0.184, 0.188, 0.210, 0.214,
                          0.262, 0.266, 0.278, 0.282, 0.374, 0.378))
    rings = []
    for (r, y) in prof:
        rings.append([(P(r, y, TAU * i / seg), e1 * np.cos(TAU * i / seg) + e2 * np.sin(TAU * i / seg))
                      for i in range(seg)])

    def vc(yy_sel, radial, pos, gloss_base):
        base = _top_color(prof[0][1] if yy_sel == 0 else prof[1][1])
        return base, radial, pos

    for k in range(len(prof) - 1):
        r0, y0 = prof[k]
        r1, y1 = prof[k + 1]
        b0 = _top_color(y0)
        b1 = _top_color(y1)
        g0 = 0.55 if b0.mean() < 0.35 else 1.15
        g1 = 0.55 if b1.mean() < 0.35 else 1.15
        for i in range(seg):
            j = (i + 1) % seg
            p00, n0 = rings[k][i]
            p01, n1 = rings[k][j]
            p11, _ = rings[k + 1][j]
            p10, _ = rings[k + 1][i]

            def vcol(base, gloss, radial, pos):
                hi = 0.30 if pos[1] - O[1] > 0.30 else 0.0
                nn = norm(radial + axis * hi)
                c = shade(base, nn)
                if eye is not None:
                    vv = norm(np.asarray(eye, float) - pos)
                    hh = norm(vv + KEY)
                    sp = max(0.0, float(np.dot(nn, hh))) ** 22
                    c = c + sp * gloss
                return c

            c00 = vcol(b0, g0, n0, p00)
            c01 = vcol(b0, g0, n1, p01)
            c10 = vcol(b1, g1, n0, p10)
            c11 = vcol(b1, g1, n1, p11)
            m.tri(p00, p01, p11, c00, c01, c11)
            m.tri(p00, p11, p10, c00, c11, c10)
    return m


# ---------------------------------------------------------------- the set
def build_floor(cam_far=190.0):
    """one big quad -- per-pixel fog does the falloff, so no tessellation needed"""
    m = Mesh()
    R = float(cam_far)
    c_floor = np.array([0.020, 0.019, 0.024])
    m.quad([-R, 0, -R], [R, 0, -R], [R, 0, R], [-R, 0, R], c_floor)
    return m


def build_plinth(radius=0.42, height=0.070, y=0.0):
    m = Mesh()
    n = 40
    ang = np.linspace(0, TAU, n, endpoint=False)
    rings = [(radius * 1.00, y + 0.000), (radius * 1.015, y + 0.010),
             (radius * 1.015, y + height * 0.78), (radius * 0.985, y + height),
             (radius * 0.62, y + height * 1.0), (radius * 0.28, y + height * 1.0),
             (radius * 0.0, y + height * 1.0)]
    cols = [STONE_DK * 0.24, STONE * 0.46, STONE * 0.70, STONE * 0.94, STONE * 1.00, STONE * 1.00, STONE * 1.00]
    pts = []
    for (r, yy) in rings:
        pts.append([np.array([np.cos(a) * r, yy, np.sin(a) * r]) for a in ang])
    for k in range(len(rings) - 1):
        for i in range(n):
            j = (i + 1) % n
            nn = norm(np.array([np.cos(TAU * (i + 0.5) / n), 0.35, np.sin(TAU * (i + 0.5) / n)]))
            c0 = shade(cols[k], nn); c1 = shade(cols[k + 1], nn)
            if k == 0:
                c0 = shade(cols[0], np.array([0, -1, 0]))
            if k >= 3:      # deck: darken toward the rim for a soft falloff
                f0 = 1.30 - 0.62 * (rings[k][0] / radius) ** 1.5
                f1 = 1.30 - 0.62 * (rings[k + 1][0] / radius) ** 1.5
                c0 = shade(cols[k] * f0, np.array([0, 1, 0]))
                c1 = shade(cols[k + 1] * f1, np.array([0, 1, 0]))
            m.tri(pts[k][i], pts[k][j], pts[k + 1][j], c0, c0, c1)
            m.tri(pts[k][i], pts[k + 1][j], pts[k + 1][i], c0, c1, c1)
    return m


def build_backdrop(radius=8.6, y0=-2.5, y1=16.0, seg=26, a0=-2.3, a1=2.3):
    """segmented arc behind the subject, with glowing seams"""
    m = Mesh()
    ang = np.linspace(a0, a1, seg + 1)
    rows = [y0, 0.55, 1.35, 2.35, 3.6, 5.4, 8.0, 16.0]
    grid = [[np.array([np.sin(a) * radius, yy, -np.cos(a) * radius]) for a in ang] for yy in rows]
    for k in range(len(rows) - 1):
        for i in range(seg):
            nn = norm(np.array([np.sin(ang[i] + 0.05), 0.25, -np.cos(ang[i] + 0.05)]))
            base = np.array([0.020, 0.023, 0.037]) * (1.0 - 0.45 * k / (len(rows) - 1))
            col = shade(base, nn) * 0.9
            m.quad(grid[k][i], grid[k][i + 1], grid[k + 1][i + 1], grid[k + 1][i], col)
    return m


def build_light_shaft(cam, a, b, w0, w1, col, amt):
    """additive volumetric shaft: a camera-facing trapezoid"""
    m = Mesh()
    a = np.asarray(a, float); b = np.asarray(b, float)
    axis = norm(b - a)
    view = norm(cam.pos - (a + b) * 0.5)
    side = norm(np.cross(axis, view))
    cc = np.asarray(col) * amt
    m.quad(a - side * w0, a + side * w0, b + side * w1, b - side * w1, cc)
    return m
