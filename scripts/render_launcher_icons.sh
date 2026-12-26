#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
legacy_svg="$root/app/src/main/icon/ic_fuyu.svg"
foreground_svg="$root/app/src/main/icon/ic_fuyu_foreground.svg"

for source in "$legacy_svg" "$foreground_svg"; do
    if [[ ! -s "$source" ]] || ! grep -Fq '冬' "$source"; then
        echo "::error::Launcher icon source is missing or has no winter glyph: $source"
        exit 1
    fi
done

font_match="$(fc-match --format='%{family[0]}|%{file}' 'Noto Sans CJK JP:charset=51ac')"
font_family="${font_match%%|*}"
font_file="${font_match#*|}"
if [[ "$font_family" != *"Noto Sans CJK JP"* || ! -s "$font_file" ]]; then
    echo "::error::Noto Sans CJK JP with U+51AC is required to render the launcher icon."
    exit 1
fi

render_png() {
    local source="$1"
    local size="$2"
    local output="$3"
    mkdir -p "$(dirname "$output")"
    rsvg-convert \
        --format=png \
        --width="$size" \
        --height="$size" \
        --output="$output" \
        "$source"
    python3 - "$output" "$size" <<'PY'
import struct
import sys

path, expected = sys.argv[1], int(sys.argv[2])
with open(path, "rb") as image:
    header = image.read(24)
if header[:8] != b"\x89PNG\r\n\x1a\n":
    raise SystemExit(f"not a PNG: {path}")
width, height = struct.unpack(">II", header[16:24])
if (width, height) != (expected, expected):
    raise SystemExit(f"unexpected image size for {path}: {width}x{height}")
PY
}

for entry in "mdpi 48 108" "hdpi 72 162" "xhdpi 96 216" "xxhdpi 144 324" "xxxhdpi 192 432"; do
    read -r density legacy_size adaptive_size <<<"$entry"
    output_dir="$root/app/src/main/res/mipmap-$density"
    render_png "$legacy_svg" "$legacy_size" "$output_dir/ic_fuyu.png"
    render_png "$legacy_svg" "$legacy_size" "$output_dir/ic_fuyu_round.png"
    render_png "$foreground_svg" "$adaptive_size" "$output_dir/ic_fuyu_foreground.png"
done

echo "Rendered regular and adaptive Fuyu launcher icons with $font_family."
