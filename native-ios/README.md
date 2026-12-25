# Mizu 水 for iPhone

The cup of water, as a native iPhone app: Swift, Metal and SwiftUI, with no web view and no third-party code. The same water, sensors, scene and settings as the Android app 3.0.4 in `native-android/`.

Needs iOS 17 or later. On iOS 26 the controls are Liquid Glass.

## Put it on an iPhone from Windows

You need the file `mizu-ios.ipa`, a USB cable, an Apple ID and [Sideloadly](https://sideloadly.io). A free Apple ID is enough.

1. Install Sideloadly from its own site, plug the iPhone in, and tap **Trust** on the phone.
2. Drag `mizu-ios.ipa` into Sideloadly, enter your Apple ID and press **Start**. It signs the app as yours and installs it. Sideloadly is a third-party tool, so a spare Apple ID is the safer choice.
3. On the phone, open **Settings → General → VPN & Device Management**, tap your Apple ID and choose **Trust**.
4. If the phone asks for Developer Mode, turn it on in **Settings → Privacy & Security → Developer Mode** and restart.
5. Open Mizu, and allow location while using the app: that is where speed comes from.

With a free Apple ID the app stops opening after 7 days. Installing it again the same way brings it back with its drives kept. Sideloadly can also renew it by itself while the phone is on the same Wi-Fi as the PC. Apple allows three such apps on a phone at a time.

## How it's built

| Folder | What's in it |
|---|---|
| `Mizu/Sim` | The water (a 40 × 40 height field at 120 steps a second), drops, calibration |
| `Mizu/Sensors` | Accelerometer, GPS speed, the mount check, drive statistics |
| `Mizu/Engine` | Ties those together; drive recorder, log, chime, haptics |
| `Mizu/Render` | The scene as triangles, drawn by Metal in one pass |
| `Mizu/UI` | The frame loop, instruments, controls and settings |
| `MizuTests` | The Android app's physics tests, plus the renderer and the recorder |

What keeps it light:

- **One drawing pass, no images.** Everything in the scene is triangles with coloured corners, smoothed by the GPU's 4× multisampling. The parts that don't move are built once. On a phone the smoothing buffers live in the GPU's own memory and take no RAM.
- **Every frame shows the same movement.** The display sets the pace, up to 120 frames a second, and each frame advances the water by a whole number of steps.
- **Nothing drawn while nothing moves.** With the car parked and the water still, it only looks for motion 30 times a second.
- **Moving instruments bypass SwiftUI.** The needle and the g-meter are Core Animation layers told directly where to be.

## Build it

There's no Mac in this project, so `.github/workflows/ios.yml` builds it on GitHub's: every push to the `ios-app` branch makes an unsigned `.ipa`, runs the tests in the simulator and takes pictures of every look. They're in the run's `mizu-ios` download.

On a Mac: open `Mizu.xcodeproj` in Xcode 26, choose your team under Signing, and run.

The simulator has no motion sensor, so there the app makes up a drive. Choose one with a launch argument: `-drive parked`, `cruise`, `corner`, `brake` or `fast`. That code isn't in the app that goes on a phone.

## Not here yet

- Game controller support (the Android app's refill and calibrate buttons, and rumble).
