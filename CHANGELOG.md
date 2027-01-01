# Changelog

All notable changes to OmniFormat will be documented in this file.

## [Unreleased]

## [1.3.0] - 2027-01-01

### Added
- **Pure-Offline File Inspection & OOXML/GIF/TIFF Privacy Scrubbing**: added `MediaFileInspector` and `FileInspectionDialog` with localized inspection details (plus copy support), and expanded metadata scanning and lossless scrubbing to OOXML (`DOCX`, `XLSX`, `PPTX` with enriched `core.xml`) as well as streaming `GIF` and `TIFF` inspection and scrubbing alongside the existing 12 formats.
- **Handcrafted `OmniUiIcons` Vector System**: replaced `material-icons-extended` completely with 50 rounded frameless vectors in `OmniUiIcons`, including filled/outlined navigation icon parity for Home and Settings plus Info and Copy glyphs.
- **Widget Filename Privacy Toggle**: added a home-screen widget filename privacy toggle that masks recent filenames, refreshes the widget automatically on toggle/restore changes, and is backed up and restored atomically with app preferences.
- **Multi-Source OCR Outlines & Headings**: added multi-source OCR PDF outline bookmarks and DOCX/Markdown H1 headings with UUID stage-prefix cleanup.
- **Dual-Sheet A4 Portrait PDF Page-Number Preview**: added a dual-sheet A4 portrait preview for configuring PDF page-number placement and styling.
- **Compose UI Instrumented Tests**: added `V130ComposeUiFlowInstrumentedTest` for end-to-end verification of key v1.3.0 Compose UI flows.

### Changed & Performance
- **Structured 5-Language Error Reporting**: introduced typed `ConversionError` and `ConversionErrorFormatter` across all 5 built-in languages (`ZH-CN`, `ZH-TW`, `EN`, `KO`, `JA`), eliminating raw Chinese error leakage in non-Simplified-Chinese locales while preserving pipeline step numbers and closing engine error gaps (including hardened `SIGN_PDF` validation).
- **`HomeViewModel` Decomposition & Process-Death Recovery**: decomposed `HomeViewModel` into focused controllers and added non-sensitive `SavedStateHandle` state recovery across process death.
- **ART Baseline Profile & Manifest Hygiene**: added `baseline-prof.txt` for faster startup and smoother runtime performance, stripped unused `datatransport` manifest services and receivers while keeping zero `INTERNET` permission, and removed `material-icons-extended` and unused `hilt-navigation-compose`.
- **64-bit ABI Packaging & CI Gate**: removed the `armeabi-v7a` split APK (which lacked 64-bit FFmpeg native codecs) and excluded `lib/x86/**` & `lib/armeabi-v7a/**` (shrinking `app-universal-release.apk` from 127.8 MB to ~110.3 MB), and added `:app:lintVitalRelease`, `:app:assembleDebug`, and ABI `.so` verification to CI.
- **Zero-Allocation AGSL Cache & I/O Resilience**: stripped dead `uDispersionPx` branches from `LiquidGlassShader` and added primitive-field `OpticalRenderEffectCache` (zero per-frame key/lambda allocation), switched batch ZIP share cleanup to a 30-minute TTL, added non-crashing `StatFs` storage preflight in `UriCacheRepository`, and added password visibility toggles + unencrypted signature hints in `OfflineBackupSheet`.

### Security & Reliability
- **Task Password & Transactional Backup Hardening**: `TaskRepository.failOrphans()` and all inactive task mutations now scrub `pdfProtectPassword` alongside `archivePassword`; `OfflineBackupEngine` captures an atomic 4-store snapshot across preferences (`SharedPreferences.commit()`), custom recipes, custom pipelines, and saved signatures and rolls back in reverse order under `NonCancellable` on any failure.
- **PDF Memory, AES-256 & Cancellable Media**: unified `MemoryUsageSetting.setupTempFileOnly()` across all `PrivacySecurityEngine` PDF loads, upgraded `PdfToolbox.encryptPdf` to standard AES-256 (`unlockPdf` remains compatible with AES-128 & AES-256) with partial-save cleanup, cleared PDF outlines/embedded files during redaction/scrubbing, and migrated media metadata stripping & video frame-extraction fallback to cancellable async `FFmpegKit`.
- **Bounded Streams & Chunked XML/Zip-Slip Guards**: added `SafeParsingGuards` with 64 KB chunked/overlapping-window XML entity-expansion preflight, disabled DTDs on OOXML, enforced Zip-Slip path guards, replaced `ZipEntry.size`-trusted reads with bounded stream readers across Office/eBook/container engines, added early loop exit in archive preview/listing, and guarded TAR base-256 size parsing against `Long` overflow.

## [1.2.0] - 2027-01-01

