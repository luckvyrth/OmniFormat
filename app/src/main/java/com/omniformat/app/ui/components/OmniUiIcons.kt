package com.omniformat.app.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Handcrafted rounded frameless UI vector icons replacing `material-icons-extended`.
 * Every icon uses a consistent 24dp viewport, `StrokeCap.Round`, `StrokeJoin.Round`,
 * automatic tinting across Light / Dark / ColorStyle / 32 Duotone themes, and
 * RTL `autoMirror = true` on directional & undo glyphs.
 */
object OmniUiIcons {

    private val Ink = SolidColor(Color.Black)

    // ==================== Directional & Undo (autoMirror = true) ====================

    val OpenInNew: ImageVector by lazy {
        icon24("OmniUiOpenInNew", autoMirror = true) {
            strokePath(width = 1.9f) {
                moveTo(13.5f, 5.2f)
                lineTo(18.8f, 5.2f)
                lineTo(18.8f, 10.5f)
                moveTo(18.6f, 5.4f)
                lineTo(10.6f, 13.4f)
                moveTo(10.8f, 6.2f)
                lineTo(7.2f, 6.2f)
                quadTo(5.0f, 6.2f, 5.0f, 8.4f)
                lineTo(5.0f, 16.8f)
                quadTo(5.0f, 19.0f, 7.2f, 19.0f)
                lineTo(15.6f, 19.0f)
                quadTo(17.8f, 19.0f, 17.8f, 16.8f)
                lineTo(17.8f, 13.2f)
            }
        }
    }

    val RotateLeft: ImageVector by lazy {
        icon24("OmniUiRotateLeft", autoMirror = false) {
            strokePath(width = 1.9f) {
                // Counter-clockwise arc from ~11 o'clock around right to bottom-left
                moveTo(8.0f, 6.4f)
                arcTo(6.9f, 6.9f, 0f, isMoreThanHalf = true, isPositiveArc = true, 5.2f, 13.0f)
                // Arrowhead meeting arc origin seamlessly at top-left
                moveTo(7.8f, 3.4f)
                lineTo(8.0f, 6.4f)
                lineTo(11.0f, 6.8f)
            }
        }
    }

    val RotateRight: ImageVector by lazy {
        icon24("OmniUiRotateRight", autoMirror = false) {
            strokePath(width = 1.9f) {
                // Clockwise arc from ~1 o'clock around left to bottom-right
                moveTo(16.0f, 6.4f)
                arcTo(6.9f, 6.9f, 0f, isMoreThanHalf = true, isPositiveArc = false, 18.8f, 13.0f)
                // Arrowhead meeting arc origin seamlessly at top-right
                moveTo(16.2f, 3.4f)
                lineTo(16.0f, 6.4f)
                lineTo(13.0f, 6.8f)
            }
        }
    }

    val Shortcut: ImageVector by lazy {
        icon24("OmniUiShortcut", autoMirror = true) {
            strokePath(width = 1.9f) {
                moveTo(5.0f, 18.5f)
                lineTo(5.0f, 14.4f)
                quadTo(5.0f, 9.6f, 9.8f, 9.6f)
                lineTo(18.6f, 9.6f)
                moveTo(14.4f, 5.4f)
                lineTo(18.8f, 9.6f)
                lineTo(14.4f, 13.8f)
            }
        }
    }

    val Undo: ImageVector by lazy {
        icon24("OmniUiUndo", autoMirror = true) {
            strokePath(width = 1.95f) {
                moveTo(8.4f, 6.2f)
                lineTo(4.6f, 10.0f)
                lineTo(8.4f, 13.8f)
                moveTo(4.8f, 10.0f)
                lineTo(14.2f, 10.0f)
                arcTo(4.8f, 4.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 14.2f, 19.6f)
                lineTo(10.0f, 19.6f)
            }
        }
    }

    // ==================== General Rounded UI Icons ====================

    val AutoAwesome: ImageVector by lazy {
        icon24("OmniUiAutoAwesome") {
            strokePath(width = 1.75f) {
                // Main 4-point sparkle
                moveTo(10.0f, 4.2f)
                quadTo(10.4f, 10.2f, 16.0f, 11.4f)
                quadTo(10.4f, 12.6f, 10.0f, 18.6f)
                quadTo(9.6f, 12.6f, 4.0f, 11.4f)
                quadTo(9.6f, 10.2f, 10.0f, 4.2f)
                close()
            }
            fillPath {
                // Secondary crisp star top-right
                moveTo(17.7f, 4.2f)
                quadTo(17.95f, 6.55f, 20.1f, 6.9f)
                quadTo(17.95f, 7.25f, 17.7f, 9.6f)
                quadTo(17.45f, 7.25f, 15.3f, 6.9f)
                quadTo(17.45f, 6.55f, 17.7f, 4.2f)
                close()
                // Micro sparkle bottom-right
                moveTo(17.4f, 15.4f)
                quadTo(17.6f, 17.1f, 19.2f, 17.3f)
                quadTo(17.6f, 17.5f, 17.4f, 19.2f)
                quadTo(17.2f, 17.5f, 15.6f, 17.3f)
                quadTo(17.2f, 17.1f, 17.4f, 15.4f)
                close()
            }
        }
    }

