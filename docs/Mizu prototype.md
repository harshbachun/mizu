# Mizu: prototype 0.2

A browser prototype of the *Initial D* water-cup technique: a paper cup of water in a moving car. Keep every drop inside.

Background: [[Research/Water cup technique]] · Engine research: [[Research/Water engine repos]]

## Run it
```powershell
npm run dev --prefix app
```
Then open http://localhost:5173. Add `?model=v1` to start on the old water model, or `?device=android` / `?device=iphone` to pick the phone frame.

Tests (headless, about 30 s; add a word to run only matching tests, e.g. `npm test --prefix app -- spill`):
```powershell
npm test --prefix app
```
`app/scripts/eval.mjs` runs a one-off experiment module against the real sources. The latest test run is in [[Test log]].

## Android app
The Android app wraps the web app with Capacitor 9.2: the same code runs full screen in a native shell. The project is in `app/android`; the package is `com.mizu.watercup`.

**Since 13 Dec the app uses the phone's real sensors, not the demo car.** Motion sensors were out of scope until then; the user moved them in. The water follows the real car, felt through the phone's accelerometer, and the speed comes from GPS. The web preview keeps the demo car (keys, legend, Xbox controller). Add `?sensors` in a browser to run the sensor path there; it does nothing on a desktop without an accelerometer.

- **Forces (`input/motion.ts`):**
  - **Readings:** the accelerometer (`devicemotion`, about 60 per second, gravity included), smoothed by two low-pass stages of about 2 Hz each (80 ms time constants). Driving forces are slower than that and pass through. A hand or engine shake near the water's own slosh frequency (3.4 Hz) is cut to about a quarter, so it can't keep the water ringing.
  - **Mount frame:** measured while the car stands still, for 1.5 s. The average reading is "up". Forward is assumed: out of the back of the phone when it stands in a mount with the screen towards you, or the top of the phone when it lies flat. Right follows from those two. Each reading is then turned into the same sideways, forwards and vertical g that the demo car produces.
- **Calibration:** runs automatically once the phone is still after launch (see the mount watch below), and again whenever you tap the cup. With sensors it measures the mount frame and doesn't subtract a force offset (`Calibration.captureOffset = false`). If the readings varied more than 0.5 m/s² while measuring, the log warns that the phone was moving.
- **Mount watch (`vehicle/mountWatch.ts`):** the mount is measured automatically once the phone is still. It's measured again when it stops fitting: noisy, moved more than 10° at a stop, or after the background in another position. Meanwhile the water is held level, so a stale mount can't empty the cup. Details in [[Test log]].
- **Drive summary (`vehicle/driveStats.ts`):** each drive (above 10 km/h until a minute stopped) is logged with distance, time, peak brake/accel/side g, sloshing time and spills.
- **Speed (`input/gps.ts`):** from GPS (`watchPosition`, high accuracy), eased over 0.5 s because fixes arrive about once a second. Until there's a fix with a speed, the gauge shows "–" and the road stands still. The app asks for location permission at first launch.
- **The car (`vehicle/sensorCar.ts`):** the same interface as the demo car (`vehicle/types.ts`, `Car`), so the scene and HUD don't care which drives them. The camera's pitch, roll and bob, and the road's bend, follow the measured forces.
- **Controller in the app:** it no longer drives. A and B still answer dialogs, and Menu/Y refills the cup.
- **Diagnostics (sensor mode):**
  - **Stats:** motion rate, live forces, mount noise, and GPS status and accuracy.
  - **Log:** sensor on (or missing), the measured mount, and GPS status changes.

Build a debug APK after any web change. The first line rebuilds the web app and copies it into the Android project:
```powershell
npm run build --prefix app; npx cap sync android --prefix app
```
```powershell
$env:JAVA_HOME="C:\Program Files\Android\Android Studio\jbr"; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; cd app\android; .\gradlew assembleDebug
```
The APK lands in `app/android/app/build/outputs/apk/debug/app-debug.apk`. To install it on a phone connected over USB debugging, run `adb install -r <apk>` with the SDK's `platform-tools\adb.exe`. When more than one device is connected, add `-s <serial>`. You can also open `app/android` in Android Studio and press Run.

