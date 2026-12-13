# iPhone build: research

Research only. Nothing here is implemented. Written 13 Dec 2026 against the state of Mizu then: the web app with a Capacitor 9.2 Android wrapper (`app/`), and the native Kotlin app (`native-android/`, v2.0.0). Related: [[Mizu prototype]], [[Test log]].

## Short answer

- **Any real iPhone app needs Xcode, and Xcode only runs on macOS.** There is no Windows build path. You can either borrow a Mac, rent one, or use a cloud Mac (GitHub Actions, Xcode Cloud, Codemagic).
- **Cheapest way to try Mizu on an iPhone today needs no build at all**: open the web app in Safari over HTTPS (for example via GitHub Pages). Motion and GPS work there after a tap. Vibration does not.
- **Recommended first app: wrap the existing web app with Capacitor iOS.** It is the same code that already runs on Android. It's about a day of work once a Mac is available. The only real changes are haptics (Safari has no `navigator.vibrate`) and two permission texts.
- **A native Swift port**, like the Kotlin one, is the bigger option: roughly the same size as the Android port. Worth it only if the Capacitor app feels wrong on an iPhone (haptics, frame pacing).
- **To install without paying Apple:** free Apple ID signing works, but the app stops opening after 7 days and has to be re-signed. There is a limit of 3 such apps per device. The paid Apple Developer Program costs US$99 a year and removes this; it also unlocks TestFlight and the App Store.

## What Apple requires (as of Dec 2026)

