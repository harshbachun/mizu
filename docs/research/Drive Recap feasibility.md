# Drive Recap: feasibility

15 Dec 2026. **Status: candidate feature, not approved.** This is an evaluation only: no code, Drive History or dependencies were changed.

The idea is to turn each saved drive into a reviewable, shareable activity, inspired by Strava but with Mizu's own identity. That means:
- a journey summary page,
- a route graphic,
- a 1080 × 1920 Instagram Story image.

## Verdict
**Feasible, and most of it needs no new dependencies.** The one real gap is that the app doesn't record where you drove yet. Everything else builds on what exists:
- the drive detection,
- the foreground tracking service,
- Canvas rendering,
- the FileProvider already used for sharing.

**Recommended:** build it in two phases.
1. **Phase 1:** a route drawn with no map underneath, the recap page and the story image. No new libraries, no internet permission.
2. **Phase 2, optional:** a real basemap, only if phase 1 feels too bare.

## What the app records today (native 3.0.1)
| Needed for the recap | Today | Gap |
|---|---|---|
| Route coordinates | `sensors/Gps.kt` asks for GPS every 500 ms but keeps only `speed` and `accuracy`. Latitude and longitude are thrown away. | **Must add route capture.** |
| Start / end points | None. A drive starts at 10 km/h, so the first few hundred metres happen before it starts. | Keep about 60 s of fixes from before the start, like the log does now. |
| Distance, duration | `DriveSummary.km` (summed from speed × time) and `seconds` | Good enough. Could also cross-check against the route length. |
| Average / max speed | Not stored | Easy: add to `DriveSummary`. |
| Peak g | `brake`, `accel`, `side` (only counted while the mount is trusted) | Already there. |
| Spills, ml lost, sloshing time | `spills`, `ml`, `sloshing` | Already there. The *place* of each spill isn't recorded. |
| Smoothness score | None | Needs a definition (see below). |
| Place names | None | Optional; see Privacy. |

- **Storage now:** `drives/<id>.json` (summary) and `<id>.log` (text, up to 20,000 lines). Saved every 30 s, and the newest 200 drives are kept.
- **Background:** `DriveService` is a foreground location service with a wake lock. On the emulator it recorded a drive with the screen off, but **it hasn't been tested on a real drive.** That test must come first: if Samsung's battery management throttles GPS with the screen off, the route will have gaps.

## Route capture and storage
- **What to record:** per point, the time, lat/lon, accuracy, speed and the cup's state. The cup's state means the current g (long and side), and whether the water was steady, sloshing or spilling. The extra fields allow route colouring and spill markers later, without guessing from the log.
- **Thinning:** don't keep every 2 Hz fix. Keep a point when you've moved more than about 10 m, the heading turns more than about 15°, or 5 s have passed. Always keep spill points.
- **Drop bad fixes:** worse than about 30 m accuracy, or impossible jumps.
- **Gaps:** tunnels and GPS dropouts become gaps, drawn dashed, never joined with a straight line.
- **Size:** a 1-hour drive gives 7,200 raw fixes and roughly 1,000–2,000 kept points.
  - In a small binary or delta-encoded format that's about 20–40 KB per drive, or 5–15 KB packed like an encoded polyline.
  - 200 drives come to a few MB at most.
  - Store it in a separate `<id>.route` file. The summary JSON stays small and the list stays fast.
- **Battery:** GPS is already on at 500 ms while tracking, so recording points costs almost nothing more. The open question is the real-drive battery test that's already pending.
- **Web app:** the preview's keyboard car has no position. With `?sensors` / Capacitor the same capture works through the Geolocation API. Web parity is optional; the native app is the product.

## Smoothness score
- **Definition:** keep it explainable and tied to the water, not a black box. For example, start at 100 and subtract for:
  - time sloshing as a share of driving time,
  - ml lost,
  - hard events: g above about 0.3 g, or sudden changes in g (jerk).
- **Calibration:** do it on real drives before showing it, or it will feel arbitrary. Show what it's made of on the recap page ("lost 12 points to 2 hard brakes").
- **Water fit:** the cup's water level and how much it moved are already a smoothness meter. The score should read as "how still was your water".

## Route visualisation: options
| Option | What you get | Cost | Verdict |
|---|---|---|---|
| **A. Route only, no basemap** (Canvas) | The route's shape fitted to the frame (Web Mercator projection), with start and finish, colour by smoothness, and spill drops along it | No dependency, no internet, works offline, private by default | **Recommended for phase 1.** It reads as route art, the way activity apps show a route outline. |
| **B. MapLibre Native Android** with vector tiles | A real interactive map, offline regions, a snapshotter for images | A large native library (APK about 1.8 MB today, it would grow a lot), the `INTERNET` permission, a tile provider (some free, some need a key or have limits), and attribution | Phase 2, if a basemap is wanted. Actively maintained. |
| **C. Static map image API** (Google, Mapbox, Geoapify…) | A ready-made map picture | An API key, network, cost, and **it sends the route to a third party** | Not recommended. |
| **D. osmdroid** | Raster OSM maps | **Archived in Nov 2024**, no more releases | Avoid. |
| **E. tile.openstreetmap.org directly** | Free raster tiles | The OSM tile policy forbids heavy use by distributed apps without permission | Avoid. Use a provider or your own tiles. |

