"""
core.py -- software renderer for flat-stickmen-in-3d.

Design notes
------------
* Everything is a triangle soup with per-vertex colour (cheap cel shading).
* Characters are drawn part-by-part: each part is rendered into a small local
  window, then a constant-width *screen-space* ink outline is dilated around
  its silhouette and composited with the depth buffer. That reproduces the
  vector-art look (uniform ink weight, ink from a nearer limb overlapping a
  farther torso) which a 3D inverted-hull cannot do.
* Z-buffered, with near-plane clipping, fog, additive glows and a bloom /
  vignette / grain / split-tone grade chain.
"""
import numpy as np

TAU = np.pi * 2.0
INF = 1e9

# ---------------------------------------------------------------- palette
INK       = np.array([0.0203, 0.0122, 0.0132])   # #261D1E (linear) warm espresso
INK_SOFT  = np.array([0.0263, 0.0166, 0.0174])   # #2B2123
CREAM     = np.array([1.000, 1.000, 1.000])
CREAM_SH  = np.array([0.7272, 0.7123, 0.7766])   # #DEDCE4
CREAM_SH2 = np.array([0.6181, 0.5961, 0.6651])   # #CFCBD6


def c(hexs):
    """hex (#RRGGBB, sRGB) -> linear-light working colour"""
    hexs = hexs.lstrip('#')
    v = np.array([int(hexs[i:i + 2], 16) / 255.0 for i in (0, 2, 4)])
    return np.where(v <= 0.04045, v / 12.92, ((v + 0.055) / 1.055) ** 2.4)


def c8(r, g, b):
    return c('%02X%02X%02X' % (int(r), int(g), int(b)))


_SRGB_LUT = None


def srgb(rgb):
    global _SRGB_LUT
    if _SRGB_LUT is None:
        x = np.linspace(0.0, 1.0, 4096)
        _SRGB_LUT = np.where(x <= 0.0031308, x * 12.92, 1.055 * x ** (1 / 2.4) - 0.055)
    idx = (np.clip(rgb, 0.0, 1.0) * 4095.0).astype(np.int32)
    return _SRGB_LUT[idx]


def norm(v):
    v = np.asarray(v, float)
    return v / np.maximum(np.linalg.norm(v, axis=-1, keepdims=True), 1e-12)


def lerp(a, b, t):
    return a + (b - a) * t


def mixc(a, b, t):
    return a + (b - a) * np.clip(t, 0, 1)


def lambert(n, L, amb=0.34, wrap=0.35):
    n = norm(n) if np.ndim(n) else n
    d = float(np.dot(n, norm(L)))
    return amb + (1 - amb) * max(0.0, (d + wrap) / (1 + wrap))


# ---------------------------------------------------------------- easing
def ease_io(t):
    t = np.clip(t, 0.0, 1.0)
    return t * t * (3.0 - 2.0 * t)


def ease_out(t, p=3.0):
    t = np.clip(t, 0.0, 1.0)
    return 1.0 - (1.0 - t) ** p


def ease_in(t, p=3.0):
    t = np.clip(t, 0.0, 1.0)
    return t ** p


def smoothstep(a, b, x):
    t = np.clip((x - a) / max(b - a, 1e-9), 0.0, 1.0)
    return t * t * (3 - 2 * t)


def gravity_y(y0, v0, t, g=9.81):
    """true quadratic ballistics"""
    return y0 + v0 * t - 0.5 * g * t * t


