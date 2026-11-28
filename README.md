# Dynamic Island for Android

Turns the front-camera punch-hole into a live, animated pill, iOS style.

| Shows | How it looks |
|---|---|
| **Music** (any player: Spotify, YouTube Music, …) | Album art + equalizer in the album's colour; tap for title, progress bar and ⏮ ⏯ ⏭ |
| **Charging** | ⚡ + battery %; drops down with "Full in 1 h 12 min" when you plug in |
| **Hotspot** | Hotspot icon + pulsing dot while it's on |
| **Calls** | Incoming call with answer / decline buttons; live call timer |
| **Flashlight** | Shows while it's on, tap → "Turn off" |
| **Downloads & progress** | App icon + progress ring; expanded shows title, % and bar (Play Store, browsers, Telegram, …) |
| **Timers & stopwatches** | Live countdown / count-up from any app that shows a chronometer notification |
| **Navigation** | Turn arrow + distance; expanded shows the next instruction (Google Maps, Waze, …) |
| **Message reply** | Notification peeks with a *Reply* button: type and send without leaving your app |
| **Quick controls** | Brightness, volume and flashlight-strength sliders + ringer, screenshot, lock, quick settings |
| **App shortcuts** | Up to 6 apps of your choice, one tap away |
| Alerts | Silent / vibrate / ring, airplane mode, headphones connected, volume bar, low battery, fully charged, camera / mic in use |

### Smart live activities (recognised from other apps' notifications)
Delivery & rideshare ETAs · flights (boarding, gate changes) · transit stops · theme parks · live sports scores · workouts & heart rate · screen / voice recording · online meetings · alarms (snooze / dismiss) · builds, video renders, 3D prints, EV charging, Quick Share transfers · smart-home & doorbell alerts · Android 16 Live Updates. The app that posted it, its category and its words decide the kind; ETAs, scores, bpm, kW, gates and times are pulled out for the small island.

Also: unlock animation (lock → check), any Bluetooth device connecting, a real audio waveform for music (optional, needs the microphone permission), and the **Shelf**: drag text or links onto the island to keep them, paste the clipboard into it, then copy, share or drag them out again.

### Visibility & effects
- **Only during events** (default) or **Always visible** like iOS.
- **Alert effects** when a notification or call arrives: line running around the island, rainbow ring, glow, pulse, shimmer, flash. Can be set per app; a ringing call or alarm keeps its effect looping.

### Several things at once
- The most important running activity gets the island (call > music > navigation > flashlight > timer > hotspot > downloads > charging); the next one sits in a **bubble** beside it. Tap the bubble or swipe sideways to swap.
- Alerts have priorities: a notification interrupts a "just plugged in" peek immediately, a newer message replaces an older one after 1.2 s, and while others are waiting each alert is kept short. Nothing piles up.

### Customize everything (in the app)
- **Size & position**: horizontal / vertical offset, height, idle width, small width, big width, big corner radius, with a live Idle / Small / Big preview.
- **Look & animation**: Black, Material You or a custom island colour; accent colour; outline (none / subtle / accent); animation style (Spring, Bouncy, Smooth, Snappy, Fade) and speed; how long alerts stay; split bubble; idle pill; hide in fullscreen; haptics.
- **Live activities**: each one on/off, *pop open (big)* or *stay small*, its own colour and animation, plus a Test button.
- **Apps**: per app: show or not, big card or small pill, icon (app icon / picture / symbol / none), colour, animation, duration, quick reply, music on/off, plus a Test button.
- **Gestures**: tap, double tap, long press and swipe down can each be *expand, quick controls, app shortcuts, open app, play/pause, flashlight, screenshot, notifications, quick settings, lock screen* or *nothing*.
- **Shortcuts**: pick and order up to 6 apps.

## Build

Requires the Android SDK (`local.properties` points to it) and JDK 17+ (Android Studio's bundled JBR works).

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`. Or open the folder in Android Studio and hit Run.

## Setup on the phone

1. Install the APK and open **Dynamic Island**.
2. **Accessibility service → Enable.** This is only used to get a window that may draw over the status bar / camera cutout. It reads no screen content.
3. **Notification access → Grant.** Needed for music, calls and notification peeks.
4. Optional: **Modify system settings → Allow** so the brightness slider works (moving it switches off auto-brightness).
5. Pick your shortcut apps under **App shortcuts**.
6. If a toggle is greyed out (Android 13+ blocks this for sideloaded apps): *App info → ⋮ → Allow restricted settings*, then try again.
7. If the pill isn't perfectly centred on your camera, use the sliders under **Appearance**. Use **Try it** to preview every activity.

## Notes / limits

- Requires Android 11+ (minSdk 30). Camera position is read from the display cutout; on phones without one the pill sits top-centre.
- Hidden in landscape and (optionally) in fullscreen apps.
- The equalizer is decorative; real audio levels would need the microphone permission.
- Hotspot uses the system's `WIFI_AP_STATE_CHANGED` broadcast; connected-device count isn't available to normal apps.
- Some OEM skins (MIUI, ColorOS…) aggressively kill background services; exclude the app from battery optimisation if the island disappears.

## Code map

- `IslandService` / `NotificationListener` (`Services.kt`): the two system hooks.
- `IslandController`: what to show, priorities, alert queue, gestures, camera geometry.
- `ui/IslandView`: the animated pill (spring morphing, clipping, touch).
- `ui/Cards`: compact + expanded layouts for each activity.
- `ui/MoreCards`: downloads, timers, navigation, camera/mic, volume HUD, quick controls, shortcuts.
- `sources/Sources.kt`: battery, hotspot, torch, music sessions, calls / live notifications / replies, ringer, airplane, audio devices, volume, camera & mic.
- `sources/DeviceControls`: brightness, volume, flashlight strength, ringer, system actions.
- `MainActivity`: setup, toggles, calibration, previews.
