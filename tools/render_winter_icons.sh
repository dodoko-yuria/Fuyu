#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Regenerate the winter launcher assets from the unmodified supplied PNG.
set -euo pipefail
cd "$(dirname "$0")/.."
temp="$(mktemp -d)"
trap 'rm -rf "$temp"' EXIT
source=branding/fuyu-winter-2027.png
res=app/src/main/res
mkdir -p "$res/drawable-nodpi"
# Flatten the transparent corners onto the same navy as the artwork.
magick "$source" -background '#0F1B3D' -alpha remove -alpha off -strip "$temp/square.png"
# Apply a single mask to legacy launchers and the About image.
magick -size 1024x1024 xc:none -fill white -draw 'roundrectangle 0,0 1023,1023 225,225' "$temp/square-mask.png"
magick "$temp/square.png" "$temp/square-mask.png" -alpha off -compose CopyOpacity -composite "$temp/legacy.png"
magick -size 1024x1024 xc:'#0F1B3D' \
  \( "$temp/square.png" -resize 80% \) -gravity center -compose over -composite "$temp/round-square.png"
magick -size 1024x1024 xc:none -fill white -draw 'circle 511.5,511.5 511.5,0' "$temp/circle.png"
magick "$temp/round-square.png" "$temp/circle.png" -alpha off -compose CopyOpacity -composite "$temp/round.png"
for spec in mdpi:48 hdpi:72 xhdpi:96 xxhdpi:144 xxxhdpi:192; do
  density="${spec%:*}"; size="${spec#*:}"
  magick "$temp/legacy.png" -resize "${size}x${size}" -strip "PNG32:$res/mipmap-$density/ic_launcher.png"
  magick "$temp/round.png" -resize "${size}x${size}" -strip "PNG32:$res/mipmap-$density/ic_launcher_round.png"
done
# Place the artwork inside the adaptive icon's safe area.
magick "$temp/square.png" -resize 72% -gravity center -background '#0F1B3D' -extent 1024x1024 \
  -resize 432x432 -strip "PNG32:$res/drawable-nodpi/fuyu_foreground.png"
# The monochrome silhouette retains the flowers, stem and hat.
magick "$temp/square.png" -resize 640x640 -alpha off -fx \
  '((b>0.42 && b>r*1.35 && b>g*1.12) || (g>r*1.3 && g>b*0.87 && g>0.3 && g<0.8) || (r>0.55 && r>g*1.55 && r>b*1.35)) ? 1 : 0' \
  -colorspace gray "$temp/shape.png"
magick -size 640x640 xc:white "$temp/shape.png" -alpha off -compose CopyOpacity -composite \
  -resize 72% -gravity center -background none -extent 640x640 -resize 432x432 -strip \
  "PNG32:$res/drawable-nodpi/fuyu_monochrome.png"
magick "$temp/legacy.png" -resize 512x512 -strip "PNG32:$res/drawable-nodpi/fuyu_winter_art.png"
cp "$res/drawable-nodpi/fuyu_winter_art.png" icon.png
