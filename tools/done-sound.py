#!/usr/bin/env python3
"""Makes res/raw/done.ogg, the soft falling two-note sound played when a take is stopped and kept.

Change the numbers below and run `python3 tools/done-sound.py` (needs ffmpeg) to hear another version.
How loud it plays on the phone is set in Sounds.kt (VOLUME); PEAK_DB sets it against the other sounds.
"""
import math
import struct
import subprocess
import sys
import tempfile
import wave
from pathlib import Path

RATE = 44100
# The two notes, high then low (Hz), and when each starts (s): a falling fourth, C6 to G5, says "done".
NOTES = [(1046.5, 0.0), (784.0, 0.075)]
# How fast each note fades (s to fall to about a third); the second, last one rings a little longer.
FADES = [0.035, 0.07]
# A touch of the octave above, for warmth without brightness.
OCTAVE = 0.12
# The soft start of each note (s), so it never clicks.
ATTACK = 0.004
# The whole sound's length (s); the last 20 ms fade to silence.
LENGTH = 0.26
# The loudest sample (dBFS): 2.5 dB under ding.ogg, since a held tone sounds louder than a tap.
PEAK_DB = -25.0


def sample(t: float) -> float:
    total = 0.0
    for (freq, start), fade in zip(NOTES, FADES):
        s = t - start
        if s < 0:
            continue
        rise = min(1.0, s / ATTACK)
        tone = math.sin(2 * math.pi * freq * s) + OCTAVE * math.sin(4 * math.pi * freq * s)
        total += rise * math.exp(-s / fade) * tone
    tail = min(1.0, (LENGTH - t) / 0.02)
    return total * max(0.0, tail)


def main() -> None:
    raw = [sample(i / RATE) for i in range(int(LENGTH * RATE))]
    scale = 10 ** (PEAK_DB / 20) / max(abs(x) for x in raw)
    out = Path(__file__).resolve().parent.parent / "app/src/main/res/raw/done.ogg"
    with tempfile.NamedTemporaryFile(suffix=".wav") as tmp:
        with wave.open(tmp.name, "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(RATE)
            w.writeframes(b"".join(struct.pack("<h", round(x * scale * 32767)) for x in raw))
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", tmp.name, "-c:a", "libvorbis", "-q:a", "6",
                        str(out)], check=True)
    print(out, file=sys.stderr)


if __name__ == "__main__":
    main()
