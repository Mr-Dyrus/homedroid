"""
scene.py -- "why a spinning top stays upright" (15s vertical comp).

Shots follow the spec's beat structure compressed for a 15s demo:
  hook -> "You see," -> rule/gravity -> the refusal -> mechanism -> payoff
"""
import numpy as np
from core import (Canvas, Cam, Mesh, c, norm, mixc, disc, ribbon, arrow, cylinder,
                  tube, ellipsoid, ease_io, ease_out, ease_in, smoothstep, lerp,
                  bloom, vignette, grade, grain, to_u8, INK, TAU, gravity_y)
import world
import character as CH

FPS = 30
DUR = 15.0
NF = int(round(DUR * FPS))

PLINTH_H = 0.068
TOP_Y = PLINTH_H

# ---- global motion state
SPIN_RPS = 5.2


def ground_tilt(t):
    """axis tilt: nearly upright, then it leans as it slows"""
    k = smoothstep(6.6, 9.6, t)
    return 0.045 + 0.255 * k


def precess_az(t):
    """the lean direction slowly sweeps around (true precession, slow)"""
    k = smoothstep(7.0, 10.0, t)
    return 1.15 + 0.42 * (t - 7.0) * k * 1.55 + 0.06 * t


SHOTS = [
    dict(name='hook',   a=0.00,  b=2.40),
    dict(name='see',    a=2.40,  b=4.70),
    dict(name='grav',   a=4.70,  b=7.00),
    dict(name='tilt',   a=7.00,  b=9.30),
    dict(name='mech',   a=9.30,  b=12.20),
    dict(name='payoff', a=12.20, b=15.00),
]


def shot_at(t):
    for s in SHOTS:
        if t < s['b']:
            return s
    return SHOTS[-1]


# ---------------------------------------------------------------- cameras
def camera(t, W, H):
    s = shot_at(t)
    u = float(np.clip((t - s['a']) / (s['b'] - s['a']), 0, 1))
    e = ease_io(u)
    n = s['name']
    if n == 'hook':
        p = lerp(np.array([0.86, 0.47, 1.86]), np.array([0.66, 0.43, 1.52]), e)
        tgt = lerp(np.array([0.02, 0.30, 0.0]), np.array([0.01, 0.29, 0.0]), e)
        fov = 31.0 - 1.2 * e
        return Cam(p, tgt, fov=fov, w=W, h=H)
    if n == 'see':
        p = lerp(np.array([-0.62, 1.20, 3.85]), np.array([-0.50, 1.12, 3.52]), e)
        tgt = np.array([-0.46, 0.70, -0.62])
        return Cam(p, tgt, fov=42.0, w=W, h=H)
    if n == 'grav':
        p = lerp(np.array([2.55, 0.86, 2.05]), np.array([2.24, 0.80, 1.80]), e)
        tgt = np.array([0.0, 0.46, 0.0])
        return Cam(p, tgt, fov=30.0, w=W, h=H)
    if n == 'tilt':
        p = lerp(np.array([2.20, 0.82, 1.72]), np.array([1.96, 0.78, 1.52]), e)
        tgt = np.array([0.0, 0.44, 0.0])
        return Cam(p, tgt, fov=30.0, w=W, h=H)
    if n == 'mech':
        ph = 0.55 - 0.70 * e
        rad = 2.30 - 0.18 * e
        p = np.array([np.cos(ph) * rad * 1.15, 1.18 - 0.10 * e, np.sin(ph) * rad])
        tgt = np.array([0.0, 0.34, 0.0])
        return Cam(p, tgt, fov=32.0, w=W, h=H)
    # payoff: pull back and reveal the little guy watching it
    e2 = ease_out(u, 2.0)
    p = lerp(np.array([-0.34, 1.06, 3.10]), np.array([-0.50, 1.32, 4.30]), e2)
    tgt = lerp(np.array([-0.14, 0.56, 0.0]), np.array([-0.26, 0.74, -0.30]), e2)
    return Cam(p, tgt, fov=42.0, w=W, h=H)


# ---------------------------------------------------------------- overlays
ACCENT = c('#FFC65C')
COOL = c('#7FD8FF')


