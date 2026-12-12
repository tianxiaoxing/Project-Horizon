# SPDX-License-Identifier: MIT
# python subset.py NotoSansCJK-Regular.ttc EdiZon.nro (fontTools 4.60.1)
import sys
from pathlib import Path
from fontTools.ttLib import TTFont
from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.pens.cu2quPen import Cu2QuPen
f=TTFont(sys.argv[1],fontNumber=2)
g=f.getGlyphSet(location={'wght':400})
b=Path(sys.argv[2]).read_bytes()
s=b[0x3d2000:0x623000].decode('utf8','ignore')
chars={ord(c) for c in s if ord(c)>127}|set(range(32,127))
cm=f.getBestCmap()
glyphs={'.notdef':TTGlyphPen(None).glyph()}
metrics={'.notdef':(1000,0)}
mapping={}
for c in sorted(chars):
 if c not in cm or c>65535:continue
 name=cm[c]
 pen=TTGlyphPen(None)
 g[name].draw(Cu2QuPen(pen,1.0,reverse_direction=True))
 glyphs[name]=pen.glyph()
 mapping[c]=name
 metrics[name]=(round(g[name].width),round(g[name].lsb))
for i,c in enumerate('ABXYLR'):
 mapping[0xe0e0+i]=mapping[0xe0a0+i]=mapping[ord(c)]
for i,c in enumerate('+-'):
 mapping[0xe0ef+i]=mapping[0xe0b3+i]=mapping[ord(c)]
builder=FontBuilder(1000,isTTF=True)
builder.setupGlyphOrder(list(glyphs))
builder.setupCharacterMap(mapping)
builder.setupGlyf(glyphs)
builder.setupHorizontalMetrics(metrics)
builder.setupHorizontalHeader(ascent=900,descent=-120)
builder.setupNameTable({'familyName':'HNR UI','styleName':'Regular','psName':'HNRUI-Regular','copyright':f['name'].getDebugName(0),'licenseDescription':f['name'].getDebugName(13),'licenseInfoURL':f['name'].getDebugName(14)})
builder.setupOS2(sTypoAscender=900,sTypoDescender=-120,usWinAscent=1000,usWinDescent=180)
builder.setupPost()
builder.save(Path(__file__).with_name('hnr-ui.ttf'))
print(len(glyphs))
