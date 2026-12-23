#!/usr/bin/env bash
# Zipalign + sign a release APK with the permanent keystore (v1 + v2 + v3).
# Usage: scripts/sign-release.sh <input.apk> <output.apk>
# Reads signing values from env or from ./signing.env (gitignored).
set -euo pipefail
IN="${1:?input apk}"
OUT="${2:?output apk}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
if [ -f "$ROOT/signing.env" ]; then
  set -a
  # shellcheck disable=SC1091
  . "$ROOT/signing.env"
  set +a
fi
if [ -n "${JAVA_HOME:-}" ]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
BT="$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1)"
if [ -z "$BT" ]; then echo "Android build-tools not found (ANDROID_HOME=$SDK)" >&2; exit 1; fi
TMP="$(mktemp -d)"
"$BT/zipalign" -f -p 4 "$IN" "$TMP/aligned.apk"
"$BT/apksigner" sign \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --ks "${SKINMAKER_SIGNING_KEYSTORE_PATH:?keystore path}" \
  --ks-key-alias "${SKINMAKER_SIGNING_KEY_ALIAS:-skinsmith}" \
  --ks-pass "pass:${SKINMAKER_SIGNING_STORE_PASSWORD:?store password}" \
  --key-pass "pass:${SKINMAKER_SIGNING_KEY_PASSWORD:-${SKINMAKER_SIGNING_STORE_PASSWORD}}" \
  --min-sdk-version 26 \
  --out "$OUT" "$TMP/aligned.apk"
"$BT/zipalign" -c -p 4 "$OUT"
"$BT/apksigner" verify --min-sdk-version 23 --verbose --print-certs "$OUT" | head -12
rm -rf "$TMP"
