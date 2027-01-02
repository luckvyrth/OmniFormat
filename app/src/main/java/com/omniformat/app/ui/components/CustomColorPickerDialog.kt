package com.omniformat.app.ui.components

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings
import java.util.Locale

/**
 * Interactive HSV palette + synced RGB (0..255) dialog with unified large rounded corners.
 */
@Composable
fun CustomColorPickerDialog(
    initialArgb: Long,
    onConfirm: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current

    val initialInt = remember(initialArgb) {
        (0xFF000000L or (initialArgb and 0xFFFFFFL)).toInt()
    }
    val initialHsv = remember(initialInt) {
        FloatArray(3).also { AndroidColor.colorToHSV(initialInt, it) }
    }
    var hue by remember(initialInt) { mutableFloatStateOf(initialHsv[0]) }
    var sat by remember(initialInt) { mutableFloatStateOf(initialHsv[1]) }
    var value by remember(initialInt) { mutableFloatStateOf(initialHsv[2]) }

    val selectedInt = remember(hue, sat, value) {
        AndroidColor.HSVToColor(floatArrayOf(hue, sat, value))
    }
    val selectedColor = Color(selectedInt)

    var rText by remember(initialInt) { mutableStateOf(AndroidColor.red(initialInt).toString()) }
    var gText by remember(initialInt) { mutableStateOf(AndroidColor.green(initialInt).toString()) }
    var bText by remember(initialInt) { mutableStateOf(AndroidColor.blue(initialInt).toString()) }

    fun syncTextsFromHsv() {
        val c = AndroidColor.HSVToColor(floatArrayOf(hue, sat, value))
        rText = AndroidColor.red(c).toString()
        gText = AndroidColor.green(c).toString()
        bText = AndroidColor.blue(c).toString()
    }

    fun applyRgbFromInputs(newR: String, newG: String, newB: String) {
        val r = newR.toIntOrNull()?.coerceIn(0, 255) ?: return
        val g = newG.toIntOrNull()?.coerceIn(0, 255) ?: return
        val b = newB.toIntOrNull()?.coerceIn(0, 255) ?: return
        val hsv = FloatArray(3)
        AndroidColor.RGBToHSV(r, g, b, hsv)
        hue = hsv[0]
        sat = hsv[1]
        value = hsv[2]
    }

    val dialogShape = squircleShape(omniColors.cardCornerRadiusDp.coerceAtLeast(24f))
    val fieldShape = squircleShape((omniColors.cardCornerRadiusDp - 4f).coerceAtLeast(16f))
    val hexText = String.format(Locale.ROOT, "#%06X", selectedInt and 0xFFFFFF)

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = dialogShape,
            color = if (omniColors.isDark) omniColors.sheetCardBackground else omniColors.sheetBackground,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(0.9.dp, omniColors.sheetBorderTop),
            tonalElevation = 0.dp,
            shadowElevation = 12.dp,
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = strings.customColorTitle,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = hexText,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(selectedColor)
                                .border(1.5.dp, omniColors.sheetBorderTop, CircleShape)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // 2D Saturation & Value Palette
                val svShape = squircleShape(16f)
                val pureHueColor = remember(hue) {
                    Color(AndroidColor.HSVToColor(floatArrayOf(hue, 1f, 1f)))
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .clip(svShape)
                        .border(0.8.dp, omniColors.hairlineDivider, svShape)
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                sat = (offset.x / size.width).coerceIn(0f, 1f)
                                value = (1f - offset.y / size.height).coerceIn(0f, 1f)
                                syncTextsFromHsv()
                            }
                        }
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragEnd = { syncTextsFromHsv() },
                                onDragCancel = { syncTextsFromHsv() }
                            ) { change, _ ->
                                change.consume()
                                sat = (change.position.x / size.width).coerceIn(0f, 1f)
                                value = (1f - change.position.y / size.height).coerceIn(0f, 1f)
                            }
                        }
                        .drawWithCache {
                            val horizBrush = Brush.horizontalGradient(listOf(Color.White, pureHueColor))
                            val vertBrush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black))
                            val whiteStroke = Stroke(width = 2.5.dp.toPx())
                            val darkStroke = Stroke(width = 1.dp.toPx())
                            val rInner = 10.dp.toPx()
                            val rOuter = 11.5.dp.toPx()
                            onDrawBehind {
                                drawRect(brush = horizBrush)
                                drawRect(brush = vertBrush)
                                val cx = sat * size.width
                                val cy = (1f - value) * size.height
                                drawCircle(
                                    color = Color.White,
                                    radius = rInner,
                                    center = Offset(cx, cy),
                                    style = whiteStroke
                                )
                                drawCircle(
                                    color = Color.Black.copy(alpha = 0.45f),
                                    radius = rOuter,
                                    center = Offset(cx, cy),
                                    style = darkStroke
                                )
                            }
                        }
                )

                Spacer(modifier = Modifier.height(14.dp))

                // Hue Spectrum Slider Bar
                val hueColors = remember {
                    listOf(
                        Color(0xFFFF0000),
                        Color(0xFFFFFF00),
                        Color(0xFF00FF00),
                        Color(0xFF00FFFF),
                        Color(0xFF0000FF),
                        Color(0xFFFF00FF),
                        Color(0xFFFF0000)
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                hue = ((offset.x / size.width).coerceIn(0f, 1f)) * 360f
                                syncTextsFromHsv()
                            }
                        }
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragEnd = { syncTextsFromHsv() },
                                onDragCancel = { syncTextsFromHsv() }
                            ) { change, _ ->
                                change.consume()
                                hue = ((change.position.x / size.width).coerceIn(0f, 1f)) * 360f
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(26.dp)
                            .clip(CircleShape)
                            .border(0.8.dp, omniColors.hairlineDivider, CircleShape)
                            .drawWithCache {
                                val hueBrush = Brush.horizontalGradient(hueColors)
                                val radius = CornerRadius(size.height / 2f, size.height / 2f)
                                val thumbR = 9.dp.toPx()
                                val thumbStroke = Stroke(width = 2.8.dp.toPx())
                                onDrawBehind {
                                    drawRoundRect(brush = hueBrush, cornerRadius = radius)
                                    val thumbX = (hue / 360f).coerceIn(0f, 1f) * size.width
                                    drawCircle(
                                        color = Color.White,
                                        radius = thumbR,
                                        center = Offset(thumbX.coerceIn(thumbR, size.width - thumbR), size.height / 2f),
                                        style = thumbStroke
                                    )
                                }
                            }
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                // RGB Numeric Inputs (0..255)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RgbChannelField(
                        label = "R",
                        value = rText,
                        shape = fieldShape,
                        modifier = Modifier.weight(1f),
                        onValueChange = { raw ->
                            val filtered = raw.filter { it.isDigit() }.take(3)
                            rText = filtered
                            applyRgbFromInputs(filtered, gText, bText)
                        }
                    )
                    RgbChannelField(
                        label = "G",
                        value = gText,
                        shape = fieldShape,
                        modifier = Modifier.weight(1f),
                        onValueChange = { raw ->
                            val filtered = raw.filter { it.isDigit() }.take(3)
                            gText = filtered
                            applyRgbFromInputs(rText, filtered, bText)
                        }
                    )
                    RgbChannelField(
                        label = "B",
                        value = bText,
                        shape = fieldShape,
                        modifier = Modifier.weight(1f),
                        onValueChange = { raw ->
                            val filtered = raw.filter { it.isDigit() }.take(3)
                            bText = filtered
                            applyRgbFromInputs(rText, gText, filtered)
                        }
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                val actionButtonShape = remember(omniColors.cardCornerRadiusDp) {
                    squircleShape(
                        resolveAdaptiveTileCornerDp(
                            omniColors.cardCornerRadiusDp,
                            ratio = 0.62f,
                            minDp = 12f,
                            maxDp = 18f
                        )
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val cancelInteraction = remember { MutableInteractionSource() }
                    Button(
                        onClick = onDismiss,
                        interactionSource = cancelInteraction,
                        shape = actionButtonShape,
                        contentPadding = PaddingValues(vertical = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .liquidPressScale(cancelInteraction, pressedScaleX = 0.94f, pressedScaleY = 0.94f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = omniColors.secondaryCardBackground,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                    ) {
                        Text(strings.customColorCancel)
                    }

                    val confirmInteraction = remember { MutableInteractionSource() }
                    Button(
                        onClick = {
                            val r = rText.toIntOrNull()?.coerceIn(0, 255) ?: AndroidColor.red(selectedInt)
                            val g = gText.toIntOrNull()?.coerceIn(0, 255) ?: AndroidColor.green(selectedInt)
                            val b = bText.toIntOrNull()?.coerceIn(0, 255) ?: AndroidColor.blue(selectedInt)
                            val finalArgb = (0xFFL shl 24) or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()
                            onConfirm(finalArgb)
                        },
                        interactionSource = confirmInteraction,
                        shape = actionButtonShape,
                        contentPadding = PaddingValues(vertical = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .liquidPressScale(confirmInteraction, pressedScaleX = 0.94f, pressedScaleY = 0.94f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = selectedColor,
                            contentColor = if (selectedColor.toArgb().let {
                                    (0.299 * AndroidColor.red(it) + 0.587 * AndroidColor.green(it) + 0.114 * AndroidColor.blue(it)) / 255.0
                                } > 0.62
                            ) Color(0xFF111827) else Color.White
                        )
                    ) {
                        Text(strings.customColorConfirm, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun RgbChannelField(
    label: String,
    value: String,
    shape: Shape,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val omniColors = LocalOmniColors.current
    val focusManager = LocalFocusManager.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Number,
            imeAction = ImeAction.Done
        ),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        shape = shape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = omniColors.hairlineDivider
        ),
        modifier = modifier
    )
}
