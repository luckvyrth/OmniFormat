<div align="center">

<img src="docs/assets/icon_v8.png" alt="OmniFormat" width="88">

# OmniFormat

A 100% offline Android file converter and document studio. Zero internet permission, open source and ad-free.

**English** · [简体中文](README_zh_CN.md)

[![CI](https://img.shields.io/github/actions/workflow/status/luckvyrth/OmniFormat/ci.yml?style=flat-square&label=CI)](https://github.com/luckvyrth/OmniFormat/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/luckvyrth/OmniFormat?style=flat-square&color=4D5346&label=release)](https://github.com/luckvyrth/OmniFormat/releases/latest)
[![License](https://img.shields.io/badge/license-GPL--3.0-4D5346?style=flat-square)](LICENSE)
[![Android](https://img.shields.io/badge/Android-9.0%2B-565E51?style=flat-square)](https://github.com/luckvyrth/OmniFormat/releases)
[![Offline](https://img.shields.io/badge/internet%20permission-none-2E7D32?style=flat-square)](#privacy)

[Download](#download) · [Formats](#formats) · [Changelog](CHANGELOG.md) · [Build from source](#build-from-source)

</div>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/preview-dark.png">
    <img alt="OmniFormat English interface showcase" src="docs/assets/preview.png" width="94%">
  </picture>
</p>

## What's New in v1.3.0

- **Structured 5-language errors**: typed `ConversionError` & `ConversionErrorFormatter` eliminate raw Chinese error leakage across `EN`, `JA`, `KO`, and `ZH-TW` while preserving pipeline step numbers.
- **Pure-offline File Inspector & OOXML/GIF/TIFF scrubbing**: inspect localized file details offline (`MediaFileInspector` + `FileInspectionDialog`), with lossless `DOCX`/`XLSX`/`PPTX` and streaming `GIF`/`TIFF` metadata scanning and scrubbing.
- **Handcrafted `OmniUiIcons` & leaner manifest**: 50 rounded frameless vectors (with filled/outlined navigation parity) replace `material-icons-extended` completely, unused `datatransport` components are stripped, and an ART Baseline Profile improves startup responsiveness while keeping **zero `INTERNET` permission**.
- **Widget privacy, richer OCR & A4 preview**: home-screen widget filename privacy toggle (atomically backed up & restored), multi-source OCR PDF outline bookmarks and DOCX/Markdown H1 headings (with UUID stage-prefix cleanup), and a dual-sheet A4 portrait PDF page-number preview.
- **Security & reliability hardening**: standard AES-256 PDF encryption, 4-store transactional backup rollback, orphan PDF password scrubbing, 64 KB chunked XML/XXE & Zip-Slip/stream-bounded guards, 64-bit-only packaging, zero-alloc AGSL `RenderEffect` cache, safe `StatFs` preflight, controller decomposition with `SavedStateHandle` recovery, and Compose UI instrumented tests.

## Features

- **93 formats across 8 domains**: audio, video, images, documents & PDF, subtitles, structured data, archives, and fonts (including pure-Kotlin bidirectional `WOFF2`).
- **29 dedicated workflows**: target-KB image compression (`JPG / WebP / HEIC` with binary quality search and progressive downscaling), video compression by target MB, rotation (`90°/180°/270°`), even-aligned aspect cropping (`16:9 / 9:16 / 4:3 / 1:1`), meeting voice denoising, animated GIF/APNG/WebP, lossless trim & merge, subtitle extract/burn-in, image stitching & grid splitting, and Live Photo extraction.
- **5-domain, 26-step offline automation flows**: chain 2–5 compatible steps across `Image`, `PDF`, `Document`, `Video`, and `Audio` with 4 built-in presets, `PDF_LOCKED` terminal lock after encryption, independent required PDF and optional ZIP passwords, full-screen 2-card runner & editor, a zero-capsule grouped step picker, live per-step progress, and automatic intermediate cleanup.
- **High-fidelity PDF & document suite**: coordinate-accurate `PDF ↔ DOCX/XLSX`, smart A4 pagination for tall screenshots without slicing text lines, offline Chinese/Japanese/Korean/English OCR with dual-layer searchable PDFs plus multi-source PDF outlines and DOCX/Markdown H1 headings, 4-point perspective document scanning, ID/invoice A4 layout, electronic signing, watermarking, page numbering with dual-sheet A4 portrait preview, and AES-256 encryption.
- **Privacy by design & offline migration**: zero `INTERNET` permission (`tools:node="remove"` enforced by unit tests), `allowBackup="false"`, unused `datatransport` components stripped, pure-offline file inspection, metadata scanning & scrubbing across 12 formats plus lossless OOXML (`DOCX`/`XLSX`/`PPTX`) and streaming `GIF`/`TIFF`, irreversible PDF/image redaction, selective archive preview & extraction with Zip-Slip/XXE/stream guards, widget filename privacy toggle, and **offline AES-256 encrypted backup with 4-store transactional rollback** (appearance/duotone polarity, widget privacy, custom recipes, flows, and up to 12 saved signatures).
- **Minimal Tools v4 & fast everyday flow**: **`Formats` | `Tools` | `Flows`** 3-tab layout with persistent state across navigation, large-title subtitle-free cards with faint corner watermarks, pinned `● Preset` workflows, 50 handcrafted rounded frameless `OmniUiIcons`, structured 5-language error reporting, an external share Quick-Convert overlay (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`), one-tap "Continue processing", failed-task retry, batch ZIP share, privacy-aware home-screen widget, app shortcuts, and a Quick Settings tile.
- **Refined 120Hz UI**: 16×32 duotone color palettes, light/dark & dynamic color modes, continuous pebble corners (`12–28 dp`), 4 postage-stamp tile skins, 6 magnetic haptic slider styles, ART Baseline Profile, zero-allocation AGSL shader cache, and adaptive two-pane layouts for tablets and foldables.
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
| `app-arm64-v8a-release.apk` | ARM64 (~56.9 MB) | **Recommended** for almost all modern Android phones and tablets. |
| `app-universal-release.apk` | Universal (~110.3 MB) | 64-bit multi-ABI (`arm64-v8a` + `x86_64`) APK if you are unsure of your device architecture. |
| `app-x86_64-release.apk` | x86_64 (~65.0 MB) | For x86_64 Android emulators and Chromebooks. |

**Automatic updates via Obtainium**: Add `https://github.com/luckvyrth/OmniFormat` directly in [Obtainium](https://github.com/ImranR98/Obtainium) to track and verify signed GitHub Releases while OmniFormat itself stays 100% offline with zero network permissions.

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
