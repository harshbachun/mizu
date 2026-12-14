# Mizu 水

**Keep every drop.**

Mizu is a driving-smoothness trainer inspired by the water cup technique from *Initial D*. It turns a simple paper cup of water into a visual measure of how smoothly you drive.

Accelerate, brake or corner too aggressively, and the water spills. Drive smoothly, and every drop stays inside.

The goal isn't to drive slower. It's to drive better.

<!-- TODO: Add main application screenshot here -->
<!-- Suggested: Main driving screen showing the animated water cup -->

## Features

- **Realistic water simulation** — A virtual 265 ml paper cup with dynamic fluid movement, waves and spilling.
- **Live motion tracking** — Uses your phone's accelerometer to capture vehicle movement.
- **Speed tracking** — GPS-based speed measurement.
- **Driving history** — Review journeys, distance, duration, peak G-force and spills.
- **Detailed drive logs** — Inspect individual sessions and export or share their records.
- **Background tracking** — Continue recording journeys with the screen off.
- **Haptic feedback** — Feel important events through your device.

<!-- TODO: Add screenshots of water simulation, spilling and driving statistics -->

## Platforms

### Android

Mizu is available as a native Android application and a Capacitor-based web application.

The native version includes background tracking, drive history, detailed logs and haptic feedback.

**Requirements:** Android 11 or later and an accelerometer. Location access is required for speed tracking.

<!-- TODO: Add Android application screenshots -->
<!-- Suggested: Main screen, Settings, Drive History and Drive Details -->

### Web

A browser-based version featuring a simulated vehicle, interactive controls and support for Xbox controllers.

It also provides device-frame previews for iPhone and Android layouts.

<!-- TODO: Add browser preview screenshot -->

### iOS

Not available yet. An iOS version is planned, with the existing web application serving as the starting point.

See [`docs/research/iPhone build.md`](docs/research/iPhone%20build.md) for development considerations.

## Getting Started

### Web Preview

Requires Node.js 22 or later.

```bash
cd app
npm install
npm run dev
```

Open `http://localhost:5173`.

Add `?app` for the full-screen application layout.

### Android

Download the latest APK from [Releases](../../releases/latest) and install it on your device.

Alternatively:

```bash
adb install -r mizu-3.0.0.apk
```

For Android development and build instructions, see [`native-android/`](native-android/).

## Project Structure

| Directory | Description |
|---|---|
| `app/` | Web application and Capacitor Android version |
| `native-android/` | Native Android application |
| `releases/` | Ready-to-install APK releases |
| `docs/` | Research, design notes and development documentation |

## Testing & Development

**Web application**
```bash
cd app
npm test
npm run build
```

**Native Android**
```bash
cd native-android
./gradlew testDebugUnitTest
./gradlew assembleRelease
```

## Credits

- Water simulation, rendering and application code: Original project development.
- Phone frames and Xbox button icons: Third-party design assets, retaining their respective licences.
- Xbox is a trademark of Microsoft.

---

*Inspired by the water cup technique from Initial D. Not affiliated with or endorsed by the creators of Initial D.*
