---
description: Prepare Fuyu release notes and version bump checklist
agent: plan
---

Review the current release state of `dodoko-yuria/Fuyu` via `gh` and the repository files (`app/build.gradle.kts`, `CHANGELOG.md`, `tools/prepare_release.sh`, `.github/workflows/release.yml`).

Check `versionName`, existing tags/releases, and `## Unreleased` entries. Propose the exact version bump and CHANGELOG section needed for the next release, following the `fuyu-release` skill. Do not edit files, commit, push, tag, or trigger workflows unless explicitly told to apply the changes.

Additional instruction: $ARGUMENTS
