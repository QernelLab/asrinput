# Releasing

1. Raise `app.versionName` and `app.versionCode` in `gradle.properties`.
2. Describe the changes in `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` (at most 500 characters).
3. Run `tools/fetch_model.sh` once, then `tools/release.sh`. It tests, builds and signs in Docker, checks the result, and leaves these files in `release/`:
   - `qernel-voice-<version>.apk` to install directly,
   - `qernel-voice-<version>.aab` for Google Play,
   - `SHA256SUMS`.

## On GitHub

After every push to `main` that passes the tests, `.github/workflows/build.yml` signs the APK and publishes it in the GitHub releases:

- The pre-release `latest` always has the newest build, as `qernel-voice-latest.apk`.
- If `app.versionName` has no release yet, `v<version>` is made too, with the changelog from step 2. It is not changed afterwards.

This needs an environment `release` in the repository settings, limited to the branch `main`, with the secrets `KEYSTORE_BASE64` (from `base64 -w0 signing/release.keystore`), `STORE_PASS`, `KEY_PASS` and `KEY_ALIAS` (from `signing/passwords.env`).

## The key

`tools/make_key.sh` makes the key in `signing/`, which git ignores. Android only installs an update that is signed with the same key as the version before. **Keep a copy of the folder `signing/` in a safe place outside this computer, and never publish it.** Without it, nobody can update the APKs that were given out.

## Google Play

- [google-play.md](google-play.md) has the answers for all forms in Play Console.
- Texts and images are in `fastlane/metadata/android`. `tools/make_store_images.py` makes the images again.

## Names that must stay

The app ID `io.github.qernellab.asrinput`, and the class names `keyboard.VoiceKeyboard` and `ui.MainActivity` in `dev.notune.transcribe`: Android remembers the keyboard that is turned on and the icon on the home screen by them.
