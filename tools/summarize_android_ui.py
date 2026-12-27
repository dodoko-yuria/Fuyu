#!/usr/bin/env python3
"""Count executed Android instrumentation tests from Gradle's JUnit XML results."""
import pathlib
import sys
import xml.etree.ElementTree as ET

files = sorted(pathlib.Path(sys.argv[1]).rglob("*.xml"))
if not files:
    raise SystemExit("No Android test results found")
counts = dict(tests=0, skipped=0, failures=0, errors=0)
for file in files:
    root = ET.parse(file).getroot()
    suites = [root] if root.tag == "testsuite" else list(root.findall("testsuite"))
    for suite in suites:
        for key in counts:
            counts[key] += int(suite.get(key, "0"))
executed = counts["tests"] - counts["skipped"]
passed = executed - counts["failures"] - counts["errors"]
print(f"passed={passed} skipped={counts['skipped']} failed={counts['failures'] + counts['errors']} executed={executed}")
if executed <= 0 or passed <= 0 or counts["failures"] or counts["errors"]:
    raise SystemExit("Android instrumentation did not pass")
