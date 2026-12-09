<div align="center">
  <img src="docs/app-icon.png" alt="SpectraSense App Icon" width="96" height="96" />

  <h1>SpectraSense</h1>
  <p><strong>Native Android RTL-SDR V3/V4 Wideband Spectrum Analyzer, Automatic Modulation Classifier &amp; RF Copilot</strong></p>

  <p>
    <img src="https://img.shields.io/badge/Kotlin-2.4-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin" />
    <img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-FFB07C?style=for-the-badge&logo=jetpackcompose&logoColor=181719" alt="Jetpack Compose" />
    <img src="https://img.shields.io/badge/Android-API%2024%E2%80%9336-3DDC84?style=for-the-badge&logo=android&logoColor=black" alt="Android API" />
    <img src="https://img.shields.io/badge/USB%20OTG-RTL2832U%20V3%2FV4-E07A5F?style=for-the-badge" alt="RTL2832U" />
    <img src="https://img.shields.io/badge/DSP-2048pt%20Radix--2%20FFT-FFB07C?style=for-the-badge" alt="DSP FFT" />
    <img src="https://img.shields.io/badge/CI-GitHub%20Actions-2088FF?style=for-the-badge&logo=githubactions&logoColor=white" alt="GitHub Actions" />
  </p>
</div>

---

## Visual Theme & App Identity

SpectraSense pairs a custom **Warm Charcoal & Soft Peach** RF spectrum launcher icon (`docs/app-icon.png`) with a unified Material 3 interface designed for low-glare field inspection:

| Role | Color | Hex |
| :--- | :--- | :--- |
| **Primary Background** | Dark Charcoal | `#181719` |
| **Surface / Card** | Muted Slate | `#252326` |
| **Primary Accent / Trace** | Soft Peach | `#FFB07C` |
| **Secondary Accent** | Terracotta | `#E07A5F` |
| **Primary Text** | Warm Off-White | `#F5EBE6` |

---

## Screenshots

<table>
  <tr>
    <td align="center" width="50%">
      <img src="docs/screenshot-inspector.jpg" alt="Signal Inspector Mode" />
      <br />
      <strong>State A — Signal Inspector &amp; Live Waterfall</strong>
      <br />
      <sub>Real-time PSD spectrum, peak hold &amp; baseline traces, thermal waterfall, live AMC metrics (OBW, SNR, PAPR, Duty), frequency step arrows (<code>10 kHz / 100 kHz / 1 MHz</code>), Start/Stop streaming, WFM/NFM/AM audio demod, and .cu8 IQ recording.</sub>
    </td>
    <td align="center" width="50%">
      <img src="docs/screenshot-copilot.jpg" alt="Expanded RF Copilot Drawer" />
      <br />
      <strong>State B — Expanded RF Copilot Drawer</strong>
      <br />
      <sub>Slide-over RF analysis workspace with cropped waterfall spectrogram context, structured modulation breakdown, and one-tap interactive SDR control chips.</sub>
    </td>
  </tr>
</table>

---

## Key Capabilities

- **Native Android USB Host Driver (`UsbRtlSdrDriver`):** Direct `UsbManager` + `UsbDeviceConnection` bulk transfer (`endpoint 0x81`) and `0x40`/`0xC0` I2C register control for RTL2832U (`0x0bda:0x2838` / `0x2832`), supporting **RTL-SDR Blog V3 (R820T2)** with automatic Q-branch Direct Sampling (`< 28.8 MHz`) and **RTL-SDR Blog V4 (R828D)** with `+28.8 MHz` HF upconverter LO offset and GPIO band switching.
- **Zero-Allocation DSP Pipeline (`FftProcessor`):** Pre-allocated `FloatArray` buffers running 4-term Blackman-Harris windowing, 2048-point in-place Radix-2 Cooley-Tukey FFT, DC offset & LO-spike removal, and wideband frequency-hopping stitching (`2.0 MHz` usable step per hop).
- **Decoupled Real-Time Streaming & Audio (`AudioDemodulator`):** Dedicated `Dispatchers.IO` USB bulk acquisition loop (`32 KB` I/Q frames) feeds a sample-exact `48 kHz` `AudioTrack.WRITE_BLOCKING` worker thread with jitter buffering for smooth **WFM**, **NFM**, and **AM/OOK** audio without FFT-induced stutters, alongside one-tap **Start / Stop** streaming and **◀ / ▶** triangle frequency stepping (`10 kHz`, `100 kHz`, `1 MHz`).
- **Automatic Modulation Classifier (`ModulationClassifier`):** Extracts real 99% Occupied Bandwidth (`OBW`), `SNR`, `PAPR`, burst `Duty Cycle`, envelope coefficient of variation, and instantaneous frequency variance to classify `OOK / ASK`, `FSK / GFSK`, `NFM Voice`, `WFM Broadcast`, `AM`, and `CW Carrier`.
- **IQ Capture & Landscape Technical UI:** Raw interleaved `uint8` `.cu8` file capture (`IqRecorder`) saved to `Downloads/SDR_Captures/` via `MediaStore`, rendered in a locked `sensorLandscape` Warm Charcoal (`#181719` / `#252326`) & Soft Peach (`#FFB07C`) UI with `JetBrains Mono` tabular numerals (`tnum`).