    val Autorenew: ImageVector by lazy {
        icon24("OmniUiAutorenew") {
            strokePath(width = 1.9f) {
                // Top clockwise arc
                moveTo(5.6f, 10.5f)
                arcTo(6.6f, 6.6f, 0f, isMoreThanHalf = false, isPositiveArc = true, 17.4f, 8.2f)
                moveTo(17.6f, 5.1f)
                lineTo(17.6f, 8.5f)
                lineTo(14.2f, 8.5f)
                // Bottom clockwise arc
                moveTo(18.4f, 13.5f)
                arcTo(6.6f, 6.6f, 0f, isMoreThanHalf = false, isPositiveArc = true, 6.6f, 15.8f)
                moveTo(6.4f, 18.9f)
                lineTo(6.4f, 15.5f)
                lineTo(9.8f, 15.5f)
            }
        }
    }

    val BookmarkAdd: ImageVector by lazy {
        icon24("OmniUiBookmarkAdd") {
            strokePath(width = 1.85f) {
                moveTo(12.2f, 5.0f)
                lineTo(8.0f, 5.0f)
                quadTo(6.0f, 5.0f, 6.0f, 7.0f)
                lineTo(6.0f, 19.4f)
                lineTo(12.0f, 16.0f)
                lineTo(18.0f, 19.4f)
                lineTo(18.0f, 11.4f)
                // Plus mark top-right
                hBar(14.8f, 20.2f, 6.6f)
                vBar(17.5f, 3.9f, 9.3f)
            }
        }
    }

    val Brush: ImageVector by lazy {
        icon24("OmniUiBrush") {
            strokePath(width = 1.85f) {
                // Handle angled from top-right to ferrule
                moveTo(19.0f, 5.0f)
                quadTo(19.8f, 5.8f, 19.0f, 6.7f)
                lineTo(11.8f, 13.9f)
                lineTo(10.1f, 12.2f)
                lineTo(17.3f, 5.0f)
                quadTo(18.2f, 4.2f, 19.0f, 5.0f)
                close()
                // Bristle tip bowl
                moveTo(10.1f, 12.2f)
                quadTo(7.4f, 11.8f, 6.4f, 14.1f)
                quadTo(5.8f, 15.6f, 4.5f, 18.0f)
                quadTo(7.6f, 18.6f, 9.9f, 17.5f)
                quadTo(12.2f, 16.4f, 11.8f, 13.9f)
            }
        }
    }

    val Check: ImageVector by lazy {
        icon24("OmniUiCheck") {
            strokePath(width = 2.2f) {
                moveTo(5.2f, 12.5f)
                lineTo(9.8f, 17.1f)
                lineTo(18.8f, 7.2f)
            }
        }
    }

    val CheckBox: ImageVector by lazy {
        icon24("OmniUiCheckBox") {
            evenOddFillPath {
                roundedRect(3.6f, 3.6f, 20.4f, 20.4f, 3.4f)
                checkCutout()
            }
        }
    }

    val CheckBoxOutlineBlank: ImageVector by lazy {
        icon24("OmniUiCheckBoxOutlineBlank") {
            strokePath(width = 1.9f) {
                roundedRect(4.2f, 4.2f, 19.8f, 19.8f, 3.0f)
            }
        }
    }

    val CheckCircle: ImageVector by lazy {
        icon24("OmniUiCheckCircle") {
            evenOddFillPath {
                circle(12.0f, 12.0f, 9.0f)
                checkCutout()
            }
        }
    }

    val CheckCircleOutline: ImageVector by lazy {
        icon24("OmniUiCheckCircleOutline") {
            strokePath(width = 1.9f) {
                circle(12.0f, 12.0f, 8.6f)
                moveTo(8.3f, 12.2f)
                lineTo(10.8f, 14.7f)
                lineTo(15.9f, 9.3f)
            }
        }
    }

    val Checklist: ImageVector by lazy {
        icon24("OmniUiChecklist") {
            strokePath(width = 1.9f) {
                // Upper check + line
                moveTo(4.0f, 8.2f)
                lineTo(5.8f, 10.0f)
                lineTo(9.0f, 6.4f)
                hBar(12.2f, 20.0f, 8.2f)
                // Lower check + line
                moveTo(4.0f, 16.0f)
                lineTo(5.8f, 17.8f)
                lineTo(9.0f, 14.2f)
                hBar(12.2f, 20.0f, 16.0f)
            }
        }
    }

    val CleaningServices: ImageVector by lazy {
        icon24("OmniUiCleaningServices") {
            strokePath(width = 1.85f) {
                // Upright handle
                roundedRect(10.6f, 3.6f, 13.4f, 10.2f, 1.4f)
                // Broom head flange & bristles
                moveTo(7.0f, 10.2f)
                lineTo(17.0f, 10.2f)
                quadTo(18.6f, 10.2f, 18.6f, 11.8f)
                lineTo(19.6f, 19.6f)
                lineTo(4.4f, 19.6f)
                lineTo(5.4f, 11.8f)
                quadTo(5.4f, 10.2f, 7.0f, 10.2f)
                close()
                hBar(5.2f, 18.8f, 14.2f)
                vBar(9.0f, 14.2f, 19.6f)
                vBar(15.0f, 14.2f, 19.6f)
            }
        }
    }

