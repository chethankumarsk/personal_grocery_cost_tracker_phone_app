package dev.groceryledger.data.local

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.groceryledger.domain.model.Categories
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Guards the upgrade path: opening a v1 database with 1.2+ must keep every entry and add the
 * default category, without a destructive fallback.
 */
@RunWith(AndroidJUnit4::class)
class GroceryDatabaseMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        GroceryDatabase::class.java,
    )

    @Test
    fun migrationFrom1To2PreservesEntriesAndSeedsCategories() {
        helper.createDatabase(TEST_DB, 1).use { database ->
            database.execSQL(
                """
                INSERT INTO expenses
                    (entry_uid, name, name_normalized, amount_paise, expense_date, created_at, updated_at)
                VALUES
                    ('11111111-1111-1111-1111-111111111111', 'Milk', 'milk', 6000, 20328, 1000, 1000)
                """.trimIndent(),
            )
        }

        val migrated = helper.runMigrationsAndValidate(
            TEST_DB,
            2,
            true,
            GroceryDatabase.MIGRATION_1_2,
        )

        migrated.query("SELECT name, amount_paise, category FROM expenses").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Milk", cursor.getString(0))
            assertEquals(6_000L, cursor.getLong(1))
            assertEquals(Categories.UNCATEGORIZED, cursor.getString(2))
        }

        migrated.query("SELECT name FROM categories ORDER BY sort_order").use { cursor ->
            val names = mutableListOf<String>()
            while (cursor.moveToNext()) names.add(cursor.getString(0))
            assertEquals(Categories.presets, names)
        }
    }

    @Test
    fun migrationFrom2To3AddsEmptyQuantityAndKeepsEntries() {
        helper.createDatabase(TEST_DB, 2).use { database ->
            database.execSQL(
                """
                INSERT INTO expenses
                    (entry_uid, name, name_normalized, amount_paise, expense_date, created_at, updated_at, category)
                VALUES
                    ('22222222-2222-2222-2222-222222222222', 'Rice', 'rice', 9000, 20328, 1000, 1000, 'Grains')
                """.trimIndent(),
            )
        }

        val migrated = helper.runMigrationsAndValidate(
            TEST_DB,
            3,
            true,
            GroceryDatabase.MIGRATION_2_3,
        )

        migrated.query("SELECT name, amount_paise, category, quantity_milli, unit FROM expenses")
            .use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("Rice", cursor.getString(0))
                assertEquals(9_000L, cursor.getLong(1))
                assertEquals("Grains", cursor.getString(2))
                assertTrue(cursor.isNull(3))
                assertTrue(cursor.isNull(4))
            }
    }

    @Test
    fun migrationFrom3To4AddsAnEmptyShoppingList() {
        helper.createDatabase(TEST_DB, 3).use { database ->
            database.execSQL(
                """
                INSERT INTO expenses
                    (entry_uid, name, name_normalized, amount_paise, expense_date,
                     created_at, updated_at, category, quantity_milli, unit)
                VALUES
                    ('33333333-3333-3333-3333-333333333333', 'Milk', 'milk', 6000, 20328,
                     1000, 1000, 'Dairy', 1500, 'L')
                """.trimIndent(),
            )
        }

        val migrated = helper.runMigrationsAndValidate(
            TEST_DB,
            4,
            true,
            GroceryDatabase.MIGRATION_3_4,
        )

        migrated.query("SELECT COUNT(*) FROM shopping_items").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
        migrated.query("SELECT name, quantity_milli, unit FROM expenses").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Milk", cursor.getString(0))
            assertEquals(1_500L, cursor.getLong(1))
            assertEquals("L", cursor.getString(2))
        }
    }

    @Test
    fun migrationFrom4To5BackfillsCatalogAndAddsIndices() {
        helper.createDatabase(TEST_DB, 4).use { database ->
            database.execSQL(
                """
                INSERT INTO expenses
                    (entry_uid, name, name_normalized, amount_paise, expense_date,
                     created_at, updated_at, category, quantity_milli, unit)
                VALUES
                    ('44444444-4444-4444-4444-444444444441', 'Milk', 'milk', 6000, 20320,
                     1000, 1000, 'Other', 1000, 'L'),
                    ('44444444-4444-4444-4444-444444444442', 'Milk', 'milk', 3200, 20328,
                     2000, 2000, 'Dairy', 500, 'ml'),
                    ('44444444-4444-4444-4444-444444444443', 'Soap', 'soap', 4000, 20328,
                     3000, 3000, 'Household', NULL, NULL)
                """.trimIndent(),
            )
            database.execSQL(
                """
                INSERT INTO item_catalog
                    (name, name_normalized, last_price_paise, last_expense_date, usage_count, last_used_at)
                VALUES
                    ('Milk', 'milk', 3200, 20328, 2, 2000),
                    ('Soap', 'soap', 4000, 20328, 1, 3000),
                    ('Orphan', 'orphan', 1000, 20300, 1, 500)
                """.trimIndent(),
            )
        }

        val migrated = helper.runMigrationsAndValidate(
            TEST_DB,
            5,
            true,
            GroceryDatabase.MIGRATION_4_5,
        )

        migrated.query(
            """
            SELECT name_normalized, last_category, last_quantity_milli, last_unit
            FROM item_catalog
            ORDER BY name_normalized
            """.trimIndent(),
        ).use { cursor ->
            assertTrue(cursor.moveToNext())
            assertEquals("milk", cursor.getString(0))
            assertEquals("Dairy", cursor.getString(1))
            assertEquals(500L, cursor.getLong(2))
            assertEquals("ml", cursor.getString(3))

            assertTrue(cursor.moveToNext())
            assertEquals("orphan", cursor.getString(0))
            assertEquals(Categories.UNCATEGORIZED, cursor.getString(1))
            assertTrue(cursor.isNull(2))
            assertTrue(cursor.isNull(3))

            assertTrue(cursor.moveToNext())
            assertEquals("soap", cursor.getString(0))
            assertEquals("Household", cursor.getString(1))
            assertTrue(cursor.isNull(2))
            assertTrue(cursor.isNull(3))
        }

        val indexNames = mutableSetOf<String>()
        migrated.query("PRAGMA index_list('expenses')").use { cursor ->
            while (cursor.moveToNext()) indexNames.add(cursor.getString(1))
        }
        assertTrue(indexNames.contains("index_expenses_name_normalized_expense_date_created_at_id"))
        assertTrue(indexNames.contains("index_expenses_expense_date_category"))
    }

    @Test
    fun migrationFrom1To5PreservesDataAcrossAllMigrations() {
        helper.createDatabase(TEST_DB, 1).use { database ->
            database.execSQL(
                """
                INSERT INTO expenses
                    (entry_uid, name, name_normalized, amount_paise, expense_date, created_at, updated_at)
                VALUES
                    ('55555555-5555-5555-5555-555555555555', 'Rice', 'rice', 9000, 20328, 1000, 1000)
                """.trimIndent(),
            )
            database.execSQL(
                """
                INSERT INTO item_catalog
                    (name, name_normalized, last_price_paise, last_expense_date, usage_count, last_used_at)
                VALUES
                    ('Rice', 'rice', 9000, 20328, 1, 1000)
                """.trimIndent(),
            )
        }

        val migrated = helper.runMigrationsAndValidate(
            TEST_DB,
            5,
            true,
            GroceryDatabase.MIGRATION_1_2,
            GroceryDatabase.MIGRATION_2_3,
            GroceryDatabase.MIGRATION_3_4,
            GroceryDatabase.MIGRATION_4_5,
        )

        migrated.query(
            "SELECT name, amount_paise, category, quantity_milli, unit FROM expenses",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Rice", cursor.getString(0))
            assertEquals(9_000L, cursor.getLong(1))
            assertEquals(Categories.UNCATEGORIZED, cursor.getString(2))
            assertTrue(cursor.isNull(3))
            assertTrue(cursor.isNull(4))
        }

        migrated.query(
            "SELECT name, last_category, last_quantity_milli, last_unit FROM item_catalog",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Rice", cursor.getString(0))
            assertEquals(Categories.UNCATEGORIZED, cursor.getString(1))
            assertTrue(cursor.isNull(2))
            assertTrue(cursor.isNull(3))
        }

        migrated.query("SELECT COUNT(*) FROM shopping_items").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }

        val indexNames = mutableSetOf<String>()
        migrated.query("PRAGMA index_list('expenses')").use { cursor ->
            while (cursor.moveToNext()) indexNames.add(cursor.getString(1))
        }
        assertTrue(indexNames.contains("index_expenses_name_normalized_expense_date_created_at_id"))
        assertTrue(indexNames.contains("index_expenses_expense_date_category"))
    }

    @Test
    fun migrationFrom5To6AddsEmptyItemAliasesTableAndKeepsData() {
        helper.createDatabase(TEST_DB, 5).use { database ->
            database.execSQL(
                """
                INSERT INTO expenses
                    (entry_uid, name, name_normalized, amount_paise, expense_date,
                     created_at, updated_at, category, quantity_milli, unit)
                VALUES
                    ('66666666-6666-6666-6666-666666666666', 'Milk', 'milk', 6000, 20328,
                     1000, 1000, 'Dairy', 1000, 'L')
                """.trimIndent(),
            )
            database.execSQL(
                """
                INSERT INTO item_catalog
                    (name, name_normalized, last_price_paise, last_expense_date, usage_count, last_used_at,
                     last_category, last_quantity_milli, last_unit)
                VALUES
                    ('Milk', 'milk', 6000, 20328, 1, 1000, 'Dairy', 1000, 'L')
                """.trimIndent(),
            )
        }

        val migrated = helper.runMigrationsAndValidate(
            TEST_DB,
            6,
            true,
            GroceryDatabase.MIGRATION_5_6,
        )

        migrated.query("SELECT COUNT(*) FROM item_aliases").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }

        migrated.execSQL(
            """
            INSERT INTO item_aliases (raw_name_normalized, canonical_name, updated_at)
            VALUES ('amul taaza 500ml', 'Milk', 2000)
            """.trimIndent(),
        )
        migrated.query(
            "SELECT raw_name_normalized, canonical_name, updated_at FROM item_aliases",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("amul taaza 500ml", cursor.getString(0))
            assertEquals("Milk", cursor.getString(1))
            assertEquals(2000L, cursor.getLong(2))
        }

        migrated.query("SELECT name, category FROM expenses").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Milk", cursor.getString(0))
            assertEquals("Dairy", cursor.getString(1))
        }
    }

    @Test
    fun migrationFrom1To6PreservesDataAcrossAllMigrations() {
        helper.createDatabase(TEST_DB, 1).use { database ->
            database.execSQL(
                """
                INSERT INTO expenses
                    (entry_uid, name, name_normalized, amount_paise, expense_date, created_at, updated_at)
                VALUES
                    ('77777777-7777-7777-7777-777777777777', 'Rice', 'rice', 9000, 20328, 1000, 1000)
                """.trimIndent(),
            )
            database.execSQL(
                """
                INSERT INTO item_catalog
                    (name, name_normalized, last_price_paise, last_expense_date, usage_count, last_used_at)
                VALUES
                    ('Rice', 'rice', 9000, 20328, 1, 1000)
                """.trimIndent(),
            )
        }

        val migrated = helper.runMigrationsAndValidate(
            TEST_DB,
            6,
            true,
            GroceryDatabase.MIGRATION_1_2,
            GroceryDatabase.MIGRATION_2_3,
            GroceryDatabase.MIGRATION_3_4,
            GroceryDatabase.MIGRATION_4_5,
            GroceryDatabase.MIGRATION_5_6,
        )

        migrated.query(
            "SELECT name, amount_paise, category, quantity_milli, unit FROM expenses",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Rice", cursor.getString(0))
            assertEquals(9_000L, cursor.getLong(1))
            assertEquals(Categories.UNCATEGORIZED, cursor.getString(2))
            assertTrue(cursor.isNull(3))
            assertTrue(cursor.isNull(4))
        }

        migrated.query(
            "SELECT name, last_category, last_quantity_milli, last_unit FROM item_catalog",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Rice", cursor.getString(0))
            assertEquals(Categories.UNCATEGORIZED, cursor.getString(1))
            assertTrue(cursor.isNull(2))
            assertTrue(cursor.isNull(3))
        }

        migrated.query("SELECT COUNT(*) FROM shopping_items").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }

        migrated.query("SELECT COUNT(*) FROM item_aliases").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }

        val indexNames = mutableSetOf<String>()
        migrated.query("PRAGMA index_list('expenses')").use { cursor ->
            while (cursor.moveToNext()) indexNames.add(cursor.getString(1))
        }
        assertTrue(indexNames.contains("index_expenses_name_normalized_expense_date_created_at_id"))
        assertTrue(indexNames.contains("index_expenses_expense_date_category"))
    }

    private companion object {
        const val TEST_DB = "migration-test.db"
    }
}
