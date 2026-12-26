# HandMotion AI

Native Android application (Kotlin, Jetpack Compose, CameraX, MediaPipe, Room).

This is not a website, not a PWA, and not a WebView. Gesture recognition runs on the phone. There is no cloud model and no built-in gesture catalogue.

> Users don't learn how to control HandMotion AI. HandMotion AI learns how users want to control their phones.

A movement does nothing until the user records it, the app trains a personal classifier from those repetitions, and the user assigns an action.

## What the app does

| Area | Where | Behaviour |
| --- | --- | --- |
| Gesture Studio | Studio tab | Live camera, 21-point skeleton, record 3–5 repetitions, store landmark paths plus duration, direction, speed, joint angles and wrist distances, train, preview, save |
| Actions | After training, and in Edit | Launch an installed app, play/pause media, volume, brightness, photo, system navigation, scroll, back, settings panels, accessibility actions, or a sequence of those actions |
| Sequences | Sequences tab | Gesture 1 → Gesture 2 → Gesture 3 → action, with order, max gap, required hand, confidence, repetition count, and a cancellation gesture |
| Library | Library tab | Name, landmark samples, classifier, action, training count, confidence, created date, enabled flag. Edit, duplicate, export, import, delete |
| Testing Lab | Lab tab | Expected vs detected, held-out accuracy, false detections, misses, latency, success/failure. Training repetitions are not scored |
| Listening | Settings | Foreground camera service recognises enabled gestures and runs the assigned action while the phone is in use |

## How recognition works

MediaPipe Hands finds 21 landmarks on device. Each repetition becomes a trajectory relative to the wrist at the start of the movement, scaled by hand size, so a swipe left is not the same as a swipe right and distance from the camera does not define the gesture.

Matching is dynamic time warping, 1-nearest-neighbour, against that user's templates only. The acceptance radius is learned from the training repetitions. Unknown movements are rejected. Nothing is shipped as a predefined gesture.

Accuracy in the Testing Lab is computed only on repetitions marked as held-out tests. If there are none, the lab says accuracy is not measured. It does not call a gesture 100% accurate from the samples that trained it.

The same math is in `tools/handmotion_classifier_test.py`. On synthetic swipes, a pinch, and a fist it reported 20/20 held-out recognitions, 0 false detections, and it rejected an untrained circular movement. That is an algorithm check, not a claim about a particular person's hand on a particular phone. See `tools/classifier_validation_report.txt`.

## Build an APK you can install

This repository does not contain a compiled APK. The Android SDK, JDK, and the Google/Maven/Gradle download hosts were not available in the environment where the project was written, so the APK has to be built on a machine that has them. The steps below produce an installable APK.

### 1. Tools

- Android Studio Iguana (2023.2.1) or newer, or the command-line SDK
- JDK 17
- Android SDK 34
- A phone running Android 7.0 or newer (API 24). A physical phone is required to judge hand tracking. An emulator without a real hand will not produce landmarks.

### 2. Download the hand model

The model is not in git and the app does not download it at runtime. From this `android/` directory:

```bash
bash scripts/fetch_models.sh
```

That writes `app/src/main/assets/hand_landmarker.task`. The build refuses to package an APK if the file is missing.

### 3. Gradle wrapper

`gradle/wrapper/gradle-wrapper.properties` pins Gradle 8.4. The binary `gradle-wrapper.jar` is not in the tree. Android Studio recreates it when you open the project. From a machine that already has Gradle:

```bash
cd android
gradle wrapper --gradle-version 8.4
```

### 4. Build

Open the `android/` folder in Android Studio and let it sync, or:

```bash
cd android
./gradlew assembleDebug
```

Debug APK:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Release APK (signed with the debug key if you have not created `keystore.properties`, so it can be installed):

```bash
./gradlew assembleRelease
```

```text
app/build/outputs/apk/release/app-release.apk
```

For a key you intend to keep across updates, copy `keystore.properties.example` to `keystore.properties`, create the keystore, and build release again. **Keep that same key.** Android will not update an install onto a different signature, and uninstalling deletes the gesture database unless you exported it first.

### 5. Install on a phone

Enable Developer options and USB debugging, then:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Use `-r` to replace an existing install **with the same signature**. That keeps `handmotion.db`.

## What to check on the phone

The APK was not installed or exercised on a device from the environment that produced this project. After you install it, walk through this:

1. Open HandMotion AI and allow the camera. Frames stay on the phone.
2. Studio → Create New Gesture. Confirm the skeleton tracks your hand.
3. Record the same movement 4 or 5 times. Review should show duration, direction, and speed for each take.
4. Analyze and train. The preview must not describe training repetitions as a perfect accuracy score. With 4 or 5 takes, the last one is held out.
5. Assign an action, for example volume up, and save.
6. Force-stop the app, open it again. The gesture, its samples, and the action are still in Library.
7. Testing Lab: perform the gesture. Confirm expected vs detected, latency, and success or failure. Save one attempt as a held-out test. The accuracy card must count only those held-out tests.
8. Library → Export all. Delete the gesture. Import the file. The gesture comes back as a new copy and does not wipe others.
9. Settings → enable HandMotion AI under Accessibility if you assigned Back, Home, Scroll, or similar.
10. Settings → Listen in the background. Leave the app and perform the gesture. The assigned action should run. Stop listening from the notification when finished.
11. Build an update with the **same signing key**, install it over the existing app, and confirm the library is still there.

## Permissions

| Permission | Why |
| --- | --- |
| Camera | Learn and recognise gestures. Required. |
| Notifications | The listening service shows an ongoing notification. |
| Accessibility service | Back, Home, Recents, scroll, notifications, split screen. Off until you enable it. |
| Modify system settings | Brightness only. |
| Overlay | Not required. |

There is no `INTERNET` permission. Recognition does not call a server.

## Persistence

Gestures, samples, classifiers, sequences, and assigned actions are stored in Room database `handmotion.db`. The journal mode is truncate so the file is self-contained. Auto Backup and Android 12+ device transfer include that database and `handmotion_prefs`. Schema changes must add a Room migration. The database is never wiped on upgrade.

Export writes a JSON file you can keep yourself. Import assigns new ids so it cannot overwrite a gesture you already have.

## Project map

```text
app/src/main/java/com/handmotion/ai/
  domain/          gesture, sample, action, and sequence models
  ml/              features, DTW classifier, segmenter, sequence runtime
  data/            Room database and import/export
  camera/          CameraX preview pipeline
  action/          accessibility bridge and action execution
  service/         foreground recognition service
  ui/              Studio, Library, Sequences, Testing Lab, Settings
scripts/fetch_models.sh
tools/handmotion_classifier_test.py
```

Run the algorithm check without Android:

```bash
python3 tools/handmotion_classifier_test.py
```

Unit tests covering the same ideas live in `app/src/test/java/com/handmotion/ai/ml/DtwClassifierTest.kt` and run with `./gradlew testDebugUnitTest` once the SDK is installed.
