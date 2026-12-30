# BlinkTap

An Android app (Kotlin) that monitors your front camera for **both-eyes blinks** and taps (or holds) a chosen spot anywhere on your screen — tuned for **low-latency Geometry Dash** gameplay.

## Features

- **Low-latency blink detection**: Edge-triggered on eye **close** (doesn't wait for your eyes to reopen) using bundled **ML Kit Face Detection** in fast mode (`PERFORMANCE_MODE_FAST`, landmarks/contours disabled, 480×360 analysis frames, `STRATEGY_KEEP_ONLY_LATEST`).
- **Selectable tracked eye(s)**: Choose **Both**, **Left Only**, or **Right Only** in the tuning panel (with hysteresis to reject jitter and inactive eye dimming on the live meter).
- **Two Geometry Dash modes**:
  - **TAP** (Cube / UFO / Ball / Spider): Fires a crisp tap the instant the tracked eye(s) close.
  - **HOLD** (Ship / Wave / Robot): Presses down when the tracked eye(s) close and smoothly holds using `StrokeDescription.continueStroke(...)` until they open (with automatic face-loss and max-hold safety releases).
- **Floating crosshair & mini control pill**:
  - Unlock the crosshair to drag it over any spot in Geometry Dash.
  - Lock it to make it **100% click-through** (`FLAG_NOT_TOUCHABLE`) so taps land on the game underneath.
  - Saves **separate portrait and landscape coordinates** automatically.
  - Floating pill lets you pause/resume, switch `TAP` / `HOLD`, lock/unlock the crosshair, or stop without leaving Geometry Dash.
- **Built-in calibration & jump tester**: Live front-camera preview, left/right eye openness bars with threshold lines, FPS / inference latency readout, and a jumping GD-style cube to test your timing before playing.

## Download & Install on Your Android Phone

1. Download **[BlinkTap-v1.0.3.apk](https://github.com/CharCoal-hash/BlinkTap/raw/main/downloads/BlinkTap-v1.0.3.apk)** (**6.0 MB**) directly on your phone and tap to install (Android 8.0+ / API 26+).
   - *Model note:* Uses Google Play Services ML Kit face detection, so the face model downloads automatically via Play Services on install.
2. Open **BlinkTap** and enable the three permissions:
   - **Front Camera**
   - **Display Over Other Apps**
   - **Accessibility → BlinkTap Gesture Service**
     - *Android 13+ note*: If the Accessibility toggle is grayed out after sideloading, go to **Settings → Apps → BlinkTap → ⋮ → Allow restricted settings**, then try again.
3. Tap **START OVERLAY**, test your timing on the jumping cube, and adjust **Blink Sensitivity** so normal blinks trigger cleanly without false hits.
4. Open **Geometry Dash** (landscape), tap the **Move/Lock icon** on the floating pill, drag the crosshair to where you jump, then tap **Lock** again so touches pass straight through to the game.

## Build & Test

```bash
gradle testDebugUnitTest assembleRelease
```

The compact signed APK is written to:
`app/build/outputs/apk/release/app-release.apk`

## Geometry Dash Tuning Tips

- **Cube / UFO / Ball**: Use **TAP** mode, `1 frame` confirm, `60–80 ms` cooldown, `20–30 ms` press duration.
- **Ship / Wave**: Switch to **HOLD** mode straight from the floating pill mid-game!
- **Lighting**: Good front lighting (facing a lamp or window) makes ML Kit's eye probabilities much cleaner and faster.
- **Glasses glare**: If glare causes false drops, lower **Blink Sensitivity** to `~28–32%` or set **Confirm Frames** to `2`.
