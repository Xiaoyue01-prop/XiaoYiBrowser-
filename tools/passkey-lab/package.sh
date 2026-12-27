#!/usr/bin/env bash
set -euo pipefail
signer="$ANDROID_HOME/build-tools/37.0.0/apksigner"
umask 077
: "${SUMMIT_LAB_KEYSTORE_B64:?Missing Summit Lab signing key. See tools/passkey-lab/README.md}"
: "${SUMMIT_LAB_PASSWORD:?Missing Summit Lab signing password}"
keydir=$(mktemp -d)
trap 'rm -f "$keydir/lab.p12"; rmdir "$keydir"' EXIT
printf '%s' "$SUMMIT_LAB_KEYSTORE_B64" | base64 -d > "$keydir/lab.p12"
unset SUMMIT_LAB_KEYSTORE_B64
mkdir -p dist
apk=dist/Summit-Passkey-Lab.apk
"$signer" sign --ks "$keydir/lab.p12" --ks-pass env:SUMMIT_LAB_PASSWORD --ks-key-alias lab --v4-signing-enabled false \
    --out "$apk" build/outputs/apk/release/*-unsigned.apk
digest=$("$signer" verify --print-certs "$apk" | awk '/certificate SHA-256 digest:/ {print $NF}')
[[ "$digest" =~ ^[[:xdigit:]]{64}$ ]]
fingerprint=$(echo "$digest" | sed -E 's/(..)/\1:/g;s/:$//' | tr 'a-f' 'A-F')
sed "s/__CERT_SHA256__/$fingerprint/" worker.js.in >dist/summit-passkey-worker.txt
grep -Fq "$fingerprint" dist/summit-passkey-worker.txt
cp README.md dist/
