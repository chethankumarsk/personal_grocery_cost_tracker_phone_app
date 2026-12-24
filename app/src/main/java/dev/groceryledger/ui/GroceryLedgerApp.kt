package dev.groceryledger.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.groceryledger.AppContainer
import dev.groceryledger.R
import dev.groceryledger.ui.calendar.CalendarScreen
import dev.groceryledger.ui.entry.EntrySheet
import dev.groceryledger.ui.history.PriceHistorySheet
import dev.groceryledger.ui.scan.BillScanScreen
import dev.groceryledger.ui.search.ItemSearchScreen
import dev.groceryledger.ui.settings.SettingsScreen
import dev.groceryledger.ui.shopping.ShoppingListScreen
import dev.groceryledger.ui.theme.GroceryLedgerTheme
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun GroceryLedgerApp(
    container: AppContainer,
    quickAddRequest: Boolean = false,
    onQuickAddHandled: () -> Unit = {},
    openBillScanRequest: Boolean = false,
    onOpenBillScanHandled: () -> Unit = {},
    openShoppingListRequest: Boolean = false,
    onOpenShoppingListHandled: () -> Unit = {},
    sharedBillUris: List<Uri> = emptyList(),
    onSharedBillsHandled: () -> Unit = {},
) {
    val viewModel: MainViewModel = viewModel(
        factory = remember(container) { MainViewModelFactory(container) },
    )
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    GroceryLedgerTheme(themeMode = settings.theme) {
        AppContent(
            viewModel = viewModel,
            settings = settings,
            quickAddRequest = quickAddRequest,
            onQuickAddHandled = onQuickAddHandled,
            openBillScanRequest = openBillScanRequest,
            onOpenBillScanHandled = onOpenBillScanHandled,
            openShoppingListRequest = openShoppingListRequest,
            onOpenShoppingListHandled = onOpenShoppingListHandled,
            sharedBillUris = sharedBillUris,
            onSharedBillsHandled = onSharedBillsHandled,
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun AppContent(
    viewModel: MainViewModel,
    settings: dev.groceryledger.domain.model.AppSettings,
    quickAddRequest: Boolean,
    onQuickAddHandled: () -> Unit,
    openBillScanRequest: Boolean,
    onOpenBillScanHandled: () -> Unit,
    openShoppingListRequest: Boolean,
    onOpenShoppingListHandled: () -> Unit,
    sharedBillUris: List<Uri>,
    onSharedBillsHandled: () -> Unit,
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var screenKey by rememberSaveable { mutableStateOf(AppScreen.Calendar.key) }
    val currentScreen = AppScreen.fromKey(screenKey)

    val calendarState by viewModel.calendarState.collectAsStateWithLifecycle()
    val isDaySheetOpen by viewModel.isDaySheetOpen.collectAsStateWithLifecycle()
    val editor by viewModel.editor.collectAsStateWithLifecycle()
    val suggestions by viewModel.suggestions.collectAsStateWithLifecycle()
    val recentItems by viewModel.recentItems.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val importPreview by viewModel.importPreview.collectAsStateWithLifecycle()
    val importFailure by viewModel.importFailure.collectAsStateWithLifecycle()
    val isImportBusy by viewModel.isImportBusy.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val scanState by viewModel.scanState.collectAsStateWithLifecycle()
    val maskedGeminiKey by viewModel.maskedGeminiKey.collectAsStateWithLifecycle()
    val geminiKeyTestState by viewModel.geminiKeyTestState.collectAsStateWithLifecycle()
    val learnedAliasCount by viewModel.learnedAliasCount.collectAsStateWithLifecycle()
    val priceHistory by viewModel.priceHistory.collectAsStateWithLifecycle()
    val shoppingItems by viewModel.shoppingItems.collectAsStateWithLifecycle()
    val shoppingSuggestions by viewModel.shoppingSuggestions.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()

    fun navigateBackToCalendar() {
        when (currentScreen) {
            AppScreen.Search -> viewModel.updateSearchQuery("")
            AppScreen.ShoppingList -> viewModel.updateShoppingQuery("")
            else -> Unit
        }
        screenKey = AppScreen.Calendar.key
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshToday()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(quickAddRequest) {
        if (quickAddRequest) {
            // The widget can arrive while Settings, the shopping list, search, or history is open.
            viewModel.updateSearchQuery("")
            viewModel.updateShoppingQuery("")
            screenKey = AppScreen.Calendar.key
            viewModel.dismissBillScan()
            viewModel.closePriceHistory()
            viewModel.openAdd()
            onQuickAddHandled()
        }
    }

    LaunchedEffect(openBillScanRequest) {
        if (openBillScanRequest) {
            viewModel.updateSearchQuery("")
            viewModel.updateShoppingQuery("")
            screenKey = AppScreen.Calendar.key
            viewModel.closeEditor()
            viewModel.closePriceHistory()
            viewModel.closeDaySheet()
            viewModel.openBillScan()
            onOpenBillScanHandled()
        }
    }

    LaunchedEffect(openShoppingListRequest) {
        if (openShoppingListRequest) {
            viewModel.dismissBillScan()
            viewModel.closePriceHistory()
            viewModel.closeEditor()
            viewModel.closeDaySheet()
            viewModel.updateSearchQuery("")
            screenKey = AppScreen.ShoppingList.key
            onOpenShoppingListHandled()
        }
    }

    LaunchedEffect(sharedBillUris) {
        if (sharedBillUris.isNotEmpty()) {
            viewModel.updateSearchQuery("")
            viewModel.updateShoppingQuery("")
            screenKey = AppScreen.Calendar.key
            viewModel.handleSharedBills(sharedBillUris)
            onSharedBillsHandled()
        }
    }

    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.events.collect { event ->
            val message = event.message.resolve(context)
            val actionLabel = event.action?.let { context.getString(R.string.undo) }
            val result = if (event.action == SnackbarAction.UNDO) {
                withTimeoutOrNull(5_000) {
                    snackbarHostState.showSnackbar(
                        message = message,
                        actionLabel = actionLabel,
                        duration = SnackbarDuration.Indefinite,
                    )
                } ?: run {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    SnackbarResult.Dismissed
                }
            } else {
                snackbarHostState.showSnackbar(
                    message = message,
                    duration = SnackbarDuration.Short,
                )
            }

            if (result == SnackbarResult.ActionPerformed && event.deletedEntry != null) {
                viewModel.restoreDeletedEntry(event.deletedEntry)
            }
        }
    }

    BackHandler(
        enabled = currentScreen != AppScreen.Calendar &&
            priceHistory == null &&
            scanState is ScanUiState.Idle,
    ) {
        navigateBackToCalendar()
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .semantics { testTagsAsResourceId = true },
        color = MaterialTheme.colorScheme.background,
    ) {
        val historyState = priceHistory
        if (historyState != null) {
            PriceHistorySheet(
                state = historyState,
                onDismiss = viewModel::closePriceHistory,
                onEditEntry = { entry ->
                    screenKey = AppScreen.Calendar.key
                    viewModel.editFromPriceHistory(entry)
                },
            )
        } else {
            when (currentScreen) {
                AppScreen.Settings -> SettingsScreen(
                    settings = settings,
                    today = calendarState.today,
                    categories = categories,
                    importPreview = importPreview,
                    importFailure = importFailure,
                    isImportBusy = isImportBusy,
                    updateState = updateState,
                    snackbarHostState = snackbarHostState,
                    onBack = { screenKey = AppScreen.Calendar.key },
                    onWeekStartChange = viewModel::setWeekStart,
                    onThemeChange = viewModel::setTheme,
                    onBudgetChange = viewModel::setMonthlyBudget,
                    onRenameCategory = viewModel::renameCategory,
                    onDeleteCategory = viewModel::deleteCategory,
                    onExport = viewModel::exportTo,
                    onImport = viewModel::analyzeImport,
                    onConfirmImport = viewModel::confirmImport,
                    onCancelImport = viewModel::cancelImport,
                    onDismissImportFailure = viewModel::clearImportFailure,
                    onDeleteAll = viewModel::deleteAllData,
                    onCheckForUpdates = viewModel::checkForUpdates,
                    onDownloadUpdate = viewModel::downloadAndInstallUpdate,
                    onInstallUpdate = viewModel::installDownloadedUpdate,
                    onCancelUpdateDownload = viewModel::cancelUpdateDownload,
                    onDismissUpdate = viewModel::dismissUpdateState,
                    maskedGeminiKey = maskedGeminiKey,
                    geminiKeyTestState = geminiKeyTestState,
                    onSaveGeminiKey = viewModel::saveGeminiApiKey,
                    onClearGeminiKey = viewModel::clearGeminiApiKey,
                    onTestGeminiKey = viewModel::testGeminiApiKey,
                    onScanModelChange = viewModel::setScanModel,
                    learnedAliasCount = learnedAliasCount,
                    onClearLearnedAliases = viewModel::clearLearnedAliases,
                )

                AppScreen.ShoppingList -> ShoppingListScreen(
                    items = shoppingItems,
                    snackbarHostState = snackbarHostState,
                    onBack = ::navigateBackToCalendar,
                    onAdd = viewModel::addShoppingItem,
                    onToggle = viewModel::toggleShoppingItem,
                    onDelete = viewModel::deleteShoppingItem,
                    onAddChecked = viewModel::addCheckedShoppingItemsToToday,
                    onClear = viewModel::clearShoppingList,
                    suggestions = shoppingSuggestions,
                    onQueryChange = viewModel::updateShoppingQuery,
                    onUpdateItem = viewModel::updateShoppingItem,
                )

                AppScreen.Search -> ItemSearchScreen(
                    query = searchQuery,
                    results = searchResults,
                    onQueryChange = viewModel::updateSearchQuery,
                    onSelectItem = { item -> viewModel.openPriceHistoryByName(item.name) },
                    onBack = ::navigateBackToCalendar,
                )

                AppScreen.Calendar -> CalendarScreen(
                    state = calendarState,
                    isDaySheetOpen = isDaySheetOpen,
                    snackbarHostState = snackbarHostState,
                    onPreviousMonth = viewModel::previousMonth,
                    onNextMonth = viewModel::nextMonth,
                    onToday = viewModel::goToToday,
                    onSelectDate = viewModel::selectDate,
                    onAdd = { viewModel.openAdd(returnToDaySheet = false) },
                    onOpenSettings = { screenKey = AppScreen.Settings.key },
                    onOpenShoppingList = { screenKey = AppScreen.ShoppingList.key },
                    onOpenSearch = { screenKey = AppScreen.Search.key },
                    onOpenBillScan = viewModel::openBillScan,
                    onCloseDaySheet = viewModel::closeDaySheet,
                    onAddFromDay = { viewModel.openAdd(returnToDaySheet = true) },
                    onEditEntry = { entry ->
                        viewModel.openEdit(entry, returnToDaySheet = true)
                    },
                    onHistoryEntry = viewModel::openPriceHistory,
                    categories = categories,
                    monthlyBudgetPaise = settings.monthlyBudgetPaise,
                    onCategoryFilterChange = viewModel::setCategoryFilter,
                    entrySheet = {
                        editor?.let { current ->
                            EntrySheet(
                                editor = current,
                                suggestions = suggestions,
                                recentItems = recentItems,
                                categories = categories,
                                today = calendarState.today,
                                onDismiss = viewModel::closeEditor,
                                onNameChange = viewModel::updateName,
                                onAmountChange = viewModel::updateAmount,
                                onQuantityChange = viewModel::updateQuantity,
                                onUnitSelected = viewModel::selectUnit,
                                onShowQuantity = viewModel::showQuantityEditor,
                                onClearQuantity = viewModel::clearQuantity,
                                onDateChange = viewModel::updateDate,
                                onCategoryChange = viewModel::updateCategory,
                                onAddCategory = viewModel::addCategory,
                                onSuggestionSelected = viewModel::selectSuggestion,
                                onUseSuggestion = viewModel::applySuggestion,
                                onRecentItemSelected = viewModel::useRecentItem,
                                onOpenPriceHistory = viewModel::openPriceHistoryFromEditor,
                                onSave = viewModel::save,
                                onSaveAndAddAnother = viewModel::saveAndAddAnother,
                                onDelete = viewModel::deleteCurrentEntry,
                            )
                        }
                    },
                )
            }
        }

        if (scanState !is ScanUiState.Idle) {
            BillScanScreen(
                state = scanState,
                categories = categories,
                today = calendarState.today,
                onPrepareCameraCapture = viewModel::prepareCameraCapture,
                onCameraPhotoCaptured = viewModel::onCameraPhotoCaptured,
                onScanCapturedPhotos = viewModel::scanCapturedPhotos,
                onScanUris = viewModel::scanUris,
                onOpenSettings = {
                    viewModel.dismissBillScan()
                    screenKey = AppScreen.Settings.key
                },
                onToggleItem = viewModel::toggleScannedItem,
                onUpdateItem = viewModel::updateScannedItem,
                onAddItem = viewModel::addScannedItem,
                onRemoveItem = viewModel::removeScannedItem,
                onUpdateBillDate = viewModel::updateScannedBillDate,
                onSave = viewModel::saveReviewedBills,
                onDismiss = viewModel::dismissBillScan,
                onOpenQuickList = viewModel::openQuickList,
                onQuickListTextChange = viewModel::updateQuickListText,
                onParseQuickListOffline = viewModel::parseQuickListOffline,
                onParseQuickListWithAi = viewModel::parseQuickListWithAi,
                onStartLiveVoice = viewModel::startLiveVoice,
                onStopLiveVoice = viewModel::stopLiveVoice,
                onMicPermissionDenied = viewModel::onMicPermissionDenied,
                onSetAllItemsSelected = viewModel::setAllScannedItemsSelected,
                onSetCategoryForBill = viewModel::setCategoryForScannedBill,
                onTryAgain = viewModel::retryBillScan,
            )
        }
    }
}