# ---------------------------------------------------------------- camera
class Cam:
    def __init__(self, pos, target, up=(0, 1, 0), fov=38.0, w=1080, h=1920, roll=0.0):
        self.w, self.h = w, h
        self.pos = np.asarray(pos, float)
        fwd = norm(np.asarray(target, float) - self.pos)
        right = np.cross(fwd, np.asarray(up, float))
        if np.linalg.norm(right) < 1e-6:
            right = np.cross(fwd, np.array([0.0, 0.0, 1.0]))
        right = norm(right)
        upv = norm(np.cross(right, fwd))
        if roll:
            cr, sr = np.cos(roll), np.sin(roll)
            right, upv = right * cr + upv * sr, -right * sr + upv * cr
        self.f, self.r, self.u = fwd, right, upv
        self.focal = (h * 0.5) / np.tan(np.radians(fov) * 0.5)
        self.cx, self.cy = w * 0.5, h * 0.5

    def to_cam(self, P):
        d = np.asarray(P, float) - self.pos
        return np.stack([d @ self.r, d @ self.u, d @ self.f], axis=-1)

    def project(self, P):
        pc = self.to_cam(P)
        z = np.where(np.abs(pc[..., 2]) < 1e-6, 1e-6, pc[..., 2])
        return np.stack([self.cx + self.focal * pc[..., 0] / z,
                         self.cy - self.focal * pc[..., 1] / z], axis=-1), pc[..., 2]


# ---------------------------------------------------------------- mesh
class Mesh:
    def __init__(self):
        self.V = []
        self.C = []

    def __len__(self):
        return len(self.V)

    def tri(self, a, b, cc, ca, cb=None, c3=None):
        self.V.append(np.array([a, b, cc], float))
        cb = ca if cb is None else cb
        c3 = ca if c3 is None else c3
        self.C.append(np.array([ca, cb, c3], float))

    def quad(self, a, b, cc, d, col, col2=None):
        a, b, cc, d = (np.asarray(x, float) for x in (a, b, cc, d))
        if col2 is None:
            self.tri(a, b, cc, col); self.tri(a, cc, d, col)
        else:
            c0, c1, c2, c3 = col2
            self.tri(a, b, cc, col, c1, c2)
            self.tri(a, cc, d, col, c2, c3)

    def extend(self, other, xf=None):
        if xf is None:
            self.V.extend(other.V); self.C.extend(other.C)
        else:
            self.V.extend([xf(v) for v in other.V]); self.C.extend(other.C)
        return self

    def arrays(self):
        if not self.V:
            return np.zeros((0, 3, 3)), np.zeros((0, 3, 3))
        return np.array(self.V), np.array(self.C)

    def centroid(self):
        V, _ = self.arrays()
        return V.reshape(-1, 3).mean(axis=0) if len(V) else np.zeros(3)

    def bbox(self):
        V, _ = self.arrays()
        return V.reshape(-1, 3).min(axis=0), V.reshape(-1, 3).max(axis=0)

    def xf(self, fn):
        """translate/uniform-transform: fn may act on a whole (3,3) triangle"""
        self.V = [np.asarray(fn(v), float) for v in self.V]
        return self

    def mapverts(self, fn):
        """apply a point-wise transform to every vertex of every triangle"""
        self.V = [np.array([np.asarray(fn(v), float) for v in tri]) for tri in self.V]
        return self


# ---------------------------------------------------------------- primitives
def quad2(m, a, b, cc, d, col, col2=None):
    m.quad(a, b, cc, d, col, col2)


def cylinder(m, a, b, r0, r1, col, seg=20, cap=False, col_fn=None):
    a, b = np.asarray(a, float), np.asarray(b, float)
    ax = b - a
    L = np.linalg.norm(ax)
    if L < 1e-9:
        return m
    ax = ax / L
    ref = np.array([0.0, 1.0, 0.0]) if abs(ax[1]) < 0.9 else np.array([1.0, 0.0, 0.0])
    e1 = norm(np.cross(ax, ref)); e2 = np.cross(ax, e1)
    ang = np.linspace(0, TAU, seg, endpoint=False)
    dirs = np.outer(np.cos(ang), e1) + np.outer(np.sin(ang), e2)
    A = a + dirs * r0
    B = b + dirs * r1
    for i in range(seg):
        j = (i + 1) % seg
        c0 = c1 = col
        if col_fn:
            c0 = col_fn(norm(dirs[i])); c1 = col_fn(norm(dirs[j]))
        m.tri(A[i], A[j], B[j], c1, c1, c0)
        m.tri(A[i], B[j], B[i], c1, c0, c0)
    if cap:
        cc = col_fn(ax) if col_fn else col
        for i in range(seg):
            j = (i + 1) % seg
            m.tri(b, B[i], B[j], cc)
    return m


