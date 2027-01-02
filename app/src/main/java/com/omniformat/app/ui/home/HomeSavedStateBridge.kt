package com.omniformat.app.ui.home

import androidx.lifecycle.SavedStateHandle
import com.omniformat.app.domain.model.A4LayoutMode
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.FileFormat
import com.omniformat.app.domain.model.ImageGridMode
import com.omniformat.app.domain.model.OcrScript
import com.omniformat.app.domain.model.OmniTab
import com.omniformat.app.domain.model.PdfPageNumberFormat
import com.omniformat.app.domain.model.PdfPageNumberPosition
import com.omniformat.app.domain.model.PipelineStepKind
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
    internal const val KEY_SECONDARY_ROUTE_KIND = "omni_secondary_route_kind"
    internal const val KEY_PIPELINE_RUNNER_ID = "omni_pipeline_runner_id"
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
    private const val MAX_PIPELINE_ID_LENGTH = 128

    private const val ROUTE_ABOUT = "ABOUT"
    private const val ROUTE_APPEARANCE = "APPEARANCE"
    private const val ROUTE_LICENSES = "LICENSES"
    private const val ROUTE_PIPELINE_RUNNER = "PIPELINE_RUNNER"

    internal val ALLOWED_KEYS: Set<String> = setOf(
        KEY_SELECTED_TAB,
        KEY_ACTIVE_TOOL_WORKSPACE,
        KEY_SECONDARY_ROUTE_KIND,
        KEY_PIPELINE_RUNNER_ID,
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
        val ws = state.workspace
        handle[KEY_SELECTED_TAB] = state.selectedTab.name
        val tool = ws.activeToolWorkspace
        if (tool != null) {
            handle[KEY_ACTIVE_TOOL_WORKSPACE] = tool.name
        } else {
            handle.remove<String>(KEY_ACTIVE_TOOL_WORKSPACE)
        }
        val restorableRoute = state.secondaryRoutes.lastOrNull { route ->
            route is OmniRoute.About ||
                route is OmniRoute.Appearance ||
                route is OmniRoute.Licenses ||
                route is OmniRoute.PipelineRunner
        }
        when (restorableRoute) {
            OmniRoute.About -> {
                handle[KEY_SECONDARY_ROUTE_KIND] = ROUTE_ABOUT
                handle.remove<String>(KEY_PIPELINE_RUNNER_ID)
            }
            OmniRoute.Appearance -> {
                handle[KEY_SECONDARY_ROUTE_KIND] = ROUTE_APPEARANCE
                handle.remove<String>(KEY_PIPELINE_RUNNER_ID)
            }
            OmniRoute.Licenses -> {
                handle[KEY_SECONDARY_ROUTE_KIND] = ROUTE_LICENSES
                handle.remove<String>(KEY_PIPELINE_RUNNER_ID)
            }
            is OmniRoute.PipelineRunner -> {
                val safeId = restorableRoute.pipelineId.trim().take(MAX_PIPELINE_ID_LENGTH)
                if (safeId.isNotEmpty()) {
                    handle[KEY_SECONDARY_ROUTE_KIND] = ROUTE_PIPELINE_RUNNER
                    handle[KEY_PIPELINE_RUNNER_ID] = safeId
                } else {
                    handle.remove<String>(KEY_SECONDARY_ROUTE_KIND)
                    handle.remove<String>(KEY_PIPELINE_RUNNER_ID)
                }
            }
            else -> {
                handle.remove<String>(KEY_SECONDARY_ROUTE_KIND)
                handle.remove<String>(KEY_PIPELINE_RUNNER_ID)
            }
        }
        handle[KEY_SELECTED_QUALITY] = state.quickImport.selectedQuality.name
        handle[KEY_TOOL_SELECTED_QUALITY] = ws.toolSelectedQuality.name
        handle[KEY_TOOL_PDF_SPLIT_BY_CHUNKS] = ws.toolPdfSplitByChunks
        handle[KEY_TOOL_PDF_SPLIT_RANGE] = ws.toolPdfSplitRange.take(MAX_SPLIT_RANGE_LENGTH)
        handle[KEY_TOOL_PDF_PAGE_NUMBER_FORMAT] = ws.toolPdfPageNumberFormat.name
        handle[KEY_TOOL_PDF_PAGE_NUMBER_POSITION] = ws.toolPdfPageNumberPosition.name
        handle[KEY_TOOL_PDF_PAGE_NUMBER_SKIP_FIRST] = ws.toolPdfPageNumberSkipFirst
        handle[KEY_TOOL_IMAGE_GRID_MODE] = ws.toolImageGridMode.name
        handle[KEY_TOOL_OCR_SCRIPT] = ws.toolOcrScript.name
        handle[KEY_TOOL_SCAN_ENHANCE_MODE] = ws.toolScanEnhanceMode.name
        handle[KEY_TOOL_A4_LAYOUT_MODE] = ws.toolA4LayoutMode.name
    }

    fun restore(handle: SavedStateHandle, baseState: HomeUiState): HomeUiState {
        val baseWs = baseState.workspace
        val selectedTab = readEnum(handle, KEY_SELECTED_TAB, OmniTab.entries, baseState.selectedTab)
        val rawWorkspace = readNullableEnum(handle, KEY_ACTIVE_TOOL_WORKSPACE, ToolWorkspaceId.entries)
        val restoredWorkspace = if (!AppDistribution.hasOfflineOcr &&
            rawWorkspace == ToolWorkspaceId.WORKFLOW_OCR
        ) {
            null
        } else {
            rawWorkspace
        }
        val selectedQuality = readEnum(
            handle,
            KEY_SELECTED_QUALITY,
            QualityPreset.entries,
            baseState.quickImport.selectedQuality
        )
        val toolSelectedQuality = readEnum(
            handle,
            KEY_TOOL_SELECTED_QUALITY,
            QualityPreset.entries,
            baseWs.toolSelectedQuality
        )
        val splitByChunks = readBoolean(handle, KEY_TOOL_PDF_SPLIT_BY_CHUNKS, baseWs.toolPdfSplitByChunks)
        val splitRange = readString(handle, KEY_TOOL_PDF_SPLIT_RANGE, baseWs.toolPdfSplitRange)
            .take(MAX_SPLIT_RANGE_LENGTH)
        val pageNumFormat = readEnum(
            handle,
            KEY_TOOL_PDF_PAGE_NUMBER_FORMAT,
            PdfPageNumberFormat.entries,
            baseWs.toolPdfPageNumberFormat
        )
        val pageNumPosition = readEnum(
            handle,
            KEY_TOOL_PDF_PAGE_NUMBER_POSITION,
            PdfPageNumberPosition.entries,
            baseWs.toolPdfPageNumberPosition
        )
        val pageNumSkipFirst = readBoolean(
            handle,
            KEY_TOOL_PDF_PAGE_NUMBER_SKIP_FIRST,
            baseWs.toolPdfPageNumberSkipFirst
        )
        val imageGridMode = readEnum(
            handle,
            KEY_TOOL_IMAGE_GRID_MODE,
            ImageGridMode.entries,
            baseWs.toolImageGridMode
        )
        val ocrScript = readEnum(handle, KEY_TOOL_OCR_SCRIPT, OcrScript.entries, baseWs.toolOcrScript)
        val scanEnhanceMode = readEnum(
            handle,
            KEY_TOOL_SCAN_ENHANCE_MODE,
            ScanEnhanceMode.entries,
            baseWs.toolScanEnhanceMode
        )
        val a4LayoutMode = readEnum(handle, KEY_TOOL_A4_LAYOUT_MODE, A4LayoutMode.entries, baseWs.toolA4LayoutMode)

        val restoredTargets = restoredWorkspace?.spec()?.resolveTargets(emptyList()) ?: baseWs.toolAvailableTargets
        val restoredSelectedTarget = if (restoredWorkspace != null) {
            val specDefault = restoredWorkspace.spec().defaultTarget?.takeIf { it in restoredTargets }
                ?: restoredTargets.firstOrNull()
            if (restoredWorkspace == ToolWorkspaceId.WORKFLOW_PDF_SPLIT && splitByChunks) {
                FileFormat.ZIP.takeIf { it in restoredTargets } ?: specDefault
            } else {
                specDefault
            }
        } else {
            baseWs.toolSelectedTarget
        }

        val restoredImageEditOptions = if (restoredWorkspace == ToolWorkspaceId.WORKFLOW_STRIP_EXIF) {
            baseWs.toolImageEditOptions.copy(stripExif = true)
        } else {
            baseWs.toolImageEditOptions
        }

        val rawRouteKind = readString(handle, KEY_SECONDARY_ROUTE_KIND, "")
        val rawPipelineId = readString(handle, KEY_PIPELINE_RUNNER_ID, "").trim().take(MAX_PIPELINE_ID_LENGTH)
        var restoredActivePipeline = baseState.pipeline.activePipelineForRun
        val restoredSecondaryRoute: OmniRoute? = when (rawRouteKind) {
            ROUTE_ABOUT -> OmniRoute.About
            ROUTE_APPEARANCE -> OmniRoute.Appearance
            ROUTE_LICENSES -> OmniRoute.Licenses
            ROUTE_PIPELINE_RUNNER -> if (rawPipelineId.isNotEmpty()) {
                val matched = baseState.pipeline.pipelines.find { it.id == rawPipelineId }
                val isBlockedOcr = !AppDistribution.hasOfflineOcr &&
                    matched?.steps?.any { it.kind == PipelineStepKind.OFFLINE_OCR } == true
                if (isBlockedOcr) {
                    null
                } else {
                    if (matched != null) {
                        restoredActivePipeline = matched
                    }
                    OmniRoute.PipelineRunner(rawPipelineId)
                }
            } else {
                null
            }
            else -> null
        }

        val effectiveWorkspace = restoredWorkspace ?: baseWs.activeToolWorkspace
        val baseRoutes = baseState.secondaryRoutes.filterNot { it is OmniRoute.ToolWorkspace }
        val routesWithWorkspace = if (effectiveWorkspace != null) {
            OmniBackStack.push(baseRoutes, OmniRoute.ToolWorkspace(effectiveWorkspace))
        } else {
            baseRoutes
        }
        val restoredRoutes = if (restoredSecondaryRoute != null) {
            OmniBackStack.push(routesWithWorkspace, restoredSecondaryRoute)
        } else {
            routesWithWorkspace
        }

        return baseState.copy(
            selectedTab = selectedTab,
            secondaryRoutes = restoredRoutes,
            pipeline = if (restoredActivePipeline !== baseState.pipeline.activePipelineForRun) {
                baseState.pipeline.copy(activePipelineForRun = restoredActivePipeline)
            } else {
                baseState.pipeline
            },
            quickImport = baseState.quickImport.copy(
                selectedQuality = selectedQuality
            ),
            workspace = baseWs.copy(
                activeToolWorkspace = effectiveWorkspace,
                toolAvailableTargets = restoredTargets,
                toolSelectedTarget = restoredSelectedTarget,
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
