"""
audio.py -- procedural sound design for the comp.

No sample library available here, so the Foley/underscore is synthesised:
room tone, a spinning whirr that pans with the precession, cut whooshes,
a gravity tick, a sub push, and a payoff shimmer.
"""
import numpy as np
import wave

SR = 48000
DUR = 15.0
N = int(SR * DUR)
rng = np.random.default_rng(5)


def t_axis(n=N):
    return np.arange(n) / SR


def env(n, a=0.01, d=0.2, s=0.0, curve=2.0, attack_t=None):
    """simple AD envelope over n samples"""
    t = np.arange(n) / SR
    A = attack_t if attack_t is not None else a
    e = np.clip(t / max(A, 1e-4), 0, 1) ** 0.6
    rel = np.clip((d - t) / max(d - A, 1e-4), 0, 1) ** curve
    return e * rel


def one_pole_lp(x, fc):
    a = np.exp(-2 * np.pi * fc / SR)
    y = np.empty_like(x)
    acc = 0.0
    for i in range(len(x)):
        acc = (1 - a) * x[i] + a * acc
        y[i] = acc
    return y


def lp_fast(x, fc):
    """vectorised one-pole via lfilter-style recursion in numpy (blocked)"""
    a = float(np.exp(-2 * np.pi * fc / SR))
    # y[n] = (1-a) x[n] + a y[n-1]  -> use scipy-free recursive filter
    y = np.empty_like(x)
    acc = 0.0
    b = 1.0 - a
    for i in range(len(x)):
        acc = b * x[i] + a * acc
        y[i] = acc
    return y


def hp(x, fc):
    return x - lp_fast(x, fc)


def bp(x, lo, hi):
    return hp(lp_fast(x, hi), lo)


def noise(n):
    return rng.normal(0, 1, n)


def place(buf, sig, at, gain=1.0, pan=0.0):
    i = int(at * SR)
    j = min(i + len(sig), buf.shape[1])
    if i >= buf.shape[1]:
        return
    seg = sig[:j - i] * gain
    l = np.sqrt(0.5 * (1 - pan))
    r = np.sqrt(0.5 * (1 + pan))
    buf[0, i:j] += seg * l
    buf[1, i:j] += seg * r


