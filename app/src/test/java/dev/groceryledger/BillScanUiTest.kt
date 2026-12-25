package dev.groceryledger

import android.Manifest
import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import dev.groceryledger.data.scan.GeminiKeyStore
import dev.groceryledger.data.scan.KeyCipher
import dev.groceryledger.domain.date.DateRange
import dev.groceryledger.domain.history.PriceHistory
import dev.groceryledger.domain.model.AppSettings
import dev.groceryledger.domain.model.CategoryTotal
import dev.groceryledger.domain.model.DailyTotal
import dev.groceryledger.domain.model.Expense
import dev.groceryledger.domain.model.GeminiScanModel
import dev.groceryledger.domain.model.ItemSuggestion
import dev.groceryledger.domain.model.RecentItem
import dev.groceryledger.domain.model.ThemeMode
import dev.groceryledger.domain.model.WeekStart
import dev.groceryledger.domain.repository.ExpenseRepository
import dev.groceryledger.domain.repository.ItemAliasRepository
import dev.groceryledger.domain.repository.NewExpense
import dev.groceryledger.domain.repository.SettingsRepository
import dev.groceryledger.domain.scan.ApiKeyCheckResult
import dev.groceryledger.domain.scan.BillDateStatus
import dev.groceryledger.domain.scan.BillMediaPayload
import dev.groceryledger.domain.scan.BillScanContext
import dev.groceryledger.domain.scan.BillScanFailure
import dev.groceryledger.domain.scan.BillScanResult
import dev.groceryledger.domain.scan.BillScanner
import dev.groceryledger.domain.scan.ExtractedBill
import dev.groceryledger.domain.scan.ExtractedBillItem
import dev.groceryledger.domain.scan.LiveTranscriber
import dev.groceryledger.domain.scan.LiveTranscriptionConfig
import dev.groceryledger.domain.scan.LiveTranscriptionEvent
import dev.groceryledger.domain.scan.LiveTranscriptionSession
import dev.groceryledger.domain.scan.VoiceAudioCapture
import dev.groceryledger.domain.suggestion.ItemNames
import dev.groceryledger.ui.ReviewedBill
import dev.groceryledger.ui.ReviewedBillItem
import dev.groceryledger.ui.ScanCoordinator
import dev.groceryledger.ui.ScanUiState
import dev.groceryledger.ui.UiEvent
import dev.groceryledger.ui.UpdateUiState
import dev.groceryledger.ui.VoiceCaptureState
import dev.groceryledger.ui.scan.BillScanScreen
import dev.groceryledger.ui.settings.SettingsScreen
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w360dp-h640dp-xhdpi")
class BillScanUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val today = LocalDate.of(2026, 12, 23)
    private val sampleCategories = listOf("Dairy & Eggs", "Vegetables & Fruits", "Other")

    private fun render(
        state: ScanUiState,
        onPrepareCameraCapture: () -> Uri? = { null },
        onCameraPhotoCaptured: (Boolean) -> Unit = {},
        onScanCapturedPhotos: () -> Unit = {},
        onScanUris: (List<Uri>) -> Unit = {},
        onOpenSettings: () -> Unit = {},
        onToggleItem: (Long, Long) -> Unit = { _, _ -> },
        onUpdateItem: (Long, Long, String, Long, Long?, String?, String) -> Unit = { _, _, _, _, _, _, _ -> },
        onAddItem: (Long, String, Long, Long?, String?, String) -> Unit = { _, _, _, _, _, _ -> },
        onRemoveItem: (Long, Long) -> Unit = { _, _ -> },
        onUpdateBillDate: (Long, LocalDate) -> Unit = { _, _ -> },
        onSave: () -> Unit = {},
        onDismiss: () -> Unit = {},
        onOpenQuickList: () -> Unit = {},
        onQuickListTextChange: (String) -> Unit = {},
        onParseQuickListOffline: () -> Unit = {},
        onParseQuickListWithAi: () -> Unit = {},
        onStartLiveVoice: () -> Unit = {},
        onStopLiveVoice: () -> Unit = {},
        onMicPermissionDenied: () -> Unit = {},
        onSetAllItemsSelected: (Long, Boolean) -> Unit = { _, _ -> },
        onSetCategoryForBill: (Long, String) -> Unit = { _, _ -> },
        onTryAgain: () -> Unit = {},
    ) {
        rule.setContent {
            MaterialTheme {
                BillScanScreen(
                    state = state,
                    categories = sampleCategories,
                    today = today,
                    onPrepareCameraCapture = onPrepareCameraCapture,
                    onCameraPhotoCaptured = onCameraPhotoCaptured,
                    onScanCapturedPhotos = onScanCapturedPhotos,
                    onScanUris = onScanUris,
                    onOpenSettings = onOpenSettings,
                    onToggleItem = onToggleItem,
                    onUpdateItem = onUpdateItem,
                    onAddItem = onAddItem,
                    onRemoveItem = onRemoveItem,
                    onUpdateBillDate = onUpdateBillDate,
                    onSave = onSave,
                    onDismiss = onDismiss,
                    onOpenQuickList = onOpenQuickList,
                    onQuickListTextChange = onQuickListTextChange,
                    onParseQuickListOffline = onParseQuickListOffline,
                    onParseQuickListWithAi = onParseQuickListWithAi,
                    onStartLiveVoice = onStartLiveVoice,
                    onStopLiveVoice = onStopLiveVoice,
                    onMicPermissionDenied = onMicPermissionDenied,
                    onSetAllItemsSelected = onSetAllItemsSelected,
                    onSetCategoryForBill = onSetCategoryForBill,
                    onTryAgain = onTryAgain,
                )
            }
        }
    }

    @Test
    fun sourcePickerWithoutApiKeyShowsSetupAndOpensSettings() {
        var openedSettings = false
        var openedQuickList = false
        render(
            state = ScanUiState.SourcePicker(hasApiKey = false),
            onOpenSettings = { openedSettings = true },
            onOpenQuickList = { openedQuickList = true },
        )

        rule.onNodeWithTag("scan_quick_list").assertIsDisplayed().performClick()
        assertTrue(openedQuickList)
        rule.onNodeWithText("Type or dictate items like: Milk 60, onions 1 kg 45").assertIsDisplayed()
        rule.onNodeWithText("Gemini API key needed").assertIsDisplayed()
        rule.onNodeWithTag("scan_open_settings").assertIsDisplayed().performClick()
        assertTrue(openedSettings)
    }

    @Test
    fun sourcePickerWithApiKeyShowsPhotoAndFileActions() {
        render(state = ScanUiState.SourcePicker(hasApiKey = true))

        rule.onNodeWithTag("scan_take_photo").assertIsDisplayed()
        rule.onNodeWithTag("scan_pick_files").assertIsDisplayed()
        rule.onNodeWithText("Take bill photo").assertIsDisplayed()
        rule.onNodeWithText("Pick photos or PDFs").assertIsDisplayed()
    }

    @Test
    fun cameraBatchDisplaysCountAndTriggersExtraction() {
        var extracted = false
        render(
            state = ScanUiState.CameraBatch(capturedCount = 2),
            onScanCapturedPhotos = { extracted = true },
        )

        rule.onNodeWithText("2 bill photos ready").assertIsDisplayed()
        rule.onNodeWithTag("scan_extract_now").assertIsDisplayed().performClick()
        assertTrue(extracted)
    }

    @Test
    fun reviewDisplaysMetadataTogglesEditsAddsSavesAndConfirmsDiscard() {
        var toggled: Pair<Long, Long>? = null
        var updated: Triple<Long, String, Long>? = null
        var added: Triple<Long, String, Long>? = null
        var saved = false
        var dismissed = false

        val bill = ReviewedBill(
            id = 1L,
            storeName = "Blinkit",
            date = today,
            dateStatus = BillDateStatus.DEFAULTED_TODAY,
            printedTotalPaise = 12_500L,
            ignoredFeesNote = "Handling ₹4, Delivery ₹25",
            items = listOf(
                ReviewedBillItem(
                    id = 10L,
                    name = "Amul Milk",
                    amountPaise = 6_000L,
                    quantityMilli = 1_000L,
                    unit = "L",
                    category = "Dairy & Eggs",
                    isSelected = true,
                    isPossibleDuplicate = false,
                ),
                ReviewedBillItem(
                    id = 11L,
                    name = "Tomatoes",
                    amountPaise = 3_600L,
                    quantityMilli = 500L,
                    unit = "g",
                    category = "Vegetables & Fruits",
                    isSelected = false,
                    isPossibleDuplicate = true,
                ),
            ),
        )

        render(
            state = ScanUiState.Review(bills = listOf(bill), skippedCount = 1),
            onToggleItem = { billId, itemId -> toggled = billId to itemId },
            onUpdateItem = { _, itemId, name, amountPaise, _, _, _ ->
                updated = Triple(itemId, name, amountPaise)
            },
            onAddItem = { billId, name, amountPaise, _, _, _ ->
                added = Triple(billId, name, amountPaise)
            },
            onSave = { saved = true },
            onDismiss = { dismissed = true },
        )

        rule.onNodeWithText("Blinkit").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Date not found — using today").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Ignored fees: Handling ₹4, Delivery ₹25")
            .performScrollTo()
            .assertIsDisplayed()
        rule.onNodeWithText("Possible duplicate").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Differs from printed bill total (₹125) — delivery/handling fees are ignored.")
            .performScrollTo()
            .assertIsDisplayed()
        rule.onNodeWithText("1 file could not be read.").performScrollTo().assertIsDisplayed()

        // Toggle item checkbox
        rule.onNodeWithTag("scan_item_checkbox_10").performScrollTo().performClick()
        assertEquals(1L to 10L, toggled)

        // Edit item dialog (exercises AlertDialog + OutlinedTextField under Robolectric)
        rule.onNodeWithTag("scan_item_row_10").performScrollTo().performClick()
        rule.onNodeWithTag("scan_item_name").performTextClearance()
        rule.onNodeWithTag("scan_item_name").performTextInput("Amul Gold Milk")
        rule.onNodeWithTag("scan_item_amount").performTextClearance()
        rule.onNodeWithTag("scan_item_amount").performTextInput("66.50")
        rule.onNodeWithTag("scan_item_dialog_save").performClick()
        assertEquals(Triple(10L, "Amul Gold Milk", 6_650L), updated)

        // Add item dialog
        rule.onNodeWithTag("scan_add_item_1").performScrollTo().performClick()
        rule.onNodeWithTag("scan_item_name").performTextInput("Bread")
        rule.onNodeWithTag("scan_item_amount").performTextInput("45")
        rule.onNodeWithTag("scan_item_dialog_save").performClick()
        assertEquals(Triple(1L, "Bread", 4_500L), added)

        // Save button
        rule.onNodeWithTag("scan_save_button").performClick()
        assertTrue(saved)

        // Close triggers discard confirmation dialog
        rule.onNodeWithTag("scan_close").performClick()
        rule.onNodeWithText("Discard scanned items?").assertIsDisplayed()
        rule.onNodeWithTag("scan_discard_confirm").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun failedInvalidApiKeyMapsMessageAndOffersOpenSettings() {
        var openedSettings = false
        render(
            state = ScanUiState.Failed(
                reason = BillScanFailure.INVALID_API_KEY,
                detail = "HTTP 403",
                hasApiKey = true,
            ),
            onOpenSettings = { openedSettings = true },
        )

        rule.onNodeWithText("Your Gemini API key was rejected. Check it in Settings.")
            .assertIsDisplayed()
        rule.onNodeWithText("HTTP 403").assertIsDisplayed()
        rule.onNodeWithTag("scan_open_settings").assertIsDisplayed().performClick()
        assertTrue(openedSettings)
    }

    @Test
    fun failedStateTryAgainButtonInvokesCallback() {
        var retried = false
        render(
            state = ScanUiState.Failed(
                reason = BillScanFailure.NETWORK,
                hasApiKey = true,
            ),
            onTryAgain = { retried = true },
        )

        rule.onNodeWithTag("scan_try_again").assertIsDisplayed().performClick()
        assertTrue(retried)
    }

    @Test
    fun quickListWithoutKeyParsesOfflineShowsUnparsedWarningAndSaves() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val expenseRepo = FakeExpenseRepository(categories = sampleCategories)
        val aliasRepo = FakeItemAliasRepository()
        val coordinator = ScanCoordinator(
            scope = scope,
            expenseRepository = expenseRepo,
            settingsRepository = FakeSettingsRepository(),
            dateProvider = { today },
            geminiKeyStore = null,
            billMediaPreprocessor = null,
            billScanner = null,
            onEvent = {},
            itemAliasRepository = aliasRepo,
        )
        try {
            coordinator.openQuickList()
            renderCoordinator(coordinator)

            rule.onNodeWithTag("quick_list_parse_ai").assertDoesNotExist()
            rule.onNodeWithTag("quick_list_voice_button").assertDoesNotExist()
            rule.onNodeWithTag("quick_list_input")
                .performTextInput("Milk 60, onions 1 kg 45, mystery line")
            rule.onNodeWithTag("quick_list_parse_offline").performClick()
            rule.waitForIdle()

            rule.onNodeWithTag("scan_partial_warning").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText("1 file could not be read.").assertIsDisplayed()
            rule.onNodeWithText("Milk").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText("onions").performScrollTo().assertIsDisplayed()

            rule.onNodeWithTag("scan_save_button").performClick()
            rule.waitForIdle()

            assertEquals(ScanUiState.Idle, coordinator.scanState.value)
            assertEquals(1, expenseRepo.savedBatches.size)
            val saved = expenseRepo.savedBatches.single()
            assertEquals(2, saved.size)
            assertEquals("Milk", saved[0].name)
            assertEquals(6_000L, saved[0].amountPaise)
            assertEquals("onions", saved[1].name)
            assertEquals(4_500L, saved[1].amountPaise)
            assertEquals(1_000L, saved[1].quantityMilli)
            assertEquals("kg", saved[1].unit)
        } finally {
            coordinator.clear()
            scope.cancel()
        }
    }

    @Test
    fun quickListWithKeyShowsAiButtonAndInlineErrorOnEmptyParse() {
        var aiClicked = false
        render(
            state = ScanUiState.QuickList(
                text = "just words",
                hasApiKey = true,
                errorRes = R.string.quick_list_parse_empty,
            ),
            onParseQuickListWithAi = { aiClicked = true },
        )

        rule.onNodeWithTag("quick_list_voice_button").assertIsDisplayed()
        rule.onNodeWithTag("quick_list_error").assertIsDisplayed()
        rule.onNodeWithTag("quick_list_parse_ai").assertIsDisplayed().performClick()
        assertTrue(aiClicked)
    }

    @Test
    fun quickListLiveVoiceReplacesSmartTranscriptSeedsSourceTextAndPreservesTextOnError() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)

        val tempKeyFile = File(app.cacheDir, "test_live_voice_key.enc").apply { delete() }
        val keyStore = GeminiKeyStore(tempKeyFile, PassThroughKeyCipher).apply {
            assertTrue(saveKey("AIzaSyTestLiveVoiceKey12345"))
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val expenseRepo = FakeExpenseRepository(
            categories = sampleCategories,
            catalog = listOf(
                ItemSuggestion(
                    name = "Amul Milk",
                    lastPricePaise = 6_000L,
                    lastDate = today,
                    usageCount = 5,
                    lastUsedAt = 1_000L,
                    category = "Dairy & Eggs",
                ),
            ),
        )
        val fakeTranscriber = FakeLiveTranscriber()
        val fakeAudioCapture = FakeVoiceAudioCapture()
        val coordinator = ScanCoordinator(
            scope = scope,
            expenseRepository = expenseRepo,
            settingsRepository = FakeSettingsRepository(),
            dateProvider = { today },
            geminiKeyStore = keyStore,
            billMediaPreprocessor = null,
            billScanner = null,
            onEvent = {},
            liveTranscriber = fakeTranscriber,
            voiceAudioCapture = fakeAudioCapture,
        )

        try {
            coordinator.openQuickList()
            renderCoordinator(coordinator)

            rule.onNodeWithTag("quick_list_voice_button").assertIsDisplayed()
            rule.onNodeWithText("Speak with Gemini Live").assertIsDisplayed()

            // Start first live voice session
            rule.onNodeWithTag("quick_list_voice_button").performClick()
            rule.waitForIdle()

            assertEquals(1, fakeTranscriber.configs.size)
            assertEquals(listOf("Amul Milk"), fakeTranscriber.configs[0].customVocabulary)
            assertNull(fakeTranscriber.configs[0].sourceText)
            assertEquals(VoiceCaptureState.LISTENING, (coordinator.scanState.value as ScanUiState.QuickList).voiceState)
            rule.onNodeWithText("Stop & parse with AI").assertIsDisplayed()
            rule.onNodeWithTag("quick_list_input").assertIsNotEnabled()
            rule.onNodeWithTag("quick_list_parse_offline").assertIsNotEnabled()
            rule.onNodeWithTag("quick_list_parse_ai").assertIsNotEnabled()
            assertTrue(fakeTranscriber.sessions[0].chunksSent.isNotEmpty())

            // Interim text renders separately
            fakeTranscriber.emit(0, LiveTranscriptionEvent.Interim("milk sixty"))
            rule.waitForIdle()
            rule.onNodeWithTag("quick_list_interim").assertIsDisplayed()
            rule.onNodeWithText("Hearing…").assertIsDisplayed()
            rule.onNodeWithText("milk sixty").assertIsDisplayed()

            // Final SMART mode events REPLACE the buffer (never append)
            fakeTranscriber.emit(0, LiveTranscriptionEvent.Final("Milk 60"))
            rule.waitForIdle()
            rule.onNodeWithTag("quick_list_interim").assertDoesNotExist()
            assertEquals("Milk 60", (coordinator.scanState.value as ScanUiState.QuickList).text)

            fakeTranscriber.emit(0, LiveTranscriptionEvent.Final("Milk 60, onions 1 kg 45"))
            rule.waitForIdle()
            assertEquals(
                "Milk 60, onions 1 kg 45",
                (coordinator.scanState.value as ScanUiState.QuickList).text,
            )

            // Stop listening -> FINALIZING until endAudioStream completes -> IDLE
            rule.onNodeWithTag("quick_list_voice_button").performClick()
            rule.waitForIdle()
            assertEquals(VoiceCaptureState.FINALIZING, (coordinator.scanState.value as ScanUiState.QuickList).voiceState)
            rule.onNodeWithText("Finishing transcription…").assertIsDisplayed()
            rule.onNodeWithTag("quick_list_voice_button").assertIsNotEnabled()

            fakeTranscriber.sessions[0].endStreamGate.complete(Unit)
            rule.waitForIdle()

            val afterFirst = coordinator.scanState.value as ScanUiState.QuickList
            assertEquals(VoiceCaptureState.IDLE, afterFirst.voiceState)
            assertEquals("Milk 60, onions 1 kg 45", afterFirst.text)
            rule.onNodeWithTag("quick_list_input").assertIsEnabled()
            rule.onNodeWithTag("quick_list_input").assertTextContains("Milk 60, onions 1 kg 45")
            rule.onNodeWithTag("quick_list_parse_offline").assertIsEnabled()

            // Second live voice session seeds existing text as sourceText; failure preserves text
            rule.onNodeWithTag("quick_list_voice_button").performClick()
            rule.waitForIdle()
            assertEquals(2, fakeTranscriber.configs.size)
            assertEquals("Milk 60, onions 1 kg 45", fakeTranscriber.configs[1].sourceText)

            fakeTranscriber.emit(1, LiveTranscriptionEvent.Failed(BillScanFailure.RATE_LIMITED, "HTTP 429"))
            rule.waitForIdle()

            val afterError = coordinator.scanState.value as ScanUiState.QuickList
            assertEquals(VoiceCaptureState.IDLE, afterError.voiceState)
            assertEquals("Milk 60, onions 1 kg 45", afterError.text)
            rule.onNodeWithTag("quick_list_error").assertIsDisplayed()
            rule.onNodeWithText("Gemini rate limit reached. Try again in a moment.").assertIsDisplayed()
        } finally {
            coordinator.clear()
            scope.cancel()
            tempKeyFile.delete()
        }
    }

    @Test
    fun quickListLiveVoiceAutoParsesWithAiOnStopAndPreservesTextOnAiFailure() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)

        val tempKeyFile = File(app.cacheDir, "test_live_voice_autoparse_key.enc").apply { delete() }
        val keyStore = GeminiKeyStore(tempKeyFile, PassThroughKeyCipher).apply {
            assertTrue(saveKey("AIzaSyTestLiveVoiceKey12345"))
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val fakeTranscriber = FakeLiveTranscriber()
        val fakeAudioCapture = FakeVoiceAudioCapture()
        val fakeScanner = FakeBillScanner()
        val coordinator = ScanCoordinator(
            scope = scope,
            expenseRepository = FakeExpenseRepository(categories = sampleCategories),
            settingsRepository = FakeSettingsRepository(),
            dateProvider = { today },
            geminiKeyStore = keyStore,
            billMediaPreprocessor = null,
            billScanner = fakeScanner,
            onEvent = {},
            liveTranscriber = fakeTranscriber,
            voiceAudioCapture = fakeAudioCapture,
        )

        try {
            coordinator.openQuickList()
            renderCoordinator(coordinator)

            // 1. Stopping with blank transcript does not call AI
            rule.onNodeWithTag("quick_list_voice_button").performClick()
            rule.waitForIdle()
            rule.onNodeWithTag("quick_list_voice_button").performClick()
            fakeTranscriber.sessions[0].endStreamGate.complete(Unit)
            rule.waitForIdle()

            assertTrue(fakeScanner.extractedTexts.isEmpty())
            val afterBlank = coordinator.scanState.value as ScanUiState.QuickList
            assertEquals(VoiceCaptureState.IDLE, afterBlank.voiceState)
            assertNull(afterBlank.errorRes)

            // 2. Stopping with transcript automatically parses with AI into Review
            fakeScanner.nextResult = BillScanResult.Success(
                ExtractedBill(
                    storeName = "",
                    date = today,
                    dateStatus = BillDateStatus.DEFAULTED_TODAY,
                    printedTotalPaise = null,
                    ignoredFeesNote = "",
                    items = listOf(
                        ExtractedBillItem(
                            name = "Amul Milk",
                            amountPaise = 6_000L,
                            quantityMilli = 1_000L,
                            unit = "L",
                            category = "Dairy & Eggs",
                            rawName = "milk",
                        ),
                    ),
                ),
            )
            rule.onNodeWithTag("quick_list_voice_button").performClick()
            rule.waitForIdle()
            fakeTranscriber.emit(1, LiveTranscriptionEvent.Final("milk one litre sixty rupees"))
            rule.waitForIdle()
            rule.onNodeWithTag("quick_list_voice_button").performClick()
            fakeTranscriber.sessions[1].endStreamGate.complete(Unit)
            rule.waitForIdle()

            assertEquals(listOf("milk one litre sixty rupees"), fakeScanner.extractedTexts)
            val review = coordinator.scanState.value as ScanUiState.Review
            assertEquals("Amul Milk", review.bills.single().items.single().name)
            assertEquals(6_000L, review.bills.single().items.single().amountPaise)

            // 3. If auto-parse AI call fails, QuickList stays open with transcript preserved + inline error
            coordinator.openQuickList()
            fakeScanner.nextResult = BillScanResult.Failure(BillScanFailure.RATE_LIMITED, "HTTP 429")
            rule.waitForIdle()
            rule.onNodeWithTag("quick_list_voice_button").performClick()
            rule.waitForIdle()
            fakeTranscriber.emit(2, LiveTranscriptionEvent.Final("tomatoes half kg 30"))
            rule.waitForIdle()
            fakeTranscriber.emit(2, LiveTranscriptionEvent.Closed)
            rule.waitForIdle()

            assertEquals(
                listOf("milk one litre sixty rupees", "tomatoes half kg 30"),
                fakeScanner.extractedTexts,
            )
            val afterAiFailure = coordinator.scanState.value as ScanUiState.QuickList
            assertEquals(VoiceCaptureState.IDLE, afterAiFailure.voiceState)
            assertEquals("tomatoes half kg 30", afterAiFailure.text)
            assertEquals(R.string.scan_error_rate_limited, afterAiFailure.errorRes)
            rule.onNodeWithTag("quick_list_error").assertIsDisplayed()
            rule.onNodeWithTag("quick_list_parse_offline").assertIsEnabled()
        } finally {
            coordinator.clear()
            scope.cancel()
            tempKeyFile.delete()
        }
    }

    @Test
    fun quickListMicPermissionDeniedShowsInlineError() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val coordinator = ScanCoordinator(
            scope = scope,
            expenseRepository = FakeExpenseRepository(categories = sampleCategories),
            settingsRepository = FakeSettingsRepository(),
            dateProvider = { today },
            geminiKeyStore = null,
            billMediaPreprocessor = null,
            billScanner = null,
            onEvent = {},
        )
        try {
            coordinator.openQuickList()
            renderCoordinator(coordinator)

            coordinator.onMicPermissionDenied()
            rule.waitForIdle()

            rule.onNodeWithTag("quick_list_error").assertIsDisplayed()
            rule.onNodeWithText("Microphone permission is needed for Gemini Live voice dictation.")
                .assertIsDisplayed()
        } finally {
            coordinator.clear()
            scope.cancel()
        }
    }

    @Test
    fun reviewSelectAllToggleAndBulkCategoryApplyToSelectedOrAll() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val expenseRepo = FakeExpenseRepository(categories = sampleCategories)
        val coordinator = ScanCoordinator(
            scope = scope,
            expenseRepository = expenseRepo,
            settingsRepository = FakeSettingsRepository(),
            dateProvider = { today },
            geminiKeyStore = null,
            billMediaPreprocessor = null,
            billScanner = null,
            onEvent = {},
        )
        try {
            coordinator.openQuickList()
            coordinator.updateQuickListText("Milk 60\nTomatoes 40")
            coordinator.parseQuickListOffline()
            renderCoordinator(coordinator)

            val review = coordinator.scanState.value as ScanUiState.Review
            val billId = review.bills.single().id
            val milkId = review.bills.single().items[0].id
            val tomatoesId = review.bills.single().items[1].id

            rule.onNodeWithTag("scan_select_all_$billId").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText("Unselect all").assertIsDisplayed()

            // Unselect all -> button flips to Select all and Save disables
            rule.onNodeWithTag("scan_select_all_$billId").performClick()
            rule.waitForIdle()
            rule.onNodeWithText("Select all").assertIsDisplayed()
            rule.onNodeWithTag("scan_save_button").assertIsNotEnabled()

            // None selected -> bulk category applies to all items
            rule.onNodeWithTag("scan_bulk_category_$billId").performScrollTo().performClick()
            rule.onNodeWithTag("scan_bulk_category_chip_Other").performClick()
            rule.waitForIdle()
            val afterAll = (coordinator.scanState.value as ScanUiState.Review).bills.single().items
            assertEquals(listOf("Other", "Other"), afterAll.map { it.category })

            // Select all -> unselect Tomatoes -> bulk category updates only Milk
            rule.onNodeWithTag("scan_select_all_$billId").performScrollTo().performClick()
            rule.waitForIdle()
            rule.onNodeWithTag("scan_item_checkbox_$tomatoesId").performScrollTo().performClick()
            rule.waitForIdle()

            rule.onNodeWithTag("scan_bulk_category_$billId").performScrollTo().performClick()
            rule.onNodeWithTag("scan_bulk_category_chip_Dairy & Eggs").performClick()
            rule.waitForIdle()

            val finalItems = (coordinator.scanState.value as ScanUiState.Review).bills.single().items
            assertEquals("Dairy & Eggs", finalItems.first { it.id == milkId }.category)
            assertEquals("Other", finalItems.first { it.id == tomatoesId }.category)
        } finally {
            coordinator.clear()
            scope.cancel()
        }
    }

    @Test
    fun learnedAliasAppliesOnParseSavesRenamesAndClearsFromSettings() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val events = mutableListOf<UiEvent>()
        val expenseRepo = FakeExpenseRepository(
            categories = sampleCategories,
            catalog = listOf(
                ItemSuggestion(
                    name = "Amul Milk",
                    lastPricePaise = 6_000L,
                    lastDate = today,
                    usageCount = 3,
                    lastUsedAt = 1_000L,
                    category = "Dairy & Eggs",
                ),
            ),
        )
        val aliasRepo = FakeItemAliasRepository(mapOf("amul toned" to "Amul Milk"))
        val coordinator = ScanCoordinator(
            scope = scope,
            expenseRepository = expenseRepo,
            settingsRepository = FakeSettingsRepository(),
            dateProvider = { today },
            geminiKeyStore = null,
            billMediaPreprocessor = null,
            billScanner = null,
            onEvent = { events += it },
            itemAliasRepository = aliasRepo,
        )
        try {
            coordinator.openQuickList()
            coordinator.updateQuickListText("amul toned 60, bread 40")
            coordinator.parseQuickListOffline()
            renderCoordinator(coordinator)

            val review = coordinator.scanState.value as ScanUiState.Review
            val billId = review.bills.single().id
            val milkItem = review.bills.single().items.first { it.name == "Amul Milk" }
            val breadItem = review.bills.single().items.first { it.name == "bread" }

            assertEquals("amul toned", milkItem.matchedAliasFrom)
            assertEquals("Dairy & Eggs", milkItem.category)
            rule.onNodeWithTag("scan_item_row_${milkItem.id}").performScrollTo()
            rule.onNodeWithTag("scan_alias_caption_${milkItem.id}", useUnmergedTree = true)
                .assertIsDisplayed()
            rule.onNodeWithText("Matched from “amul toned”").assertIsDisplayed()

            // Rename bread -> Whole Wheat Bread and add a manual item (must not create an alias)
            rule.onNodeWithTag("scan_item_row_${breadItem.id}").performScrollTo().performClick()
            rule.onNodeWithTag("scan_item_name").performTextClearance()
            rule.onNodeWithTag("scan_item_name").performTextInput("Whole Wheat Bread")
            rule.onNodeWithTag("scan_item_dialog_save").performClick()
            rule.waitForIdle()

            rule.onNodeWithTag("scan_add_item_$billId").performScrollTo().performClick()
            rule.onNodeWithTag("scan_item_name").performTextInput("Eggs")
            rule.onNodeWithTag("scan_item_amount").performTextInput("60")
            rule.onNodeWithTag("scan_item_dialog_save").performClick()
            rule.waitForIdle()

            val updatedMilk = (coordinator.scanState.value as ScanUiState.Review)
                .bills.single().items.first { it.id == milkItem.id }
            assertEquals("amul toned", updatedMilk.matchedAliasFrom)
            val manualEggs = (coordinator.scanState.value as ScanUiState.Review)
                .bills.single().items.first { it.name == "Eggs" }
            assertEquals("", manualEggs.rawName)
            assertNull(manualEggs.matchedAliasFrom)

            rule.onNodeWithTag("scan_save_button").performClick()
            rule.waitForIdle()

            assertEquals(
                mapOf(
                    "amul toned" to "Amul Milk",
                    "bread" to "Whole Wheat Bread",
                ),
                aliasRepo.snapshot(),
            )
        } finally {
            coordinator.clear()
            scope.cancel()
        }
    }

    @Test
    fun settingsShowsLearnedAliasCountAndClearsAliases() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val events = mutableListOf<UiEvent>()
        val aliasRepo = FakeItemAliasRepository(
            mapOf(
                "amul toned" to "Amul Milk",
                "bread" to "Whole Wheat Bread",
            ),
        )
        val coordinator = ScanCoordinator(
            scope = scope,
            expenseRepository = FakeExpenseRepository(categories = sampleCategories),
            settingsRepository = FakeSettingsRepository(),
            dateProvider = { today },
            geminiKeyStore = null,
            billMediaPreprocessor = null,
            billScanner = null,
            onEvent = { events += it },
            itemAliasRepository = aliasRepo,
        )
        try {
            rule.setContent {
                val count by coordinator.learnedAliasCount.collectAsState()
                MaterialTheme {
                    SettingsScreen(
                        settings = AppSettings(),
                        today = today,
                        categories = sampleCategories,
                        importPreview = null,
                        importFailure = null,
                        isImportBusy = false,
                        updateState = UpdateUiState.Idle,
                        snackbarHostState = remember { SnackbarHostState() },
                        onBack = {},
                        onWeekStartChange = {},
                        onThemeChange = {},
                        onBudgetChange = {},
                        onRenameCategory = { _, _ -> },
                        onDeleteCategory = {},
                        onExport = {},
                        onImport = {},
                        onConfirmImport = {},
                        onCancelImport = {},
                        onDismissImportFailure = {},
                        onDeleteAll = {},
                        onCheckForUpdates = {},
                        onDownloadUpdate = {},
                        onInstallUpdate = {},
                        onCancelUpdateDownload = {},
                        onDismissUpdate = {},
                        learnedAliasCount = count,
                        onClearLearnedAliases = coordinator::clearLearnedAliases,
                    )
                }
            }

            rule.onNodeWithText("2 learned names").performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("settings_clear_aliases").performScrollTo().performClick()
            rule.waitForIdle()

            assertTrue(aliasRepo.snapshot().isEmpty())
            rule.onNodeWithText(
                "No learned names yet. Rename an item while reviewing a scan or quick list to remember it next time.",
            ).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("settings_clear_aliases").assertDoesNotExist()
            assertEquals(1, events.size)
        } finally {
            coordinator.clear()
            scope.cancel()
        }
    }

    private fun renderCoordinator(coordinator: ScanCoordinator) {
        rule.setContent {
            val state by coordinator.scanState.collectAsState()
            MaterialTheme {
                BillScanScreen(
                    state = state,
                    categories = sampleCategories,
                    today = today,
                    onPrepareCameraCapture = { null },
                    onCameraPhotoCaptured = {},
                    onScanCapturedPhotos = {},
                    onScanUris = {},
                    onOpenSettings = {},
                    onToggleItem = coordinator::toggleItem,
                    onUpdateItem = coordinator::updateItem,
                    onAddItem = coordinator::addItem,
                    onRemoveItem = coordinator::removeItem,
                    onUpdateBillDate = coordinator::updateBillDate,
                    onSave = coordinator::saveReviewedBills,
                    onDismiss = coordinator::cancelOrDismiss,
                    onOpenQuickList = coordinator::openQuickList,
                    onQuickListTextChange = coordinator::updateQuickListText,
                    onParseQuickListOffline = coordinator::parseQuickListOffline,
                    onParseQuickListWithAi = coordinator::parseQuickListWithAi,
                    onStartLiveVoice = coordinator::startLiveVoice,
                    onStopLiveVoice = coordinator::stopLiveVoice,
                    onMicPermissionDenied = coordinator::onMicPermissionDenied,
                    onSetAllItemsSelected = coordinator::setAllItemsSelected,
                    onSetCategoryForBill = coordinator::setCategoryForBill,
                    onTryAgain = coordinator::openSourcePicker,
                )
            }
        }
    }

    private object PassThroughKeyCipher : KeyCipher {
        override fun encrypt(plaintext: ByteArray): ByteArray = plaintext.copyOf()
        override fun decrypt(ciphertext: ByteArray): ByteArray = ciphertext.copyOf()
    }

    private class FakeBillScanner : BillScanner {
        val extractedTexts = mutableListOf<String>()
        var nextResult: BillScanResult = BillScanResult.Failure(BillScanFailure.EMPTY_BILL)

        override suspend fun extractBill(
            media: BillMediaPayload,
            context: BillScanContext,
        ): BillScanResult = nextResult

        override suspend fun extractFromText(
            text: String,
            context: BillScanContext,
        ): BillScanResult {
            extractedTexts += text
            return nextResult
        }

        override suspend fun validateApiKey(apiKey: String): ApiKeyCheckResult =
            ApiKeyCheckResult.Valid
    }

    private class FakeLiveSession : LiveTranscriptionSession {
        val chunksSent = mutableListOf<ByteArray>()
        val endStreamGate = CompletableDeferred<Unit>()
        var closed = false

        override suspend fun sendAudioChunk(pcm16kMonoLe: ByteArray) {
            chunksSent += pcm16kMonoLe
        }

        override suspend fun endAudioStream() {
            endStreamGate.await()
            closed = true
        }

        override fun close() {
            closed = true
        }
    }

    private class FakeLiveTranscriber : LiveTranscriber {
        val configs = mutableListOf<LiveTranscriptionConfig>()
        val sessions = mutableListOf<FakeLiveSession>()
        private val listeners = mutableListOf<(LiveTranscriptionEvent) -> Unit>()

        override suspend fun startSession(
            config: LiveTranscriptionConfig,
            onEvent: (LiveTranscriptionEvent) -> Unit,
        ): LiveTranscriptionSession {
            configs += config
            listeners += onEvent
            val session = FakeLiveSession()
            sessions += session
            onEvent(LiveTranscriptionEvent.Ready)
            return session
        }

        fun emit(sessionIndex: Int, event: LiveTranscriptionEvent) {
            listeners[sessionIndex](event)
        }
    }

    private class FakeVoiceAudioCapture : VoiceAudioCapture {
        override suspend fun streamPcm16k(onChunk: suspend (ByteArray) -> Unit) {
            onChunk(ByteArray(3_200) { 1 })
            awaitCancellation()
        }
    }

    private class FakeSettingsRepository : SettingsRepository {
        private val flow = MutableStateFlow(AppSettings())
        override val settings: Flow<AppSettings> = flow
        override suspend fun setWeekStart(weekStart: WeekStart) = Unit
        override suspend fun setTheme(theme: ThemeMode) = Unit
        override suspend fun setMonthlyBudget(paise: Long?) = Unit
        override suspend fun setScanModel(model: GeminiScanModel) = Unit
    }

    private class FakeItemAliasRepository(
        initial: Map<String, String> = emptyMap(),
    ) : ItemAliasRepository {
        private val state = MutableStateFlow(
            initial.entries.associate { (k, v) -> ItemNames.normalize(k) to v },
        )

        override fun observeCount(): Flow<Int> = state.map { it.size }
        override suspend fun getAll(): Map<String, String> = state.value
        override suspend fun saveAliases(aliases: Map<String, String>) {
            val next = state.value.toMutableMap()
            aliases.forEach { (raw, canonical) ->
                val key = ItemNames.normalize(raw)
                val value = canonical.trim()
                if (key.isNotEmpty() && value.isNotEmpty() && key != ItemNames.normalize(value)) {
                    next[key] = value
                }
            }
            state.value = next
        }

        override suspend fun clearAll() {
            state.value = emptyMap()
        }

        fun snapshot(): Map<String, String> = state.value
    }

    private class FakeExpenseRepository(
        private val categories: List<String>,
        private val catalog: List<ItemSuggestion> = emptyList(),
    ) : ExpenseRepository {
        val savedBatches = mutableListOf<List<NewExpense>>()

        override fun observeDailyTotals(range: DateRange, category: String?): Flow<List<DailyTotal>> =
            flowOf(emptyList())

        override fun observeTotal(range: DateRange, category: String?): Flow<Long> = flowOf(0L)
        override fun observeCategoryTotals(range: DateRange): Flow<List<CategoryTotal>> =
            flowOf(emptyList())

        override fun observeEntries(date: LocalDate, category: String?): Flow<List<Expense>> =
            flowOf(emptyList())

        override fun observeSuggestions(query: String): Flow<List<ItemSuggestion>> = flowOf(catalog)
        override fun observeCatalogItems(query: String, limit: Int): Flow<List<ItemSuggestion>> =
            flowOf(catalog.take(limit))

        override fun observeRecentItems(limit: Int): Flow<List<RecentItem>> = flowOf(emptyList())
        override suspend fun latestCategoryFor(name: String): String? = null
        override fun observePriceHistory(name: String, limit: Int): Flow<PriceHistory> =
            throw UnsupportedOperationException()

        override fun observeCategories(): Flow<List<String>> = flowOf(categories)
        override suspend fun entriesForDate(date: LocalDate): List<Expense> = emptyList()
        override suspend fun add(
            name: String,
            amountPaise: Long,
            date: LocalDate,
            category: String,
            quantityMilli: Long?,
            unit: String?,
        ): Expense = throw UnsupportedOperationException()

        override suspend fun addBatch(expenses: List<NewExpense>): Int {
            savedBatches += expenses
            return expenses.size
        }

        override suspend fun update(
            id: Long,
            name: String,
            amountPaise: Long,
            date: LocalDate,
            category: String,
            quantityMilli: Long?,
            unit: String?,
        ) = Unit

        override suspend fun delete(id: Long) = Unit
        override suspend fun restore(expense: Expense) = Unit
        override suspend fun addCategory(name: String): Boolean = false
        override suspend fun renameCategory(oldName: String, newName: String): Boolean = false
        override suspend fun deleteCategory(name: String): Boolean = false
        override suspend fun all(): List<Expense> = emptyList()
        override suspend fun importAll(expenses: List<Expense>): Int = 0
        override suspend fun existingUids(): Set<String> = emptySet()
        override suspend fun clearAll() = Unit
    }
}
