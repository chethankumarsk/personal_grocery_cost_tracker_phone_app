package dev.groceryledger.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import dev.groceryledger.R
import dev.groceryledger.data.csv.ImportRowErrorReason
import dev.groceryledger.domain.model.Categories
import dev.groceryledger.domain.money.Money
import dev.groceryledger.domain.money.MoneyParseResult
import dev.groceryledger.ui.ImportFailureReason
import dev.groceryledger.ui.ImportPreviewUiState

@Composable
internal fun BudgetDialog(
    initialText: String,
    onSave: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var budgetText by rememberSaveable(initialText) { mutableStateOf(initialText) }
    var budgetInvalid by rememberSaveable(initialText) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .padding(horizontal = 24.dp)
            .widthIn(max = 560.dp),
        title = { Text(stringResource(R.string.set_monthly_budget)) },
        text = {
            Column {
                OutlinedTextField(
                    value = budgetText,
                    onValueChange = { value ->
                        budgetText = value
                            .filter { it.isDigit() || it == '.' }
                            .take(12)
                        budgetInvalid = false
                    },
                    label = { Text(stringResource(R.string.amount)) },
                    prefix = { Text(stringResource(R.string.currency_symbol)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = budgetInvalid,
                    supportingText = if (budgetInvalid) {
                        { Text(stringResource(R.string.budget_invalid)) }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val parsed = Money.parse(budgetText)
                    if (parsed is MoneyParseResult.Valid && parsed.paise > 0L) {
                        onSave(parsed.paise)
                    } else {
                        budgetInvalid = true
                    }
                },
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

private const val MAX_GEMINI_KEY_LENGTH = 256

@Composable
internal fun GeminiKeyDialog(
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    // Keep the raw key out of saved instance state.
    var apiKeyText by remember { mutableStateOf("") }
    var invalidFormat by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .padding(horizontal = 24.dp)
            .widthIn(max = 560.dp),
        title = { Text(stringResource(R.string.gemini_key_dialog_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = apiKeyText,
                    onValueChange = { value ->
                        apiKeyText = value.take(MAX_GEMINI_KEY_LENGTH + 1)
                        invalidFormat = false
                    },
                    label = { Text(stringResource(R.string.gemini_api_key)) },
                    placeholder = { Text(stringResource(R.string.gemini_key_dialog_hint)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                    ),
                    isError = invalidFormat,
                    supportingText = if (invalidFormat) {
                        { Text(stringResource(R.string.gemini_key_invalid_format)) }
                    } else {
                        null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gemini_key_input"),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val trimmed = apiKeyText.trim()
                    if (
                        trimmed.isNotEmpty() &&
                        trimmed.length <= MAX_GEMINI_KEY_LENGTH &&
                        trimmed.none(Char::isWhitespace)
                    ) {
                        onSave(trimmed)
                    } else {
                        invalidFormat = true
                    }
                },
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
internal fun DeleteAllDialog(
    onExportFirst: () -> Unit,
    onConfirmDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_all_title)) },
        text = {
            Column {
                Text(stringResource(R.string.delete_all_message))
                TextButton(
                    onClick = onExportFirst,
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    Text(stringResource(R.string.export_first))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirmDelete,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            ) {
                Text(stringResource(R.string.delete_all_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
internal fun RenameCategoryDialog(
    targetName: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var newName by rememberSaveable(targetName) { mutableStateOf(targetName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .padding(horizontal = 24.dp)
            .widthIn(max = 560.dp),
        title = { Text(stringResource(R.string.rename_category)) },
        text = {
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it.take(Categories.MAX_NAME_LENGTH) },
                label = { Text(stringResource(R.string.category_name)) },
                singleLine = true,
                isError = newName.isBlank(),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(newName) },
                enabled = newName.isNotBlank(),
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
internal fun DeleteCategoryDialog(
    targetName: String,
    onConfirmDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_category_title, targetName)) },
        text = { Text(stringResource(R.string.delete_category_message)) },
        confirmButton = {
            TextButton(
                onClick = onConfirmDelete,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            ) {
                Text(stringResource(R.string.delete))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
internal fun ImportPreviewDialog(
    preview: ImportPreviewUiState,
    isImportBusy: Boolean,
    onConfirmImport: () -> Unit,
    onCancelImport: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancelImport,
        title = { Text(stringResource(R.string.import_title)) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 340.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = stringResource(
                        R.string.import_preview_summary,
                        preview.newCount,
                        preview.duplicateCount,
                        preview.errors.size,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )

                if (preview.errors.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.import_errors_heading),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    preview.errors.take(6).forEach { error ->
                        Text(
                            text = stringResource(
                                R.string.import_error_line,
                                error.line,
                                stringResource(error.reason.labelRes()),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    if (preview.errors.size > 6) {
                        Text(
                            text = stringResource(
                                R.string.import_error_more,
                                preview.errors.size - 6,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (preview.newCount > 0) {
                TextButton(
                    onClick = onConfirmImport,
                    enabled = !isImportBusy,
                ) {
                    Text(stringResource(R.string.import_confirm))
                }
            } else {
                TextButton(onClick = onCancelImport) {
                    Text(stringResource(R.string.close))
                }
            }
        },
        dismissButton = {
            if (preview.newCount > 0) {
                TextButton(onClick = onCancelImport) {
                    Text(stringResource(R.string.cancel))
                }
            }
        },
    )
}

@Composable
internal fun ImportFailureDialog(
    failure: ImportFailureReason,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.import_failed_title)) },
        text = {
            Text(
                stringResource(
                    when (failure) {
                        ImportFailureReason.BAD_HEADER -> R.string.import_bad_header
                        ImportFailureReason.NEWER_VERSION -> R.string.import_newer_version
                        ImportFailureReason.UNREADABLE -> R.string.import_unreadable
                    },
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        },
    )
}

private fun ImportRowErrorReason.labelRes(): Int = when (this) {
    ImportRowErrorReason.INVALID_UID -> R.string.import_reason_invalid_uid
    ImportRowErrorReason.INVALID_DATE -> R.string.import_reason_invalid_date
    ImportRowErrorReason.FUTURE_DATE -> R.string.import_reason_future_date
    ImportRowErrorReason.INVALID_NAME -> R.string.import_reason_invalid_name
    ImportRowErrorReason.INVALID_AMOUNT -> R.string.import_reason_invalid_amount
    ImportRowErrorReason.INVALID_QUANTITY -> R.string.import_reason_invalid_quantity
    ImportRowErrorReason.INVALID_UNIT -> R.string.import_reason_invalid_unit
    ImportRowErrorReason.COLUMN_COUNT -> R.string.import_reason_column_count
    ImportRowErrorReason.INVALID_VERSION -> R.string.import_reason_invalid_version
}
