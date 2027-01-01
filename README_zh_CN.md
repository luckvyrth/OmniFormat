<div align="center">

<img src="docs/assets/icon_v8.png" alt="OmniFormat" width="88">

# OmniFormat

纯本地离线的 Android 全能文件格式转换与文档处理工坊。零联网权限、开源免费、无广告。

[English](README.md) · **简体中文**

[![CI](https://img.shields.io/github/actions/workflow/status/luckvyrth/OmniFormat/ci.yml?style=flat-square&label=CI)](https://github.com/luckvyrth/OmniFormat/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/luckvyrth/OmniFormat?style=flat-square&color=4D5346&label=release)](https://github.com/luckvyrth/OmniFormat/releases/latest)
[![License](https://img.shields.io/badge/license-GPL--3.0-4D5346?style=flat-square)](LICENSE)
[![Android](https://img.shields.io/badge/Android-9.0%2B-565E51?style=flat-square)](https://github.com/luckvyrth/OmniFormat/releases)
[![Offline](https://img.shields.io/badge/联网权限-零-2E7D32?style=flat-square)](#隐私与离线保证)

[下载安装](#下载安装) · [支持格式](#支持格式) · [更新日志](CHANGELOG.md) · [源码编译](#源码编译)

</div>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/preview-dark.png">
    <img alt="OmniFormat 界面示意图" src="docs/assets/preview.png" width="94%">
  </picture>
</p>

## v1.3.0 更新亮点

- **5 语言结构化错误提示**：新增类型化 `ConversionError` 与 `ConversionErrorFormatter`，彻底消除 `EN`、`JA`、`KO`、`ZH-TW` 语言下的中文原始报错泄漏，并准确保留流程步骤编号。
- **纯离线文件体检与 OOXML/GIF/TIFF 隐私清理**：内置离线文件体检器（`MediaFileInspector` + `FileInspectionDialog`），并新增 `DOCX`/`XLSX`/`PPTX` 无损及 `GIF`/`TIFF` 流式元数据扫描与清理。
- **手绘 `OmniUiIcons` 与清单瘦身**：以 50 枚圆润无框矢量图标（含首页/设置填充与描边双态对齐）彻底移除 `material-icons-extended`，剥离无用 `datatransport` 清单组件，并加入 ART Baseline Profile 启动优化，严守**零联网权限**。
- **小组件隐私、增强 OCR 与双页 A4 预览**：新增桌面小组件文件名隐私开关（随偏好原子备份恢复）、多源 OCR PDF 大纲书签与 DOCX/Markdown H1 标题（自动清理 UUID 临时前缀），以及双页 A4 竖版 PDF 页码预览。
- **安全加固与架构演进**：升级标准 AES-256 PDF 加密、4 存储事务备份回滚、孤儿任务 PDF 密码清零、64 KB 分块 XML/XXE 与 Zip-Slip/流式边界防护、纯 64 位打包瘦身、零分配 AGSL `RenderEffect` 缓存、安全 `StatFs` 空间预检、控制器拆分及 `SavedStateHandle` 进程重建恢复与 Compose UI 真机测试。

## 特性

- **93 种格式，8 大媒体域**：覆盖音频、视频、图片、办公文档与 PDF、字幕歌词、结构化数据、压缩归档与字体文件（含纯 Kotlin 双向 `WOFF2` 编解码）。
- **29 项定向专项工坊**：支持图片按目标 KB 压图（`JPG / WebP / HEIC` 二分画质 + 阶梯降采样）、视频按目标体积（MB）压制、90°/180°/270° 旋转、偶数对齐比例裁剪（`16:9 / 9:16 / 4:3 / 1:1`）与会议人声降噪、动态 GIF/APNG/WebP、无损裁剪与拼接、字幕提取与烧录、长图拼接与宫格切图、实况图分离。
- **5 输入域 26 步离线自动化流程**：覆盖图片、PDF、文档、视频、音频 5 个独立输入域，支持 2–5 步串联与 4 组内置精选、`PDF_LOCKED` 终端锁（加密后仅允许打包归档）、独立 PDF 必填与 ZIP 可选密码、全屏 2 卡式二级运行与编排页、零胶囊分组添加步骤表、逐步实时进度与中间产物自动清扫。
- **高保真文档与 PDF 套件**：坐标级 `PDF ↔ DOCX/XLSX`、长图智能避让文字分 A4 导出 PDF、本地离线中/日/韩/英 OCR 与双层可搜索 PDF（含多源大纲书签与 DOCX/Markdown H1 标题）、拍照文档扫描增强与 4 点透视拉平、身份证/发票 A4 物理毫米合拼、电子签章、斜纹水印、页码（支持双页 A4 竖版预览）与 AES-256 加密。
- **原生隐私纵深与离线换机备份**：清单显式剥离 `INTERNET` 权限（单元测试强制守卫）、禁止云端备份并剥离无用 `datatransport` 组件，内置纯离线文件体检、12 格式及无损 OOXML（`DOCX`/`XLSX`/`PPTX`）与流式 `GIF`/`TIFF` 元数据扫描清理、图片/PDF 不可逆打码脱敏、归档免解压速览与 Zip-Slip/XXE/流式边界防护、桌面小组件文件名隐私开关，以及 **离线 AES-256 加密换机备份与 4 存储事务原子回滚**（外观与双色极性记忆、小组件隐私、自定义配方、自定义流程与最多 12 枚常用签名）。
- **工具页 v4 极简三栏与顺手日常流**：顶部 **`格式`｜`专项`｜`流程`** 三栏切换并支持返回状态持久化、大字无副标题卡片配右上淡化大水印、预设置顶与 `● 预设` 标记、50 枚手绘圆润无框 `OmniUiIcons` 图标、5 语言结构化错误提示，以及外部分享一秒快转悬浮窗（`ACTION_SEND` / `ACTION_SEND_MULTIPLE`）、历史产物「一键继续处理」、失败一键重试、批量打包分享、支持隐私遮罩的桌面小组件与下拉快捷磁贴。
- **克制精致的 120Hz 交互**：16×32 双色撞色主题、单色浅/深与动态取色、同心超椭圆圆角（`12–28 dp`）、4 套邮票卡片皮肤、6 套物理磁吸滑块、ART Baseline Profile、零分配 AGSL 着色器缓存，以及平板/折叠屏自适应双栏布局。
- **内置 5 种语言**：简体中文、繁體中文、English、한국어、日本語。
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

| 安装包 | 架构与体积 | 说明 |
| --- | --- | --- |
| `app-arm64-v8a-release.apk` | ARM64（约 56.9 MB） | **绝大多数现代安卓手机和平板推荐下载**。 |
| `app-universal-release.apk` | 全架构（约 110.3 MB） | 64 位双架构通用包（`arm64-v8a` + `x86_64`），不确定设备架构时可选。 |
| `app-x86_64-release.apk` | x86_64（约 65.0 MB） | 适用于 x86_64 模拟器与 Chromebook。 |

**通过 Obtainium 自动追踪更新**：在 [Obtainium](https://github.com/ImranR98/Obtainium) 中直接填入仓库地址 `https://github.com/luckvyrth/OmniFormat`，即可在保持 OmniFormat 本体 0 联网权限的同时自动追踪签名版 GitHub Releases 更新。

## 隐私与离线保证

`AndroidManifest.xml` 中已显式通过 `tools:node="remove"` 移除 `android.permission.INTERNET`，并由 [ArchitectureGuardrailTest.kt](app/src/test/java/com/omniformat/app/ArchitectureGuardrailTest.kt) 在每次构建中自动校验。所有格式转换、离线 OCR 与文档媒体处理均 100% 在本机完成。

## 源码编译

需要 **JDK 17** 与 **Android SDK 36**。

```bash
git clone https://github.com/luckvyrth/OmniFormat.git
cd OmniFormat
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleRelease
```

若本地未配置 `keystore.properties`，Release 构建将自动回退至 debug 签名以便源码调试；正式发布可通过根目录 `keystore.properties`（已被 Git 忽略）或环境变量注入正式签名密钥。

## 开源协议

本项目基于 [GPL-3.0 协议](LICENSE) 开源，核心能力依托 FFmpegKit (GPL)、PDFBox-Android、ML Kit 本地离线文字识别、Apache Commons Compress、Zip4j、junrar、AndroidSVG、CommonMark 与 Brotli 等开源组件。
