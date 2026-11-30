# Dynamic Island

<img src="docs/screenshots/icon.png" width="96" align="right" alt="Dynamic Island icon">

**Live activities around your camera, for Android.** A black pill wraps your phone's punch-hole
camera and comes alive when something happens: music, calls, charging, deliveries, flights, timers,
notifications and more. It morphs with spring animations, shows two things at once, and every
detail of it is yours to change.

<br>

![Dynamic Island showing an incoming call, music with charging in a bubble, and a delivery ETA](docs/screenshots/hero.png)

<p align="center">
  <a href="https://github.com/Sooeeren/dynamic-island/releases/latest"><b>Download</b></a> ·
  <a href="#install">Install</a> ·
  <a href="#features">Features</a> ·
  <a href="#customize-everything">Customize</a> ·
  <a href="#building">Building</a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/version-0.3.1-7c5cff" alt="Version 0.3.1">
  <img src="https://img.shields.io/badge/Android-11%2B-30d158" alt="Android 11+">
  <img src="https://img.shields.io/badge/Kotlin-no%20dependencies-0a84ff" alt="Kotlin, no dependencies">
  <img src="https://img.shields.io/badge/size-2.6%20MB-64748b" alt="2.6 MB">
</p>

## Why Dynamic Island

Android tells you a lot in the status bar, but it's small, static and easy to miss. Dynamic Island
puts what matters right where you look: the camera cutout. It grows when something starts, shrinks
back into a small pill while it runs, and gets out of the way when nothing is happening.

- **It follows your camera.** The island is measured from your phone's real cutout, so it wraps the
  lens on any punch-hole phone, and you can fine-tune size and position.
- **It handles a busy phone.** Two things at once? The second one sits in a bubble beside the island.
  Messages interrupt less important pop-ups instead of waiting in line.
- **It understands your apps.** Deliveries, rides, flights, scores, workouts and more are recognised
  from the apps you already use. No integrations needed.
- **Private.** No accounts, no analytics. Everything stays on your phone; the only thing that goes
  online is the update check, which asks GitHub for the latest version and sends nothing about you.

## Features

### Live activities

- **Music** from any player: album art, a waveform in the album's colour, play / pause / skip and
  seeking. Optionally the bars follow the real audio.
- **Calls**: answer or decline from the island, then a live call timer. Meetings in Zoom, Teams,
  Meet or Discord show up too.
- **Charging** with battery level, time to full and live statistics (watts, volts, temperature …), **hotspot**, **flashlight**, **alarms** with
  snooze and dismiss, **timers and stopwatches**, **screen and voice recording**.
- **Downloads and progress**: uploads, builds, video renders, 3D prints, EV charging and Quick Share
  transfers, with a progress ring.

<table>
  <tr>
    <td><img src="docs/screenshots/music.png" alt="Expanded music player"></td>
    <td><img src="docs/screenshots/call.png" alt="Incoming call with the line-around effect"></td>
  </tr>
  <tr>
    <td align="center">Music, with seeking and controls</td>
    <td align="center">Incoming call with the <i>line around</i> effect</td>
  </tr>
</table>

### Smart notifications

The island recognises about 150 apps and the words they use, then pulls out the one value that
matters for the small island: minutes, a score, heart rate, kW or a gate.

| Type | Examples | Small island shows |
| --- | --- | --- |
| Deliveries & rides | Uber, Lyft, Bolt, DoorDash, Lieferando, Wolt, DHL | `12 min` |
| Flights & transit | Lufthansa, Ryanair, TripIt, DB Navigator, Citymapper | `Gate B12`, `4 min` |
| Live sports | ESPN, theScore, FotMob, OneFootball, Sofascore | `2–1` |
| Workouts | Strava, Google Fit, Samsung Health, Garmin | live timer, `142 bpm` |
| Smart home | Google Home, SmartThings, Home Assistant, Ring, Nest | doorbell with camera picture |
| Live Updates | any app using Android 16 Live Updates | progress and status |

<table>
  <tr>
    <td><img src="docs/screenshots/delivery.png" alt="Delivery ETA"></td>
    <td><img src="docs/screenshots/flight.png" alt="Flight with gate"></td>
  </tr>
  <tr>
    <td align="center">Delivery ETA</td>
    <td align="center">Boarding and gate</td>
  </tr>
</table>

### Do things from the island

- **Quick controls**: brightness, volume and flashlight-strength sliders, plus ringer, screenshot,
  lock and quick settings.
