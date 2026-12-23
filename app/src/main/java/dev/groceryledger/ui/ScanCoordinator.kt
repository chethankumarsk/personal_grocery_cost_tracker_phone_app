package dev.groceryledger.ui

import android.net.Uri
import dev.groceryledger.R
import dev.groceryledger.data.scan.BillMediaPreprocessor
import dev.groceryledger.data.scan.GeminiKeyStore
import dev.groceryledger.domain.model.Categories
import dev.groceryledger.domain.model.GeminiScanModel
import dev.groceryledger.domain.model.QuantityUnit
import dev.groceryledger.domain.repository.ExpenseRepository
import dev.groceryledger.domain.repository.NewExpense
import dev.groceryledger.domain.repository.SettingsRepository
import dev.groceryledger.domain.scan.ApiKeyCheckResult
import dev.groceryledger.domain.scan.BillScanContext
import dev.groceryledger.domain.scan.BillScanFailure
import dev.groceryledger.domain.scan.BillScanNormalizer
import dev.groceryledger.domain.scan.BillScanResult
import dev.groceryledger.domain.scan.BillScanner
import dev.groceryledger.domain.scan.BillDateStatus
import dev.groceryledger.domain.scan.ExtractedBillItem
import dev.groceryledger.domain.time.DateProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

