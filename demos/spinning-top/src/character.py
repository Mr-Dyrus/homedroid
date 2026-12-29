"""
character.py -- flat 2D vector stickmen living on 3D planes.

Proportions follow the flat-stickmen-in-3d spec:
  1 : 1 : 1.03  (head : torso : legs)
  head 1.15-1.20 w:h, 1.25-1.35x torso width
  oblate oval head, warm cream fill, cel radial shade, espresso ink outline
"""
import numpy as np
from core import (Mesh, c, mixc, norm, ribbon, tube, ellipsoid, lathe, disc,
                  INK, CREAM, CREAM_SH, CREAM_SH2, TAU)

# ---- unit-height landmarks (feet at y=0, crown at y~1.0)
HIP_Y      = 0.340
SHOULDER_Y = 0.628
HEAD_CY    = 0.838
HEAD_RY    = 0.163
HEAD_RX    = 0.181          # 1.17 w:h
TORSO_TOP  = 0.694
TORSO_BOT  = 0.328
TORSO_R    = 0.149          # head width / torso width = 1.28
LEG_W      = 0.0295
ARM_W      = 0.0255
THIGH      = 0.181
SHIN       = 0.170
UPPER      = 0.148
FORE       = 0.142


def ik2(root, target, l1, l2, pole):
    root = np.asarray(root, float); target = np.asarray(target, float)
    d = target - root
    L = np.linalg.norm(d)
    L = float(np.clip(L, abs(l1 - l2) + 1e-4, l1 + l2 - 1e-4))
    dn = d / max(np.linalg.norm(d), 1e-9)
    cos_a = (l1 * l1 + L * L - l2 * l2) / (2 * l1 * L)
    a = np.arccos(np.clip(cos_a, -1, 1))
    pole = np.asarray(pole, float)
    perp = pole - dn * np.dot(pole, dn)
    if np.linalg.norm(perp) < 1e-6:
        perp = np.cross(dn, np.array([0.0, 0.0, 1.0]))
    perp = norm(perp)
    mid = root + (dn * np.cos(a) + perp * np.sin(a)) * l1
    end = root + dn * L
    return mid, end


def head_shade(n):
    """cel radial: white centre -> #DEDCE4 -> #CFCBD6 toward the lower-left edge"""
    k = 0.44 - 0.66 * n[1] - 0.34 * n[0] - 0.10 * n[2]
    k = np.clip(k, 0.0, 1.0)
    col = mixc(CREAM, CREAM_SH, np.clip(k * 1.7, 0, 1))
    return mixc(col, CREAM_SH2, np.clip((k - 0.55) * 2.2, 0, 1))


class Look:
    """costume / colour config"""
    def __init__(self, suit='#D2892C', suit_dark='#B26F1E', trim='#F2E4C8',
                 skin=None, pants=None, boots='#2A2124', accent='#6E4FA8'):
        self.suit = c(suit)
        self.suit_dark = c(suit_dark)
        self.trim = c(trim)
        self.pants = c(pants) if pants else c(suit)
        self.boots = c(boots)
        self.accent = c(accent)


class Pose:
    def __init__(self, head_tilt=0.0, head_yaw=0.0, look=(0.0, 0.0),
                 la=None, ra=None, ll=None, rl=None, lean=0.0, squash=1.0,
                 blink=0.0, mouth=1.0, brow=0.0):
        self.head_tilt = head_tilt      # radians, roll in the char plane
        self.head_yaw = head_yaw        # radians, rotate about Y
        self.look = look                # pupil offset (-1..1, -1..1)
        self.la = la or dict(tip=(0.30, 0.42), pole=(0.6, 0.2))
        self.ra = ra or dict(tip=(-0.30, 0.42), pole=(-0.6, 0.2))
        self.ll = ll or dict(foot=(0.115, 0.0), pole=(0.2, 1.0))
        self.rl = rl or dict(foot=(-0.115, 0.0), pole=(-0.2, 1.0))
        self.lean = lean
        self.squash = squash
        self.blink = blink
        self.mouth = mouth
        self.brow = brow