def build():
    t = t_axis()
    buf = np.zeros((2, N))

    # ------------------------------------------------ room tone (very low)
    rt = (np.sin(2 * np.pi * 55.0 * t) * 0.30 +
          np.sin(2 * np.pi * 82.4 * t + 1.1) * 0.16 +
          bp(noise(N), 120, 900) * 0.10)
    rt *= (0.55 + 0.45 * np.sin(2 * np.pi * 0.11 * t + 0.6))
    place(buf, rt, 0.0, gain=0.085, pan=-0.1)

    # ------------------------------------------------ pad swell
    pad = np.zeros(N)
    for f, a in ((110.0, 0.30), (164.8, 0.20), (220.0, 0.13), (329.6, 0.07)):
        det = 0.15 * np.sin(2 * np.pi * 0.23 * t + f * 0.01)
        pad += a * np.sin(2 * np.pi * (f + det) * t + f)
    pad *= np.clip(t / 3.0, 0, 1) ** 1.2
    pad *= 0.55 + 0.45 * np.clip((t - 8.0) / 5.0, 0, 1)
    pad = lp_fast(pad, 1400)
    place(buf, pad, 0.0, gain=0.045, pan=0.05)

    # ------------------------------------------------ spinning whirr
    whir = bp(noise(N), 420, 2600)
    trem = 0.55 + 0.45 * np.sin(2 * np.pi * 8.4 * t)
    tone = np.sin(2 * np.pi * 176.0 * t + 0.4 * np.sin(2 * np.pi * 5.2 * t))
    whir = (whir * 0.7 + tone * 0.30) * trem
    # it orbits with the precession: slow stereo movement + a wobble that grows
    amp = np.clip(t / 0.55, 0, 1) ** 0.7
    amp *= 1.0 - 0.25 * np.clip((t - 11.0) / 4.0, 0, 1)
    wob = 0.06 * np.minimum(np.clip((t - 6.5) / 3.0, 0, 1), 1.0)
    pan = 0.55 * np.sin(2 * np.pi * 0.16 * t + 0.3) * (1 + 6 * wob)
    pan = np.clip(pan, -1, 1)
    wl = np.sqrt(0.5 * (1 - pan))
    wr = np.sqrt(0.5 * (1 + pan))
    buf[0] += whir * amp * wl * 0.055
    buf[1] += whir * amp * wr * 0.055

    # ------------------------------------------------ cut whooshes
    for i, at in enumerate((0.02, 2.36, 4.66, 6.96, 9.26, 12.16)):
        n = int(0.42 * SR)
        sw = bp(noise(n), 260, 5200)
        e = env(n, a=0.30, d=0.42, curve=2.6)
        place(buf, sw * e, at, gain=0.15 if i else 0.08, pan=(-0.5 + 0.2 * i) * 0.8)

    # ------------------------------------------------ gravity tick (5.0s)
    n = int(0.5 * SR)
    tick = np.sin(2 * np.pi * np.cumsum(np.linspace(1200, 420, n)) / SR)
    tick += 0.5 * bp(noise(n), 1800, 7000)
    place(buf, tick * env(n, a=0.004, d=0.16, curve=3.2), 5.0, gain=0.16, pan=-0.15)

    # ------------------------------------------------ the push goes sideways (7.15s)
    n = int(0.9 * SR)
    sub = np.sin(2 * np.pi * np.cumsum(np.linspace(130, 52, n)) / SR)
    sub += 0.35 * bp(noise(n), 60, 400)
    place(buf, sub * env(n, a=0.012, d=0.55, curve=2.4), 7.15, gain=0.30, pan=0.1)

    # ------------------------------------------------ precession shimmer (9.3 -> 12.2)
    n = int(3.0 * SR)
    sh = np.zeros(n)
    for k in range(7):
        f = 1180 * (1 + k * 0.31)
        sh += np.sin(2 * np.pi * f * np.arange(n) / SR + k) / (k + 1.6)
    mod = 0.35 + 0.65 * np.abs(np.sin(2 * np.pi * 1.6 * np.arange(n) / SR))
    place(buf, sh * mod * env(n, a=0.5, d=3.0, curve=1.8), 9.3, gain=0.045, pan=0.3)

    # ------------------------------------------------ payoff shimmer (12.2s)
    n = int(2.4 * SR)
    bells = np.zeros(n)
    for k, f in enumerate((880, 1318, 1760, 2637)):
        bells += np.sin(2 * np.pi * f * np.arange(n) / SR) * np.exp(-np.arange(n) / SR * (1.4 + k * 0.5)) / (1 + k)
    bells += 0.4 * bp(noise(n), 3000, 9000) * np.exp(-np.arange(n) / SR * 6)
    place(buf, bells * env(n, a=0.006, d=2.2, curve=1.4), 12.22, gain=0.075, pan=-0.25)

    # ------------------------------------------------ tail + master
    tail = np.clip((DUR - t) / 0.7, 0, 1) ** 0.8
    buf *= tail
    buf = lp_fast(buf[0], 15000), lp_fast(buf[1], 15000)
    buf = np.array(buf)

    # master: bring the bed up to ~-20 dBFS RMS, then soft-limit to -1.5 dBFS
    rms = np.sqrt(np.mean(buf ** 2))
    buf *= 10 ** (-20.0 / 20.0) / max(rms, 1e-9)
    ceil = 10 ** (-1.5 / 20.0)
    buf = np.tanh(buf / ceil) * ceil
    return buf * 0.999


def write(path):
    buf = build()
    data = (np.clip(buf.T, -1, 1) * 32767).astype(np.int16)
    with wave.open(path, 'wb') as w:
        w.setnchannels(2)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(data.tobytes())
    print('wrote', path, data.shape, 'peak', np.abs(buf).max().round(3))


if __name__ == '__main__':
    import sys
    write(sys.argv[1] if len(sys.argv) > 1 else 'audio.wav')