    val Close: ImageVector by lazy {
        icon24("OmniUiClose") {
            strokePath(width = 2.15f) {
                moveTo(6.4f, 6.4f)
                lineTo(17.6f, 17.6f)
                moveTo(17.6f, 6.4f)
                lineTo(6.4f, 17.6f)
            }
        }
    }

    val Code: ImageVector by lazy {
        icon24("OmniUiCode") {
            strokePath(width = 2.0f) {
                moveTo(9.2f, 7.4f)
                lineTo(4.4f, 12.0f)
                lineTo(9.2f, 16.6f)
                moveTo(14.8f, 7.4f)
                lineTo(19.6f, 12.0f)
                lineTo(14.8f, 16.6f)
            }
        }
    }

    val Compare: ImageVector by lazy {
        icon24("OmniUiCompare") {
            strokePath(width = 1.85f) {
                // Split divider
                vBar(12.0f, 3.6f, 20.4f)
                // Left panel outline
                moveTo(10.0f, 5.4f)
                lineTo(6.4f, 5.4f)
                quadTo(4.4f, 5.4f, 4.4f, 7.4f)
                lineTo(4.4f, 16.6f)
                quadTo(4.4f, 18.6f, 6.4f, 18.6f)
                lineTo(10.0f, 18.6f)
                // Right panel outline
                moveTo(14.0f, 5.4f)
                lineTo(17.6f, 5.4f)
                quadTo(19.6f, 5.4f, 19.6f, 7.4f)
                lineTo(19.6f, 16.6f)
                quadTo(19.6f, 18.6f, 17.6f, 18.6f)
                lineTo(14.0f, 18.6f)
            }
            fillPath {
                // Solid left comparison half indicator
                moveTo(6.4f, 15.8f)
                lineTo(9.8f, 11.4f)
                lineTo(9.8f, 15.8f)
                close()
                // Solid right comparison triangle
                moveTo(14.2f, 12.2f)
                lineTo(17.6f, 15.8f)
                lineTo(14.2f, 15.8f)
                close()
            }
        }
    }

    val ContentCopy: ImageVector by lazy {
        icon24("OmniUiContentCopy") {
            strokePath(width = 1.85f) {
                roundedRect(8.6f, 7.8f, 19.2f, 20.0f, 2.3f)
                moveTo(8.6f, 16.2f)
                lineTo(6.8f, 16.2f)
                quadTo(4.8f, 16.2f, 4.8f, 14.2f)
                lineTo(4.8f, 6.0f)
                quadTo(4.8f, 4.0f, 6.8f, 4.0f)
                lineTo(13.6f, 4.0f)
                quadTo(15.6f, 4.0f, 15.6f, 6.0f)
                lineTo(15.6f, 7.8f)
            }
        }
    }

    val Crop: ImageVector by lazy {
        icon24("OmniUiCrop") {
            strokePath(width = 1.95f) {
                moveTo(7.4f, 3.8f)
                lineTo(7.4f, 14.8f)
                quadTo(7.4f, 16.6f, 9.2f, 16.6f)
                lineTo(20.2f, 16.6f)
                moveTo(3.8f, 7.4f)
                lineTo(14.8f, 7.4f)
                quadTo(16.6f, 7.4f, 16.6f, 9.2f)
                lineTo(16.6f, 20.2f)
            }
        }
    }

    val CropFree: ImageVector by lazy {
        icon24("OmniUiCropFree") {
            strokePath(width = 1.95f) {
                // Top-left bracket
                moveTo(4.2f, 8.8f)
                lineTo(4.2f, 6.4f)
                quadTo(4.2f, 4.2f, 6.4f, 4.2f)
                lineTo(8.8f, 4.2f)
                // Top-right bracket
                moveTo(15.2f, 4.2f)
                lineTo(17.6f, 4.2f)
                quadTo(19.8f, 4.2f, 19.8f, 6.4f)
                lineTo(19.8f, 8.8f)
                // Bottom-right bracket
                moveTo(19.8f, 15.2f)
                lineTo(19.8f, 17.6f)
                quadTo(19.8f, 19.8f, 17.6f, 19.8f)
                lineTo(15.2f, 19.8f)
                // Bottom-left bracket
                moveTo(8.8f, 19.8f)
                lineTo(6.4f, 19.8f)
                quadTo(4.2f, 19.8f, 4.2f, 17.6f)
                lineTo(4.2f, 15.2f)
            }
        }
    }

    val DeleteOutline: ImageVector by lazy {
        icon24("OmniUiDeleteOutline") {
            strokePath(width = 1.85f) {
                // Lid & handle
                hBar(4.8f, 19.2f, 6.8f)
                moveTo(9.4f, 6.8f)
                lineTo(9.4f, 5.4f)
                quadTo(9.4f, 4.2f, 10.6f, 4.2f)
                lineTo(13.4f, 4.2f)
                quadTo(14.6f, 4.2f, 14.6f, 5.4f)
                lineTo(14.6f, 6.8f)
                // Basket
                moveTo(6.8f, 6.8f)
                lineTo(7.5f, 17.8f)
                quadTo(7.6f, 19.6f, 9.4f, 19.6f)
                lineTo(14.6f, 19.6f)
                quadTo(16.4f, 19.6f, 16.5f, 17.8f)
                lineTo(17.2f, 6.8f)
                // Inner ribs
                vBar(10.3f, 10.4f, 16.0f)
                vBar(13.7f, 10.4f, 16.0f)
            }
        }
    }

