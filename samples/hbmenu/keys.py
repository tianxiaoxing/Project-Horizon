# SPDX-License-Identifier: MIT
# Regenerate using Python and fontTools 4.60.1.
from pathlib import Path
from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen

# Original five-column glyphs for the shared-font controller symbols.
rows = {
    "A": (14,17,17,31,17,17,17),
    "B": (30,17,17,30,17,17,30),
    "X": (17,17,10,4,10,17,17),
    "Y": (17,17,10,4,4,4,4),
    "plus": (0,4,4,31,4,4,0),
    "minus": (0,0,0,31,0,0,0),
}
builder = FontBuilder(1000, isTTF=True)
glyphs = {".notdef": TTGlyphPen(None).glyph()}
for name, bitmap in rows.items():
    pen = TTGlyphPen(None)
    for y, row in enumerate(bitmap):
        for x in range(5):
            if row & (16 >> x):
                left, top = x * 112, 758 - y * 112
                pen.moveTo((left,top))
                pen.lineTo((left+112,top))
                pen.lineTo((left+112,top-112))
                pen.lineTo((left,top-112))
                pen.closePath()
    glyphs[name] = pen.glyph()
builder.setupGlyphOrder(list(glyphs))
builder.setupCharacterMap({0xe0a0:"A",0xe0a1:"B",0xe0a2:"X",0xe0a3:"Y",0xe0b3:"plus",0xe0b4:"minus",
                           0xe0e0:"A",0xe0e1:"B",0xe0e2:"X",0xe0e3:"Y",0xe0ef:"plus",0xe0f0:"minus"})
builder.setupGlyf(glyphs)
builder.setupHorizontalMetrics({k:(700,70) for k in glyphs})
builder.setupHorizontalHeader(ascent=900,descent=-100)
builder.setupNameTable({"familyName":"HNR Keys","styleName":"Regular","psName":"HNRKeys-Regular"})
builder.setupOS2(sTypoAscender=900,sTypoDescender=-100,usWinAscent=900,usWinDescent=100)
builder.setupPost()
builder.font["head"].created = builder.font["head"].modified = 3800000000
builder.save(Path(__file__).with_name("hnr-keys.ttf"))
