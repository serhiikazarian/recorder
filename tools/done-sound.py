#!/usr/bin/env python3
"""Makes res/raw/done.ogg, the soft single note played when a take is stopped and kept.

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
# The note (Hz) and when it starts (s): G5, the low end of 2.92's falling pair (Serj, 2.94: one note, not two).
NOTES = [(784.0, 0.0)]
# How fast it fades (s to fall to about a third): slowly, so it still rings when it is cut (Serj, 2.95: "обрубанный").
FADES = [0.25]
# A touch of the octave above, for warmth without brightness.
OCTAVE = 0.12
# The soft start of the note (s), so it never clicks.
ATTACK = 0.004
# The whole sound's length (s), ending in a cut...
LENGTH = 0.12
# ...this short (s): abrupt, yet no click.
CUT = 0.005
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
    tail = min(1.0, (LENGTH - t) / CUT)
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
