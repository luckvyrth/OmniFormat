<div align="center">

<img src="docs/assets/icon_v8.png" alt="OmniFormat" width="88">

# OmniFormat

纯本地离线处理的 Android 全能文件格式转换与文档处理工坊。开源免费、无广告，提供 **FOSS**（零联网权限）与 **Full**（含离线 OCR、RAR 与经校验的应用内更新）双版本。

[English](README.md) · **简体中文**

[![CI](https://img.shields.io/github/actions/workflow/status/luckvyrth/OmniFormat/ci.yml?style=flat-square&label=CI)](https://github.com/luckvyrth/OmniFormat/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/luckvyrth/OmniFormat?style=flat-square&color=4D5346&label=release)](https://github.com/luckvyrth/OmniFormat/releases/latest)
[![License](https://img.shields.io/badge/license-GPL--3.0-4D5346?style=flat-square)](LICENSE)
[![Android](https://img.shields.io/badge/Android-9.0%2B-565E51?style=flat-square)](https://github.com/luckvyrth/OmniFormat/releases)
[![Offline](https://img.shields.io/badge/文件转换-100%25%20纯离线-2E7D32?style=flat-square)](#隐私与离线保证)

[下载安装](#下载安装) · [支持格式](#支持格式) · [更新日志](CHANGELOG.md) · [源码编译](#源码编译)

</div>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/preview-dark.png">
    <img alt="OmniFormat 界面示意图" src="docs/assets/preview.png" width="94%">
  </picture>
</p>

## v1.4.0 更新亮点

- **`full` 与 `foss` 双风味拆分**：`foss` 为纯开源版，**零 `INTERNET`、零 `REQUEST_INSTALL_PACKAGES`**，彻底剔除闭源 ML Kit 与 `junrar`；`full` 提供离线中/日/韩/英 OCR、RAR 解压以及隔离实现的 GitHub Releases 应用内更新器（强制校验 SHA-256 与签名证书固定指纹）。
- **Android 16（`targetSdk 36`）、预测性返回与 AGP 9 `newDsl`**：升级 `targetSdk = 36`，启用 `enableOnBackInvokedCallback="true"`、`PredictiveBackHandler` 与 Edge-to-Edge 安全区适配；同步升级 `kotlin 2.2.10` / `ksp 2.3.6` / `hilt 2.59.2`、AGP 9 `newDsl` 并开启 Gradle Configuration Cache。
- **纯开源 PDF 高级编辑、音视频多段拆分/抽帧与二维码/条码（共 38 个工作台）**：新增 PDF 插入空白 A4 页、跨文档抽页合并与目录大纲书签；音视频多段拆分 ZIP 与精准抽帧（`WORKFLOW_VIDEO_FRAMES`）；以及纯 Java ZXing 二维码/条码生成与扫描（`WORKFLOW_QR_BARCODE`）。
- **WCAG 2.1 AA 对比度、TalkBack 与 48dp 热区**：单色与双色主题全面校准至 `>= 4.5:1` 对比度，补齐全站 `>= 48dp` 触控热区、可滚动表单与 `ImeAction` 键盘校验、TalkBack 语义朗读、减弱动态效果及 Android 13+ 分应用语言同步。
- **Stage 5 安全、防 OOM、状态/并发与隐私纵深加固**：修复 16 处异常吞没，加固 HTML/URL/OFD/OOXML/XLSX/XZ/OLE2/WOFF2/SVG 边界与 `SafeBitmapDecoder` 内存上限；引入内存级 `TaskPasswordVault` 避免密码落盘，加固 CAS/FGS 超时与 `AtomicFile` 持久化，切换 V2+V3 签名并通过双风味 384/384 单元测试及 Android 16 实机仪器测试。

## 特性

- **93 种格式，8 大媒体域**：覆盖音频、视频、图片、办公文档与 PDF、字幕歌词、结构化数据、压缩归档（`RAR` 仅 `full` 版）与字体文件（含纯 Kotlin 双向 `WOFF2` 编解码）。
- **38 项定向离线工作台**：支持图片按目标 KB 压图（`JPG / WebP / HEIC`）、视频按目标体积（MB）压制、多段拆分与精准抽帧、90°/180°/270° 旋转、比例裁剪、会议人声降噪、动态 GIF/APNG/WebP、无损裁剪与拼接、字幕提取与烧录、纯 Java ZXing 二维码/条码生成与扫描、长图拼接与宫格切图、实况图分离。
- **5 输入域 26 步离线自动化流程**：覆盖图片、PDF、文档、视频、音频 5 个独立输入域，支持 2–5 步串联与 4 组内置精选、`PDF_LOCKED` 终端锁（加密后仅允许打包归档）、独立 PDF 必填与 ZIP 可选密码、全屏 2 卡式二级运行与编排页、零胶囊分组添加步骤表、逐步实时进度与中间产物自动清扫。
- **高保真文档与 PDF 套件**：坐标级 `PDF ↔ DOCX/XLSX`、空白 A4 插页、跨文档抽页合并与目录大纲书签、长图智能避让文字分 A4 导出 PDF、本地离线中/日/韩/英 OCR 与双层可搜索 PDF（`full` 版，含多源大纲书签与 DOCX/Markdown H1 标题）、拍照文档扫描增强与 4 点透视拉平、身份证/发票 A4 物理毫米合拼、电子签章、斜纹水印、页码（支持双页 A4 竖版预览）与 AES-256 加密。
- **原生隐私纵深与离线换机备份**：`foss` 版彻底剥离 `INTERNET` 与 `REQUEST_INSTALL_PACKAGES`；禁止云端备份 `allowBackup="false"`、剥离全部 `datatransport` 组件、活跃密码仅存内存（`TaskPasswordVault`），内置纯离线文件体检、12 格式及流式 OOXML（`DOCX`/`XLSX`/`PPTX`）与 `GIF`/`TIFF` 元数据扫描清理（JPEG 保留 `ICC_PROFILE`）、图片/PDF 不可逆打码脱敏、归档免解压速览与 Zip-Slip/XXE/流式边界防护、桌面小组件文件名隐私开关，以及 **离线 AES-256 加密换机备份与 4 存储事务原子回滚**（外观与双色极性记忆、小组件隐私、自定义配方、自定义流程与最多 12 枚常用签名）。
- **工具页 v4 极简三栏与无障碍体验**：顶部 **`格式`｜`专项`｜`流程`** 三栏切换（`8/7/9/5` 均衡分组、最近使用条、格式矩阵直跳）、50 枚手绘圆润无框 `OmniUiIcons` 图标、5 语言结构化错误提示、保留目录结构的文件夹批量转换、外部分享一秒快转悬浮窗（`ACTION_SEND` / `ACTION_SEND_MULTIPLE`）、历史产物「一键继续处理」、失败一键重试、通知栏取消、支持隐私遮罩的桌面小组件与下拉快捷磁贴，全面适配 WCAG 2.1 AA 对比度、TalkBack、48dp 热区与预测性返回。
- **克制精致的 120Hz 交互**：16×32 双色撞色主题、单色浅/深与动态取色、同心超椭圆圆角（`12–28 dp`）、4 套邮票卡片皮肤、6 套物理磁吸滑块、ART Baseline Profile、零分配 AGSL 着色器缓存、减弱动态效果，以及平板/折叠屏自适应双栏布局。
- **内置 5 种语言**：简体中文、繁體中文、English、한국어、日本語（支持首次启动自动匹配系统语言与 Android 13+ 分应用语言同步）。
- **开源无广告**，基于 GPL-3.0 协议发布。

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/preview-themes-dark.png">
    <img alt="OmniFormat 浅色、双色撞色与深色主题" src="docs/assets/preview-themes.png" width="94%">
  </picture>
</p>

## 支持格式

| 媒体域 | 数量 | 格式列表 |
| --- | :---: | --- |
| 音频 | 14 | `MP3` `WAV` `FLAC` `AAC` `OGG` `M4A` `OPUS` `AMR` `AIFF` `AC3` `WMA` `APE` `WV` `TTA` |
| 视频 | 11 | `MP4` `MKV` `AVI` `MOV` `WebM` `WMV` `FLV` `TS` `3GP` `OGV` `VOB` |
| 图片 | 15 | `JPG` `PNG` `WebP` `HEIC` `AVIF` `GIF` `APNG` `BMP` `SVG` `ICO` `TIFF` `PSD` `TGA` `PPM` `LIVP` |
| 文档与 PDF | 20 | `PDF` `DOC` `DOCX` `XLS` `XLSX` `PPT` `PPTX` `OFD` `MD` `TXT` `HTML` `EPUB` `FB2` `CBZ` `RTF` `ODT` `ODS` `ODP` `EML` `MHTML` |
| 字幕与歌词 | 7 | `SRT` `VTT` `ASS` `SSA` `LRC` `SBV` `TTML` |
| 数据与配置 | 11 | `JSON` `JSONL` `YAML` `TOML` `XML` `CSV` `TSV` `INI` `Properties` `VCF` `ICS` |
| 压缩与归档 | 10 | `ZIP` `7Z` `RAR` `TAR` `GZ` `TAR.GZ` `BZ2` `TAR.BZ2` `XZ` `TAR.XZ` |
| 字体文件 | 5 | `TTF` `OTF` `WOFF` `WOFF2` `TTC` |

## 下载安装

前往 [GitHub Releases](https://github.com/luckvyrth/OmniFormat/releases/latest) 下载最新正式包，支持 **Android 9.0（API 28）** 及以上系统，无需 Google Play 服务。

| 版本 | 安装包 | 架构与体积 | 说明 |
| --- | --- | --- | --- |
| **Full** | `app-full-arm64-v8a-release.apk` | ARM64（约 57.4 MB） | **推荐**：现代安卓手机和平板，含离线 OCR、RAR 与经校验的应用内更新。 |
| **Full** | `app-full-universal-release.apk` | 全架构（约 110.8 MB） | 64 位双架构通用包（`arm64-v8a` + `x86_64`），Full 版。 |
| **Full** | `app-full-x86_64-release.apk` | x86_64（约 65.5 MB） | 适用于 x86_64 模拟器与 Chromebook（Full 版）。 |
| **FOSS** | `app-foss-arm64-v8a-release.apk` | ARM64（约 42.7 MB） | 纯开源版：**零 `INTERNET`**、**零 `REQUEST_INSTALL_PACKAGES`**，无 ML Kit 与 `junrar`。 |
| **FOSS** | `app-foss-universal-release.apk` | 全架构（约 85.0 MB） | 64 位双架构通用包（`arm64-v8a` + `x86_64`），FOSS 版。 |
| **FOSS** | `app-foss-x86_64-release.apk` | x86_64（约 50.2 MB） | 适用于 x86_64 模拟器与 Chromebook（FOSS 版）。 |

**通过 Obtainium 自动追踪更新**：在 [Obtainium](https://github.com/ImranR98/Obtainium) 中直接填入仓库地址 `https://github.com/luckvyrth/OmniFormat`，即可追踪并校验签名版 GitHub Releases 更新（推荐配合零联网权限的 **FOSS** 版使用）。

## 隐私与离线保证

全部格式转换、离线 OCR 识别（`full` 版）与 PDF/音视频处理均 100% 在本机完成，绝不上传任何用户文件（禁止云端备份 `allowBackup="false"`、剥离全部 `datatransport` 组件，活跃任务密码仅在内存 `TaskPasswordVault` 中驻留）。

- **FOSS 版（`app-foss-*`）**：在 `app/src/foss/AndroidManifest.xml` 中显式剥离 `INTERNET` 与 `REQUEST_INSTALL_PACKAGES` 权限，彻底排除闭源 ML Kit 与 `junrar`，并由 CI 中的 `scripts/verify_release_apk.py --flavor all` 强制校验零联网权限。
- **Full 版（`app-full-*`）**：`INTERNET` 与 `REQUEST_INSTALL_PACKAGES` 权限被 [ArchitectureGuardrailTest.kt](app/src/test/java/com/omniformat/app/ArchitectureGuardrailTest.kt) 严格隔离在 [AppUpdateManager.kt](app/src/main/java/com/omniformat/app/data/update/AppUpdateManager.kt) 内，仅在你手动点击「检查更新」或主动开启「启动时自动检查」时访问 GitHub Releases 官方白名单域名，并在本地完成风味匹配、强制 SHA-256 指纹与签名证书固定强校验后调起系统安装。

## 源码编译

需要 **JDK 17** 与 **Android SDK 36**。

```bash
git clone https://github.com/luckvyrth/OmniFormat.git
cd OmniFormat
./gradlew :app:testFullDebugUnitTest :app:testFossDebugUnitTest
./gradlew :app:assembleFullRelease :app:assembleFossRelease
```

Release 正式构建需通过根目录 `keystore.properties`（已被 Git 忽略）或环境变量注入正式签名密钥；若仅作本地 debug 签名测试，可显式附加 `-PallowDebugReleaseSign=true`。

## 开源协议

本项目基于 [GPL-3.0 协议](LICENSE) 开源，核心能力依托 FFmpegKit (GPL)、PDFBox-Android、ZXing（`core`）、Apache Commons Compress、Zip4j、AndroidSVG、CommonMark 与 Brotli 等开源组件（`full` 版另含 ML Kit 本地离线文字识别与 `junrar`）。
