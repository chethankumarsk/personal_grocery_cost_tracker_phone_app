package dev.groceryledger.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.groceryledger.domain.scan.BillScanNormalizer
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ItemAliasRepositoryTest {
    private lateinit var database: GroceryDatabase
    private lateinit var repository: OfflineItemAliasRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, GroceryDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = OfflineItemAliasRepository(database.itemAliasDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun saveNormalizesKeysTrimsAndCapsCanonicalNames() = runBlocking {
        val longCanonical = "C".repeat(BillScanNormalizer.MAX_ITEM_NAME_LENGTH + 15)
        repository.saveAliases(
            mapOf(
                "  Amul   Taaza 500ml " to "  Amul Taaza Milk  ",
                "Long Raw" to "  $longCanonical  ",
            ),
        )

        val stored = repository.getAll()
        assertEquals(
            mapOf(
                "amul taaza 500ml" to "Amul Taaza Milk",
                "long raw" to "C".repeat(BillScanNormalizer.MAX_ITEM_NAME_LENGTH),
            ),
            stored,
        )
        assertEquals(2, repository.observeCount().first())
    }

    @Test
    fun saveOverwritesExistingAlias() = runBlocking {
        repository.saveAliases(mapOf("milk 500ml" to "Toned Milk"))
        repository.saveAliases(mapOf("  MILK   500ML  " to "Full Cream Milk"))

        assertEquals(mapOf("milk 500ml" to "Full Cream Milk"), repository.getAll())
        assertEquals(1, repository.observeCount().first())
    }

    @Test
    fun saveIgnoresBlankAndSelfAliases() = runBlocking {
        repository.saveAliases(
            mapOf(
                "   " to "Milk",
                "raw" to "   ",
                "  Amul   Milk " to "amul milk",
                "brown bread" to "  BROWN   BREAD ",
                "tmt" to "Tomatoes",
            ),
        )

        assertEquals(mapOf("tmt" to "Tomatoes"), repository.getAll())
        assertEquals(1, repository.observeCount().first())
    }

    @Test
    fun clearAllRemovesStoredAliasesAndUpdatesCount() = runBlocking {
        repository.saveAliases(
            mapOf(
                "tmt" to "Tomatoes",
                "pot" to "Potatoes",
            ),
        )
        assertEquals(2, repository.observeCount().first())

        repository.clearAll()

        assertTrue(repository.getAll().isEmpty())
        assertEquals(0, repository.observeCount().first())
    }
}