def draw_gravity(cv, cam, top_origin, amount=1.0, dash_phase=0.0):
    """vertical dashed plumb line + heavy arrow through the centre of mass"""
    if amount <= 0.01:
        return
    y0 = top_origin[1] + 0.78
    y1 = top_origin[1] + 0.26
    n = 9
    for i in range(n):
        a = i / n
        if (a * n + dash_phase) % 1.0 > 0.55:
            continue
        ya = lerp(y0, y1, a)
        yb = lerp(y0, y1, a + 1.0 / n * 0.55)
        r = ribbon(Mesh(), [top_origin[0], ya, top_origin[2]],
                   [top_origin[0], yb, top_origin[2]], 0.0026, 0.0026, ACCENT * 0.55, cam)
        cv.draw(cam, r, blend='add')
    m = Mesh()
    yb_ = y1 - 0.02
    arrow(m, np.array([top_origin[0], lerp(y0, y1, 1 - amount), top_origin[2]]),
          np.array([top_origin[0], yb_, top_origin[2]]), 0.0042, ACCENT * 0.62, seg=14,
          col_fn=lambda n: ACCENT * 0.62)
    cv.draw(cam, m, blend='add')


def draw_axis(cv, cam, origin, tilt, az, length=0.78, col=COOL, amt=1.0, dash=True):
    if amt <= 0.01:
        return
    ca, sa = np.cos(tilt), np.sin(tilt)
    ax = np.array([sa * np.cos(az), ca, sa * np.sin(az)])
    m = Mesh()
    a = np.asarray(origin, float) - ax * (length * 0.12)
    b = np.asarray(origin, float) + ax * length
    n = 10
    for i in range(n):
        if dash and (i % 2):
            continue
        p0 = a + (b - a) * (i / n)
        p1 = a + (b - a) * ((i + 0.62) / n)
        ribbon(m, p0, p1, 0.0024, 0.0024, np.asarray(col) * amt * 0.62, cam)
    cv.draw(cam, m, blend='add')


def draw_precession_cone(cv, cam, apex, axis_len, tilt, az, amt=1.0, trail=1.0):
    """the cone the axis sweeps out, apexed at the tip, plus a glowing tip trail"""
    apex = np.asarray(apex, float)
    if amt <= 0.01:
        return
    ca, sa = np.cos(tilt), np.sin(tilt)

    def dirv(a):
        return np.array([sa * np.cos(a), ca, sa * np.sin(a)])

    # swept cone ribs
    m = Mesh()
    for k in range(8):
        aa = az + TAU * k / 8
        ax = dirv(aa)
        ribbon(m, apex + ax * 0.075, apex + ax * axis_len,
               0.0017, 0.0026, COOL * 0.24 * amt, cam)
    # faint cone surface so it reads as a volume, not spikes
    n = 24
    for k in range(n):
        a0 = az + TAU * k / n
        a1 = az + TAU * (k + 1) / n
        d0, d1 = dirv(a0), dirv(a1)
        m.tri(apex + d0 * 0.09, apex + d1 * 0.09, apex + d1 * axis_len,
              COOL * 0.026 * amt)
        m.tri(apex + d0 * 0.09, apex + d1 * axis_len, apex + d0 * axis_len,
              COOL * 0.026 * amt)
    cv.draw(cam, m, blend='add')

    # the circle the axis tip traces, drawn as a dashed path on its plane
    rr = float(np.sin(tilt) * axis_len)
    cy = float(apex[1] + np.cos(tilt) * axis_len)
    n = 46
    for i in range(n):
        if i % 2:
            continue
        a0 = TAU * i / n + az
        a1 = TAU * (i + 1) / n + az
        ribbon(m, [apex[0] + np.cos(a0) * rr, cy, apex[2] + np.sin(a0) * rr],
               [apex[0] + np.cos(a1) * rr, cy, apex[2] + np.sin(a1) * rr],
               0.0024, 0.0024, ACCENT * 0.34 * amt, cam)

    # the trail the axis tip leaves behind
    if trail > 0.02:
        m = Mesh()
        steps = 40
        pts = [apex + dirv(az - trail * 2.4 + 2.4 * (i / steps)) * axis_len
               for i in range(steps + 1)]
        for i in range(steps):
            f = (i / steps) ** 1.5
            ribbon(m, pts[i], pts[i + 1], 0.0028 + 0.0052 * f, 0.0028 + 0.0052 * f,
                   ACCENT * (0.08 + 1.25 * f) * amt, cam)
        cv.draw(cam, m, blend='add')
        # bright head of the trail
        p, z = cam.project(pts[-1])
        if z > 0.1:
            cv.dot(p[0], p[1], cam.focal * 0.016 / z, ACCENT * 0.9 * amt, amt=1.0)


