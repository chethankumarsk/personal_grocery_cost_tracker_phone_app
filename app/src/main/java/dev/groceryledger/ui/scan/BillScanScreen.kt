package dev.groceryledger.ui.scan

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.groceryledger.R
import dev.groceryledger.domain.money.Money
import dev.groceryledger.domain.scan.BillScanFailure
import dev.groceryledger.ui.ReviewedBillItem
import dev.groceryledger.ui.ScanUiState
import kotlinx.coroutines.launch
import java.time.LocalDate

private data class ItemEditorTarget(
    val billId: Long,
    val item: ReviewedBillItem?,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BillScanScreen(
    state: ScanUiState,
    categories: List<String>,
    today: LocalDate,
    onPrepareCameraCapture: () -> Uri?,
    onCameraPhotoCaptured: (Boolean) -> Unit,
    onScanCapturedPhotos: () -> Unit,
    onScanUris: (List<Uri>) -> Unit,
    onOpenSettings: () -> Unit,
    onToggleItem: (billId: Long, itemId: Long) -> Unit,
    onUpdateItem: (billId: Long, itemId: Long, name: String, amountPaise: Long, quantityMilli: Long?, unit: String?, category: String) -> Unit,
    onAddItem: (billId: Long, name: String, amountPaise: Long, quantityMilli: Long?, unit: String?, category: String) -> Unit,
    onRemoveItem: (billId: Long, itemId: Long) -> Unit,
    onUpdateBillDate: (billId: Long, date: LocalDate) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    var showDiscardDialog by rememberSaveable { mutableStateOf(false) }
    var datePickerBillId by rememberSaveable { mutableStateOf<Long?>(null) }
    var itemEditorTarget by remember { mutableStateOf<ItemEditorTarget?>(null) }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
    ) { success ->
        onCameraPhotoCaptured(success)
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            onScanUris(uris)
        }
    }

    val launchCamera: () -> Unit = {
        val captureUri = onPrepareCameraCapture()
        if (captureUri == null) {
            coroutineScope.launch {
                snackbarHostState.showSnackbar(
                    message = context.getString(R.string.scan_camera_unavailable),
                    duration = SnackbarDuration.Short,
                )
            }
        } else {
            try {
                cameraLauncher.launch(captureUri)
            } catch (_: ActivityNotFoundException) {
                onCameraPhotoCaptured(false)
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(
                        message = context.getString(R.string.scan_camera_unavailable),
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        }
    }

    val launchDocumentPicker: () -> Unit = {
        try {
            documentPickerLauncher.launch(arrayOf("image/*", "application/pdf"))
        } catch (_: ActivityNotFoundException) {
            coroutineScope.launch {
                snackbarHostState.showSnackbar(
                    message = context.getString(R.string.scan_error_unreadable),
                    duration = SnackbarDuration.Short,
                )
            }
        }
    }

    if (state is ScanUiState.Idle) return

    val requestClose: () -> Unit = {
        when (state) {
            is ScanUiState.Review -> if (!state.isSaving) showDiscardDialog = true
            else -> onDismiss()
        }
    }

    BackHandler(enabled = true) {
        requestClose()
    }

    when (state) {
        is ScanUiState.SourcePicker -> SourcePickerContent(
            hasApiKey = state.hasApiKey,
            snackbarHostState = snackbarHostState,
            onTakePhoto = launchCamera,
            onPickFiles = launchDocumentPicker,
            onOpenSettings = onOpenSettings,
            onClose = onDismiss,
        )

        is ScanUiState.CameraBatch -> CameraBatchContent(
            capturedCount = state.capturedCount,
            snackbarHostState = snackbarHostState,
            onExtractNow = onScanCapturedPhotos,
            onSnapAnother = launchCamera,
            onClose = onDismiss,
        )

        is ScanUiState.Scanning -> ScanningContent(
            current = state.current,
            total = state.total,
            snackbarHostState = snackbarHostState,
            onCancel = onDismiss,
        )

        is ScanUiState.Failed -> FailedContent(
            state = state,
            snackbarHostState = snackbarHostState,
            onOpenSettings = onOpenSettings,
            onClose = onDismiss,
        )

        is ScanUiState.Review -> {
            ReviewContent(
                state = state,
                snackbarHostState = snackbarHostState,
                onRequestClose = requestClose,
                onPickDate = { billId -> datePickerBillId = billId },
                onToggleItem = onToggleItem,
                onEditItem = { billId, item -> itemEditorTarget = ItemEditorTarget(billId, item) },
                onAddItem = { billId -> itemEditorTarget = ItemEditorTarget(billId, null) },
                onRemoveItem = onRemoveItem,
                onSave = onSave,
            )

            datePickerBillId?.let { targetBillId ->
                val targetBill = state.bills.firstOrNull { it.id == targetBillId }
                if (targetBill != null) {
                    BillDatePickerDialog(
                        initialDate = targetBill.date,
                        today = today,
                        onDateSelected = { newDate -> onUpdateBillDate(targetBillId, newDate) },
                        onDismiss = { datePickerBillId = null },
                    )
                }
            }

            itemEditorTarget?.let { target ->
                BillItemEditDialog(
                    billId = target.billId,
                    existingItem = target.item,
                    categories = categories,
                    onConfirm = { name, amountPaise, quantityMilli, unit, category ->
                        val existing = target.item
                        if (existing == null) {
                            onAddItem(target.billId, name, amountPaise, quantityMilli, unit, category)
                        } else {
                            onUpdateItem(
                                target.billId,
                                existing.id,
                                name,
                                amountPaise,
                                quantityMilli,
                                unit,
                                category,
                            )
                        }
                        itemEditorTarget = null
                    },
                    onDismiss = { itemEditorTarget = null },
                )
            }

            if (showDiscardDialog) {
                AlertDialog(
                    onDismissRequest = { showDiscardDialog = false },
                    title = { Text(stringResource(R.string.scan_discard_title)) },
                    text = { Text(stringResource(R.string.scan_discard_message)) },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showDiscardDialog = false
                                onDismiss()
                            },
                            modifier = Modifier.testTag("scan_discard_confirm"),
                        ) {
                            Text(stringResource(R.string.discard))
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = { showDiscardDialog = false },
                            modifier = Modifier.testTag("scan_discard_cancel"),
                        ) {
                            Text(stringResource(R.string.cancel))
                        }
                    },
                )
            }
        }

        ScanUiState.Idle -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SourcePickerContent(
    hasApiKey: Boolean,
    snackbarHostState: SnackbarHostState,
    onTakePhoto: () -> Unit,
    onPickFiles: () -> Unit,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit,
) {
    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.scan_sheet_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.testTag("scan_close"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.close),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.scan_sheet_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (!hasApiKey) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Text(
                            text = stringResource(R.string.scan_setup_key_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Text(
                            text = stringResource(R.string.scan_setup_key_message),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Button(
                            onClick = onOpenSettings,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("scan_open_settings"),
                        ) {
                            Text(stringResource(R.string.scan_open_settings))
                        }
                    }
                }
            } else {
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = onTakePhoto,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .testTag("scan_take_photo"),
                ) {
                    Text(stringResource(R.string.scan_take_photo))
                }
                OutlinedButton(
                    onClick = onPickFiles,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .testTag("scan_pick_files"),
                ) {
                    Text(stringResource(R.string.scan_pick_files))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CameraBatchContent(
    capturedCount: Int,
    snackbarHostState: SnackbarHostState,
    onExtractNow: () -> Unit,
    onSnapAnother: () -> Unit,
    onClose: () -> Unit,
) {
    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.scan_batch_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.testTag("scan_close"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.close),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = pluralStringResource(R.plurals.scan_batch_count, capturedCount, capturedCount),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.scan_batch_cleanup_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(8.dp))

            Button(
                onClick = onExtractNow,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("scan_extract_now"),
            ) {
                Text(stringResource(R.string.scan_extract_now))
            }
            OutlinedButton(
                onClick = onSnapAnother,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("scan_snap_another"),
            ) {
                Text(stringResource(R.string.scan_snap_another))
            }
            TextButton(
                onClick = onClose,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.cancel))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScanningContent(
    current: Int,
    total: Int,
    snackbarHostState: SnackbarHostState,
    onCancel: () -> Unit,
) {
    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.scan_progress_title)) },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(48.dp))
            Spacer(Modifier.height(24.dp))
            Text(
                text = stringResource(R.string.scan_progress_title),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.scan_progress_item, current, total),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.scan_progress_cleanup),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))
            TextButton(
                onClick = onCancel,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.cancel))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FailedContent(
    state: ScanUiState.Failed,
    snackbarHostState: SnackbarHostState,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit,
) {
    val showSettingsButton = !state.hasApiKey ||
        state.reason == BillScanFailure.INVALID_API_KEY ||
        state.reason == BillScanFailure.MISSING_API_KEY

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.scan_failed_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.testTag("scan_close"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.close),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(40.dp),
            )
            Text(
                text = stringResource(R.string.scan_failed_title),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(state.reason.errorMessageRes()),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
            val detail = state.detail
            if (!detail.isNullOrBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }

            Spacer(Modifier.height(12.dp))

            if (showSettingsButton) {
                Button(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("scan_open_settings"),
                ) {
                    Text(stringResource(R.string.scan_open_settings))
                }
            }

            OutlinedButton(
                onClick = onClose,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.close))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReviewContent(
    state: ScanUiState.Review,
    snackbarHostState: SnackbarHostState,
    onRequestClose: () -> Unit,
    onPickDate: (billId: Long) -> Unit,
    onToggleItem: (billId: Long, itemId: Long) -> Unit,
    onEditItem: (billId: Long, item: ReviewedBillItem) -> Unit,
    onAddItem: (billId: Long) -> Unit,
    onRemoveItem: (billId: Long, itemId: Long) -> Unit,
    onSave: () -> Unit,
) {
    val selectedCount = state.bills.sumOf { bill -> bill.items.count { it.isSelected } }
    val selectedTotalPaise = state.bills.sumOf { bill ->
        bill.items.filter { it.isSelected }.sumOf { it.amountPaise }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.scan_review_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = onRequestClose,
                        enabled = !state.isSaving,
                        modifier = Modifier.testTag("scan_close"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.close),
                        )
                    }
                },
            )
        },
        bottomBar = {
            Surface(
                tonalElevation = 3.dp,
                shadowElevation = 4.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(
                            R.string.scan_selected_total,
                            Money.format(selectedTotalPaise),
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (selectedCount == 0) {
                        Text(
                            text = stringResource(R.string.scan_no_items_selected),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = onSave,
                        enabled = selectedCount > 0 && !state.isSaving,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("scan_save_button"),
                    ) {
                        if (state.isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.saving))
                        } else {
                            Text(
                                pluralStringResource(
                                    R.plurals.scan_save_count,
                                    selectedCount,
                                    selectedCount,
                                ),
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .testTag("scan_review_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.skippedCount > 0) {
                item(key = "partial_warning") {
                    AmberBadge(
                        text = pluralStringResource(
                            R.plurals.scan_partial_warning,
                            state.skippedCount,
                            state.skippedCount,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("scan_partial_warning"),
                    )
                }
            }

            itemsIndexed(
                items = state.bills,
                key = { _, bill -> bill.id },
            ) { index, bill ->
                ReviewedBillCard(
                    bill = bill,
                    billIndex = index,
                    isSaving = state.isSaving,
                    onPickDate = { onPickDate(bill.id) },
                    onToggleItem = { itemId -> onToggleItem(bill.id, itemId) },
                    onEditItem = { item -> onEditItem(bill.id, item) },
                    onRemoveItem = { itemId -> onRemoveItem(bill.id, itemId) },
                    onAddItem = { onAddItem(bill.id) },
                )
            }
        }
    }
}

private fun BillScanFailure.errorMessageRes(): Int = when (this) {
    BillScanFailure.MISSING_API_KEY -> R.string.scan_error_missing_key
    BillScanFailure.INVALID_API_KEY -> R.string.scan_error_invalid_key
    BillScanFailure.RATE_LIMITED -> R.string.scan_error_rate_limited
    BillScanFailure.NETWORK -> R.string.scan_error_network
    BillScanFailure.SERVER -> R.string.scan_error_server
    BillScanFailure.UNREADABLE_RESPONSE -> R.string.scan_error_unreadable
    BillScanFailure.EMPTY_BILL -> R.string.scan_error_empty
}
