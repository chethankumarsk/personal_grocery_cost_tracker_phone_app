package dev.groceryledger.domain.shopping

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import dev.groceryledger.data.local.GroceryDatabase
import dev.groceryledger.data.local.OfflineExpenseRepository
import dev.groceryledger.data.local.OfflineShoppingListRepository
import dev.groceryledger.domain.model.Categories
import dev.groceryledger.domain.repository.ExpenseRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShoppingListConverterTest {
    private lateinit var database: GroceryDatabase
    private lateinit var shoppingListRepository: OfflineShoppingListRepository
    private lateinit var expenseRepository: OfflineExpenseRepository
    private lateinit var converter: ShoppingListConverter

    private val date = LocalDate.of(2026, 11, 3)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, GroceryDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        shoppingListRepository = OfflineShoppingListRepository(database.shoppingListDao())
        expenseRepository = OfflineExpenseRepository(
            database = database,
            expenseDao = database.expenseDao(),
            catalogDao = database.itemCatalogDao(),
            categoryDao = database.categoryDao(),
        )
        converter = ShoppingListConverter(
            shoppingListRepository = shoppingListRepository,
            expenseRepository = expenseRepository,
            runInTransaction = { block -> database.withTransaction { block() } },
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun convertsOnlyCheckedItemsThatHaveAnAmount() = runBlocking {
        val milk = shoppingListRepository.add("Milk", 6_000)!!
        val bread = shoppingListRepository.add("Bread", 4_000)!!
        val soap = shoppingListRepository.add("Soap")!!

        shoppingListRepository.setChecked(milk.id, true)
        shoppingListRepository.setChecked(bread.id, true)
        shoppingListRepository.setChecked(soap.id, true)

        val converted = converter.convertChecked(date)

        assertEquals(2, converted)
        val entries = expenseRepository.observeEntries(date).first()
        assertEquals(setOf("Milk", "Bread"), entries.map { it.name }.toSet())
        assertEquals(10_000L, entries.sumOf { it.amountPaise })

        val remaining = shoppingListRepository.observeItems().first()
        assertEquals(listOf("Soap"), remaining.map { it.name })
        assertTrue(remaining.single().isChecked)
    }

    @Test
    fun nothingCheckedConvertsNothing() = runBlocking {
        shoppingListRepository.add("Milk", 6_000)

        assertEquals(0, converter.convertChecked(date))
        assertTrue(expenseRepository.observeEntries(date).first().isEmpty())
    }

    @Test
    fun convertedItemsInheritLatestCategoryOrUncategorized() = runBlocking {
        expenseRepository.add("Milk", 5_500, date.minusDays(5), category = "Dairy")
        val milk = shoppingListRepository.add("milk", 6_000)!!
        val soap = shoppingListRepository.add("Soap", 4_000)!!
        shoppingListRepository.setChecked(milk.id, true)
        shoppingListRepository.setChecked(soap.id, true)

        assertEquals(2, converter.convertChecked(date))

        val byName = expenseRepository.observeEntries(date).first().associateBy { it.name }
        assertEquals("Dairy", byName.getValue("milk").category)
        assertEquals(Categories.UNCATEGORIZED, byName.getValue("Soap").category)
    }

    @Test
    fun conversionRollsBackAllWritesWhenAnInsertFails() = runBlocking {
        val milk = shoppingListRepository.add("Milk", 6_000)!!
        val bread = shoppingListRepository.add("Bread", 4_000)!!
        shoppingListRepository.setChecked(milk.id, true)
        shoppingListRepository.setChecked(bread.id, true)

        var added = 0
        val failingExpenses = object : ExpenseRepository by expenseRepository {
            override suspend fun add(
                name: String,
                amountPaise: Long,
                date: LocalDate,
                category: String,
                quantityMilli: Long?,
                unit: String?,
            ): dev.groceryledger.domain.model.Expense {
                added++
                if (added == 2) error("Simulated failure")
                return expenseRepository.add(name, amountPaise, date, category, quantityMilli, unit)
            }
        }
        val atomicConverter = ShoppingListConverter(
            shoppingListRepository = shoppingListRepository,
            expenseRepository = failingExpenses,
            runInTransaction = { block -> database.withTransaction { block() } },
        )

        val failed = runCatching { atomicConverter.convertChecked(date) }.isFailure
        assertTrue(failed)
        assertTrue(expenseRepository.observeEntries(date).first().isEmpty())
        assertEquals(
            setOf("Milk", "Bread"),
            shoppingListRepository.observeItems().first().map { it.name }.toSet(),
        )
    }
}
