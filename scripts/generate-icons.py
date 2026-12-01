#!/usr/bin/env python3
# /// script
# requires-python = ">=3.12"
# dependencies = [
#   "pillow>=10",
# ]
# ///
"""Generate Windows ICO and cropped PNG icons from the shared XIcolab master artwork."""

from pathlib import Path

from PIL import Image


def generate_icons(out_dir: Path | None = None) -> tuple[Path, Path]:
    brand_dir = Path(__file__).resolve().parent.parent / "assets" / "brand"
    target = out_dir or brand_dir
    target.mkdir(parents=True, exist_ok=True)
    ico, png = target / "xicolab.ico", target / "xicolab_icon.png"
    with Image.open(brand_dir / "xicolab.png") as src:
        if src.size != (1024, 1024):
            raise ValueError(f"Expected 1024x1024 master artwork, got {src.size}")
        master = src.convert("RGBA")
        icon = master.crop((42, 48, 982, 988))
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
