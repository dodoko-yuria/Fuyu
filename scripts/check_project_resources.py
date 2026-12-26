#!/usr/bin/env python3
"""Static resource, localization, and generated-icon checks for Fuyu."""

from __future__ import annotations

import argparse
import re
import struct
import xml.etree.ElementTree as ET
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app"
RESOURCE_ROOT = APP / "src/main/res"
WORKFLOW = ROOT / ".github/workflows/android-debug.yml"
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
EXPECTED_DENSITIES = {
    "mdpi": (48, 108),
    "hdpi": (72, 162),
    "xhdpi": (96, 216),
    "xxhdpi": (144, 324),
    "xxxhdpi": (192, 432),
}


def fail(message: str) -> None:
    raise SystemExit(f"resource check failed: {message}")


def parse_resource_file(path: Path) -> ET.Element:
    try:
        return ET.parse(path).getroot()
    except (ET.ParseError, OSError) as error:
        fail(f"{path.relative_to(ROOT)}: {error}")


def load_strings(path: Path) -> dict[str, int]:
    root = parse_resource_file(path)
    values: dict[str, int] = {}
    for element in root.findall("string"):
        name = element.attrib.get("name")
        if not name:
            fail(f"unnamed string in {path.relative_to(ROOT)}")
        values[name] = values.get(name, 0) + 1
    duplicates = sorted(name for name, count in values.items() if count > 1)
    if duplicates:
        fail(f"duplicate string names in {path.relative_to(ROOT)}: {duplicates}")
    return values


def check_localized_strings() -> None:
    russian = load_strings(RESOURCE_ROOT / "values/strings.xml")
    english = load_strings(RESOURCE_ROOT / "values-en/strings.xml")
    if russian.keys() != english.keys():
        missing_en = sorted(russian.keys() - english.keys())
        missing_ru = sorted(english.keys() - russian.keys())
        fail(f"RU/EN keys differ; missing EN={missing_en}, missing RU={missing_ru}")

    code = APP / "src/main/kotlin"
    used = set()
    for path in code.rglob("*.kt"):
        used.update(re.findall(r"(?<![\w.])R\.string\.([A-Za-z0-9_]+)", path.read_text()))
    for path in RESOURCE_ROOT.rglob("*.xml"):
        text = path.read_text()
        used.update(re.findall(r"(?<![\w:])@string/([A-Za-z0-9_]+)", text))
    missing = sorted(used - russian.keys())
    if missing:
        fail(f"undefined localized string resources: {missing}")


def check_xml() -> None:
    files = list((APP / "src/main").rglob("*.xml")) + list(
        (APP / "src/main/icon").glob("*.svg"),
    )
    for path in files:
        parse_resource_file(path)