def disc(m, ctr, nrm, r, col, seg=32, col2=None):
    ctr = np.asarray(ctr, float); nrm = norm(nrm)
    ref = np.array([0.0, 1.0, 0.0]) if abs(nrm[1]) < 0.9 else np.array([1.0, 0.0, 0.0])
    e1 = norm(np.cross(nrm, ref)); e2 = np.cross(nrm, e1)
    ang = np.linspace(0, TAU, seg, endpoint=False)
    P = ctr + np.outer(np.cos(ang), e1) * r + np.outer(np.sin(ang), e2) * r
    for i in range(seg):
        j = (i + 1) % seg
        m.tri(ctr, P[i], P[j], col2 if col2 is not None else col)
    return m


def lathe(m, profile, seg=24, col_fn=None, col=None, base=(0, 0, 0), squash_y=1.0, squash_z=1.0):
    base = np.asarray(base, float)
    ang = np.linspace(0, TAU, seg, endpoint=False)
    cs, sn = np.cos(ang), np.sin(ang)
    rings = []
    for (r, y) in profile:
        rings.append(np.stack([base[0] + r * cs, np.full(seg, base[1] + y * squash_y),
                               base[2] + r * sn * squash_z], axis=-1))
    for k in range(len(profile) - 1):
        A, B = rings[k], rings[k + 1]
        ca = col_fn(profile[k][0], profile[k][1]) if col_fn else col
        cb = col_fn(profile[k + 1][0], profile[k + 1][1]) if col_fn else col
        for i in range(seg):
            j = (i + 1) % seg
            m.tri(A[i], A[j], B[j], ca, ca, cb)
            m.tri(A[i], B[j], B[i], ca, cb, cb)
    return m


def ellipsoid(m, ctr, radii, seg=26, rings=18, col_fn=None, col=None):
    ctr = np.asarray(ctr, float)
    rx, ry, rz = radii
    grid = []
    for iy in range(rings + 1):
        phi = np.pi * iy / rings
        sy, sr = np.cos(phi), np.sin(phi)
        row = [np.array([ctr[0] + rx * sr * np.cos(t), ctr[1] + ry * sy,
                         ctr[2] + rz * sr * np.sin(t)])
               for t in np.linspace(0, TAU, seg, endpoint=False)]
        grid.append(row)
    for iy in range(rings):
        for ix in range(seg):
            jx = (ix + 1) % seg
            a, b = grid[iy][ix], grid[iy][jx]
            cc, d = grid[iy + 1][jx], grid[iy + 1][ix]
            if col_fn:
                ca = col_fn(norm(a - ctr)); cb = col_fn(norm(b - ctr))
                cc_ = col_fn(norm(cc - ctr)); cd = col_fn(norm(d - ctr))
            else:
                ca = cb = cc_ = cd = col
            m.tri(a, b, cc, ca, cb, cc_)
            m.tri(a, cc, d, ca, cc_, cd)
    return m


def ribbon(m, a, b, wa, wb, col, cam, col2=None):
    """camera-facing tapered stroke: a hand-drawn vector line living in 3D"""
    a, b = np.asarray(a, float), np.asarray(b, float)
    axis = b - a
    L = np.linalg.norm(axis)
    if L < 1e-9:
        return m
    axis = axis / L
    view = norm(cam.pos - (a + b) * 0.5)
    side = np.cross(axis, view)
    if np.linalg.norm(side) < 1e-6:
        side = np.cross(axis, np.array([0.0, 0.0, 1.0]))
    side = norm(side)
    m.quad(a - side * wa, a + side * wa, b + side * wb, b - side * wb, col, col2)
    return m


