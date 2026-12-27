# Qernel Voice

**Offline voice typing for Android.** A voice keyboard with on-device Automatic Speech Recognition (ASR): speak, and the words appear in any app while you talk. Speech never leaves the phone: the app only goes online to download speech models that you choose. It has no account and no tracking, and it never stores recordings.

## What it does

- **Live typing**: words appear while you speak, and correct themselves until the phrase is finished
- **Works next to your keyboard**: speak with Qernel Voice, type with Gboard, Samsung Keyboard or any other
- **Language key**: switch the language, and the speech model with it, right on the keyboard
- **38 speech models** from [tinyasr](https://github.com/dkaraush/tinyasr), about 30 to 40 MB each. English, Russian and Ukrainian are included; the others are downloaded in the app with one tap, or imported from a file.
- **Quick corrections**: slide along the space bar to move the cursor, and from backspace to the left to delete words
- **Private**: speech is recognized on the phone and never sent anywhere. The internet permission is only used to download models. Dictation cannot be started in fields that are marked as password fields.

The app is available in English, German, Spanish, Catalan, French, Italian, Portuguese and Russian. It needs Android 8 or newer and a 64-bit processor.

## How to use it

1. Install the app, allow the microphone and turn on the keyboard **Qernel Voice**. The start page leads through it.
2. Tap a text field, then the keyboard symbol at the bottom edge of the screen, and choose **Qernel Voice**.
3. Tap the big button and speak. Tap it again when you are done.
4. The keyboard key brings you back to your usual keyboard.

The microphone key of Gboard and Samsung Keyboard only works with the voice input of Google or Samsung; no other app can change that. In HeliBoard, FlorisBoard, AnySoftKeyboard and Unexpected Keyboard, the microphone key opens Qernel Voice.

## Automatic Speech Recognition (ASR)

The recognition runs on the phone with [tinyasr](https://github.com/dkaraush/tinyasr), a small library written in Rust with 4-bit models. A recognition listens for one language, which you choose on the keyboard. "Automatic" uses the language of the phone.

"Speech model" in the app lists all models and has a speed test. On a Galaxy S24 Ultra, 11 seconds of speech took 6.7 seconds of work on one processor core, so the text keeps up with the voice.

## Building

With Docker, nothing else has to be installed:

```sh
git clone https://github.com/QernelLab/asrinput.git
cd asrinput
tools/fetch_model.sh             # downloads the included model, 35 MB
docker/run.sh --build-image      # once; accepts the Android SDK licenses
docker/run.sh ./gradlew :app:assembleDebug
```

Without it you need JDK 17 or newer, the Android SDK with NDK 28.2.13676358 and CMake 3.22.1, and Rust 1.85 or newer with the targets `aarch64-linux-android` and `x86_64-linux-android`.

## Tests

```sh
docker/run.sh ./gradlew :app:testDebugUnitTest

# On a device or emulator. The import test needs the model en-fa of tinyasr:
adb push en-fa.tzf.gz /data/local/tmp/
./gradlew :app:connectedDebugAndroidTest
```

The tests on the device play the part of other apps and replace the microphone with a recording, so they need no sound.

## Code

Everything is in `app/src/main/kotlin/dev/notune/transcribe`:

| Package | |
|---|---|
| `keyboard` | the voice keyboard, and how words get into a text field while they are spoken |
| `dictation` | a recording and how it becomes text; text that could not be inserted |
| `engine` | the one loaded model, and what it reports |
| `audio` | microphone, resampling, audio focus |
| `models` | the list of models, download, import, speed test |
| `ui`, `settings` | the screens of the app |

`app/src/main/cpp/native.cpp` connects Kotlin with tinyasr, which is in `third_party/tinyasr`. Releases are described in [docs/releasing.md](docs/releasing.md).

## License and thanks

GNU General Public License, version 3 or later, see [LICENSE](LICENSE).

Qernel Voice is made from [Offline Voice Input](https://github.com/notune/android_transcribe_app) by Noah Mühl (Apache License 2.0, see [NOTICE](NOTICE) and [LICENSE-APACHE](LICENSE-APACHE)) and recognizes speech with tinyasr by dkaraush (GPL-3.0-or-later). All parts are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
