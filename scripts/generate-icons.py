#!/usr/bin/env python3
"""Generate Windows ICO and cropped PNG icons from the shared XIcolab master artwork."""

from pathlib import Path

from PIL import Image


def generate_icons(out_dir: Path | None = None) -> tuple[Path, Path]:
    brand_dir = Path(__file__).resolve().parent.parent / "assets" / "brand"
    target = out_dir or brand_dir
    target.mkdir(parents=True, exist_ok=True)
    master = Image.open(brand_dir / "xicolab.png").convert("RGB")
    icon = master.crop((42, 48, 982, 988))
    ico, png = target / "xicolab.ico", target / "xicolab_icon.png"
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
