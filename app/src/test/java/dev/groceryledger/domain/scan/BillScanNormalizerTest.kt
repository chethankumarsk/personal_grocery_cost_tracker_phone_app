package dev.groceryledger.domain.scan

import dev.groceryledger.domain.model.Categories
import dev.groceryledger.domain.model.Expense
import dev.groceryledger.domain.model.GeminiScanModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class BillScanNormalizerTest {
    private val today = LocalDate.of(2026, 10, 29)
    private val context = BillScanContext(
        today = today,
        categories = listOf("Vegetables & Fruits", "Dairy & Eggs", "Grains & Pulses", "Snacks & Beverages"),
        knownItemNames = listOf("Amul Taaza Milk", "Brown Bread"),
        model = GeminiScanModel.HELIUM,
    )

    @Test
    fun parsesIsoAndIndianDateFormats() {
        val cases = listOf(
            "2026-10-25" to LocalDate.of(2026, 10, 25),
            "25/10/2026" to LocalDate.of(2026, 10, 25),
            "5/4/2026" to LocalDate.of(2026, 4, 5),
            "25-10-2026" to LocalDate.of(2026, 10, 25),
            "25/10/26" to LocalDate.of(2026, 10, 25),
            "25 Oct 2026" to LocalDate.of(2026, 10, 25),
            "5 oct 2026" to LocalDate.of(2026, 10, 5),
            "25-OCT-2026" to LocalDate.of(2026, 10, 25),
            "25 Oct, 2026" to LocalDate.of(2026, 10, 25),
        )

        for ((rawDate, expected) in cases) {
            val bill = BillScanNormalizer.normalize(
                RawBillExtraction(dateRaw = rawDate),
                context,
            )
            assertEquals("rawDate=$rawDate", expected, bill.date)
            assertEquals("rawDate=$rawDate", BillDateStatus.EXTRACTED, bill.dateStatus)
        }
    }

    @Test
    fun defaultsBlankOrInvalidDatesAndClampsFutureDates() {
        val blank = BillScanNormalizer.normalize(RawBillExtraction(dateRaw = "   "), context)
        assertEquals(today, blank.date)
        assertEquals(BillDateStatus.DEFAULTED_TODAY, blank.dateStatus)

        val invalidCalendarDate = BillScanNormalizer.normalize(RawBillExtraction(dateRaw = "31/02/2026"), context)
        assertEquals(today, invalidCalendarDate.date)
        assertEquals(BillDateStatus.DEFAULTED_TODAY, invalidCalendarDate.dateStatus)

        val garbage = BillScanNormalizer.normalize(RawBillExtraction(dateRaw = "yesterday"), context)
        assertEquals(today, garbage.date)
        assertEquals(BillDateStatus.DEFAULTED_TODAY, garbage.dateStatus)

        val future = BillScanNormalizer.normalize(RawBillExtraction(dateRaw = "2026-11-05"), context)
        assertEquals(today, future.date)
        assertEquals(BillDateStatus.CLAMPED_FUTURE, future.dateStatus)
    }

    @Test
    fun stripsObviousFeeLinesWithoutDroppingGroceries() {
        val raw = RawBillExtraction(
            dateRaw = "2026-10-28",
            storeName = "  Blinkit  ",
            printedTotalInr = "₹245.50",
            ignoredFeesNote = "GST ignored",
            items = listOf(
                RawBillItem("Amul Taaza Milk", "60"),
                RawBillItem("Delivery Fee", "25"),
                RawBillItem("Handling Charge (incl. GST)", "4"),
                RawBillItem("Platform Fee", "6"),
                RawBillItem("Small Cart Fee", "20"),
                RawBillItem("Surge Fee", "15"),
                RawBillItem("Rain Fee", "10"),
                RawBillItem("Packaging Charge", "5"),
                RawBillItem("Tip", "20"),
                RawBillItem("Feeding India Donation", "2"),
                RawBillItem("Tea Bag", "95"),
                RawBillItem("Tip Top Biscuit", "30"),
                RawBillItem("Garbage Bag", "80"),
            ),
        )

        val bill = BillScanNormalizer.normalize(raw, context)

        assertEquals("Blinkit", bill.storeName)
        assertEquals(24_550L, bill.printedTotalPaise)
        assertEquals(
            listOf("Amul Taaza Milk", "Tea Bag", "Tip Top Biscuit", "Garbage Bag"),
            bill.items.map { it.name },
        )
        assertTrue(bill.ignoredFeesNote.contains("GST ignored"))
        assertTrue(bill.ignoredFeesNote.contains("Filtered:"))
        assertTrue(bill.ignoredFeesNote.contains("Delivery Fee"))
        assertTrue(bill.ignoredFeesNote.contains("Tip"))
    }

    @Test
    fun dropsBlankNamesAndNonPositiveOrInvalidAmountsAndCapsNameLength() {
        val longName = "A".repeat(95)
        val raw = RawBillExtraction(
            dateRaw = "2026-10-28",
            printedTotalInr = "bad",
            items = listOf(
                RawBillItem("   ", "50"),
                RawBillItem("Zero Item", "0"),
                RawBillItem("Zero Decimal", "0.00"),
                RawBillItem("Negative Item", "-20"),
                RawBillItem("Invalid Amount", "abc"),
                RawBillItem("Empty Amount", ""),
                RawBillItem(longName, "1,234.50"),
            ),
        )

        val bill = BillScanNormalizer.normalize(raw, context)

        assertNull(bill.printedTotalPaise)
        assertEquals(1, bill.items.size)
        val item = bill.items.single()
        assertEquals(80, item.name.length)
        assertEquals(123_450L, item.amountPaise)
    }

    @Test
    fun canonicalizesCategoriesAndParsesQuantityAndUnit() {
        val raw = RawBillExtraction(
            items = listOf(
                RawBillItem("Milk", "64", quantity = "1", unit = "l", category = "dairy  &  eggs"),
                RawBillItem("Rice", "180.50", quantity = "2.5", unit = "KG", category = "Unknown Category"),
                RawBillItem("Eggs", "70", quantity = "6", unit = "dozen", category = "Dairy & Eggs"),
                RawBillItem("Oil", "150", quantity = "abc", unit = "L", category = ""),
                RawBillItem("Salt", "28", quantity = "1", unit = "", category = "grains & pulses"),
            ),
        )

        val bill = BillScanNormalizer.normalize(raw, context)

        val milk = bill.items[0]
        assertEquals("Dairy & Eggs", milk.category)
        assertEquals(1_000L, milk.quantityMilli)
        assertEquals("L", milk.unit)

        val rice = bill.items[1]
        assertEquals(Categories.UNCATEGORIZED, rice.category)
        assertEquals(2_500L, rice.quantityMilli)
        assertEquals("kg", rice.unit)

        val eggs = bill.items[2]
        assertEquals("Dairy & Eggs", eggs.category)
        assertNull(eggs.quantityMilli)
        assertNull(eggs.unit)

        val oil = bill.items[3]
        assertEquals(Categories.UNCATEGORIZED, oil.category)
        assertNull(oil.quantityMilli)
        assertNull(oil.unit)

        val salt = bill.items[4]
        assertEquals("Grains & Pulses", salt.category)
        assertNull(salt.quantityMilli)
        assertNull(salt.unit)
    }

    @Test
    fun markDuplicatesMatchesNormalizedNameAndAmountOnDate() {
        val existing = listOf(
            Expense(
                id = 1L,
                uid = "u1",
                name = "  Amul   Taaza Milk ",
                amountPaise = 6_400L,
                date = today,
                createdAt = 1L,
                updatedAt = 1L,
            ),
            Expense(
                id = 2L,
                uid = "u2",
                name = "Brown Bread",
                amountPaise = 4_000L,
                date = today,
                createdAt = 2L,
                updatedAt = 2L,
            ),
        )

        val extracted = listOf(
            ExtractedBillItem("amul taaza milk", 6_400L, null, null, Categories.UNCATEGORIZED),
            ExtractedBillItem("Brown Bread", 4_500L, null, null, Categories.UNCATEGORIZED),
            ExtractedBillItem("Curd", 3_500L, null, null, Categories.UNCATEGORIZED, isPossibleDuplicate = true),
        )

        val marked = BillScanNormalizer.markDuplicates(extracted, existing)

        assertTrue(marked[0].isPossibleDuplicate)
        assertFalse(marked[1].isPossibleDuplicate)
        assertFalse(marked[2].isPossibleDuplicate)
    }

    @Test
    fun appliesAliasesPreservesRawNameAndHandlesMatchedAliasFrom() {
        val longAlias = "B".repeat(95)
        val aliasedContext = context.copy(
            aliases = mapOf(
                "amul taaza tnd 500ml" to "  Amul Taaza Milk  ",
                "brown bread" to "BROWN BREAD",
                "blank target" to "   ",
                "long target" to longAlias,
            ),
        )
        val raw = RawBillExtraction(
            items = listOf(
                RawBillItem("  Amul   Taaza TND 500ml ", "28"),
                RawBillItem("Brown Bread", "45"),
                RawBillItem("Blank Target", "10"),
                RawBillItem("Long Target", "99"),
            ),
        )

        val bill = BillScanNormalizer.normalize(raw, aliasedContext)

        assertEquals(4, bill.items.size)

        val milk = bill.items[0]
        assertEquals("Amul Taaza Milk", milk.name)
        assertEquals("Amul Taaza TND 500ml", milk.rawName)
        assertEquals("Amul Taaza TND 500ml", milk.matchedAliasFrom)

        val bread = bill.items[1]
        assertEquals("BROWN BREAD", bread.name)
        assertEquals("Brown Bread", bread.rawName)
        assertNull(bread.matchedAliasFrom)

        val blank = bill.items[2]
        assertEquals("Blank Target", blank.name)
        assertEquals("Blank Target", blank.rawName)
        assertNull(blank.matchedAliasFrom)

        val longItem = bill.items[3]
        assertEquals(80, longItem.name.length)
        assertEquals("Long Target", longItem.rawName)
        assertEquals("Long Target", longItem.matchedAliasFrom)
    }

    @Test
    fun resolvesCatalogCategoryInheritanceForAliasesAndFallbackOtherwise() {
        val aliasedContext = context.copy(
            aliases = mapOf(
                "amul tnd" to "Amul Taaza Milk",
                "curd pouch" to "Curd",
                "mystery pack" to "Mystery Item",
            ),
            catalogCategories = mapOf(
                "amul taaza milk" to "Dairy & Eggs",
                "curd" to Categories.UNCATEGORIZED,
                "brown bread" to "Bakery",
                "loose onions" to "Vegetables & Fruits",
                "blank cat" to "   ",
            ),
        )
        val raw = RawBillExtraction(
            items = listOf(
                // Aliased item inherits non-Uncategorized catalog category even when AI picks another
                RawBillItem("Amul TND", "28", category = "Snacks & Beverages"),
                // Aliased item keeps AI category when catalog category is Uncategorized
                RawBillItem("Curd Pouch", "35", category = "Dairy & Eggs"),
                // Aliased item keeps AI category when catalog has no entry
                RawBillItem("Mystery Pack", "50", category = "Grains & Pulses"),
                // Non-aliased item falls back to catalog category when AI returns Uncategorized
                RawBillItem("Loose Onions", "40", category = ""),
                // Non-aliased item keeps resolved AI category when AI is categorized
                RawBillItem("Brown Bread", "45", category = "Grains & Pulses"),
                // Blank catalog category falls back to Uncategorized
                RawBillItem("Blank Cat", "20", category = "Unknown"),
            ),
        )

        val bill = BillScanNormalizer.normalize(raw, aliasedContext)

        assertEquals("Dairy & Eggs", bill.items[0].category)
        assertEquals("Dairy & Eggs", bill.items[1].category)
        assertEquals("Grains & Pulses", bill.items[2].category)
        assertEquals("Vegetables & Fruits", bill.items[3].category)
        assertEquals("Grains & Pulses", bill.items[4].category)
        assertEquals(Categories.UNCATEGORIZED, bill.items[5].category)
    }

    @Test
    fun geminiScanModelFromIdFallsBackToHelium() {
        assertEquals(GeminiScanModel.HELIUM, GeminiScanModel.fromId("gemini-helium"))
        assertEquals(GeminiScanModel.FLASH_LITE, GeminiScanModel.fromId("gemini-3.5-flash-lite"))
        assertEquals(GeminiScanModel.FLASH_LITE, GeminiScanModel.fromId("  GEMINI-3.5-FLASH-LITE  "))
        assertEquals(GeminiScanModel.HELIUM, GeminiScanModel.fromId("unknown-model"))
        assertEquals(GeminiScanModel.HELIUM, GeminiScanModel.fromId(null))
    }
}
