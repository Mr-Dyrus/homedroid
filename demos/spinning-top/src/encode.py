"""encode.py -- mux the PNG sequence + wav into a 9:16 h264 mp4."""
import os, subprocess, sys, glob
import imageio_ffmpeg

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
FF = imageio_ffmpeg.get_ffmpeg_exe()

frames = os.path.join(os.environ.get('FRAMEDIR', os.path.join(ROOT, 'caps')), 'f%05d.png')
audio = os.path.join(ROOT, 'out', 'audio.wav')
out = sys.argv[1] if len(sys.argv) > 1 else os.path.join(ROOT, 'out', 'spinning-top-15s.mp4')
n = len(glob.glob(os.path.join(os.environ.get('FRAMEDIR', os.path.join(ROOT, 'caps')), 'f*.png')))
print(f'{n} frames -> {out}')

cmd = [FF, '-y',
       '-framerate', '30', '-i', frames,
       '-i', audio,
       '-c:v', 'libx264', '-preset', 'medium', '-crf', '27',
       '-profile:v', 'high', '-level', '4.2',
       '-pix_fmt', 'yuv420p',
       '-x264-params', 'keyint=60:min-keyint=30',
       '-c:a', 'aac', '-b:a', '192k', '-ar', '48000',
       '-shortest',
       '-movflags', '+faststart',
       '-metadata', 'title=Why a spinning top stays upright - 15s comp',
       out]
subprocess.run(cmd, check=True)
print('bytes', os.path.getsize(out))
