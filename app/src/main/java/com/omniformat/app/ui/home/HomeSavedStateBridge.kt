package com.omniformat.app.ui.home

import androidx.lifecycle.SavedStateHandle
import com.omniformat.app.domain.model.A4LayoutMode
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageGridMode
import com.omniformat.app.domain.model.OcrScript
import com.omniformat.app.domain.model.OmniTab
import com.omniformat.app.domain.model.PdfPageNumberFormat
import com.omniformat.app.domain.model.PdfPageNumberPosition
import com.omniformat.app.domain.model.QualityPreset
import com.omniformat.app.domain.model.ScanEnhanceMode
import com.omniformat.app.domain.model.ToolWorkspaceId
import com.omniformat.app.domain.model.spec

/**
 * Pure bridge persisting ONLY non-sensitive navigation and form options in [SavedStateHandle].
 *
 * Security invariant: passwords (`homeArchivePassword`, `toolArchivePassword`), staged/backup
 * file paths (`pendingBackupRestorePath`, `toolPdfSignImagePath`, `sourcePaths`, `cachedPath`),
 * and any user file contents are NEVER written to [SavedStateHandle].
 */
internal object HomeSavedStateBridge {

    internal const val KEY_SELECTED_TAB = "omni_selected_tab"
    internal const val KEY_ACTIVE_TOOL_WORKSPACE = "omni_active_tool_workspace"
    internal const val KEY_SELECTED_QUALITY = "omni_selected_quality"
    internal const val KEY_TOOL_SELECTED_QUALITY = "omni_tool_selected_quality"
    internal const val KEY_TOOL_PDF_SPLIT_BY_CHUNKS = "omni_tool_pdf_split_by_chunks"
    internal const val KEY_TOOL_PDF_SPLIT_RANGE = "omni_tool_pdf_split_range"
    internal const val KEY_TOOL_PDF_PAGE_NUMBER_FORMAT = "omni_tool_pdf_page_number_format"
    internal const val KEY_TOOL_PDF_PAGE_NUMBER_POSITION = "omni_tool_pdf_page_number_position"
    internal const val KEY_TOOL_PDF_PAGE_NUMBER_SKIP_FIRST = "omni_tool_pdf_page_number_skip_first"
    internal const val KEY_TOOL_IMAGE_GRID_MODE = "omni_tool_image_grid_mode"
    internal const val KEY_TOOL_OCR_SCRIPT = "omni_tool_ocr_script"
    internal const val KEY_TOOL_SCAN_ENHANCE_MODE = "omni_tool_scan_enhance_mode"
    internal const val KEY_TOOL_A4_LAYOUT_MODE = "omni_tool_a4_layout_mode"

    private const val MAX_SPLIT_RANGE_LENGTH = 256

    internal val ALLOWED_KEYS: Set<String> = setOf(
        KEY_SELECTED_TAB,
        KEY_ACTIVE_TOOL_WORKSPACE,
        KEY_SELECTED_QUALITY,
        KEY_TOOL_SELECTED_QUALITY,
        KEY_TOOL_PDF_SPLIT_BY_CHUNKS,
        KEY_TOOL_PDF_SPLIT_RANGE,
        KEY_TOOL_PDF_PAGE_NUMBER_FORMAT,
        KEY_TOOL_PDF_PAGE_NUMBER_POSITION,
        KEY_TOOL_PDF_PAGE_NUMBER_SKIP_FIRST,
        KEY_TOOL_IMAGE_GRID_MODE,
        KEY_TOOL_OCR_SCRIPT,
        KEY_TOOL_SCAN_ENHANCE_MODE,
        KEY_TOOL_A4_LAYOUT_MODE
    )

    fun save(handle: SavedStateHandle, state: HomeUiState) {
        handle[KEY_SELECTED_TAB] = state.selectedTab.name
        val tool = state.activeToolWorkspace
        if (tool != null) {
            handle[KEY_ACTIVE_TOOL_WORKSPACE] = tool.name
        } else {
            handle.remove<String>(KEY_ACTIVE_TOOL_WORKSPACE)
        }
        handle[KEY_SELECTED_QUALITY] = state.selectedQuality.name
        handle[KEY_TOOL_SELECTED_QUALITY] = state.toolSelectedQuality.name
        handle[KEY_TOOL_PDF_SPLIT_BY_CHUNKS] = state.toolPdfSplitByChunks
        handle[KEY_TOOL_PDF_SPLIT_RANGE] = state.toolPdfSplitRange.take(MAX_SPLIT_RANGE_LENGTH)
        handle[KEY_TOOL_PDF_PAGE_NUMBER_FORMAT] = state.toolPdfPageNumberFormat.name
        handle[KEY_TOOL_PDF_PAGE_NUMBER_POSITION] = state.toolPdfPageNumberPosition.name
        handle[KEY_TOOL_PDF_PAGE_NUMBER_SKIP_FIRST] = state.toolPdfPageNumberSkipFirst
        handle[KEY_TOOL_IMAGE_GRID_MODE] = state.toolImageGridMode.name
        handle[KEY_TOOL_OCR_SCRIPT] = state.toolOcrScript.name
        handle[KEY_TOOL_SCAN_ENHANCE_MODE] = state.toolScanEnhanceMode.name
        handle[KEY_TOOL_A4_LAYOUT_MODE] = state.toolA4LayoutMode.name
    }

