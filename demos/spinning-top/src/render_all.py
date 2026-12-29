"""
render_all.py -- render the comp to PNG frames, then encode.

  python3 render_all.py --w 1080 --h 1920 --samples 2
"""
import os, sys, time, argparse
import numpy as np
from multiprocessing import Pool

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import scene, captions
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
TRACK = captions.build_track()
CFG = {}


def render_frame(args):
    i, W, H, samples = args
    fps = scene.FPS
    shutter = 0.5 / fps                      # 180 degree shutter
    acc = None
    for j in range(samples):
        t = (i + (j + 0.5) / samples * shutter * fps) / fps
        img = scene.render(t, W, H)
        acc = img if acc is None else acc + img
    img = acc / samples
    u8 = scene.post(img)                     # captions are a separate pass
    out = os.path.join(CFG['frames'], f'f{i:05d}.png')
    Image.fromarray(u8).save(out, compress_level=1)
    return i


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--w', type=int, default=1080)
    ap.add_argument('--h', type=int, default=1920)
    ap.add_argument('--samples', type=int, default=2)
    ap.add_argument('--procs', type=int, default=2)
    ap.add_argument('--start', type=int, default=0)
    ap.add_argument('--end', type=int, default=-1)
    ap.add_argument('--frames', default=os.path.join(ROOT, 'frames'))
    a = ap.parse_args()
    os.makedirs(a.frames, exist_ok=True)
    CFG['frames'] = a.frames
    end = a.end if a.end >= 0 else scene.NF
    jobs = [(i, a.w, a.h, a.samples) for i in range(a.start, end)]
    t0 = time.time()
    with Pool(a.procs) as pool:
        for n, _ in enumerate(pool.imap_unordered(render_frame, jobs, chunksize=1), 1):
            if n % 15 == 0 or n == len(jobs):
                el = time.time() - t0
                eta = el / n * (len(jobs) - n)
                print(f'  {n}/{len(jobs)}  {el:6.1f}s elapsed  eta {eta:5.0f}s', flush=True)
    print(f'done in {time.time()-t0:.1f}s', flush=True)


if __name__ == '__main__':
    main()
