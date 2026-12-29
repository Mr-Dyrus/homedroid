"""
captions.py -- Montserrat ExtraBold 800 single-word captions.

spec: #FFFFFF fill, #000000 stroke ~12-16% of cap height, drop shadow 0,4 blur 6-8
at 62-70% black, -0.02em tracking, centred at y = 70.3%, ~74-78px @1080 wide,
hard swap 0-3 frames before the spoken word onset, no animation.

The outline is built by dilating the type mask with a disc, not by
ImageDraw's stroke_width, because PIL's stroke closes up the counters of
bold lowercase at this size.
"""
import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageFilter


def _disc_offsets(r):
    out = []
    rr = int(np.floor(r))
    for dy in range(-rr, rr + 1):
        for dx in range(-rr, rr + 1):
            if dx * dx + dy * dy <= r * r + 0.25:
                out.append((dy, dx))
    return out


_OFFSETS = {}


class Caption:
    def __init__(self, font_path, W, H, size=None, y=None):
        self.W, self.H = W, H
        self.size = size if size else int(round(W * 0.0704))     # 76px @1080
        self.y = y if y is not None else int(round(H * 0.703))   # 70.3%
        self.font = ImageFont.truetype(font_path, self.size)
        self.ss = 2
        self.font2 = ImageFont.truetype(font_path, self.size * self.ss)
        self.track = -0.02 * self.size
        cap = self.font.getbbox("H")
        self.cap_h = cap[3] - cap[1]
        self.cap_top = cap[1]
        self.outline_r = max(2.0, self.cap_h * 0.115)            # ~6px @ cap 54
        self.shadow_dy = max(2, int(round(self.size * 0.053)))   # 4px @76
        self.shadow_blur = max(2.0, self.size * 0.092)           # ~7
        self.font_path = font_path

    # ---------------------------------------------------------- layout
    def _layout2(self, text):
        xs = []
        x = 0.0
        tr = self.track * self.ss
        for ch in text:
            xs.append(x)
            x += self.font2.getlength(ch) + tr
        return xs, x - tr

    def _mask(self, text):
        """anti-aliased type mask at output resolution"""
        ss = self.ss
        xs, total = self._layout2(text)
        ox = self.W * ss * 0.5 - total * 0.5
        base_y = self.y * ss - (self.cap_top * ss + self.cap_h * ss * 0.5)
        layer = Image.new("L", (self.W * ss, self.H * ss), 0)
        d = ImageDraw.Draw(layer)
        for ch, xx in zip(text, xs):
            d.text((ox + xx, base_y), ch, font=self.font2, fill=255)
        return np.array(layer.resize((self.W, self.H), Image.BOX), np.float32) / 255.0

    # ---------------------------------------------------------- draw
    def draw(self, rgb_u8, text, alpha=1.0):
        if not text or alpha <= 0.01:
            return rgb_u8
        m = self._mask(text)
        r = self.outline_r
        mask = m > 0.45
        ys, xs = np.nonzero(mask)
        if len(ys) == 0:
            return rgb_u8
        pad = int(np.ceil(r)) + 6
        y0 = max(ys.min() - pad, 0); y1 = min(ys.max() + pad + 1, self.H)
        x0 = max(xs.min() - pad, 0); x1 = min(xs.max() + pad + 1, self.W)
        sa = m[y0:y1, x0:x1]
        key = round(r, 2)
        if key not in _OFFSETS:
            _OFFSETS[key] = _disc_offsets(r)
        offs = _OFFSETS[key]
        h, w = sa.shape
        dd = np.zeros((h, w), np.float32)
        for (dy, dx) in offs:
            sy0 = max(dy, 0); sy1 = h + min(dy, 0)
            ty0 = max(-dy, 0); ty1 = h + min(-dy, 0)
            sx0 = max(dx, 0); sx1 = w + min(dx, 0)
            tx0 = max(-dx, 0); tx1 = w + min(-dx, 0)
            if sy1 <= sy0 or sx1 <= sx0:
                continue
            np.maximum(dd[ty0:ty1, tx0:tx1], sa[sy0:sy1, sx0:sx1], out=dd[ty0:ty1, tx0:tx1])
        dil = dd > 0.42

        out = np.array(Image.fromarray(rgb_u8), np.float32)
        # ---- drop shadow, cast by the outline silhouette
        sh = np.zeros((self.H, self.W), np.float32)
        sh[y0:y1, x0:x1] = dil.astype(np.float32)
        sh = np.array(Image.fromarray((sh * 255).astype(np.uint8)).filter(
            ImageFilter.GaussianBlur(self.shadow_blur)), np.float32) / 255.0
        sh = np.roll(sh, self.shadow_dy, axis=0) * (0.66 * alpha)
        out *= (1.0 - sh[..., None])

        # ---- black outline then white fill, both feathered for AA
        o = np.zeros((self.H, self.W), np.float32)
        o[y0:y1, x0:x1] = dil.astype(np.float32)
        o = np.array(Image.fromarray((o * 255).astype(np.uint8)).filter(
            ImageFilter.GaussianBlur(0.75)), np.float32) / 255.0
        o = np.clip(o, 0, 1)[..., None] * alpha
        out = out * (1 - o)

        f = np.array(Image.fromarray((m * 255).astype(np.uint8)).filter(
            ImageFilter.GaussianBlur(0.5)), np.float32) / 255.0
        f = np.clip(f, 0, 1)[..., None] * alpha
        out = out * (1 - f) + 255.0 * f
        return np.clip(out, 0, 255).astype(np.uint8)


def build_track():
    """
    (start_frame, end_frame, text) at 30fps.
    Hard swap 2 frames before each onset; single word in ~80% of slots.
    """
    T = []

    def add(t0, t1, words):
        n = len(words)
        for i, w in enumerate(words):
            a = t0 + (t1 - t0) * i / n
            b = t0 + (t1 - t0) * (i + 1) / n
            T.append((int(round(a * 30)) - 2, int(round(b * 30)) - 2, w))

    add(0.20, 2.40, ["A", "spinning", "top", "should", "fall", "over."])
    add(2.55, 4.70, ["You", "see,", "nothing", "holds", "it", "up."])
    add(4.80, 7.00, ["Gravity", "pulls", "its", "center", "straight", "down."])
    add(7.10, 9.30, ["But", "the", "push", "goes", "sideways."])
    add(9.40, 12.20, ["So", "the", "whole", "top", "circles", "around."])
    add(12.30, 15.10, ["It", "falls", "in", "a", "circle."])
    return T


def at_frame(track, f):
    for (a, b, w) in track:
        if a <= f < b:
            return w
    return None
