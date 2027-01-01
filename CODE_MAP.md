# OmniFormat 代码导航地图（CODE_MAP）

> **目的**：替代风险高的大文件物理拆分——通过清晰的模块索引与大文件分区坐标，让开发者与 AI 无需通读数千行即可 2 秒定位任意功能，保持现有稳定代码零无谓挪动。  
> **更新原则**：每新增独立小文件或核心能力，仅需补 1 行索引。

---

## 1. 应用入口与系统集成
| 文件 | 职责 |
| --- | --- |
| `MainActivity.kt` | Activity 入口、外部分享 Intent 接收、SAF 选择器、`OmniFormatHomeHost` 回调总装配 |
| `OmniFormatApp.kt` | Hilt + WorkManager `Configuration.Provider` 初始化 |
| `system/OmniShortcutManager.kt` | 桌面长按 4 条动态 App Shortcuts 同步（跟随语言与自定义配方） |
| `system/OmniQuickWidgetProvider.kt` | `4×2` 深浅自适应原生桌面小组件（最近转换状态 + 3 快捷入口） |
| `system/OmniQuickImportTileService.kt` | 系统下拉快捷设置磁贴（支持锁屏 `unlockAndRun`） |
| `work/ConversionWorker.kt` | 前台串行转换 Worker、进度节流通知、失败任务缓存保留（供 A3 重试）、对比原图留存 |
| `work/ConversionWorkScheduler.kt` | 唯一串行队列调度、孤儿任务对账与取消 |
| `work/ConversionNotifier.kt` | 进度与汇总通知构建 |
| `app/src/main/baseline-prof.txt` | `v1.3.0` ART 热点预编译配置文件（原生打包为 `assets/dexopt/baseline.prof`） |
| `app/src/androidTest/.../V130ComposeUiFlowInstrumentedTest.kt` | `v1.3.0` BOM 托管 Compose UI 核心流真机自动化测试 |

---

## 2. 领域模型与路由层（`domain/`）
| 文件 | 职责 |
| --- | --- |
| `domain/model/FileFormat.kt` | 93 种格式定义、8 大 `MediaCategory`、MIME 与扩展名映射 |
| `domain/model/ConversionTask.kt` | 任务持久化模型 + 全部工具选项值对象（`ImageEditOptions`、`PdfWatermarkOptions`、`RedactionBox/Stroke`、`PerspectiveQuad` 等） |
| `domain/model/ToolWorkspace.kt` | 37 项 `ToolWorkspaceId`（8 大分类 + 29 项定向专项工具）与能力声明 `ToolWorkspaceSpec` |
| `domain/model/ConversionRecipe.kt` | 4 组内置精选配方与用户自建全参数一键配方模型 |
| `domain/model/ConversionPipeline.kt` | `v1.2.0` 5 域 26 步多步串联自动化流程模型（2–5 步、`PDF_LOCKED` 终端锁、旧 `"MEDIA"` 迁移）、4 组内置精选与强类型格式契约校验器 `PipelineValidator` |
| `domain/model/ConversionError.kt` | `v1.3.0` 强类型转换失败语义错误码模型（`ConversionError` / `ConversionException`） |
| `domain/model/AppearanceSettings.kt` | `ThemeMode`、`AccentPreset`、`ColorStyle`、16 组 `DuotonePreset`、`TileStyle`、`SliderStyle`、`LiquidGlassLevel`、`AppLanguage` |
| `domain/routing/FormatRouter.kt` | 93 格式全部合法目标路由表 |
| `domain/routing/RoutePlanner.kt` | 单跳 / 多跳最短高保真转换路径规划（含 `HTML` 图文枢纽权重） |
| `domain/naming/OutputNameTemplate.kt` | 批量自定义命名模板（`{name}` / `{index}` / `{date}` / `{ext}` + 自动补零清洗） |

---

