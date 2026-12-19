# Test log: overnight run, 13 Dec 2026

Unattended testing, bug fixing and optimisation on [[Mizu prototype]], 01:29–02:08. One hour was planned; it stopped about 20 minutes early once the remaining ideas were giving little. Nothing new was added; every change is a fix or a speed-up.

*Later the same day: the canvas resolution change, a diagnostics log and the first real controller session are at the end, under [[#After the run]].*

**Result:** 9 bugs fixed. A calm frame went from 37.5 ms to 8.4 ms. The median frame in the random driving soak went from 12.4 ms to 8.5 ms. 41 automated tests pass, plus `tsc` and the production build.

## How to rerun
```powershell
npm test --prefix app
```
- 41 tests run headless in Node through Vite in about 30 s, with no new dependencies.
- `npm test --prefix app -- spill` runs only the tests whose name contains "spill".
- `node app/scripts/eval.mjs some-experiment.mjs` runs a one-off experiment against the real sources.

## Bugs found and fixed
| # | Bug | How it showed | Fix |
|---|---|---|---|
| 1 | Water left the cup with no spill event (v2) | The cup lost water with no drops and no "Spill" pill. The rim check and the spill detector sampled different radii. | Spill events now come from the rim cells that actually lose the water, in 72 angle bins. |
| 2 | The crest clamp deleted water (v2) | Violent input shaved the crest off and that volume vanished. | Clamping now moves water around and never removes it. Only water over the rim leaves. |
| 3 | Calibration landed as a jolt | When sampling finished, the offset switched on in one step and kicked the water. It could spill. | The offset eases in over 0.35 s. |
| 4 | Drops falling back into the cup ran down the outside wall | A drop landing inside the opening turned into a runner on the outer wall. | It rejoins the water instead. |
| 5 | Water drifted out of the cup on bumps | The water layer missed the head-bob shake, which reaches about 21 px on big bumps. | The water layer gets the same shake as the scene. |
| 6 | Bottom card overflowed at large text sizes | At 125% text and above, speed and water % pushed out of the card. | Capped sizes. Checked at 16, 20, 24 and 28 px root size. |
| 7 | Refill also reset the car | The Refill button sent a full reset, so the car dropped back to its start speed. | Refill only refills the cup; Space still resets everything. |
| 8 | Reopening the dialog during its fade-out made it invisible but still modal | The old fade finished and hid the new dialog, which kept blocking every key with nothing on screen. Reproduced in the browser. | The fade-out no longer hides a dialog that reopened. Focus also returns to the right control. |
| 9 | Console error on load | `navigator.vibrate` ran before the user had touched the page, and Chrome logs an error for that. | Haptics wait until the page has had a user interaction. |

## Optimisations
Measured in the preview pane. It refreshes at 240 Hz, so frame times come in steps of 4.17 ms (8.3 ms means 120 fps). A phone has 16.7 ms at 60 Hz or 8.3 ms at 120 Hz.

| What | Before | After |
|---|---|---|
| Water physics step (v2) | 0.10 ms | 0.065 ms calm, 0.10 ms violent. The grid is built once as typed arrays, and substeps follow the deepest water present. |
| Frame, calm water | 37.5 ms | 8.4 ms |
| Water surface fills per frame | 147 | 17 calm, 31 sloshing. Painted in 8 depth bands, one fill per colour. |
| Surface fill GPU time | ~2.3 ms | ~0.46 ms. Quads in the base colour are skipped unless the surface folds over itself on screen. |
| See-through water body | ~0.45 ms | ~0.03 ms. One path, and the depth shading only covers the cup's box instead of the whole screen. |
| Frame with 500 drops (the cap) | 16.7 ms | 12.3 ms. Drops are pre-rendered sprites; each half alone is back at the 8.4 ms baseline. |
| Water over the lip | up to 72 strokes | at most 3 smooth arcs. It also looks better: one band instead of beads. |
| g-meter redraws when steady | 60+ per second | 0 |
| Per-frame garbage | drop lists, particle and pulse filters, a `Set` per poll without a controller | none of those |
| Throwaway `[x, y]` arrays from the 3D→screen projection | 2,436 per frame | 99 per frame. Hot loops compute x and y directly. |

The water layer was the biggest win. At the start, every surface quad was filled and stroked separately. Strokes alone cost about 12 ms of GPU time.

**40 s random soak** (driving, crests, dips, model and view toggles, calibrations, refills):

| | Median | p95 | p99 | Errors |
|---|---|---|---|---|
| Before | 12.4 ms | 16.6 ms | 20.8 ms | 0 |
| Mid-run (drop sprites) | 12.4 ms | 12.6 ms | 16.7 ms | 0 |
| Final (30 s, all changes) | **8.5 ms** | 12.6 ms | 16.8 ms | 0 |

Both later runs reached the 500-drop cap, which the first did not, and still came out ahead. In the final run, driving holds 120 fps for most frames. Each later run had one isolated slow frame, 33 ms and 37 ms. Memory stayed flat at 13–16 MB.

## Tests added
- **Water, both models:** at rest; tilt in a corner; braking; violent input stays finite; reset; settle; water only leaves on steps that report a spill; 5 minutes of random driving stays finite, keeps under 500 drops and comes back to rest when parked.
- **v2 physics:**
  - mass conserved;
  - slosh frequency ≈ 3.43 Hz;
  - damping ratio 0.006–0.02;
  - spill accounting and direction;
  - the crest cap and floor clamp never create or delete water.
- **Driving:** scenarios, and the technique itself: easing off the brake before the stop leaves less than a quarter of the slosh of an abrupt stop (0.03 cm vs 0.61 cm in the run).
- **Vehicle, particles** (drops that fall back into the cup) **and calibration** (phases, no jump, no spill from the blend).
- **Performance:** the v2 step stays under 0.5 ms.

## Also checked
- **Calibration flow, end to end:** tap → dialog → Calibrating → Calibrated → Steady.
- **Low water in see-through mode:** the water at the bottom shows through the console.
- **Fold fallback:** triggers on a steep peak, and the peak hides the surface behind it correctly.
- **Phone-sized window (375×812):** fits.
- **21 simulated minutes per model:** no NaN, mean surface drift 5e-8 cm.

## Not verified
- Real phone hardware. All input during the run was simulated.
- ~~A real controller.~~ Used in a real session afterwards; see [[#First real session with a controller]]. Rumble isn't recorded in the log, so it is still unconfirmed.
- The haptics guard before any user interaction. The preview pane keeps interaction state across reloads, so that path couldn't be reproduced.

## Unresolved
- **One slow frame (~21 ms) about every 1.06 s, even parked.** It happens only while the canvas draws, but no single part of the draw causes it. Ruled out:
  - the app's timers (there are none);
  - the speed text;
  - garbage from the projection arrays (cut by 96%, no change);
  - the 12 gradients a frame (caching them all changed nothing).

  A plain canvas page in the same pane doesn't show it, so it may be periodic GPU work in the preview pane under load. It's worth checking on a real phone before going further.

## Left as is
- **Canvas resolution.** The canvas rendered at 2× on a 1.5× screen. Left for a decision, then changed on request; see [[#After the run]].

## State at the end
- See-through cup on, water model v2, dark theme.
- No leftover test settings in localStorage.

## After the run
Two changes on request, the morning of 13 Dec. Both pass `tsc`, the 41 tests and the production build.

- **Canvas matches the screen.** The scene and g-meter canvases are sized to devicePixelRatio × the phone frame's CSS scale, rounded to 1/8 and capped at 3 (`app/src/render/pixels.ts`), and are recomputed on window resize or zoom. On this 1.5× screen the scene went from 786×1704 to 590×1278 (44% fewer pixels), drawn 1:1 onto 589×1278 screen pixels. The frame-time gain wasn't re-measured; the earlier experiment saved about 7% at a smaller cut.
- **Diagnostics log.** A button left of the see-through button (or L) opens live stats and an event log; Copy exports both as text. What it records is listed in [[Mizu prototype#Features]].

## First real session with a controller
A log copied at 05:48 UTC, about 85 s of driving after a reset, with a real Xbox controller connected.

| | |
|---|---|
| Frame | 108 fps, mean 9.2 ms, p95 12.5 ms, worst 21.0 ms (last 240 frames) |
| Physics | 0.09 ms per frame |
| Spills | 5, starting at 77, 52, 42, 39 and 38 km/h. 2.6% lost in total (100% → 97.4%) |
| Slow frames | 3 over 40 ms in one 2 s window (the first was 42 ms) |
| Errors | none |

**What it shows:**
- **Timing matches the simulated soak** (median 8.5 ms, p95 12.6 ms there), so real controller input adds no measurable cost.
- **Spills happen in the braking range the technique is about.** The later spills started at 38–42 km/h, while slowing down.
- **One spill reported "lost 0.0%".** It lost under 0.05% of the cup. It was real (drops left), but the log rounded it away. *Fixed, see below.*
- **One slosh was logged as two spills** at 2:18.9: one ended and the next started in the same tenth of a second. The second has no "State: Spilling" line because the pill never left Spilling. *Fixed, see below.*
- **The status pill flips often**, e.g. Sloshing → Steady after 0.4 s at 1:31.4. That is the 220 ms hysteresis working as designed, but it makes the log long. These lines are *info* and dimmed.
- **The 40 ms+ frames** fit the isolated 33–37 ms frames seen in the soak. Still rare (3 in ~85 s) and still unexplained; see [[#Unresolved]].

### Fixes from this session
1. **Small losses are readable.** Losses show to two decimals below 0.1% (and `<0.01%` below that), plus millilitres: one decimal below 10 ml, `<0.1 ml` below that. A full cup holds about 265 ml, so the "0.0%" spill above was under 0.13 ml.
2. **One slosh is one spill entry.** There were two causes:
   - **The log and the pill used different windows.** The log ended a spill 0.5 s after the last drop; the pill holds Spilling for 0.9 s. Both now share `SPILL_HOLD` (0.9 s, `ui/hud.ts`), and a logged spill ends only when the pill leaves Spilling. The water-lost figure also now starts from before the first spilling step, so that step's loss counts.
   - **A pill bug.** A calmer state had to hold for 220 ms before the pill changed. When the water flickered between Sloshing and Steady, neither held, so the pill stayed on Spilling for seconds after the last drop (3 s in one test). Now the pill changes once the shown state has been wrong for 220 ms, and then shows whatever is true. The 220 ms timer also restarts on every change, so two labels can't land in the same instant.

   **Checked in the preview:** 4 hard stops gave 4 "Spill started", 4 "Spill ended" and 4 "State: Spilling" lines. The only label changes closer than 0.2 s were Sloshing → Spilling, which is meant to be instant. Tests (41), `tsc` and the build pass.

> [!example]- Raw log
> ```
> fps: 108 · frame: 9.2 ms · p95: 12.5 ms · worst: 21.0 ms · physics: 0.09 ms
> model: v2 · water: 97.4% · margin: 1.67 cm · g eff: 1.01 · drops: 0
> speed: 48 km/h · calib: idle · pad: yes · canvas: 590×1278
>
> 1:11.5  info   Log cleared
> 1:16.9  event  Reset car and cup
> 1:24.2  event  Controller connected
> 1:28.5  info   State: Sloshing
> 1:30.0  info   State: Steady
> 1:31.4  info   State: Sloshing
> 1:31.8  info   State: Steady
> 1:32.4  info   State: Sloshing
> 1:37.8  info   State: Steady
> 1:38.9  info   State: Sloshing
> 1:40.2  warn   Spill started at 77 km/h
> 1:40.2  info   State: Spilling
> 1:41.0  warn   Spill ended: lost 0.0%, 100.0% left
> 1:41.7  info   State: Steady
> 1:41.9  info   State: Sloshing
> 1:43.5  warn   Spill started at 52 km/h
> 1:43.5  info   State: Spilling
> 1:44.9  warn   Spill ended: lost 1.1%, 98.9% left
> 1:45.5  info   State: Steady
> 1:46.0  info   State: Sloshing
> 1:48.7  info   State: Steady
> 1:52.6  warn   Slow frame 42 ms (+2 more since last)
> 1:53.0  info   State: Sloshing
> 1:55.8  info   State: Steady
> 1:58.6  info   State: Sloshing
> 1:59.9  info   State: Steady
> 2:00.8  info   State: Sloshing
> 2:01.5  info   State: Steady
> 2:02.2  info   State: Sloshing
> 2:04.1  info   State: Steady
> 2:06.8  info   State: Sloshing
> 2:08.6  info   State: Steady
> 2:11.1  warn   Spill started at 42 km/h
> 2:11.1  info   State: Spilling
> 2:12.2  warn   Spill ended: lost 0.3%, 98.6% left
> 2:13.6  info   State: Steady
> 2:17.8  warn   Spill started at 39 km/h
> 2:17.8  info   State: Spilling
> 2:18.9  warn   Spill ended: lost 0.3%, 98.4% left
> 2:18.9  warn   Spill started at 38 km/h
> 2:20.7  warn   Spill ended: lost 0.9%, 97.4% left
> 2:21.3  info   State: Steady
> 2:25.3  info   State: Sloshing
> 2:26.0  info   State: Steady
> 2:31.5  info   State: Sloshing
> 2:34.0  info   State: Steady
> 2:39.6  info   State: Sloshing
> 2:40.3  info   State: Steady
> ```

## Key hint removed
On request, 13 Dec: the in-phone strip above the bottom card ("W A S D drive · R F road", which switched to controller glyphs when a pad connected) is gone. Removed its markup in `index.html`, its styles in `style.css`, and its show/hide code in `ui/hud.ts`. `tsc`, the 41 tests and the build pass (JS 50.1 kB); the preview loads with no console errors and no `#hint` element.

## iPhone / Android switch
On request, 13 Dec: an iPhone / Android switch above the legend swaps the phone frame. The Android frame is the user's "Android Compact - Silver" SVG.

**Checked in the preview:**
- Both frames line up with the screen, with no seam at the corners. The Android camera sits in the frame's hole.
- The canvas aspect matches the screen on both devices: iPhone 590×1278 (unchanged), Android 567×1261 at this zoom.
- Cup hit testing still works on Android: a tap on the cup's centre hits it, and one on the road doesn't.
- The switch logs `Device: Android Compact (screen 412×917)`. There are no console errors.
- `tsc`, the 41 tests and the build pass (JS 51.2 kB).

**Frame times:** a fresh iPhone load measured 8.47 ms mean, p95 12.4, as before. Android measured 8.6–9.5 ms. After switching, readings wandered between 9.8 and 12.3 ms even with no further switches, while the preview was also being played. The first frame after a switch takes about 50 ms, because the canvas is reallocated and the new frame image loads. Whether switching leaves frames slower is unresolved; measure it on a quiet page.

## Xbox button icons in the legend
On request, 13 Dec: the controller card in the legend now uses the icons from the user's "Xbox Buttons in Components (Community)" kit, not text labels.
- **Cut out:** 10 icons, saved in `app/public/xbox/` (54 KB). Crops come from each element's measured bounds.
- **Steering icon:** the left stick with both left and right arrows is assembled from two of the kit's variants.
- **New row:** the D-pad ("Drive, like the arrow keys"), which already worked but wasn't listed.
- **Dark trays:** the icons' pale bodies nearly vanished on the light card (the D-pad most), so each group sits on a dark tray (#1c212a, the kit's own dark).

**Checked in the preview:** a connected controller was simulated by adding `has-pad` in a separate tab. All 10 icons load at a 20 px height. `tsc`, the 41 tests and the build pass, and the build copies the icons. Not checked with the real controller connected.

**Follow-up, same day:**
- **Always visible:** the button map now shows without a controller. The "Connect an Xbox controller" line above it still hides once a pad connects.
- **No trays:** the dark trays were removed on request. Each icon now has a hairline outline (0.6 px drop shadow) instead; the D-pad is the faintest.
- **Fit:** in a 983 px-tall window the legend runs from 28 to 956 px. Windows shorter than about 930 px will clip its last line, because the page doesn't scroll.
- **Checks:** `tsc`, the 41 tests and the build pass.

## Speed gauge
On request, 13 Dec: speed moved out of the bottom card into its own gauge at the top left (`.speedo` in `index.html` and `style.css`; `SPEEDO_MAX` = 180 km/h in `ui/hud.ts`).
- **The dial:** a glass circle, 88 pt across, with a 240° arc that fills with speed. The arc and the screen-reader label update only when the shown km/h changes.
- **Checked in the preview:** it fits under the title on the iPhone and Android, the bottom card is fine without speed, and setting 45 m/s showed 162 km/h with the arc 90% full. There are no console errors.
- **Checks:** `tsc`, the 41 tests and the build pass.
- **Not measured:** frame time. The gauge adds one more blurred glass layer over the moving scene, and that layer costs GPU time every frame.

**Red glow, same day:** from 110 km/h the gauge gets the `fast` class, which turns it red with a halo. Checked in the preview: off at 109, on at 110 and 140, with the screen-reader label "Speed 140 km/h, fast". `tsc`, the 41 tests and the build pass.

## Android app, first build
On request, 13 Dec: Mizu wrapped as an Android app with Capacitor 9.2. It's driven with the Xbox controller only; the user chose that over touch controls. Details are in [[Mizu prototype#Android app]].
- **Build:** debug APK, 4.9 MB. The first Gradle build took 2 min 28 s; the Gradle used is 9.8.2 and the Java is Android Studio's JDK 25. Compile and target SDK 37, min SDK 26.
- **Installed and run on a Galaxy A52** (Android 14, WebView 158, 1080×2400, 339×753 CSS px):
  - **Display:** full screen and portrait. The road, cup, speed gauge, pill, buttons and bottom card all fit, and the speed updates live.
  - **Log:** no console errors.
  - **Fixed:** Capacitor's SystemBars plugin re-showed the status bar at launch (a grey strip). `SystemBars.hidden` in the Capacitor config stops it.
- **App mode in the browser:** `?app` at 339×753 matches the phone. At 800×911 the screen narrows to the iPhone's shape and is centred, where before the cup was cut off.
- **Checks:** `tsc` and the 41 tests pass.
- **Not checked on the phone:**
  - the Xbox controller over Bluetooth in the WebView;
  - vibration and rumble;
  - frame rate;
  - the Galaxy Tab A9+, which is also connected over wireless debugging.
- **Not changed:** the app icon is still Capacitor's default.

## First drive on the A52, with the Xbox controller
13 Dec. The user drove the Android app on the Galaxy A52 with the Xbox controller. The log was read straight from the phone's WebView over USB debugging (`adb forward` to the WebView's DevTools socket).

**What the log shows:**
- **Controller:** worked over Bluetooth. Speed ran up to about 70 km/h and back to 0. It disconnected at 3:22.6; its connect event came before the log was cleared at 2:05.8.
- **Spills:** 3, at 70, 69 and 68 km/h. Together they lost 0.2% (about 0.5 ml). All three were small sloshes that ended within 2 s.
- **Other events:** calibration ran twice (cup taps), see-through was toggled 3 times, and there were no errors.
- **Slow frames:** 100, 83 and 50 ms (plus 3 more) around the see-through toggles at 2:06–2:12, and one at 50 ms at 3:35.8 before the page went to the background. No slow frames during the spills.
- **A logging bug:** "Slow frame 8355 ms" at 3:44.5 is not a real slow frame. When the page becomes visible again, the next frame's gap still includes the 8 s it was paused. The same sample also went into the stats, which is why the report's frame figures (17.4 ms mean, p95 33.1 ms) look worse than the drive was.

**Frame rate measured on the phone afterwards** (over the DevTools connection, 60 Hz display):

| Test | Canvas | Mean | p95 | Worst |
|---|---|---|---|---|
| Standing still | 1014×2259 (screen ratio 3) | 16.6 ms | 16.7 ms | |
| Standing still | 676×1506 (ratio 2) or 507×1130 (ratio 1.5) | 16.6 ms | 16.7 ms | |
| Scripted weave at about 80 km/h, sloshing | 1014×2259 | 16.6 ms | 16.7 ms | 16.7 ms |
| Scripted weave at about 80 km/h, sloshing | 676×1506 | 16.6 ms | 16.7 ms | 16.8 ms |

The A52 holds a steady 60 fps at full resolution, so there's no need to lower it. The weave sloshed but spilled no drops, so frames during a big spill are still unmeasured. Physics is about 1.1 ms a frame on the phone, against 0.07–0.09 ms on the PC.

**Not known from the log:** whether the phone vibrated or the controller rumbled on the spills.

> [!example]- Raw log, as copied from the phone
> ```
> Mizu diagnostics, 2026-12-13T06:53:03.948Z
> Mozilla/5.0 (Linux; Android 14; SM-A525F Build/UP1A.231005.007; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/158.0.8127.92 Mobile Safari/537.36
> 
> fps: 57
> frame: 17.4 ms
> p95: 33.1 ms
> worst: 33.3 ms
> physics: 1.08 ms
> model: v2
> water: 99.8%
> margin: 1.56 cm
> g eff: 1.00
> drops: 0
> speed: 0 km/h
> calib: idle
> pad: no
> canvas: 1014×2259
> 
> 2:05.8  info   Log cleared
> 2:06.8  event  See-through on
> 2:06.9  warn   Slow frame 100 ms
> 2:07.7  event  See-through off
> 2:08.0  event  See-through on
> 2:09.6  warn   Slow frame 83 ms
> 2:12.6  warn   Slow frame 50 ms (+3 more since last)
> 2:13.6  event  Calibration started
> 2:13.6  info   State: Calibrating
> 2:15.1  event  Calibration done
> 2:15.1  info   State: Calibrated
> 2:16.5  event  Calibration idle
> 2:16.7  info   State: Steady
> 2:22.1  event  Calibration started
> 2:22.1  info   State: Calibrating
> 2:23.6  event  Calibration done
> 2:23.6  info   State: Calibrated
> 2:25.0  event  Calibration idle
> 2:25.2  info   State: Steady
> 2:26.1  info   State: Sloshing
> 2:28.7  info   State: Steady
> 2:29.3  info   State: Sloshing
> 2:34.5  info   State: Steady
> 2:35.6  info   State: Sloshing
> 2:36.2  info   State: Steady
> 2:36.7  info   State: Sloshing
> 2:39.2  warn   Spill started at 70 km/h
> 2:39.3  info   State: Spilling
> 2:40.7  info   State: Sloshing
> 2:40.7  warn   Spill ended: lost <0.01% (<0.1 ml), 100.0% left
> 2:41.0  info   State: Steady
> 2:41.4  info   State: Sloshing
> 2:42.8  warn   Spill started at 69 km/h
> 2:42.8  info   State: Spilling
> 2:44.6  info   State: Sloshing
> 2:44.6  warn   Spill ended: lost 0.2% (0.4 ml), 99.8% left
> 2:45.5  info   State: Steady
> 2:46.2  info   State: Sloshing
> 2:46.5  info   State: Steady
> 2:47.3  info   State: Sloshing
> 2:48.7  warn   Spill started at 68 km/h
> 2:48.7  info   State: Spilling
> 2:50.5  info   State: Steady
> 2:50.5  warn   Spill ended: lost 0.03% (<0.1 ml), 99.8% left
> 2:50.8  info   State: Sloshing
> 2:51.7  info   State: Steady
> 2:53.5  info   State: Sloshing
> 2:54.4  info   State: Steady
> 2:57.9  info   State: Sloshing
> 2:59.1  info   State: Steady
> 3:01.1  info   State: Sloshing
> 3:05.9  info   State: Steady
> 3:22.6  event  Controller disconnected
> 3:35.8  warn   Slow frame 50 ms
> 3:36.3  info   Page hidden (frames pause)
> 3:44.5  info   Page visible
> 3:44.5  warn   Slow frame 8355 ms
> ```

## Scripted test drive on the A52 (last demo-car run)
13 Dec, before switching the app to real sensors. It was run over the WebView DevTools connection: the presses went through the app's own controls, with no controller. The A52's display was at **90 Hz** (11.1 ms per frame); earlier readings of 16.6 ms were taken at 60 Hz.

| Phase | Mean | p95 | Worst | Most drops | Water lost |
|---|---|---|---|---|---|
| Cruise at 90 km/h | 12.5 ms | 22.3 ms | 22.4 ms | 0 | 0 |
| Hard brake from 110 km/h | 17.7 ms | 33.4 ms | 44.6 ms | 132 | 0.88% |
| Sharp weave at 90 km/h | 12.7 ms | 22.3 ms | 22.4 ms | 104 (left over) | 0 |
| Crest and dip ×4 | 16.1 ms | 22.4 ms | 44.5 ms | 12 | 0.03% |
| Everything at once | 19.4 ms | 33.4 ms | 44.6 ms | 500 (the cap) | 13.8% |

- **Frame rate:** at 90 Hz the phone mostly keeps up when calm and drops to about 52 fps in heavy spills. The worst frame was 4 refreshes long. That's playable; if heavy spills feel rough, the drop count is the first thing to look at.
- **Vibration:** the spills made 3 vibration requests. Whether the phone actually vibrated isn't known.
- **Errors:** none.

## Real sensors in the app
13 Dec: the app now drives the water from the phone's accelerometer and GPS. The demo car stays in the web preview. Design is in [[Mizu prototype#Android app]].
- **Tests:** 8 new headless tests (`npm test -- sensors`), 49 in all, passing:
  - mount frames for an upright, a tilted-back (25°) and a flat phone;
  - braking, cornering and bump signs;
  - the 5 Hz low-pass removing a 30 Hz ±0.2 g buzz (less than 0.08 g left);
  - SensorCar measuring the mount, and flagging a mount measured while moving;
  - a gentle real-sensor stop that sloshes without spilling.
- **Browser, `?app&sensors` with synthetic motion events:** the mount was measured automatically, forces read 0 at rest and −0.50 g when braking (which spilled), and the gauge showed "–" without GPS. The plain web preview still runs the demo car, with no errors.
- **On the A52:**
  - **Readings:** 60.6 per second.
  - **Mount:** measured automatically at launch, up = (−0.01, 0.72, 0.70) in phone axes. The phone was propped at about 45°, the readings varied 0.02 m/s², and forces read (0.00, 0.00, −0.03) g at rest.
  - **GPS:** waiting while the location prompt was open.
  - **Slow frames:** 45–56 ms during start-up and the permission dialog.
- **Not tested yet:**
  - a real drive in a car;
  - GPS speed;
  - whether the mount assumption holds in the user's car;
  - how much a real car's vibration still shakes the surface after the 5 Hz filter.

## Water too sensitive with the phone in hand
13 Dec. The user held the A52 and found the water reacted to tiny movements, unlike real water. The phone was disconnected, so I couldn't pull its log. Instead I simulated a phone held in a hand (slow tilt drift, small hand moves, a 9 Hz tremor) and ran it through the real path: sensor filter, SensorCar, then the v2 water. Measured as how far the surface climbs towards the rim:

| Filter | Hand, worst | Hand, average | 0.4 g stop | 0.3 g weave |
|---|---|---|---|---|
| 5 Hz, 1 stage (before) | 7.8 mm | 2.3 mm | 15.2 mm | 11.4 mm |
| 2 Hz, 2 stages (now) | 1.7 mm | 1.25 mm | 14.8 mm | 11.0 mm |
| 1.5 Hz, 2 stages | 1.2 mm | 1.3 mm | 14.8 mm | 10.8 mm |

- **Cause:** the water rings at 3.4 Hz with very little damping, which is right for real water. The 5 Hz filter passed hand shake at that frequency straight through, so the water kept being fed. A real cup is fed the same way by a hand, but a hand holding a cup steadies it by feel; a phone held in the air doesn't.
- **Jolt ripples:** made no difference here.
- **Fix:** two 2 Hz stages. The worst hand slosh is 4.5 times smaller, and real driving forces change by less than 3%. 1.5 Hz gained little more and would delay the water more.
- **Test:** the filter test now checks a 3.4 Hz ±0.05 g shake is cut to less than a third. 49 tests pass.
- **Not changed:** the water model itself. Its damping and slosh frequency match a real 265 ml paper cup.
- **Still to check:** whether it feels right in the hand on the phone, and in a car.

## Water volume slider
13 Dec.
- **Web preview:** the drop button opens the panel. Setting 5 cm gave 162 ml, "56% full", the level and full mark both at 5 cm, and the HUD at 100%. No errors. I set it back to 265 ml afterwards.
- **A52:** installed. The panel opens and shows 265 ml, motion readings arrive at 45 per second, the mount is measured, and there are no errors.
- **Fix during the check:** opening the panel moved focus to the slider, which drew a focus ring over the labels on the phone. The panel no longer takes focus when it opens.

## Volume slider: ml scale, 250 ml default, haptics
13 Dec.
- **Web preview:** starts at 250 ml (7.115 cm deep), showing "74% of the brim · 1.9 cm to the rim". The scale ticks line up under the track, and the step is 5 ml.
- **Haptics:** checked with recorded vibrate calls after a real tap on the slider. The sequence 250→255→245→240→235→230→235→240→250 gave 14, 5, 5, 5, 14 ms, which is right.
  - **Bug found:** at first, sliding down onto a 10 ml mark (245→240) gave no tick. Fixed by rounding up when moving down.
- **A52:** installed. Starts at 250 ml, vibration is available, no errors. I haven't felt the ticks myself.
- **Tests:** 49 pass.

## Native Android app (v2.0.0), emulator only
13 Dec. Not installed on a phone: none was available. Tested on the Android 17 emulator (Medium Phone, 411×914 dp), with the accelerometer and GPS set by hand.
- **Unit tests:** 13 pass (`gradlew testDebugUnitTest`). They cover:
  - slosh at 3.2–3.7 Hz with a damping ratio of 0.006–0.02;
  - a 0.9 g stop spills, and the drops account for it;
  - a gentle stop at 250 ml doesn't spill;
  - 250 ml is 7.115 cm deep;
  - the mount frame for upright, tilted and flat phones;
  - the filter cuts a 3.4 Hz shake to below 0.016 g;
  - the sensor car's speed, and a mount measured while moving gets flagged.
- **Start:** the log shows the device, then "Accelerometer: Goldfish 3-axis, fastest 100 Hz". Auto-calibration measures the mount as up = (0.00, 0.87, 0.50) with noise 0.00 (the phone leaning back 30°). GPS shows ok.
- **Braking** (z raised from 4.9 to 10.5 m/s²): the water runs forward, the pill shows Sloshing, and the g-meter shows 1.3. No spill.
- **Hard stop at speed** (GPS fed 70 knots, then z = 14 m/s², about 1.5 g):
  - "Spill started at 127 km/h", drops fly forward, the red speed glow and the refill button appear;
  - "Spill ended: lost 1.1% (2.8 ml), 98.9% left", one entry per slosh as on the web.
- **Controls:**
  - the volume slider drags from 250 to 50 ml and logs "Water set to 50 ml (1.76 cm deep)";
  - the see-through cup shows the tilted water through the wall;
  - tapping the cup opens "Calibrate Mizu?", and Calibrate re-measures the mount;
  - controller Y refills;
  - day and night themes both draw correctly.
- **Release APK** (R8-shrunk, 113 KB): installed on the emulator, starts, calibrates and spills the same as debug. versionName 2.0.0, versionCode 2.
- **Bugs found and fixed during the check:**
  - **Crash at the end of a spill:** the log line put a "%" sign inside a format string.
  - **Faint, washed-out colours:** gradient fills inherited the alpha of the previous fill. Every gradient now starts from an opaque paint.
  - **Diagnostics panel too see-through to read over the road:** made more opaque.
  - **Glass shadows:** a blurred shadow was redrawn every frame; it's now rendered once per size into a bitmap.
- **Frame time on the emulator:** about 23 ms mean, p95 33 ms, physics 1.6 ms. The emulator draws with a software GPU, so this says nothing about a phone.
- **Not checked:**
  - haptics and controller rumble (the emulator has neither);
  - real motion at the car's rate;
  - frame rate on the A52.
- **Next:** install on the A52 next to the Capacitor app (`adb install -r native-android/app/build/outputs/apk/release/app-release.apk`) and compare the two on the same drive.

## First real drive on sensors (Capacitor app, A52)
13 Dec. The log was read over USB from the running app and saved as `drive-log-2026-12-13.txt`. About 54 minutes in total: 45 minutes of driving, then 7 minutes parked.
- **The drive itself (1:02 to 46:34):** steady almost all the time.
  - About 10 short Sloshing moments, each 0.2–3 s.
  - One spill, at 34 km/h (32:58), of less than 0.1 ml.
  - GPS was ok (±4 m) and motion arrived at 59 Hz.
- **Performance:** 79 fps mean, 12.6 ms frames, p95 22 ms, physics 0.8 ms. A 45 ms frame now and then.
- **Problem 1, a wrong mount at launch:**
  - Auto-calibration ran 1.4 s after start while the phone was still being handled. It measured up = (0.13, 0.56, 0.82) with noise 0.52 and a "phone was moving" warning.
  - The real mount, measured by hand at 0:59, was (−0.01, 0.99, 0.15), about 45° away. So the app saw the car as permanently tilted.
  - That led to two spills at 1–4 km/h: 4.6 ml, then 49 ml (19%).
- **Problem 2, a stale mount after the drive:**
  - The app was in the background from 46:34 to 50:28, and the phone came back in a different position: about 35° from the mount, later measured as (−0.01, 0.72, 0.69).
  - The first frame back lost 77% (196 ml) at 0 km/h. After that it kept spilling and showing Floating until the cup was tapped to recalibrate at 53:02.
  - The physics behaved correctly for what it was told. The input was wrong.
- **Problem 3, log noise:** dragging the volume slider during a spill logged "Spill started" about 40 times in 3 s. Each slider step resets the spill bookkeeping. The native app has the same code.
- **Can't tell from this log:** how hard the driving was. The log records state changes, not peak forces, so "steady" could mean smooth driving or a model that's too calm.
- **Proposed fixes, not made yet:**
  - re-measure the mount automatically when the car is stopped, the phone is still and it sits more than about 10° from the stored mount (also on return from the background);
  - don't auto-calibrate while the phone is moving;
  - rebase the spill bookkeeping instead of resetting it when the volume changes;
  - log a per-drive summary: peak g in each direction, time spent sloshing, ml lost.

## Fix: mount watch, slider spill log, drive summary (both apps)
13 Dec, after the first real drive.
- **Mount watch** (`vehicle/mountWatch.ts`, and `sensors/MountWatch.kt` in the native app): checks all the time that the measured mount still fits how the phone sits.
  - **First measurement:** waits until the phone is still. That means 1 s if GPS says stopped, 2 s if speed is unknown. Before, it ran at a fixed 0.6 s after start, even while the phone was being handled.
  - **Measured again** once the car is stopped and the phone is still, in three cases:
    - the last mount was noisy (measured on the move);
    - the phone rests more than 10° off the mount while stopped;
    - it comes back from the background in another position.
  - **Water held level** while the mount is in doubt: with no mount, while measuring, back from the background (immediately), off the mount at a stop (after 0.3 s), and with a noisy mount until 5 s of driving.
  - **Moving** (GPS above 2 km/h), 10° off can be a corner or a hill, so it's never judged as a moved phone. A noisy mount is trusted after 5 s of driving rather than holding the water forever.
- **Slider during a spill:** rebases the spill bookkeeping instead of starting a new episode at every step.
- **Drive summary:**
  - a drive starts above 10 km/h and ends after a minute below 2 km/h;
  - it logs "Drive: 12.4 km in 23 min · peak brake/accel/side g · sloshing time · spills, ml lost";
  - "Drive so far" is logged when the app goes to the background;
  - peaks only count while the mount is trusted;
  - the stats panel shows the live drive and the mount's angle off ("· held" while holding).
- **Tests:**
  - web: 55 pass, 6 new. They cover waiting while handled, a phone knocked 25° at a stop, a return from the background 35° off, a 10 s 0.3 g corner with and without GPS (no hold), a noisy mount, and the drive summary.
  - native: the same 6, 19 pass.
- **One tradeoff found by the tests:** a phone knocked 25° in its mount at a stop still loses about 4% before the hold (0.3 s). That can't be told apart from the end of a braking stop while GPS lags. With the old code it also lost about 5%, but then stayed tilted until recalibrated by hand.
- **On the A52:** both apps installed. The native app is now 2.1.0.
  - **Native:** "Phone still: measuring the mount" at 1.5 s, noise 0.00. Home and back with the phone unmoved: no re-measure, water 100%. 90 fps (11.3 ms frames, p95 11.2), motion at 101 Hz, physics 0.34 ms.
  - **Capacitor:** measured at 1.8 s, noise 0.02. 64 fps, motion at 60 Hz.
- **Not tested yet:** a drive with the new code, a phone moved in a real mount, and the drive summary on the road.

## Settings, drive history, background tracking, driving dim (both apps)
14 Dec. Native 2.2.0 (versionCode 4), web to match.
- **Asked for:** portrait only; the status pill gone; "Mizu 水" as a title pill that opens Settings; drive history in Settings with each drive's log; keep tracking in the background; dim the controls while driving.
- **Native, on the emulator** (debug build, speed faked by broadcast):
  - 60 km/h: "Driving: controls dimmed", "Drive started". Title pill and buttons at 35%; a tap on the title pill did nothing.
  - Home, then screen off. "In the background: tracking continues". The `Mizu:tracking` wake lock was held. A slosh made with the fake accelerometer was caught with the screen off: 1 spill, 33 ml.
  - Speed set to 0: "Stopped: controls back" after 5 s. The drive ended 60 s later, still with the screen off, and was saved (`files/drives/<id>.json` and `.log`).
  - Settings listed it: "Today 12:29 · 0.7 km · 40 s · peak 0.71 g · 1 spill (33 ml)". Its page showed the summary and the log from before the drive. Save file wrote `Downloads/Mizu/mizu-drive-2026-12-14-1229.txt` (summary on top, 52 lines).
  - A drive cut off by reinstalling the app showed as "unfinished", with its last 30 s save.
  - The toggle off stopped the service; on started it again. The notification read "Watching the cup" with a Stop button; Stop ended the service, released the wake lock and stopped the engine.
  - Day and night themes both checked.
- **Bug found and fixed:** Settings crashed on open (it set the status-bar style before the window had a view).
- **Lint** (now part of the check) found the app calling Android 11 APIs while claiming Android 10 support: it would have crashed at launch on Android 10. minSdk is now 30 (Android 11).
- **A52:** 2.2.0 installed. The mount was measured at 2.1 s, and the tracking service ran as a foreground location service. Android asked for notification permission; that prompt is left for you.
- **Web:** same title pill and Settings sheet. Drives are kept in localStorage (20, 1500 lines each), and preview drives with the keyboard car are recorded too, marked "preview". Dimming only applies with real sensors (`?sensors` or the Capacitor app), since the keyboard car cruises at 61 km/h. Checked in the preview with GPS faked from the console: dimmed at 60 km/h, back 5 s after stopping. 55 tests pass.
- **Not tested yet:** a real drive with the screen off, the 10-minute parked auto-stop, and battery use over a long drive.

## Material 3 redesign, "Mizu 水" (native 3.0.0)
14 Dec. Native 3.0.0 (versionCode 5); web to 3.0.0 for the version only.
- **Asked for:** the Android app redesigned in Material Design 3 with the latest Material Components for Android, and the app's official name "Mizu 水" (home screen and releases), not "Mizu Native".
- **How:** a read-only survey of the UI code first, then the rewrite. Material Components 1.14.0 (newest stable), Expressive theme, a scheme generated from #2F86C8 with material-color-utilities. Activities are now AppCompat. Settings and drive pages use the new segmented list items (`ListItemLayout` / `ListItemCardView`); the main screen's buttons and water panel are Material views over the canvas.
- **Checked (in a cloud container, no phone or emulator):**
  - native: `testDebugUnitTest` 19/19, `assembleRelease`, `lintRelease` (37 warnings, no errors: hard-coded English strings, locked orientation, KTX hints). The APK's label reads "Mizu 水".
  - screens rendered with Robolectric (native graphics) at 393×852 dp, day and night: main screen, the water panel open, driving at 118 km/h (controls at 35%, red gauge), a light→dark switch (controls rebuilt in night colours, old ones gone), Settings, a drive's page, the live log. Fixed from what they showed: a tick dot at every 5 ml on the slider, dark rows darker than the page, and a too-wide Delete button.
  - web: tsc, 55/55 tests, build; the Settings footer and version checked in a browser.
- **Not tested yet:** on the A52 (the PC wasn't reachable from the session), real touch and haptics on the slider, dynamic colour on the phone, TalkBack.
- **Note on installing:** an APK built anywhere but the PC is signed with another debug key and won't install over 2.2.0 without uninstalling it, which deletes the saved drives. Build the release on the PC.

## Web preview: the Android frame in Material 3
14 Dec. Web only, no version change.
- **Asked for:** the Android preview updated to the new UI; the iPhone unchanged.
- **Reference:** 3.0.0 debug build on the emulator: main screen, water panel, Settings and a drive page, dark and light.
- **Checked in the browser preview:**
  - Android, dark and light: main screen, water panel, Settings (top and bottom), a drive page, a dialog and the red gauge above 110 km/h all match the app.
  - Fixed from what it showed: list text scrolled under the status bar (now a solid strip, like the app's top bar), a desktop scrollbar, and the drive log scrolling in its own box.
  - iPhone: main screen and a drive page look as before; the new icons are hidden there and the back button still reads "‹ Settings".
  - tsc, 55/55 tests, build.
- **Not checked:** the Capacitor app (unchanged, so not rebuilt), Firefox's slider (styled, not looked at).

## A plain paper cup
14 Dec. Web and native.
- **Asked for:** remove the navy band, the red line and the 水 from the paper cup; keep its colours.
- **Done:** the cup is plain cream paper with the same shading, seam and holder shadow, in both apps (`renderer.ts`, `CupRenderer.kt`).
- **Checked:** web in the preview (iPhone frame); tsc, 55/55 tests, build. Native: 19/19 tests, release build, lint clean.
- **Not checked:** the native cup on screen (the emulator was off; the change mirrors the web one line for line).

## 3.0.1: faint Settings title, Back on the water panel
15 Dec. Native 3.0.1 (versionCode 6); web to 3.0.1 for the version only.
- **What was on the phone:** 3.0.0, installed 14 Dec 14:17, signed with another key than the PC's builds (the cloud-built release). 2.2.0 was already gone, and Settings had no drives.
- **Reinstalled** with the PC's build after uninstalling (only settings lost: mount and the see-through choice). The phone now has the PC key (cert SHA-256 `172e3384…`), so later PC builds install as updates.
- **Checked on the A52, dark theme:** main screen, water panel (250 ml, "74% of the brim · 1.9 cm to the rim"), Settings top to bottom, About 3.0.0. The plain paper cup shows as cream paper with no band, line or 水.
- **Bug: the large "Settings" title was nearly invisible** (about 5% opacity, #1C1D20 on #121316). The collapsed title was fine.
  - **Cause:** the Expressive large bar fades its title (`titleCollapseMode` fade) against the scrim trigger. On the A52 the trigger came to 669 px while the whole bar is 490 px tall, so the bar counted as collapsed from the start.
  - **Fix:** `app:titleCollapseMode="scale"` in `page.xml` (Settings and drive pages). The title now shows in full and scales into the bar as you scroll.
- **Bug: Back with the water panel open left the app.**
  - **Fix:** an `OnBackPressedCallback` in `MainActivity`, enabled only while the panel is open. Back closes the panel; the next Back leaves the app.
- **Checks:** clean build, 19/19 unit tests, `lintRelease` (39 warnings, no errors; same kinds as before plus a newer-AGP notice), `assembleRelease`. Web: tsc, 55/55 tests, build.
- **Released as 3.0.1:** `releases/mizu-3.0.1.apk` and GitHub release v3.0.1. Installed on the A52 as an update (About reads 3.0.1); the title and Back checked again, no crashes in the crash log.
- **Signing:** 3.0.1 is signed with the PC's debug key. A phone with the 3.0.0 APK from GitHub (another key) must uninstall it first, which deletes its saved drives.
- **Not checked yet:** light theme and dynamic colour on the phone, TalkBack, real touch and haptics on the slider, and a drive page (no drives yet).

## Water slider: magnetic 50 ml marks (web and native)
15 Dec. Released in 3.0.2.
- **Asked for:** the slider to snap to common values. Chosen from four options (25 ml steps, 50 ml steps, magnetic marks, difficulty presets): **magnetic marks**.
- **Behaviour:** a drag within 10 ml of 100, 150, 200, 250 or 300 ml lands on the mark; in between it keeps 5 ml steps. 50 and 310 stay reachable. Keys and TalkBack don't snap. A firmer haptic tick on each mark (was only at 250); light ticks every 10 ml and the firmest at the ends are unchanged.
- **Code:** web `ui/fill.ts` (range constants moved there from `main.ts`, `snapFill`), drag tracking on the range input in `main.ts`; native `snapFill` and `FILL_MARKS` in `engine/Engine.kt`, drag tracking in `ui/Controls.kt`, haptics in `MizuView.kt`.
- **Checks:**
  - web: tsc, 56/56 tests (1 new). In the preview on port 5174: a drag through 240 → 250, 215 stays, 205/190 → 200, 160/145 → 150, 130 stays, 110/95 → 100, 305 → 300, 310 stays; a key step from 300 goes to 295.
  - native: 20/20 tests (1 new), lint 39 warnings, no errors, release build. On the A52: drags ending near 105 and 110 ml landed on 100; 55 and 165 stayed; the far end gave 310.
- **Not checked:** how the snap feels with real fingers and haptics on the phone; the marks have no extra visual notches (only the existing scale labels).

## Haptics: plain pulses that coin motors can play (web and native)
15 Dec. Released in 3.0.2.
- **Asked for:** fix the haptics and vibrations.
- **Found on the A52** (`dumpsys vibrator_manager`): a coin DC motor with no amplitude control, no predefined effects and no primitives (`mIsHapticSupported = false`).
  - Slider ticks used `HapticFeedbackConstants` SEGMENT_TICK / SEGMENT_FREQUENT_TICK / GESTURE_THRESHOLD_ACTIVATE (Android 14): **never played**. Dragging logged no vibrations from Mizu at all. Button taps (VIRTUAL_KEY) didn't show either.
  - Spill (EFFECT_HEAVY_CLICK) and calibrated (EFFECT_DOUBLE_CLICK) played only as fallbacks, as TOUCH vibrations; the phone's touch intensity is Low.
  - Samsung's own UI uses plain 45 ms pulses.
- **Fix:** `engine/Haptics.kt` plays every vibration as a plain waveform: tick 18 ms, mark 32, end 55, tap 22, spill 80, calibrated 35·80·35. With amplitude control it also scales amplitude. Slider and buttons are TOUCH (and honour the "touch interactions" switch); spill and calibrated are MEDIA (like a game's rumble). The start log line names the motor type. The web app uses the same lengths (`HAPTIC` in `ui/haptics.ts`; was 5 / 14 / 22 ms and [10, 60, 10]).
- **Checks:** web tsc, 56/56 tests; native 20/20 tests, lint 39 warnings, no errors, release build. On the A52 the vibration log now shows Mizu's pulses: tap 22 ms, ticks 18 ms while dragging, 32 ms on each mark passed, 55 ms at 310, calibrated 35·80·35 as MEDIA.
- **Not checked:** how they feel in the hand; the spill pulse on the phone (same path as calibrated, but no spill was made); the web vibrations in a phone browser.

## Released as 3.0.2
15 Dec. Native 3.0.2 (versionCode 7); web to 3.0.2 for the version only.
- **Contents:** the slider's magnetic 50 ml marks and the haptics fix (both above).
- **Also:** README version, download line and test count (56), and the release and tests badges regenerated with `tools/make_badges.py` (the other badges kept, as only their font timestamp changed).
- **Checks:** web tsc, 56/56 tests, build; native clean build, 20/20 tests, lint 39 warnings, no errors, release build. Installed on the A52 as an update (3.0.2, versionCode 7): launches, the water panel and Back work, slider pulses in the vibration log, no crashes.

## Calibrate dialog: Calibrate as the primary action
15 Dec. Native and web. Released in 3.0.3.
- **Asked for:** on the phone, Calibrate should stand out as the primary action.
- **Before (A52):** Cancel and Calibrate were identical blue text buttons (the Expressive dialog default).
- **Native:** a `ThemeOverlay.Mizu.Dialog.PrimaryAction` overlay (`res/values/themes.xml`) makes the positive button a filled Expressive button (`Widget.Mizu.Dialog.FilledButton`), used only by the calibrate dialog in `MizuView.askToCalibrate`. The Delete dialog is unchanged.
- **Web:** in the Android frame the alert's `default` button (only Calibrate uses it) is a filled primary pill; the iPhone frame keeps its bold iOS default.
- **Checks:** native 20/20 tests, lint 39 warnings, no errors, release build. On the A52 the dialog shows a filled light-blue "Calibrate" pill beside a text "Cancel"; tapping Calibrate calibrated (the double pulse followed). Web: checked in the preview's Android frame, dark theme.
- **Not checked:** light theme on the phone and in the preview.

## Warning chime for spills and speeding
15 Dec. Native and web. Released in 3.0.3.
- **Asked for:** the AE86's speed chime for spills and speeding. **Looked up:** Japanese cars from 1974 to the late 1980s had to chime above about 105 km/h. Early ones had a small metal bar struck by an electromagnet ("kin-kon"), later ones an electronic buzzer. The rule was dropped in the late 1980s (Toyota stopped with the 1987 Corolla). The user then chose not to copy that sound: "find an appropriate warning sound".
- **Made:** an original two-tone chime made in code (B5 → G5, soft sine tones with a quiet octave, 6 ms attack, fading over 0.6 s). It plays once per spill, and every 1.2 s from 110 km/h (as the gauge shows it) until the speed drops below 107. On screen only. Native uses an AudioTrack with USAGE_GAME (media volume); the web uses WebAudio after the first touch. There's a Settings switch, "Warning chime", on by default (native pref `sounds`, web `mizu.sounds`). The gauge's red point uses the same SPEED_LIMIT constant.
- **Checks:** web tsc, 57/57 tests (new: speed chime timing). Native: 22/22 tests (new: timing; the sound is 0.84 s and doesn't clip). Lint: 40 warnings, the new one a UseKtx note like the existing ones. Release build.
- **A52 (debug build, fake speed 115 km/h):** the audio log shows Mizu's USAGE_GAME player starting at 48.28, 49.46, 50.66 and 51.88 s (1.2 s apart), then nothing after the speed was set to 100. The phone's speaker media volume was 0, so Android muted it: nobody has heard it on the phone yet. Settings shows the switch. The release build went back on afterwards.
- **Web preview:** at 115 km/h for 3 s, 3 chimes; none after slowing to 90. The switch toggles and saves.
- **Not checked:** how it sounds and how loud it is (needs media volume up), a real spill chime on the phone, and the iPhone frame's switch look.

## Performance and heat on the A52
15 Dec. Native. Released in 3.0.3.
- **Asked for:** optimise for the A52 (90 Hz screen), look at temperature, fix what's possible.
- **Phone:** Snapdragon 720G (2× 2.3 GHz + 6× 1.8 GHz), Adreno 618, 1080×2400, 60/90 Hz modes, running at 90.
- **Baseline (release, parked on the desk, on USB, 3 min):** 90.6 fps, process CPU 135% of one core, GPU 9–10 ms a frame. AP (chip) sensor 43.6 → 44.2 °C, skin 36.6 → 37.4 °C. Garbage collection alone took about 7% of a core.
- **Found, with a debug switch that skips draw parts and an atrace:** turning off the whole scene only cut GPU time from 9 to 7 ms, so the GPU wasn't really the limit. But 9 textures were rasterised on the CPU and uploaded every frame: the anti-aliased mountain ridges (1740 px wide), the road, the guard rail, the cup and the see-through water column. The head bob moved them all by a fraction of a pixel, so nothing could be reused. Dimmed buttons each got an offscreen layer every frame. The HUD formatted strings and made objects every frame.
- **Fixed:** an adaptive frame rate (90 fps while anything moves, 30 fps while nothing visibly changes); static parts in cached GPU layers; the ridges as a layer redrawn only on heading changes; the road, rail and water column as GPU triangles and lines; the head bob in whole pixels; a hardware layer for dimmed buttons; no per-frame strings or objects in the HUD.
- **While driving (debug build, fake 60 km/h, 12 s windows), CPU per thread:** render 66 → 53%, the two helper threads (the CPU-drawn shapes) 27 + 26 → 2 + 2%, UI about 50% either way, physics about 18%. Total about 186% → 129%. Still 90 fps, GPU about 10 ms.
- **Parked (release, 3 min, same conditions):** 30 fps, process CPU 135% → 90%. The AP sensor fell 40.2 → 36.5 °C and skin 36.7 → 34.5 °C while Mizu ran, against 44 / 37.4 °C before. With the water column fix too (2 min): CPU 68%, AP 35.6 °C, the same as the phone idle.
- **Checks:** native 22/22 tests, lint 43 warnings (3 new, of kinds already present), release build, no crashes. The scene looks the same in before/after screenshots.
- **Not checked:** a real drive (fake speed only), the light theme, and the opaque cup, which the measurements didn't use (see-through was on). The 30 fps calm mode means a still scene's first moving frame can come up to 33 ms late.

## Released as 3.0.3
16 Dec. Native 3.0.3 (versionCode 8); web to 3.0.3.
- **Contents:** Calibrate as the dialog's primary action, the warning chime (spills, and 110 km/h with the red gauge), and the performance and heat work.
- **Also:** README and badges to 3.0.3 and 57/57 tests.
- **Checks:** web tsc, 57/57 tests, build; native clean build, 22/22 tests, lint 44 warnings, no errors, release build. Installed on the A52 as an update (3.0.3, versionCode 8): launches to the main screen, no crashes. APK sha256 `8c786228…`.
- **Still not checked:** a real drive with the new frame pacing, the chime by ear, the light theme and the opaque cup.

## Optimising what the phone can measure (3.0.4)
19 Dec. Native 3.0.4 (versionCode 9). Asked for: "optimise everything that can be tested on the app".
- **How it was measured:** a new `profile` build type (release code with R8, plus the test broadcasts), installed on the A52, on the desk, on USB, see-through cup, dark. Per-thread CPU from `/proc`, frames from `gfxinfo`, an `atrace` per change.
- **Found:**
  - **Parked:** 30 frames a second even with nothing moving: the calm mode redrew on a timer.
  - **A ripple held the screen on:** once that was fixed, every tiny ripple (about 5 a second on a desk) still drew 18 frames meant for the g-meter trail, so it never actually stopped.
  - **Waterline:** a 564 × 349 px texture was rasterised on the CPU and uploaded every frame: the waterline, drawn as one stroked path (found with new `PERF` bits; removing the stroke removed the upload).
  - **Water solver:** 0.85 ms a step (10% of a core), from double maths with float↔double conversions on every array read. AOT compiling (`cmd package compile -m speed`) made no difference.
  - **Main thread:** 1 824 `sin`/`cos` a frame for fixed mesh angles, and a new gradient object a frame for the see-through water's depth shading.
- **Fixed:**
  - **Calm frames:** no frames while still, motion checks about 30 times a second, a safety redraw once a second; the 18-frame settle only after the g-meter moves.
  - **Waterline:** a GPU triangle ribbon with hand-made anti-aliased edges. Drawn as separate lines it showed beads (round ends) or ticks (square ends) at the joints at 3× zoom; the ribbon matches the old line.
  - **Water solver:** single precision, constants hoisted. A 20 s scripted drive matches the old code to six decimals (fraction, two surface points, rim margin).
  - **Main thread:** angle tables, and the depth gradient is rebuilt only when the level moves.
  - **Low power:** with Battery Saver on or the phone warm, at most 60 fps. Samsung ignored both `preferredDisplayModeId` (it lists only the 90 Hz mode to apps) and `preferredRefreshRate`, so the view draws every other vsync instead: 45–48 fps on the A52.
- **Results (A52, before → after):**

| | Before (3.0.3) | After (3.0.4) |
|---|---|---|
| Parked, CPU | 68% (30 fps) | 19–26% (about 6 fps, only when the water ripples) |
| Parked, opaque cup | not measured | 22% |
| Driving, fake 60 km/h, CPU | 118% (90 fps) | 105% (90 fps) |
| Driving, Battery Saver or warm | 118% | 78% (48 fps) |
| Water step | 0.85 ms | 0.17–0.27 ms |
| CPU texture uploads per frame | 1 (564 × 349) | 0 (see-through and opaque) |

  Per thread, parked: render 30 → 4%, UI 20 → 8%, physics 12 → 8%. Driving: render 66 → 64%, physics 10 → 6%. Cold start 0.44 s (left as is). Memory about 80 MB PSS, unchanged.
- **Checked on the A52:** see-through and opaque cups look the same as before (3× zoom on the waterline). The water panel opens at once from a still screen. The release build registers no test receivers, only the Battery Saver one.
- **Checks:** native 22/22 tests, lint 46 warnings (2 new `InlinedApi` for the receiver flags, harmless on Android 11–12), no errors, release build. APK sha256 `cfb2ef5b…`.
- **Not checked:**
  - a real drive (fake speed only)
  - real Battery Saver or a hot phone: the test broadcast stood in, to leave the phone's settings alone
  - the light theme: needs the system setting changed
  - the web app: it wasn't changed (only its version string)
- **Left alone:** the render thread while driving is still about 7 ms of CPU a frame, spread over about 70 small GPU operations with no single large one. Dropping to 60 fps while driving would cut it by about a third, but 90 fps while driving was the user's choice.

## Design panel for the home screen (web preview)
19 Dec. Web only.
- **Asked for:** "open the web preview and allow me to fully customise the home page". The user picked a design panel in the preview (over an in-app customise screen or uberdesigner studio).
- **Built:** `ui/design.ts`. The renderer's colours (`C`, now including the dash, holder, console, cup inside and waterline that were hard-coded) and the cup/dash placement (`LAYOUT`) are live-editable, with `Renderer.restyle()`. The themes take overrides with `setThemeFields`. The on-screen controls move with the CSS `translate` and `scale` properties, so their own transforms and the driving dim still work.
- **Checked in the preview:** the panel opens in place of the legend. A road colour, a cup size of 1.2 and a speedometer moved 120 px all showed at once, were saved, and survived a reload. ↺ reset the cup size and removed it from the save. Keys typed in the panel don't reach the car. No console errors. Test edits were removed afterwards.
- **Checks:** tsc, 57/57 tests, build.
- **Not checked:** Export and Import with real files (the download dialog), the light-theme set, and the iPhone frame.

## The user's design baked in (both apps)
19 Dec. Native still 3.0.4 (versionCode 9), not released.
- **Asked for:** bake the settings made in the design panel, push (no release), build the Kotlin app and install it.
- **The saved design:** `layout` only: `cupY −87`, `cupScale 1.11`, `dashY −58`. The night `stars: 1` equals the default.
- **Baked:** the cup base 676 → 589, scale 27 → 29.97 px/cm, dash top 392 → 334 (scene points), in `render/renderer.ts` (`BASE_Y0`, `S0`, `DASH_TOP0`) and `render/CupRenderer.kt` (`BASE_Y`, `S`, `DASH_TOP`). The native motion probe's `PX_PER_CM` now follows `S` (×2.75 = 82.4, was 74). The saved design was cleared from the preview's browser so it doesn't apply twice.
- **Checked:** the preview with no saved design looks the same as with it (Android frame, 412 × 917). On the A52 (scene 393 × 873) the cup and dash sit the same. Tapping the cup still asks to calibrate.
- **Checks:** web tsc, 57/57 tests, build; native 22/22 tests, lint 46 warnings, no errors, release build. Installed on the A52 over the earlier 3.0.4 (same versionCode). APK sha256 `a3e8d4cf…`.

## Scenery switch in Settings (both apps)
19 Dec. Native still 3.0.4 (versionCode 9), not released.
- **Asked for:** "make the scenery optional in settings".
- **Built:** a Scenery switch under Settings › While driving, in both apps. Off: the theme's roof colour fills the backdrop and the scenery isn't drawn. Native icon: `ic_landscape`.
- **Checked on the A52:** turned it off in Settings, and Back showed the plain backdrop with the dash, holder and cup as before. Turned it back on and the sky and road returned. Left on.
- **Checked in the preview:** the switch shows in Settings, sets `mizu.scenery` to 0, and the scene shows the plain backdrop. Reset afterwards.
- **Checks:** web tsc, 57/57 tests, build; native 22/22 tests, lint 47 warnings (one more UseKtx `prefs.edit`, the same as the chime row), no errors. APK sha256 `7f75b773…`.
- **Not checked:** the light theme with scenery off, and CPU use with scenery off (it should be lower while driving).
