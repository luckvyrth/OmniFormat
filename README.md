<div align="center">

<img src="docs/assets/icon_v8.png" alt="OmniFormat" width="88">

# OmniFormat

A 100% offline-processing Android file converter and document studio. Open source and ad-free — with offline CJK/EN OCR, RAR extraction, and an isolated verified GitHub Releases updater.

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

## What's New in v1.5.0

- **Single Full Edition**: ships one unified release with offline CJK/EN OCR, RAR extraction, and an isolated in-app GitHub Releases updater featuring mandatory SHA-256 checksum & signing-certificate pinning.
- **Zero-Flicker Language Switch & Pipeline Navigation Fixes**: eliminates brief black-screen flashes when switching app languages (`locale|layoutDirection` handling), aligns Pipeline Runner top-bar Edit/Delete styling, preserves the active flow on the back stack when editing, and adds an unsaved-changes discard prompt.
- **Security, OOM, Persistence & Privacy Hardening**: closes `v1.4.0` P0/P1 bounds across OLE2/PPT/PDF redaction/EML/HTML/URI staging, hardens widget filename privacy & lock-screen notification visibility, adds explicit `network_security_config` & `data_extraction_rules`, and enforces `AtomicFile` & `isFinite()` persistence guards.
- **Accessibility, Compact Cards & Anti-Regression Suite**: fixes large-font nav bar clipping, dual-thumb slider & page-nav TalkBack labels, collapses empty bottom strips on completed task cards, localizes all pipeline validation messages across 5 languages, and locks quality with Detekt 2.0, Konsist AST, and 17 Roborazzi golden snapshots.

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

| Package | Architecture | Notes |
| --- | --- | --- |
| `app-arm64-v8a-release.apk` | ARM64 (~57.4 MB) | **Recommended** for modern Android phones and tablets; includes offline OCR, RAR & verified updater. |
| `app-universal-release.apk` | Universal (~110.8 MB) | 64-bit multi-ABI (`arm64-v8a` + `x86_64`). |
| `app-x86_64-release.apk` | x86_64 (~65.5 MB) | For x86_64 Android emulators and Chromebooks. |

**Automatic updates via Obtainium**: Add `https://github.com/luckvyrth/OmniFormat` directly in [Obtainium](https://github.com/ImranR98/Obtainium) to track and verify signed GitHub Releases.

## Privacy

All file conversions, offline OCR inference, and PDF/media processing run 100% locally on-device with zero cloud uploads (`allowBackup="false"`, zero `datatransport` telemetry, and active passwords held only in memory via `TaskPasswordVault`).

`INTERNET` and `REQUEST_INSTALL_PACKAGES` are isolated strictly to [AppUpdateManager.kt](app/src/main/java/com/omniformat/app/data/update/AppUpdateManager.kt) (verified by [ArchitectureKonsistTest.kt](app/src/test/java/com/omniformat/app/ArchitectureKonsistTest.kt) and [ArchitectureGuardrailTest.kt](app/src/test/java/com/omniformat/app/ArchitectureGuardrailTest.kt)), connecting only to allowlisted GitHub Releases HTTPS hosts when you manually tap **Check for updates** or opt in to **Auto-check on launch**, verifying flavor match, mandatory SHA-256 checksums, and signing-certificate pinning before installing.

## Build from source

Requires **JDK 17** and **Android SDK 36**.

```bash
git clone https://github.com/luckvyrth/OmniFormat.git
cd OmniFormat
./gradlew :app:detekt :app:testDebugUnitTest :app:verifyRoborazziDebug
./gradlew :app:assembleRelease
```

Release builds require a dedicated signing key configured via `keystore.properties` (ignored by Git) or environment variables. For local debug-signed release testing without a keystore, pass `-PallowDebugReleaseSign=true`.

## License

OmniFormat is released under the [GPL-3.0 license](LICENSE), built with FFmpegKit (GPL), PDFBox-Android, ZXing (`core`), Apache Commons Compress, Zip4j, AndroidSVG, CommonMark, and Brotli (`full` flavor also includes ML Kit on-device text recognition and `junrar`).
