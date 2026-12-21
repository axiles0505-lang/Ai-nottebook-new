#!/usr/bin/env bash
# AI Health preview signing; caller supplies a securely provisioned existing key.
# No key generation, no fallback signer, no publication on mismatch.
set -euo pipefail
umask 077
die() { printf '%s\n' "$1" >&2; exit 1; }
[[ $# == 3 ]] || die 'Usage: bash scripts/sign-health-preview.sh INPUT.apk OUTPUT.apk VERSION_CODE'
input=$1
output=$2
version=$3
[[ "$version" =~ ^[1-9][0-9]*$ ]] || die 'Invalid version code'
[[ -f "$input" && ! -e "$output" && ! -L "$output" ]] || die 'Input missing or output already exists'
: "${AI_HEALTH_KEYSTORE:?Secure keystore path required}"
: "${AI_HEALTH_KEY_ALIAS:?Key alias required}"
: "${AI_HEALTH_STORE_PASS:?Keystore password required}"
: "${AI_HEALTH_KEY_PASS:?Key password required}"
: "${AI_HEALTH_EXPECTED_SIGNER_SHA256:?Trusted signer fingerprint required}"
[[ -f "$AI_HEALTH_KEYSTORE" ]] || die 'Keystore not found'
expected=$(printf '%s' "$AI_HEALTH_EXPECTED_SIGNER_SHA256" | tr -d '[:space:]:' | tr '[:upper:]' '[:lower:]')
[[ "$expected" =~ ^[0-9a-f]{64}$ ]] || die 'Invalid trusted fingerprint'
signer_tool=${APKSIGNER:-apksigner}
aapt_tool=${AAPT:-aapt}
check_identity() {
  local badging
  badging=$("$aapt_tool" dump badging "$1")
  grep -Eq "^package: name='com[.]tt[.]aihealth[.]preview15' versionCode='$version' " <<< "$badging" || die 'Unexpected package or version'
}
check_identity "$input"
# The temporary APK is never published. Passwords are read via environment, not argv.
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
candidate="$work/signed.apk"
"$signer_tool" sign --ks "$AI_HEALTH_KEYSTORE" --ks-key-alias "$AI_HEALTH_KEY_ALIAS" --ks-pass env:AI_HEALTH_STORE_PASS --key-pass env:AI_HEALTH_KEY_PASS --out "$candidate" "$input"
check_identity "$candidate"
verification=$("$signer_tool" verify --verbose --print-certs "$candidate")
grep -Fxq 'Number of signers: 1' <<< "$verification" || die 'Unexpected signer count'
actual=$(awk '/^(Signer #1 certificate SHA-256 digest:|V[1234]([.][0-9]+)? Signer: certificate SHA-256 digest:)/ {print $NF}' <<< "$verification" | tr '[:upper:]' '[:lower:]' | sort -u)
[[ "$actual" == "$expected" ]] || die 'Signer does not match trusted certificate'
# Refuse to overwrite any existing output, including one created during verification.
(set -o noclobber; cat "$candidate" > "$output") || die 'Could not create verified output'
printf 'Preview package and trusted signer verified: %s\n' "$actual"
printf 'Device upgrade compatibility still requires an installation test.\n'
