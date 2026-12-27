#!/usr/bin/env bash
set -euo pipefail
signer="$ANDROID_HOME/build-tools/37.0.0/apksigner"
keydir=$(mktemp -d)
trap 'rm -f "$keydir/lab.p12"; rmdir "$keydir"' EXIT
export LAB_PASS=$(openssl rand -hex 32)
keytool -genkeypair -keystore "$keydir/lab.p12" -storepass:env LAB_PASS \
    -alias lab -keyalg EC -groupname secp256r1 -validity 365 -dname 'CN=Summit Passkey Lab Test Only'
mkdir -p dist
apk=dist/Summit-Passkey-Lab.apk
"$signer" sign --ks "$keydir/lab.p12" --ks-pass env:LAB_PASS --v4-signing-enabled false \
    --out "$apk" build/outputs/apk/release/*-unsigned.apk
digest=$("$signer" verify --print-certs "$apk" | awk '/certificate SHA-256 digest:/ {print $NF}')
[[ "$digest" =~ ^[[:xdigit:]]{64}$ ]]
fingerprint=$(echo "$digest" | sed -E 's/(..)/\1:/g;s/:$//' | tr 'a-f' 'A-F')
sed "s/__CERT_SHA256__/$fingerprint/" worker.js.in >dist/summit-passkey-worker.txt
grep -Fq "$fingerprint" dist/summit-passkey-worker.txt
cp README.md dist/
