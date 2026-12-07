#!/usr/bin/env python3
"""Makes the Google Play store graphics from the screen pictures, at the sizes Play asks for.

    python3 tools/store.py

Run it after the pictures change (`tools/ci.py --take`); it rewrites store/ (needs Pillow). The listing's words are
in store/listing.md.
"""
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
PICTURES = ROOT / "app/src/screenshotTestDebug/reference/io/github/serhiikazarian/recorder/ScreenshotsKt"
STORE = ROOT / "store"
ICON = (512, 512)  # Play: 512 x 512, alpha allowed
FEATURE = (1024, 500)  # Play: 1024 x 500, no alpha
# Phone screenshots per listing language, in store order; Play takes 2 to 8, no alpha.
SCREENS = {
    "uk": ["Recording", "Library", "LibraryPlaying", "Overdubbing", "TimerDialPresets", "MicrophoneChoice"],
    "en": ["RecordingLight", "LibraryLight", "LibraryPlayingLight", "PausedLight", "SelectingLight",
           "TimerDialOtherLight"],
}


def picture(name):
    found = sorted(PICTURES.glob(f"{name}_*_0.png"))
    if len(found) != 1:
        raise SystemExit(f"Expected one picture named {name}, found {len(found)}")
    return Image.open(found[0])


def opaque(image):
    return image.convert("RGB")


def main():
    STORE.mkdir(exist_ok=True)
    picture("StoreIcon").convert("RGBA").resize(ICON, Image.LANCZOS).save(STORE / "icon.png")
    opaque(picture("StoreFeature")).resize(FEATURE, Image.LANCZOS).save(STORE / "feature.png")
    for language, names in SCREENS.items():
        folder = STORE / language
        folder.mkdir(exist_ok=True)
        for old in folder.glob("*.png"):
            old.unlink()
        for number, name in enumerate(names, 1):
            opaque(picture(name)).save(folder / f"{number}-{name}.png")
    print(f"Wrote {STORE.relative_to(ROOT)}/")


if __name__ == "__main__":
    main()
