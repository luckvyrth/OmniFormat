package com.omniformat.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.omniformat.app.data.engine.FileInspectionField
import com.omniformat.app.data.engine.FileInspectionReport
import com.omniformat.app.data.io.UriCacheRepository
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import com.omniformat.app.ui.theme.OmniStrings
import com.omniformat.app.ui.theme.domainAccentFor
import com.omniformat.app.ui.theme.stringsForLanguage
import kotlinx.coroutines.delay

@Immutable
internal data class InspectionDialogCopy(
    val title: String,
    val emptyFields: String,
    val copySummary: String,
    val copied: String,
    val close: String,
    val formatLabel: String,
    val fileSizeLabel: String
)

internal fun resolveInspectionAppLanguage(strings: OmniStrings): AppLanguage =
    AppLanguage.entries.firstOrNull { stringsForLanguage(it) === strings } ?: AppLanguage.ZH_CN

internal fun inspectionDialogCopy(language: AppLanguage): InspectionDialogCopy = when (language) {
    AppLanguage.ZH_CN -> InspectionDialogCopy(
        title = "文件体检详情",
        emptyFields = "暂无可读取的扩展技术参数",
        copySummary = "复制摘要",
        copied = "已复制",
        close = "关闭",
        formatLabel = "格式",
        fileSizeLabel = "文件大小"
    )
    AppLanguage.ZH_TW -> InspectionDialogCopy(
        title = "檔案健檢詳情",
        emptyFields = "暫無可讀取的擴充技術參數",
        copySummary = "複製摘要",
        copied = "已複製",
        close = "關閉",
        formatLabel = "格式",
        fileSizeLabel = "檔案大小"
    )
    AppLanguage.EN -> InspectionDialogCopy(
        title = "File Inspection",
        emptyFields = "No extended technical metadata available",
        copySummary = "Copy Summary",
        copied = "Copied",
        close = "Close",
        formatLabel = "Format",
        fileSizeLabel = "File Size"
    )
    AppLanguage.KO -> InspectionDialogCopy(
        title = "파일 상세 진단",
        emptyFields = "읽을 수 있는 확장 기술 정보가 없습니다",
        copySummary = "요약 복사",
        copied = "복사됨",
        close = "닫기",
        formatLabel = "형식",
        fileSizeLabel = "파일 크기"
    )
    AppLanguage.JA -> InspectionDialogCopy(
        title = "ファイル詳細診断",
        emptyFields = "読み取れる拡張技術情報はありません",
        copySummary = "概要をコピー",
        copied = "コピー済み",
        close = "閉じる",
        formatLabel = "形式",
        fileSizeLabel = "ファイルサイズ"
    )
}

/**
 * Built-in 5-language mapping for [FileInspectionField.labelKey] without mutating `OmniStrings*.kt`.
 */
