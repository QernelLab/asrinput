# Google Play: what to enter

Play Console changes its forms now and then; the answers stay the same.

## Create the app

| Field | Answer |
|---|---|
| App name | Qernel Voice: Offline Typing |
| Default language | English (United States) |
| App or game, price | App, free |
| Category | Tools |

## Store listing

Everything is in `fastlane/metadata/android/en-US`:

| Field | File |
|---|---|
| Short description | `short_description.txt` |
| Full description | `full_description.txt` |
| App icon | `images/icon.png` |
| Feature graphic | `images/featureGraphic.png` |
| Phone screenshots | `images/phoneScreenshots/`, still to be made |
| Release notes | `changelogs/<versionCode>.txt` |

## App content

| Form | Answer |
|---|---|
| Privacy policy | https://github.com/QernelLab/asrinput/blob/main/PRIVACY.md |
| Ads | No |
| App access | All functions are available without an account |
| Data safety: does the app collect or share user data? | No. Speech is processed only on the phone and never sent anywhere. The app uses the internet only to download speech models from GitHub when the user taps one, and sends no user data with that. |
| Government app, financial features, health | No, none |
| Target audience | 18 and over is the simplest choice; younger groups bring more rules |
| Content rating | Category "Utility"; answer every question about content with no |

## Foreground service: microphone

**Use:** voice recording in the background, started by the user.

**Description:**

> Qernel Voice is a voice keyboard. The user taps the record button to dictate. If the user has turned on "Keep recording when hidden", the dictation continues after the keyboard is closed. A notification shows the recording and has a Stop button. Audio is turned into text on the device and is never stored or sent.

**If the task is deferred or interrupted:**

> The words that the user is speaking at that moment are lost.

**Video:** record the screen of the phone, upload it to YouTube as "unlisted" and enter the link:

1. In the app, open the settings and turn on "Keep recording when hidden".
2. Open a text field, switch to Qernel Voice and tap the record button.
3. Speak, then close the keyboard while recording.
4. Pull down the notifications: the recording is shown. Tap Stop.
5. Go back to the text field and open the keyboard: it offers the text.

## Order

1. The source and `PRIVACY.md` must be public on the branch `main` first, or the links lead nowhere.
2. Upload `release/qernel-voice-<version>.aab` to *Internal testing* and invite friends by email.
3. For personal developer accounts created after 13 November 2023: a closed test with at least 12 testers for 14 days in a row, then apply for production.
