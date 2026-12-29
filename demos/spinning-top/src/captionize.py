"""captionize.py -- composite the caption track onto rendered frames."""
import os, sys, argparse
import numpy as np
from multiprocessing import Pool
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
sys.path.insert(0, HERE)
import captions

TRACK = captions.build_track()
FONT = os.path.join(HERE, 'Montserrat-ExtraBold.ttf')
FONTS = {}


def work(args):
    src, dst, i = args
    im = np.array(Image.open(src).convert('RGB'))
    h, w = im.shape[:2]
    key = (w, h)
    if key not in FONTS:
        FONTS[key] = captions.Caption(FONT, w, h)
    txt = captions.at_frame(TRACK, i)
    if txt:
        im = FONTS[key].draw(im, txt)
    Image.fromarray(im).save(dst, compress_level=1)
    return i


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--src', default=os.path.join(ROOT, 'frames'))
    ap.add_argument('--dst', default=os.path.join(ROOT, 'caps'))
    ap.add_argument('--procs', type=int, default=2)
    a = ap.parse_args()
    os.makedirs(a.dst, exist_ok=True)
    files = sorted(f for f in os.listdir(a.src) if f.endswith('.png'))
    jobs = [(os.path.join(a.src, f), os.path.join(a.dst, f), int(f[1:6]))
            for f in files]
    with Pool(a.procs) as pool:
        for n, _ in enumerate(pool.imap_unordered(work, jobs, chunksize=4), 1):
            if n % 100 == 0:
                print(f'  {n}/{len(jobs)}', flush=True)
    print('captionized', len(jobs))


if __name__ == '__main__':
    main()