def tube(m, pts, w, col, cam, taper=None):
    n = len(pts)
    for i in range(n - 1):
        t0 = 1.0 if taper is None else taper(i / max(n - 2, 1))
        t1 = 1.0 if taper is None else taper((i + 1) / max(n - 2, 1))
        ribbon(m, pts[i], pts[i + 1], w * t0, w * t1, col, cam)
    return m


def arrow(m, a, b, r, col, seg=14, hs=3.2, col_fn=None):
    a, b = np.asarray(a, float), np.asarray(b, float)
    ax = norm(b - a)
    hb = b - ax * (r * hs)
    cylinder(m, a, hb, r, r, col, seg=seg, col_fn=col_fn)
    cylinder(m, hb, b, r * hs, 0.002, col, seg=seg, col_fn=col_fn)
    return m


def sphere_pts(ctr, r, seg=12, rings=8):
    out = []
    for iy in range(rings + 1):
        phi = np.pi * iy / rings
        for ix in range(seg):
            t = TAU * ix / seg
            out.append(np.array([ctr[0] + r * np.sin(phi) * np.cos(t),
                                 ctr[1] + r * np.cos(phi),
                                 ctr[2] + r * np.sin(phi) * np.sin(t)]))
    return out


# ---------------------------------------------------------------- raster
def _sep_shift(a, r, fn, fill):
    """separable morphological filter (square kernel) on 2D array"""
    if r <= 0:
        return a
    p = np.pad(a, r, mode='constant', constant_values=fill)
    h, w = a.shape
    out = np.full_like(a, fill)
    for dy in range(0, 2 * r + 1):
        out = fn(out, p[dy:dy + h, r:r + w], out)
    tmp = np.full_like(a, fill)
    for dx in range(0, 2 * r + 1):
        tmp = fn(tmp, out[:, dx:dx + w], tmp)
    return tmp


def _mx(a, b, c):
    return np.maximum(a, b)


def _mn(a, b, c):
    return np.minimum(a, b)


def dilate(mask, r):
    if r <= 0:
        return mask
    a = mask.astype(np.uint8)
    p = np.pad(a, r, mode='constant')
    h, w = a.shape
    out = a.copy()
    for dy in range(0, 2 * r + 1):
        np.maximum(out, p[dy:dy + h, r:r + w], out=out)
    p = np.pad(out, ((0, 0), (r, r)), mode='constant')
    out2 = out.copy()
    for dx in range(0, 2 * r + 1):
        np.maximum(out2, p[:, dx:dx + w], out=out2)
    return out2.astype(bool)


def erode(mask, r):
    if r <= 0:
        return mask
    return ~dilate(~mask, r)


def minfilter_dep(dep, r, valid):
    """min-filter of a depth map, ignoring invalid pixels"""
    d = np.where(valid, dep, INF)
    p = np.pad(d, r, mode='constant', constant_values=INF)
    h, w = d.shape
    out = d.copy()
    for dy in range(0, 2 * r + 1):
        np.minimum(out, p[dy:dy + h, r:r + w], out=out)
    p = np.pad(out, ((0, 0), (r, r)), mode='constant', constant_values=INF)
    out2 = out.copy()
    for dx in range(0, 2 * r + 1):
        np.minimum(out2, p[:, dx:dx + w], out=out2)
    return out2


