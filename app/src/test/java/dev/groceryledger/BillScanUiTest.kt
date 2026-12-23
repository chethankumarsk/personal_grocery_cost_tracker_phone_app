package dev.groceryledger

import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import dev.groceryledger.domain.scan.BillDateStatus
import dev.groceryledger.domain.scan.BillScanFailure
import dev.groceryledger.ui.ReviewedBill
import dev.groceryledger.ui.ReviewedBillItem
import dev.groceryledger.ui.ScanUiState
import dev.groceryledger.ui.scan.BillScanScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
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
                )
            }
        }
    }

    @Test
    fun sourcePickerWithoutApiKeyShowsSetupAndOpensSettings() {
        var openedSettings = false
        render(
            state = ScanUiState.SourcePicker(hasApiKey = false),
            onOpenSettings = { openedSettings = true },
        )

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
}
