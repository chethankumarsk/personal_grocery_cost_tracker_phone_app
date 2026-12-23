package dev.groceryledger

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.groceryledger.domain.date.DateRanges
import dev.groceryledger.domain.model.Categories
import dev.groceryledger.domain.model.ItemSuggestion
import dev.groceryledger.ui.search.ItemSearchScreen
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
class ItemSearchUiTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun showsEmptyLibraryMessageWhenQueryIsBlankAndNoResults() {
        rule.setContent {
            MaterialTheme {
                ItemSearchScreen(
                    query = "",
                    results = emptyList(),
                    onQueryChange = {},
                    onSelectItem = {},
                    onBack = {},
                )
            }
        }

        rule.onNodeWithText("No items recorded yet. Add an entry to build your item history.")
            .assertExists()
    }

    @Test
    fun showsNoResultsMessageWhenQueryIsNonBlankAndNoResults() {
        rule.setContent {
            MaterialTheme {
                ItemSearchScreen(
                    query = "avocado",
                    results = emptyList(),
                    onQueryChange = {},
                    onSelectItem = {},
                    onBack = {},
                )
            }
        }

        rule.onNodeWithText("No matching items.").assertExists()
    }

    @Test
    fun typingAndClearingQueryInvokesOnQueryChange() {
        val queries = mutableListOf<String>()
        rule.setContent {
            var query by remember { mutableStateOf("") }
            MaterialTheme {
                ItemSearchScreen(
                    query = query,
                    results = emptyList(),
                    onQueryChange = {
                        query = it
                        queries += it
                    },
                    onSelectItem = {},
                    onBack = {},
                )
            }
        }

        rule.onNodeWithTag("search_items_input").performTextInput("mi")
        rule.onNodeWithContentDescription("Clear").performClick()

        assertEquals(listOf("mi", ""), queries)
    }

    @Test
    fun displaysMetadataInvokesSelectAndBack() {
        val date = LocalDate.of(2026, 12, 20)
        val rice = ItemSuggestion(
            name = "Rice",
            lastPricePaise = 8_000,
            lastDate = date,
            usageCount = 3,
            lastUsedAt = 10L,
            category = "Grains",
            quantityMilli = 2_000,
            unit = "kg",
        )
        val salt = ItemSuggestion(
            name = "Salt",
            lastPricePaise = 2_500,
            lastDate = date,
            usageCount = 1,
            lastUsedAt = 5L,
            category = Categories.UNCATEGORIZED,
        )
        var selected: ItemSuggestion? = null
        var backClicked = false

        rule.setContent {
            MaterialTheme {
                ItemSearchScreen(
                    query = "",
                    results = listOf(rice, salt),
                    onQueryChange = {},
                    onSelectItem = { selected = it },
                    onBack = { backClicked = true },
                )
            }
        }

        val formattedDate = DateRanges.formatDayWithYear(date)
        rule.onNodeWithText("Rice").assertExists()
        rule.onNodeWithText("Grains").assertExists()
        rule.onNodeWithText("Last paid ₹80 on $formattedDate · ₹40/kg").assertExists()
        rule.onNodeWithText("3 purchases").assertExists()

        rule.onNodeWithText("Salt").assertExists()
        rule.onAllNodesWithText(Categories.UNCATEGORIZED).assertCountEquals(0)
        rule.onNodeWithText("Last paid ₹25 on $formattedDate").assertExists()
        rule.onNodeWithText("1 purchase").assertExists()

        rule.onNodeWithContentDescription("Price history for Rice").performClick()
        assertEquals(rice, selected)

        rule.onNodeWithContentDescription("Back").performClick()
        assertTrue(backClicked)
    }
}