- **Xcode on macOS.** Since 28 April 2026, App Store Connect only accepts builds made with Xcode 26 or later and the iOS 26 SDK ([Apple](https://developer.apple.com/news/upcoming-requirements/?id=04282026a)). That rule is about the SDK used to build; the app can still support older iOS versions.
- **Capacitor 9 needs Xcode 27** ([Capacitor 9 environment setup](https://capacitorjs.com/docs/getting-started/environment-setup)). Mizu's `app/` is on Capacitor 9.2.
  - Beta-era notes say Xcode 27 runs only on Apple-silicon Macs with macOS 26.4 or later ([Apple forums](https://developer.apple.com/forums/thread/829619)). Check the final release notes before buying or renting a Mac on that basis.
- **Code signing.** Every app on a real iPhone must be signed.
  - **Free Apple ID ("Personal Team"):** the app works for 7 days, then must be re-signed and reinstalled. There are also caps: 3 apps per device, 10 App IDs per week and 3 test devices ([Apple: compare memberships](https://developer.apple.com/support/compare-memberships/), [Expo](https://expo.dev/blog/apple-developer-program-explained-free-vs-paid)). There is no TestFlight and no App Store.
  - **Apple Developer Program (US$99 a year):** profiles last a year. You get TestFlight for friends and testers, the App Store, and 25 Xcode Cloud hours a month ([Apple](https://developer.apple.com/xcode-cloud/get-started)).

## Option 0: the web app in Safari (works now, no build)

The web preview already handles iPhones. It has an iPhone/Android toggle, and `DeviceMotionEvent.requestPermission` is called from a tap.

- **What it needs:** HTTPS hosting. iOS gives motion and location only to secure pages. GitHub Pages from the new repo would do it.
- **What works:** motion (after a tap and Apple's prompt), GPS speed (after the location prompt), and gamepads through the Gamepad API.
- **What doesn't:** vibration. Safari still has no Vibration API ([caniuse](https://caniuse.com/mdn-api_navigator_vibrate)).
  - The slider and spill haptics would be silent. A known trick fakes a tick by toggling a hidden `<input type="checkbox" switch>` (Safari 17.4+), which plays the system switch haptic ([web-haptics](https://www.mintlify.com/lochie/web-haptics/advanced/browser-support)).
  - It gives one kind of tick only, nothing like Android's effect range. Treat it as a nice-to-have.
- **Also:** the screen may dim while driving, since there's no wake lock UI. "Add to Home Screen" gives full screen.

## Option A: Capacitor iOS (recommended first app)

Same web code, inside a native shell (WKWebView). Steps, on a Mac:

1. `npm i @capacitor/ios @capacitor/haptics`, then `npx cap add ios`, then `npx cap open ios` (opens Xcode).
2. In `Info.plist`, add the texts iOS shows in its permission prompts:
   - `NSMotionUsageDescription`, e.g. "Mizu moves the water with your car."
   - `NSLocationWhenInUseUsageDescription`, e.g. "Mizu reads your speed from GPS."
   Without these, the prompts fail, or the app is rejected or crashes.
3. **Motion permission.** Inside WKWebView, `DeviceMotionEvent.requestPermission` behaves differently from Safari: some WebKit reports say it is granted by default, others say it hangs ([WebKit bug 203287](https://bugs.webkit.org/show_bug.cgi?id=203287), [Capacitor Motion docs](https://capacitorjs.com/docs/v8/apis/motion)).
   - Keep calling it from a tap; it resolves "granted" when not needed.
   - Test on a device. If it hangs, the documented workaround is a `WKUIDelegate` permission handler in the native shell.
4. **Haptics.** Route `fillHaptic` and the spill buzz through `@capacitor/haptics` when running natively:
   - `selectionStart()`, `selectionChanged()` and `selectionEnd()` around slider drags give the iOS detent tick. Use it every 10 ml.
   - `impact({ style: 'Medium' })` at the 250 ml default; `impact({ style: 'Heavy' })` at the ends.
   - `notification({ type: 'Warning' })` when a spill starts.
   The existing Android buzz lengths stay as the fallback.
5. **Keep the screen on**, as on Android (e.g. the `@capacitor-community/keep-awake` plugin). Lock to portrait in Xcode's target settings.
6. Build to a plugged-in iPhone from Xcode, signed with a free or paid team.

**Unknowns to test on a real iPhone:**
- motion event rate in WKWebView (expect 60 Hz; Android gave ~100 Hz);
- whether the canvas keeps 60/120 fps on ProMotion phones;
- whether controller rumble works. Safari's Gamepad API has no `vibrationActuator`, as far as I could find, so expect none.

## Option B: native Swift port (like `native-android/`)

The Kotlin port is the template. The physics files (`ShallowWater`, `Calibration`, `Particles`, `SensorCar`, `Motion` filter) are plain maths with no Android imports, about 900 lines, and translate almost line for line to Swift. The 13 Kotlin unit tests port to Swift Testing the same way.

| Piece | Android (done) | iPhone equivalent |
|---|---|---|
| Accelerometer | `SensorManager` `TYPE_ACCELEROMETER` at 100 Hz | `CMMotionManager` at 100 Hz. Use raw `accelerometerUpdates` to match Android, or `deviceMotion`, which splits gravity from motion for you (but Mizu's own mount calibration already does that). **iOS reports in g, not m/s², and its axes point the other way: multiply by −9.81.** |
| GPS speed | `LocationManager` | `CLLocationManager`, `CLLocation.speed` (−1 when unknown) |
| Frame loop | `Choreographer` | `CADisplayLink` (set `preferredFrameRateRange` to 120 on ProMotion) |
| Drawing | Canvas + `drawVertices` | Core Graphics in a `UIView`, or SwiftUI `Canvas`. Metal only if the 1 700-triangle water mesh turns out slow (unlikely). |
| Light haptics | `performHapticFeedback` segment ticks | `UISelectionFeedbackGenerator.selectionChanged()` for the slider; `UIImpactFeedbackGenerator` for the default and ends |
| Spill buzz | `VibrationEffect` heavy click | `UINotificationFeedbackGenerator` `.warning`, or a short Core Haptics pattern |
| Controller | `InputDevice`, key events, `VibratorManager` | `GCController` (`extendedGamepad` buttons), rumble via `GCController.haptics` + Core Haptics |
| Dialog | `AlertDialog` | `UIAlertController` |
| Settings | `SharedPreferences` | `UserDefaults` |

**Effort:** the Android port took one long session for code, plus emulator testing. The Swift port is similar, and only testable on a Mac or a device, since the iOS Simulator has no accelerometer and no haptics.

## Building and installing without owning a Mac

Ranked from cheapest:

1. **GitHub Actions + free Apple ID + Sideloadly (no money, some friction).**
   - A workflow on the `xcode-27` runner label ([GitHub changelog](https://github.blog/changelog/2026-10-16-xcode-27-runner-image-generally-available/)) runs `xcodebuild archive ... CODE_SIGNING_ALLOWED=NO`, zips `Payload/App.app` into an unsigned `.ipa`, and uploads it as an artifact. macOS runners are free for public repos on the standard labels; check that the Xcode label counts.
   - On Windows, a sideloading tool such as Sideloadly re-signs the `.ipa` with a free Apple ID and installs it over USB ([Corellium guide](https://support.corellium.com/features/apps/sideloadly)).
   - Same limits as above: 7 days, 3 apps. It's a third-party tool that asks for Apple ID credentials, so use a spare Apple ID and get the tool only from its official site.
   - This is untested here.
2. **Paid program + GitHub Actions or Xcode Cloud → TestFlight (US$99/yr, cleanest).**
   - An App Store Connect API key stored as a repository secret lets `xcodebuild -allowProvisioningUpdates` sign in CI ([GitHub docs](https://docs.github.com/en/actions/how-tos/deploy/deploy-to-third-party-platforms/sign-xcode-applications)). Xcode Cloud does it with no setup, within 25 free hours a month.
   - The build lands in TestFlight; install from the TestFlight app on the phone. Builds last 90 days, and no Mac is ever needed.
3. **Rent a cloud Mac** (MacinCloud, AWS EC2 Mac and others) for an afternoon to run Xcode interactively. Most useful for the first Capacitor setup and for debugging device issues with Safari Web Inspector.
4. **Codemagic**: a hosted CI with a free macOS allowance (reportedly 500 min/month, unverified) and Capacitor templates.

## Recommendation

1. Now, at no cost: turn on GitHub Pages for the repo and try the web app in Safari. That shows whether motion feels right on an iPhone before any iOS work.
2. When there's a Mac (owned, borrowed or rented): do Capacitor iOS (Option A) with `@capacitor/haptics`. It's about a day of work.
3. For use beyond a week at a time, join the Apple Developer Program and ship through TestFlight from GitHub Actions.
4. Go native Swift (Option B) only if real-device tests show the WebView can't keep up. The Kotlin port's structure carries straight over.

## Sources

- Apple, SDK minimum requirements (28 Apr 2026): https://developer.apple.com/news/upcoming-requirements/?id=04282026a
- Apple, membership comparison: https://developer.apple.com/support/compare-memberships/
- Expo, free vs paid Apple developer accounts: https://expo.dev/blog/apple-developer-program-explained-free-vs-paid
- Apple, Xcode Cloud get started: https://developer.apple.com/xcode-cloud/get-started
- Capacitor environment setup: https://capacitorjs.com/docs/getting-started/environment-setup
- Capacitor, Xcode 26 requirement (Capawesome): https://capawesome.io/blog/xcode-26-requirement-for-capacitor-apps/
- Capacitor Motion docs: https://capacitorjs.com/docs/v8/apis/motion
- WebKit bug 203287 (motion permission in WKWebView): https://bugs.webkit.org/show_bug.cgi?id=203287
- MDN, `DeviceMotionEvent.requestPermission`: https://developer.mozilla.org/en-US/docs/Web/API/DeviceMotionEvent/requestPermission_static
- caniuse, Vibration API: https://caniuse.com/mdn-api_navigator_vibrate
- web-haptics browser support (switch trick): https://www.mintlify.com/lochie/web-haptics/advanced/browser-support
- GitHub, Xcode 27 runner image GA: https://github.blog/changelog/2026-10-16-xcode-27-runner-image-generally-available/
- GitHub, signing Xcode apps in Actions: https://docs.github.com/en/actions/how-tos/deploy/deploy-to-third-party-platforms/sign-xcode-applications
- Apple forums, Xcode 27 on Apple silicon only: https://developer.apple.com/forums/thread/829619
- Apple forums, unsigned CI archives: https://developer.apple.com/forums/thread/756119
- Corellium, Sideloadly guide: https://support.corellium.com/features/apps/sideloadly
- Apple, `UISelectionFeedbackGenerator`: https://developer.apple.com/documentation/uikit/uiselectionfeedbackgenerator
- Apple, Core Haptics: https://developer.apple.com/documentation/corehaptics
