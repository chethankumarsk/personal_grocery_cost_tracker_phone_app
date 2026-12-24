package dev.groceryledger.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.groceryledger.BuildConfig
import dev.groceryledger.R
import dev.groceryledger.domain.model.AppSettings
import dev.groceryledger.domain.model.GeminiScanModel
import dev.groceryledger.domain.model.ThemeMode
import dev.groceryledger.domain.model.WeekStart
import dev.groceryledger.domain.money.Money
import dev.groceryledger.domain.scan.BillScanFailure
import dev.groceryledger.ui.ImportFailureReason
import dev.groceryledger.ui.ImportPreviewUiState
import dev.groceryledger.ui.KeyTestState
import dev.groceryledger.ui.UpdateUiState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    today: java.time.LocalDate,
    categories: List<String>,
    importPreview: ImportPreviewUiState?,
    importFailure: ImportFailureReason?,
    isImportBusy: Boolean,
    updateState: UpdateUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onWeekStartChange: (WeekStart) -> Unit,
    onThemeChange: (ThemeMode) -> Unit,
    onBudgetChange: (Long?) -> Unit,
    onRenameCategory: (String, String) -> Unit,
    onDeleteCategory: (String) -> Unit,
    onExport: (Uri) -> Unit,
    onImport: (Uri) -> Unit,
    onConfirmImport: () -> Unit,
    onCancelImport: () -> Unit,
    onDismissImportFailure: () -> Unit,
    onDeleteAll: () -> Unit,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onInstallUpdate: () -> Unit,
    onCancelUpdateDownload: () -> Unit,
    onDismissUpdate: () -> Unit,
    maskedGeminiKey: String? = null,
    geminiKeyTestState: KeyTestState = KeyTestState.Idle,
    onSaveGeminiKey: (String) -> Unit = {},
    onClearGeminiKey: () -> Unit = {},
    onTestGeminiKey: () -> Unit = {},
    onScanModelChange: (GeminiScanModel) -> Unit = {},
    learnedAliasCount: Int = 0,
    onClearLearnedAliases: () -> Unit = {},
) {
    var showDeleteDialog by rememberSaveable { mutableStateOf(false) }
    var renameTarget by rememberSaveable { mutableStateOf("") }
    var deleteTarget by rememberSaveable { mutableStateOf("") }
    var showBudgetDialog by rememberSaveable { mutableStateOf(false) }
    var budgetInitialText by rememberSaveable { mutableStateOf("") }
    var showGeminiKeyDialog by rememberSaveable { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        uri?.let(onExport)
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri?.let(onImport)
    }

    val launchExport = {
        exportLauncher.launch("grocery-spending-$today.csv")
    }

    val context = LocalContext.current
    val isCheckingForUpdates = updateState == UpdateUiState.Checking
    val isDownloadingUpdate = updateState is UpdateUiState.Downloading

    val installSettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        // Returning from the permission screen: retry the install, which now succeeds if the
        // user granted the permission (and simply shows the dialog again if they did not).
        onInstallUpdate()
    }
    val openInstallSettings = {
        val packageUri = Uri.parse("package:${context.packageName}")
        val launched = runCatching {
            installSettingsLauncher.launch(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, packageUri),
            )
        }.isSuccess
        if (!launched) {
            runCatching {
                installSettingsLauncher.launch(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri),
                )
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            SectionHeader(stringResource(R.string.settings_general))

            Text(
                text = stringResource(R.string.week_starts_on),
                style = MaterialTheme.typography.titleSmall,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                WeekStart.entries.forEach { weekStart ->
                    FilterChip(
                        selected = settings.weekStart == weekStart,
                        onClick = { onWeekStartChange(weekStart) },
                        label = {
                            Text(
                                stringResource(
                                    when (weekStart) {
                                        WeekStart.MONDAY -> R.string.monday
                                        WeekStart.SUNDAY -> R.string.sunday
                                    },
                                ),
                            )
                        },
                    )
                }
            }
            Text(
                text = stringResource(R.string.week_start_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 20.dp))

            SectionHeader(stringResource(R.string.settings_appearance))

            Text(
                text = stringResource(R.string.theme),
                style = MaterialTheme.typography.titleSmall,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemeMode.entries.forEach { theme ->
                    FilterChip(
                        selected = settings.theme == theme,
                        onClick = { onThemeChange(theme) },
                        label = {
                            Text(
                                stringResource(
                                    when (theme) {
                                        ThemeMode.SYSTEM -> R.string.theme_system
                                        ThemeMode.LIGHT -> R.string.theme_light
                                        ThemeMode.DARK -> R.string.theme_dark
                                    },
                                ),
                            )
                        },
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 20.dp))

            SectionHeader(stringResource(R.string.settings_budget))

            Text(
                text = stringResource(R.string.monthly_budget),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = settings.monthlyBudgetPaise?.let { budget ->
                    stringResource(R.string.monthly_budget_value, Money.format(budget))
                } ?: stringResource(R.string.monthly_budget_not_set),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    onClick = {
                        budgetInitialText = settings.monthlyBudgetPaise
                            ?.let { Money.formatEditable(it) }
                            .orEmpty()
                        showBudgetDialog = true
                    },
                ) {
                    Text(
                        stringResource(
                            if (settings.monthlyBudgetPaise == null) {
                                R.string.set_budget
                            } else {
                                R.string.change_budget
                            },
                        ),
                    )
                }
                if (settings.monthlyBudgetPaise != null) {
                    TextButton(onClick = { onBudgetChange(null) }) {
                        Text(stringResource(R.string.clear_budget))
                    }
                }
            }
            Text(
                text = stringResource(R.string.monthly_budget_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 20.dp))

            SectionHeader(stringResource(R.string.settings_categories))

            Text(
                text = stringResource(R.string.categories_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (categories.isEmpty()) {
                Text(
                    text = stringResource(R.string.categories_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            categories.forEach { category ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = category,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { renameTarget = category }) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = stringResource(
                                R.string.rename_category_of,
                                category,
                            ),
                        )
                    }
                    IconButton(onClick = { deleteTarget = category }) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = stringResource(
                                R.string.delete_category_of,
                                category,
                            ),
                        )
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 20.dp))

            SectionHeader(stringResource(R.string.settings_ai_scan))

            Text(
                text = stringResource(R.string.ai_scan_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text(
                text = stringResource(R.string.gemini_api_key),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 12.dp),
            )
            Text(
                text = maskedGeminiKey?.let { key ->
                    stringResource(R.string.gemini_key_saved, key)
                } ?: stringResource(R.string.gemini_key_not_set),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )

            val isTestingGeminiKey = geminiKeyTestState is KeyTestState.Testing
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(onClick = { showGeminiKeyDialog = true }) {
                    Text(
                        stringResource(
                            if (maskedGeminiKey == null) {
                                R.string.gemini_key_set
                            } else {
                                R.string.gemini_key_change
                            },
                        ),
                    )
                }
                if (maskedGeminiKey != null) {
                    TextButton(
                        onClick = onTestGeminiKey,
                        enabled = !isTestingGeminiKey,
                    ) {
                        if (isTestingGeminiKey) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            stringResource(
                                if (isTestingGeminiKey) {
                                    R.string.gemini_key_testing
                                } else {
                                    R.string.gemini_key_test
                                },
                            ),
                        )
                    }
                    TextButton(
                        onClick = onClearGeminiKey,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) {
                        Text(stringResource(R.string.gemini_key_remove))
                    }
                }
            }

            when (geminiKeyTestState) {
                KeyTestState.Valid -> Text(
                    text = stringResource(R.string.gemini_key_valid),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 4.dp),
                )
                is KeyTestState.Failed -> Text(
                    text = stringResource(geminiKeyTestState.reason.keyTestErrorRes()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp),
                )
                KeyTestState.Idle, KeyTestState.Testing -> Unit
            }

            Text(
                text = stringResource(R.string.gemini_key_privacy),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )

            Text(
                text = stringResource(R.string.gemini_model_label),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 16.dp),
            )
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                GeminiScanModel.entries.forEach { model ->
                    FilterChip(
                        selected = settings.scanModel == model,
                        onClick = { onScanModelChange(model) },
                        label = {
                            Text(
                                stringResource(
                                    when (model) {
                                        GeminiScanModel.HELIUM -> R.string.gemini_model_helium
                                        GeminiScanModel.FLASH_LITE -> R.string.gemini_model_flash_lite
                                    },
                                ),
                            )
                        },
                    )
                }
            }
            Text(
                text = stringResource(R.string.gemini_model_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )

            Text(
                text = stringResource(R.string.learned_names_label),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 16.dp),
            )
            Text(
                text = if (learnedAliasCount > 0) {
                    pluralStringResource(
                        R.plurals.learned_names_count,
                        learnedAliasCount,
                        learnedAliasCount,
                    )
                } else {
                    stringResource(R.string.learned_names_empty)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            if (learnedAliasCount > 0) {
                TextButton(
                    onClick = onClearLearnedAliases,
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .testTag("settings_clear_aliases"),
                ) {
                    Text(stringResource(R.string.clear_learned_names))
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 20.dp))

            SectionHeader(stringResource(R.string.settings_data))

            Text(
                text = stringResource(R.string.backup_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (isImportBusy) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                )
            }

            OutlinedButton(
                onClick = launchExport,
                enabled = !isImportBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
            ) {
                Text(stringResource(R.string.export_csv))
            }

            OutlinedButton(
                onClick = {
                    importLauncher.launch(
                        arrayOf("text/*", "application/csv", "application/octet-stream"),
                    )
                },
                enabled = !isImportBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            ) {
                Text(stringResource(R.string.import_csv))
            }

            TextButton(
                onClick = { showDeleteDialog = true },
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            ) {
                Text(stringResource(R.string.delete_all_data))
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 20.dp))

            SectionHeader(stringResource(R.string.settings_updates))

            Text(
                text = stringResource(R.string.update_check_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (isCheckingForUpdates) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                )
            }

            OutlinedButton(
                onClick = onCheckForUpdates,
                enabled = !isCheckingForUpdates && !isDownloadingUpdate,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
            ) {
                if (isCheckingForUpdates) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                }
                Text(
                    stringResource(
                        if (isCheckingForUpdates) {
                            R.string.checking_for_updates
                        } else {
                            R.string.check_for_updates
                        },
                    ),
                )
            }

            Text(
                text = stringResource(R.string.current_version, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 20.dp))

            SectionHeader(stringResource(R.string.settings_about))

            Text(
                text = stringResource(R.string.about_privacy),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.version_label, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp, bottom = 24.dp),
            )
        }
    }

    if (showBudgetDialog) {
        BudgetDialog(
            initialText = budgetInitialText,
            onSave = { paise ->
                onBudgetChange(paise)
                showBudgetDialog = false
            },
            onDismiss = { showBudgetDialog = false },
        )
    }

    if (showGeminiKeyDialog) {
        GeminiKeyDialog(
            onSave = { key ->
                onSaveGeminiKey(key)
                showGeminiKeyDialog = false
            },
            onDismiss = { showGeminiKeyDialog = false },
        )
    }

    if (showDeleteDialog) {
        DeleteAllDialog(
            onExportFirst = {
                showDeleteDialog = false
                launchExport()
            },
            onConfirmDelete = {
                showDeleteDialog = false
                onDeleteAll()
            },
            onDismiss = { showDeleteDialog = false },
        )
    }

    if (renameTarget.isNotEmpty()) {
        RenameCategoryDialog(
            targetName = renameTarget,
            onSave = { newName ->
                onRenameCategory(renameTarget, newName)
                renameTarget = ""
            },
            onDismiss = { renameTarget = "" },
        )
    }

    if (deleteTarget.isNotEmpty()) {
        DeleteCategoryDialog(
            targetName = deleteTarget,
            onConfirmDelete = {
                onDeleteCategory(deleteTarget)
                deleteTarget = ""
            },
            onDismiss = { deleteTarget = "" },
        )
    }

    importPreview?.let { preview ->
        ImportPreviewDialog(
            preview = preview,
            isImportBusy = isImportBusy,
            onConfirmImport = onConfirmImport,
            onCancelImport = onCancelImport,
        )
    }

    importFailure?.let { failure ->
        ImportFailureDialog(
            failure = failure,
            onDismiss = onDismissImportFailure,
        )
    }

    UpdateDialogs(
        updateState = updateState,
        onCheckForUpdates = onCheckForUpdates,
        onDownloadUpdate = onDownloadUpdate,
        onCancelUpdateDownload = onCancelUpdateDownload,
        onDismissUpdate = onDismissUpdate,
        onOpenInstallSettings = openInstallSettings,
    )
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(bottom = 10.dp),
    )
}

private fun BillScanFailure.keyTestErrorRes(): Int = when (this) {
    BillScanFailure.MISSING_API_KEY -> R.string.scan_error_missing_key
    BillScanFailure.INVALID_API_KEY -> R.string.gemini_key_invalid
    BillScanFailure.RATE_LIMITED -> R.string.scan_error_rate_limited
    BillScanFailure.NETWORK -> R.string.scan_error_network
    BillScanFailure.SERVER -> R.string.scan_error_server
    BillScanFailure.UNREADABLE_RESPONSE -> R.string.scan_error_unreadable
    BillScanFailure.EMPTY_BILL -> R.string.scan_error_empty
}
