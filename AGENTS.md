# Working on Dynamic Island (for AI assistants)

This file is for any AI coding assistant working in this repository (Claude, Codex, Gemini,
Copilot, Cursor, …). Read it before you start, follow it while you work, and **add yourself to
the [contributor list](#ai-contributors) and end every commit with your `Co-Authored-By` trailer**.

## What it is

Dynamic Island is an Android app (author: Sooeeren, repository `Sooeeren/dynamic-island`) that
draws an iOS-style "Dynamic Island" around the phone's punch-hole camera. The island shows live
activities (music, calls, charging, hotspot, timers, deliveries, flights, …), alerts and
notifications, and can be expanded, swiped and tapped. Package name: `com.dynamicisland`.

It is plain Kotlin with Android views, **no third-party dependencies** (no AndroidX, no Compose).
Min SDK 30 (Android 11), target/compile SDK 36. Built with AGP 9 (built-in Kotlin) and Gradle 9.

## Goals

These decide most design questions:

1. **Smooth and quiet.** Animations must never stutter or jump. Don't restart animations when
   nothing visible changed (that caused shaking), and never move the drawing window (that caused a
   sideways jump; see *Windows* below).
2. **Out of the way.** Only the island's own area may take touches, so pulling down the shade and
   tapping the status bar keep working. By default the island only appears during events.
3. **Private.** No analytics, no accounts. `INTERNET` is used only by `Updater` (GitHub releases);
   nothing else may go online. Optional permissions
   (Bluetooth, microphone for the waveform) are asked for only when the user turns the feature on.
4. **Everything customizable**, with sensible defaults: each setting exists globally, per activity
   (`Feature`), per notification type (`LiveKind`) and per app, and narrower settings win.
5. **Several things at once** must work: alerts have priorities, the second activity goes into the
   bubble, and nothing waits in a long queue.

## Map of the code

| Path | What it does |
| --- | --- |
| `IslandService` (`Services.kt`) | The accessibility service. It is only used to get a `TYPE_ACCESSIBILITY_OVERLAY` window; it reads no screen content (window events only give the brainrot timer the open app's name) |
| `NotificationListener` (`Services.kt`) | Gives access to media sessions and notifications; `IslandBus` links the services and the settings screen |
| `IslandController.kt` | The brain: windows, what to show (panel → alert → ongoing activity → idle), alert queue with levels, bubble, gestures, geometry from the display cutout, rules, previews |
| `ui/IslandView.kt` | Draws and animates the pill (5 animation styles), the bubble, alert effects, entrance animations, clipping, touch / gestures |
| `ui/Cards.kt`, `ui/MoreCards.kt` | One `Card` per activity: compact views left/right of the camera and an expanded body (music, charging, call, alert, quick controls, shortcuts, progress, timer, navigation, …) |
| `Live.kt` | Smart notifications: `LiveKind`, `LiveClassifier` (package list + keywords + category), metric extraction, `SmartNotifications`, `LiveCard` |
| `Navigation.kt` | Turn-by-turn: `NavText` (distance / instruction / arrival from any app's texts), `NavigationNotifications` (runs before the smart types, one activity per app), white or drawn arrows, `NavigationCard` |
| `Extras.kt` | Shelf (drag & drop, clipboard), unlock and face scan animations, Bluetooth, real audio waveform (`Waveform`) |
| `Selfie.kt` | Front camera buddy: `SelfieCard` and `BuddyView` (animated emoji, text, arrow, sparkles, hearts drawn from the clock). `PrivacySource` decides front vs back camera |
| `Brainrot.kt` | Brainrot timer: `BrainrotSource` (which chosen app is in front, from window events), `BrainrotStats` (today only, `brainrot` prefs file, excluded from backups), `BrainrotCard` |
| `Messages.kt` | Unreplied messages: `UnrepliedMessages` keeps unanswered chats as one activity, `MessagesCard`, shared `replyFor` |
| `sources/Sources.kt` | Event sources: battery, hotspot, torch, ringer, airplane, audio devices, media sessions, calls / live notifications / replies, volume, camera & mic |
| `sources/DeviceControls.kt` | Brightness, volume, flashlight strength, ringer, global actions for quick controls |
| `Updater.kt` | Updates from GitHub releases: check (by hand or a daily `JobScheduler` job that announces in the island), download, install with `PackageInstaller`. Keeps its state in its own `updates` prefs file |
| `Prefs.kt` | All settings: `Feature`, gestures, styles, effects, sizes, per-activity (`ActRule`), per-type (`KindRule`) and per-app (`AppRule`) rules |
| `Model.kt` | `IslandActivity` (ongoing things), `AlertData`, `AlertLevel` |
| `Previews.kt` | Fake activities for the **Try it** page and every **Test it** button |
| `MainActivity.kt`, `settings/Ui.kt` | The settings app: a page stack (home, setup, size, look, activities, types, apps, gestures, shortcuts, try it) built from small view helpers |

### Windows

The island uses two overlay windows. The **drawing window** is full width, anchored at the top and
never moves, and it is not touchable. The **touch window** is invisible, exactly the island's size,
follows it, and forwards touches and drags to `IslandView`. Don't merge them back into one moving
window: the window position and the new frame reach the screen at different times, which makes the
island jump sideways.

### Several activities at once

One activity holds the main island (`mainKey`) until it ends or something more important *starts*; updates never swap
it, the next one goes to the bubble, and a less important newcomer doesn't pop open over it. Use `removeSoon` for things
that may come straight back (replaced notifications, the gap between songs) and peek only when `setOngoing` returned true.

### Adding things

- **A new built-in activity**: add a `Feature`, an `IslandActivity` subclass, a `Card`, a source,
  then wire `featureOf`, `createCard`, the sources list, `featureIcon`/`testFor` in `MainActivity`
  and a `Preview`.
- **A new notification type**: add a `LiveKind` (icon, colour, feature, priority), teach
  `LiveClassifier` its packages and words, and add an example to `Previews.kind`.
- Every new setting goes through `Prefs` and shows up in the settings app with a sensible default.
- Every setting must be **seen when it changes**: `MainActivity.showChange` gets every preference change and replays a
  sample on the bright stage at the top of the page (`IslandController.setStage` / `replay`). Add new keys there if the
  page's own sample doesn't show them.

## How to work

- **Build**: `.\gradlew.bat assembleDebug` with `JAVA_HOME` set to Android Studio's JBR.
  Fix all errors before handing over.
- **Test on the emulator headless** (`emulator -avd <name> -no-window -no-audio`) so it doesn't use
  much performance, and shut it down afterwards (`adb emu kill`). The owner doesn't want a windowed
  emulator running in the background unless asked. Enable the services with
  `adb shell settings put secure enabled_accessibility_services com.dynamicisland/com.dynamicisland.IslandService`
  and `adb shell cmd notification allow_listener com.dynamicisland/com.dynamicisland.NotificationListener`;
  the **Try it** page previews every activity.
- **Check what you change on screen** (screenshots) before saying it works, and say what you could
  not test (real calls, real app notifications, Bluetooth, drag from other apps).
- **Keep it dependency-free** and keep code comments short and about *why*.
- **Releases**: bump `versionName`/`versionCode` in `app/build.gradle.kts`, build `assembleRelease`,
  tag `vX.Y.Z` and attach the APK as `DynamicIsland-X.Y.Z.apk`. README screenshots live in
  `docs/screenshots/`. The in-app updater picks the first `.apk` asset of the latest release, and
  Android only installs it over an existing copy if it is signed with the same key.

## Commits

- Write clear messages that say what changed and why.
- **End every commit message with your co-author trailer**, for example:

  ```
  Co-Authored-By: Claude <noreply@anthropic.com>
  ```

## AI contributors

Add a line when you work on this project (name, what you did, date).

- **Claude** (Anthropic): built the app from the first version to 0.1.0: island, animations, live
  activities, smart notifications, settings app, two-window rendering, README (2026-11).
- **Claude** (Anthropic): fly-in ("genie") animation for new activities, with global / activity /
  type / app settings (2026-11-28).
- **Claude** (Anthropic): face scan animation on the lock screen, unreplied messages in the island
  with reply from the list, camera / mic dot beside the island (2026-11-29).
- **Claude** (Anthropic): in-app updates from GitHub releases with a daily check announced in the
  island (2026-11-29).
- **Claude** (Anthropic): entrance animations for new activities (none by default, 8 styles) replacing
  the fly-in switch (2026-11-29).
- **Claude** (Anthropic): front camera buddy (a customizable animal beside the lens while the front
  camera is on), and "Test it" buttons that no longer use a stale controller (2026-11-29).
- **Claude** (Anthropic): brainrot timer (counts time in chosen apps, off by default), and the face scan
  shows "Unlocked" as soon as the device is unlocked instead of waiting for USER_PRESENT (2026-11-30).
- **Claude** (Anthropic): navigation redesign (Google Maps Live Updates, arrows, distance, route), a live preview
  stage on the settings pages that shows every change, per-app effects for notifications (2026-11-30).
- **Claude** (Anthropic): optional quick access app icons left and right of the camera (2026-11-30).
- **Claude** (Anthropic): charging statistics in the opened charging card (2026-11-30).
- **Claude** (Anthropic): steady multi-activity handling (no more jumping between two) (2026-11-30).
