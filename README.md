<div align="center">

<img src="docs/assets/icon_v8.png" alt="OmniFormat" width="88">

# OmniFormat

A 100% offline Android file converter and document studio. Zero internet permission, open source and ad-free.

**English** · [简体中文](README_zh_CN.md)

[![Release](https://img.shields.io/github/v/release/luckvyrth/OmniFormat?style=flat-square&color=4D5346&label=release)](https://github.com/luckvyrth/OmniFormat/releases/latest)
[![License](https://img.shields.io/badge/license-GPL--3.0-4D5346?style=flat-square)](LICENSE)
[![Android](https://img.shields.io/badge/Android-9.0%2B-565E51?style=flat-square)](https://github.com/luckvyrth/OmniFormat/releases)
[![Offline](https://img.shields.io/badge/internet%20permission-none-2E7D32?style=flat-square)](#privacy)

[Download](#download) · [Formats](#formats) · [Build from source](#build-from-source)

</div>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/preview-dark.png">
    <img alt="OmniFormat English interface showcase" src="docs/assets/preview.png" width="94%">
  </picture>
</p>

## Features

- **93 formats across 8 domains**: audio, video, images, documents & PDF, subtitles, structured data, archives, and fonts (including pure-Kotlin bidirectional `WOFF2`).
- **29 dedicated workflows**: video compression by target MB, animated GIF/APNG/WebP, lossless trim & merge, subtitle extract/burn-in, image stitching & grid splitting, and Live Photo extraction.
- **High-fidelity PDF & document suite**: coordinate-accurate `PDF ↔ DOCX/XLSX`, offline Chinese/Japanese/Korean/English OCR with dual-layer searchable PDFs, 4-point perspective document scanning, ID/invoice A4 layout, electronic signing, watermarking, page numbering, and AES encryption.
- **Privacy by design**: zero `INTERNET` permission (`tools:node="remove"` enforced by unit tests), `allowBackup="false"`, offline metadata inspection & scrubbing across 12 formats, irreversible PDF/image redaction, and selective archive preview & extraction with Zip-Slip protection.
- **Fast everyday flow**: share-to-convert from any app, one-tap "Continue processing" from history into the next workflow, failed-task retry, batch ZIP share, custom recipes, home-screen widget, app shortcuts, and a Quick Settings tile.
- **Refined 120Hz UI**: 16×32 duotone color palettes, light/dark & dynamic color modes, continuous pebble corners (`12–28 dp`), 4 postage-stamp tile skins, 6 magnetic haptic slider styles, and adaptive two-pane layouts for tablets and foldables.
- **Five built-in languages**: Simplified Chinese, Traditional Chinese, English, Korean, and Japanese.
- **Open source and ad-free**, licensed under GPL-3.0.

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/preview-themes-dark.png">
    <img alt="OmniFormat light, duotone and dark themes" src="docs/assets/preview-themes.png" width="94%">
  </picture>
</p>

## Formats

| Domain | Count | Formats |
| --- | :---: | --- |
| Audio | 14 | `MP3` `WAV` `FLAC` `AAC` `OGG` `M4A` `OPUS` `AMR` `AIFF` `AC3` `WMA` `APE` `WV` `TTA` |
| Video | 11 | `MP4` `MKV` `AVI` `MOV` `WebM` `WMV` `FLV` `TS` `3GP` `OGV` `VOB` |
| Image | 15 | `JPG` `PNG` `WebP` `HEIC` `AVIF` `GIF` `APNG` `BMP` `SVG` `ICO` `TIFF` `PSD` `TGA` `PPM` `LIVP` |
| Docs & PDF | 20 | `PDF` `DOC` `DOCX` `XLS` `XLSX` `PPT` `PPTX` `OFD` `MD` `TXT` `HTML` `EPUB` `FB2` `CBZ` `RTF` `ODT` `ODS` `ODP` `EML` `MHTML` |
| Subtitles | 7 | `SRT` `VTT` `ASS` `SSA` `LRC` `SBV` `TTML` |
| Data & Configs | 11 | `JSON` `JSONL` `YAML` `TOML` `XML` `CSV` `TSV` `INI` `Properties` `VCF` `ICS` |
| Archives | 10 | `ZIP` `7Z` `RAR` `TAR` `GZ` `TAR.GZ` `BZ2` `TAR.BZ2` `XZ` `TAR.XZ` |
| Fonts | 5 | `TTF` `OTF` `WOFF` `WOFF2` `TTC` |

## Download

Get the latest APK from [GitHub Releases](https://github.com/luckvyrth/OmniFormat/releases/latest). Requires **Android 9.0 (API 28)** or later, with no Google Play Services required.

| Package | Architecture | Notes |
| --- | --- | --- |
| `app-arm64-v8a-release.apk` | ARM64 (~56 MB) | **Recommended** for almost all modern Android phones and tablets. |
| `app-universal-release.apk` | Universal (~127 MB) | All ABIs in one APK if you are unsure of your device architecture. |
| `app-x86_64-release.apk` | x86_64 (~65 MB) | For x86_64 Android emulators and Chromebooks. |
| `app-armeabi-v7a-release.apk` | ARMv7 (~18 MB) | Legacy 32-bit devices (excludes 64-bit FFmpeg media codecs). |

## Privacy

OmniFormat explicitly strips `android.permission.INTERNET` via `tools:node="remove"` in `AndroidManifest.xml` and verifies this invariant in [ArchitectureGuardrailTest.kt](app/src/test/java/com/omniformat/app/ArchitectureGuardrailTest.kt). All conversions, OCR inference, and PDF/media processing run strictly on-device.

## Build from source

Requires **JDK 17** and **Android SDK 36**.

```bash
git clone https://github.com/luckvyrth/OmniFormat.git
cd OmniFormat
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleRelease
```

Without a local `keystore.properties`, release builds fall back to the debug signing key for local testing. Official releases inject a dedicated keystore via `keystore.properties` (ignored by Git) or environment variables.

## License

OmniFormat is released under the [GPL-3.0 license](LICENSE), built with FFmpegKit (GPL), PDFBox-Android, ML Kit on-device text recognition, Apache Commons Compress, Zip4j, junrar, AndroidSVG, CommonMark, and Brotli.
