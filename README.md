<div align="center">

# Mizu 水

**Keep every drop.**

<p align="center">
  <a href="https://github.com/harshbachun/mizu/releases/latest"><img alt="Release v3.0.1" src="docs/images/badge-release.svg?v=1"></a>
  <a href="#android"><img alt="Android 11+" src="docs/images/badge-android.svg?v=1"></a>
  <a href="native-android"><img alt="Kotlin .kt" src="docs/images/badge-kotlin.svg?v=1"></a>
  <a href="#development"><img alt="Tests 55/55" src="docs/images/badge-tests.svg?v=1"></a>
  <a href="LICENSE"><img alt="Licence MIT" src="docs/images/badge-licence.svg?v=1"></a>
</p>

<img src="docs/images/demo-spill-v2.gif" alt="Mizu demo at night: speeding up to 89 km/h, swerving until water splashes over the rim and the cup drops to 96%, then braking" width="270">

<p align="center">
  <a href="https://github.com/harshbachun/mizu/releases/latest"><img alt="Download APK" src="docs/images/download-button.svg?v=1"></a>
</p>

*Free · No account · No ads · Android 11 or later*

</div>

Mizu is a driving-smoothness trainer inspired by the water-cup technique from *Initial D*.

A paper cup of water sits in your car's cup holder. As the car accelerates, brakes, corners and moves over uneven roads, the water responds to its movement. Drive too aggressively and it spills.

Mizu turns this simple idea into an interactive driving experience, using simulated fluid physics and your phone's sensors to help you understand how smoothly you drive.

## Why Mizu?

- **Comfortable passengers.** Smooth inputs are the difference between a relaxing ride and a carsick one.
- **Better driving habits.** Gentle braking and steady cornering are what driving instructors teach, and Mizu shows them to you as they happen.
- **Lower running costs.** Driving smoothly uses less fuel and wears your brakes and tyres less.
- **It's fun.** Try to finish a drive without losing a drop.

<p align="center">
  <img src="docs/images/android-main-night-v2.png" alt="Main driving screen at night: the cup sits full in the cup holder" width="240">
  &nbsp;
  <img src="docs/images/android-spill-v2.png" alt="Water splashing over the rim during a hard swerve at 60 km/h" width="240">
  &nbsp;
  <img src="docs/images/android-main-day-v2.png" alt="Main driving screen in the day theme" width="240">
</p>

## Features

- **Realistic water simulation** - A shallow-water model simulates 265 ml of water inside a paper cup, including inertia, waves, oscillation and spilling.
- **Live motion tracking** - Uses your phone's accelerometer to detect vehicle movement.
- **GPS speed tracking** - Displays your current driving speed.
- **Driving history** - Records distance, duration, peak G-force and spills.
- **Drive logs** - Review individual drives, share summaries and export log files.
- **Background tracking** - Continues monitoring while the app is minimised or the screen is off.
- **Haptic feedback** - Provides physical feedback during the driving experience.

## Platforms

### Android

Mizu is available as two Android implementations:

- **Native Android app** - Mizu 3.0.1, built with Kotlin and Material 3.
- **Capacitor app** - The web application packaged for Android.

Both can be installed independently.

Requirements:
- Android 11 or later.
- Device with an accelerometer.
- Location permission for GPS speed tracking.
- Notification permission for background tracking notifications.


### Web preview

The web application includes a simulated driving environment.

- Keyboard and Xbox controller support.
- Simulated vehicle movement.
- Animated water simulation.
- iPhone and Android device-frame previews.
- Full-screen app layout.

Add `?app` to the URL to open the full-screen app layout.

<p align="center">
  <img src="docs/images/web-preview-v2.png" alt="Web preview: the app in an iPhone frame beside the keyboard and Xbox controller legend" width="640">
</p>

### iPhone

An iPhone version is not available yet.

