"""Adds the Serbian letters to the brand font, from the shapes its author already drew.

The source is Pixel Countdown by Neale Davidson, which the author publishes under the SIL Open Font License
(https://www.pixelsagas.com/?page_id=8484). The result has another name, as the license asks for changed versions.

Run: uvx --with fonttools==4.60.1 python app/tools/make_font.py
"""
from pathlib import Path

from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.ttLib import TTFont

ROOT = Path(__file__).resolve().parents[2]
NAME = "Vision Pixel"

font = TTFont(ROOT / "legacy/flutter-app/fonts/Pixel.otf")
characters, glyphs, widths = font.getBestCmap(), font["glyf"], font["hmtx"]


def compose(base, mark=None):
    pen = TTGlyphPen(glyphs)
    pen.addComponent(characters[ord(base)], (1, 0, 0, 1, 0, 0))
    if mark:
        # The accent sits in the middle of the letter, on whole steps of the font's grid.
        letter, accent = glyphs[characters[ord(base)]], glyphs[characters[ord(mark)]]
        pen.addComponent(characters[ord(mark)], (1, 0, 0, 1, round((letter.xMax - accent.xMax) / 100) * 50, 0))
    return pen.glyph()


added = {}
for letter, base, mark in [("č", "c", "ˇ"), ("ć", "c", "´"), ("š", "s", "ˇ"), ("ž", "z", "ˇ"), ("đ", "ð", None)]:
    for wanted, source in [(letter, base), (letter.upper(), base.upper())]:
        name = f"uni{ord(wanted):04X}"
        added[name] = compose(source, mark), widths[characters[ord(source)]]
        for table in font["cmap"].tables:
            if table.isUnicode() and table.format in (4, 12):
                table.cmap[ord(wanted)] = name
font.setGlyphOrder(font.getGlyphOrder() + list(added))
for name, (glyph, width) in added.items():
    glyphs[name], widths[name] = glyph, width

# Letters sit in the middle of the line, so text is centered in buttons.
font["hhea"].ascent, font["hhea"].descent, font["hhea"].lineGap = 1600, -400, 0

names = font["name"]
for record in list(names.names):
    if record.nameID in (3, 7, 10, 13, 14, 16, 17, 18, 19):
        names.removeNames(nameID=record.nameID)
for name_id, text in {
    1: NAME, 2: "Regular", 3: f"{NAME} 1.0", 4: NAME, 6: NAME.replace(" ", ""),
    10: "Pixel Countdown by Neale Davidson, with the letters č, ć, š, ž and đ added.",
    13: "This Font Software is licensed under the SIL Open Font License, Version 1.1.",
    14: "https://openfontlicense.org",
}.items():
    names.setName(text, name_id, 3, 1, 0x409)
    names.setName(text.encode("mac_roman", "replace").decode("mac_roman"), name_id, 1, 0, 0)
if "DSIG" in font:
    del font["DSIG"]

target = ROOT / "app/src/main/res/font/vision_pixel.ttf"
target.parent.mkdir(exist_ok=True)
font.save(target)
print(f"{target.relative_to(ROOT)}: {len(font.getGlyphOrder())} glyphs, {target.stat().st_size} bytes")