- **App mode:** when Mizu runs natively, or with `?app` in a browser, it drops the phone frame, fake status bar, camera, home handle and legend, and the screen fills the display.
  - The scene's height follows the phone. A screen wider than the iPhone's shape, such as a tablet, gets an iPhone-shaped area centred.
  - Space for the camera is the WebView's reported safe area, or at least 30 pt.
- **Native shell (`MainActivity.java`):**
  - **Display:** portrait only, full screen (a swipe from the edge shows the bars for a moment), drawn under the camera cutout.
  - **Screen stays on** while driving.
  - **Vibration** permission, for the spill buzz.
  - **Location** permissions (fine and coarse), for GPS speed. GPS is marked optional.
  - **Launch screen:** Mizu's night colour rather than Capacitor's splash image.
- **Capacitor config (`app/capacitor.config.json`):** `SystemBars.hidden` is on. Without it, Capacitor's own SystemBars plugin shows the bars again as the app starts.
- **Still the Capacitor defaults:** the app icon and the name "Mizu".

## Native Android app, Mizu 水 (v3.0.4)
A second Android app, written natively in Kotlin, separate from the Capacitor one. The project is in `native-android/`; the package is `com.mizu.nativeapp` and the home-screen name is "Mizu 水" (it was "Mizu Native" until 2.2.0). It installs next to the Capacitor app (`com.mizu.watercup`), which is unchanged.

