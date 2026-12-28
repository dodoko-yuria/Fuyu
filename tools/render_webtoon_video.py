#!/usr/bin/env python3
"""Encode timestamped screenshots captured during real emulator gestures."""
import pathlib
import subprocess
import sys
import tempfile

frames_dir = pathlib.Path(sys.argv[1]).resolve()
output = pathlib.Path(sys.argv[2]).resolve()
frames = []
for line in (frames_dir / "frames.tsv").read_text().splitlines():
    timestamp, name = line.split("\t")
    path = frames_dir / name
    if not path.is_file() or "'" in str(path):
        raise SystemExit("Invalid frame path")
    frames.append((int(timestamp), path))
if len(frames) < 16:
    raise SystemExit("Not enough captured frames")

with tempfile.NamedTemporaryFile(mode="w", suffix=".txt") as manifest:
    for index, (timestamp, path) in enumerate(frames):
        duration = max(0.04, (frames[index + 1][0] - timestamp) / 1000) if index + 1 < len(frames) else 1
        manifest.write(f"file '{path}'\nduration {duration:.3f}\n")
    manifest.write(f"file '{frames[-1][1]}'\n")
    manifest.flush()
    subprocess.run([
        "ffmpeg", "-hide_banner", "-loglevel", "error", "-y", "-f", "concat", "-safe", "0",
        "-i", manifest.name, "-vf", "fps=25,scale=trunc(iw/2)*2:trunc(ih/2)*2,format=yuv420p",
        "-c:v", "libx264", "-crf", "20", "-movflags", "+faststart", str(output),
    ], check=True)
