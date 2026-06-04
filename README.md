# Rep Counter (Android)

Acoustic rep counter for hand grippers and other equipment with a distinct click on each rep. Native Kotlin + Jetpack Compose. The DSP is a direct port of the desktop Python prototype: band-limited spectral flux onset detection with adaptive median + MAD thresholding.

## Build with GitHub Actions (recommended — no local Android toolchain needed)

1. Push this directory to a GitHub repository.
2. GitHub Actions will run on every push. After ~3–5 minutes:
   - Go to **Actions** → latest run → **Artifacts**.
   - Download `rep-counter-debug` (or `rep-counter-release`).
   - Unzip; install the `.apk` on your phone via:
     ```
     adb install -r rep-counter-debug.apk
     ```
     or transfer it to the device and tap to install (enable "install unknown apps" for your file manager).
3. Both builds are signed with the Android debug keystore — fine for sideloading on your own device.

## Build locally

Requirements: JDK 17, Android SDK with platform 34 + build-tools 34.

```
chmod +x ./gradlew
./gradlew :app:assembleDebug
```

APK lands at `app/build/outputs/apk/debug/app-debug.apk`.

## What the app does

- Listens to the mic at 48 kHz mono.
- Runs band-limited spectral flux onset detection (squeeze band default 3–8 kHz, release band 0.5–2.5 kHz).
- Auto-starts counting on first detected squeeze, auto-stops after 30 s or 5 s of silence.
- Shows: live rolling spectrogram (6 s), flux + adaptive threshold curves, event markers, count, cadence, consistency.
- Calibration sliders for band, sensitivity (k·MAD), refractory, set timeout, quiet timeout — change live during use.

## File layout

```
app/src/main/java/com/digrobotics/repcounter/
  MainActivity.kt              entry, permission flow, Compose root
  Profile.kt                   detection parameters data class
  StreamingDetector.kt         DSP core (port of Python prototype)
  SetController.kt             state machine for the rep set
  AudioEngine.kt               AudioRecord wrapper, audio thread
  RepCounterViewModel.kt       bridges audio + DSP to UI via StateFlow
  ui/
    RepCounterScreen.kt        Compose layout (stats / spectrogram / flux / sliders)
    SpectrogramView.kt         Canvas: rolling spectrogram with band guides
    FluxTimelineView.kt        Canvas: flux + threshold + event markers
    PermissionPrompt.kt        first-run mic permission screen
```

## Known limitations of this prototype

- Squeeze detection drives the count; releases are visualized but not used (the low-frequency band is too easily polluted by breathing and ambient noise).
- AudioRecord source is `VOICE_RECOGNITION` (or `UNPROCESSED` where available). Some devices apply aggressive noise suppression on `MIC`, which would mask the click transients we depend on.
- No profile persistence yet — slider changes reset on app restart. Easy to add via DataStore.
- Background recording is not implemented; the app stops capture when sent to the background. Add a foreground service if you want continuous counting.
