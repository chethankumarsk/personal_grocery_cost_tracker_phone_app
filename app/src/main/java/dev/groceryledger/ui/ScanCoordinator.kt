package dev.groceryledger.ui

import android.net.Uri
import dev.groceryledger.R
import dev.groceryledger.data.scan.BillMediaPreprocessor
import dev.groceryledger.data.scan.GeminiKeyStore
import dev.groceryledger.domain.model.Categories
import dev.groceryledger.domain.model.GeminiScanModel
import dev.groceryledger.domain.model.QuantityUnit
import dev.groceryledger.domain.repository.ExpenseRepository
import dev.groceryledger.domain.repository.ItemAliasRepository
import dev.groceryledger.domain.repository.NewExpense
import dev.groceryledger.domain.repository.SettingsRepository
import dev.groceryledger.domain.scan.ApiKeyCheckResult
import dev.groceryledger.domain.scan.BillDateStatus
import dev.groceryledger.domain.scan.BillScanContext
import dev.groceryledger.domain.scan.BillScanFailure
import dev.groceryledger.domain.scan.BillScanNormalizer
import dev.groceryledger.domain.scan.BillScanResult
import dev.groceryledger.domain.scan.BillScanner
import dev.groceryledger.domain.scan.ExtractedBill
import dev.groceryledger.domain.scan.ExtractedBillItem
import dev.groceryledger.domain.scan.LiveTranscriber
import dev.groceryledger.domain.scan.LiveTranscriptionConfig
import dev.groceryledger.domain.scan.LiveTranscriptionEvent
import dev.groceryledger.domain.scan.LiveTranscriptionSession
import dev.groceryledger.domain.scan.QuickListParser
import dev.groceryledger.domain.scan.RawBillExtraction
import dev.groceryledger.domain.scan.VoiceAudioCapture
import dev.groceryledger.domain.suggestion.ItemNames
import dev.groceryledger.domain.time.DateProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicLong

