---
name: Fuyu release
description: Prepare and verify Fuyu version bumps, CHANGELOG entries, and GitHub releases
---

# Fuyu release

Fuyu releases are automated by `.github/workflows/release.yml` with `tools/prepare_release.sh`.

## Release rules (from tools/prepare_release.sh and release.yml)

- Releases only from `main`; tags are `vX.Y.Z` matching `versionName` in `app/build.gradle.kts`.
- `versionName` is a single numeric `X.Y.Z` string in `app/build.gradle.kts`.
- `CHANGELOG.md` has `## Unreleased` followed by version sections `## X.Y.Z` (no leading `v` required in section; regex allows optional `v`).
- Release notes are the body under the matching `## X.Y.Z` section; must be non-empty.
- `versionCode` is `git show -s --format=%ct HEAD` minus 1577836800 — never edit manually.
- If `versionName` has an untagged version, pushing `main` (touching `app/build.gradle.kts`) publishes it.
- If that version is already tagged and the workflow is manually dispatched (`workflow_dispatch`), `prepare_release.sh` bumps the patch version (`X.Y.(Z+1)`), adds a new `## next` heading after `## Unreleased`, commits `Release v<next>` with the GitHub Actions bot, pushes to `main`, and publishes. It fails if `Unreleased` is empty or the next section already exists.
- Release build requires signing secrets (`KEYSTORE_BASE64`/`FUYU_*`/`SAKURA_*` variants) and publishes a **draft** GitHub release with `Fuyu-vX.Y.Z-<abi>.apk` files plus `release-notes.md`.

## Preparation checklist

1. Ensure all user-visible changes are described under `## Unreleased` in `CHANGELOG.md`.
2. If cutting a specific version now: set `versionName = "X.Y.Z"` in `app/build.gradle.kts` and rename/move the `## Unreleased` content under a new `## X.Y.Z` section (keep `## Unreleased` heading for future notes).
3. Confirm the version tag does not already exist:
   ```sh
   gh release view vX.Y.Z -R dodoko-yuria/Fuyu
   gh api repos/dodoko-yuria/Fuyu/git/matching-refs/tags/vX.Y.Z
   ```
4. Do not commit, push, or dispatch the release workflow unless the user explicitly asks.
5. After the user pushes/triggers, verify with `gh run list -R dodoko-yuria/Fuyu` and `gh run view <id> -R dodoko-yuria/Fuyu`.

## Common pitfalls

- Exactly one `## Unreleased` section is allowed; `prepare_release.sh` fails on duplicates.
- A tag `vX.Y.Z` existing without a release blocks republishing that version on push.
- Signing secrets take precedence in order: `FUYU_*` over `SAKURA_*` over generic `KEYSTORE_*`/`KEY_*`.