    val Draw: ImageVector by lazy {
        icon24("OmniUiDraw") {
            strokePath(width = 1.85f) {
                // Stylus body
                moveTo(15.2f, 4.4f)
                lineTo(19.0f, 8.2f)
                lineTo(11.4f, 15.8f)
                lineTo(7.0f, 16.6f)
                lineTo(7.8f, 12.2f)
                close()
                // Freehand flourish stroke
                moveTo(4.0f, 19.6f)
                quadTo(6.8f, 17.8f, 9.8f, 19.4f)
                quadTo(12.8f, 21.0f, 16.0f, 19.2f)
                lineTo(20.0f, 19.2f)
            }
        }
    }

    val Edit: ImageVector by lazy {
        icon24("OmniUiEdit") {
            strokePath(width = 1.85f) {
                moveTo(14.4f, 5.2f)
                lineTo(18.8f, 9.6f)
                lineTo(9.4f, 19.0f)
                lineTo(4.8f, 19.4f)
                lineTo(5.2f, 14.8f)
                close()
                moveTo(12.4f, 7.2f)
                lineTo(16.8f, 11.6f)
            }
        }
    }

    val ErrorOutline: ImageVector by lazy {
        icon24("OmniUiErrorOutline") {
            strokePath(width = 1.9f) {
                circle(12.0f, 12.0f, 8.6f)
                vBar(12.0f, 7.8f, 12.6f)
            }
            fillPath {
                circle(12.0f, 16.0f, 1.15f)
            }
        }
    }

    val Flip: ImageVector by lazy {
        icon24("OmniUiFlip") {
            strokePath(width = 1.85f) {
                // Center dashed symmetry axis
                vBar(12.0f, 4.0f, 6.2f)
                vBar(12.0f, 9.2f, 11.4f)
                vBar(12.0f, 14.4f, 16.6f)
                vBar(12.0f, 19.4f, 20.0f)
                // Right triangle outline
                moveTo(15.2f, 7.2f)
                lineTo(19.8f, 12.0f)
                lineTo(15.2f, 16.8f)
                close()
            }
            fillPath {
                // Solid left mirrored triangle
                moveTo(8.8f, 6.8f)
                lineTo(3.8f, 12.0f)
                lineTo(8.8f, 17.2f)
                close()
            }
        }
    }

    val FolderOpen: ImageVector by lazy {
        icon24("OmniUiFolderOpen") {
            strokePath(width = 1.85f) {
                // Back folder silhouette
                moveTo(4.0f, 17.2f)
                lineTo(4.0f, 7.4f)
                quadTo(4.0f, 5.6f, 5.8f, 5.6f)
                lineTo(9.8f, 5.6f)
                lineTo(11.6f, 7.6f)
                lineTo(17.8f, 7.6f)
                quadTo(19.4f, 7.6f, 19.4f, 9.2f)
                lineTo(19.4f, 10.6f)
                // Angled open front flap
                moveTo(4.0f, 17.2f)
                lineTo(5.8f, 11.9f)
                quadTo(6.3f, 10.6f, 7.6f, 10.6f)
                lineTo(19.2f, 10.6f)
                quadTo(20.6f, 10.6f, 20.1f, 11.9f)
                lineTo(18.5f, 17.2f)
                quadTo(18.1f, 18.6f, 16.7f, 18.6f)
                lineTo(5.8f, 18.6f)
                quadTo(4.0f, 18.6f, 4.0f, 17.2f)
                close()
            }
        }
    }

    val FolderZip: ImageVector by lazy {
        icon24("OmniUiFolderZip") {
            strokePath(width = 1.85f) {
                moveTo(4.2f, 7.4f)
                quadTo(4.2f, 5.6f, 6.0f, 5.6f)
                lineTo(9.8f, 5.6f)
                lineTo(11.6f, 7.6f)
                lineTo(18.0f, 7.6f)
                quadTo(19.8f, 7.6f, 19.8f, 9.4f)
                lineTo(19.8f, 16.8f)
                quadTo(19.8f, 18.6f, 18.0f, 18.6f)
                lineTo(6.0f, 18.6f)
                quadTo(4.2f, 18.6f, 4.2f, 16.8f)
                close()
                // Zipper teeth spine
                vBar(14.5f, 7.8f, 18.4f)
                hBar(12.8f, 14.5f, 10.4f)
                hBar(14.5f, 16.2f, 12.6f)
                hBar(12.8f, 14.5f, 14.8f)
            }
        }
    }

