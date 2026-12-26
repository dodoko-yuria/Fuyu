#!/usr/bin/env bash
# Prepare a signing key without printing secret values.
set -euo pipefail

mode="${1:-}"
if [[ "$mode" != "optional" && "$mode" != "required" ]]; then
    echo "::error::Expected optional or required signing mode."
    exit 1
fi

if [[ -n "${FUYU_KEYSTORE_BASE64:-}" ]]; then
    encoded="$FUYU_KEYSTORE_BASE64"
    password="${FUYU_KEY_PASSWORD:-}"
    alias_name="${FUYU_KEY_ALIAS:-fuyu}"
elif [[ -n "${SAKURA_KEYSTORE_BASE64:-}" ]]; then
    encoded="$SAKURA_KEYSTORE_BASE64"
    password="${SAKURA_KEY_PASSWORD:-}"
    alias_name="${FUYU_KEY_ALIAS:-sakura}"
else
    if [[ -n "${FUYU_KEY_PASSWORD:-}${SAKURA_KEY_PASSWORD:-}${FUYU_KEY_ALIAS:-}" ]]; then
        echo "::error::A signing password or alias is configured without a keystore."
        exit 1
    fi
    if [[ "$mode" == "required" ]]; then
        echo "::error::A signing keystore and password are required."
        exit 1
    fi
    echo "Signing secret is absent. Using the default debug key."
    exit 0
fi

if [[ -z "$password" || "$password" == *$'\n'* || "$password" == *$'\r'* || "$alias_name" == *$'\n'* || "$alias_name" == *$'\r'* ]]; then
    echo "::error::The signing password is missing or signing settings contain a line break."
    exit 1
fi

: "${RUNNER_TEMP:?RUNNER_TEMP is required}"
: "${GITHUB_ENV:?GITHUB_ENV is required}"
key_file="$RUNNER_TEMP/fuyu.jks"
if ! printf '%s' "$encoded" | base64 --decode > "$key_file" || [[ ! -s "$key_file" ]]; then
    echo "::error::Could not decode the signing keystore."
    exit 1
fi

export FUYU_KEY_PASSWORD="$password"
if ! keytool -list -keystore "$key_file" -storepass:env FUYU_KEY_PASSWORD -alias "$alias_name" > /dev/null 2>&1; then
    echo "::error::Could not open the keystore with the configured password and alias."
    exit 1
fi

{
    printf 'FUYU_KEYSTORE_FILE=%s\n' "$key_file"
    printf 'FUYU_KEY_PASSWORD=%s\n' "$password"
    printf 'FUYU_KEY_ALIAS=%s\n' "$alias_name"
} >> "$GITHUB_ENV"
echo "Configured signing keystore and alias verified."
