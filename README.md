<div align="center">
  <img src="docs/app-icon.png" alt="SpectraSense App Icon" width="96" height="96" />

  <h1>SpectraSense</h1>
  <p><strong>Native Android RTL-SDR V3/V4 Wideband Spectrum Analyzer, Automatic Modulation Classifier &amp; RF Copilot</strong></p>

  <p>
    <img src="https://img.shields.io/badge/Kotlin-2.4.21-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin" />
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

<p align="center">
  <img src="docs/screenshot-fm-band.jpg" alt="FM Broadcast Band (99.80–102.20 MHz) &amp; RF Copilot" width="100%" />
  <br />
  <strong>Primary View — FM Broadcast Band (99.80–102.20 MHz) &amp; RF Copilot</strong>
  <br />
  <sub>Default 2.4 MHz RTL-SDR native-bandwidth sweep centered on FM Broadcast (<code>100.806 MHz • WFM Broadcast • 132.2 kHz OBW • SNR +20 dB</code>), featuring configurable <strong>SPAN</strong> controls, frequency step arrows (<code>10 kHz / 100 kHz / 1 MHz</code>), Start/Stop streaming, and the expanded RF Copilot drawer with cropped waterfall telemetry.</sub>
</p>

<table>
  <tr>
    <td align="center" width="50%">
      <img src="docs/screenshot-vhf-2m.jpg" alt="2m VHF Band (143.03–145.43 MHz) Signal Inspector" />
      <br />
      <strong>2m VHF Band (143.03–145.43 MHz) — Signal Inspector</strong>
      <br />
      <sub>Narrowband VHF live spectrum &amp; waterfall (<code>144.03 MHz • 12.2 kHz OBW • SNR +26 dB</code>) with real-time PAPR/Duty telemetry, RF gain control, NFM/AM audio demodulation, and <code>.cu8</code> IQ recording.</sub>
    </td>
    <td align="center" width="50%">
      <img src="docs/screenshot-hf-band.jpg" alt="HF Direct Sampling (3.85–6.25 MHz) Q-Branch" />
      <br />
      <strong>HF Band (3.85–6.25 MHz) — Direct Sampling Q-Branch</strong>
      <br />
      <sub>Automatic RTL-SDR V3 Q-branch direct sampling below <code>28.8 MHz</code> showing wideband HF spectrum activity (<code>4.84 MHz • 77.8 kHz OBW • SNR +29 dB</code>) with AM demodulation and peak hold trace.</sub>
    </td>
  </tr>
</table>

---

## Key Capabilities

- **Native Android USB Host Driver (`UsbRtlSdrDriver`):** Direct `UsbManager` + `UsbDeviceConnection` bulk transfer (`endpoint 0x81`) and `0x40`/`0xC0` I2C register control for RTL2832U (`0x0bda:0x2838` / `0x2832`), defaulting to **RTL-SDR Blog V3 (R820T2)** with quadrature I/Q sampling (`>= 28.8 MHz`) and automatic Q-branch Direct Sampling (`< 28.8 MHz`), plus **RTL-SDR Blog V4 (R828D)** with `+28.8 MHz` HF upconverter LO offset and GPIO band switching.
- **Native-Bandwidth Default Sweep & Configurable Span (`SdrViewModel` & `SweepSpanDialog`):** Defaults every band preset to the RTL-SDR's native **`2.4 MHz`** bandwidth (`SAMPLE_RATE_HZ = 2_400_000`) centered on the target frequency—executing as a **1-hop capture** with zero PLL retune pauses. Tap **SPAN** in the top bar to adjust sweep width (`0.2–100 MHz` across `0.5–1766 MHz`) via **CENTER ± SPAN**, **START – STOP**, or quick chips (`2.4M RTL BW`, `4M`, `10M`, `20M`, `Full Band`), automatically stitching `2.0 MHz` hops (up to 64 hops) for wider spans.
- **Zero-Allocation DSP Pipeline (`FftProcessor`):** Pre-allocated `FloatArray` buffers running 4-term Blackman-Harris windowing, 2048-point in-place Radix-2 Cooley-Tukey FFT (`processFrame` / `processAveragedFrame`), DC offset removal, LO-spike interpolation, and `512`-bin panorama stitching.
- **Decoupled Real-Time Streaming & Audio (`AudioDemodulator`):** Dedicated `Dispatchers.IO` USB bulk acquisition loop (`32 KB` I/Q frames) feeds a buffered `Channel(capacity = 64)` for DSP and a continuous multi-stage decimation (`2.4 MSPS → 240 kSPS → 48 kSPS`) `AudioTrack.WRITE_BLOCKING` worker thread (`MAX_QUEUE_CHUNKS = 24`, `PREFILL_CHUNKS = 3`) for glitch-free **WFM**, **NFM**, **AM**, and **OOK** audio alongside one-tap **Start / Stop** streaming and **◀ / ▶** triangle frequency stepping (`10 kHz`, `100 kHz`, `1 MHz`).
- **Multi-Band Automatic Modulation Classifier (`ModulationClassifier`):** Mixes the active channel to baseband, decimates `10x` to `240 kSPS`, and runs a `256`-point Hann baseband FFT (`937.5 Hz/bin`) so 99% `OBW`, `SNR`, `PAPR`, burst `Duty Cycle`, and AM/CW carriers are measured accurately during both narrow `LOCK` captures and wide `SWEEP` panoramas—classifying `WFM Broadcast`, `NFM Voice`, `AM Carrier`, `CW Carrier`, `OOK / ASK`, `FSK / GFSK`, and `Noise Floor`.
- **IQ Capture & Landscape Technical UI:** Raw interleaved `uint8` `.cu8` file capture (`IqRecorder`) saved to `Downloads/SDR_Captures/` via `MediaStore`, rendered in a locked `sensorLandscape` Warm Charcoal (`#181719` / `#252326`) & Soft Peach (`#FFB07C`) UI with `Inter` & `JetBrains Mono` tabular numerals (`tnum`).