## 3. 纯离线本地引擎层（`data/engine/`）
| 文件 | 职责 |
| --- | --- |
| `ConversionCoordinator.kt` | 转换总调度、多跳编排与单趟组合路由 |
| `PipelineExecutor.kt` | `v1.2.0` 多步串联自动化流水线执行器（逐阶进度 + `try/finally` 零中间产物残留） |
| `OfflineBackupEngine.kt` | `v1.2.0` 离线 AES-256 加密换机备份与两阶段事务恢复引擎（白名单防 Zip-Slip + 防炸弹 + PNG 魔数校验） |
| `MediaConverter.kt` / `VideoToolbox.kt` | FFmpegKit GPL 音视频编解码、按目标 MB 压制、倍速/音量/EBU R128 响度/淡入淡出、精准裁剪、拼接、字幕提取/硬烧录 |
| `ImageConverter.kt` / `ImageCodecSupport.kt` / `ImageTargetSizeEngine.kt` / `LongImagePdfEngine.kt` / `AnimatedWebpEncoder.kt` / `ImagePrivacyAndLivePhotoEngine.kt` | 图像缩放/裁剪/旋转/单趟水印、按目标 KB 二分降采样压缩、长截图流式智能分页 A4 PDF、HEIC/多尺寸 ICO、纯 Kotlin RIFF 动态 WebP、九宫格切图、实况图分离、无损 EXIF 抹除 |
| `DocumentConverter.kt` / `PdfLayoutExtractor.kt` | 72pt 排版渲染引擎、双坐标 PDF→DOCX 提取、矢量图/表格分离、居中与制表位还原 |
| `OfficeDocumentEngine.kt` / `LegacyOle2Container.kt` / `LegacyDocParser.kt` / `LegacyOfficeBinaryReaders.kt` | DOCX/XLSX/PPTX 富文本与原生表格、PDF→XLSX 表格直出、纯离线旧版 `.doc/.xls/.ppt` |
| `SpecializedDocumentEngine.kt` | OFD/EPUB/FB2/CBZ/RTF/ODT/ODS/ODP/EML/MHTML 互转 |
| `PdfToolbox.kt` | PDF 合并/拆分/压缩/转长图/抽图/抽字/页面管理/AES-256 加密与 AES-128/256 解密/斜纹水印/批量页码/电子签章 |
| `SafeParsingGuards.kt` | 64 KB 分块重叠窗口 XML 实体膨胀预检与不信任 `ZipEntry.size` 的有界流读写守卫 |
| `OfflineOcrEngine.kt` / `OcrLayoutBuilder.kt` | 中/日/韩离线 ML Kit OCR、自动旋正与倾斜纠偏、表格识别、`3 Tr` 双层可搜索 PDF |
| `DocumentSuiteEngine.kt` | 拍照文档扫描增强（纯 Kotlin 光照白平衡 + 4 点单应性透视拉平）、1:1 物理毫米 A4 证件/发票合拼、照片透明抠章 |
| `PrivacySecurityEngine.kt` | 图片/PDF 隐私马赛克/模糊/纯色打码（PDF 涂抹页真栅格化毁字）、全格式元数据清零（含 OOXML 无损与 GIF 流式清注释）与隐私体检报告 |
| `MediaFileInspector.kt` | `v1.3.0` 纯离线只读媒体/PDF/OOXML/归档/字体技术体检引擎（零新增依赖） |
| `ArchiveConverter.kt` | ZIP(AES-256/GBK)/7Z/RAR/TAR/TBZ2/TXZ 打包、目录浏览、免解压速览、按需勾选解压、双层 Zip-Slip 拦截 |
| `FontConverter.kt` / `BrotliLiteEncoder.kt` | 纯 Kotlin RFC 7932 Brotli + W3C WOFF 2.0 双向无损字体转换（TTF/OTF/WOFF/WOFF2/TTC） |
| `SubtitleConverter.kt` / `DataConverter.kt` | 字幕与歌词互转；JSON/YAML/TOML/XML/CSV/TSV/INI/PROPERTIES/VCF/ICS 数据互转 |

---

