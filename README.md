<div align="center">

<img src="docs/assets/icon_v8.png" alt="OmniFormat" width="88">

# OmniFormat

A 100% offline-processing Android file converter and document studio. Open source and ad-free — choose **FOSS** (0 network permissions) or **Full** (offline OCR, RAR & verified updater).

**English** · [简体中文](README_zh_CN.md)

[![CI](https://img.shields.io/github/actions/workflow/status/luckvyrth/OmniFormat/ci.yml?style=flat-square&label=CI)](https://github.com/luckvyrth/OmniFormat/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/luckvyrth/OmniFormat?style=flat-square&color=4D5346&label=release)](https://github.com/luckvyrth/OmniFormat/releases/latest)
[![License](https://img.shields.io/badge/license-GPL--3.0-4D5346?style=flat-square)](LICENSE)
[![Android](https://img.shields.io/badge/Android-9.0%2B-565E51?style=flat-square)](https://github.com/luckvyrth/OmniFormat/releases)
[![Offline](https://img.shields.io/badge/conversions-100%25%20offline-2E7D32?style=flat-square)](#privacy)

[Download](#download) · [Formats](#formats) · [Changelog](CHANGELOG.md) · [Build from source](#build-from-source)

</div>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/preview-dark.png">
    <img alt="OmniFormat English interface showcase" src="docs/assets/preview.png" width="94%">
  </picture>
</p>

## What's New in v1.4.0

- **`full` vs `foss` dual flavors**: `foss` ships pure open-source builds with **zero `INTERNET` & zero `REQUEST_INSTALL_PACKAGES`**, and no closed-source ML Kit or `junrar`; `full` adds offline CJK/EN OCR, RAR extraction, and an isolated in-app GitHub Releases updater with mandatory SHA-256 checksum & signing-certificate pinning.
- **Android 16 (`targetSdk 36`), Predictive Back & AGP 9 `newDsl`**: targets API 36 with `enableOnBackInvokedCallback="true"`, `PredictiveBackHandler`, Edge-to-Edge safe insets, `kotlin 2.2.10` / `ksp 2.3.6` / `hilt 2.59.2`, AGP 9 `newDsl`, and Gradle Configuration Cache.
- **Pure-OSS PDF editing, media split/frames & QR/barcode (38 workspaces)**: adds blank A4 page insertion, cross-PDF extraction/merge & TOC outline bookmarks; multi-segment media split ZIP & precision frame extraction (`WORKFLOW_VIDEO_FRAMES`); and pure-Java ZXing QR/barcode generation & scanning (`WORKFLOW_QR_BARCODE`).
- **WCAG 2.1 AA contrast, TalkBack & 48dp touch targets**: calibrates Monochrome & Duotone palettes to `>= 4.5:1` contrast, expands interactive controls to `>= 48dp`, adds scrollable/keyboard-friendly forms with `ImeAction` & TalkBack semantics, reduced-motion support, and Android 13+ per-app language.
- **Stage 5 security, OOM, state, concurrency & privacy hardening**: fixes 16 exception swallows, hardens HTML/URL/OFD/OOXML/XLSX/XZ/OLE2/WOFF2/SVG bounds & `SafeBitmapDecoder` limits, moves transient passwords to in-memory `TaskPasswordVault`, adds CAS/FGS timeout & `AtomicFile` persistence guards, enforces V2+V3 signing, and validates `full` & `foss` with 384/384 dual-flavor unit tests and Android 16 instrumented suites.

## Features

- **93 formats across 8 domains**: audio, video, images, documents & PDF, subtitles, structured data, archives (`RAR` in `full` only), and fonts (including pure-Kotlin bidirectional `WOFF2`).
- **38 dedicated offline workspaces**: target-KB image compression (`JPG / WebP / HEIC`), video compression by target MB, multi-segment media splitting & precision frame extraction, rotation (`90°/180°/270°`), aspect cropping, meeting voice denoising, animated GIF/APNG/WebP, lossless trim & merge, subtitle extract/burn-in, QR/barcode generation & scanning (pure-Java ZXing), image stitching & grid splitting, and Live Photo extraction.
- **5-domain, 26-step offline automation flows**: chain 2–5 compatible steps across `Image`, `PDF`, `Document`, `Video`, and `Audio` with 4 built-in presets, `PDF_LOCKED` terminal lock after encryption, independent required PDF and optional ZIP passwords, full-screen 2-card runner & editor, a zero-capsule grouped step picker, live per-step progress, and automatic intermediate cleanup.
- **High-fidelity PDF & document suite**: coordinate-accurate `PDF ↔ DOCX/XLSX`, blank A4 page insertion, cross-PDF extraction/merge & TOC outline bookmarks, smart A4 pagination for tall screenshots, offline Chinese/Japanese/Korean/English OCR with dual-layer searchable PDFs (`full` flavor) plus multi-source PDF outlines and DOCX/Markdown H1 headings, 4-point perspective document scanning, ID/invoice A4 layout, electronic signing, watermarking, page numbering with dual-sheet A4 portrait preview, and AES-256 encryption.
- **Privacy by design & offline migration**: `foss` strips `INTERNET` and `REQUEST_INSTALL_PACKAGES` entirely; `allowBackup="false"`, zero `datatransport` telemetry, pure-offline file inspection, metadata scanning & scrubbing across 12 formats plus streaming OOXML (`DOCX`/`XLSX`/`PPTX`) and `GIF`/`TIFF`, JPEG `ICC_PROFILE` preservation, irreversible PDF/image redaction, selective archive preview & extraction with Zip-Slip/XXE/stream guards, widget filename privacy toggle, and **offline AES-256 encrypted backup with 4-store transactional rollback** (appearance/duotone polarity, widget privacy, custom recipes, flows, and up to 12 saved signatures).
- **Minimal Tools v4 & accessibility-ready flow**: **`Formats` | `Tools` | `Flows`** 3-tab layout (`8/7/9/5` workflow groups, recent tools bar, interactive Format Matrix jumps), 50 handcrafted rounded frameless `OmniUiIcons`, structured 5-language error reporting, directory-preserving folder batch conversion, Quick-Convert share overlay (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`), one-tap "Continue processing", failed-task retry, cancellation notifications, privacy-aware home-screen widget, app shortcuts, and Quick Settings tile — with WCAG 2.1 AA contrast, TalkBack semantics, 48dp touch targets, and Predictive Back.
- **Refined 120Hz UI**: 16×32 duotone color palettes, light/dark & dynamic color modes, continuous pebble squircle corners (`12–28 dp`), 4 postage-stamp tile skins, 6 magnetic haptic slider styles, ART Baseline Profile, zero-allocation AGSL shader cache, reduced-motion support, and adaptive two-pane layouts for tablets and foldables.
- **Five built-in languages**: Simplified Chinese, Traditional Chinese, English, Korean, and Japanese (with first-launch locale matching and Android 13+ per-app language sync).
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

| Flavor | Package | Architecture | Notes |
| --- | --- | --- | --- |
| **Full** | `app-full-arm64-v8a-release.apk` | ARM64 (~57.4 MB) | **Recommended** for modern Android phones/tablets; includes offline OCR, RAR & verified updater. |
| **Full** | `app-full-universal-release.apk` | Universal (~110.8 MB) | 64-bit multi-ABI (`arm64-v8a` + `x86_64`) Full edition. |
| **Full** | `app-full-x86_64-release.apk` | x86_64 (~65.5 MB) | For x86_64 Android emulators and Chromebooks (Full edition). |
| **FOSS** | `app-foss-arm64-v8a-release.apk` | ARM64 (~42.7 MB) | Pure open-source build: **0 `INTERNET`**, **0 `REQUEST_INSTALL_PACKAGES`**, no ML Kit or `junrar`. |
| **FOSS** | `app-foss-universal-release.apk` | Universal (~85.0 MB) | 64-bit multi-ABI (`arm64-v8a` + `x86_64`) FOSS edition. |
| **FOSS** | `app-foss-x86_64-release.apk` | x86_64 (~50.2 MB) | For x86_64 Android emulators and Chromebooks (FOSS edition). |

**Automatic updates via Obtainium**: Add `https://github.com/luckvyrth/OmniFormat` directly in [Obtainium](https://github.com/ImranR98/Obtainium) to track and verify signed GitHub Releases (recommended for the zero-network **FOSS** flavor).

## Privacy

All file conversions, offline OCR inference (`full` flavor), and PDF/media processing run 100% locally on-device with zero cloud uploads (`allowBackup="false"`, zero `datatransport` telemetry, and active passwords held only in memory via `TaskPasswordVault`).

- **FOSS flavor (`app-foss-*`)**: explicitly strips both `INTERNET` and `REQUEST_INSTALL_PACKAGES` permissions (`app/src/foss/AndroidManifest.xml`), excludes closed-source ML Kit and `junrar`, and enforces zero network permissions in CI via `scripts/verify_release_apk.py --flavor all`.
- **Full flavor (`app-full-*`)**: `INTERNET` and `REQUEST_INSTALL_PACKAGES` are isolated strictly to [AppUpdateManager.kt](app/src/main/java/com/omniformat/app/data/update/AppUpdateManager.kt) (verified by [ArchitectureGuardrailTest.kt](app/src/test/java/com/omniformat/app/ArchitectureGuardrailTest.kt)), connecting only to allowlisted GitHub Releases HTTPS hosts when you manually tap **Check for updates** or opt in to **Auto-check on launch**, verifying flavor match, mandatory SHA-256 checksums, and signing-certificate pinning before installing.

## Build from source

Requires **JDK 17** and **Android SDK 36**.

```bash
git clone https://github.com/luckvyrth/OmniFormat.git
cd OmniFormat
./gradlew :app:testFullDebugUnitTest :app:testFossDebugUnitTest
./gradlew :app:assembleFullRelease :app:assembleFossRelease
```

Release builds require a dedicated signing key configured via `keystore.properties` (ignored by Git) or environment variables. For local debug-signed release testing without a keystore, pass `-PallowDebugReleaseSign=true`.

## License

OmniFormat is released under the [GPL-3.0 license](LICENSE), built with FFmpegKit (GPL), PDFBox-Android, ZXing (`core`), Apache Commons Compress, Zip4j, AndroidSVG, CommonMark, and Brotli (`full` flavor also includes ML Kit on-device text recognition and `junrar`).
