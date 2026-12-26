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
    store_password="${FUYU_KEY_PASSWORD:-}"
    key_password="$store_password"
    alias_name="${FUYU_KEY_ALIAS:-fuyu}"
elif [[ -n "${KEYSTORE_BASE64:-}" ]]; then
    encoded="$KEYSTORE_BASE64"
    store_password="${KEYSTORE_PASSWORD:-}"
    key_password="${KEY_PASSWORD:-$store_password}"
    alias_name="${KEY_ALIAS:-fuyu}"
elif [[ -n "${SAKURA_KEYSTORE_BASE64:-}" ]]; then
    encoded="$SAKURA_KEYSTORE_BASE64"
    store_password="${SAKURA_KEY_PASSWORD:-}"
    key_password="$store_password"
    alias_name="${FUYU_KEY_ALIAS:-sakura}"
else
    if [[ -n "${FUYU_KEY_PASSWORD:-}${SAKURA_KEY_PASSWORD:-}${FUYU_KEY_ALIAS:-}${KEY_PASSWORD:-}${KEYSTORE_PASSWORD:-}${KEY_ALIAS:-}" ]]; then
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

if [[ -z "$store_password" || -z "$key_password" ]]; then
    echo "::error::The keystore password and key password are required."
    exit 1
fi
for value in "$store_password" "$key_password" "$alias_name"; do
    if [[ "$value" == *$'\n'* || "$value" == *$'\r'* ]]; then
        echo "::error::Signing settings must not contain line breaks."
        exit 1
    fi
done

: "${RUNNER_TEMP:?RUNNER_TEMP is required}"
: "${GITHUB_ENV:?GITHUB_ENV is required}"
key_file="$RUNNER_TEMP/fuyu.jks"
umask 077
if ! printf '%s' "$encoded" | base64 --decode > "$key_file" || [[ ! -s "$key_file" ]]; then
    echo "::error::Could not decode the signing keystore."
    exit 1
fi

export FUYU_STORE_PASSWORD="$store_password" FUYU_KEY_PASSWORD="$key_password"
if ! keytool -list -keystore "$key_file" -storepass:env FUYU_STORE_PASSWORD -alias "$alias_name" > /dev/null 2>&1; then
    echo "::error::Could not open the keystore with the configured store password and alias."
    exit 1
fi

{
    printf 'FUYU_KEYSTORE_FILE=%s\n' "$key_file"
    printf 'FUYU_STORE_PASSWORD=%s\n' "$store_password"
    printf 'FUYU_KEY_PASSWORD=%s\n' "$key_password"
    printf 'FUYU_KEY_ALIAS=%s\n' "$alias_name"
} >> "$GITHUB_ENV"
echo "Configured signing keystore and alias verified."