## 4. 存储与持久化层（`data/io/`, `data/history/`, `data/preferences/`）
| 文件 | 职责 |
| --- | --- |
| `data/io/FormatSniffer.kt` | 魔数 + 结构探测（93 格式无后缀精准识别） |
| `data/io/UriCacheRepository.kt` | SAF/目录树安全暂存、512MB 流式上限、孤儿缓存清扫与体积统计 |
| `data/io/MediaStoreOutputWriter.kt` | Scoped Storage 写入、原目录安全重命名、失败清理 |
| `data/history/TaskRepository.kt` | 原子 `fd.sync()` 任务持久化、`before_thumbs` 生命周期回收 |
| `data/history/RecipeRepository.kt` | 自定义一键配方持久化（含 `CompletableDeferred` 冷启动就绪门控） |
| `data/history/PipelineRepository.kt` | 自定义多步流水线原子持久化（`fd.sync()` + 冷启动就绪门控） |
| `data/history/SavedSignatureRepository.kt` | 常用电子签名持久化库（最多 12 枚，免缓存清理误删） |
| `data/preferences/UserPreferencesRepository.kt` | 全部外观/双色每组独立翻转集合/输出目录/离线累计统计持久化 |

---

## 5. 四大核心 UI 文件快速分区坐标（不拆分，按区直达）

### A. `ui/home/HomeViewModel.kt`（状态中枢 + 4 域协同控制器，已瘦身至 `2,574` 行）
- `HomeSavedStateBridge.kt`：进程恢复桥接，仅读写非敏感导航与表单枚举状态（严禁落盘密码与文件路径）
- `SettingsAppearanceController.kt`：主题/双色极性/语言/圆角/卡片滑块皮肤/子目录与小组件隐私开关控制器
- `PipelineFlowController.kt`：流水线运行器、编辑器、自定义流程增删与运行控制器
- `HistoryTaskController.kt`：取消、重试、删除、重命名、产物继续处理及 `MediaFileInspector` 文件体检控制器
- `HomeUiState` 与状态互斥纯函数（`applyDuotonePreset` / `applySwitchToSingleColorMode` 等）：文件前段（~L68–270）
- 任务观察、启动孤儿清扫与统计汇总（`observeTasks` / `retainedTaskSourcePaths`）：~L320–465
- 首页文件导入与常规转换（`importUris` / `startConversion`）：~L470–855 & L2090+
- 历史记录管理、**A3 失败重试** 与 **A1 产物继续处理**（`retryFailedTask` / `continueTaskTo*` / `deleteHistoryTask`）：~L857–1010
- 二级工作台会话、配方与参数变更（`openToolWorkspace` / `openRecipe` / `appendToolUris`）：~L1084–2090

### B. `ui/home/HomeScreen.kt`（三 Tab 容器与弹窗装配）
- 主脚手架、手机/折叠屏/平板自适应切换、`HomeTabListContent` 调用点：~L144–960
- 底部配置表、重命名弹窗、OCR 预览弹窗、前后对比弹窗、**A1 继续处理弹窗**：~L1220–1410
- `HomeTabListContent`（活跃任务、筛选/多选批处理栏、历史列表）：~L1425–1717
- `EmptyRecentStateCard`、`SectionHeader`、`HomeHistoryFilterPanel`、`HomeHistoryBatchActionBar`：~L1720–2514

### C. `ui/components/GlassSurface.kt`（光学材质、基础卡片与导航控件）
- `OmniCard`、`DomainIconBadge`（全站无框 `I2` 单线着色器）、`OmniPrimaryButton`：前段（~L1–280）
- `LiquidGlassCapsuleSelector`、`LiquidGlassSwitch`、`GlassIconButton`：中段
- `FloatingLiquidGlassTopBar`、`FloatingGlassNavBar`、`OmniSheetDragHandle`：后段

### D. `ui/tools/ToolWorkspaceScreen.kt` & `ui/tools/ToolsScreen.kt`
- `ToolWorkspaceScreen.kt`：`ToolWorkspaceId.icon()`（全部 37 项均映射 `OmniBrandIcons`）与 `domainCategory()`（~L120–205）；`ToolWorkspaceContent` 主工作台布局与各专项参数面板路由（~L210–1950）
- `ToolsScreen.kt`：`ToolsTabContent`（提升态 3 分页 `格式｜专项｜流程`、大字无副标题画报卡 + 右上淡化大水印、2B 预设置顶与右下 `● 预设`、加厚格式速览与新建流程行）

