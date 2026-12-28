#!/usr/bin/env bash
set -euo pipefail
umask 077
repo=Xiaoyue01-prop/XiaoYiBrowser-
folder="$HOME/.summit-passkey-lab"
for tool in gh openssl keytool base64; do
    command -v "$tool" >/dev/null || { echo "Thiếu $tool. Trong Termux cài gh, openssl-tool, openjdk-17 và coreutils."; exit 1; }
done
names=$(gh secret list --repo "$repo" --json name --jq '.[].name')
if grep -Eq '^SUMMIT_LAB_(KEYSTORE_B64|PASSWORD)$' <<<"$names"; then
    echo "Đã có secret Lab. Dừng để tránh ghi đè."
    exit 1
fi
if [[ ! -e "$folder" ]]; then
    mkdir "$folder"
    openssl rand -hex 32 > "$folder/password"
    keytool -genkeypair -storetype PKCS12 -keystore "$folder/lab.p12" -storepass:file "$folder/password" \
        -alias lab -keyalg EC -groupname secp256r1 -validity 3650 -dname 'CN=Summit Passkey Lab Test Only'
fi
keytool -list -alias lab -keystore "$folder/lab.p12" -storepass:file "$folder/password" >/dev/null
gh secret set SUMMIT_LAB_PASSWORD --repo "$repo" < "$folder/password"
base64 < "$folder/lab.p12" | tr -d '\n' | gh secret set SUMMIT_LAB_KEYSTORE_B64 --repo "$repo"
echo "Đã lưu hai secret cho Lab. Giữ bản sao riêng tư của $folder."