def draw_rings(cv, cam, origin, amt=1.0, phase=0.0, r=0.95):
    """ambient tech rings on the plinth top"""
    if amt <= 0.01:
        return
    m = Mesh()
    for k, rr in enumerate((0.58, 0.80, 0.96)):
        n = 64
        for i in range(n):
            if i % 3 == 0:
                continue
            a0 = TAU * i / n + phase * (0.12 + 0.05 * k)
            a1 = TAU * (i + 1) / n + phase * (0.12 + 0.05 * k)
            col = (COOL if k != 1 else ACCENT) * (0.075 * amt)
            ribbon(m, [np.cos(a0) * rr * r + origin[0], origin[1] + 0.002, np.sin(a0) * rr * r + origin[2]],
                   [np.cos(a1) * rr * r + origin[0], origin[1] + 0.002, np.sin(a1) * rr * r + origin[2]],
                   0.0028, 0.0028, col, cam)
    cv.draw(cam, m, blend='add')


# ---------------------------------------------------------------- the guy
def guy_pose(t, name):
    """return (pose, origin, height, yaw)"""
    H = 1.80
    if name == 'see':
        k = smoothstep(2.40, 3.25, t)
        lean = 0.55 * k
        origin = np.array([-0.90, 0.0, -1.46])
        pose = CH.Pose(
            head_tilt=-0.04, head_yaw=0.16 * k, look=(0.30, -0.06),
            lean=lean,
            la=dict(tip=(0.40 * k - 0.02, 0.50 + 0.10 * k), pole=(0.9, 0.35)),
            ra=dict(tip=(-0.20, 0.40), pole=(-0.5, -0.2)),
            ll=dict(foot=(0.13, 0.0), pole=(0.3, 1.0)),
            rl=dict(foot=(-0.15, 0.0), pole=(-0.3, 1.0)),
            mouth=0.35, brow=0.15)
        return pose, origin, H, 0.30
    if name == 'payoff':
        k = smoothstep(12.2, 13.2, t)
        origin = np.array([-0.86, 0.0, -0.50])
        pose = CH.Pose(
            head_tilt=0.05, head_yaw=-0.10 + 0.10 * k, look=(0.34, -0.02),
            lean=0.10,
            la=dict(tip=(0.27, 0.42), pole=(0.7, 0.1)),
            ra=dict(tip=(-0.25, 0.44 - 0.06 * k), pole=(-0.7, 0.1)),
            ll=dict(foot=(0.12, 0.0), pole=(0.3, 1.0)),
            rl=dict(foot=(-0.14, 0.0), pole=(-0.3, 1.0)),
            mouth=0.30 + 0.45 * k, brow=0.35)
        return pose, origin, H, 0.34
    # generic watcher for the diagram shots
    origin = np.array([-1.05, 0.0, -1.30])
    pose = CH.Pose(look=(0.4, 0), mouth=0.25)
    return pose, origin, H, 0.42