    val Home: ImageVector by lazy {
        icon24("OmniUiHome") {
            strokePath(width = 1.95f) {
                // Soft rounded pitched roof + house walls
                moveTo(4.0f, 10.8f)
                lineTo(10.8f, 5.2f)
                quadTo(12.0f, 4.2f, 13.2f, 5.2f)
                lineTo(20.0f, 10.8f)
                moveTo(6.0f, 9.4f)
                lineTo(6.0f, 17.8f)
                quadTo(6.0f, 19.4f, 7.6f, 19.4f)
                lineTo(16.4f, 19.4f)
                quadTo(18.0f, 19.4f, 18.0f, 17.8f)
                lineTo(18.0f, 9.4f)
                // Arched doorway
                moveTo(9.8f, 19.4f)
                lineTo(9.8f, 14.4f)
                quadTo(9.8f, 12.8f, 11.4f, 12.8f)
                lineTo(12.6f, 12.8f)
                quadTo(14.2f, 12.8f, 14.2f, 14.4f)
                lineTo(14.2f, 19.4f)
            }
        }
    }

    val HomeFilled: ImageVector by lazy {
        icon24("OmniUiHomeFilled") {
            evenOddFillPath {
                // Softly rounded pitched-roof house silhouette matching NavToolsGridFilled optical weight
                moveTo(10.55f, 4.45f)
                quadTo(12.0f, 3.15f, 13.45f, 4.45f)
                lineTo(20.15f, 10.15f)
                quadTo(21.05f, 10.9f, 20.45f, 11.85f)
                quadTo(20.0f, 12.55f, 19.15f, 12.55f)
                lineTo(18.6f, 12.55f)
                lineTo(18.6f, 17.9f)
                quadTo(18.6f, 20.2f, 16.3f, 20.2f)
                lineTo(7.7f, 20.2f)
                quadTo(5.4f, 20.2f, 5.4f, 17.9f)
                lineTo(5.4f, 12.55f)
                lineTo(4.85f, 12.55f)
                quadTo(4.0f, 12.55f, 3.55f, 11.85f)
                quadTo(2.95f, 10.9f, 3.85f, 10.15f)
                close()
                // Rounded arched doorway cutout
                moveTo(9.7f, 17.4f)
                lineTo(9.7f, 14.5f)
                arcTo(2.3f, 2.3f, 0f, isMoreThanHalf = false, isPositiveArc = true, 14.3f, 14.5f)
                lineTo(14.3f, 17.4f)
                quadTo(14.3f, 18.3f, 13.4f, 18.3f)
                lineTo(10.6f, 18.3f)
                quadTo(9.7f, 18.3f, 9.7f, 17.4f)
                close()
            }
        }
    }

    val Info: ImageVector by lazy {
        icon24("OmniUiInfo") {
            strokePath(width = 1.95f) {
                circle(12.0f, 12.0f, 8.6f)
                vBar(12.0f, 11.2f, 16.2f)
            }
            fillPath {
                circle(12.0f, 7.8f, 1.18f)
            }
        }
    }

    val Lock: ImageVector by lazy {
        icon24("OmniUiLock") {
            strokePath(width = 1.85f) {
                roundedRect(5.2f, 10.6f, 18.8f, 19.8f, 2.5f)
                moveTo(8.2f, 10.6f)
                lineTo(8.2f, 7.8f)
                arcTo(3.8f, 3.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 15.8f, 7.8f)
                lineTo(15.8f, 10.6f)
            }
            fillPath {
                circle(12.0f, 15.2f, 1.35f)
            }
        }
    }

    val LockOpen: ImageVector by lazy {
        icon24("OmniUiLockOpen") {
            strokePath(width = 1.85f) {
                roundedRect(5.2f, 10.8f, 18.8f, 19.8f, 2.5f)
                // Open shackle lifted on right
                moveTo(8.2f, 10.8f)
                lineTo(8.2f, 7.6f)
                arcTo(3.8f, 3.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 15.6f, 6.2f)
            }
            fillPath {
                circle(12.0f, 15.3f, 1.35f)
            }
        }
    }

    val Palette: ImageVector by lazy {
        icon24("OmniUiPalette") {
            strokePath(width = 1.85f) {
                // Organic artist palette outline with thumb cutout
                moveTo(12.0f, 3.8f)
                arcTo(8.2f, 8.2f, 0f, isMoreThanHalf = false, isPositiveArc = false, 3.8f, 12.0f)
                arcTo(8.2f, 8.2f, 0f, isMoreThanHalf = false, isPositiveArc = false, 12.0f, 20.2f)
                quadTo(14.0f, 20.2f, 14.0f, 18.4f)
                quadTo(14.0f, 17.6f, 13.4f, 17.0f)
                quadTo(12.8f, 16.4f, 13.2f, 15.6f)
                quadTo(13.6f, 14.8f, 14.8f, 14.8f)
                lineTo(17.2f, 14.8f)
                quadTo(20.2f, 14.8f, 20.2f, 11.4f)
                arcTo(8.2f, 8.2f, 0f, isMoreThanHalf = false, isPositiveArc = false, 12.0f, 3.8f)
                close()
            }
            fillPath {
                circle(8.2f, 11.8f, 1.2f)
                circle(10.0f, 8.0f, 1.2f)
                circle(14.2f, 8.0f, 1.2f)
                circle(16.2f, 11.3f, 1.2f)
            }
        }
    }