    fun restore(handle: SavedStateHandle, baseState: HomeUiState): HomeUiState {
        val selectedTab = readEnum(handle, KEY_SELECTED_TAB, OmniTab.entries, baseState.selectedTab)
        val restoredWorkspace = readNullableEnum(handle, KEY_ACTIVE_TOOL_WORKSPACE, ToolWorkspaceId.entries)
        val selectedQuality = readEnum(handle, KEY_SELECTED_QUALITY, QualityPreset.entries, baseState.selectedQuality)
        val toolSelectedQuality = readEnum(
            handle,
            KEY_TOOL_SELECTED_QUALITY,
            QualityPreset.entries,
            baseState.toolSelectedQuality
        )
        val splitByChunks = readBoolean(handle, KEY_TOOL_PDF_SPLIT_BY_CHUNKS, baseState.toolPdfSplitByChunks)
        val splitRange = readString(handle, KEY_TOOL_PDF_SPLIT_RANGE, baseState.toolPdfSplitRange)
            .take(MAX_SPLIT_RANGE_LENGTH)
        val pageNumFormat = readEnum(
            handle,
            KEY_TOOL_PDF_PAGE_NUMBER_FORMAT,
            PdfPageNumberFormat.entries,
            baseState.toolPdfPageNumberFormat
        )
        val pageNumPosition = readEnum(
            handle,
            KEY_TOOL_PDF_PAGE_NUMBER_POSITION,
            PdfPageNumberPosition.entries,
            baseState.toolPdfPageNumberPosition
        )
        val pageNumSkipFirst = readBoolean(
            handle,
            KEY_TOOL_PDF_PAGE_NUMBER_SKIP_FIRST,
            baseState.toolPdfPageNumberSkipFirst
        )
        val imageGridMode = readEnum(
            handle,
            KEY_TOOL_IMAGE_GRID_MODE,
            ImageGridMode.entries,
            baseState.toolImageGridMode
        )
        val ocrScript = readEnum(handle, KEY_TOOL_OCR_SCRIPT, OcrScript.entries, baseState.toolOcrScript)
        val scanEnhanceMode = readEnum(
            handle,
            KEY_TOOL_SCAN_ENHANCE_MODE,
            ScanEnhanceMode.entries,
            baseState.toolScanEnhanceMode
        )
        val a4LayoutMode = readEnum(handle, KEY_TOOL_A4_LAYOUT_MODE, A4LayoutMode.entries, baseState.toolA4LayoutMode)

        val restoredTargets = restoredWorkspace?.spec()?.resolveTargets(emptyList()) ?: baseState.toolAvailableTargets
        val restoredSelectedTarget = if (restoredWorkspace != null) {
            val specDefault = restoredWorkspace.spec().defaultTarget?.takeIf { it in restoredTargets }
                ?: restoredTargets.firstOrNull()
            if (restoredWorkspace == ToolWorkspaceId.WORKFLOW_PDF_SPLIT && splitByChunks) {
                FileFormat.ZIP.takeIf { it in restoredTargets } ?: specDefault
            } else {
                specDefault
            }
        } else {
            baseState.toolSelectedTarget
        }

        val restoredImageEditOptions = if (restoredWorkspace == ToolWorkspaceId.WORKFLOW_STRIP_EXIF) {
            baseState.toolImageEditOptions.copy(stripExif = true)
        } else {
            baseState.toolImageEditOptions
        }

        return baseState.copy(
            selectedTab = selectedTab,
            activeToolWorkspace = restoredWorkspace ?: baseState.activeToolWorkspace,
            toolAvailableTargets = restoredTargets,
            toolSelectedTarget = restoredSelectedTarget,
            selectedQuality = selectedQuality,
            toolSelectedQuality = toolSelectedQuality,
            toolImageEditOptions = restoredImageEditOptions,
            toolPdfSplitByChunks = splitByChunks,
            toolPdfSplitRange = splitRange,
            toolPdfPageNumberFormat = pageNumFormat,
            toolPdfPageNumberPosition = pageNumPosition,
            toolPdfPageNumberSkipFirst = pageNumSkipFirst,
            toolImageGridMode = imageGridMode,
            toolOcrScript = ocrScript,
            toolScanEnhanceMode = scanEnhanceMode,
            toolA4LayoutMode = a4LayoutMode
        )
    }

    private fun <T : Enum<T>> readEnum(
        handle: SavedStateHandle,
        key: String,
        entries: List<T>,
        fallback: T
    ): T {
        val raw = handle.get<Any?>(key)
        return if (raw is String) entries.firstOrNull { it.name == raw } ?: fallback else fallback
    }

    private fun <T : Enum<T>> readNullableEnum(
        handle: SavedStateHandle,
        key: String,
        entries: List<T>
    ): T? {
        val raw = handle.get<Any?>(key)
        return if (raw is String && raw.isNotBlank()) entries.firstOrNull { it.name == raw } else null
    }

    private fun readBoolean(handle: SavedStateHandle, key: String, fallback: Boolean): Boolean {
        val raw = handle.get<Any?>(key)
        return if (raw is Boolean) raw else fallback
    }

    private fun readString(handle: SavedStateHandle, key: String, fallback: String): String {
        val raw = handle.get<Any?>(key)
        return if (raw is String) raw else fallback
    }
}