class Canvas:
    def __init__(self, w, h):
        self.w, self.h = w, h
        self.col = np.zeros((h, w, 3), np.float32)
        self.dep = np.full((h, w), INF)

    def clear(self, bg):
        self.col[:] = np.asarray(bg, np.float32)
        self.dep[:] = INF

    # ---- polygon pipeline: near-clip -> project -> screen-clip -> rasterise
    def _poly(self, cam, pc, cols, colbuf, depbuf, ox, oy, bias, blend, fog, fogcol, glow):
        near = 0.05
        P = [np.asarray(pc[i], float) for i in range(len(pc))]
        Cc = [np.asarray(cols[i], float) for i in range(len(pc))]
        # near plane clip in camera space (z >= near)
        out_p, out_c = [], []
        n = len(P)
        for i in range(n):
            j = (i + 1) % n
            zi, zj = P[i][2], P[j][2]
            ii, jj = zi >= near, zj >= near
            if ii:
                out_p.append(P[i]); out_c.append(Cc[i])
            if ii != jj:
                t = (near - zi) / (zj - zi)
                out_p.append(P[i] + (P[j] - P[i]) * t)
                out_c.append(Cc[i] + (Cc[j] - Cc[i]) * t)
        if len(out_p) < 3:
            return
        z = np.array([p[2] for p in out_p])
        x = cam.cx + cam.focal * np.array([p[0] for p in out_p]) / z
        y = cam.cy - cam.focal * np.array([p[1] for p in out_p]) / z
        # clip to window rect (window coords)
        bh, bw = depbuf.shape
        rect = [(1.0, 0.0, -(ox - 2)), (-1.0, 0.0, ox + bw + 2),
                (0.0, 1.0, -(oy - 2)), (0.0, -1.0, oy + bh + 2)]
        for (a, b, cval) in rect:
            if len(x) < 3:
                return
            xs, ys, zs, cs = [], [], [], []
            m = len(x)
            for i in range(m):
                j = (i + 1) % m
                di = a * x[i] + b * y[i] + cval
                dj = a * x[j] + b * y[j] + cval
                if di >= 0:
                    xs.append(x[i]); ys.append(y[i]); zs.append(z[i]); cs.append(out_c[i])
                if (di >= 0) != (dj >= 0):
                    t = di / (di - dj)
                    xs.append(x[i] + (x[j] - x[i]) * t)
                    ys.append(y[i] + (y[j] - y[i]) * t)
                    zs.append(z[i] + (z[j] - z[i]) * t)
                    cs.append(out_c[i] + (out_c[j] - out_c[i]) * t)
            x, y, z, out_c = (np.array(xs), np.array(ys), np.array(zs), cs)
        if len(x) < 3:
            return
        for k in range(1, len(x) - 1):
            self._raster_screen(np.array([x[0], x[k], x[k + 1]]),
                                np.array([y[0], y[k], y[k + 1]]),
                                np.array([z[0], z[k], z[k + 1]]),
                                [out_c[0], out_c[k], out_c[k + 1]],
                                colbuf, depbuf, ox, oy, bias, blend, fog, fogcol, glow)

    def _raster_screen(self, x, y, z, cols, colbuf, depbuf, ox, oy, bias, blend, fog, fogcol, glow):
        bh, bw = depbuf.shape
        x0 = int(max(np.floor(x.min()) - ox, 0)); x1 = int(min(np.ceil(x.max()) - ox, bw - 1))
        y0 = int(max(np.floor(y.min()) - oy, 0)); y1 = int(min(np.ceil(y.max()) - oy, bh - 1))
        if x1 < x0 or y1 < y0:
            return
        x = x - ox; y = y - oy
        d = (y[1] - y[2]) * (x[0] - x[2]) + (x[2] - x[1]) * (y[0] - y[2])
        if abs(d) < 1e-9:
            return
        X = np.arange(x0, x1 + 1)[None, :] + 0.5
        Y = np.arange(y0, y1 + 1)[:, None] + 0.5
        w0 = ((y[1] - y[2]) * (X - x[2]) + (x[2] - x[1]) * (Y - y[2])) / d
        w1 = ((y[2] - y[0]) * (X - x[2]) + (x[0] - x[2]) * (Y - y[2])) / d
        w2 = 1.0 - w0 - w1
        e = -1e-7
        inside = (w0 >= e) & (w1 >= e) & (w2 >= e)
        if not inside.any():
            return
        iz = np.maximum(w0 / z[0] + w1 / z[1] + w2 / z[2], 1e-12)
        depth = 1.0 / iz
        sub = depbuf[y0:y1 + 1, x0:x1 + 1]
        ok = inside & (depth < sub - bias)
        if not ok.any():
            return
        Cm = np.array([np.asarray(cc)[:3] for cc in cols])
        wp = np.stack([w0 / z[0], w1 / z[1], w2 / z[2]], -1) / iz[..., None]
        colv = wp[..., 0:1] * Cm[0] + wp[..., 1:2] * Cm[1] + wp[..., 2:3] * Cm[2]
        tgt = colbuf[y0:y1 + 1, x0:x1 + 1]
        if blend == 'add':
            tgt[ok] += colv[ok] * (1.0 + glow)
            return
        if fog is not None:
            f = np.clip((depth - fog[0]) / max(fog[1] - fog[0], 1e-6), 0, 1)
            f = ((f * f * (3 - 2 * f)) * fog[2])[..., None]
            fc = np.asarray(fogcol)
            if fc.ndim == 2:               # per-column background colour
                fc = fc[None, x0 + ox:x1 + ox + 1, :]
            colv = colv * (1 - f) + fc * f
        sub[ok] = depth[ok]
        tgt[ok] = colv[ok]

    # ---- full-canvas draw
    def draw(self, cam, mesh, bias=0.0, blend='over', fog=None, fogcol=None, glow=0.0):
        V, C = mesh.arrays()
        if len(V) == 0:
            return
        pc = cam.to_cam(V.reshape(-1, 3)).reshape(-1, 3, 3)
        for k in range(len(V)):
            self._poly(cam, pc[k], C[k], self.col, self.dep, 0, 0,
                           bias, blend, fog, fogcol, glow)

    # ---- localised part pass with screen-space ink outline
    def part(self, cam, mesh, ink=6, ink_col=INK, bias=0.0, fog=None, fogcol=None,
             glow=0.0, blend='over'):
        V, C = mesh.arrays()
        if len(V) == 0:
            return
        sx, sz = cam.project(V.reshape(-1, 3))
        sx = sx.reshape(-1, 3, 2)
        vis = (V.reshape(-1, 3, 3)[:, :, 2] * 0)  # placeholder
        pad = int(ink) + 3
        x0 = int(np.floor(sx[:, :, 0].min())) - pad
        x1 = int(np.ceil(sx[:, :, 0].max())) + pad
        y0 = int(np.floor(sx[:, :, 1].min())) - pad
        y1 = int(np.ceil(sx[:, :, 1].max())) + pad
        # clamp but keep offsets aligned
        x0 = max(x0, -pad); y0 = max(y0, -pad)
        x1 = min(x1, self.w + pad); y1 = min(y1, self.h + pad)
        if x1 <= x0 or y1 <= y0:
            return
        bw, bh = x1 - x0, y1 - y0
        if bw * bh > 6.0e6:
            return
        lc = np.zeros((bh, bw, 3), np.float32)
        ld = np.full((bh, bw), INF)
        pc = cam.to_cam(V.reshape(-1, 3)).reshape(-1, 3, 3)
        for k in range(len(V)):
            self._poly(cam, pc[k], C[k], lc, ld, x0, y0, bias, blend, fog, fogcol, glow)
        valid = ld < INF * 0.5
        if not valid.any():
            return
        if ink > 0:
            r = max(int(round(ink)), 1)
            dm = dilate(valid, r)
            ring = dm & ~valid
            if ring.any():
                dd = minfilter_dep(ld, r, valid)
                lc[ring] = ink_col
                ld[ring] = np.minimum(dd[ring], INF)
        # composite into main buffers
        cx0 = max(x0, 0); cy0 = max(y0, 0)
        cx1 = min(x1, self.w); cy1 = min(y1, self.h)
        if cx1 <= cx0 or cy1 <= cy0:
            return
        sl = (slice(cy0 - y0, cy1 - y0), slice(cx0 - x0, cx1 - x0))
        sub_d = self.dep[cy0:cy1, cx0:cx1]
        sub_c = self.col[cy0:cy1, cx0:cx1]
        ldd = ld[sl]; lcc = lc[sl]
        ok = ldd < sub_d
        sub_d[ok] = ldd[ok]
        sub_c[ok] = lcc[ok]

    # ---- soft ground contact shadow (screen space, floor only)
    def ground_shadow(self, cam, ctr, rad, strength=0.55, squash=0.34):
        p, z = cam.project(np.asarray(ctr, float))
        if z <= 0.05:
            return
        rx = cam.focal * rad / z
        ry = rx * squash
        x0 = int(max(p[0] - rx, 0)); x1 = int(min(p[0] + rx + 1, self.w))
        y0 = int(max(p[1] - ry, 0)); y1 = int(min(p[1] + ry + 1, self.h))
        if x1 <= x0 or y1 <= y0:
            return
        X = (np.arange(x0, x1) + 0.5 - p[0]) / max(rx, 1e-6)
        Y = (np.arange(y0, y1) + 0.5 - p[1]) / max(ry, 1e-6)
        d = (X[None, :] ** 2 + Y[:, None] ** 2)
        f = np.clip(1.0 - d, 0, 1) ** 1.7
        self.col[y0:y1, x0:x1] *= (1.0 - f[..., None] * strength).astype(np.float32)

    def glow(self, cx, cy, r, col, power=2.2, amt=1.0):
        x0 = int(max(cx - r, 0)); x1 = int(min(cx + r + 1, self.w))
        y0 = int(max(cy - r, 0)); y1 = int(min(cy + r + 1, self.h))
        if x1 <= x0 or y1 <= y0:
            return
        X = (np.arange(x0, x1) + 0.5 - cx)[None, :]
        Y = (np.arange(y0, y1) + 0.5 - cy)[:, None]
        d = np.sqrt(X * X + Y * Y) / r
        f = np.clip(1.0 - d, 0, 1) ** power
        self.col[y0:y1, x0:x1] += (f[..., None] * np.asarray(col) * amt).astype(np.float32)

    def dot(self, cx, cy, r, col, amt=1.0, hard=0.0):
        x0 = int(max(cx - r, 0)); x1 = int(min(cx + r + 1, self.w))
        y0 = int(max(cy - r, 0)); y1 = int(min(cy + r + 1, self.h))
        if x1 <= x0 or y1 <= y0:
            return
        X = (np.arange(x0, x1) + 0.5 - cx)[None, :]
        Y = (np.arange(y0, y1) + 0.5 - cy)[:, None]
        d = np.sqrt(X * X + Y * Y) / max(r, 1e-6)
        f = np.clip((1.0 - d) / max(1 - hard, 1e-3), 0, 1)
        self.col[y0:y1, x0:x1] += (f[..., None] * np.asarray(col) * amt).astype(np.float32)