def check_manifest_and_icon_sources() -> None:
    manifest_path = APP / "src/main/AndroidManifest.xml"
    manifest = parse_resource_file(manifest_path)
    application = manifest.find("application")
    if application is None:
        fail("AndroidManifest.xml has no application element")
    if application.attrib.get(ANDROID_NS + "name") != ".FuyuApplication":
        fail("manifest does not name FuyuApplication")
    if application.attrib.get(ANDROID_NS + "icon") != "@mipmap/ic_fuyu":
        fail("manifest launcher icon is not @mipmap/ic_fuyu")
    if application.attrib.get(ANDROID_NS + "roundIcon") != "@mipmap/ic_fuyu_round":
        fail("manifest round icon is not @mipmap/ic_fuyu_round")

    icon_root = APP / "src/main/icon"
    legacy = parse_resource_file(icon_root / "ic_fuyu.svg")
    foreground = parse_resource_file(icon_root / "ic_fuyu_foreground.svg")
    if legacy.attrib.get("viewBox") != "0 0 100 100":
        fail("regular icon source is not cropped to the 100x100 artwork")
    if foreground.attrib.get("viewBox") != "0 0 108 108":
        fail("adaptive foreground must use a 108x108 canvas")
    background_rect = next((node for node in legacy.iter() if node.tag.endswith("rect")), None)
    if (
        background_rect is None
        or background_rect.attrib.get("width") != "100"
        or background_rect.attrib.get("height") != "100"
        or background_rect.attrib.get("rx") != "22"
        or background_rect.attrib.get("fill", "").lower() != "#0f1b3d"
    ):
        fail("regular icon source must keep its rounded #0f1b3d square")
    safe_transform = next(
        (
            node.attrib.get("transform")
            for node in foreground.iter()
            if node.tag.endswith("g") and node.attrib.get("transform")
        ),
        None,
    )
    if safe_transform != "translate(21 21) scale(.66)":
        fail("adaptive foreground must retain the centered 66% safe-zone transform")
    for path, root in (
        (icon_root / "ic_fuyu.svg", legacy),
        (icon_root / "ic_fuyu_foreground.svg", foreground),
    ):
        if "冬" not in path.read_text():
            fail(f"winter glyph is missing from {path.relative_to(ROOT)}")
        uses = [node for node in root.iter() if node.tag.endswith("use")]
        if len(uses) != 3:
            fail(f"{path.relative_to(ROOT)} must preserve all three bell references")
        text_nodes = [node for node in root.iter() if node.tag.endswith("text")]
        if len(text_nodes) != 1 or text_nodes[0].attrib.get("font-family") != "Noto Sans CJK JP":
            fail(f"{path.relative_to(ROOT)} does not explicitly use the verified CJK font")

    adaptive_path = RESOURCE_ROOT / "mipmap-anydpi-v26/ic_fuyu.xml"
    round_path = RESOURCE_ROOT / "mipmap-anydpi-v26/ic_fuyu_round.xml"
    for path in (adaptive_path, round_path):
        root = parse_resource_file(path)
        if root.tag != "adaptive-icon":
            fail(f"{path.relative_to(ROOT)} is not an adaptive icon")
        background = root.find("background")
        foreground_node = root.find("foreground")
        if background is None or background.attrib.get(ANDROID_NS + "drawable") != "@color/fuyu_icon_background":
            fail(f"{path.relative_to(ROOT)} has the wrong background layer")
        if foreground_node is None or foreground_node.attrib.get(ANDROID_NS + "drawable") != "@mipmap/ic_fuyu_foreground":
            fail(f"{path.relative_to(ROOT)} has the wrong foreground layer")

    colors = parse_resource_file(RESOURCE_ROOT / "values/fuyu_icon.xml")
    color = next((node for node in colors.findall("color") if node.attrib.get("name") == "fuyu_icon_background"), None)
    if color is None or (color.text or "").strip().lower() != "#0f1b3d":
        fail("adaptive icon background must be #0f1b3d")
    old_book = RESOURCE_ROOT / "drawable/ic_fuyu.xml"
    if old_book.exists():
        fail("obsolete book launcher icon still exists")


def check_workflow_paths() -> None:
    workflow = WORKFLOW.read_text()
    match = re.search(r"required_files=\(\n(.*?)\n\s*\)", workflow, re.DOTALL)
    if not match:
        fail("workflow required_files list was not found")
    required = re.findall(r"^\s+([A-Za-z0-9_./-]+)\s*$", match.group(1), re.MULTILINE)
    missing = [path for path in required if not (ROOT / path).is_file()]
    if missing:
        fail(f"workflow requires missing project files: {missing}")
    if "workflow_dispatch:" not in workflow:
        fail("debug workflow is not manually dispatched")
    if not re.search(r"^  push:\n    branches:\n      - main\n    paths:", workflow, re.MULTILINE):
        fail("debug workflow must check relevant changes pushed to main")
    for trigger in ("pull_request:", "schedule:"):
        if re.search(rf"^  {re.escape(trigger)}", workflow, re.MULTILINE):
            fail(f"unexpected automatic workflow trigger: {trigger}")