class ScanCoordinator(
    private val scope: CoroutineScope,
    private val expenseRepository: ExpenseRepository,
    private val settingsRepository: SettingsRepository,
    private val dateProvider: DateProvider,
    private val geminiKeyStore: GeminiKeyStore?,
    private val billMediaPreprocessor: BillMediaPreprocessor?,
    private val billScanner: BillScanner?,
    private val onEvent: suspend (UiEvent) -> Unit,
) {
    private val _scanState = MutableStateFlow<ScanUiState>(ScanUiState.Idle)
    val scanState: StateFlow<ScanUiState> = _scanState.asStateFlow()

    val maskedKey: StateFlow<String?> =
        geminiKeyStore?.maskedKey ?: MutableStateFlow<String?>(null).asStateFlow()

    private val _keyTestState = MutableStateFlow<KeyTestState>(KeyTestState.Idle)
    val keyTestState: StateFlow<KeyTestState> = _keyTestState.asStateFlow()

    private val tempLock = Any()
    private val pendingTempFiles = mutableListOf<File>()
    private var inFlightCaptureFile: File? = null
    private var scanJob: Job? = null
    private var keyTestJob: Job? = null
    private var nextBillId = 1L
    private var nextItemId = 1L

    fun openSourcePicker() {
        if (scanJob?.isActive == true) return
        val existingCount = synchronized(tempLock) {
            deleteInFlightCaptureLocked()
            pendingTempFiles.size
        }
        _scanState.value = if (existingCount > 0) {
            ScanUiState.CameraBatch(existingCount)
        } else {
            ScanUiState.SourcePicker(hasApiKey = hasApiKey())
        }
    }

    fun prepareCameraCapture(): Uri? {
        val preprocessor = billMediaPreprocessor ?: return null
        return try {
            val file = preprocessor.createCameraCaptureFile()
            synchronized(tempLock) {
                deleteInFlightCaptureLocked()
                inFlightCaptureFile = file
            }
            preprocessor.contentUriFor(file)
        } catch (_: Exception) {
            scope.launch { onEvent(UiEvent(uiText(R.string.scan_camera_unavailable))) }
            null
        }
    }

    fun onCameraPhotoCaptured(success: Boolean) {
        val (captured, remainingCount) = synchronized(tempLock) {
            val file = inFlightCaptureFile
            inFlightCaptureFile = null
            if (success && file != null && file.exists() && file.length() > 0L) {
                pendingTempFiles += file
                file to pendingTempFiles.size
            } else {
                billMediaPreprocessor?.deleteTempFile(file)
                null to pendingTempFiles.size
            }
        }

        if (captured != null || remainingCount > 0) {
            _scanState.value = ScanUiState.CameraBatch(remainingCount)
        } else {
            _scanState.value = ScanUiState.SourcePicker(hasApiKey = hasApiKey())
        }
    }

    fun scanCapturedPhotos() {
        if (scanJob?.isActive == true) return

        val files = synchronized(tempLock) {
            deleteInFlightCaptureLocked()
            pendingTempFiles.toList().also { pendingTempFiles.clear() }
        }
        if (files.isEmpty()) {
            _scanState.value = ScanUiState.SourcePicker(hasApiKey = hasApiKey())
            return
        }

        val preprocessor = billMediaPreprocessor
        val scanner = billScanner
        if (!hasApiKey() || preprocessor == null || scanner == null) {
            files.forEach { preprocessor?.deleteTempFile(it) }
            _scanState.value = ScanUiState.Failed(
                reason = BillScanFailure.MISSING_API_KEY,
                hasApiKey = hasApiKey(),
            )
            return
        }

        scanJob = scope.launch {
            try {
                scanItems(
                    sources = files,
                    prepareMedia = { file ->
                        try {
                            preprocessor.prepare(preprocessor.contentUriFor(file))
                        } finally {
                            preprocessor.deleteTempFile(file)
                        }
                    },
                    onFinally = {
                        files.forEach { preprocessor.deleteTempFile(it) }
                    },
                    scanner = scanner,
                )
            } finally {
                if (scanJob === currentCoroutineContext()[Job]) {
                    scanJob = null
                }
            }
        }
    }

    fun scanUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (scanJob?.isActive == true) return

        sweepTempFiles()

        val preprocessor = billMediaPreprocessor
        val scanner = billScanner
        if (!hasApiKey() || preprocessor == null || scanner == null) {
            _scanState.value = ScanUiState.Failed(
                reason = BillScanFailure.MISSING_API_KEY,
                hasApiKey = hasApiKey(),
            )
            return
        }

        scanJob = scope.launch {
            try {
                scanItems(
                    sources = uris,
                    prepareMedia = { uri -> preprocessor.prepare(uri) },
                    onFinally = {},
                    scanner = scanner,
                )
            } finally {
                if (scanJob === currentCoroutineContext()[Job]) {
                    scanJob = null
                }
            }
        }
    }

    fun toggleItem(billId: Long, itemId: Long) {
        _scanState.update { state ->
            if (state !is ScanUiState.Review || state.isSaving) return@update state
            state.copy(
                bills = state.bills.map { bill ->
                    if (bill.id != billId) {
                        bill
                    } else {
                        bill.copy(
                            items = bill.items.map { item ->
                                if (item.id == itemId) item.copy(isSelected = !item.isSelected) else item
                            },
                        )
                    }
                },
            )
        }
    }

    fun updateItem(
        billId: Long,
        itemId: Long,
        name: String,
        amountPaise: Long,
        quantityMilli: Long?,
        unit: String?,
        category: String,
    ) {
        val cleanName = name.trim().take(BillScanNormalizer.MAX_ITEM_NAME_LENGTH)
        if (cleanName.isEmpty() || amountPaise <= 0L) return

        val (cleanQty, cleanUnit) = sanitizeQuantity(quantityMilli, unit)
        val cleanCategory = sanitizeCategory(category)

        var billDate: LocalDate? = null
        _scanState.update { state ->
            billDate = null
            if (state !is ScanUiState.Review || state.isSaving) return@update state
            state.copy(
                bills = state.bills.map { bill ->
                    if (bill.id != billId) {
                        bill
                    } else {
                        billDate = bill.date
                        bill.copy(
                            items = bill.items.map { item ->
                                if (item.id == itemId) {
                                    item.copy(
                                        name = cleanName,
                                        amountPaise = amountPaise,
                                        quantityMilli = cleanQty,
                                        unit = cleanUnit,
                                        category = cleanCategory,
                                    )
                                } else {
                                    item
                                }
                            },
                        )
                    }
                },
            )
        }

        billDate?.let { refreshDuplicatesForBill(billId, it) }
    }

    fun addItem(
        billId: Long,
        name: String,
        amountPaise: Long,
        quantityMilli: Long?,
        unit: String?,
        category: String,
    ) {
        val cleanName = name.trim().take(BillScanNormalizer.MAX_ITEM_NAME_LENGTH)
        if (cleanName.isEmpty() || amountPaise <= 0L) return

        val (cleanQty, cleanUnit) = sanitizeQuantity(quantityMilli, unit)
        val cleanCategory = sanitizeCategory(category)

        var billDate: LocalDate? = null
        _scanState.update { state ->
            billDate = null
            if (state !is ScanUiState.Review || state.isSaving) return@update state
            state.copy(
                bills = state.bills.map { bill ->
                    if (bill.id != billId) {
                        bill
                    } else {
                        billDate = bill.date
                        bill.copy(
                            items = bill.items + ReviewedBillItem(
                                id = nextItemId++,
                                name = cleanName,
                                amountPaise = amountPaise,
                                quantityMilli = cleanQty,
                                unit = cleanUnit,
                                category = cleanCategory,
                                isSelected = true,
                                isPossibleDuplicate = false,
                            ),
                        )
                    }
                },
            )
        }

        billDate?.let { refreshDuplicatesForBill(billId, it) }
    }

    fun removeItem(billId: Long, itemId: Long) {
        _scanState.update { state ->
            if (state !is ScanUiState.Review || state.isSaving) return@update state
            state.copy(
                bills = state.bills.map { bill ->
                    if (bill.id != billId) {
                        bill
                    } else {
                        bill.copy(items = bill.items.filterNot { it.id == itemId })
                    }
                },
            )
        }
    }

    fun updateBillDate(billId: Long, date: LocalDate) {
        val today = dateProvider.today()
        if (date.isAfter(today)) return

        var updated = false
        _scanState.update { state ->
            updated = false
            if (state !is ScanUiState.Review || state.isSaving) return@update state
            state.copy(
                bills = state.bills.map { bill ->
                    if (bill.id != billId) {
                        bill
                    } else {
                        updated = true
                        bill.copy(date = date, dateStatus = BillDateStatus.EXTRACTED)
                    }
                },
            )
        }

        if (updated) {
            refreshDuplicatesForBill(billId, date)
        }
    }

    fun saveReviewedBills() {
        val review = _scanState.value as? ScanUiState.Review ?: return
        if (review.isSaving) return

        val today = dateProvider.today()
        val expenses = review.bills.flatMap { bill ->
            val safeDate = bill.date.takeUnless { it.isAfter(today) } ?: today
            bill.items
                .filter { it.isSelected }
                .map { item ->
                    NewExpense(
                        name = item.name.trim().take(BillScanNormalizer.MAX_ITEM_NAME_LENGTH),
                        amountPaise = item.amountPaise,
                        date = safeDate,
                        category = sanitizeCategory(item.category),
                        quantityMilli = item.quantityMilli,
                        unit = item.unit,
                    )
                }
        }

        if (expenses.isEmpty()) {
            scope.launch { onEvent(UiEvent(uiText(R.string.scan_no_items_selected))) }
            return
        }

        _scanState.value = review.copy(isSaving = true)
        scope.launch {
            try {
                val added = expenseRepository.addBatch(expenses)
                _scanState.value = ScanUiState.Idle
                onEvent(UiEvent(uiPlural(R.plurals.scan_saved_summary, added, added)))
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                _scanState.update { current ->
                    if (current is ScanUiState.Review) current.copy(isSaving = false) else current
                }
                onEvent(UiEvent(uiText(R.string.scan_error_save_failed)))
            }
        }
    }

    fun cancelOrDismiss() {
        scanJob?.cancel()
        scanJob = null
        sweepTempFiles()
        _scanState.value = ScanUiState.Idle
    }

    fun saveApiKey(rawKey: String) {
        val store = geminiKeyStore ?: return
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty() || trimmed.length > GeminiKeyStore.MAX_KEY_LENGTH) {
            scope.launch { onEvent(UiEvent(uiText(R.string.gemini_key_invalid_format))) }
            return
        }

        keyTestJob?.cancel()
        keyTestJob = null
        scope.launch {
            val saved = withContext(Dispatchers.IO) { store.saveKey(trimmed) }
            if (saved) {
                _keyTestState.value = KeyTestState.Idle
            } else {
                onEvent(UiEvent(uiText(R.string.gemini_key_save_failed)))
            }
        }
    }

    fun clearApiKey() {
        val store = geminiKeyStore ?: return
        keyTestJob?.cancel()
        keyTestJob = null
        scope.launch {
            withContext(Dispatchers.IO) { store.clearKey() }
            _keyTestState.value = KeyTestState.Idle
            onEvent(UiEvent(uiText(R.string.gemini_key_removed)))
        }
    }

    fun testApiKey() {
        if (_keyTestState.value == KeyTestState.Testing) return
        val store = geminiKeyStore
        val scanner = billScanner
        if (store == null || scanner == null) {
            _keyTestState.value = KeyTestState.Failed(BillScanFailure.MISSING_API_KEY)
            return
        }

        _keyTestState.value = KeyTestState.Testing
        keyTestJob = scope.launch {
            try {
                val key = withContext(Dispatchers.IO) { store.readKey() }
                if (key.isNullOrBlank()) {
                    _keyTestState.value = KeyTestState.Failed(BillScanFailure.MISSING_API_KEY)
                    return@launch
                }
                _keyTestState.value = when (val result = scanner.validateApiKey(key)) {
                    ApiKeyCheckResult.Valid -> KeyTestState.Valid
                    is ApiKeyCheckResult.Invalid -> KeyTestState.Failed(result.reason)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                _keyTestState.value = KeyTestState.Failed(BillScanFailure.NETWORK)
            } finally {
                if (keyTestJob === currentCoroutineContext()[Job]) {
                    keyTestJob = null
                }
            }
        }
    }

    fun setScanModel(model: GeminiScanModel) {
        scope.launch { settingsRepository.setScanModel(model) }
    }

    fun clear() {
        scanJob?.cancel()
        scanJob = null
        keyTestJob?.cancel()
        keyTestJob = null
        sweepTempFiles()
    }

    private suspend fun <T> scanItems(
        sources: List<T>,
        prepareMedia: (T) -> dev.groceryledger.domain.scan.BillMediaPayload,
        onFinally: () -> Unit,
        scanner: BillScanner,
    ) {
        val reviewedBills = mutableListOf<ReviewedBill>()
        var skippedCount = 0
        var lastFailure: BillScanFailure? = null
        var lastDetail: String? = null

        try {
            val today = dateProvider.today()
            val categories = expenseRepository.observeCategories().first()
            val knownItemNames = expenseRepository
                .observeCatalogItems(query = "", limit = 100)
                .first()
                .map { it.name }
            val model = settingsRepository.settings.first().scanModel
            val context = BillScanContext(
                today = today,
                categories = categories,
                knownItemNames = knownItemNames,
                model = model,
            )

            for ((index, source) in sources.withIndex()) {
                currentCoroutineContext().ensureActive()
                _scanState.value = ScanUiState.Scanning(current = index + 1, total = sources.size)

                val payload = try {
                    withContext(Dispatchers.IO) { prepareMedia(source) }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (ex: Exception) {
                    skippedCount++
                    lastFailure = BillScanFailure.UNREADABLE_RESPONSE
                    lastDetail = ex.message
                    continue
                }

                when (val result = scanner.extractBill(payload, context)) {
                    is BillScanResult.Success -> {
                        val bill = result.bill
                        if (bill.items.isEmpty()) {
                            skippedCount++
                            lastFailure = BillScanFailure.EMPTY_BILL
                            lastDetail = null
                        } else {
                            val existing = expenseRepository.entriesForDate(bill.date)
                            val marked = BillScanNormalizer.markDuplicates(bill.items, existing)
                            reviewedBills += ReviewedBill(
                                id = nextBillId++,
                                storeName = bill.storeName,
                                date = bill.date,
                                dateStatus = bill.dateStatus,
                                printedTotalPaise = bill.printedTotalPaise,
                                ignoredFeesNote = bill.ignoredFeesNote,
                                items = marked.map { item ->
                                    ReviewedBillItem(
                                        id = nextItemId++,
                                        name = item.name,
                                        amountPaise = item.amountPaise,
                                        quantityMilli = item.quantityMilli,
                                        unit = item.unit,
                                        category = item.category,
                                        isSelected = !item.isPossibleDuplicate,
                                        isPossibleDuplicate = item.isPossibleDuplicate,
                                    )
                                },
                            )
                        }
                    }
                    is BillScanResult.Failure -> {
                        skippedCount++
                        lastFailure = result.reason
                        lastDetail = result.detail
                    }
                }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                onFinally()
            }
        }

        if (reviewedBills.isEmpty()) {
            val failure = lastFailure ?: BillScanFailure.EMPTY_BILL
            _scanState.value = ScanUiState.Failed(
                reason = failure,
                detail = lastDetail,
                hasApiKey = if (failure == BillScanFailure.MISSING_API_KEY) false else hasApiKey(),
            )
        } else {
            _scanState.value = ScanUiState.Review(
                bills = reviewedBills,
                skippedCount = skippedCount,
                isSaving = false,
            )
        }
    }

    private fun refreshDuplicatesForBill(billId: Long, targetDate: LocalDate) {
        scope.launch {
            val existing = try {
                expenseRepository.entriesForDate(targetDate)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                return@launch
            }

            _scanState.update { state ->
                if (state !is ScanUiState.Review) return@update state
                state.copy(
                    bills = state.bills.map { bill ->
                        if (bill.id != billId || bill.date != targetDate) {
                            bill
                        } else {
                            val marked = BillScanNormalizer.markDuplicates(
                                items = bill.items.map { item ->
                                    ExtractedBillItem(
                                        name = item.name,
                                        amountPaise = item.amountPaise,
                                        quantityMilli = item.quantityMilli,
                                        unit = item.unit,
                                        category = item.category,
                                        isPossibleDuplicate = item.isPossibleDuplicate,
                                    )
                                },
                                existingEntriesOnDate = existing,
                            )
                            bill.copy(
                                items = bill.items.zip(marked) { reviewed, checked ->
                                    reviewed.copy(isPossibleDuplicate = checked.isPossibleDuplicate)
                                },
                            )
                        }
                    },
                )
            }
        }
    }

    private fun hasApiKey(): Boolean = geminiKeyStore?.hasKey() == true

    private fun sweepTempFiles() {
        val preprocessor = billMediaPreprocessor ?: return
        val toDelete = synchronized(tempLock) {
            val all = pendingTempFiles.toMutableList()
            inFlightCaptureFile?.let { all += it }
            pendingTempFiles.clear()
            inFlightCaptureFile = null
            all
        }
        toDelete.forEach { preprocessor.deleteTempFile(it) }
    }

    private fun deleteInFlightCaptureLocked() {
        val stale = inFlightCaptureFile
        inFlightCaptureFile = null
        billMediaPreprocessor?.deleteTempFile(stale)
    }

    private fun sanitizeQuantity(quantityMilli: Long?, unit: String?): Pair<Long?, String?> {
        val parsedUnit = QuantityUnit.fromId(unit)
        return if (quantityMilli != null && quantityMilli > 0L && parsedUnit != null) {
            quantityMilli to parsedUnit.id
        } else {
            null to null
        }
    }

    private fun sanitizeCategory(category: String): String =
        Categories.sanitize(category) ?: Categories.UNCATEGORIZED
}