---

## 6. 独立小组件文件（遵循新功能独立建文件原则）
- `ui/components/OmniBrandIcons.kt`：全站 37 枚 `I2` 建筑单线图标 + `T1` 底栏四宫格双态图标 + 加粗圆润无框操作矢量（`ActionChevronRight`/`ActionChevronLeft`/`ActionChevronDown`/`ActionChevronUp`/`ActionArrowForward`/`ActionArrowUp`/`ActionArrowDown`/`ActionClose`/`ActionPlus`）与流程域/节点图标映射
- `ui/components/OmniUiIcons.kt`：`v1.3.0` 50 枚手绘圆润无框通用 UI 矢量（含底栏 `HomeFilled`/`SettingsFilled` 实心选中态与 `Info` 图标，彻底移除 `material-icons-extended`）
- `ui/components/FileInspectionDialog.kt`：`v1.3.0` 同心超椭圆 5 语言文件体检详情弹窗（含一键复制摘要）
- `ui/theme/ConversionErrorFormatter.kt`：`v1.3.0` 5 语种错误码本地化映射引擎（零跨语言简体中文泄漏）
- `ui/theme/OmniStrings.kt` & `OmniStrings{ZhCn,ZhTw,En,Ko,Ja}.kt`：11 组 `@Immutable` 字符串类定义与 5 语种无损拆分模块（共享单例缓存）
- `ui/components/ContinueProcessingSheet.kt`：`A1` 历史产物一键继续处理底抽屉（格式路由表 + 兼容流程直达）
- `ui/components/QuickShareOverlaySheet.kt`：`v1.1.0` 外部分享极速快转轻浮层（智能置顶目标格 + 兼容一键配方/流程直达 + 无缝切高级配置）
- `ui/components/PipelineSheets.kt`：`v1.2.0` 「流程」2 列画报卡、2 卡全屏二级 `PipelineRunnerScreen` / `PipelineEditorScreen`、0 胶囊分组细线 `AddPipelineStepSheet` 与按需 `StepConfigBottomSheet`
- `ui/components/OfflineBackupSheet.kt`：`v1.2.0` 离线换机备份导出底抽屉与加密恢复密码弹窗
- `ui/components/TaskRecordCard.kt`：历史卡片（`A1` 继续处理 + `A2` 体积防截断 + `A3` 失败重试 + 多选/对比/OCR 预览）
- `ui/components/HeroImportCard.kt`：首页导入主卡 + `4C` 四枚主题迷你票签
- `ui/components/StampTileComponents.kt`：4 套邮票/明信片可换肤单选方格
- `ui/components/OmniSlider.kt` & `OmniRangeSlider.kt`：6 套皮肤磁吸咔哒滑块与双端裁剪滑块
- `ui/components/FormatGridComponents.kt`：`1B` 活版格式矩阵与等宽目标格
- `ui/components/AboutScreen.kt`：二级「关于」页面（满铺 V8 图标、版本号/GPL-3.0 徽标、极简简介、「项目」与外链「检查更新」入口，0 联网权限）
- `ui/components/SettingsAndStorageSheet.kt`：设置页 4 组聚合卡（语言/主题/4×4 撞色/材质/圆角/卡片与滑块皮肤/存储统计/关于入口）
- `ui/components/BeforeAfterCompareDialog.kt`：120Hz 图片转换前后对比弹窗
- `ui/components/AdaptiveLayout.kt`：折叠屏/平板断点判定、侧栏导航轨与空态占位
- `ui/components/RouteBWorkspacePanels.kt` / `RouteCWorkspacePanels.kt` / `Track1WorkspacePanels.kt` / `V110ToolOptionPanels.kt`：各路线专项工作台交互画布与参数面板（含 v1.1.0 目标 KB 压缩、长图分页 A4 PDF 与视频旋转/裁切面板）
