#!/usr/bin/env bash
# Makes the key that signs the releases. Once and never again, see docs/releasing.md.
set -euo pipefail
cd "$(dirname "$0")/.."
if [ -e signing ]; then echo "There already is a folder signing/. It is not touched." >&2; exit 1; fi
umask 077
mkdir signing
password=$(head -c 24 /dev/urandom | base64 | tr -d '/+=')
printf 'STORE_PASS=%s\nKEY_PASS=%s\nKEY_ALIAS=qernelvoice\n' "$password" "$password" > signing/passwords.env
docker/run.sh sh -c '. signing/passwords.env; export STORE_PASS
    umask 077; keytool -genkeypair -keystore signing/release.keystore -storetype PKCS12 -storepass:env STORE_PASS \
        -alias "$KEY_ALIAS" -keyalg RSA -keysize 4096 -validity 18250 -dname "CN=Qernel Voice, O=QernelLab"'
echo "Made signing/. Copy this folder to a safe place outside this computer now."
