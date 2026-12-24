package dev.groceryledger.ui

import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import dev.groceryledger.AppContainer
import dev.groceryledger.R
import dev.groceryledger.data.backup.CsvBackupManager
import dev.groceryledger.data.scan.BillMediaPreprocessor
import dev.groceryledger.data.scan.GeminiKeyStore
import dev.groceryledger.data.update.ApkDownloader
import dev.groceryledger.data.update.ApkInstaller
import dev.groceryledger.data.update.ApkVerifier
import dev.groceryledger.data.update.UpdateChecker
import dev.groceryledger.domain.date.DateRange
import dev.groceryledger.domain.date.DateRanges
import dev.groceryledger.domain.model.AppSettings
import dev.groceryledger.domain.model.Categories
import dev.groceryledger.domain.model.Expense
import dev.groceryledger.domain.model.GeminiScanModel
import dev.groceryledger.domain.model.ItemSuggestion
import dev.groceryledger.domain.model.Quantities
import dev.groceryledger.domain.model.QuantityUnit
import dev.groceryledger.domain.model.RecentItem
import dev.groceryledger.domain.model.ShoppingItem
import dev.groceryledger.domain.model.SpendingSummary
import dev.groceryledger.domain.model.ThemeMode
import dev.groceryledger.domain.model.WeekStart
import dev.groceryledger.domain.money.Money
import dev.groceryledger.domain.money.MoneyParseResult
import dev.groceryledger.domain.repository.ExpenseRepository
import dev.groceryledger.domain.repository.ItemAliasRepository
import dev.groceryledger.domain.repository.SettingsRepository
import dev.groceryledger.domain.repository.ShoppingListRepository
import dev.groceryledger.domain.scan.BillScanner
import dev.groceryledger.domain.scan.LiveTranscriber
import dev.groceryledger.domain.scan.VoiceAudioCapture
import dev.groceryledger.domain.shopping.ShoppingListConverter
import dev.groceryledger.domain.time.DateProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class MainViewModel(
    private val repository: ExpenseRepository,
    private val shoppingListRepository: ShoppingListRepository,
    private val shoppingListConverter: ShoppingListConverter,
    private val settingsRepository: SettingsRepository,
    backupManager: CsvBackupManager,
    updateChecker: UpdateChecker,
    apkDownloader: ApkDownloader,
    apkVerifier: ApkVerifier,
    apkInstaller: ApkInstaller,
    private val dateProvider: DateProvider,
    private val savedStateHandle: SavedStateHandle,
    geminiKeyStore: GeminiKeyStore? = null,
    billMediaPreprocessor: BillMediaPreprocessor? = null,
    billScanner: BillScanner? = null,
    private val itemAliasRepository: ItemAliasRepository? = null,
    liveTranscriber: LiveTranscriber? = null,
    voiceAudioCapture: VoiceAudioCapture? = null,
) : ViewModel() {

    private val initialToday = dateProvider.today()
    private val restoredDate = savedStateHandle.get<String>(KEY_SELECTED_DATE)
        ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        ?.takeUnless { it.isAfter(initialToday) }

    private val _today = MutableStateFlow(initialToday)
    private val _selectedDate = MutableStateFlow(restoredDate ?: initialToday)
    private val _visibleMonth = MutableStateFlow(YearMonth.from(_selectedDate.value))
    private val _categoryFilter = MutableStateFlow(
        savedStateHandle.get<String>(KEY_CATEGORY_FILTER)?.takeIf { it.isNotBlank() },
    )
    private val _isDaySheetOpen = MutableStateFlow(false)
    private val _editor = MutableStateFlow<EditorUiState?>(null)
    private val _priceHistoryTarget = MutableStateFlow(restoredPriceHistoryTarget())
    private val _shoppingQuery = MutableStateFlow("")
    private val _searchQuery = MutableStateFlow("")
    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 16)

    private var lastSaveCompletedAtMs = 0L

    private val backupCoordinator = BackupCoordinator(
        backupManager = backupManager,
        scope = viewModelScope,
        onEvent = { _events.emit(it) },
    )
    private val updateCoordinator = UpdateCoordinator(
        updateChecker = updateChecker,
        apkDownloader = apkDownloader,
        apkVerifier = apkVerifier,
        apkInstaller = apkInstaller,
        scope = viewModelScope,
        onEvent = { _events.tryEmit(it) },
    )
    private val scanCoordinator = ScanCoordinator(
        scope = viewModelScope,
        expenseRepository = repository,
        settingsRepository = settingsRepository,
        dateProvider = dateProvider,
        geminiKeyStore = geminiKeyStore,
        billMediaPreprocessor = billMediaPreprocessor,
        billScanner = billScanner,
        onEvent = { _events.emit(it) },
        itemAliasRepository = itemAliasRepository,
        selectedDateProvider = { _selectedDate.value },
        liveTranscriber = liveTranscriber,
        voiceAudioCapture = voiceAudioCapture,
    )

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val editor: StateFlow<EditorUiState?> = _editor.asStateFlow()
    val isDaySheetOpen: StateFlow<Boolean> = _isDaySheetOpen.asStateFlow()
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    /** Open price-history sheet; null when closed. */
    val priceHistory: StateFlow<PriceHistoryUiState?> = _priceHistoryTarget
        .flatMapLatest { target ->
            if (target == null) {
                flowOf(null as PriceHistoryUiState?)
            } else {
                repository.observePriceHistory(target.name).map { history ->
                    PriceHistoryUiState(
                        name = target.name,
                        history = history,
                        returnToDaySheet = target.returnToDaySheet,
                    )
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val importPreview: StateFlow<ImportPreviewUiState?> = backupCoordinator.importPreview
    val importFailure: StateFlow<ImportFailureReason?> = backupCoordinator.importFailure
    val isImportBusy: StateFlow<Boolean> = backupCoordinator.isImportBusy
    val updateState: StateFlow<UpdateUiState> = updateCoordinator.updateState
    val scanState: StateFlow<ScanUiState> = scanCoordinator.scanState
    val maskedGeminiKey: StateFlow<String?> = scanCoordinator.maskedKey
    val geminiKeyTestState: StateFlow<KeyTestState> = scanCoordinator.keyTestState
    val learnedAliasCount: StateFlow<Int> = scanCoordinator.learnedAliasCount
    val events = _events.asSharedFlow()

    /** Picker list; [Categories.UNCATEGORIZED] is prepended by the UI. */
    val categories: StateFlow<List<String>> = repository.observeCategories()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val suggestions: StateFlow<List<ItemSuggestion>> = _editor
        .map { it?.name.orEmpty() }
        .distinctUntilChanged()
        .debounce(120)
        .flatMapLatest { name ->
            if (name.trim().length >= 2 && _editor.value != null) {
                repository.observeSuggestions(name)
            } else {
                flowOf(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val shoppingSuggestions: StateFlow<List<ItemSuggestion>> = _shoppingQuery
        .map { it.trim() }
        .distinctUntilChanged()
        .debounce(120)
        .flatMapLatest { query ->
            if (query.length >= 2) {
                repository.observeCatalogItems(query, limit = 6)
            } else {
                flowOf(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val searchResults: StateFlow<List<ItemSuggestion>> = _searchQuery
        .map { it.trim() }
        .distinctUntilChanged()
        .debounce(100)
        .flatMapLatest { query ->
            repository.observeCatalogItems(query, limit = 200)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Quick-add chips for the add form, most recently used first. */
    val recentItems: StateFlow<List<RecentItem>> = repository.observeRecentItems()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val shoppingItems: StateFlow<List<ShoppingItem>> = shoppingListRepository.observeItems()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val calendarState: StateFlow<CalendarUiState> = combine(
        _visibleMonth,
        _selectedDate,
        _today,
        settings,
        _categoryFilter,
    ) { month, selected, today, appSettings, categoryFilter ->
        CalendarKey(month, selected, today, appSettings.weekStart, categoryFilter)
    }
        .flatMapLatest { key ->
            val gridRange = DateRanges.monthGridRange(key.month, key.weekStart)
            val weekRange = DateRanges.weekRange(key.selectedDate, key.weekStart)
            val monthRange = DateRanges.monthRange(key.month)
            val dayRange = DateRange(key.selectedDate, key.selectedDate)
            val filter = key.categoryFilter
            val monthTotals = combine(
                repository.observeTotal(monthRange, filter),
                repository.observeCategoryTotals(monthRange),
            ) { total, categories -> total to categories }

            combine(
                repository.observeDailyTotals(gridRange, filter),
                repository.observeTotal(weekRange, filter),
                monthTotals,
                repository.observeTotal(dayRange, filter),
                repository.observeEntries(key.selectedDate, filter),
            ) { dailyTotals, weekTotal, monthBreakdown, dayTotal, entries ->
                val (monthTotal, categoryTotals) = monthBreakdown
                val totalsByDate = dailyTotals.associateBy { it.date }
                val days = DateRanges.monthGridDates(key.month, key.weekStart).map { date ->
                    val total = totalsByDate[date]
                    CalendarDayUi(
                        date = date,
                        totalPaise = total?.totalPaise ?: 0L,
                        itemCount = total?.itemCount ?: 0,
                        isCurrentMonth = YearMonth.from(date) == key.month,
                        isToday = date == key.today,
                        isSelected = date == key.selectedDate,
                        isFuture = date.isAfter(key.today),
                    )
                }

                CalendarUiState(
                    visibleMonth = key.month,
                    selectedDate = key.selectedDate,
                    today = key.today,
                    weekStart = key.weekStart,
                    weekRange = weekRange,
                    monthRange = monthRange,
                    days = days,
                    summary = SpendingSummary(dayTotal, weekTotal, monthTotal),
                    selectedDay = DayDetail(
                        date = key.selectedDate,
                        entries = entries,
                        totalPaise = dayTotal,
                        itemCount = entries.size,
                    ),
                    categoryTotals = categoryTotals,
                    categoryFilter = filter,
                )
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = initialCalendarState(),
        )

    fun refreshToday() {
        val newToday = dateProvider.today()
        val oldToday = _today.value
        if (newToday == oldToday) return

        _today.value = newToday
        if (_selectedDate.value == oldToday || _selectedDate.value.isAfter(newToday)) {
            setSelection(newToday)
            _isDaySheetOpen.value = false
        }
    }

    fun previousMonth() {
        moveToMonth(_visibleMonth.value.minusMonths(1))
    }

    fun nextMonth() {
        val target = _visibleMonth.value.plusMonths(1)
        if (!target.isAfter(YearMonth.from(_today.value))) {
            moveToMonth(target)
        }
    }

    fun goToToday() {
        val today = dateProvider.today()
        _today.value = today
        setSelection(today)
        _isDaySheetOpen.value = false
    }

    fun selectDate(date: LocalDate) {
        if (date.isAfter(_today.value)) return
        setSelection(date)
        _editor.value = null
        _isDaySheetOpen.value = true
    }

    /** Null shows every category; a name (including Uncategorized) narrows the whole screen. */
    fun setCategoryFilter(category: String?) {
        val clean = category?.let { raw ->
            val normalized = Categories.normalize(raw)
            when {
                normalized.isEmpty() -> null
                normalized.equals(Categories.UNCATEGORIZED, ignoreCase = true) ->
                    Categories.UNCATEGORIZED
                normalized.length > Categories.MAX_NAME_LENGTH -> null
                else -> normalized
            }
        }
        _categoryFilter.value = clean
        if (clean == null) {
            savedStateHandle.remove<String>(KEY_CATEGORY_FILTER)
        } else {
            savedStateHandle[KEY_CATEGORY_FILTER] = clean
        }
    }

    fun closeDaySheet() {
        _isDaySheetOpen.value = false
    }

    fun openAdd(returnToDaySheet: Boolean = false) {
        if (_editor.value != null) return
        // The sheet closes the instant a save completes. A double tap (or a tap that
        // lands just as the sheet disappears) would otherwise hit the "Add item" button
        // that the sheet was covering and immediately reopen a blank form.
        if (lastSaveCompletedAtMs != 0L &&
            SystemClock.elapsedRealtime() - lastSaveCompletedAtMs < SAVE_SETTLE_MS
        ) {
            return
        }
        _isDaySheetOpen.value = false
        val date = _selectedDate.value.takeUnless { it.isAfter(_today.value) } ?: _today.value
        _editor.value = EditorUiState(
            mode = EditorMode.ADD,
            date = date,
            category = Categories.UNCATEGORIZED,
            returnToDaySheet = returnToDaySheet,
            originalDate = date,
        )
    }

    fun openEdit(expense: Expense, returnToDaySheet: Boolean = false) {
        if (_editor.value != null) return
        _isDaySheetOpen.value = false
        val amountText = Money.formatEditable(expense.amountPaise)
        val quantityText = expense.quantityMilli?.let { Quantities.format(it) }.orEmpty()
        _editor.value = EditorUiState(
            mode = EditorMode.EDIT,
            date = expense.date,
            name = expense.name,
            amountText = amountText,
            category = expense.category,
            quantityText = quantityText,
            unitId = expense.unit,
            showQuantity = expense.quantityMilli != null,
            existing = expense,
            returnToDaySheet = returnToDaySheet,
            originalName = expense.name,
            originalAmountText = amountText,
            originalDate = expense.date,
            originalCategory = expense.category,
            originalQuantityText = quantityText,
            originalUnitId = expense.unit,
        )
    }

    fun closeEditor() {
        val returnToDaySheet = _editor.value?.returnToDaySheet == true
        _editor.value = null
        if (returnToDaySheet) _isDaySheetOpen.value = true
    }

    /** Opens the price history of the item on a day-sheet row. */
    fun openPriceHistory(expense: Expense) {
        val returnToDaySheet = _isDaySheetOpen.value
        _isDaySheetOpen.value = false
        showPriceHistory(expense.name, returnToDaySheet)
    }

    /** Opens the history of an item picked outside the day sheet, e.g. from global search. */
    fun openPriceHistoryByName(name: String) {
        showPriceHistory(name, returnToDaySheet = false)
    }

    /** Opens the history of the entry currently being edited. */
    fun openPriceHistoryFromEditor() {
        val entry = _editor.value?.existing ?: return
        showPriceHistory(entry.name, returnToDaySheet = false)
    }

    fun closePriceHistory() {
        val target = _priceHistoryTarget.value
        clearPriceHistoryState()
        if (target?.returnToDaySheet == true) _isDaySheetOpen.value = true
    }

    /** Switches the editor to a purchase picked from the history list. */
    fun editFromPriceHistory(expense: Expense) {
        val target = _priceHistoryTarget.value
        clearPriceHistoryState()
        _editor.value = null
        openEdit(expense, returnToDaySheet = target?.returnToDaySheet == true)
    }

    private fun showPriceHistory(name: String, returnToDaySheet: Boolean) {
        savedStateHandle[KEY_PRICE_HISTORY_NAME] = name
        savedStateHandle[KEY_PRICE_HISTORY_RETURN_DAY] = returnToDaySheet
        _priceHistoryTarget.value = PriceHistoryTarget(name, returnToDaySheet)
    }

    private fun clearPriceHistoryState() {
        savedStateHandle.remove<String>(KEY_PRICE_HISTORY_NAME)
        savedStateHandle.remove<Boolean>(KEY_PRICE_HISTORY_RETURN_DAY)
        _priceHistoryTarget.value = null
    }

    private fun restoredPriceHistoryTarget(): PriceHistoryTarget? {
        val name = savedStateHandle.get<String>(KEY_PRICE_HISTORY_NAME) ?: return null
        return PriceHistoryTarget(
            name = name,
            returnToDaySheet = savedStateHandle.get<Boolean>(KEY_PRICE_HISTORY_RETURN_DAY) == true,
        )
    }

    fun updateName(name: String) {
        _editor.update { current ->
            current?.copy(
                name = name.take(80),
                nameError = null,
                showSuggestions = true,
            )
        }
    }

    fun updateAmount(amount: String) {
        val filtered = amount
            .filter { it.isDigit() || it == '.' }
            .take(12)
        _editor.update { current ->
            current?.copy(amountText = filtered, amountError = null)
        }
    }

    fun updateQuantity(quantity: String) {
        val filtered = quantity
            .filter { it.isDigit() || it == '.' }
            .take(10)
        _editor.update { current ->
            current?.copy(
                quantityText = filtered,
                quantityError = null,
                showQuantity = true,
            )
        }
    }

    fun selectUnit(unitId: String) {
        val unit = QuantityUnit.fromId(unitId) ?: return
        _editor.update { current ->
            current?.copy(
                unitId = unit.id,
                quantityError = null,
                showQuantity = true,
            )
        }
    }

    fun showQuantityEditor() {
        _editor.update { current ->
            current?.copy(
                showQuantity = true,
                unitId = current.unitId ?: QuantityUnit.KILOGRAM.id,
            )
        }
    }

    fun clearQuantity() {
        _editor.update { current ->
            current?.copy(
                quantityText = "",
                unitId = null,
                quantityError = null,
                showQuantity = false,
            )
        }
    }

    fun selectSuggestion(suggestion: ItemSuggestion) {
        _editor.update { current ->
            current?.copy(
                name = suggestion.name,
                nameError = null,
                showSuggestions = false,
            )
        }
    }

    /**
     * Applies a suggestion in one step: full item name, last price, last category, and
     * last quantity/unit when recorded.
     */
    fun applySuggestion(suggestion: ItemSuggestion) {
        _editor.update { current ->
            current?.withRestoredFields(
                name = suggestion.name,
                lastPricePaise = suggestion.lastPricePaise,
                category = suggestion.category,
                quantityMilli = suggestion.quantityMilli,
                unit = suggestion.unit,
            )
        }
    }

    /**
     * Fills name, last price, last category, and last quantity/unit from a quick-add chip,
     * so a repeat purchase needs no typing at all.
     */
    fun useRecentItem(item: RecentItem) {
        _editor.update { current ->
            current?.withRestoredFields(
                name = item.name,
                lastPricePaise = item.lastPricePaise,
                category = item.category,
                quantityMilli = item.quantityMilli,
                unit = item.unit,
            )
        }
    }

    private fun EditorUiState.withRestoredFields(
        name: String,
        lastPricePaise: Long,
        category: String,
        quantityMilli: Long?,
        unit: String?,
    ): EditorUiState {
        val parsedUnit = unit?.let(QuantityUnit::fromId)
        val hasQuantity = quantityMilli != null && parsedUnit != null
        return copy(
            name = name,
            amountText = Money.formatEditable(lastPricePaise),
            category = category,
            quantityText = if (quantityMilli != null && parsedUnit != null) {
                Quantities.format(quantityMilli)
            } else {
                ""
            },
            unitId = if (quantityMilli != null && parsedUnit != null) parsedUnit.id else null,
            quantityError = null,
            showQuantity = hasQuantity,
            nameError = null,
            amountError = null,
            showSuggestions = false,
        )
    }

    fun updateDate(date: LocalDate) {
        if (date.isAfter(_today.value)) return
        _editor.update { current -> current?.copy(date = date) }
    }

    fun updateCategory(category: String) {
        _editor.update { current -> current?.copy(category = category) }
    }

    fun updateShoppingQuery(query: String) {
        _shoppingQuery.value = query
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    /** Adds a category from the editor and selects it when it was accepted. */
    fun addCategory(rawName: String) {
        viewModelScope.launch {
            val clean = Categories.sanitize(rawName) ?: return@launch
            if (repository.addCategory(clean)) {
                _editor.update { current -> current?.copy(category = clean) }
            } else {
                _events.emit(UiEvent(uiText(R.string.category_exists)))
            }
        }
    }

    fun renameCategory(oldName: String, newName: String) {
        viewModelScope.launch {
            val clean = Categories.sanitize(newName)
            if (clean == null) {
                _events.emit(UiEvent(uiText(R.string.category_rename_failed)))
                return@launch
            }
            val renamed = repository.renameCategory(oldName, clean)
            if (renamed && _categoryFilter.value == oldName) {
                setCategoryFilter(clean)
            }
            _events.emit(
                UiEvent(
                    uiText(
                        if (renamed) R.string.category_renamed else R.string.category_rename_failed,
                    ),
                ),
            )
        }
    }

    fun deleteCategory(name: String) {
        viewModelScope.launch {
            val deleted = repository.deleteCategory(name)
            if (deleted && _categoryFilter.value == name) setCategoryFilter(null)
            _events.emit(
                UiEvent(
                    uiText(
                        if (deleted) R.string.category_deleted else R.string.category_delete_failed,
                    ),
                ),
            )
        }
    }

    fun addShoppingItem(name: String, amountText: String) {
        val parsedAmount = parseOptionalShoppingAmount(amountText)
        if (amountText.isNotBlank() && parsedAmount == null) {
            _events.tryEmit(UiEvent(uiText(R.string.shopping_invalid_amount)))
            return
        }
        viewModelScope.launch {
            val resolvedAmount = if (amountText.isBlank()) {
                repository.latestPriceFor(name)
            } else {
                parsedAmount
            }
            if (shoppingListRepository.add(name, resolvedAmount) == null) {
                _events.emit(UiEvent(uiText(R.string.shopping_invalid_name)))
            }
        }
    }

    fun updateShoppingItem(id: Long, name: String, amountText: String) {
        val parsedAmount = parseOptionalShoppingAmount(amountText)
        if (amountText.isNotBlank() && parsedAmount == null) {
            _events.tryEmit(UiEvent(uiText(R.string.shopping_invalid_amount)))
            return
        }
        viewModelScope.launch {
            if (!shoppingListRepository.updateItem(id, name, parsedAmount)) {
                _events.emit(UiEvent(uiText(R.string.shopping_invalid_name)))
            }
        }
    }

    private fun parseOptionalShoppingAmount(amountText: String): Long? =
        if (amountText.isBlank()) {
            null
        } else {
            (Money.parse(amountText) as? MoneyParseResult.Valid)?.paise
        }

    fun toggleShoppingItem(item: ShoppingItem) {
        viewModelScope.launch {
            val nextChecked = !item.isChecked
            if (nextChecked && item.amountPaise == null) {
                val autoPrice = repository.latestPriceFor(item.name)
                if (autoPrice != null) {
                    shoppingListRepository.updateItem(item.id, item.name, autoPrice)
                }
            }
            shoppingListRepository.setChecked(item.id, nextChecked)
        }
    }

    fun deleteShoppingItem(id: Long) {
        viewModelScope.launch { shoppingListRepository.delete(id) }
    }

    fun clearShoppingList() {
        viewModelScope.launch {
            shoppingListRepository.clear()
            _events.emit(UiEvent(uiText(R.string.shopping_list_cleared)))
        }
    }

    /**
     * Turns checked list items that have an amount into entries on today's date, then removes
     * those items. Amounts are required because every entry must be at least ₹1.
     */
    fun addCheckedShoppingItemsToToday() {
        viewModelScope.launch {
            val converted = shoppingListConverter.convertChecked(dateProvider.today())
            if (converted == 0) {
                _events.emit(UiEvent(uiText(R.string.shopping_nothing_to_add)))
                return@launch
            }
            _events.emit(
                UiEvent(
                    uiPlural(R.plurals.shopping_added_entries, converted, converted),
                ),
            )
        }
    }

    fun save() = saveInternal(addAnother = false)

    fun saveAndAddAnother() = saveInternal(addAnother = true)

    fun deleteCurrentEntry() {
        val current = _editor.value ?: return
        val existing = current.existing ?: return
        if (current.isSaving) return

        _editor.update { it?.copy(isSaving = true) }
        viewModelScope.launch {
            try {
                repository.delete(existing.id)
                _editor.value = null
                if (current.returnToDaySheet) _isDaySheetOpen.value = true
                _events.emit(
                    UiEvent(
                        message = uiText(
                            R.string.entry_deleted,
                            existing.name,
                            Money.format(existing.amountPaise),
                        ),
                        action = SnackbarAction.UNDO,
                        deletedEntry = existing,
                    ),
                )
            } catch (_: Exception) {
                _editor.update { it?.copy(isSaving = false) }
                _events.emit(UiEvent(uiText(R.string.delete_failed)))
            }
        }
    }

    fun restoreDeletedEntry(expense: Expense) {
        viewModelScope.launch {
            try {
                repository.restore(expense)
                _events.emit(UiEvent(uiText(R.string.entry_restored)))
            } catch (_: Exception) {
                _events.emit(UiEvent(uiText(R.string.restore_failed)))
            }
        }
    }

    fun exportTo(uri: Uri) = backupCoordinator.exportTo(uri)

    fun analyzeImport(uri: Uri) = backupCoordinator.analyzeImport(uri)

    fun confirmImport() = backupCoordinator.confirmImport()

    fun cancelImport() = backupCoordinator.cancelImport()

    fun clearImportFailure() = backupCoordinator.clearImportFailure()

    fun checkForUpdates() = updateCoordinator.checkForUpdates()

    fun downloadAndInstallUpdate() = updateCoordinator.downloadAndInstallUpdate()

    fun installDownloadedUpdate() = updateCoordinator.installDownloadedUpdate()

    fun cancelUpdateDownload() = updateCoordinator.cancelUpdateDownload()

    fun dismissUpdateState() = updateCoordinator.dismissUpdateState()

    fun openBillScan() = scanCoordinator.openSourcePicker()

    fun retryBillScan() = scanCoordinator.openSourcePicker()

    fun openQuickList() = scanCoordinator.openQuickList()

    fun updateQuickListText(text: String) = scanCoordinator.updateQuickListText(text)

    fun parseQuickListOffline() = scanCoordinator.parseQuickListOffline()

    fun parseQuickListWithAi() = scanCoordinator.parseQuickListWithAi()

    fun startLiveVoice() = scanCoordinator.startLiveVoice()

    fun stopLiveVoice() = scanCoordinator.stopLiveVoice()

    fun onMicPermissionDenied() = scanCoordinator.onMicPermissionDenied()

    fun prepareCameraCapture(): Uri? = scanCoordinator.prepareCameraCapture()

    fun onCameraPhotoCaptured(success: Boolean) = scanCoordinator.onCameraPhotoCaptured(success)

    fun scanCapturedPhotos() = scanCoordinator.scanCapturedPhotos()

    fun scanUris(uris: List<Uri>) = scanCoordinator.scanUris(uris)

    fun handleSharedBills(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _isDaySheetOpen.value = false
        clearPriceHistoryState()
        scanCoordinator.scanUris(uris)
    }

    fun toggleScannedItem(billId: Long, itemId: Long) =
        scanCoordinator.toggleItem(billId, itemId)

    fun updateScannedItem(
        billId: Long,
        itemId: Long,
        name: String,
        amountPaise: Long,
        quantityMilli: Long?,
        unit: String?,
        category: String,
    ) = scanCoordinator.updateItem(billId, itemId, name, amountPaise, quantityMilli, unit, category)

    fun addScannedItem(
        billId: Long,
        name: String,
        amountPaise: Long,
        quantityMilli: Long?,
        unit: String?,
        category: String,
    ) = scanCoordinator.addItem(billId, name, amountPaise, quantityMilli, unit, category)

    fun removeScannedItem(billId: Long, itemId: Long) =
        scanCoordinator.removeItem(billId, itemId)

    fun setAllScannedItemsSelected(billId: Long, selected: Boolean) =
        scanCoordinator.setAllItemsSelected(billId, selected)

    fun setCategoryForScannedBill(billId: Long, category: String) =
        scanCoordinator.setCategoryForBill(billId, category)

    fun updateScannedBillDate(billId: Long, date: LocalDate) =
        scanCoordinator.updateBillDate(billId, date)

    fun saveReviewedBills() = scanCoordinator.saveReviewedBills()

    fun dismissBillScan() = scanCoordinator.cancelOrDismiss()

    fun saveGeminiApiKey(rawKey: String) = scanCoordinator.saveApiKey(rawKey)

    fun clearGeminiApiKey() = scanCoordinator.clearApiKey()

    fun testGeminiApiKey() = scanCoordinator.testApiKey()

    fun setScanModel(model: GeminiScanModel) = scanCoordinator.setScanModel(model)

    fun clearLearnedAliases() = scanCoordinator.clearLearnedAliases()

    override fun onCleared() {
        scanCoordinator.clear()
        super.onCleared()
    }

    fun deleteAllData() {
        viewModelScope.launch {
            try {
                repository.clearAll()
                itemAliasRepository?.clearAll()
                setCategoryFilter(null)
                clearPriceHistoryState()
                _isDaySheetOpen.value = false
                _editor.value = null
                _events.emit(UiEvent(uiText(R.string.delete_all_success)))
            } catch (_: Exception) {
                _events.emit(UiEvent(uiText(R.string.delete_all_failed)))
            }
        }
    }

    fun setWeekStart(weekStart: WeekStart) {
        viewModelScope.launch { settingsRepository.setWeekStart(weekStart) }
    }

    fun setTheme(theme: ThemeMode) {
        viewModelScope.launch { settingsRepository.setTheme(theme) }
    }

    fun setMonthlyBudget(paise: Long?) {
        viewModelScope.launch { settingsRepository.setMonthlyBudget(paise) }
    }

    private fun saveInternal(addAnother: Boolean) {
        val current = _editor.value ?: return
        if (current.isSaving) return

        val validated = validate(current)
        if (validated.nameError != null ||
            validated.amountError != null ||
            validated.quantityError != null
        ) {
            _editor.value = validated
            return
        }

        val amount = when (val parsed = Money.parse(validated.amountText)) {
            is MoneyParseResult.Valid -> parsed.paise
            else -> return
        }
        val quantityMilli = if (validated.quantityText.isBlank()) {
            null
        } else {
            Quantities.parse(validated.quantityText)
        }
        val unit = if (quantityMilli == null) {
            null
        } else {
            (QuantityUnit.fromId(validated.unitId) ?: QuantityUnit.KILOGRAM).id
        }
        val name = validated.name.trim()
        val date = validated.date

        _editor.value = validated.copy(name = name, isSaving = true)
        viewModelScope.launch {
            try {
                when (validated.mode) {
                    EditorMode.ADD -> repository.add(
                        name = name,
                        amountPaise = amount,
                        date = date,
                        category = validated.category,
                        quantityMilli = quantityMilli,
                        unit = unit,
                    )
                    EditorMode.EDIT -> repository.update(
                        id = requireNotNull(validated.existing).id,
                        name = name,
                        amountPaise = amount,
                        date = date,
                        category = validated.category,
                        quantityMilli = quantityMilli,
                        unit = unit,
                    )
                }

                if (addAnother && validated.mode == EditorMode.ADD) {
                    _editor.value = EditorUiState(
                        mode = EditorMode.ADD,
                        date = date,
                        category = validated.category,
                        returnToDaySheet = validated.returnToDaySheet,
                        focusRequestId = validated.focusRequestId + 1,
                        originalDate = date,
                        originalCategory = validated.category,
                    )
                } else {
                    _editor.value = null
                    if (validated.returnToDaySheet) {
                        setSelection(date)
                        _isDaySheetOpen.value = true
                    }
                }
                lastSaveCompletedAtMs = SystemClock.elapsedRealtime()
            } catch (_: Exception) {
                _editor.update { it?.copy(isSaving = false) }
                _events.emit(UiEvent(uiText(R.string.save_failed)))
            }
        }
    }

    private fun validate(current: EditorUiState): EditorUiState {
        val name = current.name.trim()
        val nameError = when {
            name.isEmpty() -> NameError.REQUIRED
            name.length > 80 -> NameError.TOO_LONG
            else -> null
        }
        val amountError = when (Money.parse(current.amountText)) {
            MoneyParseResult.Empty -> AmountError.REQUIRED
            MoneyParseResult.Invalid -> AmountError.INVALID
            MoneyParseResult.TooLarge -> AmountError.TOO_LARGE
            is MoneyParseResult.Valid -> null
        }
        val quantityError = when {
            current.quantityText.isBlank() -> null
            Quantities.parse(current.quantityText) == null -> QuantityError.INVALID
            else -> null
        }
        return current.copy(
            name = name,
            nameError = nameError,
            amountError = amountError,
            quantityError = quantityError,
        )
    }

    private fun moveToMonth(target: YearMonth) {
        val date = if (target == YearMonth.from(_today.value)) {
            _today.value
        } else {
            target.atDay(1)
        }
        setSelection(date)
        _isDaySheetOpen.value = false
    }

    private fun setSelection(date: LocalDate) {
        _selectedDate.value = date
        _visibleMonth.value = YearMonth.from(date)
        savedStateHandle[KEY_SELECTED_DATE] = date.toString()
    }

    private fun initialCalendarState(): CalendarUiState {
        val today = _today.value
        val month = YearMonth.from(today)
        return CalendarUiState(
            visibleMonth = month,
            selectedDate = today,
            today = today,
            weekStart = WeekStart.MONDAY,
            weekRange = DateRanges.weekRange(today, WeekStart.MONDAY),
            monthRange = DateRanges.monthRange(month),
            days = DateRanges.monthGridDates(month, WeekStart.MONDAY).map { date ->
                CalendarDayUi(
                    date = date,
                    totalPaise = 0,
                    itemCount = 0,
                    isCurrentMonth = YearMonth.from(date) == month,
                    isToday = date == today,
                    isSelected = date == today,
                    isFuture = date.isAfter(today),
                )
            },
            summary = SpendingSummary(0, 0, 0),
            selectedDay = DayDetail(today, emptyList(), 0, 0),
            categoryTotals = emptyList(),
        )
    }

    private data class CalendarKey(
        val month: YearMonth,
        val selectedDate: LocalDate,
        val today: LocalDate,
        val weekStart: WeekStart,
        val categoryFilter: String?,
    )

    private data class PriceHistoryTarget(
        val name: String,
        val returnToDaySheet: Boolean,
    )

    private companion object {
        const val KEY_SELECTED_DATE = "selected_date"
        const val KEY_CATEGORY_FILTER = "category_filter"
        const val KEY_PRICE_HISTORY_NAME = "price_history_name"
        const val KEY_PRICE_HISTORY_RETURN_DAY = "price_history_return_day"
        const val SAVE_SETTLE_MS = 350L
    }
}

class MainViewModelFactory(
    private val container: AppContainer,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        create(modelClass, CreationExtras.Empty)

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(
        modelClass: Class<T>,
        extras: CreationExtras,
    ): T {
        if (!modelClass.isAssignableFrom(MainViewModel::class.java)) {
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }

        val savedStateHandle = runCatching { extras.createSavedStateHandle() }
            .getOrElse { SavedStateHandle() }

        return MainViewModel(
            repository = container.expenseRepository,
            shoppingListRepository = container.shoppingListRepository,
            shoppingListConverter = container.shoppingListConverter,
            settingsRepository = container.settingsRepository,
            backupManager = container.backupManager,
            updateChecker = container.updateChecker,
            apkDownloader = container.apkDownloader,
            apkVerifier = container.apkVerifier,
            apkInstaller = container.apkInstaller,
            dateProvider = container.dateProvider,
            savedStateHandle = savedStateHandle,
            geminiKeyStore = container.geminiKeyStore,
            billMediaPreprocessor = container.billMediaPreprocessor,
            billScanner = container.billScanner,
            itemAliasRepository = container.itemAliasRepository,
            liveTranscriber = container.liveTranscriber,
            voiceAudioCapture = container.voiceAudioCapture,
        ) as T
    }
}