# ---------------------------------------------------------------- post
def _gauss1d(img, sigma, axis):
    if sigma <= 0.4:
        return img
    rad = max(1, int(sigma * 2.6))
    k = np.exp(-0.5 * (np.arange(-rad, rad + 1) / sigma) ** 2)
    k /= k.sum()
    pad = [(0, 0)] * img.ndim
    pad[axis] = (rad, rad)
    p = np.pad(img, pad, mode='edge')
    out = np.zeros_like(img)
    n = img.shape[axis]
    for i, wgt in enumerate(k):
        sl = [slice(None)] * img.ndim
        sl[axis] = slice(i, i + n)
        out += p[tuple(sl)] * wgt
    return out


def blur(img, sigma):
    return _gauss1d(_gauss1d(img, sigma, 0), sigma, 1)


def resize(img, w, h):
    sh, sw = img.shape[:2]
    ys = np.clip((np.arange(h) + 0.5) * sh / h - 0.5, 0, sh - 1)
    xs = np.clip((np.arange(w) + 0.5) * sw / w - 0.5, 0, sw - 1)
    y0 = np.floor(ys).astype(int); x0 = np.floor(xs).astype(int)
    y1 = np.minimum(y0 + 1, sh - 1); x1 = np.minimum(x0 + 1, sw - 1)
    fy = (ys - y0)[:, None, None]; fx = (xs - x0)[None, :, None]
    a = img[y0][:, x0] * (1 - fx) + img[y0][:, x1] * fx
    b = img[y1][:, x0] * (1 - fx) + img[y1][:, x1] * fx
    return a * (1 - fy) + b * fy