---

## Supported Band Presets

All 8 presets default to a `2.4 MHz` native RTL-SDR sweep around their center frequency and can be expanded to full-band or custom spans via **SPAN**:

| Preset | Full Band Range | Default Center | Default Demod |
| :--- | :--- | :--- | :--- |
| **HF** | `7.0 – 14.5 MHz` | `9.450 MHz` | `AM` |
| **FM Broadcast** | `88.0 – 108.0 MHz` | `101.000 MHz` | `WFM` |
| **Airband** | `118.0 – 137.0 MHz` | `127.850 MHz` | `AM` |
| **2m VHF** | `142.0 – 148.0 MHz` | `145.500 MHz` | `NFM` |
| **Marine VHF** | `156.0 – 163.0 MHz` | `156.800 MHz` | `NFM` |
| **ISM 433** | `430.0 – 440.0 MHz` | `433.920 MHz` | `OOK` |
| **UHF 430–476** | `430.0 – 476.0 MHz` | `446.000 MHz` | `NFM` |
| **ADS-B 1090** | `1088.0 – 1092.0 MHz` | `1090.000 MHz` | `OOK` |

---

## Project Structure

```text
.
├── .github/workflows/
│   └── android-ci.yml                       # Debug/Release APK & AAB CI/CD workflow
├── app/
│   ├── build.gradle.kts                     # App module Gradle config & signingConfigs
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml          # Landscape lock, USB host & OTG intent filter
│       │   ├── java/com/example/
│       │   │   ├── MainActivity.kt          # Edge-to-edge landscape entry point
│       │   │   ├── sdr/
│       │   │   │   ├── ai/
│       │   │   │   │   └── RfCopilotRepository.kt       # Copilot interface & telemetry formatter
│       │   │   │   ├── driver/
│       │   │   │   │   ├── SdrDataSource.kt             # Unified uint8 I/Q stream contract
│       │   │   │   │   └── UsbRtlSdrDriver.kt           # RTL2832U / R820T2 / R828D USB OTG driver
│       │   │   │   ├── dsp/
│       │   │   │   │   ├── AudioDemodulator.kt          # Buffered 48 kHz AudioTrack WFM/NFM/AM/OOK demod
│       │   │   │   │   ├── FftProcessor.kt              # 2048-pt Blackman-Harris Radix-2 FFT
│       │   │   │   │   ├── IqRecorder.kt                # MediaStore .cu8 IQ file writer
│       │   │   │   │   ├── ModulationClassifier.kt      # Baseband FFT OBW, SNR, PAPR, Duty & AMC
│       │   │   │   │   └── WaterfallBuffer.kt           # ARGB_8888 thermal spectrogram buffer
│       │   │   │   ├── model/
│       │   │   │   │   └── SdrModels.kt                 # Domain models, 8 band & step presets, metrics
│       │   │   │   └── ui/
│       │   │   │       ├── SpectraSenseScreen.kt        # Adaptive dual-state workspace & dialogs host
│       │   │   │       ├── SdrViewModel.kt              # Decoupled USB IO + DSP coroutine controller
│       │   │   │       └── components/
│       │   │   │           ├── CopilotDrawerSidebar.kt  # State B: RF Copilot drawer
│       │   │   │           ├── SdrDialogs.kt            # Hardware, Band/Tune & Sweep Span popups
│       │   │   │           ├── SignalInspectorSidebar.kt# State A: Inspector & gain/demod controls
│       │   │   │           ├── SpectrumWaterfallViewport.kt # PSD Canvas + Waterfall + Step Arrows
│       │   │   │           └── TopControlBar.kt         # Hardware, SPAN, BANDS, SWEEP/LOCK, Start/Stop & Gain
│       │   │   └── ui/theme/                            # Color.kt, Theme.kt, Type.kt (Charcoal & Peach M3)
│       │   └── res/
│       │       ├── drawable/
│       │       │   ├── ic_launcher_background.xml
│       │       │   ├── ic_launcher_foreground.xml
│       │       │   └── spectrasense_icon.jpg            # Warm Charcoal & Soft Peach adaptive logo
│       │       ├── font/
│       │       │   ├── inter.ttf
│       │       │   └── jetbrains_mono.ttf
│       │       ├── mipmap-anydpi-v26/                   # Adaptive launcher icon descriptors
│       │       └── xml/device_filter.xml                # RTL2832U USB VID/PID filters
│       └── test/java/com/example/
│           ├── ExampleRobolectricTest.kt                # App resource smoke test
│           ├── ExampleUnitTest.kt                       # Basic JVM sanity test
│           ├── SdrDspPipelineTest.kt                    # FFT, AudioDemodulator & multi-band AMC tests
│           └── SdrViewModelSpanTest.kt                  # Robolectric tests for 2.4 MHz & SPAN controls
├── docs/
│   ├── app-icon.png                                     # SpectraSense app logo (Warm Charcoal/Peach)
│   ├── screenshot-fm-band.jpg                           # Primary FM Broadcast (99.80–102.20 MHz) capture
│   ├── screenshot-hf-band.jpg                           # HF Direct Sampling (3.85–6.25 MHz) capture
│   └── screenshot-vhf-2m.jpg                            # 2m VHF (143.03–145.43 MHz) Inspector capture
└── gradle/
    ├── libs.versions.toml                               # Centralized dependency version catalog
    └── wrapper/gradle-wrapper.properties                # Gradle 9.3.1 wrapper config
```

