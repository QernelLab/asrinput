#!/usr/bin/env bash
# Downloads the speech model that is included in the app. Needs curl and gzip.
set -euo pipefail

BASE=https://raw.githubusercontent.com/dkaraush/tinyasr/39021c5/models
root=$(cd "$(dirname "$0")/.." && pwd)
target=$root/app/src/main/assets/model
matches() { [ -f "$2" ] && echo "$1  $2" | sha256sum --check --status; }

fetch() {  # name, checksum, file in the app
    if matches "$2" "$target/$3"; then return; fi
    curl --fail --location --retry 5 --output "$target/$3.part" "$BASE/$1"
    matches "$2" "$target/$3.part" || { echo "Checksum mismatch: $1" >&2; exit 1; }
    mv "$target/$3.part" "$target/$3"
}

mkdir -p "$target"
# Not named .gz, because the Android build tools unpack such assets on their own.
fetch en-ru-uk.tzf.gz 5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53 included.tzgz
fetch silero_vad.onnx.gz 4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13 vad.tzgz
echo "Model ready: $target"