See [`docs/research/iPhone build.md`](docs/research/iPhone%20build.md) for research into the available options, costs and recommended approach.

## Getting started

### Web application

**Requirements:** Node.js 22 or later.

```bash
cd app
npm install
npm run dev
```

Open the local address:

```text
http://localhost:5173
```

To open the full-screen app layout:

```text
http://localhost:5173/?app
```

### Android installation

Download the latest APK from [Releases](../../releases/latest) and install it on your Android device.

Alternatively, install it using ADB:

```bash
adb install -r mizu-3.0.1.apk
```

On your phone, the application is called **Mizu 水**.

For the best experience:
1. Mount your phone securely in portrait orientation, with the screen facing you.
2. Keep the phone stationary briefly after launching the app.
3. Allow location and notification permissions when prompted.
4. Keep the phone mounted while driving.

Mizu measures the phone's resting orientation to establish its reference level. If the phone moves in its mount, it can recalibrate automatically at the next stop. You can also tap the cup to recalibrate manually.

## Using Mizu

### Driving

A drive starts when your speed exceeds 10 km/h and ends after one minute of being stopped.

During a drive, Mizu monitors vehicle movement and records the session.

The driving interface keeps the cup and speed visible while its controls are dimmed and ignore taps.

### Drive history

Tap **Mizu 水** in the top-left corner to open Settings.

From there, you can access:

- Drive history.
- Distance and duration.
- Peak G-force and spill count.
- Individual drive logs.
- Share and export options.
- Background tracking settings.
- Live tracking log.

Exported files are saved to `Downloads/Mizu`.

### Background tracking

Mizu can continue tracking with the app minimised or the screen turned off.

A persistent notification indicates that tracking is active and provides an option to stop it.

Background tracking stops automatically after 10 minutes of being parked. It can also be disabled in Settings.

## Development

### Web application

```bash
cd app

npm install
npm test
npm run build
```

The test suite includes 55 headless tests covering physics, sensors, controller input and UI.

The production build is generated in:

```text
app/dist
```

### Native Android application

**Requirements:**
- JDK 17 or later.
- Android SDK.
- Android API 37.
- `ANDROID_HOME` configured, or `sdk.dir` set in `native-android/local.properties`.

Run the unit tests:

```bash
cd native-android
./gradlew testDebugUnitTest
```

Build the release APK:

```bash
./gradlew assembleRelease
```

The generated APK is located at:

```text
native-android/app/build/outputs/apk/release/app-release.apk
```

#### Signing

The APK is signed using a development key by default.

Before publishing through an app store, sign the application using your own release key.

Create `native-android/keystore.properties` (this file is gitignored):

```properties
storeFile=/path/to/your.jks
storePassword=...
keyAlias=...
keyPassword=...
```

#### Emulator testing

Recent Android emulator images do not allow GPS speed to be simulated directly.

Debug builds support a test broadcast:

```bash
adb shell am broadcast -a com.mizu.nativeapp.FAKE_SPEED --ef kmh 60
```

To return to GPS speed:

```bash
adb shell am broadcast -a com.mizu.nativeapp.FAKE_SPEED --ef kmh -1
```

This functionality is not included in release builds.

## Project structure

| Directory | Description |
|---|---|
| [`app/`](app) | Vite + TypeScript web application using Canvas 2D, with Capacitor Android support. |
| [`native-android/`](native-android) | Native Kotlin Android application, including drive history and background tracking. |
| [`releases/`](releases) | Ready-to-install Android APK releases. |
| [`docs/`](docs) | Design notes, testing logs and research. |

## Licence and acknowledgements

Mizu's original source code is distributed under the **MIT License**.

Third-party assets, libraries and trademarks remain subject to their respective licences and terms.

- [`LICENSE`](LICENSE) — Project licence.
- [`CREDITS.md`](CREDITS.md) — Third-party acknowledgements and attribution.

---

**Mizu 水 - Keep every drop.**