---

## App System Architecture

```mermaid
flowchart LR
    USB["RTL-SDR V3 / V4 USB OTG\n(UsbManager Endpoint 0x81)"] -->|uint8 I/Q bytes| DRV["UsbRtlSdrDriver\n(I2C R820T2 / R828D)"]
    DRV -->|32 KB I/Q frames\nDispatchers.IO| VM["SdrViewModel\n(USB Acquisition + Channel(64))"]

    VM -->|Queued I/Q chunks| AUD["AudioDemodulator\n(Dedicated 48 kHz WRITE_BLOCKING Thread)"]
    VM -->|MediaStore stream| REC["IqRecorder\n(Downloads/SDR_Captures/*.cu8)"]
    VM -->|Dispatchers.Default| FFT["FftProcessor\n(2048-pt Blackman-Harris + 1..64 Hop Stitch)"]
    VM -->|Baseband 10x decimate + 256-pt FFT| AMC["ModulationClassifier\n(OBW, SNR, PAPR, Duty, AMC)"]

    FFT -->|512-bin PSD dBFS| WF["WaterfallBuffer\n(ARGB_8888 Bitmap)"]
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
| **Language** | Kotlin `2.4.21` |
| **UI & Graphics** | Jetpack Compose, Material Design 3 (`Warm Charcoal #181719` & `Soft Peach #FFB07C`), `Canvas`, `ARGB_8888` `Bitmap` |
| **Concurrency** | Kotlin Coroutines (`Dispatchers.IO`, `Dispatchers.Default`), buffered `Channel`, `StateFlow`, `collectAsStateWithLifecycle` |
| **USB & Audio** | Android `UsbManager` (USB Host Bulk & Control Transfers), Android `AudioTrack` (`48 kHz PCM_16BIT`, `WRITE_BLOCKING`) |
| **Storage** | Android `MediaStore.Downloads` (Zero-permission `.cu8` I/Q capture on Android 10+) |
| **Typography** | Bundled `Inter` & `JetBrains Mono` (`fontFeatureSettings = "tnum"`) |
| **Testing** | JUnit 4, Robolectric `4.16.1` (offline unit & ViewModel span verification) |
| **Build & CI** | Gradle Kotlin DSL (`9.3.1`), AGP `9.1.1`, Android SDK `24–36`, GitHub Actions, `apksigner` / `zipalign` |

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

2. **Run DSP, Audio Demodulator, Modulation Classifier & ViewModel Span unit tests:**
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
