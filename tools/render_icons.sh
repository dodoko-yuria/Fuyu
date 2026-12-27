#!/usr/bin/env bash
# Requires Inkscape, ImageMagick and Perl. The supplied SVG is kept in branding/fuyu.svg.
set -euo pipefail
cd "$(dirname "$0")/.."
temp="$(mktemp -d)"
trap 'rm -rf "$temp"' EXIT
# The source is a 380×280 canvas with a 240×240 icon at (70,20).
perl -0777 -pe '
  s/<metadata\b.*?<\/metadata>//sg;
  s/width="100%" viewBox="0 0 380 280"/width="240" height="240" viewBox="70 20 240 240"/;
' branding/fuyu.svg > "$temp/icon.svg"
perl -0777 -pe '
  s/<rect width="100" height="100" rx="22" fill="#0f1b3d"[^>]*\/>//i or die "Icon background not found";
' "$temp/icon.svg" > "$temp/foreground.svg"
inkscape "$temp/foreground.svg" --export-filename="$temp/foreground.png" --export-width=864 2>/dev/null
mkdir -p app/src/main/res/drawable-nodpi app/src/main/res/values app/src/main/res/mipmap-anydpi-v26
# Adaptive foreground is inset to keep the bells and character visible under launcher masks.
magick "$temp/foreground.png" -resize 74% -gravity center -background none -extent 864x864 \
  -resize 432x432 app/src/main/res/drawable-nodpi/fuyu_foreground.png
magick app/src/main/res/drawable-nodpi/fuyu_foreground.png -channel RGB -fill white -colorize 100 +channel \
  app/src/main/res/drawable-nodpi/fuyu_monochrome.png
# Keep the legacy background at its original size and scale only the artwork.
cat > "$temp/background.svg" <<'SVG'
<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="0 0 100 100">
  <rect width="100" height="100" rx="22" fill="#0f1b3d"/>
</svg>
SVG
inkscape "$temp/background.svg" --export-filename="$temp/background.png" --export-width=1024 2>/dev/null
inkscape "$temp/foreground.svg" --export-filename="$temp/legacy-foreground.png" --export-width=1024 2>/dev/null
magick "$temp/legacy-foreground.png" -resize 94.8717949% -gravity center -background none -extent 1024x1024 \
  "$temp/legacy-inset.png"
magick "$temp/background.png" "$temp/legacy-inset.png" -compose over -composite "$temp/icon.png"
for spec in mdpi:48 hdpi:72 xhdpi:96 xxhdpi:144 xxxhdpi:192; do
  density="${spec%:*}"
  size="${spec#*:}"
  mkdir -p "app/src/main/res/mipmap-$density"
  magick "$temp/icon.png" -resize "${size}x${size}" "app/src/main/res/mipmap-$density/ic_launcher.png"
  cp "app/src/main/res/mipmap-$density/ic_launcher.png" "app/src/main/res/mipmap-$density/ic_launcher_round.png"
done
magick "$temp/icon.png" -resize 512x512 icon.png