def build(cam, pose, look, origin=(0, 0, 0), height=1.0, yaw=0.0, ink_px=(7, 5, 4)):
    """
    Returns list of (Mesh, ink_px) in back-to-front draw order.
    Local space: feet y=0, crown y~1, faces +z; then scaled, yawed and placed.
    All geometry is emitted in WORLD space so camera-facing strokes billboard
    correctly wherever the character stands.
    """
    O = np.asarray(origin, float)
    S = float(height)
    cy, sy = np.cos(yaw), np.sin(yaw)
    lean = pose.lean

    def P(local):
        x, y, z = np.asarray(local, float)
        return O + np.array([(x * cy + z * sy) * S, y * S, (-x * sy + z * cy) * S])

    def leanp(p):
        p = np.asarray(p, float).copy()
        t = np.clip((p[1] - HIP_Y) / 0.36, -0.4, 1.4)
        p[0] += lean * t * 0.11
        return p

    def PL(p):
        return P(leanp(p))

    parts = []

    # ------------------------------------------------ legs (behind torso)
    leg_mesh, foot_mesh = Mesh(), Mesh()
    for key, sx in ((pose.ll, 1.0), (pose.rl, -1.0)):
        hip = leanp(np.array([sx * 0.062, HIP_Y, 0.012]))
        tgt = np.array([key['foot'][0], key['foot'][1] + 0.040, 0.045])
        knee, ankle = ik2(hip, tgt, THIGH, SHIN,
                          np.array([key['pole'][0] * sx, key['pole'][1], 0.30]))
        tube(leg_mesh, [P(hip), P(knee), P(ankle)], LEG_W * S, look.pants, cam,
             taper=lambda t: 1.0 - 0.16 * t)
        b = Mesh()
        ellipsoid(b, [0, 0, 0], np.array([0.052, 0.030, 0.075]) * S, seg=13, rings=9,
                  col=look.boots)
        b.xf(lambda v, a=P(ankle): v + a + np.array([0, 0.006, 0.018]) * S)
        foot_mesh.extend(b)
    leg_mesh.extend(foot_mesh)
    parts.append((leg_mesh, ink_px[1]))

    # ------------------------------------------------ arms (behind torso)
    arm_mesh, hand_mesh = Mesh(), Mesh()
    for key, sx in ((pose.la, 1.0), (pose.ra, -1.0)):
        sh = leanp(np.array([sx * 0.128, SHOULDER_Y - 0.012, 0.0]))
        tip = np.array([sx * abs(key['tip'][0]), key['tip'][1], key.get('z', 0.02)])
        elbow, hand = ik2(sh, tip, UPPER, FORE,
                          np.array([key['pole'][0] * sx, key['pole'][1], 0.45]))
        tube(arm_mesh, [P(sh), P(elbow)], ARM_W * S, look.suit, cam,
             taper=lambda t: 1.0 - 0.10 * t)
        tube(arm_mesh, [P(elbow), P(hand)], ARM_W * 0.88 * S, look.suit, cam)
        d = Mesh()
        ellipsoid(d, [0, 0, 0], np.array([0.036, 0.036, 0.030]) * S, seg=11, rings=8,
                  col=CREAM_SH)
        d.xf(lambda v, a=P(hand): v + a)
        hand_mesh.extend(d)
    arm_mesh.extend(hand_mesh)
    parts.append((arm_mesh, ink_px[1]))

    # ------------------------------------------------ torso
    torso = Mesh()
    prof = [(0.020, 0.000), (0.106, 0.026), (0.142, 0.102), (TORSO_R, 0.196),
            (0.140, 0.276), (0.108, 0.336), (0.032, 0.366)]

    def torso_col(r, y):
        k = 0.55 + 0.45 * np.clip((y - 0.02) / 0.30, 0, 1)
        return mixc(look.suit_dark, look.suit, k)

    lathe(torso, prof, seg=22, col_fn=torso_col, base=(0.0, TORSO_BOT, 0.0), squash_z=0.80)
    torso.mapverts(PL)
    deco = Mesh()
    for sx in (-1, 1):
        ribbon(deco, PL([sx * 0.010, TORSO_TOP - 0.022, 0.104]),
               PL([sx * 0.072, TORSO_TOP - 0.062, 0.092]),
               0.0088 * S, 0.0082 * S, look.trim, cam)
    disc(deco, PL([0.078, TORSO_TOP - 0.120, 0.104]),
         norm(P([0.078, TORSO_TOP - 0.120, 1.0]) - P([0.078, TORSO_TOP - 0.120, 0.0])),
         0.024 * S, look.accent, seg=14)
    torso.extend(deco)
    parts.append((torso, ink_px[0]))

    # ------------------------------------------------ head
    head = Mesh()
    hc_raw = np.array([lean * 0.058, HEAD_CY, 0.0])
    hc = leanp(hc_raw)
    head_c = P(hc)
    ellipsoid(head, head_c, np.array([HEAD_RX, HEAD_RY, HEAD_RX * 0.96]) * S,
              seg=30, rings=22, col_fn=head_shade)
    for sx in (-1, 1):
        eaves = P(hc + np.array([sx * HEAD_RX * 0.88, -0.006, -0.030]))
        ellipsoid(head, eaves, np.array([0.030, 0.040, 0.034]) * S, seg=9, rings=7,
                  col=CREAM_SH)

    # ---- face decals seated on the head surface
    tilt = pose.head_tilt
    RZ = HEAD_RX * 0.96
    ct, st = np.cos(tilt), np.sin(tilt)

    def fp(u, v, dz=0.0):
        uu = u * np.cos(pose.head_yaw)
        k = 1.0 - (uu / HEAD_RX) ** 2 - (v / HEAD_RY) ** 2
        z = RZ * np.sqrt(max(k, 0.0)) + dz
        local = hc + np.array([uu * ct - v * st, uu * st + v * ct, z])
        return P(local)

    ex, ey = 0.073, 0.014
    face = Mesh()
    cov = 1.0 - pose.blink * 0.94
    lu, lv = pose.look
    for sx in (-1, 1):
        bu, bv = sx * ex, ey
        ellipsoid(face, fp(bu, bv, -0.002),
                  np.array([0.0330, max(0.0348 * cov, 0.0032), 0.0065]) * S,
                  seg=13, rings=10, col=c('#E4E1E6'))
        if cov > 0.22:
            pu, pv = bu + lu * 0.0125, bv + lv * 0.0115
            ellipsoid(face, fp(pu, pv, 0.0092),
                      np.array([0.0212, 0.0224 * cov, 0.0085]) * S, seg=11, rings=9,
                      col=c('#14151A'))
            ellipsoid(face, fp(pu + 0.0062, pv + 0.0082, 0.0158),
                      np.array([0.0044, 0.0044, 0.005]) * S, seg=7, rings=6,
                      col=c('#F2F2F6'))
    for sx in (-1, 1):
        y0 = ey + 0.062 + pose.brow * 0.016
        ribbon(face, fp(sx * (ex - 0.032), y0 - 0.002, 0.004),
               fp(sx * (ex + 0.030), y0 + 0.006, 0.004),
               0.0050 * S, 0.0050 * S, c('#4A3B3E'), cam)
    mo = float(np.clip(pose.mouth, 0, 1))
    if mo > 0.04:
        ellipsoid(face, fp(0.0, -0.062, 0.007),
                  np.array([0.024 + 0.008 * mo, 0.005 + 0.020 * mo, 0.008]) * S,
                  seg=14, rings=9, col=c('#4A3B3E'))
    else:
        ribbon(face, fp(-0.026, -0.062, 0.004), fp(0.026, -0.062, 0.004),
               0.0064 * S, 0.0064 * S, c('#4A3B3E'), cam)
    head.extend(face)
    parts.append((head, ink_px[0]))
    return parts