fun inspectionFieldLabel(labelKey: String, language: AppLanguage): String = when (language) {
    AppLanguage.ZH_CN -> when (labelKey) {
        "resolution" -> "分辨率"
        "orientation" -> "EXIF 方向"
        "camera" -> "相机型号"
        "capture_time" -> "拍摄时间"
        "gps" -> "GPS 位置"
        "pages" -> "总页数"
        "page_size" -> "首页尺寸"
        "encrypted" -> "是否加密"
        "author" -> "作者"
        "title" -> "标题"
        "creator" -> "创建工具"
        "producer" -> "生成程序"
        "duration" -> "时长"
        "bitrate" -> "总码率"
        "video_codec" -> "视频编码"
        "frame_rate" -> "帧率"
        "audio_codec" -> "音频编码"
        "sample_rate" -> "采样率"
        "channels" -> "声道"
        "embedded_media" -> "内嵌媒体"
        "sheet_count" -> "工作表数"
        "slide_count" -> "幻灯片数"
        "words" -> "字数"
        "entry_count" -> "条目数"
        "uncompressed_size" -> "压缩前大小"
        "encrypted_entries" -> "加密条目"
        "font_format" -> "字体格式"
        "sfnt_tables" -> "表数量"
        "file_size" -> "文件大小"
        "security_warning" -> "安全拦截"
        else -> fallbackFieldLabel(labelKey)
    }
    AppLanguage.ZH_TW -> when (labelKey) {
        "resolution" -> "解析度"
        "orientation" -> "EXIF 方向"
        "camera" -> "相機型號"
        "capture_time" -> "拍攝時間"
        "gps" -> "GPS 位置"
        "pages" -> "總頁數"
        "page_size" -> "首頁尺寸"
        "encrypted" -> "是否加密"
        "author" -> "作者"
        "title" -> "標題"
        "creator" -> "建立工具"
        "producer" -> "產生程式"
        "duration" -> "時長"
        "bitrate" -> "總位元率"
        "video_codec" -> "視訊編碼"
        "frame_rate" -> "影格率"
        "audio_codec" -> "音訊編碼"
        "sample_rate" -> "取樣率"
        "channels" -> "聲道"
        "embedded_media" -> "內嵌媒體"
        "sheet_count" -> "工作表數"
        "slide_count" -> "投影片數"
        "words" -> "字數"
        "entry_count" -> "項目數"
        "uncompressed_size" -> "壓縮前大小"
        "encrypted_entries" -> "加密項目"
        "font_format" -> "字型格式"
        "sfnt_tables" -> "資料表數"
        "file_size" -> "檔案大小"
        "security_warning" -> "安全攔截"
        else -> fallbackFieldLabel(labelKey)
    }
    AppLanguage.EN -> when (labelKey) {
        "resolution" -> "Resolution"
        "orientation" -> "EXIF Orientation"
        "camera" -> "Camera Model"
        "capture_time" -> "Captured"
        "gps" -> "GPS Location"
        "pages" -> "Pages"
        "page_size" -> "First Page Size"
        "encrypted" -> "Encrypted"
        "author" -> "Author"
        "title" -> "Title"
        "creator" -> "Creator Tool"
        "producer" -> "Producer"
        "duration" -> "Duration"
        "bitrate" -> "Bitrate"
        "video_codec" -> "Video Codec"
        "frame_rate" -> "Frame Rate"
        "audio_codec" -> "Audio Codec"
        "sample_rate" -> "Sample Rate"
        "channels" -> "Channels"
        "embedded_media" -> "Embedded Media"
        "sheet_count" -> "Worksheets"
        "slide_count" -> "Slides"
        "words" -> "Words"
        "entry_count" -> "Entries"
        "uncompressed_size" -> "Uncompressed Size"
        "encrypted_entries" -> "Encrypted Entries"
        "font_format" -> "Font Format"
        "sfnt_tables" -> "SFNT Tables"
        "file_size" -> "File Size"
        "security_warning" -> "Security Alert"
        else -> fallbackFieldLabel(labelKey)
    }
    AppLanguage.KO -> when (labelKey) {
        "resolution" -> "해상도"
        "orientation" -> "EXIF 방향"
        "camera" -> "카메라 모델"
        "capture_time" -> "촬영 시간"
        "gps" -> "GPS 위치"
        "pages" -> "총 페이지"
        "page_size" -> "첫 페이지 크기"
        "encrypted" -> "암호화 여부"
        "author" -> "작성자"
        "title" -> "제목"
        "creator" -> "제작 도구"
        "producer" -> "생성기"
        "duration" -> "재생 시간"
        "bitrate" -> "전체 비트레이트"
        "video_codec" -> "비디오 코덱"
        "frame_rate" -> "프레임레이트"
        "audio_codec" -> "오디오 코덱"
        "sample_rate" -> "샘플레이트"
        "channels" -> "채널"
        "embedded_media" -> "포함된 미디어"
        "sheet_count" -> "시트 수"
        "slide_count" -> "슬라이드 수"
        "words" -> "단어 수"
        "entry_count" -> "항목 수"
        "uncompressed_size" -> "압축 해제 크기"
        "encrypted_entries" -> "암호화 항목"
        "font_format" -> "글꼴 형식"
        "sfnt_tables" -> "테이블 수"
        "file_size" -> "파일 크기"
        "security_warning" -> "보안 차단"
        else -> fallbackFieldLabel(labelKey)
    }
    AppLanguage.JA -> when (labelKey) {
        "resolution" -> "解像度"
        "orientation" -> "EXIF 向き"
        "camera" -> "カメラ機種"
        "capture_time" -> "撮影日時"
        "gps" -> "GPS 位置情報"
        "pages" -> "総ページ数"
        "page_size" -> "先頭ページ寸法"
        "encrypted" -> "暗号化"
        "author" -> "作成者"
        "title" -> "タイトル"
        "creator" -> "作成ツール"
        "producer" -> "生成ソフト"
        "duration" -> "再生時間"
        "bitrate" -> "ビットレート"
        "video_codec" -> "映像コーデック"
        "frame_rate" -> "フレームレート"
        "audio_codec" -> "音声コーデック"
        "sample_rate" -> "サンプルレート"
        "channels" -> "チャンネル"
        "embedded_media" -> "埋め込みメディア"
        "sheet_count" -> "シート数"
        "slide_count" -> "スライド数"
        "words" -> "単語数"
        "entry_count" -> "エントリ数"
        "uncompressed_size" -> "展開後サイズ"
        "encrypted_entries" -> "暗号化エントリ"
        "font_format" -> "フォント形式"
        "sfnt_tables" -> "テーブル数"
        "file_size" -> "ファイルサイズ"
        "security_warning" -> "セキュリティ遮断"
        else -> fallbackFieldLabel(labelKey)
    }
}