def bloom(img, thresh=1.38, strength=0.62, ds=4):
    """multi-lobe bloom on a cheap pyramid (fast: ~0.1s at 1080x1920)"""
    h, w = img.shape[:2]
    lum = img.max(axis=2, keepdims=True)
    bright = img * np.clip((lum - thresh) / 0.32, 0, 1)
    w4, h4 = max(w // 4, 2), max(h // 4, 2)
    w8, h8 = max(w // 8, 2), max(h // 8, 2)
    w16, h16 = max(w // 16, 2), max(h // 16, 2)
    sm = resize(bright, w4, h4)
    b1 = blur(sm, 2.0)
    sm8 = resize(sm, w8, h8)
    b2 = blur(sm8, 3.6)
    sm16 = resize(sm8, w16, h16)
    b3 = blur(sm16, 4.5)
    acc = b2 + resize(b3, w8, h8) * 0.85
    acc = b1 + resize(acc, w4, h4) * 0.95
    return img + resize(acc, w, h) * strength


def vignette(img, amt=0.36, power=2.0):
    h, w = img.shape[:2]
    yy = (np.arange(h) + 0.5) / h * 2 - 1
    xx = (np.arange(w) + 0.5) / w * 2 - 1
    r = np.sqrt((xx[None, :] * 0.80) ** 2 + (yy[:, None] * 0.98) ** 2)
    v = np.clip(1.0 - amt * np.clip(r, 0, 1.5) ** power, 0, 1)
    return img * v[..., None].astype(np.float32)


_rng = np.random.default_rng(11)
_NOISE = None


def grain(img, amt=0.011):
    global _NOISE
    h, w = img.shape[:2]
    if _NOISE is None or _NOISE.shape[0] < h + 8 or _NOISE.shape[1] < w + 8:
        _NOISE = _rng.normal(0, 1, (2400, 1400, 1)).astype(np.float32)
    oy = int(_rng.integers(0, max(_NOISE.shape[0] - h - 1, 1)))
    ox = int(_rng.integers(0, max(_NOISE.shape[1] - w - 1, 1)))
    n = _NOISE[oy:oy + h, ox:ox + w]
    return img + n * amt


def grade(img, mode='cinematic'):
    if mode == 'off':
        return img
    if mode == 'log':
        return np.clip(img * 0.86 + 0.055, 0, 1)
    lum = (img @ np.array([0.2126, 0.7152, 0.0722], np.float32))[..., None]
    img = img + np.array([0.030, 0.044, 0.070], np.float32) * (1 - np.clip(lum * 2.4, 0, 1))
    img = img + np.array([0.042, 0.024, 0.004], np.float32) * np.clip(lum * 2.4 - 1.15, 0, 1)
    return (img - 0.5) * 1.085 + 0.5


def to_u8(img):
    return (np.clip(srgb(img), 0, 1) * 255 + 0.5).astype(np.uint8)


def downscale(img, f):
    if f <= 1:
        return img
    h, w = img.shape[:2]
    h2, w2 = h // f, w // f
    return img[:h2 * f, :w2 * f].reshape(h2, f, w2, f, -1).mean(axis=(1, 3))