- **Reply to messages** without leaving your app.
- **App shortcuts**: up to six apps, one tap away.
- **Quick access icons** (optional): an app left and right of the camera while nothing else is showing.
- **Shelf**: drag text or links onto the island to keep them, paste your clipboard, then copy, share
  or drag them out again.
- **Two at once**: a second activity waits in a bubble; tap it or swipe sideways to switch.
- **Updates in the app**: once a day it checks GitHub and tells you in the island; one tap downloads
  and installs the new version (Android asks you to confirm). The daily check can be turned off.

<table>
  <tr>
    <td><img src="docs/screenshots/controls.png" alt="Quick controls"></td>
    <td><img src="docs/screenshots/reply.png" alt="Inline reply"></td>
  </tr>
  <tr>
    <td align="center">Quick controls</td>
    <td align="center">Inline reply</td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/alarm.png" alt="Alarm with snooze and dismiss"></td>
    <td><img src="docs/screenshots/split.png" alt="Music with charging in a bubble"></td>
  </tr>
  <tr>
    <td align="center">Alarm, with a looping effect while it rings</td>
    <td align="center">Music with charging in the bubble</td>
  </tr>
</table>

### Little touches

A face scan animation on the lock screen while face unlock looks for you, an unlock animation (a
lock that opens into a check mark), unreplied messages that stay in the island until you answer
(reply right from the list), a green / orange dot beside the island while the camera or microphone
is in use, Bluetooth and headphone connections, silent / vibrate / airplane mode, low battery and
fully charged, and a volume bar.

**Front camera buddy.** When an app turns on the front camera for a selfie or video call, a cute
animal in a soft bubble pops into the island so you look into the camera (the back camera just gets
the usual dot). Pick a puppy, kitten, fox, panda, unicorn, … "Surprise me" or your own emoji;
choose how it moves (bounce, wiggle, peek-a-boo, heartbeat, spin, float), its size and side, and
what sits on the other side of the camera: sparkles, another buddy, text, an arrow, eyes or hearts.

**Brainrot timer.** Off by default. Turn it on and the island counts while you scroll in Instagram,
TikTok, YouTube, Snapchat, X, Reddit or any app you choose. The time turns orange and then red, the
big card shows today's total and how often you opened the app, and it can remind you every few
minutes. The times never leave your phone.

## Customize everything

<p align="center"><img src="docs/screenshots/settings.png" alt="Settings: home, look & animation, and a notification type"></p>

- **Size & position** with a live preview: offset, height, idle width, small and big widths, corners.
- **Look**: black (blends with the camera), Material You, or your own colour; accent colour; outline.
- **Animation**: Spring, Bouncy, Smooth, Snappy or Fade, at any speed.
- **Entrance**: how new activities (music, timers, deliveries …) appear. None by default, or one of
  8 styles: Pop, Drop, Stretch, Jelly, Flip, Ripple, Bloom and Genie. Set globally, per activity,
  type and app.
- **Alert effects**: a line running around the island, rainbow ring, glow, pulse, shimmer or flash.
- **Visibility**: only during events, or always there like iOS.
- **Gestures**: tap, double tap, long press and swipe down can each expand, open quick controls or
  shortcuts, open the app, play / pause, toggle the flashlight, take a screenshot, lock and more.
- **Per activity, per notification type and per app**: on or off, pop open or stay small, colour,
  icon, animation, effect and how long it stays.

## Install

1. Download `DynamicIsland-0.3.1.apk` from the
   [latest release](https://github.com/Sooeeren/dynamic-island/releases/latest) and open it.
   If Play Protect warns you, tap **More details → Install anyway**.
2. Open **Dynamic Island** and turn on the **Accessibility service** (it only draws the island; it
   doesn't read your screen) and **Notification access** (for music, calls and smart notifications).
3. Toggle greyed out? Android blocks these for apps installed from a file: open **App info → ⋮ →
   Allow restricted settings**, then try again.
4. Use **Size & position** to fit the island to your camera, and **Try it** to preview everything.

Requires Android 11 or newer and a phone with a punch-hole camera (other phones get the island
centred at the top).

## Building

You need the Android SDK and JDK 17 or newer (Android Studio's bundled JBR works).

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
.\gradlew.bat assembleRelease    # app/build/outputs/apk/release/app-release.apk
```

The app has no third-party dependencies: plain Kotlin and Android views. See [AGENTS.md](AGENTS.md)
for how the code is organised.

## Contributors

- [Sooeeren](https://github.com/Sooeeren): idea, design direction and testing
- [Claude](https://claude.ai) (Anthropic): implementation, as an AI pair programmer

AI assistants working on this project add themselves here and in [AGENTS.md](AGENTS.md#ai-contributors).