fun inspectionFieldValue(field: FileInspectionField, language: AppLanguage): String {
    val raw = field.value
    if (raw.startsWith("Blocked unsafe ")) {
        val part = raw.removePrefix("Blocked unsafe ").trim()
        if (part.isNotEmpty()) {
            return when (language) {
                AppLanguage.ZH_CN -> "已拦截不安全的 $part"
                AppLanguage.ZH_TW -> "已攔截不安全的 $part"
                AppLanguage.EN -> "Blocked unsafe $part"
                AppLanguage.KO -> "안전하지 않은 $part 차단됨"
                AppLanguage.JA -> "安全でない $part を遮断"
            }
        }
    }
    return when (language) {
        AppLanguage.ZH_CN -> when (raw) {
            "Yes" -> "是"
            "No" -> "否"
            "Present" -> "有"
            "None" -> "无"
            "Normal (0°)" -> "正常 (0°)"
            "90° CW" -> "顺时针 90°"
            "180°" -> "180°"
            "270° CW" -> "顺时针 270°"
            "Flip H" -> "水平翻转"
            "Flip V" -> "垂直翻转"
            "Transpose" -> "转置"
            "Transverse" -> "反转置"
            "1 ch (Mono)" -> "1 声道 (单声道)"
            "2 ch (Stereo)" -> "2 声道 (立体声)"
            else -> raw
        }
        AppLanguage.ZH_TW -> when (raw) {
            "Yes" -> "是"
            "No" -> "否"
            "Present" -> "有"
            "None" -> "無"
            "Normal (0°)" -> "正常 (0°)"
            "90° CW" -> "順時針 90°"
            "180°" -> "180°"
            "270° CW" -> "順時針 270°"
            "Flip H" -> "水平翻轉"
            "Flip V" -> "垂直翻轉"
            "Transpose" -> "轉置"
            "Transverse" -> "反轉置"
            "1 ch (Mono)" -> "1 聲道 (單聲道)"
            "2 ch (Stereo)" -> "2 聲道 (立體聲)"
            else -> raw
        }
        AppLanguage.EN -> raw
        AppLanguage.KO -> when (raw) {
            "Yes" -> "예"
            "No" -> "아니요"
            "Present" -> "있음"
            "None" -> "없음"
            "Normal (0°)" -> "정상 (0°)"
            "90° CW" -> "시계 방향 90°"
            "180°" -> "180°"
            "270° CW" -> "시계 방향 270°"
            "Flip H" -> "좌우 반전"
            "Flip V" -> "상하 반전"
            "Transpose" -> "전치"
            "Transverse" -> "역전치"
            "1 ch (Mono)" -> "1채널 (모노)"
            "2 ch (Stereo)" -> "2채널 (스테레오)"
            else -> raw
        }
        AppLanguage.JA -> when (raw) {
            "Yes" -> "あり"
            "No" -> "なし"
            "Present" -> "あり"
            "None" -> "なし"
            "Normal (0°)" -> "標準 (0°)"
            "90° CW" -> "時計回り 90°"
            "180°" -> "180°"
            "270° CW" -> "時計回り 270°"
            "Flip H" -> "左右反転"
            "Flip V" -> "上下反転"
            "Transpose" -> "転置"
            "Transverse" -> "逆転置"
            "1 ch (Mono)" -> "1 ch (モノラル)"
            "2 ch (Stereo)" -> "2 ch (ステレオ)"
            else -> raw
        }
    }
}

private fun fallbackFieldLabel(labelKey: String): String =
    labelKey.split('_').filter { it.isNotBlank() }
        .joinToString(" ") { part -> part.replaceFirstChar { it.uppercaseChar() } }
        .ifBlank { labelKey }

fun formatInspectionSummary(report: FileInspectionReport, language: AppLanguage): String {
    val copy = inspectionDialogCopy(language)
    val lines = ArrayList<String>(report.fields.size + 3)
    lines += report.fileName
    lines += "${copy.formatLabel}: ${report.format.label}"
    lines += "${copy.fileSizeLabel}: ${UriCacheRepository.formatBytes(report.fileSizeBytes)}"
    for (field in report.fields) {
        lines += "${inspectionFieldLabel(field.labelKey, language)}: ${inspectionFieldValue(field, language)}"
    }
    return lines.joinToString("\n")
}

/**
 * Clean concentric-squircle inspection report dialog displaying file header,
 * tabular technical fields, and one-click summary copy.
 * Strictly uses [OmniBrandIcons] (zero Material icon imports) and introduces
 * zero third hues in Duotone theme mode.
 */