---

## Project Structure

```text
.
├── .github/workflows/
│   └── android-ci.yml                  # Debug/Release APK & AAB CI/CD workflow
├── app/
│   ├── build.gradle.kts                # App module Gradle config & signingConfigs
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml     # Landscape lock, USB host & OTG intent filter
│       │   ├── java/com/example/
│       │   │   ├── MainActivity.kt     # Edge-to-edge landscape entry point
│       │   │   ├── sdr/
│       │   │   │   ├── ai/
│       │   │   │   │   └── RfCopilotRepository.kt       # Copilot interface & telemetry formatter
│       │   │   │   ├── driver/
│       │   │   │   │   ├── SdrDataSource.kt             # Unified uint8 I/Q stream contract
│       │   │   │   │   └── UsbRtlSdrDriver.kt           # RTL2832U / R820T2 / R828D USB OTG driver
│       │   │   │   ├── dsp/
│       │   │   │   │   ├── AudioDemodulator.kt          # Buffered 48 kHz AudioTrack WFM/NFM/AM demod
│       │   │   │   │   ├── FftProcessor.kt              # 2048-pt Blackman-Harris Radix-2 FFT
│       │   │   │   │   ├── IqRecorder.kt                # MediaStore .cu8 IQ file writer
│       │   │   │   │   ├── ModulationClassifier.kt      # Statistical AMC & OBW/SNR/PAPR/Duty
│       │   │   │   │   └── WaterfallBuffer.kt           # ARGB_8888 thermal spectrogram buffer
│       │   │   │   ├── model/
│       │   │   │   │   └── SdrModels.kt                 # Domain models, band & step presets, metrics
│       │   │   │   └── ui/
│       │   │   │       ├── SpectraSenseScreen.kt        # Adaptive dual-state workspace
│       │   │   │       ├── SdrViewModel.kt              # Decoupled USB IO + DSP coroutine controller
│       │   │   │       └── components/
│       │   │   │           ├── CopilotDrawerSidebar.kt  # State B: RF Copilot drawer
│       │   │   │           ├── SdrDialogs.kt            # Hardware selector & Band/MHz keypad
│       │   │   │           ├── SignalInspectorSidebar.kt# State A: Inspector & gain/demod controls
│       │   │   │           ├── SpectrumWaterfallViewport.kt # PSD Canvas + Waterfall + Step Arrows
│       │   │   │           └── TopControlBar.kt         # Hardware, Band, SWEEP/LOCK, Start/Stop & Gain
│       │   │   └── ui/theme/                            # Warm Charcoal & Soft Peach M3 theme
│       │   └── res/
│       │       ├── drawable/spectrasense_icon.jpg       # Warm Charcoal & Soft Peach adaptive logo
│       │       ├── font/                                # Bundled Inter & JetBrains Mono TTFs
│       │       └── xml/device_filter.xml                # RTL2832U USB VID/PID filters
│       └── test/java/com/example/
│           └── SdrDspPipelineTest.kt                    # FFT, AudioDemodulator & AMC unit tests
├── docs/
│   ├── app-icon.png                                     # SpectraSense app logo (Warm Charcoal/Peach)
│   ├── screenshot-copilot.jpg
│   └── screenshot-inspector.jpg
└── gradle/libs.versions.toml                            # Centralized dependency version catalog
```

---

## App System Architecture