- **Same behaviour as the web app in sensor mode:** the same water model, calibration, drops, scene, cup, HUD, volume slider (50–310 ml, 250 ml default), see-through cup and calibrate dialog. The physics files are line-for-line ports of `app/src/sim`, `input/motion.ts` and `vehicle/sensorCar.ts`.
- **Why native:**
  - the accelerometer is read directly at 100 per second, rather than about 60 through the WebView;
  - haptics are plain timed pulses (`engine/Haptics.kt`), not Android's richer effects, which coin-motor phones like the A52 drop silently: slider tick 18 ms, mark 32 ms, end 55 ms, button tap 22 ms (touch feedback, follows the phone's touch-vibration settings); spill 80 ms and calibrated 35·80·35 ms (played as media, so they're felt in a mount). Where the motor has amplitude control, strength also varies by amplitude;
  - controller rumble works through the controller's own motor;
  - the APK is about 1.8 MB with Material 3 (it was 113–160 KB with plain views), against several MB for the WebView app.
- **Portrait only**, Android 11 and up (minSdk 30: it used Android 11 calls, so on Android 10 it would have crashed at launch).
- **Material 3** (since 3.0.0): Material Components for Android 1.14 with the Expressive theme (`Theme.Material3Expressive.DayNight.NoActionBar`). The colours are an M3 scheme from Mizu's water blue (#2F86C8), light and dark. On Android 12+ Settings and the drive pages take the wallpaper's colours (dynamic colour); the main screen keeps the water blue, because it's part of the scene.
- **Screen:** a tonal "Mizu 水 ›" button at the top left, on the same row as the water and see-through toggle buttons (Material icon buttons; checked, they change shape and colour); the speed gauge under it. Calibration shows as a thin progress bar inside the title button. The water panel is a Material card with a slider (50–310 ml in 5 ml steps) and the "% of the brim · cm to the rim" line. Back closes the water panel first; with it closed, Back leaves the app. Refill is a filled icon button on the bottom card. The speed gauge and the bottom card are still drawn on the canvas every frame, now as Material surfaces in the theme's colours; above 110 km/h the gauge takes the error colours.
- **Performance** (tuned on the Galaxy A52: Snapdragon 720G, Adreno 618, 1080×2400 at 90 Hz):
  - **Frame pacing:** a new frame every vsync (90 fps) while anything moves. While nothing visibly changes (parked, water still, no touch), no new frames at all: `MizuView.moving()` checks about 30 times a second whether the water, tilt, g-meter, speed or refill button moved by a third of a pixel since the last drawn frame, and a safety redraw comes once a second. A ripple draws one frame; a g-meter move draws 18 more so its trail settles. Touching, the slider and the water panel wake the loop straight away.
  - **Battery Saver or a warm phone** (thermal status moderate or worse): at most 60 fps. The window asks for 60 Hz (`preferredRefreshRate`), and the view skips vsyncs where the screen stays faster; Samsung keeps the A52 at 90 Hz whatever an app asks, so there it draws every other vsync (45 fps).
  - **GPU layers:** parts that never change (dash and holder, cup and console, the see-through cup's front) are recorded once into `RenderNode` layers and only moved; the mountain ridges are a layer redrawn only when the heading turns them.
  - **No CPU-drawn shapes per frame:** the road, guard rail, see-through water column and the waterline are GPU triangles and lines, not anti-aliased paths, which Android rasterised on the CPU and uploaded every frame. The waterline is a ribbon of triangles whose edges fade over one device pixel (anti-aliasing by hand), so it has no joints. The head bob moves in whole pixels. Dimmed buttons use a hardware layer while faded. The HUD builds no strings or objects per frame.
  - **Water physics:** the solver's hot loop runs in single precision with its constants worked out once (0.85 → 0.2–0.3 ms a step on the A52); results match the double-precision version to six decimals over a 20 s drive.
  - **Measuring:** `gradlew assembleProfile` builds a release (R8, not debuggable) that still takes the test broadcasts: `FAKE_SPEED --ef kmh N`, `LOW_POWER --ez on true`, and `PERF --ei skip N` to skip draw parts (1 scenery, 2 water layer, 4 clip, 8 dash/cup, 16 water, 32 HUD, 64 water base, 128 waterline, 256 reflections, 512 rim). The engine marks `mizu.step`, `mizu.car`, `mizu.water` and `mizu.particles` as trace sections (`atrace -a com.mizu.nativeapp gfx view`).
- **Warning chime** (`engine/Chime.kt`, web `ui/chime.ts`): an original two-tone chime made in code (B5 then G5, soft sine tones, about 0.8 s; no sound file). It plays once per spill, and while the gauge reads 110 km/h or more it repeats every 1.2 s, stopping only below 107 km/h so it doesn't flicker at the limit. On screen only. It follows the media volume (USAGE_GAME), and Settings › While driving › **Warning chime** turns it off (on by default). The gauge's red point and the chime share `SPEED_LIMIT`.
- **Scenery switch:** Settings › While driving › **Scenery** (on by default) hides the sky, mountains, road and windscreen frame. In their place is a plain backdrop in the theme's roof colour (near black at night, light grey by day), so only the dash, holder and cup show. Native: pref `scenery`, read in `MizuView.resume()` into `CupRenderer.scenery`. Web: `mizu.scenery` in localStorage (`scenery` in `render/renderer.ts`).
- **Calibrate dialog** (tap the cup): Calibrate is the primary action, a filled button beside a text Cancel (`ThemeOverlay.Mizu.Dialog.PrimaryAction` in `themes.xml`). The drive Delete dialog keeps text buttons: a destructive action isn't made the loud one.
- **Settings** (tap the title button): a large collapsing top app bar (the title scales down into the bar as you scroll: `titleCollapseMode="scale"`) over segmented lists (rows rounded as a group, as in Android 16's settings), with icons, Material switches and section headers in the primary colour.
  - **Drive history:** every drive, newest first, with distance, time, peak g and spills. A drive opens to its summary and its own log, with Share (filled button), Save file (tonal) and Delete (outlined, in the error colour, with a confirmation dialog). Saving shows a snackbar. A drive in progress shows at the top, live.
  - **Keep tracking in the background** (on by default).
  - **Live log:** everything since Mizu started, with live readings (what the old log panel showed).
  - About: the version.
- **Drives are saved** in the app's private storage, `files/drives/<id>.json` (summary) and `<id>.log` (log). Each log starts a minute before the drive. A drive in progress is saved every 30 s; if the app is killed it shows as "unfinished" with everything up to then. The newest 200 are kept.
- **Background tracking:** a foreground service (`DriveService`, type location) keeps sensors and GPS running with the app closed or the screen off. It shows a "Watching the cup" / "Drive in progress" notification with a Stop button, holds a partial wake lock (renewed every 5 s), and stops by itself after 10 minutes parked with Mizu closed. It starts when Mizu opens, if location is allowed.
- **While driving** (GPS above 10 km/h; back after 5 s below 3 km/h): the title button, toggle buttons and refill dim to 35% and ignore taps (TalkBack clicks too); an open water panel or calibrate question closes. The speed gauge, cup and card stay. Spill and calibration buzzes only happen with Mizu on screen.
- **How it runs:**
  - the simulation is `engine/Engine.kt`, on its own thread at a fixed 120 Hz, apart from any screen, so it keeps going in the background;
  - one custom `View` draws it on the hardware canvas, once per display frame: the scene in 393-wide points, the gauge and bottom card in dp. The Material controls are real views on top (`ui/Controls.kt`), placed from the same layout so they line up; they're only touched outside the engine lock, and only when something changed;
  - a light/dark switch doesn't restart the main screen: the controls are rebuilt in the new colours;
  - the water surface is one `drawVertices` call a frame.
- **Code** (`app/src/main/kotlin/com/mizu/nativeapp/`):
  - `sim/`: water, calibration, drops;
  - `sensors/`: accelerometer filter, GPS, sensor car;
  - `render/`: scene, cup;
  - `engine/`: the simulation thread and the drive recorder;
  - `ui/`: the canvas HUD (`Hud.kt`), the Material controls over it (`Controls.kt`), the log, the Material page builder (`Page.kt`);
  - `res/layout/`: the page scaffold, a list row, the drive actions, the main-screen controls;
  - `MizuView.kt`: drawing, touch, haptics;
  - `MainActivity.kt`: full screen, permissions, controller keys, rebuilding the controls on a light/dark switch;
  - `MizuApp.kt`: dynamic colour for every screen but the main one;
  - `SettingsActivity.kt`, `DriveActivity.kt`: Settings, a drive's page, the live log;
  - `DriveService.kt`: background tracking.
- **Controller:** A/B answer dialogs, Y or Menu refills, X asks to calibrate. Rumble on a spill and on calibration.
- **Log:** in Settings (each drive, and the live log), and in Logcat with the tag `Mizu` (`adb logcat -s Mizu`).
- **Tests:** 19 JVM unit tests in `app/src/test`. They check:
  - slosh frequency and damping;
  - that a hard stop spills and the drops account for the loss;
  - the ml ↔ depth maths;
  - the mount frame and the motion filter;
  - the sensor car's speed and mount check;
  - the mount watch and the drive summary.

Build and test (from `native-android/`):
```powershell
$env:JAVA_HOME="C:\Program Files\Android\Android Studio\jbr"; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew testDebugUnitTest assembleRelease
```
- **Release APK:** `app/build/outputs/apk/release/app-release.apk`. It is shrunk with R8 and signed with the machine's debug key.
  - To sign with your own key, put a `keystore.properties` file next to `settings.gradle.kts` with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. It is gitignored.
- **Testing without a phone:** the Android emulator works (`Medium_Phone_API_37.0`).
  - Fake the accelerometer with `adb emu sensor set acceleration 0:8.5:4.9`, i.e. the phone in a mount leaning back 30°. Add z for braking, e.g. `0:8.5:14` is a hard stop.
  - Fake GPS: the API 37 image ignores `adb emu geo` fixes. Debug and profile builds take `adb shell am broadcast -a com.mizu.nativeapp.FAKE_SPEED --ef kmh 60` (−1 = real GPS again). Release builds don't have this.
- iPhone: research only, in [[Research/iPhone build]].

## Controls
| Key | Xbox controller | Action |
|---|---|---|
| W / ↑ | RT (analog) | Accelerate |
| S / ↓ | LT (analog) | Brake |
| A / ← · D / → | Left stick, D-pad | Corner |
| R | A / RB | Crest (compression, then light) |
| F | B / LB | Dip (light, then bottoming out) |
| Space | Menu / Y | Reset |
| M | none | Switch the water model (v1 ↔ v2) |
| V | none | See-through cup (also the cup button, top right) |
| L | none | Live log (also in Settings; Esc closes) |
| Tap the cup | none | Calibrate. A confirmation dialog appears; A confirms and B cancels. |

The controller rumbles when water spills. The legend beside the phone is clickable. The legend's controller card always shows the mapping, with Xbox button icons from the community "Xbox Buttons in Components" kit. The icons sit straight on the card with a hairline outline, because their pale bodies are drawn for dark backgrounds. An Xbox controller has been used in a real session; see [[Test log#First real session with a controller]].

## Features
- **Light/dark** follow the system setting. Text sizes follow Dynamic Type. Reduced motion, reduced transparency and increased contrast are respected.
- **Title pill** "Mizu 水 ›" at the top left, on the same row as the water and see-through buttons (14 Dec: it replaced the big title and the status pill). It opens **Settings**: drive history (each drive opens to its summary and log, with Copy, Download and Delete), tracking, the live log and the version. Calibration shows as a thin blue line along the bottom of the pill.
- **Water state** (for the log and drive stats, no longer shown as a pill): Steady; Sloshing, water within 0.75 cm of the rim; Floating, under 0.55 g over a crest; Spilling, until 0.9 s after the last drop; Calibrating and Calibrated. Spilling and calibration count at once; otherwise a state must hold 220 ms.
- **While driving** (real sensors only; above 10 km/h, back after 5 s below 3 km/h): the title pill, buttons and refill dim to 35% and ignore taps, and an open water panel or dialog closes. The keyboard car cruises at 61 km/h, so the preview leaves the controls on.
- **Drive history:** drives are kept in localStorage (`mizu.drives`, the newest 20, 1500 log lines each), preview drives included and marked "preview". The native app keeps them as files; see [[#Native Android app, Mizu 水 (v3.0.4)]].
- **Design panel (web preview only):** "Design the home screen", under the iPhone/Android switch (or `?design` in the URL), replaces the legend with live controls (`ui/design.ts`):
  - **Scene colours:** sky (5 stops), stars, mountains, ground, road, road lines, rail, roof and pillars, for the appearance showing now; dark and light each keep their own set.
  - **Cup, water and dash colours:** one set for both appearances (`C` in `render/renderer.ts`).
  - **Positions:** cup size and position, and dash height (`LAYOUT`, in scene points).
  - **On-screen controls:** each one's visibility, position, size and opacity (title pill, speedometer, the two buttons, the bottom card).
  - **Saving:** every row has a ↺ back to its default. Changes save in the browser (`mizu.design`). Export downloads `mizu-design.json` (and copies it), holding only what differs from the defaults; Import loads one back. The native app doesn't read it; a design is baked into both apps by hand (as on 19 Dec).
- **Speed gauge** at the top left, under the title pill. It's a round glass dial with a 240° arc from 0 to 180 km/h (the car's top speed, 50 m/s), ticks every 30 km/h and the number in the middle. From 110 km/h (`SPEEDO_RED` in `ui/hud.ts`) the dial glows red: red arc, red-tinted glass and a red halo, fading in and out over 0.3 s. The bottom card now holds only the g-meter, water % and refill. The car starts at about 61 km/h; full braking takes off roughly 15 km/h per second.
- **See-through cup:** clear plastic walls show the whole water column, and the console goes semi-transparent so you can see down to the cup floor. The setting is remembered.
- **Live log** (Settings → Live log, or L): a panel over the road that leaves the cup visible, and you can keep driving with it open.
  - **Live stats:** fps, mean/p95/worst frame time, physics time, model, water %, rim margin, effective g, drops, speed, calibration, controller and canvas size.
  - **The log:** status changes, each spill (speed at start, water lost), refill and reset, see-through, model switch, calibration, controller connect and disconnect, canvas resizes, frames over 40 ms (at most one line per 2 s), page hidden or shown, and uncaught errors.
  - **Copy** puts the stats and log on the clipboard as plain text. The last 400 entries are kept, and logging continues while the panel is closed.
  - **Reading it:** times are minutes:seconds since the page loaded. A spill entry lasts as long as the state is Spilling (until 0.9 s after the last drop, plus the 220 ms settle), so one slosh is one entry. Losses show as % and ml (a full cup is about 265 ml); tiny ones read like `lost 0.03% (0.1 ml)`. *info* lines are dimmed, *warn* (spills, slow frames) is yellow, *error* is red. Paste a copied log into a note or a chat to report a problem.
- **Refill** button appears once any water is lost. It only refills the cup; Space also resets the car.
- **Preview device:** an iPhone / Android switch above the legend (outside the phone) swaps the frame. The choice is remembered (`mizu.device` in localStorage) and logged in diagnostics. It's a preview only; separate iPhone and Android apps come later.
  - **iPhone 16:** screen 393×852, Dynamic Island, iOS status bar.
  - **Android Compact:** screen 412×917 with 30 pt corners, a punch-hole camera, a Roboto-style status bar, a shorter gesture handle and a squarer bottom card (28 pt corners).
  - **Each frame wears its own app's look (14 Dec):** the iPhone keeps Liquid Glass and iOS lists. The Android frame shows the Android app's Material 3 design (3.0.0): a tonal "Mizu 水" button, tonal icon buttons that square up when on, opaque surfaces for the gauge and card, the Material slider in the water panel, a Material dialog (Calibrate filled, Cancel text), and Settings as the app's page (back arrow, large title, segmented rows with icons, filled/tonal/outlined drive buttons). Colours are the app's water-blue scheme, dark or light with the system, like the app. It's all CSS scoped to the Android frame; the g-meter takes its colours from CSS variables. The installed Capacitor app is unchanged.
  - The scene is always 393 points wide. On the wider Android screen it zooms by 412/393, and its height follows the screen, so the dashboard just runs further down; the cup, road and controls keep their layout.
- **Calibrate:** averages the felt forces for 1.5 s and treats them as level. It does very little until phone sensors exist; that is intended.
- **No key hint in the phone.** The first-run strip above the bottom card (WASD drive · RF road, or the controller glyphs) was removed on 13 Dec; the legend beside the phone lists the controls.

## How it's built
- Vite + TypeScript + Canvas 2D, no framework. The code is in `app/src`.
- `vehicle/`: turns input into accelerations in g, with a short lag. It also adds R/F pulses, road texture and random bumps.
- `input/`: `keyboard.ts` merges keys, the legend and `gamepad.ts` into one analog input.
- `sim/types.ts`: the `WaterModel` interface. Models are listed in `main.ts`.
- `sim/shallowWater.ts` (**v2, default**):
  - Shallow-water equations on a 40×40 staggered grid inside the cup circle. One solver does both the slosh and the ripples.
  - The car's acceleration pushes the water and the walls stop it, so the water piles up and sloshes back by itself.
  - The wave speed uses a deep-water effective depth, so the main slosh rings at the real ≈ 3.4 Hz for this cup. v1 used 2 Hz.
  - Mass is conserved exactly. Spills flow out over the rim like a weir, and the cup loses exactly that volume.
  - About 0.07 ms per physics step (0.10 ms in a violent slosh). Substeps follow the deepest water present, so calm water costs less.
- `sim/springSurface.ts` (v1): a damped spring for the tilt plus a separate wave heightfield. Kept for comparison.
- `sim/particles.ts`: drops thrown over the rim, drips and console splashes. `sim/calibration.ts`: the calibration offset.
- `render/`: the cup, water and scenery. Canvases draw at the screen's real resolution: devicePixelRatio × the phone frame's scale (`pixels.ts`), so on a 1.5× screen with the frame at full size the scene is 590×1278. The water surface is painted in depth bands, one fill per colour, and drops are pre-rendered sprites (see [[Test log]] for why) (`theme.ts` has the day/night palettes). `ui/`: the title pill, g-meter, water %, Settings and the drive recorder (`settings.ts`), the iOS-style alert (`alert.ts`), the cup tap (`cupTap.ts`) and the diagnostics log (`diag.ts`; `main.ts` decides what gets logged).
- Xbox button icons: `app/public/xbox/` (a, b, y, lt, rt, lb, rb, ls, dpad, menu), cut from the kit's component sheets with each icon's own clip paths. X, R stick, View and the direction variants weren't needed and weren't extracted.
- Phone frames are in `app/public/`, drawn @3x: `iphone-16-frame.svg` (screen 3 × 393×852) and `android-compact-frame.svg` (screen 3 × 412×917; its screen and camera hole are transparent, so the punch-hole camera is CSS). `main.ts` lists both in `DEVICES`; each device's screen position, corner and status-bar height are CSS variables on `.device` in `style.css`. `scenery.ts` holds the scene height (`H`), which `Renderer.setScreen` sets.

## Tuning knobs
- `vehicle/vehicle.ts`: THROTTLE_G, BRAKE_G, CORNER_G, ramp times.
- `sim/shallowWater.ts`, all in `TUNE`:
  - `freqScale`: below 1 gives lazier, bigger-looking sloshes.
  - `damp` and `drag`: how fast the water calms.
  - `nonlinear`: how much wave fronts steepen.
  - `spillK`: how fast water leaves over the rim.
  - `push`: how hard the car's acceleration pushes the water.
  - The defaults are calibrated to real water: 3.43 Hz slosh, damping ratio ≈ 0.01 (small sloshes) to 0.013 (big ones), weir spill coefficient 0.4.

## Water volume
The drop button at the top right, left of the log button, opens a slider that sets how much water is in the cup.
- **Range:** 50–310 ml in 5 ml steps. 310 ml is 5 mm below the rim; the cup holds about 320 ml to the brim. The scale under the track marks 50, 150, 250 (the default, emphasised) and 310.
- **Magnetic marks (15 Dec):** a drag that ends within 10 ml of 100, 150, 200, 250 or 300 ml lands on that mark; elsewhere it keeps 5 ml precision. The ends stay reachable (310 doesn't snap to 300). Only drags snap: arrow keys and TalkBack move in plain 5 ml steps, or they would stick on a mark. The rule is `snapFill` in `ui/fill.ts` (web) and `engine/Engine.kt` (native), with a test in each.
- **Default:** 250 ml, 7.1 cm deep, 1.9 cm below the rim. The panel shows ml, the percentage of a brim-full cup and the distance to the rim.
- **Live:** the surface keeps its waves, and the new amount counts as 100%, which refills also return to. Remembered as `mizu.fillMl`, in ml; the old `mizu.fill` setting in cm is ignored.
- **Haptics while sliding, like detents:**
  - a light 18 ms tick at every 10 ml, in either direction;
  - 32 ms when landing on a 50 ml mark (100–300, the default included);
  - 55 ms at either end.
  - Lengths are in `HAPTIC` (`ui/haptics.ts`), the same as the native app's. Coin motors need 15–20 ms to be felt; the old 5–14 ms pulses did nothing on the A52.
  - They use the phone's vibration, so browsers only allow them after a real tap.
- **Closing:** tap outside the panel or press Escape. Opening it closes the log.
- **Code:** `WaterModel.setFill(level)`; `mlAt` and `levelFor` convert between ml and depth (the cup is a frustum); `fillHaptic` in `main.ts`; the range, marks and `snapFill` in `ui/fill.ts`.
