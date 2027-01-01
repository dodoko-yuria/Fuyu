---
description: Review Fuyu changes or a PR with repository-specific checks
---

Review the changes for `dodoko-yuria/Fuyu` (use `gh pr view`/`gh pr diff` or `gh run view` as needed).

Check especially: Kotlin/Compose correctness, GPL SPDX headers, Russian default strings and `values-en` parity, backup/compatibility impact, port documentation updates if sources were adapted, pinned parser dependency untouched, and whether CI status matches the changes. Report findings by severity with file/line references. Do not modify anything.

Target: $ARGUMENTS
