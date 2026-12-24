package dev.groceryledger

import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import dev.groceryledger.domain.model.AppSettings
import dev.groceryledger.domain.model.GeminiScanModel
import dev.groceryledger.domain.scan.BillScanFailure
import dev.groceryledger.ui.KeyTestState
import dev.groceryledger.ui.UpdateUiState
import dev.groceryledger.ui.settings.SettingsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w360dp-h640dp-xhdpi")
class MainActivityTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun activityLaunchesWithoutCrashing() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            shadowOf(Looper.getMainLooper()).idle()
            assertNotNull(activity)
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun openBillScanActionOpensScanScreenAndClearsIntent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_BILL_SCAN
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java, launchIntent).setup()
        try {
            val activity = controller.get()
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.waitForIdle()
            composeRule.onNodeWithText(context.getString(R.string.scan_sheet_title)).assertExists()
            assertNotEquals(MainActivity.ACTION_OPEN_BILL_SCAN, activity.intent.action)
            assertFalse(activity.intent.hasExtra(MainActivity.EXTRA_OPEN_BILL_SCAN))
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun openShoppingListActionOpensShoppingListScreenAndClearsIntent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_SHOPPING_LIST
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java, launchIntent).setup()
        try {
            val activity = controller.get()
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.waitForIdle()
            composeRule.onNodeWithText(context.getString(R.string.shopping_list)).assertExists()
            assertNotEquals(MainActivity.ACTION_OPEN_SHOPPING_LIST, activity.intent.action)
            assertFalse(activity.intent.hasExtra(MainActivity.EXTRA_OPEN_SHOPPING_LIST))
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun settingsRendersAiScanSectionModelChipsAndKeyDialog() {
        var savedKey: String? = null
        var selectedModel: GeminiScanModel = GeminiScanModel.HELIUM

        composeRule.setContent {
            MaterialTheme {
                SettingsScreen(
                    settings = AppSettings(scanModel = selectedModel),
                    today = LocalDate.of(2026, 12, 23),
                    categories = emptyList(),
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
                    onSaveGeminiKey = { savedKey = it },
                    onScanModelChange = { selectedModel = it },
                )
            }
        }

        composeRule.onNodeWithText("Bill scanning (AI)").performScrollTo().assertExists()
        composeRule.onNodeWithText("No API key saved.").performScrollTo().assertExists()
        composeRule.onNodeWithText("Gemini Helium").performScrollTo().assertExists()
        composeRule.onNodeWithText("Gemini 3.5 Flash-Lite")
            .performScrollTo()
            .assertExists()
            .performClick()
        assertEquals(GeminiScanModel.FLASH_LITE, selectedModel)

        composeRule.onNodeWithText("Set API key").performScrollTo().performClick()
        composeRule.onNodeWithText("Save").performClick()
        composeRule.onNodeWithText("Enter a valid API key.").assertExists()

        composeRule.onNodeWithTag("gemini_key_input").performTextInput("AIzaTestKey1234")
        composeRule.onNodeWithText("Save").performClick()
        assertEquals("AIzaTestKey1234", savedKey)
    }

    @Test
    fun settingsShowsMaskedKeyActionsAndTestFeedback() {
        var tested = false
        var cleared = false

        composeRule.setContent {
            MaterialTheme {
                SettingsScreen(
                    settings = AppSettings(),
                    today = LocalDate.of(2026, 12, 23),
                    categories = emptyList(),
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
                    maskedGeminiKey = "AIza...1234",
                    geminiKeyTestState = KeyTestState.Failed(BillScanFailure.INVALID_API_KEY),
                    onClearGeminiKey = { cleared = true },
                    onTestGeminiKey = { tested = true },
                )
            }
        }

        composeRule.onNodeWithText("Saved key: AIza...1234").performScrollTo().assertExists()
        composeRule.onNodeWithText("Change key").performScrollTo().assertExists()
        composeRule.onNodeWithText("Key rejected or invalid.").performScrollTo().assertExists()
        composeRule.onNodeWithText("Test key").performScrollTo().performClick()
        composeRule.onNodeWithText("Remove key").performScrollTo().performClick()

        assertTrue(tested)
        assertTrue(cleared)
    }
}
