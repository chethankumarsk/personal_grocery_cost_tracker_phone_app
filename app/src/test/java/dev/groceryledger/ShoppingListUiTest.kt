package dev.groceryledger

import android.os.Looper
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import dev.groceryledger.domain.model.ItemSuggestion
import dev.groceryledger.domain.model.ShoppingItem
import dev.groceryledger.ui.shopping.ShoppingListScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w360dp-h640dp-xhdpi")
class ShoppingListUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val app: GroceryLedgerApplication
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearData() = runBlocking {
        app.container.expenseRepository.clearAll()
        app.container.shoppingListRepository.clear()
    }

    @Test
    fun itemsCanBeAddedCheckedAndConvertedFromTheScreen() {
        composeRule.onNodeWithContentDescription("Shopping list").performClick()
        composeRule.onNodeWithText("Shopping list").assertExists()

        composeRule.onNodeWithTag("shopping_item_name").performTextInput("Milk")
        composeRule.onNodeWithTag("shopping_amount").performClick()
        composeRule.onNodeWithTag("shopping_amount").performTextInput("60")
        composeRule.onNodeWithText("Add").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runBlocking {
                app.container.shoppingListRepository.observeItems().first()
                    .any { it.name == "Milk" && it.amountPaise == 6_000L }
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodes(isToggleable()).onFirst().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runBlocking { app.container.shoppingListRepository.checkedItems().isNotEmpty() }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("shopping_add_checked")
                .fetchSemanticsNodes()
                .any { node -> node.config.getOrNull(SemanticsProperties.Disabled) == null }
        }
        composeRule.onNodeWithTag("shopping_add_checked").assertIsEnabled()
    }

    @Test
    fun addingCatalogItemWithoutAmountAutoFillsLastPaidPrice() {
        runBlocking {
            app.container.expenseRepository.add("Milk", 5_000L, LocalDate.now().minusDays(5))
            app.container.expenseRepository.add("Milk", 6_500L, LocalDate.now().minusDays(1))
        }

        composeRule.onNodeWithContentDescription("Shopping list").performClick()
        composeRule.onNodeWithTag("shopping_item_name").performTextInput("milk")
        composeRule.onNodeWithText("Add").performClick()

        waitForCondition {
            runBlocking {
                app.container.shoppingListRepository.observeItems().first()
                    .any { it.name == "milk" && it.amountPaise == 6_500L }
            }
        }
        waitForCondition {
            composeRule.onAllNodesWithText("₹65").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("₹65").assertExists()
    }

    @Test
    fun checkingUnpricedCatalogItemAutoFillsLastPaidPrice() {
        runBlocking {
            app.container.expenseRepository.add("Curd", 3_500L, LocalDate.now().minusDays(2))
            app.container.shoppingListRepository.add("Curd", null)
        }

        composeRule.onNodeWithContentDescription("Shopping list").performClick()
        waitForCondition {
            composeRule.onAllNodesWithText("Tap to add price").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onAllNodes(isToggleable()).onFirst().performClick()
        waitForCondition {
            runBlocking {
                app.container.shoppingListRepository.observeItems().first()
                    .any { it.name == "Curd" && it.isChecked && it.amountPaise == 3_500L }
            }
        }

        waitForCondition {
            composeRule.onAllNodesWithText("₹35").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Tap to add price").assertDoesNotExist()
        composeRule.onNodeWithTag("shopping_add_checked")
            .assertIsEnabled()
            .assertTextEquals("Add 1 checked to today (₹35)")
    }

    @Test
    fun checkingUnknownUnpricedItemKeepsNullAmountAndShowsHint() {
        composeRule.onNodeWithContentDescription("Shopping list").performClick()
        composeRule.onNodeWithTag("shopping_item_name").performTextInput("Dragonfruit")
        composeRule.onNodeWithText("Add").performClick()

        waitForCondition {
            runBlocking {
                app.container.shoppingListRepository.observeItems().first()
                    .any { it.name == "Dragonfruit" && it.amountPaise == null }
            }
        }
        waitForCondition {
            composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onAllNodes(isToggleable()).onFirst().performClick()
        waitForCondition {
            runBlocking {
                app.container.shoppingListRepository.checkedItems()
                    .any { it.name == "Dragonfruit" && it.amountPaise == null }
            }
        }
        waitForCondition {
            composeRule.onAllNodesWithTag("shopping_add_checked")
                .fetchSemanticsNodes()
                .any { node -> node.config.getOrNull(SemanticsProperties.Disabled) == null }
        }

        composeRule.onNodeWithText("Tap to add price").assertExists()
        composeRule.onNodeWithTag("shopping_add_checked")
            .assertIsEnabled()
            .assertTextEquals("Add checked to today")
    }

    private fun waitForCondition(condition: () -> Boolean) {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w360dp-h640dp-xhdpi")
class ShoppingListScreenTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun tappingRowOpensEditDialogAndUpdatesItem() {
        val updates = mutableListOf<Triple<Long, String, String>>()
        val item = ShoppingItem(
            id = 42L,
            name = "Milk",
            amountPaise = 6_000L,
            isChecked = false,
            createdAt = 1L,
        )

        rule.setContent {
            MaterialTheme {
                ShoppingListScreen(
                    items = listOf(item),
                    snackbarHostState = remember { SnackbarHostState() },
                    onBack = {},
                    onAdd = { _, _ -> },
                    onToggle = {},
                    onDelete = {},
                    onAddChecked = {},
                    onClear = {},
                    onUpdateItem = { id, name, amount -> updates.add(Triple(id, name, amount)) },
                )
            }
        }

        rule.onNodeWithText("Milk").performClick()
        rule.onNodeWithText("Edit item").assertExists()

        val dialogFields = rule.onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog()))
        dialogFields[0].performTextClearance()
        dialogFields[0].performTextInput("Whole Milk")
        dialogFields[1].performTextClearance()
        dialogFields[1].performTextInput("75")
        rule.onNodeWithText("Save").performClick()

        assertEquals(listOf(Triple(42L, "Whole Milk", "75")), updates)
    }

    @Test
    fun suggestionChipFillsNameAndPriceAndClearsQuery() {
        val queries = mutableListOf<String>()
        val suggestion = ItemSuggestion(
            name = "Milk",
            lastPricePaise = 6_050L,
            lastDate = LocalDate.of(2026, 12, 1),
            usageCount = 3,
            lastUsedAt = 1L,
        )

        rule.setContent {
            MaterialTheme {
                ShoppingListScreen(
                    items = emptyList(),
                    snackbarHostState = remember { SnackbarHostState() },
                    onBack = {},
                    onAdd = { _, _ -> },
                    onToggle = {},
                    onDelete = {},
                    onAddChecked = {},
                    onClear = {},
                    suggestions = listOf(suggestion),
                    onQueryChange = { queries.add(it) },
                )
            }
        }

        rule.onNodeWithTag("shopping_item_name").performTextInput("Mi")
        rule.onNodeWithText("Suggestions").assertExists()
        rule.onNodeWithText("Milk · ₹60.50").performClick()

        rule.onNodeWithTag("shopping_item_name").assertTextContains("Milk")
        rule.onNodeWithTag("shopping_amount").assertTextContains("60.50")
        assertEquals("", queries.last())
    }

    @Test
    fun clearListRequiresConfirmationBeforeClearing() {
        var clearCount = 0
        val item = ShoppingItem(
            id = 1L,
            name = "Bread",
            amountPaise = 4_000L,
            isChecked = false,
            createdAt = 1L,
        )

        rule.setContent {
            MaterialTheme {
                ShoppingListScreen(
                    items = listOf(item),
                    snackbarHostState = remember { SnackbarHostState() },
                    onBack = {},
                    onAdd = { _, _ -> },
                    onToggle = {},
                    onDelete = {},
                    onAddChecked = {},
                    onClear = { clearCount++ },
                )
            }
        }

        rule.onNodeWithText("Clear list").performScrollTo().performClick()
        rule.onNodeWithText("Clear shopping list?").assertExists()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(0, clearCount)

        rule.onNodeWithText("Clear list").performScrollTo().performClick()
        rule.onNodeWithText("Clear shopping list?").assertExists()
        rule.onNodeWithText("Clear").performClick()
        assertEquals(1, clearCount)
    }

    @Test
    fun checkedButtonDisplaysCountAndFormattedTotalForPricedCheckedItems() {
        val items = listOf(
            ShoppingItem(id = 1L, name = "Milk", amountPaise = 6_000L, isChecked = true, createdAt = 1L),
            ShoppingItem(id = 2L, name = "Bread", amountPaise = 4_500L, isChecked = true, createdAt = 2L),
            ShoppingItem(id = 3L, name = "Coriander", amountPaise = null, isChecked = true, createdAt = 3L),
            ShoppingItem(id = 4L, name = "Oil", amountPaise = 18_000L, isChecked = false, createdAt = 4L),
        )

        rule.setContent {
            MaterialTheme {
                ShoppingListScreen(
                    items = items,
                    snackbarHostState = remember { SnackbarHostState() },
                    onBack = {},
                    onAdd = { _, _ -> },
                    onToggle = {},
                    onDelete = {},
                    onAddChecked = {},
                    onClear = {},
                )
            }
        }

        rule.onNodeWithText("Tap to add price").assertExists()
        rule.onNodeWithTag("shopping_add_checked")
            .assertIsEnabled()
            .assertTextEquals("Add 2 checked to today (₹105)")
    }

    @Test
    fun checkedButtonUsesSingularLabelForSinglePricedCheckedItem() {
        val item = ShoppingItem(
            id = 1L,
            name = "Milk",
            amountPaise = 6_000L,
            isChecked = true,
            createdAt = 1L,
        )

        rule.setContent {
            MaterialTheme {
                ShoppingListScreen(
                    items = listOf(item),
                    snackbarHostState = remember { SnackbarHostState() },
                    onBack = {},
                    onAdd = { _, _ -> },
                    onToggle = {},
                    onDelete = {},
                    onAddChecked = {},
                    onClear = {},
                )
            }
        }

        rule.onNodeWithTag("shopping_add_checked")
            .assertIsEnabled()
            .assertTextEquals("Add 1 checked to today (₹60)")
    }
}