```mermaid
flowchart LR
    USB["RTL-SDR V3 / V4 USB OTG\n(UsbManager Endpoint 0x81)"] -->|uint8 I/Q bytes| DRV["UsbRtlSdrDriver\n(I2C R820T2 / R828D)"]
    DRV -->|32 KB I/Q frames\nDispatchers.IO| VM["SdrViewModel\n(USB Acquisition + CONFLATED Channel)"]

    VM -->|Queued I/Q chunks| AUD["AudioDemodulator\n(Dedicated 48 kHz WRITE_BLOCKING Thread)"]
    VM -->|MediaStore stream| REC["IqRecorder\n(Downloads/SDR_Captures/*.cu8)"]
    VM -->|Dispatchers.Default| FFT["FftProcessor\n(2048-pt Blackman-Harris)"]
    VM -->|Channel metrics| AMC["ModulationClassifier\n(OBW, SNR, PAPR, Duty, AMC)"]

    FFT -->|PSD dBFS bins| WF["WaterfallBuffer\n(ARGB_8888 Bitmap)"]
    FFT --> UI["Jetpack Compose UI\n(Warm Charcoal & Soft Peach)"]
    WF --> UI
    AMC --> UI
    VM --> COP["RfCopilotRepository\n(Telemetry + Waterfall Crop)"]
    COP <--> UI
```

---

## Tech Stack

| Layer | Technology |
| :--- | :--- |
| **Language** | Kotlin 2.4 |
| **UI & Graphics** | Jetpack Compose, Material Design 3 (`Warm Charcoal #181719` & `Soft Peach #FFB07C`), `Canvas`, `ARGB_8888` `Bitmap` |
| **Concurrency** | Kotlin Coroutines (`Dispatchers.IO`, `Dispatchers.Default`), `Channel`, `StateFlow`, `collectAsStateWithLifecycle` |
| **USB & Audio** | Android `UsbManager` (USB Host Bulk & Control Transfers), Android `AudioTrack` (`48 kHz PCM_16BIT`, `WRITE_BLOCKING`) |
| **Storage** | Android `MediaStore.Downloads` (Zero-permission `.cu8` I/Q capture on Android 10+) |
| **Typography** | Bundled `Inter` & `JetBrains Mono` (`fontFeatureSettings = "tnum"`) |
| **Build & CI** | Gradle Kotlin DSL (`9.3.1`), AGP `9.1.1`, GitHub Actions, `apksigner` / `zipalign` |

---

## How to Build

### Prerequisites
- **JDK 21** (Temurin or equivalent)
- **Android SDK** (Platform 36, Build-Tools 36.x)
- Physical Android device with **USB OTG** support and an **RTL-SDR V3/V4** dongle for live RF capture

### Local Build & Unit Tests

1. **Decode or generate the debug keystore** (if `debug.keystore` is not already present):
   ```bash
   base64 -d debug.keystore.base64 > debug.keystore
   ```

2. **Run DSP, Audio Demodulator & Modulation Classifier unit tests:**
   ```bash
   chmod +x gradlew
   ./gradlew :app:testDebugUnitTest
   ```

3. **Build the Debug APK:**
   ```bash
   ./gradlew :app:assembleDebug
   ```
   Output: `app/build/outputs/apk/debug/app-debug.apk`

4. **Build a Signed Release APK & AAB:**
   ```bash
   export KEYSTORE_PATH=/path/to/my-upload-key.jks
   export STORE_PASSWORD=your_store_password
   export KEY_PASSWORD=your_key_password
   ./gradlew :app:assembleRelease :app:bundleRelease
   ```
   Outputs:
   - `app/build/outputs/apk/release/app-release.apk`
   - `app/build/outputs/bundle/release/app-release.aab`

---

## How to Deploy

### Automated CI/CD via GitHub Actions

This repository includes [`.github/workflows/android-ci.yml`](.github/workflows/android-ci.yml) which runs automatically on every push/PR to `main`/`master` and on version tags (`v*`):

1. **Test & Build Debug (`build-debug`):**
   - Runs `:app:testDebugUnitTest`
   - Assembles, signs (`v1`/`v2`/`v3`), and `zipalign`-verifies `app-debug.apk`
   - Uploads artifact `spectrasense-debug-apk`

2. **Build Signed Release & Publish (`build-release`):**
   - Configure these **GitHub Repository Secrets** (*Settings → Secrets and variables → Actions*):
     - `RELEASE_KEYSTORE_BASE64`: Base64-encoded `.jks` upload keystore (`base64 -w 0 my-upload-key.jks`)
     - `STORE_PASSWORD`: Keystore password
     - `KEY_PASSWORD`: Key password (alias: `upload`)
   - Assembles, signs, and verifies `app-release.apk` and `app-release.aab`, uploading artifacts `spectrasense-release-apk` and `spectrasense-release-aab`.
   - Pushing a version tag (e.g. `git tag v1.0.0 && git push origin v1.0.0`) automatically publishes a **GitHub Release** with both the signed APK and AAB attached.
