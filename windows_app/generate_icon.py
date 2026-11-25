#!/usr/bin/env python3
"""Generate the legacy Windows icon files from the shared XIcolab artwork."""

from pathlib import Path

from PIL import Image


def generate_icons(out_dir: Path | None = None) -> tuple[Path, Path]:
    legacy = Path(__file__).resolve().parent
    target = out_dir or legacy / "assets"
    target.mkdir(parents=True, exist_ok=True)
    master = Image.open(legacy.parent / "assets/brand/xicolab.png").convert("RGB")
    icon = master.crop((42, 48, 982, 988))
    ico, png = target / "AppIcon.ico", target / "AppIcon.png"
    icon.resize((256, 256), Image.Resampling.LANCZOS).save(
        ico,
        format="ICO",
        bitmap_format="bmp",
        sizes=[(n, n) for n in (16, 24, 32, 48, 64, 128, 256)],
    )
    icon.resize((192, 192), Image.Resampling.LANCZOS).save(png, optimize=True)
    return ico, png


if __name__ == "__main__":
    for path in generate_icons():
        print(path)
