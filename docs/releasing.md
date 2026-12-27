# Releasing

1. Raise `app.versionName` and `app.versionCode` in `gradle.properties`.
2. Describe the changes in `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` (at most 500 characters).
3. Run `tools/fetch_model.sh` once, then `tools/release.sh`. It tests, builds and signs in Docker, checks the result, and leaves these files in `release/`:
   - `qernel-voice-<version>.apk` to install directly,
   - `qernel-voice-<version>.aab` for Google Play,
   - `SHA256SUMS`.

## The key

`tools/make_key.sh` makes the key in `signing/`, which git ignores. Android only installs an update that is signed with the same key as the version before. **Keep a copy of the folder `signing/` in a safe place outside this computer, and never publish it.** Without it, nobody can update the APKs that were given out.

## Google Play

- **Privacy policy**: `PRIVACY.md`. **Data safety**: no data is collected or shared.
- **Foreground service, microphone**: the user dictates with the voice keyboard and may hide the keyboard while speaking, if this is turned on in the settings.
- Texts and images are in `fastlane/metadata/android`. `tools/make_store_images.py` makes the images again.

## Names that must stay

The app ID `io.github.qernellab.asrinput`, and the class names `keyboard.VoiceKeyboard` and `ui.MainActivity` in `dev.notune.transcribe`: Android remembers the keyboard that is turned on and the icon on the home screen by them.