class ScanCoordinator(
    private val scope: CoroutineScope,
    private val expenseRepository: ExpenseRepository,
    private val settingsRepository: SettingsRepository,
    private val dateProvider: DateProvider,
    private val geminiKeyStore: GeminiKeyStore?,
    private val billMediaPreprocessor: BillMediaPreprocessor?,
    private val billScanner: BillScanner?,
    private val onEvent: suspend (UiEvent) -> Unit,
    private val itemAliasRepository: ItemAliasRepository? = null,
    private val selectedDateProvider: () -> LocalDate = { dateProvider.today() },
    private val liveTranscriber: LiveTranscriber? = null,
    private val voiceAudioCapture: VoiceAudioCapture? = null,
) {
    private val _scanState = MutableStateFlow<ScanUiState>(ScanUiState.Idle)
    val scanState: StateFlow<ScanUiState> = _scanState.asStateFlow()

    val maskedKey: StateFlow<String?> =
        geminiKeyStore?.maskedKey ?: MutableStateFlow<String?>(null).asStateFlow()

    val learnedAliasCount: StateFlow<Int> =
        itemAliasRepository?.observeCount()
            ?.stateIn(scope, SharingStarted.WhileSubscribed(5_000), 0)
            ?: MutableStateFlow(0).asStateFlow()

    private val _keyTestState = MutableStateFlow<KeyTestState>(KeyTestState.Idle)
    val keyTestState: StateFlow<KeyTestState> = _keyTestState.asStateFlow()

    private val tempLock = Any()
    private val pendingTempFiles = mutableListOf<File>()
    private var inFlightCaptureFile: File? = null
    private var scanJob: Job? = null
    private var keyTestJob: Job? = null
    private var voiceJob: Job? = null
    private var voiceStopJob: Job? = null
    @Volatile
    private var activeVoiceSession: LiveTranscriptionSession? = null
    private val activeVoiceToken = AtomicLong(0L)
    private var nextBillId = 1L
    private var nextItemId = 1L

    fun openSourcePicker() {
        if (scanJob?.isActive == true) return
        abortLiveVoice()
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

    fun openQuickList() {
        if (scanJob?.isActive == true) return
        abortLiveVoice()
        sweepTempFiles()
        _scanState.value = ScanUiState.QuickList(hasApiKey = hasApiKey())
    }

    fun updateQuickListText(text: String) {
        _scanState.update { state ->
            if (state !is ScanUiState.QuickList ||
                state.isParsingAi ||
                state.voiceState != VoiceCaptureState.IDLE
            ) {
                return@update state
            }
            state.copy(text = text, errorRes = null, errorDetail = null)
        }
    }

    fun startLiveVoice() {
        val current = _scanState.value as? ScanUiState.QuickList ?: return
        if (current.isParsingAi ||
            current.voiceState != VoiceCaptureState.IDLE ||
            scanJob?.isActive == true
        ) {
            return
        }

        val transcriber = liveTranscriber
        val audioCapture = voiceAudioCapture
        if (!hasApiKey() || transcriber == null || audioCapture == null) {
            _scanState.value = current.copy(
                errorRes = R.string.scan_error_missing_key,
                errorDetail = null,
            )
            return
        }

        val token = activeVoiceToken.incrementAndGet()
        voiceJob?.cancel()
        voiceStopJob?.cancel()
        voiceStopJob = null

        _scanState.value = current.copy(
            voiceState = VoiceCaptureState.CONNECTING,
            interimTranscript = "",
            errorRes = null,
            errorDetail = null,
        )

        voiceJob = scope.launch {
            var session: LiveTranscriptionSession? = null
            var sendFailed = false
            try {
                val vocabulary = try {
                    expenseRepository
                        .observeCatalogItems(query = "", limit = MAX_CUSTOM_VOCABULARY_TERMS)
                        .first()
                        .map { it.name }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    emptyList()
                }

                val config = LiveTranscriptionConfig(
                    customVocabulary = vocabulary,
                    sourceText = current.text.takeIf { it.isNotBlank() },
                )

                val started = transcriber.startSession(config) { event ->
                    handleVoiceEvent(token, event)
                }

                if (activeVoiceToken.get() != token) {
                    started?.close()
                    return@launch
                }

                if (started == null) {
                    _scanState.update { state ->
                        if (state is ScanUiState.QuickList &&
                            state.voiceState == VoiceCaptureState.CONNECTING
                        ) {
                            state.copy(
                                voiceState = VoiceCaptureState.IDLE,
                                interimTranscript = "",
                            )
                        } else {
                            state
                        }
                    }
                    return@launch
                }

                session = started
                activeVoiceSession = started
                _scanState.update { state ->
                    if (state is ScanUiState.QuickList &&
                        state.voiceState == VoiceCaptureState.CONNECTING
                    ) {
                        state.copy(voiceState = VoiceCaptureState.LISTENING)
                    } else {
                        state
                    }
                }

                val completedNormally = withTimeoutOrNull(MAX_VOICE_SESSION_MS) {
                    audioCapture.streamPcm16k { chunk ->
                        if (activeVoiceToken.get() != token) {
                            throw CancellationException("Voice session closed")
                        }
                        try {
                            started.sendAudioChunk(chunk)
                        } catch (io: IOException) {
                            sendFailed = true
                            throw io
                        }
                    }
                    true
                }

                if (completedNormally == null && activeVoiceToken.get() == token) {
                    activeVoiceSession = null
                    _scanState.update { state ->
                        if (state is ScanUiState.QuickList) {
                            state.copy(voiceState = VoiceCaptureState.FINALIZING)
                        } else {
                            state
                        }
                    }
                    var endedCleanly = false
                    try {
                        started.endAudioStream()
                        endedCleanly = true
                    } catch (cancellation: CancellationException) {
                        started.close()
                        throw cancellation
                    } catch (_: Exception) {
                        started.close()
                    } finally {
                        finishVoiceSession(token, autoParse = endedCleanly)
                    }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: SecurityException) {
                if (activeVoiceToken.compareAndSet(token, token + 1L)) {
                    activeVoiceSession = null
                    session?.close()
                    _scanState.update { state ->
                        if (state is ScanUiState.QuickList) {
                            state.copy(
                                voiceState = VoiceCaptureState.IDLE,
                                interimTranscript = "",
                                errorRes = R.string.quick_list_mic_permission_denied,
                                errorDetail = null,
                            )
                        } else {
                            state
                        }
                    }
                }
            } catch (ex: IOException) {
                if (activeVoiceToken.compareAndSet(token, token + 1L)) {
                    activeVoiceSession = null
                    session?.close()
                    _scanState.update { state ->
                        if (state is ScanUiState.QuickList) {
                            state.copy(
                                voiceState = VoiceCaptureState.IDLE,
                                interimTranscript = "",
                                errorRes = if (sendFailed) {
                                    R.string.scan_error_network
                                } else {
                                    R.string.quick_list_mic_error
                                },
                                errorDetail = if (sendFailed) null else ex.message,
                            )
                        } else {
                            state
                        }
                    }
                }
            } catch (ex: Exception) {
                if (activeVoiceToken.compareAndSet(token, token + 1L)) {
                    activeVoiceSession = null
                    session?.close()
                    _scanState.update { state ->
                        if (state is ScanUiState.QuickList) {
                            state.copy(
                                voiceState = VoiceCaptureState.IDLE,
                                interimTranscript = "",
                                errorRes = R.string.quick_list_mic_error,
                                errorDetail = ex.message,
                            )
                        } else {
                            state
                        }
                    }
                }
            } finally {
                if (voiceJob === currentCoroutineContext()[Job]) {
                    voiceJob = null
                }
            }
        }
    }

    fun stopLiveVoice() {
        val current = _scanState.value as? ScanUiState.QuickList ?: return
        if (current.voiceState == VoiceCaptureState.IDLE ||
            current.voiceState == VoiceCaptureState.FINALIZING
        ) {
            return
        }

        val token = activeVoiceToken.get()
        voiceJob?.cancel()
        voiceJob = null

        val session = activeVoiceSession
        activeVoiceSession = null

        if (session == null) {
            finishVoiceSession(token, autoParse = false)
            return
        }

        _scanState.update { state ->
            if (state is ScanUiState.QuickList) {
                state.copy(voiceState = VoiceCaptureState.FINALIZING)
            } else {
                state
            }
        }

        voiceStopJob = scope.launch {
            var endedCleanly = false
            try {
                session.endAudioStream()
                endedCleanly = true
            } catch (cancellation: CancellationException) {
                session.close()
                throw cancellation
            } catch (_: Exception) {
                session.close()
            } finally {
                if (voiceStopJob === currentCoroutineContext()[Job]) {
                    voiceStopJob = null
                }
                finishVoiceSession(token, autoParse = endedCleanly)
            }
        }
    }

    fun onMicPermissionDenied() {
        _scanState.update { state ->
            if (state !is ScanUiState.QuickList) return@update state
            state.copy(
                errorRes = R.string.quick_list_mic_permission_denied,
                errorDetail = null,
            )
        }
    }

    fun parseQuickListOffline() {
        val current = _scanState.value as? ScanUiState.QuickList ?: return
        if (current.isParsingAi ||
            current.voiceState != VoiceCaptureState.IDLE ||
            scanJob?.isActive == true
        ) {
            return
        }

        val parsed = QuickListParser.parse(current.text)
        if (parsed.items.isEmpty()) {
            _scanState.value = current.copy(
                errorRes = R.string.quick_list_parse_empty,
                errorDetail = null,
            )
            return
        }

        scanJob = scope.launch {
            try {
                val today = dateProvider.today()
                val targetDate = selectedDateProvider().takeUnless { it.isAfter(today) } ?: today
                val context = buildScanContext(today)
                val normalized = BillScanNormalizer.normalize(
                    RawBillExtraction(
                        dateRaw = targetDate.toString(),
                        items = parsed.items,
                    ),
                    context,
                )
                if (normalized.items.isEmpty()) {
                    _scanState.update { state ->
                        if (state is ScanUiState.QuickList) {
                            state.copy(
                                errorRes = R.string.quick_list_parse_empty,
                                errorDetail = null,
                            )
                        } else {
                            state
                        }
                    }
                    return@launch
                }

                val existing = expenseRepository.entriesForDate(normalized.date)
                val marked = BillScanNormalizer.markDuplicates(normalized.items, existing)
                _scanState.value = ScanUiState.Review(
                    bills = listOf(normalized.toReviewedBill(marked)),
                    skippedCount = parsed.unparsedLines.size,
                    isSaving = false,
                )
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (ex: Exception) {
                _scanState.update { state ->
                    if (state is ScanUiState.QuickList) {
                        state.copy(
                            errorRes = R.string.scan_error_unreadable,
                            errorDetail = ex.message,
                        )
                    } else {
                        state
                    }
                }
            } finally {
                if (scanJob === currentCoroutineContext()[Job]) {
                    scanJob = null
                }
            }
        }
    }

    fun parseQuickListWithAi() {
        val current = _scanState.value as? ScanUiState.QuickList ?: return
        if (current.isParsingAi ||
            current.voiceState != VoiceCaptureState.IDLE ||
            scanJob?.isActive == true
        ) {
            return
        }

        val text = current.text
        if (text.isBlank()) {
            _scanState.value = current.copy(
                errorRes = R.string.quick_list_parse_empty,
                errorDetail = null,
            )
            return
        }

        val scanner = billScanner
        if (!hasApiKey() || scanner == null) {
            _scanState.value = ScanUiState.Failed(
                reason = BillScanFailure.MISSING_API_KEY,
                hasApiKey = hasApiKey(),
            )
            return
        }

        _scanState.value = current.copy(isParsingAi = true, errorRes = null, errorDetail = null)
        scanJob = scope.launch {
            try {
                val context = buildScanContext(dateProvider.today())
                when (val result = scanner.extractFromText(text, context)) {
                    is BillScanResult.Success -> {
                        val bill = result.bill
                        if (bill.items.isEmpty()) {
                            _scanState.value = ScanUiState.QuickList(
                                text = text,
                                hasApiKey = hasApiKey(),
                                isParsingAi = false,
                                errorRes = R.string.quick_list_parse_empty,
                                errorDetail = null,
                            )
                        } else {
                            val existing = expenseRepository.entriesForDate(bill.date)
                            val marked = BillScanNormalizer.markDuplicates(bill.items, existing)
                            _scanState.value = ScanUiState.Review(
                                bills = listOf(bill.toReviewedBill(marked)),
                                skippedCount = 0,
                                isSaving = false,
                            )
                        }
                    }
                    is BillScanResult.Failure -> {
                        _scanState.value = ScanUiState.QuickList(
                            text = text,
                            hasApiKey = if (result.reason == BillScanFailure.MISSING_API_KEY) {
                                false
                            } else {
                                hasApiKey()
                            },
                            isParsingAi = false,
                            errorRes = result.reason.toErrorStringRes(),
                            errorDetail = result.detail,
                        )
                    }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (ex: Exception) {
                _scanState.value = ScanUiState.QuickList(
                    text = text,
                    hasApiKey = hasApiKey(),
                    isParsingAi = false,
                    errorRes = BillScanFailure.UNREADABLE_RESPONSE.toErrorStringRes(),
                    errorDetail = ex.message,
                )
            } finally {
                if (scanJob === currentCoroutineContext()[Job]) {
                    scanJob = null
                }
            }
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
                                    val nameChanged = !cleanName.equals(item.name, ignoreCase = true)
                                    item.copy(
                                        name = cleanName,
                                        amountPaise = amountPaise,
                                        quantityMilli = cleanQty,
                                        unit = cleanUnit,
                                        category = cleanCategory,
                                        rawName = item.rawName,
                                        matchedAliasFrom = if (nameChanged) null else item.matchedAliasFrom,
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
                                rawName = "",
                                matchedAliasFrom = null,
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

    fun setAllItemsSelected(billId: Long, selected: Boolean) {
        _scanState.update { state ->
            if (state !is ScanUiState.Review || state.isSaving) return@update state
            state.copy(
                bills = state.bills.map { bill ->
                    if (bill.id != billId) {
                        bill
                    } else {
                        bill.copy(items = bill.items.map { it.copy(isSelected = selected) })
                    }
                },
            )
        }
    }

    fun setCategoryForBill(billId: Long, category: String) {
        val cleanCategory = sanitizeCategory(category)
        _scanState.update { state ->
            if (state !is ScanUiState.Review || state.isSaving) return@update state
            state.copy(
                bills = state.bills.map { bill ->
                    if (bill.id != billId) {
                        bill
                    } else {
                        val hasSelected = bill.items.any { it.isSelected }
                        bill.copy(
                            items = bill.items.map { item ->
                                if (!hasSelected || item.isSelected) {
                                    item.copy(category = cleanCategory)
                                } else {
                                    item
                                }
                            },
                        )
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
                val learnedPairs = buildMap {
                    for (bill in review.bills) {
                        for (item in bill.items) {
                            if (!item.isSelected) continue
                            val raw = item.rawName.trim()
                            val finalName = item.name.trim().take(BillScanNormalizer.MAX_ITEM_NAME_LENGTH)
                            if (raw.isNotEmpty() &&
                                finalName.isNotEmpty() &&
                                ItemNames.normalize(raw) != ItemNames.normalize(finalName)
                            ) {
                                put(raw, finalName)
                            }
                        }
                    }
                }
                if (learnedPairs.isNotEmpty()) {
                    try {
                        itemAliasRepository?.saveAliases(learnedPairs)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (_: Exception) {
                        // Best-effort alias learning; expense save already succeeded.
                    }
                }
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
        abortLiveVoice()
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

    fun clearLearnedAliases() {
        val aliasRepo = itemAliasRepository ?: return
        scope.launch {
            try {
                aliasRepo.clearAll()
                onEvent(UiEvent(uiText(R.string.aliases_cleared)))
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                // Best effort; keep settings screen responsive.
            }
        }
    }

    fun clear() {
        abortLiveVoice()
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
            val context = buildScanContext(dateProvider.today())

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
                            reviewedBills += bill.toReviewedBill(marked)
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
                                        rawName = item.rawName,
                                        matchedAliasFrom = item.matchedAliasFrom,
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

    private suspend fun buildScanContext(today: LocalDate): BillScanContext {
        val categories = expenseRepository.observeCategories().first()
        val catalog = expenseRepository
            .observeCatalogItems(query = "", limit = 500)
            .first()
        val knownItemNames = catalog.take(100).map { it.name }
        val catalogCategories = catalog
            .filter { ItemNames.normalize(it.name).isNotEmpty() }
            .associate { ItemNames.normalize(it.name) to it.category }
        val aliases = itemAliasRepository?.getAll().orEmpty()
        val model = settingsRepository.settings.first().scanModel
        return BillScanContext(
            today = today,
            categories = categories,
            knownItemNames = knownItemNames,
            model = model,
            aliases = aliases,
            catalogCategories = catalogCategories,
        )
    }

    private fun ExtractedBill.toReviewedBill(markedItems: List<ExtractedBillItem>): ReviewedBill =
        ReviewedBill(
            id = nextBillId++,
            storeName = storeName,
            date = date,
            dateStatus = dateStatus,
            printedTotalPaise = printedTotalPaise,
            ignoredFeesNote = ignoredFeesNote,
            items = markedItems.map { item ->
                ReviewedBillItem(
                    id = nextItemId++,
                    name = item.name,
                    amountPaise = item.amountPaise,
                    quantityMilli = item.quantityMilli,
                    unit = item.unit,
                    category = item.category,
                    isSelected = !item.isPossibleDuplicate,
                    isPossibleDuplicate = item.isPossibleDuplicate,
                    rawName = item.rawName,
                    matchedAliasFrom = item.matchedAliasFrom,
                )
            },
        )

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

    private fun handleVoiceEvent(token: Long, event: LiveTranscriptionEvent) {
        if (activeVoiceToken.get() != token) return
        when (event) {
            LiveTranscriptionEvent.Ready -> {
                _scanState.update { state ->
                    if (state is ScanUiState.QuickList &&
                        state.voiceState == VoiceCaptureState.CONNECTING
                    ) {
                        state.copy(voiceState = VoiceCaptureState.LISTENING)
                    } else {
                        state
                    }
                }
            }
            is LiveTranscriptionEvent.Interim -> {
                _scanState.update { state ->
                    if (state is ScanUiState.QuickList &&
                        state.voiceState != VoiceCaptureState.IDLE
                    ) {
                        state.copy(interimTranscript = event.text)
                    } else {
                        state
                    }
                }
            }
            is LiveTranscriptionEvent.Final -> {
                // SMART mode returns the full cumulative session transcript; replace buffer.
                _scanState.update { state ->
                    if (state is ScanUiState.QuickList) {
                        state.copy(
                            text = event.text,
                            interimTranscript = "",
                        )
                    } else {
                        state
                    }
                }
            }
            is LiveTranscriptionEvent.Failed -> {
                if (activeVoiceToken.compareAndSet(token, token + 1L)) {
                    voiceJob?.cancel()
                    voiceJob = null
                    val session = activeVoiceSession
                    activeVoiceSession = null
                    session?.close()
                    _scanState.update { state ->
                        if (state is ScanUiState.QuickList) {
                            state.copy(
                                voiceState = VoiceCaptureState.IDLE,
                                interimTranscript = "",
                                errorRes = event.reason.toErrorStringRes(),
                                errorDetail = event.detail,
                            )
                        } else {
                            state
                        }
                    }
                }
            }
            LiveTranscriptionEvent.Closed -> {
                val current = _scanState.value
                if (current is ScanUiState.QuickList &&
                    current.voiceState != VoiceCaptureState.FINALIZING &&
                    activeVoiceToken.compareAndSet(token, token + 1L)
                ) {
                    val wasListening = current.voiceState == VoiceCaptureState.LISTENING
                    voiceJob?.cancel()
                    voiceJob = null
                    activeVoiceSession = null
                    var shouldAutoParse = false
                    _scanState.update { state ->
                        if (state is ScanUiState.QuickList) {
                            shouldAutoParse = wasListening &&
                                state.text.isNotBlank() &&
                                state.errorRes == null &&
                                hasApiKey() &&
                                billScanner != null
                            state.copy(
                                voiceState = VoiceCaptureState.IDLE,
                                interimTranscript = "",
                            )
                        } else {
                            state
                        }
                    }
                    if (shouldAutoParse) {
                        scope.launch { parseQuickListWithAi() }
                    }
                }
            }
        }
    }

    private fun finishVoiceSession(token: Long, autoParse: Boolean) {
        if (!activeVoiceToken.compareAndSet(token, token + 1L)) return
        var shouldAutoParse = false
        _scanState.update { state ->
            if (state is ScanUiState.QuickList) {
                shouldAutoParse = autoParse &&
                    state.text.isNotBlank() &&
                    state.errorRes == null &&
                    hasApiKey() &&
                    billScanner != null
                state.copy(
                    voiceState = VoiceCaptureState.IDLE,
                    interimTranscript = "",
                )
            } else {
                state
            }
        }
        if (shouldAutoParse) {
            parseQuickListWithAi()
        }
    }

    private fun abortLiveVoice() {
        activeVoiceToken.incrementAndGet()
        voiceJob?.cancel()
        voiceJob = null
        voiceStopJob?.cancel()
        voiceStopJob = null
        val session = activeVoiceSession
        activeVoiceSession = null
        session?.close()
    }

    private fun BillScanFailure.toErrorStringRes(): Int = when (this) {
        BillScanFailure.MISSING_API_KEY -> R.string.scan_error_missing_key
        BillScanFailure.INVALID_API_KEY -> R.string.scan_error_invalid_key
        BillScanFailure.RATE_LIMITED -> R.string.scan_error_rate_limited
        BillScanFailure.NETWORK -> R.string.scan_error_network
        BillScanFailure.SERVER -> R.string.scan_error_server
        BillScanFailure.UNREADABLE_RESPONSE -> R.string.scan_error_unreadable
        BillScanFailure.EMPTY_BILL -> R.string.scan_error_empty
    }

    private companion object {
        const val MAX_CUSTOM_VOCABULARY_TERMS = 100
        /** Stop gracefully before gemini-transcribe-live-1's 10-minute streaming limit. */
        const val MAX_VOICE_SESSION_MS = 9 * 60 * 1_000L
    }
}