    val PhotoCamera: ImageVector by lazy {
        icon24("OmniUiPhotoCamera") {
            strokePath(width = 1.85f) {
                moveTo(4.0f, 9.2f)
                quadTo(4.0f, 7.6f, 5.6f, 7.6f)
                lineTo(8.0f, 7.6f)
                lineTo(9.4f, 5.4f)
                quadTo(9.9f, 4.8f, 10.6f, 4.8f)
                lineTo(13.4f, 4.8f)
                quadTo(14.1f, 4.8f, 14.6f, 5.4f)
                lineTo(16.0f, 7.6f)
                lineTo(18.4f, 7.6f)
                quadTo(20.0f, 7.6f, 20.0f, 9.2f)
                lineTo(20.0f, 17.6f)
                quadTo(20.0f, 19.2f, 18.4f, 19.2f)
                lineTo(5.6f, 19.2f)
                quadTo(4.0f, 19.2f, 4.0f, 17.6f)
                close()
                circle(12.0f, 13.2f, 3.3f)
            }
        }
    }

    val PictureAsPdf: ImageVector by lazy {
        icon24("OmniUiPictureAsPdf") {
            strokePath(width = 1.85f) {
                // Stacked chamfered PDF document
                moveTo(7.4f, 5.6f)
                quadTo(7.4f, 4.0f, 9.0f, 4.0f)
                lineTo(15.6f, 4.0f)
                lineTo(19.6f, 8.0f)
                lineTo(19.6f, 16.0f)
                quadTo(19.6f, 17.6f, 18.0f, 17.6f)
                lineTo(9.0f, 17.6f)
                quadTo(7.4f, 17.6f, 7.4f, 16.0f)
                close()
                // Back sheet lip
                moveTo(15.8f, 20.2f)
                lineTo(6.2f, 20.2f)
                quadTo(4.4f, 20.2f, 4.4f, 18.4f)
                lineTo(4.4f, 8.4f)
                // Clean corner fold + PDF lines
                moveTo(15.4f, 4.2f)
                lineTo(15.4f, 8.2f)
                lineTo(19.4f, 8.2f)
                hBar(10.3f, 16.6f, 11.4f)
                hBar(10.3f, 14.5f, 14.4f)
            }
        }
    }

    val Refresh: ImageVector by lazy {
        icon24("OmniUiRefresh") {
            strokePath(width = 1.95f) {
                moveTo(18.6f, 9.4f)
                arcTo(7.0f, 7.0f, 0f, isMoreThanHalf = true, isPositiveArc = false, 18.2f, 15.6f)
                moveTo(18.8f, 5.2f)
                lineTo(18.8f, 9.6f)
                lineTo(14.4f, 9.6f)
            }
        }
    }

    val RestartAlt: ImageVector by lazy {
        icon24("OmniUiRestartAlt") {
            strokePath(width = 1.9f) {
                // Counter-clockwise reset arrow
                moveTo(6.0f, 9.2f)
                arcTo(7.0f, 7.0f, 0f, isMoreThanHalf = true, isPositiveArc = true, 5.6f, 15.4f)
                moveTo(5.6f, 5.2f)
                lineTo(5.6f, 9.4f)
                lineTo(9.8f, 9.4f)
            }
        }
    }

    val Restore: ImageVector by lazy {
        icon24("OmniUiRestore") {
            strokePath(width = 1.85f) {
                // History loop arrow
                moveTo(5.6f, 9.2f)
                arcTo(7.1f, 7.1f, 0f, isMoreThanHalf = true, isPositiveArc = true, 6.2f, 16.2f)
                moveTo(5.2f, 5.2f)
                lineTo(5.2f, 9.4f)
                lineTo(9.4f, 9.4f)
                // Clock hands
                vBar(12.2f, 8.2f, 12.4f)
                moveTo(12.2f, 12.4f)
                lineTo(15.2f, 14.2f)
            }
        }
    }

    val Search: ImageVector by lazy {
        icon24("OmniUiSearch") {
            strokePath(width = 2.0f) {
                circle(10.7f, 10.7f, 6.1f)
                moveTo(15.2f, 15.2f)
                lineTo(19.6f, 19.6f)
            }
        }
    }

    val Settings: ImageVector by lazy {
        icon24("OmniUiSettings") {
            strokePath(width = 1.9f) {
                circle(12.0f, 12.0f, 3.0f)
                // Rounded 6-tooth architectural gear contour
                moveTo(10.4f, 4.0f)
                lineTo(13.6f, 4.0f)
                lineTo(14.3f, 6.5f)
                lineTo(16.7f, 7.9f)
                lineTo(19.2f, 7.3f)
                lineTo(20.8f, 10.1f)
                lineTo(18.9f, 12.0f)
                lineTo(20.8f, 13.9f)
                lineTo(19.2f, 16.7f)
                lineTo(16.7f, 16.1f)
                lineTo(14.3f, 17.5f)
                lineTo(13.6f, 20.0f)
                lineTo(10.4f, 20.0f)
                lineTo(9.7f, 17.5f)
                lineTo(7.3f, 16.1f)
                lineTo(4.8f, 16.7f)
                lineTo(3.2f, 13.9f)
                lineTo(5.1f, 12.0f)
                lineTo(3.2f, 10.1f)
                lineTo(4.8f, 7.3f)
                lineTo(7.3f, 7.9f)
                lineTo(9.7f, 6.5f)
                close()
            }
        }
    }

