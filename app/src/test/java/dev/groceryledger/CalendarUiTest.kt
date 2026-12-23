package dev.groceryledger

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w360dp-h640dp-xhdpi")
class CalendarUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun showsCalendarAndOpensTheAddSheet() {
        composeRule.onNodeWithText("Grocery Ledger").assertExists()
        composeRule.onNodeWithText("By category").assertExists()
        composeRule.onNodeWithContentDescription("Add item").assertExists().performClick()
        composeRule.onNodeWithText("Add entry", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("Item name", useUnmergedTree = true).assertExists()
    }

    @Test
    fun categoryBreakdownExpands() {
        composeRule.onNodeWithText("By category").performClick()
        composeRule.onNodeWithContentDescription("Hide category totals").assertExists()
    }

    @Test
    fun opensSettings() {
        composeRule.onNodeWithContentDescription("Settings").performClick()
        composeRule.onNodeWithText("Week starts on").assertExists()
        composeRule.onNodeWithText("Categories").assertExists()
        composeRule.onNodeWithText("Bill scanning (AI)").performScrollTo().assertExists()
        composeRule.onNodeWithText("Export CSV").assertExists()
        composeRule.onNodeWithText("Delete all data").assertExists()
        composeRule.onNodeWithText("Check for updates").assertExists()
    }

    @Test
    fun scanBillFabExistsAndOpensScanFlow() {
        composeRule.onNodeWithTag("scan_bill_fab").assertExists().performClick()
        composeRule.onNodeWithText("Scan bill or Blinkit order").assertExists()
    }

    @Test
    fun opensItemSearch() {
        composeRule.onNodeWithContentDescription("Search items").performClick()
        composeRule.onNodeWithTag("search_items_input").assertExists()
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.onNodeWithText("Grocery Ledger").assertExists()
    }
}