### Added
- **5-Domain, 26-Step Offline Automation Flows**: chain 2–5 deterministic offline steps across 5 unambiguous input domains (`Image`, `PDF`, `Document`, `Video`, `Audio`) with 4 built-in presets (`Scan & OCR Pack`, `200KB & ZIP Flow`, `Clean Voice MP3`, `PDF Polish Flow`), pre-execution multi-file format validation, soft order tips, `PDF_LOCKED` terminal lock (only archive packing allowed after PDF encryption), separate required PDF and optional ZIP passwords cleared after completion or cancellation, legacy `"MEDIA"` JSON backup migration, live per-step progress, and unconditional per-step and `finally` intermediate artifact cleanup.
- **Full-Screen 2-Card Level-2 Flow Runner & Editor**: dedicated `PipelineRunnerScreen` (vertical step timeline, per-file removal, independent password inputs, Edit/Delete or Fork for built-in flows) and `PipelineEditorScreen` (frameless bold rounded `↑ ↓ ✕` controls on every step including step 1 unlocked), paired with a zero-capsule grouped hairline-divider `AddPipelineStepSheet` and on-demand `StepConfigBottomSheet`.
- **Offline Encrypted Device-Migration Backup & Restore**: export and restore appearance preferences (including duotone presets and per-preset polarity memory), custom recipes, custom pipelines, and optional saved electronic signature PNGs (up to 12) into standard or AES-256 encrypted local ZIP archives—with strict Zip-Slip whitelist validation, stream-bounded ZIP-bomb caps (2 MB manifest, 4 MB per signature, 32 MB archive/total), PNG 8-byte magic & dimension checks, and two-phase transactional restore so failed or tampered imports never touch existing data.

### Changed
- **Tools Page v4 Minimal 3-Tab Refactor**: reorganized the Tools screen into **`Formats` | `Tools` | `Flows`** (defaulting to `Formats`) with lifted search, 3-tab, workflow group, and format matrix state persistence across Level-2 navigation and tab switches, large-title subtitle-free cards with oversized tilted faint watermarks (`-8°` format counts / `-10°` tool & flow icons), built-in and custom presets merged and pinned to the top of matching `Tools` groups with a subtle `● Preset` dot indicator, and thickened single-row entry cards (`minHeight = 68.dp`, including Format Matrix, New Automation Flow, and Settings → About).
- **Bold Rounded Frameless Action Icon System**: added unified frameless rounded vector action icons in `OmniBrandIcons` (`NavBackArrow`, `ActionChevronRight`, `ActionChevronLeft`, `ActionChevronDown`, `ActionChevronUp`, `ActionArrowForward`, `ActionArrowUp`, `ActionArrowDown`, `ActionClose`, `ActionPlus`) across 13 core UI and workspace files with static guardrail tests.
- **Quick-Share & History Handoff to Flows**: external Quick-Share overlay and History "Continue processing" sheet now route directly into compatible multi-step Flows, `PipelineRunnerScreen` / `PipelineEditorScreen` center within `760.dp` on tablets/foldables, and custom presets use long-press delete confirmation to prevent accidental taps.
- **Built-In Flow Ordering & Image Grid Support**: ordered `200KB & ZIP Flow` to apply watermarking before KB compression and archive packing, switched `Scan & OCR Pack` to pass lossless PNG between scan enhancement and OCR, and integrated 9-grid image splitting into pipeline steps.
- **High-Frequency Tools & Quick-Share Overlay (from staged 1.1.0)**: added target-KB image compression (`JPG`/`WebP`/`HEIC`, `100 KB–1 MB` + custom), whitespace-snapping `BitmapRegionDecoder` A4 pagination for tall screenshots, video rotation/even-aligned aspect cropping & voice denoise (`highpass + lowpass + afftdn`), and a compact Quick-Share overlay for incoming `ACTION_SEND` shares.
- **Open-Source Distribution Hygiene (from staged 1.0.1)**: added 0-permission external "Check for updates" link in About, disabled APK `dependenciesInfo` (`includeInApk = false`, `includeInBundle = false`), and added Fastlane metadata (`en-US` and `zh-CN`) with Obtainium update instructions.

## [1.0.0] - 2026-12-21

### Added
- Initial public GPL-3.0 open-source release of OmniFormat.
- 93 supported file formats across 8 media domains (Audio, Video, Image, Docs & PDF, Subtitles, Data & Configs, Archives, Fonts including pure-Kotlin bidirectional `WOFF2`).
- 29 dedicated offline workflows including coordinate-accurate `PDF ↔ DOCX/XLSX`, offline CN/JP/KR/EN OCR with dual-layer searchable PDF, 4-point perspective document scan enhancement, ID/invoice A4 physical-mm layout, electronic signing, watermarking, page numbering, privacy redaction, 12-format metadata scrubbing, and selective archive preview/extraction.
- 100% local offline execution with `android.permission.INTERNET` explicitly stripped (`tools:node="remove"`) and `allowBackup="false"`.
- 120Hz UI with 16×32 duotone palettes, 4 postage-stamp tile skins, 6 magnetic haptic slider styles, pebble squircle corners, tablet/foldable adaptive two-pane layouts, and 5 built-in languages.