    val SettingsFilled: ImageVector by lazy {
        icon24("OmniUiSettingsFilled") {
            evenOddFillPath {
                // Solid rounded 6-tooth gear contour matching NavToolsGridFilled optical weight
                moveTo(8.98f, 6.60f)
                quadTo(9.66f, 6.21f, 9.90f, 5.18f)
                lineTo(10.10f, 4.32f)
                quadTo(10.37f, 3.20f, 11.52f, 3.20f)
                lineTo(12.48f, 3.20f)
                quadTo(13.63f, 3.20f, 13.90f, 4.32f)
                lineTo(14.10f, 5.18f)
                quadTo(14.34f, 6.21f, 15.02f, 6.60f)
                lineTo(15.17f, 6.68f)
                quadTo(15.85f, 7.07f, 16.85f, 6.77f)
                lineTo(17.70f, 6.52f)
                quadTo(18.81f, 6.19f, 19.38f, 7.18f)
                lineTo(19.86f, 8.02f)
                quadTo(20.44f, 9.01f, 19.60f, 9.80f)
                lineTo(18.95f, 10.41f)
                quadTo(18.19f, 11.13f, 18.19f, 11.91f)
                lineTo(18.19f, 12.09f)
                quadTo(18.19f, 12.87f, 18.95f, 13.59f)
                lineTo(19.60f, 14.20f)
                quadTo(20.44f, 14.99f, 19.86f, 15.98f)
                lineTo(19.38f, 16.82f)
                quadTo(18.81f, 17.81f, 17.70f, 17.48f)
                lineTo(16.85f, 17.23f)
                quadTo(15.85f, 16.93f, 15.17f, 17.32f)
                lineTo(15.02f, 17.40f)
                quadTo(14.34f, 17.79f, 14.10f, 18.82f)
                lineTo(13.90f, 19.68f)
                quadTo(13.63f, 20.80f, 12.48f, 20.80f)
                lineTo(11.52f, 20.80f)
                quadTo(10.37f, 20.80f, 10.10f, 19.68f)
                lineTo(9.90f, 18.82f)
                quadTo(9.66f, 17.79f, 8.98f, 17.40f)
                lineTo(8.83f, 17.32f)
                quadTo(8.15f, 16.93f, 7.15f, 17.23f)
                lineTo(6.30f, 17.48f)
                quadTo(5.19f, 17.81f, 4.62f, 16.82f)
                lineTo(4.14f, 15.98f)
                quadTo(3.56f, 14.99f, 4.40f, 14.20f)
                lineTo(5.05f, 13.59f)
                quadTo(5.81f, 12.87f, 5.81f, 12.09f)
                lineTo(5.81f, 11.91f)
                quadTo(5.81f, 11.13f, 5.05f, 10.41f)
                lineTo(4.40f, 9.80f)
                quadTo(3.56f, 9.01f, 4.14f, 8.02f)
                lineTo(4.62f, 7.18f)
                quadTo(5.19f, 6.19f, 6.30f, 6.52f)
                lineTo(7.15f, 6.77f)
                quadTo(8.15f, 7.07f, 8.83f, 6.68f)
                close()
                // Center circular hub cutout
                circle(12.0f, 12.0f, 3.15f)
            }
        }
    }

    val Share: ImageVector by lazy {
        icon24("OmniUiShare") {
            strokePath(width = 1.85f) {
                circle(17.2f, 6.2f, 2.3f)
                circle(6.4f, 12.0f, 2.3f)
                circle(17.2f, 17.8f, 2.3f)
                moveTo(8.5f, 10.9f)
                lineTo(15.1f, 7.3f)
                moveTo(8.5f, 13.1f)
                lineTo(15.1f, 16.7f)
            }
        }
    }

    val Shield: ImageVector by lazy {
        icon24("OmniUiShield") {
            strokePath(width = 1.9f) {
                moveTo(12.0f, 3.6f)
                lineTo(19.0f, 6.4f)
                lineTo(19.0f, 12.1f)
                quadTo(19.0f, 17.4f, 12.0f, 20.4f)
                quadTo(5.0f, 17.4f, 5.0f, 12.1f)
                lineTo(5.0f, 6.4f)
                close()
            }
        }
    }

    val SwapHoriz: ImageVector by lazy {
        icon24("OmniUiSwapHoriz") {
            strokePath(width = 1.95f) {
                // Top arrow pointing right
                hBar(5.2f, 18.8f, 8.8f)
                moveTo(15.2f, 5.4f)
                lineTo(18.8f, 8.8f)
                lineTo(15.2f, 12.2f)
                // Bottom arrow pointing left
                hBar(18.8f, 5.2f, 15.2f)
                moveTo(8.8f, 11.8f)
                lineTo(5.2f, 15.2f)
                lineTo(8.8f, 18.6f)
            }
        }
    }

    val SwapVert: ImageVector by lazy {
        icon24("OmniUiSwapVert") {
            strokePath(width = 1.95f) {
                // Left arrow pointing up
                vBar(8.8f, 18.8f, 5.2f)
                moveTo(5.4f, 8.8f)
                lineTo(8.8f, 5.2f)
                lineTo(12.2f, 8.8f)
                // Right arrow pointing down
                vBar(15.2f, 5.2f, 18.8f)
                moveTo(11.8f, 15.2f)
                lineTo(15.2f, 18.8f)
                lineTo(18.6f, 15.2f)
            }
        }
    }