# ---------------------------------------------------------------- frame
def render(t, W, H, top_amt=1.0):
    cam = camera(t, W, H)
    cv = Canvas(W, H)
    bgimg = world.background(H, W)
    cv.clear(bgimg)
    fogcol = bgimg[int(H * 0.27)].mean(axis=0)

    # --- floor + plinth
    cv.draw(cam, world.build_floor(cam_far=190.0), fog=(9.0, 40.0, 1.0), fogcol=fogcol)
    # warm pool of light where the plinth meets the floor
    p, z = cam.project(np.array([0, 0.0, 0]))
    if z > 0.05:
        rr = cam.focal * 1.9 / z
        cv.glow(p[0], p[1] + rr * 0.04, rr * 0.7, np.array([0.055, 0.040, 0.024]), power=2.4, amt=1.0)

    s = shot_at(t)
    dim = 0.72 if s['name'] in ('grav', 'tilt', 'mech') else 1.0

    cv.draw(cam, world.build_plinth())

    # --- hero prop
    tilt = ground_tilt(t)
    az = precess_az(t)
    spin = TAU * SPIN_RPS * t
    top = world.build_top(origin=(0, TOP_Y, 0), tilt=tilt, azimuth=az, spin=spin,
                          sweep=0.85, eye=cam.pos)
    cv.draw(cam, top)
    cv.draw(cam, world.top_smear((0, TOP_Y, 0), tilt, az, amt=0.55), blend='add')

    # contact shadow + a soft bounce light
    cv.ground_shadow(cam, (0.0, PLINTH_H + 0.001, 0.0), 0.30 + tilt * 0.55, 0.55, 0.30)
    p2, z2 = cam.project(np.array([0, TOP_Y + 0.24, 0]))
    if z2 > 0.05:
        cv.glow(p2[0], p2[1], cam.focal * 0.26 / z2, np.array([0.12, 0.085, 0.19]), power=2.4, amt=0.9)


    # --- diagrams
    nm = s['name']
    if nm == 'grav':
        k = smoothstep(5.0, 6.3, t)
        draw_gravity(cv, cam, np.array([0, TOP_Y, 0]), amount=k, dash_phase=t * 2.0)
        draw_axis(cv, cam, np.array([0, TOP_Y, 0]), tilt * 0.4, az, 0.58, COOL, 0.32 * k)
    if nm == 'tilt':
        k = smoothstep(7.1, 8.0, t)
        draw_axis(cv, cam, np.array([0, TOP_Y, 0]), tilt, az, 0.60, COOL, 0.9)
        # torque arrow: a sideways nudge at the top of the axis
        if k > 0.02:
            ca, sa = np.cos(tilt), np.sin(tilt)
            ax = np.array([sa * np.cos(az), ca, sa * np.sin(az)])
            side = norm(np.cross(ax, np.array([0, 1, 0.0])))
            if np.linalg.norm(side) < 1e-4:
                side = np.array([1.0, 0, 0])
            base = np.array([0, TOP_Y, 0]) + ax * 0.40
            m = Mesh()
            arrow(m, base, base + side * 0.26 * k, 0.0044, ACCENT * 0.8, seg=12)
            cv.draw(cam, m, blend='add')
            draw_gravity(cv, cam, np.array([0, TOP_Y, 0]), amount=0.55, dash_phase=t * 2.0)
    if nm == 'mech':
        k = smoothstep(9.4, 10.6, t)
        kk = smoothstep(10.4, 11.9, t)
        draw_precession_cone(cv, cam, np.array([0, TOP_Y, 0]), 0.42, tilt, az,
                             amt=0.95, trail=kk)
        draw_axis(cv, cam, np.array([0, TOP_Y, 0]), tilt, az, 0.58, COOL, 0.95)
        draw_gravity(cv, cam, np.array([0, TOP_Y, 0]), amount=0.35, dash_phase=t * 2.0)

    # --- volumetric shafts
    for (ax_, az_, w0, w1, amt) in ((-1.5, -2.2, 0.05, 0.30, 0.026),
                                    (1.7, -2.6, 0.04, 0.22, 0.016)):
        shaft = world.build_light_shaft(cam, (ax_, 3.2, az_), (0.16 * np.sign(ax_), 0.05, -0.35),
                                        w0, w1, np.array([0.52, 0.66, 1.0]), amt * dim)
        cv.draw(cam, shaft, blend='add')

    # --- dust motes (screen-space additive)
    rng = np.random.default_rng(3)
    for i in range(46):
        ph = rng.random(3)
        wx = (ph[0] - 0.5) * 3.4
        wy = 0.25 + ph[1] * 2.3 + 0.05 * np.sin(t * 0.9 + ph[2] * 6.2)
        wz = (ph[2] - 0.5) * 2.6
        pp, zz = cam.project(np.array([wx, wy, wz]))
        if zz < 0.2:
            continue
        r = cam.focal * 0.006 / zz
        tw = 0.5 + 0.5 * np.sin(t * 3.1 + i * 1.7)
        cv.dot(pp[0], pp[1], max(r, 0.9), np.array([0.5, 0.56, 0.75]) * (0.35 + 0.5 * tw), amt=1.0)

    # --- character
    pose, origin, hgt, yaw = guy_pose(t, nm)
    if nm in ('see', 'payoff'):
        cv.ground_shadow(cam, origin + np.array([0, 0.002, 0]), 0.55, 0.62, 0.30)
        parts = CH.build(cam, pose, CH.Look(), origin=origin, height=hgt, yaw=yaw,
                         ink_px=(6, 5, 4))
        for m, ink in parts:
            cv.part(cam, m, ink=ink)

    # --- frame-out
    img = cv.col.copy()
    return img


def post(img, mode='cinematic'):
    img = bloom(img, thresh=1.58, strength=0.46)
    img = vignette(img, amt=0.46)
    img = grade(img, mode)
    img = grain(img, 0.0080)
    return to_u8(img)
