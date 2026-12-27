#!/usr/bin/env bash
# Tests, builds and signs a release in Docker, see docs/releasing.md.
set -euo pipefail
cd "$(dirname "$0")/.."
[ -f signing/release.keystore ] || { echo "The key is missing: signing/release.keystore" >&2; exit 1; }
version=$(sed -n 's/^app.versionName=//p' gradle.properties)

docker/run.sh sh -c 'set -a; . signing/passwords.env; KEYSTORE_FILE=/work/signing/release.keystore; set +a
    ./gradlew --console=plain --no-configuration-cache :app:testDebugUnitTest :app:assembleRelease :app:bundleRelease'

mkdir -p release
cp app/build/outputs/apk/release/app-release.apk "release/qernel-voice-$version.apk"
cp app/build/outputs/bundle/release/app-release.aab "release/qernel-voice-$version.aab"
docker/run.sh sh -c 'set -e; . signing/passwords.env; export STORE_PASS
    apk=$1; tools=$ANDROID_HOME/build-tools/37.0.0
    key=$(keytool -list -v -keystore signing/release.keystore -storepass:env STORE_PASS | sed -n "s/.*SHA256: //p" | tr -d : | tr A-F a-f)
    $tools/apksigner verify --print-certs "$apk" | grep -q "SHA-256 digest: $key" || { echo "Signed with another key" >&2; exit 1; }
    if $tools/aapt2 dump permissions "$apk" | grep -q "android.permission.INTERNET"; then echo "The app must not have internet access" >&2; exit 1; fi
    $tools/zipalign -c -P 16 4 "$apk"
    $tools/aapt2 dump badging "$apk" | grep -E "^package|^application-label:"' sh "release/qernel-voice-$version.apk"
(cd release && sha256sum "qernel-voice-$version".* > SHA256SUMS && ls -l)
