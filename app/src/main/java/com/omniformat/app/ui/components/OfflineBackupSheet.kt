package com.omniformat.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.ui.theme.LocalAppLanguage
import com.omniformat.app.ui.theme.LocalOmniColors
import com.omniformat.app.ui.theme.LocalOmniStrings

internal fun resolvePasswordToggleDesc(language: AppLanguage, visible: Boolean): String =
    when (language) {
        AppLanguage.ZH_CN -> if (visible) "隐藏密码" else "显示密码"
        AppLanguage.ZH_TW -> if (visible) "隱藏密碼" else "顯示密碼"
        AppLanguage.JA -> if (visible) "パスワードを非表示" else "パスワードを表示"
        AppLanguage.KO -> if (visible) "비밀번호 숨기기" else "비밀번호 표시"
        AppLanguage.EN -> if (visible) "Hide password" else "Show password"
    }

/**
 * Clean bottom sheet for exporting an offline device-migration backup package (optional AES-256).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OfflineBackupExportSheet(
    isBusy: Boolean,
    onConfirmExport: (password: String, includeSignatures: Boolean) -> Unit,
    onDismiss: () -> Unit,
    appLanguage: AppLanguage? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val resolvedLanguage = appLanguage ?: LocalAppLanguage.current
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val fieldShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 8f, maxDp = 18f))
    }
    val hintShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.55f, minDp = 8f, maxDp = 16f))
    }

    var passwordDraft by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var includeSignatures by remember { mutableStateOf(true) }

    DisposableEffect(Unit) {
        onDispose { passwordDraft = "" }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = AsymmetricSquircleShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = omniColors.sheetBackground,
        scrimColor = omniColors.sheetScrim,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .sheetBoundaryBorder(omniColors)
                .imePadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            OmniSheetDragHandle()

            Text(
                text = strings.v120.backupSheetTitle,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = strings.v120.backupSectionSubtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = passwordDraft,
                onValueChange = { passwordDraft = it.take(64) },
                singleLine = true,
                visualTransformation = if (passwordVisible) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = { focusManager.clearFocus() }
                ),
                trailingIcon = {
                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                        Icon(
                            imageVector = if (passwordVisible) {
                                OmniUiIcons.VisibilityOff
                            } else {
                                OmniUiIcons.Visibility
                            },
                            contentDescription = resolvePasswordToggleDesc(resolvedLanguage, passwordVisible),
                            tint = if (passwordVisible) {
                                if (omniColors.isDuotoneTheme) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.primary
                                }
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                },
                label = { Text(strings.v120.backupPasswordLabel) },
                placeholder = { Text(strings.v120.backupPasswordHint) },
                shape = fieldShape,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = strings.v120.backupIncludeSigsLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f).padding(end = 12.dp)
                )
                LiquidGlassSwitch(
                    checked = includeSignatures,
                    onCheckedChange = { includeSignatures = it }
                )
            }

            AnimatedVisibility(visible = includeSignatures && passwordDraft.isEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(hintShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.07f))
                        .border(0.5.dp, omniColors.hairlineDivider, hintShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = OmniUiIcons.LockOpen,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "${strings.v120.backupIncludeSigsLabel} · ${strings.v120.backupPasswordHint}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            OmniPrimaryButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onConfirmExport(passwordDraft, includeSignatures)
                },
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = strings.v120.backupExportAction,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

/**
 * Prompts for decryption password when restoring an AES-256 encrypted offline backup archive.
 */
@Composable
fun OfflineBackupPasswordDialog(
    errorMessage: String?,
    isBusy: Boolean,
    onConfirmPassword: (String) -> Unit,
    onDismiss: () -> Unit,
    appLanguage: AppLanguage? = null
) {
    val omniColors = LocalOmniColors.current
    val strings = LocalOmniStrings.current
    val resolvedLanguage = appLanguage ?: LocalAppLanguage.current
    val focusManager = LocalFocusManager.current
    val dialogShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(omniColors.cardCornerRadiusDp)
    }
    val fieldShape = remember(omniColors.cardCornerRadiusDp) {
        squircleShape(resolveAdaptiveTileCornerDp(omniColors.cardCornerRadiusDp, ratio = 0.62f, minDp = 8f, maxDp = 18f))
    }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose { password = "" }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = dialogShape,
        containerColor = omniColors.sheetBackground,
        title = {
            Text(
                text = strings.v120.backupImportAction,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it.take(64) },
                    singleLine = true,
                    visualTransformation = if (passwordVisible) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { focusManager.clearFocus() }
                    ),
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) {
                                    OmniUiIcons.VisibilityOff
                                } else {
                                    OmniUiIcons.Visibility
                                },
                                contentDescription = resolvePasswordToggleDesc(resolvedLanguage, passwordVisible),
                                tint = if (passwordVisible) {
                                    if (omniColors.isDuotoneTheme) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    }
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    },
                    isError = !errorMessage.isNullOrBlank(),
                    label = { Text(strings.v120.backupPasswordLabel) },
                    supportingText = if (!errorMessage.isNullOrBlank()) {
                        { Text(errorMessage) }
                    } else null,
                    shape = fieldShape,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = password.isNotEmpty() && !isBusy,
                onClick = { onConfirmPassword(password) }
            ) {
                Text(strings.v120.backupImportAction)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.customColorCancel)
            }
        }
    )
}
