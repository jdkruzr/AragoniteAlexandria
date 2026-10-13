#!/usr/bin/env python3
"""Package the approved crystal-and-pen launcher artwork (requires Pillow)."""
import base64
from pathlib import Path
import shutil

from PIL import Image, ImageDraw


ROOT = Path(__file__).resolve().parents[1]
DESIGN = ROOT / "android-icon"
SOURCE = DESIGN / "alexandria-crystal-pen-v1.png"
FOREGROUND = '''<?xml version="1.0" encoding="utf-8"?>
<!-- Shared Aragonite crystal + Alexandria fountain pen. -->
<inset xmlns:android="http://schemas.android.com/apk/res/android"
    android:inset="22.22222%">
    <bitmap android:src="@drawable/alexandria_crystal_pen"
        android:gravity="fill" android:filter="true" />
</inset>
'''


def main():
    with Image.open(SOURCE) as source:
        if source.mode != "RGBA" or source.width != source.height:
            raise ValueError("Expected square RGBA icon artwork")
        if source.getchannel("A").getextrema()[0] != 0:
            raise ValueError("Expected a transparent background")
        for res in (ROOT / "app/notes/src/main/res", DESIGN / "res"):
            (res / "drawable-nodpi").mkdir(parents=True, exist_ok=True)
            shutil.copyfile(SOURCE, res / "drawable-nodpi/alexandria_crystal_pen.png")
            (res / "drawable/ic_launcher_foreground.xml").write_text(FOREGROUND)
            for density, size in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96),
                                  ("xxhdpi", 144), ("xxxhdpi", 192)):
                dest = res / f"mipmap-{density}"
                dest.mkdir(parents=True, exist_ok=True)
                canvas = Image.new("RGBA", (size, size), "white")
                # Match the adaptive icon's visible scale inside its launcher mask.
                edge = round(size * 5 / 6)
                scaled = source.resize((edge, edge), Image.Resampling.LANCZOS)
                offset = (size - edge) // 2
                canvas.alpha_composite(scaled, (offset, offset))
                for name in ("ic_launcher.png", "ic_launcher_round.png"):
                    mask = Image.new("L", (size * 4, size * 4))
                    draw = ImageDraw.Draw(mask)
                    bounds = (0, 0, size * 4 - 1, size * 4 - 1)
                    if name == "ic_launcher_round.png":
                        draw.ellipse(bounds, fill=255)
                    else:
                        draw.rounded_rectangle(bounds, radius=size * .8, fill=255)
                    icon = canvas.copy()
                    icon.putalpha(mask.resize((size, size), Image.Resampling.LANCZOS))
                    icon.save(dest / name)
        store = Image.new("RGBA", (512, 512), "white")
        store.alpha_composite(source.resize(store.size, Image.Resampling.LANCZOS))
        store.convert("RGB").save(DESIGN / "play-store-512.png")

    # Portable SVG preview embeds the raster artwork at the adaptive foreground inset.
    data = base64.b64encode(SOURCE.read_bytes()).decode("ascii")
    (DESIGN / "alexandria-icon.svg").write_text(
        '<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" '
        'viewBox="0 0 108 108" width="512" height="512">\n'
        '  <title>Aragonite Alexandria — Crystal And Fountain Pen</title>\n'
        f'  <image x="24" y="24" width="60" height="60" xlink:href="data:image/png;base64,{data}"/>\n'
        '</svg>\n'
    )


if __name__ == "__main__":
    main()
