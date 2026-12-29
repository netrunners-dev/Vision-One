"""Turns the frames recorded by the UI host test into docs/images/glasses-ui.png and .gif."""
import sys
from pathlib import Path
from PIL import Image

W, H, GAP = 160, 80, 12
source, target = Path(sys.argv[1]), Path(sys.argv[2])


def frames(name, scale):
    raw = (source / name).read_bytes()
    for at in range(0, len(raw), W * H * 2):
        rgb = bytearray()
        for i in range(at, at + W * H * 2, 2):
            v = raw[i] | raw[i + 1] << 8
            rgb += bytes(((v >> 11) * 255 // 31, (v >> 5 & 63) * 255 // 63, (v & 31) * 255 // 31))
        yield Image.frombytes("RGB", (W, H), bytes(rgb)).resize((W * scale, H * scale), Image.NEAREST)


stills = list(frames("stills.raw", 3))
w, h = stills[0].size
sheet = Image.new("RGB", (3 * (w + GAP) + GAP, (len(stills) + 2) // 3 * (h + GAP) + GAP), (72, 76, 80))
for i, image in enumerate(stills):
    sheet.paste(image, (GAP + i % 3 * (w + GAP), GAP + i // 3 * (h + GAP)))
sheet.save(target / "glasses-ui.png", optimize=True)

movie = [f.quantize(48, dither=Image.Dither.NONE) for f in frames("movie.raw", 2)]
movie[0].save(target / "glasses-ui.gif", save_all=True, append_images=movie[1:], duration=50, loop=0, optimize=True)
print(f"{len(stills)} screens, {len(movie)} frames")