@Composable
fun FileInspectionDialog(
    report: FileInspectionReport,
    onDismiss: () -> Unit,
    onCopySummary: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val language = remember(strings) { resolveInspectionAppLanguage(strings) }
    val copy = remember(language) { inspectionDialogCopy(language) }
    val summaryText = remember(report, language) { formatInspectionSummary(report, language) }

    var copied by remember(report) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2000L)
            copied = false
        }
    }

    val outerShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp.coerceAtLeast(18f))
    }
    val innerShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.65f, minDp = 10f, maxDp = 18f))
    }
    val buttonShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.56f, minDp = 8f, maxDp = 16f))
    }
    val iconTileShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.52f, minDp = 9f, maxDp = 14f))
    }

    val accentColor = if (omniColors.isDuotoneTheme) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.primary
    }
    val badgeBg = if (omniColors.isDuotoneTheme) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        domainAccentFor(report.format.category, omniColors.isDark).container
    }
    val badgeFg = if (omniColors.isDuotoneTheme) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        domainAccentFor(report.format.category, omniColors.isDark).content
    }
    val badgeBorder = if (omniColors.isDuotoneTheme) {
        omniColors.hairlineDivider
    } else {
        domainAccentFor(report.format.category, omniColors.isDark).border
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = outerShape,
            color = omniColors.sheetCardBackground,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(0.85.dp, omniColors.sheetBorderTop),
            tonalElevation = 0.dp,
            shadowElevation = 12.dp,
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header with category icon badge, file name, format/size meta, and close button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(iconTileShape)
                            .background(badgeBg)
                            .border(0.7.dp, badgeBorder, iconTileShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = OmniBrandIcons.forCategory(report.format.category),
                            contentDescription = report.format.label,
                            tint = badgeFg,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = copy.title,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                        Text(
                            text = report.fileName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${report.format.label} · ${UriCacheRepository.formatBytes(report.fileSizeBytes)}",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = OmniBrandIcons.ActionClose,
                            contentDescription = copy.close,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Hairline-divided key-value technical fields container
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .clip(innerShape)
                        .background(omniColors.cardBackground)
                        .border(0.65.dp, omniColors.hairlineDivider, innerShape)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    if (report.fields.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = copy.emptyFields,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    } else {
                        report.fields.forEachIndexed { idx, field ->
                            val isWarning = field.labelKey == "security_warning"
                            val valueColor = when {
                                isWarning && omniColors.isDuotoneTheme -> accentColor
                                isWarning -> omniColors.warning
                                else -> MaterialTheme.colorScheme.onSurface
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = inspectionFieldLabel(field.labelKey, language),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(0.42f)
                                )
                                Text(
                                    text = inspectionFieldValue(field, language),
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontFeatureSettings = "tnum"
                                    ),
                                    fontWeight = if (isWarning) FontWeight.SemiBold else FontWeight.Medium,
                                    color = valueColor,
                                    textAlign = TextAlign.End,
                                    modifier = Modifier.weight(0.58f)
                                )
                            }
                            if (idx < report.fields.lastIndex) {
                                HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = omniColors.hairlineDivider
                                )
                            }
                        }
                    }
                }

                // Equal-width concentric squircle action buttons (zero variable-width pills)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val copyInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .liquidPressScale(copyInteraction, pressedScaleX = 0.96f, pressedScaleY = 0.96f)
                            .clip(buttonShape)
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .border(
                                width = if (omniColors.isDuotoneTheme) 0.9.dp else 0.7.dp,
                                color = if (omniColors.isDuotoneTheme) accentColor else omniColors.hairlineDivider,
                                shape = buttonShape
                            )
                            .clickable(
                                interactionSource = copyInteraction,
                                indication = null
                            ) {
                                val wrote = runCatching {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        ?: return@runCatching false
                                    cm.setPrimaryClip(ClipData.newPlainText(report.fileName, summaryText))
                                    true
                                }.getOrDefault(false)
                                if (wrote) {
                                    copied = true
                                }
                                onCopySummary?.invoke(summaryText)
                            }
                            .padding(vertical = 11.dp, horizontal = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = if (copied) OmniUiIcons.Check else OmniUiIcons.ContentCopy,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (copied) copy.copied else copy.copySummary,
                                style = MaterialTheme.typography.labelLarge,
                                color = accentColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    val closeInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .liquidPressScale(closeInteraction, pressedScaleX = 0.96f, pressedScaleY = 0.96f)
                            .clip(buttonShape)
                            .background(omniColors.secondaryCardBackground)
                            .border(0.65.dp, omniColors.hairlineDivider, buttonShape)
                            .clickable(
                                interactionSource = closeInteraction,
                                indication = null,
                                onClick = onDismiss
                            )
                            .padding(vertical = 11.dp, horizontal = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = copy.close,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
