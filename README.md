# Mizu 水

Keep every drop. A paper cup of water sits in your car's cup holder, and the water moves with the car. Brake, accelerate or corner too hard and it spills.

Mizu is a driving-smoothness trainer based on the old street-racing trick of driving with a full cup of water. The water is simulated as real fluid: a shallow-water model of a 265 ml paper cup that sloshes at the cup's real frequency (about 3.4 Hz). Your phone's accelerometer drives it, and GPS gives your speed.

| Folder | What it is |
|---|---|
| [`app/`](app) | The web app (Vite + TypeScript, Canvas 2D). Runs in a browser with a demo car, and on Android through Capacitor (`app/android`, package `com.mizu.watercup`). |
| [`native-android/`](native-android) | **Mizu 水 3.0.0**, the Android app: the same app rewritten natively in Kotlin, with drive history and background tracking, in Material 3 (package `com.mizu.nativeapp`). It installs alongside the Capacitor app. |
| [`releases/`](releases) | Ready-to-install APK of the Android app. |
| [`docs/`](docs) | Design notes, the test log, and research (water engines, the water-cup technique, building for iPhone). |

## Install on Android

Download the APK from the [latest release](../../releases/latest) to the phone and open it. You'll need to allow installing apps from that source. Or install it from a computer:

```
adb install -r mizu-3.0.0.apk
```

On the phone the app is called **Mizu 水**.

Android 11 or later, with an accelerometer. Allow location (for speed) and notifications (for the tracking notice). Put the phone in a mount, portrait, screen towards you, and keep it still for a moment at launch. Mizu measures how the phone sits and treats that as level. Mizu measures it again by itself if the phone moves in the mount, at the next stop. Tap the cup to measure again by hand.

**Using it:**
- Tap **Mizu 水** at the top left for Settings: your drive history (distance, time, peak g, spills), each drive's log with Share and Save file (to Downloads/Mizu), background tracking, and the live log.
- A drive starts above 10 km/h and ends after a minute stopped. Drives are saved on the phone, each with its own log.
- Mizu keeps tracking with the app closed or the screen off, with a notification you can stop it from. It stops by itself after 10 minutes parked. Turn it off in Settings.
- While you drive, the buttons dim and ignore taps; the speed and the cup stay.

The APK is signed with a development key. Before publishing to a store, sign it with your own key (see [`native-android`](#native-android-app)).

## Web preview

Needs Node 22 or later.

```
cd app
npm install
npm run dev
```

Open http://localhost:5173. In the browser a demo car drives itself: the keyboard or an Xbox controller drives it, and you can switch between iPhone and Android phone frames. Add `?app` to the URL for the full-screen app layout.

```
npm test          # 55 headless tests (physics, sensors, controller, UI)
npm run build     # type check + production build into app/dist
```

## Native Android app

Needs JDK 17+ (Android Studio's bundled JBR works) and the Android SDK (API 37). Set `ANDROID_HOME`, or put `sdk.dir=...` in `native-android/local.properties`.

```
cd native-android
./gradlew testDebugUnitTest      # 19 physics, sensor and mount tests on the JVM
./gradlew assembleRelease        # app/build/outputs/apk/release/app-release.apk
```

To sign with your own key, create `native-android/keystore.properties` (it's gitignored):

```
storeFile=/path/to/your.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Without it, release builds are signed with the machine's debug key.

**What's different from the web app:**
- it keeps tracking in the background (a foreground service), and saves drives as files;
- the accelerometer is read directly at 100 Hz;
- haptics use Android's own slider and threshold effects;
- the controller rumbles on a spill;
- the simulation runs on its own thread at a fixed 120 Hz; the screen is one hardware-accelerated view that draws it;
- the interface is Material 3 (Material Components for Android 1.14, the Expressive theme): Settings and drive pages follow the wallpaper's colours on Android 12 and later, and the main screen keeps Mizu's water blue;
- the APK is about 1.8 MB (Material brings AppCompat; it was 160 KB with plain views).

Testing on the emulator: its GPS can't be driven on recent images, so debug builds accept a fake speed: `adb shell am broadcast -a com.mizu.nativeapp.FAKE_SPEED --ef kmh 60` (−1 returns to GPS). Release builds don't have this.

## iPhone

Not built yet. See [`docs/research/iPhone build.md`](docs/research/iPhone%20build.md) for the options, costs and the recommended path. In short: it needs Xcode, which means a Mac or a cloud Mac. The first step would be a Capacitor iOS wrapper of the web app.

## Credits

- Water model, rendering and app code: original to this project.
- Xbox button icons (`app/public/xbox/`) and the phone frames (`app/public/*-frame.svg`) come from third-party design kits. They keep their original licences. Xbox is a trademark of Microsoft.
