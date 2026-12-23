package dev.groceryledger.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.groceryledger.domain.date.DateRange
import dev.groceryledger.domain.model.Categories
import dev.groceryledger.domain.model.Expense
import dev.groceryledger.domain.repository.NewExpense
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OfflineExpenseRepositoryTest {
    private lateinit var database: GroceryDatabase
    private lateinit var repository: OfflineExpenseRepository

    private val date = LocalDate.of(2026, 10, 29)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, GroceryDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = OfflineExpenseRepository(
            database = database,
            expenseDao = database.expenseDao(),
            catalogDao = database.itemCatalogDao(),
            categoryDao = database.categoryDao(),
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun totalsAndSuggestionsReflectEntries() = runBlocking {
        repository.add("Milk", 6_000, date)
        repository.add("Milk", 6_200, date.plusDays(1))
        repository.add("Bread", 4_000, date)

        val dayTotal = repository.observeTotal(DateRange(date, date)).first()
        assertEquals(10_000L, dayTotal)

        val twoDayTotal = repository.observeTotal(DateRange(date, date.plusDays(1))).first()
        assertEquals(16_200L, twoDayTotal)

        val suggestions = repository.observeSuggestions("mi").first()
        assertEquals(1, suggestions.size)
        assertEquals("Milk", suggestions.single().name)
        assertEquals(6_200L, suggestions.single().lastPricePaise)
        assertEquals(date.plusDays(1), suggestions.single().lastDate)
        assertEquals(2, suggestions.single().usageCount)
    }

    @Test
    fun deleteAndRestoreKeepTheCatalogConsistent() = runBlocking {
        val milk = repository.add("Milk", 6_000, date)
        repository.add("Bread", 4_000, date)

        repository.delete(milk.id)
        assertTrue(repository.observeSuggestions("mi").first().isEmpty())

        repository.restore(milk)
        val restored = repository.observeSuggestions("mi").first()
        assertEquals(1, restored.size)
        assertEquals("Milk", restored.single().name)
    }

    @Test
    fun importRebuildsTheCatalog() = runBlocking {
        val entries = listOf(
            Expense(
                id = 0,
                uid = UUID.randomUUID().toString(),
                name = "Rice",
                amountPaise = 12_000,
                date = date,
                createdAt = 1,
                updatedAt = 1,
            ),
            Expense(
                id = 0,
                uid = UUID.randomUUID().toString(),
                name = "Rice",
                amountPaise = 13_500,
                date = date.plusDays(2),
                createdAt = 2,
                updatedAt = 2,
            ),
        )

        repository.importAll(entries)

        assertEquals(2, database.expenseDao().count())
        val suggestions = repository.observeSuggestions("ri").first()
        assertEquals(1, suggestions.size)
        assertEquals("Rice", suggestions.single().name)
        assertEquals(13_500L, suggestions.single().lastPricePaise)
        assertEquals(2, suggestions.single().usageCount)
    }

    @Test
    fun suggestionsCarryTheLatestUnitPrice() = runBlocking {
        repository.add("Rice", 8_000, date, quantityMilli = 2_000, unit = "kg")
        repository.add("Milk", 6_000, date)

        val rice = repository.observeSuggestions("ri").first().single()
        assertEquals(4_000L, rice.unitPricePaise)
        assertEquals("kg", rice.unitPriceLabel)

        val milk = repository.observeSuggestions("mi").first().single()
        assertEquals(null, milk.unitPricePaise)
        assertEquals(null, milk.unitPriceLabel)
    }

    @Test
    fun suggestionsFollowTheLatestPurchaseWhenTheUnitChanges() = runBlocking {
        repository.add("Rice", 8_000, date, quantityMilli = 2_000, unit = "kg")
        repository.add("Rice", 5_000, date.plusDays(1), quantityMilli = 500_000, unit = "g")

        val rice = repository.observeSuggestions("ri").first().single()
        assertEquals(10_000L, rice.unitPricePaise)
        assertEquals("kg", rice.unitPriceLabel)
    }

    @Test
    fun categoryTotalsAggregateTheSelectedRange() = runBlocking {
        repository.add("Milk", 6_000, date, category = "Dairy")
        repository.add("Cheese", 4_000, date.plusDays(1), category = "Dairy")
        repository.add("Chips", 2_000, date, category = "Snacks")
        repository.add("Soap", 1_000, date)
        repository.add("Rice", 9_000, date.plusMonths(1), category = "Grains")

        val totals = repository.observeCategoryTotals(
            DateRange(date, date.plusDays(6)),
        ).first()

        assertEquals(listOf("Dairy", "Snacks", Categories.UNCATEGORIZED), totals.map { it.name })
        assertEquals(10_000L, totals[0].totalPaise)
        assertEquals(2, totals[0].itemCount)
        assertEquals(2_000L, totals[1].totalPaise)
        assertEquals(1_000L, totals[2].totalPaise)
    }

    @Test
    fun clearingAllRemovesEntriesAndSuggestions() = runBlocking {
        repository.add("Milk", 6_000, date)
        repository.clearAll()

        assertEquals(0, database.expenseDao().count())
        assertEquals(0, database.itemCatalogDao().count())
        assertEquals(0L, repository.observeTotal(DateRange(date, date)).first())
    }

    @Test
    fun renamingCategoryMovesItsEntries() = runBlocking {
        repository.add("Milk", 6_000, date, category = "Dairy & Eggs")

        assertTrue(repository.renameCategory("Dairy & Eggs", "Dairy"))

        assertEquals("Dairy", repository.observeEntries(date).first().single().category)
        val categories = repository.observeCategories().first()
        assertTrue(categories.contains("Dairy"))
        assertFalse(categories.contains("Dairy & Eggs"))
    }

    @Test
    fun renamingCategoryRejectsDuplicateAndReservedNames() = runBlocking {
        repository.add("Milk", 6_000, date, category = "Dairy")
        repository.add("Bread", 4_000, date, category = "Bakery")

        assertFalse(repository.renameCategory("Bakery", "dairy"))
        assertFalse(repository.renameCategory("Bakery", Categories.UNCATEGORIZED))
        assertFalse(repository.renameCategory("Bakery", "   "))

        val bread = repository.observeEntries(date).first().single { it.name == "Bread" }
        assertEquals("Bakery", bread.category)
    }

    @Test
    fun renamingCategoryCanChangeOnlyItsCase() = runBlocking {
        repository.add("Chips", 2_000, date, category = "Snacks")

        assertTrue(repository.renameCategory("Snacks", "snacks"))

        assertEquals("snacks", repository.observeEntries(date).first().single().category)
        assertTrue(repository.observeCategories().first().contains("snacks"))
    }

    @Test
    fun deletingCategoryMovesEntriesToUncategorized() = runBlocking {
        repository.add("Chips", 2_000, date, category = "Snacks")

        assertTrue(repository.deleteCategory("Snacks"))

        assertEquals(
            Categories.UNCATEGORIZED,
            repository.observeEntries(date).first().single().category,
        )
        assertFalse(repository.observeCategories().first().contains("Snacks"))
        assertFalse(repository.deleteCategory(Categories.UNCATEGORIZED))
        assertFalse(repository.deleteCategory("Does not exist"))
    }

    @Test
    fun recentItemsAreNewestFirstAndCarryPriceAndCategory() = runBlocking {
        repository.add("Bread", 4_000, date, category = "Bakery")
        repository.add("Milk", 6_000, date, category = "Dairy & Eggs")
        repository.add("Milk", 6_500, date.plusDays(1), category = "Dairy & Eggs")

        val recent = repository.observeRecentItems(limit = 5).first()

        assertEquals(listOf("Milk", "Bread"), recent.map { it.name })
        assertEquals(6_500L, recent.first().lastPricePaise)
        assertEquals("Dairy & Eggs", recent.first().category)
        assertEquals("Bakery", recent.last().category)
    }

    @Test
    fun recentItemsRespectTheLimitAndFollowCategoryRenames() = runBlocking {
        (1..7).forEach { repository.add("Item $it", 1_000L * it, date) }
        assertEquals(5, repository.observeRecentItems(limit = 5).first().size)

        repository.add("Chips", 2_000, date, category = "Snacks")
        assertTrue(repository.renameCategory("Snacks", "Munchies"))

        val chips = repository.observeRecentItems(limit = 5).first().single { it.name == "Chips" }
        assertEquals("Munchies", chips.category)
    }

    @Test
    fun recentItemsDisappearWithTheirEntries() = runBlocking {
        repository.add("Milk", 6_000, date)
        assertEquals(1, repository.observeRecentItems(limit = 5).first().size)

        repository.clearAll()

        assertTrue(repository.observeRecentItems(limit = 5).first().isEmpty())
    }

    @Test
    fun priceHistoryTracksOneItemNewestFirst() = runBlocking {
        repository.add("Milk", 6_000, date, category = "Dairy & Eggs")
        repository.add("Bread", 4_000, date)
        repository.add("Milk", 6_500, date.plusDays(1), category = "Dairy & Eggs")

        val history = repository.observePriceHistory("Milk").first()

        assertEquals("Milk", history.name)
        assertEquals(2, history.points.size)
        assertEquals(date.plusDays(1), history.points.first().date)
        assertEquals(6_500L, history.points.first().amountPaise)
        assertEquals("Dairy & Eggs", history.points.first().expense.category)
        assertEquals(6_000L, history.stats.previousPaise)
        assertEquals(500L, history.stats.changePaise)
        assertEquals(83L, history.stats.changePercentTenths)
    }

    @Test
    fun priceHistoryIgnoresCaseWhitespaceAndLimit() = runBlocking {
        repository.add("Milk", 6_000, date)
        repository.add("Milk", 6_200, date.plusDays(1))
        repository.add("Milk", 6_400, date.plusDays(2))

        val history = repository.observePriceHistory("  milk  ", limit = 2).first()

        assertEquals("milk", history.name)
        assertEquals(2, history.points.size)
        assertEquals(6_400L, history.stats.latestPaise)
        assertEquals(6_200L, history.points.last().amountPaise)
    }

    @Test
    fun renamingAnEntryMovesItToTheNewHistory() = runBlocking {
        val older = repository.add("Milk", 6_000, date)
        repository.add("Milk", 6_500, date.plusDays(1))

        repository.update(
            id = older.id,
            name = "Milk 2",
            amountPaise = 6_000,
            date = date,
            category = Categories.UNCATEGORIZED,
        )

        assertEquals(1, repository.observePriceHistory("Milk").first().points.size)
        assertEquals(1, repository.observePriceHistory("Milk 2").first().points.size)
    }

    @Test
    fun priceHistoryIsEmptyForAnUnknownItem() = runBlocking {
        assertTrue(repository.observePriceHistory("Nothing").first().points.isEmpty())
    }

    @Test
    fun totalsAndEntriesCanBeFilteredByCategory() = runBlocking {
        repository.add("Milk", 6_000, date, category = "Dairy")
        repository.add("Cheese", 4_000, date.plusDays(1), category = "Dairy")
        repository.add("Chips", 2_000, date, category = "Snacks")

        val range = DateRange(date, date.plusDays(1))

        assertEquals(12_000L, repository.observeTotal(range).first())
        assertEquals(10_000L, repository.observeTotal(range, "Dairy").first())
        assertEquals(2_000L, repository.observeTotal(range, "Snacks").first())

        val filteredDays = repository.observeDailyTotals(range, "Dairy").first()
        assertEquals(listOf(6_000L, 4_000L), filteredDays.map { it.totalPaise })

        val filteredEntries = repository.observeEntries(date, "Dairy").first()
        assertEquals(listOf("Milk"), filteredEntries.map { it.name })
        assertEquals(2, repository.observeEntries(date).first().size)
    }

    @Test
    fun quantityAndUnitRoundTripThroughTheRepository() = runBlocking {
        val rice = repository.add(
            name = "Rice",
            amountPaise = 8_000,
            date = date,
            quantityMilli = 2_000,
            unit = "kg",
        )

        assertEquals(2_000L, rice.quantityMilli)
        assertEquals("kg", rice.unit)
        assertEquals(4_000L, rice.unitPricePaise)

        repository.update(
            id = rice.id,
            name = "Rice",
            amountPaise = 8_000,
            date = date,
            quantityMilli = null,
            unit = null,
        )

        val updated = repository.observeEntries(date).first().single()
        assertEquals(null, updated.quantityMilli)
        assertEquals(null, updated.unit)
        assertEquals(null, updated.unitPricePaise)
    }

    @Test
    fun unknownUnitsAreDroppedRatherThanStored() = runBlocking {
        val oil = repository.add(
            name = "Oil",
            amountPaise = 15_000,
            date = date,
            quantityMilli = 1_000,
            unit = "bottle",
        )

        assertEquals(null, oil.quantityMilli)
        assertEquals(null, oil.unit)
    }

    @Test
    fun addAndImportCanonicalizeCategoryCaseInsensitively() = runBlocking {
        assertTrue(repository.addCategory("Dairy"))
        val milk = repository.add("Milk", 6_000, date, category = "dairy")
        assertEquals("Dairy", milk.category)

        val uid = UUID.randomUUID().toString()
        val imported = repository.importAll(
            listOf(
                Expense(
                    id = 0,
                    uid = uid,
                    name = "Curd",
                    amountPaise = 4_000,
                    date = date,
                    createdAt = 10,
                    updatedAt = 10,
                    category = "DAIRY",
                ),
            ),
        )
        assertEquals(1, imported)
        val curd = repository.observeEntries(date).first().single { it.name == "Curd" }
        assertEquals("Dairy", curd.category)
        assertEquals(listOf("Dairy"), repository.observeCategories().first())
    }

    @Test
    fun importAllAndRestoreAreIdempotentOnDuplicateUids() = runBlocking {
        val existingUid = UUID.randomUUID().toString()
        val newUid = UUID.randomUUID().toString()
        val first = Expense(
            id = 0,
            uid = existingUid,
            name = "Milk",
            amountPaise = 6_000,
            date = date,
            createdAt = 1,
            updatedAt = 1,
        )
        assertEquals(1, repository.importAll(listOf(first)))

        val second = first.copy(uid = newUid, name = "Bread", amountPaise = 4_000, createdAt = 2)
        assertEquals(1, repository.importAll(listOf(first, second)))
        assertEquals(0, repository.importAll(listOf(first, second)))
        assertEquals(2, database.expenseDao().count())

        // Rapid double-tap on Undo calls restore twice with the same UID.
        val deleted = repository.observeEntries(date).first().single { it.uid == existingUid }
        repository.delete(deleted.id)
        repository.restore(deleted)
        repository.restore(deleted)
        assertEquals(2, database.expenseDao().count())
    }

    @Test
    fun categoryRenameAndDeleteUpdateCatalogAndLatestCategoryFor() = runBlocking {
        repository.add("Chips", 2_000, date, category = "Snacks")
        assertEquals("Snacks", repository.latestCategoryFor("  chips  "))
        assertNull(repository.latestCategoryFor("Unknown"))

        assertTrue(repository.renameCategory("Snacks", "Munchies"))
        assertEquals("Munchies", repository.latestCategoryFor("Chips"))
        assertEquals(
            "Munchies",
            repository.observeSuggestions("ch").first().single().category,
        )

        assertTrue(repository.deleteCategory("Munchies"))
        assertEquals(Categories.UNCATEGORIZED, repository.latestCategoryFor("Chips"))
        assertEquals(
            Categories.UNCATEGORIZED,
            repository.observeCatalogItems("ch").first().single().category,
        )
    }

    @Test
    fun observeCatalogItemsAndRecentCarryCategoryAndQuantity() = runBlocking {
        repository.add("Rice", 8_000, date, category = "Grains", quantityMilli = 2_000, unit = "kg")
        repository.add("Milk", 6_000, date, category = "Dairy", quantityMilli = 1_000, unit = "L")

        val all = repository.observeCatalogItems().first()
        assertEquals(2, all.size)
        val rice = all.single { it.name == "Rice" }
        assertEquals("Grains", rice.category)
        assertEquals(2_000L, rice.quantityMilli)
        assertEquals("kg", rice.unit)

        val oneChar = repository.observeCatalogItems("r").first()
        assertEquals(listOf("Rice"), oneChar.map { it.name })

        val recent = repository.observeRecentItems(limit = 5).first()
        val recentRice = recent.single { it.name == "Rice" }
        assertEquals(2_000L, recentRice.quantityMilli)
        assertEquals("kg", recentRice.unit)
    }

    @Test(expected = IllegalArgumentException::class)
    fun addRejectsNonPositiveAmount(): Unit = runBlocking {
        repository.add("Milk", 0L, date)
    }

    @Test(expected = IllegalArgumentException::class)
    fun updateRejectsNonPositiveAmount(): Unit = runBlocking {
        val milk = repository.add("Milk", 6_000L, date)
        repository.update(milk.id, "Milk", -100L, date)
    }

    @Test
    fun entriesForDateReturnsOnlyEntriesOnRequestedDate() = runBlocking {
        repository.add("Milk", 6_000L, date)
        repository.add("Bread", 4_000L, date)
        repository.add("Rice", 12_000L, date.plusDays(1))

        val dayEntries = repository.entriesForDate(date)
        assertEquals(listOf("Milk", "Bread"), dayEntries.map { it.name })
        assertTrue(repository.entriesForDate(date.minusDays(1)).isEmpty())
    }

    @Test
    fun addBatchInsertsAtomicallyCanonicalizesCategoriesAndRefreshesCatalogOncePerName() = runBlocking {
        assertTrue(repository.addCategory("Dairy"))
        assertEquals(0, repository.addBatch(emptyList()))

        val inserted = repository.addBatch(
            listOf(
                NewExpense("Milk", 6_000L, date, category = "dairy", quantityMilli = 1_000L, unit = "L"),
                NewExpense("  milk  ", 6_500L, date, category = "DAIRY", quantityMilli = 1_000L, unit = "L"),
                NewExpense("Paneer", 9_000L, date, category = "New Cat", quantityMilli = 200L, unit = "g"),
                NewExpense("Eggs", 7_000L, date, category = Categories.UNCATEGORIZED, quantityMilli = 6L, unit = "invalid"),
            ),
        )

        assertEquals(4, inserted)
        assertEquals(4, database.expenseDao().count())
        assertEquals(listOf("Dairy", "New Cat"), repository.observeCategories().first())

        val entries = repository.entriesForDate(date)
        assertEquals("Dairy", entries[0].category)
        assertEquals("Dairy", entries[1].category)
        assertEquals("New Cat", entries[2].category)
        assertNull(entries[3].quantityMilli)
        assertNull(entries[3].unit)

        val milkSuggestion = repository.observeSuggestions("milk").first().single()
        assertEquals(2, milkSuggestion.usageCount)
        assertEquals(6_500L, milkSuggestion.lastPricePaise)
        assertEquals("Dairy", milkSuggestion.category)
    }

    @Test
    fun addBatchRollsBackWhenAnyEntryIsInvalid() = runBlocking {
        var failed = false
        try {
            repository.addBatch(
                listOf(
                    NewExpense("Milk", 6_000L, date, category = "Dairy"),
                    NewExpense("Bad", 0L, date, category = "Dairy"),
                ),
            )
        } catch (_: IllegalArgumentException) {
            failed = true
        }

        assertTrue(failed)
        assertEquals(0, database.expenseDao().count())
        assertEquals(0, database.itemCatalogDao().count())
        assertTrue(repository.observeCategories().first().isEmpty())
    }
}
