#!/usr/bin/env python3
"""Monte la vidéo promo : une séquence par chapitre de chapters.tsv, légendée, entre l'intro et la fin.

Usage : montage.py <dossier-locale-brut> <dossier-cartons> <sortie.mp4>
  <dossier-locale-brut> contient promo.mp4, chapters.tsv (nom, début, fin en ms de l'appareil) et record-start.txt.
"""
import subprocess, sys
from pathlib import Path

raw, cards, out = (Path(a) for a in sys.argv[1:4])
rec_start = int((raw / "record-start.txt").read_text().strip())
SPEED = {"adaptatif": 1.3}          # les autres chapitres restent en temps réel
LEAD, TAIL, INTRO, OUTRO, FADE = 0.4, 0.5, 2.5, 4.0, 0.5
chapters = []
for line in (raw / "chapters.tsv").read_text(encoding="utf-8").splitlines():
    parts = line.split("\t")
    if len(parts) == 3 and (cards / f"legende-{parts[0]}.png").exists():
        chapters.append((parts[0], (int(parts[1]) - rec_start) / 1000 - LEAD, (int(parts[2]) - rec_start) / 1000 + TAIL))
if not chapters:
    sys.exit("Aucun chapitre exploitable dans chapters.tsv.")

inputs = ["-loop", "1", "-t", str(INTRO), "-i", str(cards / "intro.png"), "-i", str(raw / "promo.mp4"),
          "-loop", "1", "-t", str(OUTRO), "-i", str(cards / "fin.png")]
parts = [f"[1:v]split={len(chapters)}" + "".join(f"[r{i}]" for i in range(len(chapters)))]
labels, shown_total = [], 0.0
for i, (name, a, b) in enumerate(chapters):
    speed = SPEED.get(name, 1.0)
    shown = (b - a) / speed
    shown_total += shown
    base = 3 + 2 * i
    inputs += ["-loop", "1", "-t", f"{shown:.3f}", "-i", str(cards / "fond.png"),
               "-loop", "1", "-t", f"{shown:.3f}", "-i", str(cards / f"legende-{name}.png")]
    parts.append(
        f"[r{i}]trim=start={a:.3f}:end={b:.3f},setpts=(PTS-STARTPTS)/{speed},fps=30,crop=1080:1450:0:840,scale=1000:-2,"
        f"pad=iw+4:ih+4:2:2:color=0x2A3B5E[rec{i}];"
        f"[{base}:v][rec{i}]overlay=(W-w)/2:470:shortest=1[b{i}];[b{i}][{base + 1}:v]overlay=0:0,fps=30,format=yuv420p,setsar=1[s{i}]")
    labels.append(f"[s{i}]")
parts.append("".join(labels) + f"concat=n={len(chapters)}:v=1:a=0,fps=30,settb=1/30[body]")
parts.append("[0:v]fps=30,format=yuv420p,setsar=1,settb=1/30[in]")
parts.append("[2:v]fps=30,format=yuv420p,setsar=1,settb=1/30[end]")
parts.append(f"[in][body]xfade=transition=fade:duration={FADE}:offset={INTRO - FADE}[x1]")
parts.append(f"[x1][end]xfade=transition=fade:duration={FADE}:offset={INTRO + shown_total - 2 * FADE}[v]")
cmd = ["ffmpeg", "-v", "error", "-y", *inputs, "-filter_complex", ";".join(parts), "-map", "[v]",
       "-c:v", "libx264", "-preset", "slow", "-crf", "20", "-pix_fmt", "yuv420p", "-movflags", "+faststart", "-an", str(out)]
subprocess.run(cmd, check=True)
print(out, subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(out)],
                          capture_output=True, text=True).stdout.strip(), "s")
