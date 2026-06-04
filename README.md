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
- **Save & share**: dumps the last 60 s of audio + the detector's event log + current profile to a zip you can immediately share via the system share sheet (Drive, email, messaging — whatever's installed). Use this when something looked wrong; the bundle has everything needed to reproduce.

## Debug recordings

Tapping **Save & share** writes a zip to `Android/data/com.digrobotics.repcounter/files/recordings/` and opens a share sheet. The zip contains:

- `rep-rec-YYYYMMDD-HHMMSS.wav` — mono 16-bit PCM at the configured sample rate.
- `rep-rec-YYYYMMDD-HHMMSS.json` — full profile snapshot, every detected event with timestamp, summary (count, cadence, state), device + app version.

To inspect a recording on your laptop without sending it anywhere:

```
uv run tools/analyze_recording.py path/to/rep-rec-*.zip
```

This produces a PNG next to the zip showing waveform, spectrogram, and a comparison between the live detector's events (red) and an offline rerun with the same parameters (green). Discrepancies usually indicate streaming-specific issues (e.g. the running-max normalization picking up extra-quiet events).

You can also experiment with different parameters offline:

```
uv run tools/analyze_recording.py rec.zip --sq-band 1500 6000 --k 3.0 --refractory 0.3
```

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
