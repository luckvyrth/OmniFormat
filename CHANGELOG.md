# Changelog

All notable changes to OmniFormat will be documented in this file.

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

## [1.1.0] - 2027-01-01 (Included in 1.2.0)

### Added
- **Image compression by target size (KB)**: dual-mode quality / KB budget switcher for `JPG`, `WebP`, and `HEIC` with bounded binary quality search and smart progressive downscaling (`100 KB / 200 KB / 500 KB / 1 MB` + custom KB input).
- **Smart A4 pagination for tall screenshots**: memory-safe `BitmapRegionDecoder` streaming pagination when exporting long images to PDF, scanning horizontal luminance gradient energy to snap page breaks onto clean whitespace gaps without slicing text lines.
- **Video frame correction & voice denoise**: 90° CW/CCW/180° rotation and centered even-aligned aspect cropping (`16:9 / 9:16 / 4:3 / 1:1`) plus meeting voice noise reduction (`highpass + lowpass + afftdn` ahead of loudness leveling, safely skipped on silent videos).
- **Quick-Convert overlay for external shares**: compact bottom sheet on incoming `ACTION_SEND` / `ACTION_SEND_MULTIPLE` shares with ranked 1-tap target formats, matching 1-tap recipes, and instant expansion to full options.

## [1.0.1] - 2027-01-01 (Included in 1.2.0)

### Added
- External "Check for updates" row in the About screen that opens GitHub Releases in the system browser while keeping **zero `INTERNET` permission** inside the app.
- Standard Fastlane Android metadata (`en-US` and `zh-CN`) and Obtainium update instructions for clean open-source distribution (IzzyOnDroid / Obtainium).
- Architecture guardrail assertions verifying APK `dependenciesInfo` stripping and external release link configuration.

### Changed
- Disabled `dependenciesInfo` (`includeInApk = false`, `includeInBundle = false`) in `app/build.gradle.kts` to remove the encrypted Google Play dependency metadata block from release APKs.
- Refined error feedback when no external browser app is installed to handle About links.

## [1.0.0] - 2026-12-21

### Added
- Initial public GPL-3.0 open-source release of OmniFormat.
- 93 supported file formats across 8 media domains (Audio, Video, Image, Docs & PDF, Subtitles, Data & Configs, Archives, Fonts including pure-Kotlin bidirectional `WOFF2`).
- 29 dedicated offline workflows including coordinate-accurate `PDF ↔ DOCX/XLSX`, offline CN/JP/KR/EN OCR with dual-layer searchable PDF, 4-point perspective document scan enhancement, ID/invoice A4 physical-mm layout, electronic signing, watermarking, page numbering, privacy redaction, 12-format metadata scrubbing, and selective archive preview/extraction.
- 100% local offline execution with `android.permission.INTERNET` explicitly stripped (`tools:node="remove"`) and `allowBackup="false"`.
- 120Hz UI with 16×32 duotone palettes, 4 postage-stamp tile skins, 6 magnetic haptic slider styles, pebble squircle corners, tablet/foldable adaptive two-pane layouts, and 5 built-in languages.
