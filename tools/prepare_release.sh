#!/usr/bin/env bash
set -euo pipefail

skip() {
  echo "::notice::$1"
  echo "publish=false" >> "$GITHUB_OUTPUT"
  exit 0
}

fail() {
  echo "::error::$1" >&2
  exit 1
}

[[ "$GITHUB_REF" == refs/heads/main ]] || fail "Релизы публикуются только из main"
gradle=app/build.gradle.kts
version=$(sed -nE 's/^[[:space:]]*versionName[[:space:]]*=[[:space:]]*"([0-9.]+)"[[:space:]]*$/\1/p' "$gradle")
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail "Ожидается одна версия X.Y.Z"
next="${version%.*}.$((10#${version##*.} + 1))"
refs=$(git ls-remote --refs origin refs/heads/main "refs/tags/v$version" "refs/tags/v$next")
grep -Fxq "$(git rev-parse HEAD)"$'\trefs/heads/main' <<< "$refs" ||
  skip "main уже обновлена. Используйте последний коммит."

if grep -Fq $'\t'"refs/tags/v$version" <<< "$refs"; then
  [[ "$GITHUB_EVENT_NAME" == workflow_dispatch ]] || skip "v$version уже опубликована"
  notes=$(awk '
    /^##[[:space:]]/ {
      active = /^## Unreleased[[:space:]]*$/
      if (active && ++count > 1) exit 1
      next
    }
    active && /[^[:space:]]/ { print }
  ' CHANGELOG.md) || fail "Проверьте разделы Unreleased в CHANGELOG.md"
  [[ -n "$notes" ]] || skip "Нет записей в Unreleased для нового релиза"
  if grep -Fq $'\t'"refs/tags/v$next" <<< "$refs"; then
    fail "Тег v$next уже существует"
  fi
  if grep -Eq "^##[[:space:]]+v?${next//./[.]}([[:space:]:]|$)" CHANGELOG.md; then
    fail "В CHANGELOG.md уже есть раздел $next"
  fi

  sed -i -E "/^[[:space:]]*versionName[[:space:]]*=/s/\"${version//./[.]}\"/\"$next\"/" "$gradle"
  sed -i "s/^## Unreleased[[:space:]]*$/## Unreleased\\n\\n## $next/" CHANGELOG.md
  git -c user.name='github-actions[bot]' \
      -c user.email='41898282+github-actions[bot]@users.noreply.github.com' \
      commit -m "Release v$next" -- "$gradle" CHANGELOG.md
  # GITHUB_TOKEN does not trigger a second push workflow.
  git push origin HEAD:refs/heads/main
fi

# Retry an untagged version as-is, including after a failed build.
echo "revision=$(git rev-parse HEAD)" >> "$GITHUB_OUTPUT"
echo "publish=true" >> "$GITHUB_OUTPUT"