## Shareable Instagram Story (1080 × 1920)
- **Rendering:** draw it off-screen on an Android `Bitmap` with `Canvas`, the same drawing tools as `CupRenderer` and `Scenery`. It's crisp at any size and needs no screenshot or WebView. Save a PNG to the cache folder and share it through the existing FileProvider (`ACTION_SEND`, `image/png`).
- **Sharing:** the normal share sheet lets you pick Instagram and post it as a Story.
- **Posting straight to Stories:** Instagram's own intent can open the Story editor with the image directly, but Meta requires an app ID for it. **Check this before relying on it.**
- **Layout idea, with water as the identity:**
  - **Top:** "Mizu 水", the date, and optionally the start → end place.
  - **Middle:** the route drawn as a stream of water. It's calm blue where the cup was steady, ripples and turns brighter where it sloshed, and drops sit where it spilled.
  - **Below:** a cup showing how much water was left after the drive (from `ml` lost), with the smoothness score as the "water level".
  - **Bottom:** distance, time, peak g, spills.
  - **Option:** a thin "water level over time" strip along the bottom edge, like an elevation profile but for the water.
- **Look:** keep it original: Mizu's water blue and paper-cup cream, not Strava's orange layout.

## Privacy (on by default in shared images)
- **Ends of the route:** hide the first and last ~300–500 m of the route on shared graphics, so home or work isn't shown. Add a setting for the distance.
- **Place names:** off by default. If added, use the platform `Geocoder` (on-device, needs network on most phones, can be unavailable), show only area-level names, and never put them in shared images unless the user turns that on.
- **No hidden data:** with no basemap (option A), no tiles are fetched and no location leaves the phone. A PNG made with Canvas carries no GPS EXIF data.
- **Saved routes** stay in app-private storage. Deleting a drive deletes its route.
- **Location prompt:** the existing location prompt covers this, because tracking already uses fine location. The prompt's explanation should say routes are now saved.

## Dependencies
- **Phase 1:** none new. It uses the platform's Location, Canvas, Bitmap and FileProvider (already set up), plus Material for the recap page.
- **Phase 2 (optional):** MapLibre Native Android, the `INTERNET` permission and a tile provider account. Optionally `Geocoder` for place names.

## Reference repos (found 15 Dec 2026)
Use these to study or copy ideas from. None is added as a dependency in phase 1, and the cleanup steps are small enough to write in Kotlin. Stars, activity and licences are unchecked unless stated.
- **Background route recording:** [OpenTracks](https://github.com/OpenTracksApp/OpenTracks) (Java, Apache-2.0, a successor to My Tracks). It's the best reference for a tracking service that survives screen-off, for track-point storage and for GPX export. [OwnTracks Android](https://github.com/owntracks/android) (Kotlin) is a reference for long-running background location.
- **Thinning a route:** [simplifyK](https://github.com/yoxjames/simplifyK), a Kotlin library with Radial Distance and Ramer-Douglas-Peucker simplification. It could replace or complement the distance, heading and time thinning above.
- **Smoothing jitter (Kalman filters):** [mad-location-manager](https://github.com/yanfalcao/mad-location-manager) and [KalmanLocationManager](https://github.com/AndDevs1/KalmanLocationManager) are in Java. [tracelet_android](https://pub.dev/documentation/tracelet_android/latest) has `KalmanLocationFilter.kt` in Kotlin, which uses each fix's reported accuracy as the measurement noise.
- **GPX export (later):** [android-gpx-parser](https://github.com/ticofab/android-gpx-parser).
- **Phase 2 map image:** MapLibre's [Snapshotter example](https://maplibre.org/maplibre-native/android/examples/snapshotter/) renders a map to a Bitmap, which suits the story PNG. Add the route as a GeoJSON line layer before taking the snapshot. This combination is untested.

## Suggested build order (when approved)
1. **Prove background GPS on a real drive** with the screen off on the A52, using 3.0.1's tracking. Without this the rest is moot.
2. **Route capture:** a `RouteRecorder` next to `DriveRecorder`. Add it, don't rewrite: it holds the 60 s of fixes from before the start, the thinning, the `<id>.route` file and deletion with the drive. Add max and average speed to `DriveSummary`. Unit-test the thinning and the encoding.
3. **Recap page:** a new screen or a new top section on the drive page. It shows the route art, start and finish, and the stat tiles. Older drives with no route show stats only.
4. **Smoothness score:** draft it, calibrate it on 3–5 real drives, then show it with its breakdown.
5. **Story image:** the off-screen renderer and Share. Check how it looks in Instagram's Story editor on the phone.
6. **Privacy:** the hidden route ends, and a place-name switch if names are added.
7. **Decide on phase 2 (basemap)** after living with phase 1.

## Questions for you before building
- Route art only, or is a real street map essential from the start?
- Start/end place names: wanted at all, even off by default?
- Should the smoothness score replace or sit next to the spill count as the headline number?
- Native only, or keep the web preview in step (it can only show recorded or sample drives)?

Sources: [osmdroid wiki (unmaintained)](https://wiki.openstreetmap.org/wiki/Osmdroid) · [OSMF tile usage policy](https://operations.osmfoundation.org/policies/tiles/) · [MapLibre Native releases](https://github.com/maplibre/maplibre-native/releases)
