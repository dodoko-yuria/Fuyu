"""Генерирует адаптивную иконку из branding/sakura-icon.png (нужен Pillow): python3 tools/make_icons.py

Картинка кладётся на весь холст 108dp как есть: «воздух» вокруг цветка задаётся самой картинкой.
Хочешь цветок крупнее/мельче — меняй поля в исходнике, а не код.
"""
import os
from PIL import Image

SRC = 'branding/sakura-icon.png'
RES = 'app/src/main/res'
DENS = {'mdpi': 1, 'hdpi': 1.5, 'xhdpi': 2, 'xxhdpi': 3, 'xxxhdpi': 4}

im = Image.open(SRC).convert('RGB')
W, H = im.size
BG = im.getpixel((8, 8))  # цвет фона картинки -> ic_launcher_background

# Use the light petals as the monochrome mask; darker veins and stamens become cutouts.
light = lambda p: sum(p) > 480
alpha = Image.new('L', (W, H), 0)
alpha.putdata([255 if light(p) else 0 for p in im.get_flattened_data() if True] if hasattr(im, 'get_flattened_data') else [255 if light(p) else 0 for p in im.getdata()])
mono_src = Image.new('RGBA', (W, H), (255, 255, 255, 0))
mono_src.putalpha(alpha)

for d, k in DENS.items():
    size = round(108 * k)
    os.makedirs(f'{RES}/mipmap-{d}', exist_ok=True)
    im.resize((size, size), Image.LANCZOS).save(f'{RES}/mipmap-{d}/ic_launcher_foreground.png')
    mono_src.resize((size, size), Image.LANCZOS).save(f'{RES}/mipmap-{d}/ic_launcher_monochrome.png')

os.makedirs(f'{RES}/mipmap-anydpi-v26', exist_ok=True)
xml = '''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_background" />
    <foreground android:drawable="@mipmap/ic_launcher_foreground" />
    <monochrome android:drawable="@mipmap/ic_launcher_monochrome" />
</adaptive-icon>
'''
for n in ('ic_launcher', 'ic_launcher_round'):
    open(f'{RES}/mipmap-anydpi-v26/{n}.xml', 'w').write(xml)
os.makedirs(f'{RES}/values', exist_ok=True)
open(f'{RES}/values/ic_launcher_background.xml', 'w').write(
    '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <color name="ic_launcher_background">#%02X%02X%02X</color>\n</resources>\n' % BG)
print('bg', BG)