def check_app_wiring() -> None:
    def source(relative: str) -> str:
        path = APP / relative
        try:
            return path.read_text()
        except OSError as error:
            fail(f"cannot read {path.relative_to(ROOT)}: {error}")

    application = source("src/main/kotlin/dev/fuyu/app/FuyuApplication.kt")
    module = source("src/main/kotlin/dev/fuyu/app/di/AppModule.kt")
    activity = source("src/main/kotlin/dev/fuyu/app/MainActivity.kt")
    root = source("src/main/kotlin/dev/fuyu/app/ui/FuyuRoot.kt")
    settings = source("src/main/kotlin/dev/fuyu/app/ui/settings/SettingsScreen.kt")
    navigation = source("src/main/kotlin/dev/fuyu/app/domain/navigation/NavigationRules.kt")
    preferences = source("src/main/kotlin/dev/fuyu/app/data/AppThemePrefs.kt")
    category_repository = source("src/main/kotlin/dev/fuyu/app/data/CategoryRepository.kt")
    database = source("src/main/kotlin/dev/fuyu/app/data/FuyuDatabase.kt")

    for token in ("startKoin", "androidContext(this@FuyuApplication)", "modules(appModule)"):
        if token not in application:
            fail(f"Application DI startup is missing {token!r}")
    for token in (
        "single { AppThemePrefs(androidContext()) }",
        "single { FuyuDatabase(androidContext()) }",
        "single { CategoryRepository(get()) }",
        "viewModelOf(::MainViewModel)",
        "viewModelOf(::LibraryViewModel)",
        "viewModelOf(::SettingsViewModel)",
    ):
        if token not in module:
            fail(f"Koin module is missing {token!r}")
    if "FuyuTheme(themePrefs) { FuyuRoot() }" not in activity:
        fail("MainActivity does not connect the singleton preferences, theme, and root")

    for tab in ("HISTORY", "LIBRARY", "FEED", "SOURCES", "SETTINGS"):
        if f"const val {tab} =" not in navigation:
            fail(f"stable navigation ID {tab} is missing")
    for token in (
        "stateHolder.SaveableStateProvider(selectedTab)",
        "MainTabIds.LIBRARY -> LibraryScreen",
        "MainTabIds.SETTINGS -> SettingsScreen",
        "FuyuSettingsPageIds.HOME",
    ):
        if token not in root:
            fail(f"root navigation is missing {token!r}")
    for page in ("APPEARANCE", "NAVIGATION", "ABOUT"):
        if f"const val {page} =" not in root or f"FuyuSettingsPageIds.{page} ->" not in settings:
            fail(f"settings route {page} is not wired from the root to its screen")

    for token in ("getSharedPreferences(", "putString(", "putInt(", "putBoolean("):
        if token not in preferences:
            fail(f"persistent settings are missing {token!r}")
    for token in ("SQLiteOpenHelper(", "insertCategory(", "renameCategory(", "deleteCategory(", "writeCategoryOrder("):
        if token not in database:
            fail(f"SQLite category storage is missing {token!r}")
    for token in ("database.insertCategory(", "database.renameCategory(", "database.deleteCategory(", "database.writeCategoryOrder("):
        if token not in category_repository:
            fail(f"category repository is missing {token!r}")

    build = (APP / "build.gradle.kts").read_text()
    if 'versionCode = 2' not in build or 'versionName = "0.2.0"' not in build:
        fail("Android versionCode/versionName do not match the F02 release candidate")


def check_generated_icons() -> None:
    for density, (legacy_size, foreground_size) in EXPECTED_DENSITIES.items():
        directory = RESOURCE_ROOT / f"mipmap-{density}"
        expected = {
            "ic_fuyu.png": legacy_size,
            "ic_fuyu_round.png": legacy_size,
            "ic_fuyu_foreground.png": foreground_size,
        }
        for filename, size in expected.items():
            path = directory / filename
            try:
                data = path.read_bytes()
            except OSError:
                fail(f"generated icon is missing: {path.relative_to(ROOT)}")
            if len(data) < 24 or data[:8] != b"\x89PNG\r\n\x1a\n":
                fail(f"generated icon is not a PNG: {path.relative_to(ROOT)}")
            width, height = struct.unpack(">II", data[16:24])
            if (width, height) != (size, size):
                fail(f"{path.relative_to(ROOT)} is {width}x{height}, expected {size}x{size}")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--generated-icons", action="store_true")
    args = parser.parse_args()

    check_xml()
    check_localized_strings()
    check_manifest_and_icon_sources()
    check_workflow_paths()
    check_app_wiring()
    if args.generated_icons:
        check_generated_icons()
    print("Resource, localization, launcher, workflow, and app-wiring checks passed.")


if __name__ == "__main__":
    main()
