#!/usr/bin/env python3
"""Compare shared UI components against a local Sakura checkout without printing source."""
import argparse
import hashlib
from pathlib import Path
import subprocess

SAKURA_REVISION = "871b0e463bd732b09bd932af365cfe49a1e0237a"
PAIRS = [
    ("reader/ReaderInfoBar.kt", "reader/ReaderInfoBar.kt"),
    ("SortFilterDialog.kt", "SortFilterDialog.kt"),
    ("Theme.kt", "Theme.kt"),
    ("ToolbarSearch.kt", "ToolbarSearch.kt"),
    ("WindowSystemBars.kt", "WindowSystemBars.kt"),
    ("SakuraCheckRow.kt", "FuyuCheckRow.kt"),
    ("SakuraTonalButton.kt", "FuyuTonalButton.kt"),
    ("SakuraSnackbar.kt", "FuyuSnackbar.kt"),
    ("settings/SettingsScaffold.kt", "settings/SettingsScaffold.kt"),
    ("settings/SettingsIcon.kt", "settings/SettingsIcon.kt"),
    ("settings/SettingsOptionDialog.kt", "settings/SettingsOptionDialog.kt"),
    ("settings/MainTabOrderDialog.kt", "settings/MainTabOrderDialog.kt"),
]


# Pin the intentional reader difference so unrelated changes still need review.
READER_INFO_HASHES = (
    "4028af372d02d6992fed13a5b0d9dc866866996054d03d71c5a9e608ee549bb6",
    "454af3b94ec3ddb319dcf6739b12434b18f63ede7c931c127ad6cfcfb59a9a68",
)

def normalized(path: Path) -> bytes:
    text = path.read_text(encoding="utf-8").replace("dev.sakura.app", "dev.fuyu.app")
    return text.replace("Sakura", "Fuyu").replace("sakura", "fuyu").encode()


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("sakura", type=Path, help=f"Local Sakura checkout at {SAKURA_REVISION}")
    parser.add_argument("--fuyu", type=Path, default=Path(__file__).resolve().parents[1])
    args = parser.parse_args()
    try:
        revision = subprocess.run(
            ["git", "-C", str(args.sakura), "rev-parse", "HEAD"],
            check=True,
            capture_output=True,
            text=True,
        ).stdout.strip()
    except (OSError, subprocess.CalledProcessError) as error:
        parser.error(f"cannot verify Sakura checkout: {error}")
    if revision != SAKURA_REVISION:
        parser.error(f"Sakura must be {SAKURA_REVISION}, got {revision}")

    source = args.sakura / "app/src/main/kotlin/dev/sakura/app/ui"
    target = args.fuyu / "app/src/main/kotlin/dev/fuyu/app/ui"
    mismatches = 0
    for original, adapted in PAIRS:
        try:
            a = hashlib.sha256(normalized(source / original)).digest()
            b = hashlib.sha256((target / adapted).read_bytes()).digest()
            if original == "reader/ReaderInfoBar.kt" and (a.hex(), b.hex()) == READER_INFO_HASHES:
                status = "intentional"
            else:
                status = "match" if a == b else "review"
        except OSError:
            status = "missing"
        print(f"{status:7} {original} -> {adapted}")
        mismatches += status not in ("match", "intentional")
    raise SystemExit(bool(mismatches))


if __name__ == "__main__":
    main()