    val Visibility: ImageVector by lazy {
        icon24("OmniUiVisibility") {
            strokePath(width = 1.85f) {
                moveTo(3.2f, 12.0f)
                quadTo(6.6f, 6.2f, 12.0f, 6.2f)
                quadTo(17.4f, 6.2f, 20.8f, 12.0f)
                quadTo(17.4f, 17.8f, 12.0f, 17.8f)
                quadTo(6.6f, 17.8f, 3.2f, 12.0f)
                close()
                circle(12.0f, 12.0f, 2.8f)
            }
            fillPath {
                circle(12.0f, 12.0f, 1.15f)
            }
        }
    }

    val VisibilityOff: ImageVector by lazy {
        icon24("OmniUiVisibilityOff") {
            strokePath(width = 1.85f) {
                moveTo(3.2f, 12.0f)
                quadTo(6.6f, 6.2f, 12.0f, 6.2f)
                quadTo(17.4f, 6.2f, 20.8f, 12.0f)
                quadTo(17.4f, 17.8f, 12.0f, 17.8f)
                quadTo(6.6f, 17.8f, 3.2f, 12.0f)
                close()
                circle(12.0f, 12.0f, 2.6f)
                // Clean diagonal strike
                moveTo(4.2f, 4.2f)
                lineTo(19.8f, 19.8f)
            }
        }
    }

    val WarningAmber: ImageVector by lazy {
        icon24("OmniUiWarningAmber") {
            strokePath(width = 1.9f) {
                moveTo(10.6f, 5.2f)
                quadTo(12.0f, 3.0f, 13.4f, 5.2f)
                lineTo(20.1f, 16.8f)
                quadTo(21.3f, 19.0f, 18.8f, 19.0f)
                lineTo(5.2f, 19.0f)
                quadTo(2.7f, 19.0f, 3.9f, 16.8f)
                close()
                vBar(12.0f, 9.2f, 13.2f)
            }
            fillPath {
                circle(12.0f, 16.2f, 1.1f)
            }
        }
    }

    // ==================== Vector Builder Helpers ====================

    private inline fun icon24(
        name: String,
        autoMirror: Boolean = false,
        block: ImageVector.Builder.() -> Unit
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
        autoMirror = autoMirror
    ).apply(block).build()

    private inline fun ImageVector.Builder.strokePath(
        width: Float,
        block: PathBuilder.() -> Unit
    ) {
        path(
            fill = null,
            stroke = Ink,
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block
        )
    }

    private inline fun ImageVector.Builder.fillPath(
        block: PathBuilder.() -> Unit
    ) {
        path(
            fill = Ink,
            pathFillType = PathFillType.NonZero,
            pathBuilder = block
        )
    }

    private inline fun ImageVector.Builder.evenOddFillPath(
        block: PathBuilder.() -> Unit
    ) {
        path(
            fill = Ink,
            pathFillType = PathFillType.EvenOdd,
            pathBuilder = block
        )
    }

    private fun PathBuilder.vBar(x: Float, y1: Float, y2: Float) {
        moveTo(x, y1)
        lineTo(x, y2)
    }

    private fun PathBuilder.hBar(x1: Float, x2: Float, y: Float) {
        moveTo(x1, y)
        lineTo(x2, y)
    }

    private fun PathBuilder.roundedRect(l: Float, t: Float, r: Float, b: Float, cr: Float) {
        val k = cr.coerceIn(0f, minOf((r - l) * 0.5f, (b - t) * 0.5f))
        moveTo(l + k, t)
        lineTo(r - k, t)
        quadTo(r, t, r, t + k)
        lineTo(r, b - k)
        quadTo(r, b, r - k, b)
        lineTo(l + k, b)
        quadTo(l, b, l, b - k)
        lineTo(l, t + k)
        quadTo(l, t, l + k, t)
        close()
    }

    private fun PathBuilder.circle(cx: Float, cy: Float, radius: Float) {
        moveTo(cx + radius, cy)
        arcTo(radius, radius, 0f, isMoreThanHalf = true, isPositiveArc = true, cx - radius, cy)
        arcTo(radius, radius, 0f, isMoreThanHalf = true, isPositiveArc = true, cx + radius, cy)
        close()
    }

    /** Stadium-capsule rounded checkmark cutout for EvenOdd filled dual-state badges. */
    private fun PathBuilder.checkCutout() {
        moveTo(8.45f, 11.55f)
        lineTo(10.6f, 13.70f)
        lineTo(15.65f, 8.65f)
        arcTo(0.92f, 0.92f, 0f, isMoreThanHalf = false, isPositiveArc = true, 16.95f, 9.95f)
        lineTo(11.25f, 15.65f)
        arcTo(0.92f, 0.92f, 0f, isMoreThanHalf = false, isPositiveArc = true, 9.95f, 15.65f)
        lineTo(7.15f, 12.85f)
        arcTo(0.92f, 0.92f, 0f, isMoreThanHalf = false, isPositiveArc = true, 8.45f, 11.55f)
        close()
    }
}
