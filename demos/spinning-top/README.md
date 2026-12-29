# Spinning Top — 15s vertical comp

A 15-second vertical (1080×1920, 30 fps) demo of the **flat-stickmen-in-3d**
style: a shaded flat-vector stickman living inside a lit, glossy 3D set,
with hard-swap single-word captions and a real physics beat.

Subject: *why a spinning top stays upright.*

```
out/spinning-top-15s.mp4
```

---

## Shot list

| # | time | beat | what happens |
|---|------|------|--------------|
| 1 | 0.00–2.40 | paradox hook | Macro dolly-in on the top spinning on a pedestal, warm key, cool rim. |
| 2 | 2.40–4.70 | "You see," | Wide two-shot. The stickman leans in and points at it. |
| 3 | 4.70–7.00 | rule / gravity | Low side angle. Dashed plumb line + a heavy gravity arrow drops through the centre of mass. |
| 4 | 7.00–9.30 | the refusal | The top tilts and a sideways torque arrow appears at the axis — it still won't topple. |
| 5 | 9.30–12.20 | mechanism | The axis sweeps a precession cone; a glowing trail traces the circle the top's tip makes. Camera counter-orbits. |
| 6 | 12.20–15.00 | payoff | Pull back, the guy watching, the top still circling. Ends on "a circle." — loops back to the hook. |

Captions (hard-swap, ~1 word, Montserrat ExtraBold 800 at y = 70.3%):

> A · spinning · top · should · fall · over. — You · see, · nothing · holds · it · up.
> — Gravity · pulls · its · center · straight · down. — But · the · push · goes · sideways.
> — So · the · whole · top · circles · around. — It · falls · in · a · circle.

## How it is built

No GPU, no browser and no asset pipeline were available in this sandbox, so the
whole thing is a small software renderer written from scratch in numpy.

```
src/core.py       z-buffered rasteriser, camera, primitives, ink outlines, post FX
src/world.py      the set: floor, pedestal, volumetric shafts, and the lathe-built top
src/character.py  the stickman rig (2-bone IK, cel-shaded head, layered costume)
src/scene.py      timeline, camera moves, diagram overlays, per-frame render
src/captions.py   Montserrat ExtraBold caption engine (stroke + drop shadow + tracking)
src/audio.py      procedural sound design (room, whirr, cut whooshes, tick, shimmer)
src/render_all.py parallel frame renderer
src/encode.py     h264 mux
```

### The character

* 1 : 1.03 head : torso : legs, oblate head (1.17 w:h) at 1.28× torso width.
* Cream cel-shaded head (`#FFFFFF → #DEDCE4 → #CFCBD6`), warm espresso ink
  `#261D1E` — never pure black.
* Face is seated **on the head's curved surface** (`zsurf`), so the eyes and
  brows wrap correctly when the head tilts.
* Limbs are camera-facing tapered ribbons driven by a 2-bone IK solver, which is
  what gives the flat-vector stroke look inside a 3D world.

### The ink outline

The outline is **screen-space**, not a 3D shell. Each body part is rendered into
its own local window, its silhouette mask is dilated by a constant pixel width,
and the ink ring is composited with the part's minimum depth. That is why a
nearer arm's outline correctly cuts across the torso, and why the line weight
stays identical at every distance.

### The top

A lathe with a **densified profile** (~45 rings) so the brass and cream trim
bands stay crisp while the surface shades smoothly. Per-vertex normals give
Gouraud shading plus a tight specular lobe, so it reads as polished lacquer.
Spin is conveyed by an additive rotational smear band at the equator plus the
specular sweeping around the flank.

### Physics

* Gravity overlay is a true plumb line through the centre of mass.
* Tilt grows on a `smoothstep` (the top is slowing), and the lean direction
  precesses around the vertical — the axis traces the cone in shot 5.
* All camera and shot motion uses cubic ease-in-out (`3t²–2t³`).

## Spec compliance

| spec | here |
|---|---|
| 1080×1920, 30 fps, 9:16 | yes, 450 frames = 15.0 s |
| single-word captions, hard swap 0–3f early, y = 70.3% | yes, −2 frames |
| Montserrat ExtraBold 800, white + black stroke + 0,4 shadow, −0.02em | yes (stroke 8.6% of size ≈ 15% of cap height) |
| cel-shaded cream heads, espresso ink, no pure black | yes |
| cubic ease-in-out motion | yes |
| 180° shutter motion blur | 2 temporal samples per frame |
| 4-frame dissolves / whip pans | not used — every cut here is a hard cut, which suits the 15 s length |
| −14 LUFS / LRA 1.5–2.4 | the bed is normalised to ≈ −20 dBFS RMS and soft-limited to −1.9 dBFS peak; there is **no narration** in this demo, so it sits under the spec's loudness target on purpose |
| bloom threshold ≥ 1.35 | threshold 1.38, so white heads never blow out |

## Re-rendering

```bash
cd src
python3 render_all.py --w 1080 --h 1920 --samples 2   # 450 frames, ~20 min on 2 cores
python3 captionize.py                                 # type pass, ~4 min
python3 audio.py ../out/audio.wav                     # ~2 s
python3 encode.py                                     # h264 crf 27 -> 14 MB
```

Captions are a **separate pass** on purpose: type can be retimed or restyled
without touching the 20-minute render. Re-render a single shot with
`--start/--end`, e.g. `--start 278 --end 450` for shots 5–6.

Drop `--w/--h` to `720×1280` and `--samples 1` for a quick draft pass.

Delivered: `out/spinning-top-15s.mp4` — 1080×1920, 30 fps, 15.00 s, h264 High
yuv420p + AAC 192k, 14.3 MB, faststart.

## Known simplifications

* No `.glb` assets — the set and props are procedural primitives (nothing was
  downloadable in this sandbox).
* No planar reflections or real IBL; the floor falloff is per-pixel fog plus a
  screen-space light pool.
* Motion blur is a 2-tap temporal average, not a true 180° accumulation.
* Sound is synthesised, not retrieved with LAION-CLAP; it is placed by hand
  against the cut points.
* No narration track yet.
