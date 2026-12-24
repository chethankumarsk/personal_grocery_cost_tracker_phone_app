package dev.groceryledger.data.local

import androidx.room.withTransaction
import dev.groceryledger.data.local.GroceryDatabase
import dev.groceryledger.data.local.ExpenseDao
import dev.groceryledger.data.local.ExpenseEntity
import dev.groceryledger.data.local.CategoryDao
import dev.groceryledger.data.local.CategoryEntity
import dev.groceryledger.data.local.ItemCatalogDao
import dev.groceryledger.data.local.ItemCatalogEntity
import dev.groceryledger.domain.date.DateRange
import dev.groceryledger.domain.history.PriceHistory
import dev.groceryledger.domain.history.PriceHistoryCalculator
import dev.groceryledger.domain.history.PricePoint
import dev.groceryledger.domain.model.Categories
import dev.groceryledger.domain.model.CategoryTotal
import dev.groceryledger.domain.model.DailyTotal
import dev.groceryledger.domain.model.Expense
import dev.groceryledger.domain.model.ItemSuggestion
import dev.groceryledger.domain.model.QuantityUnit
import dev.groceryledger.domain.model.RecentItem
import dev.groceryledger.domain.repository.ExpenseRepository
import dev.groceryledger.domain.repository.NewExpense
import dev.groceryledger.domain.suggestion.ItemNames
import dev.groceryledger.domain.suggestion.SuggestionRanker
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

class OfflineExpenseRepository(
    private val database: GroceryDatabase,
    private val expenseDao: ExpenseDao,
    private val catalogDao: ItemCatalogDao,
    private val categoryDao: CategoryDao,
) : ExpenseRepository {

    override fun observeDailyTotals(
        range: DateRange,
        category: String?,
    ): Flow<List<DailyTotal>> =
        expenseDao.observeDailyTotals(
            range.start.toEpochDay(),
            range.endInclusive.toEpochDay(),
            category,
        )
            .map { rows ->
                rows.map {
                    DailyTotal(
                        date = LocalDate.ofEpochDay(it.dateEpochDay),
                        totalPaise = it.totalPaise,
                        itemCount = it.itemCount,
                    )
                }
            }

    override fun observeTotal(range: DateRange, category: String?): Flow<Long> =
        expenseDao.observeTotal(
            range.start.toEpochDay(),
            range.endInclusive.toEpochDay(),
            category,
        )
            .map { it ?: 0L }

    override fun observeCategoryTotals(range: DateRange): Flow<List<CategoryTotal>> =
        expenseDao.observeCategoryTotals(
            range.start.toEpochDay(),
            range.endInclusive.toEpochDay(),
        ).map { rows ->
            rows.map {
                CategoryTotal(
                    name = it.category,
                    totalPaise = it.totalPaise,
                    itemCount = it.itemCount,
                )
            }
        }

    override fun observeEntries(date: LocalDate, category: String?): Flow<List<Expense>> =
        expenseDao.observeEntriesForDate(date.toEpochDay(), category)
            .map { rows -> rows.map(::toDomain) }

    override fun observeSuggestions(query: String): Flow<List<ItemSuggestion>> {
        val normalized = ItemNames.normalize(query)
        if (normalized.length < 2) return flowOf(emptyList())

        val escaped = escapeLike(normalized)
        return catalogDao.observeSearch(escaped)
            .map { rows ->
                SuggestionRanker.rank(
                    items = rows.map(::toSuggestion),
                    rawQuery = normalized,
                )
            }
            .distinctUntilChanged()
    }

    override fun observeCatalogItems(query: String, limit: Int): Flow<List<ItemSuggestion>> {
        val cappedLimit = limit.coerceIn(1, MAX_CATALOG_ITEMS)
        val normalized = ItemNames.normalize(query)
        if (normalized.isEmpty()) {
            return catalogDao.observeAll(cappedLimit)
                .map { rows -> rows.map(::toSuggestion) }
                .distinctUntilChanged()
        }

        val escaped = escapeLike(normalized)
        return catalogDao.observeSearch(escaped)
            .map { rows ->
                val items = rows.map(::toSuggestion)
                if (normalized.length >= 2) {
                    SuggestionRanker.rank(
                        items = items,
                        rawQuery = normalized,
                        limit = cappedLimit,
                    )
                } else {
                    items.sortedWith(
                        compareBy<ItemSuggestion> {
                            val name = ItemNames.normalize(it.name)
                            when {
                                name.startsWith(normalized) -> 0
                                name.split(' ').any { word -> word.startsWith(normalized) } -> 1
                                else -> 2
                            }
                        }
                            .thenByDescending { it.usageCount }
                            .thenByDescending { it.lastDate }
                            .thenByDescending { it.lastUsedAt }
                            .thenBy { ItemNames.normalize(it.name) },
                    ).take(cappedLimit)
                }
            }
            .distinctUntilChanged()
    }

    override fun observeRecentItems(limit: Int): Flow<List<RecentItem>> =
        catalogDao.observeRecent(limit.coerceIn(1, MAX_RECENT_ITEMS)).map { rows ->
            rows.map {
                RecentItem(
                    name = it.name,
                    lastPricePaise = it.lastPricePaise,
                    category = it.category,
                    quantityMilli = it.quantityMilli,
                    unit = it.unit,
                )
            }
        }

    override suspend fun latestCategoryFor(name: String): String? {
        val normalized = ItemNames.normalize(name)
        if (normalized.isEmpty()) return null
        return catalogDao.findCategory(normalized)
    }

    override suspend fun latestPriceFor(name: String): Long? {
        val normalized = ItemNames.normalize(name)
        if (normalized.isEmpty()) return null
        return catalogDao.findLastPrice(normalized)
    }

    override fun observePriceHistory(name: String, limit: Int): Flow<PriceHistory> {
        val displayName = name.trim()
        val normalized = ItemNames.normalize(displayName)
        if (normalized.isEmpty()) {
            return flowOf(PriceHistoryCalculator.build(displayName, emptyList()))
        }

        return expenseDao.observePriceHistory(
            normalizedName = normalized,
            limit = limit.coerceIn(1, MAX_HISTORY_POINTS),
        ).map { rows ->
            PriceHistoryCalculator.build(
                name = displayName,
                pointsNewestFirst = rows.map { PricePoint(toDomain(it)) },
            )
        }
    }

    override suspend fun entriesForDate(date: LocalDate): List<Expense> =
        expenseDao.observeEntriesForDate(date.toEpochDay(), null)
            .first()
            .map(::toDomain)

    override suspend fun add(
        name: String,
        amountPaise: Long,
        date: LocalDate,
        category: String,
        quantityMilli: Long?,
        unit: String?,
    ): Expense {
        val trimmed = validateName(name)
        require(amountPaise > 0L) { "Amount must be positive" }
        val (quantity, quantityUnit) = normalizeQuantity(quantityMilli, unit)
        val now = System.currentTimeMillis()

        return database.withTransaction {
            val resolvedCategory = canonicalizeAndEnsureCategory(category)
            val entity = ExpenseEntity(
                entryUid = UUID.randomUUID().toString(),
                name = trimmed,
                nameNormalized = ItemNames.normalize(trimmed),
                amountPaise = amountPaise,
                expenseDate = date.toEpochDay(),
                createdAt = now,
                updatedAt = now,
                category = resolvedCategory,
                quantityMilli = quantity,
                unit = quantityUnit,
            )
            val id = expenseDao.insert(entity)
            refreshCatalog(entity.nameNormalized)
            toDomain(entity.copy(id = id))
        }
    }

    override suspend fun addBatch(expenses: List<NewExpense>): Int {
        if (expenses.isEmpty()) return 0
        val now = System.currentTimeMillis()

        return database.withTransaction {
            val categoryCache = mutableMapOf<String, String>()
            val entities = expenses.map { item ->
                val trimmed = validateName(item.name)
                require(item.amountPaise > 0L) { "Amount must be positive" }
                val (quantity, quantityUnit) = normalizeQuantity(item.quantityMilli, item.unit)
                val cacheKey = Categories.normalize(item.category).lowercase(Locale.ROOT)
                val resolvedCategory = categoryCache.getOrPut(cacheKey) {
                    canonicalizeAndEnsureCategory(item.category)
                }
                ExpenseEntity(
                    entryUid = UUID.randomUUID().toString(),
                    name = trimmed,
                    nameNormalized = ItemNames.normalize(trimmed),
                    amountPaise = item.amountPaise,
                    expenseDate = item.date.toEpochDay(),
                    createdAt = now,
                    updatedAt = now,
                    category = resolvedCategory,
                    quantityMilli = quantity,
                    unit = quantityUnit,
                )
            }
            expenseDao.insertAll(entities)
            val distinctNames = entities.mapTo(linkedSetOf()) { it.nameNormalized }
            for (normalizedName in distinctNames) {
                refreshCatalog(normalizedName)
            }
            entities.size
        }
    }

    override suspend fun update(
        id: Long,
        name: String,
        amountPaise: Long,
        date: LocalDate,
        category: String,
        quantityMilli: Long?,
        unit: String?,
    ) {
        val trimmed = validateName(name)
        require(amountPaise > 0L) { "Amount must be positive" }
        val (quantity, quantityUnit) = normalizeQuantity(quantityMilli, unit)
        database.withTransaction {
            val existing = expenseDao.getById(id) ?: return@withTransaction
            val resolvedCategory = canonicalizeAndEnsureCategory(category)
            val updated = existing.copy(
                name = trimmed,
                nameNormalized = ItemNames.normalize(trimmed),
                amountPaise = amountPaise,
                expenseDate = date.toEpochDay(),
                updatedAt = System.currentTimeMillis(),
                category = resolvedCategory,
                quantityMilli = quantity,
                unit = quantityUnit,
            )
            expenseDao.update(updated)
            refreshCatalog(existing.nameNormalized)
            if (updated.nameNormalized != existing.nameNormalized) {
                refreshCatalog(updated.nameNormalized)
            }
        }
    }

    override suspend fun delete(id: Long) {
        database.withTransaction {
            val existing = expenseDao.getById(id) ?: return@withTransaction
            expenseDao.delete(existing)
            refreshCatalog(existing.nameNormalized)
        }
    }

    override suspend fun restore(expense: Expense) {
        val normalized = ItemNames.normalize(expense.name)
        val (quantity, quantityUnit) = normalizeQuantity(expense.quantityMilli, expense.unit)
        database.withTransaction {
            val category = canonicalizeAndEnsureCategory(expense.category)
            val insertedId = expenseDao.insertIgnore(
                ExpenseEntity(
                    entryUid = expense.uid,
                    name = expense.name,
                    nameNormalized = normalized,
                    amountPaise = expense.amountPaise,
                    expenseDate = expense.date.toEpochDay(),
                    createdAt = expense.createdAt,
                    updatedAt = expense.updatedAt,
                    category = category,
                    quantityMilli = quantity,
                    unit = quantityUnit,
                ),
            )
            if (insertedId != -1L) {
                refreshCatalog(normalized)
            }
        }
    }

    override fun observeCategories(): Flow<List<String>> =
        categoryDao.observeAll().map { rows -> rows.map { it.name } }

    override suspend fun addCategory(name: String): Boolean {
        val clean = Categories.sanitize(name) ?: return false
        val normalized = clean.lowercase(Locale.ROOT)
        return database.withTransaction {
            if (categoryDao.findByNormalizedName(normalized) != null) {
                return@withTransaction false
            }
            categoryDao.insert(
                CategoryEntity(
                    name = clean,
                    nameNormalized = normalized,
                    sortOrder = (categoryDao.maxSortOrder() ?: -1) + 1,
                    isPreset = false,
                ),
            )
            true
        }
    }

    override suspend fun renameCategory(oldName: String, newName: String): Boolean {
        val cleanOld = Categories.normalize(oldName)
        if (cleanOld.equals(Categories.UNCATEGORIZED, ignoreCase = true)) return false
        val cleanNew = Categories.sanitize(newName) ?: return false
        val normalizedNew = cleanNew.lowercase(Locale.ROOT)

        return database.withTransaction {
            val existing = categoryDao.findByNormalizedName(cleanOld.lowercase(Locale.ROOT))
                ?: return@withTransaction false
            val clash = categoryDao.findByNormalizedName(normalizedNew)
            if (clash != null && clash.name != existing.name) return@withTransaction false

            categoryDao.rename(existing.name, cleanNew, normalizedNew)
            expenseDao.reassignCategory(existing.name, cleanNew)
            catalogDao.reassignCategory(existing.name, cleanNew)
            true
        }
    }

    override suspend fun deleteCategory(name: String): Boolean {
        val clean = Categories.normalize(name)
        if (clean.equals(Categories.UNCATEGORIZED, ignoreCase = true)) return false

        return database.withTransaction {
            val existing = categoryDao.findByNormalizedName(clean.lowercase(Locale.ROOT))
                ?: return@withTransaction false
            expenseDao.reassignCategory(existing.name, Categories.UNCATEGORIZED)
            catalogDao.reassignCategory(existing.name, Categories.UNCATEGORIZED)
            categoryDao.delete(existing.name)
            true
        }
    }

    override suspend fun all(): List<Expense> = expenseDao.getAll().map(::toDomain)

    override suspend fun importAll(expenses: List<Expense>): Int {
        if (expenses.isEmpty()) return 0
        val now = System.currentTimeMillis()
        return database.withTransaction {
            val categoryCache = mutableMapOf<String, String>()
            val entities = expenses.mapIndexed { index, expense ->
                val (quantity, quantityUnit) = normalizeQuantity(expense.quantityMilli, expense.unit)
                val cacheKey = Categories.normalize(expense.category).lowercase(Locale.ROOT)
                val resolvedCategory = categoryCache.getOrPut(cacheKey) {
                    canonicalizeAndEnsureCategory(expense.category)
                }
                ExpenseEntity(
                    entryUid = expense.uid,
                    name = expense.name,
                    nameNormalized = ItemNames.normalize(expense.name),
                    amountPaise = expense.amountPaise,
                    expenseDate = expense.date.toEpochDay(),
                    createdAt = if (expense.createdAt > 0) expense.createdAt else now + index,
                    updatedAt = now,
                    category = resolvedCategory,
                    quantityMilli = quantity,
                    unit = quantityUnit,
                )
            }
            val results = expenseDao.insertAllIgnore(entities)
            val insertedCount = results.count { it != -1L }
            if (insertedCount > 0) {
                rebuildCatalog()
            }
            insertedCount
        }
    }

    override suspend fun existingUids(): Set<String> = expenseDao.getAllUids().toSet()

    override suspend fun clearAll() {
        database.withTransaction {
            expenseDao.deleteAll()
            catalogDao.clear()
        }
    }

    private suspend fun rebuildCatalog() {
        catalogDao.clear()
        val latestOrder = compareBy<ExpenseEntity>(
            { it.expenseDate },
            { it.createdAt },
            { it.id },
        )
        val items = expenseDao.getAll()
            .groupBy { it.nameNormalized }
            .map { (normalized, entries) ->
                val latest = entries.maxWith(latestOrder)
                ItemCatalogEntity(
                    name = latest.name,
                    nameNormalized = normalized,
                    lastPricePaise = latest.amountPaise,
                    lastExpenseDate = latest.expenseDate,
                    usageCount = entries.size,
                    lastUsedAt = entries.maxOf { it.createdAt },
                    lastCategory = latest.category,
                    lastQuantityMilli = latest.quantityMilli,
                    lastUnit = latest.unit,
                )
            }
        if (items.isNotEmpty()) {
            catalogDao.upsertAll(items)
        }
    }

    private suspend fun refreshCatalog(normalizedName: String) {
        val latest = expenseDao.latestForName(normalizedName)
        if (latest == null) {
            catalogDao.delete(normalizedName)
            return
        }

        catalogDao.upsert(
            ItemCatalogEntity(
                name = latest.name,
                nameNormalized = normalizedName,
                lastPricePaise = latest.amountPaise,
                lastExpenseDate = latest.expenseDate,
                usageCount = expenseDao.countForName(normalizedName),
                lastUsedAt = expenseDao.maxCreatedAtForName(normalizedName) ?: latest.createdAt,
                lastCategory = latest.category,
                lastQuantityMilli = latest.quantityMilli,
                lastUnit = latest.unit,
            ),
        )
    }

    private fun validateName(name: String): String {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "Item name cannot be blank" }
        require(trimmed.length <= 80) { "Item name is too long" }
        return trimmed
    }

    private fun toDomain(entity: ExpenseEntity): Expense = Expense(
        id = entity.id,
        uid = entity.entryUid,
        name = entity.name,
        amountPaise = entity.amountPaise,
        date = LocalDate.ofEpochDay(entity.expenseDate),
        createdAt = entity.createdAt,
        updatedAt = entity.updatedAt,
        category = entity.category,
        quantityMilli = entity.quantityMilli,
        unit = entity.unit,
    )

    /** A quantity is only kept with a known unit; either value missing means "no quantity". */
    private fun normalizeQuantity(quantityMilli: Long?, unit: String?): Pair<Long?, String?> {
        val parsedUnit = QuantityUnit.fromId(unit) ?: return null to null
        val quantity = quantityMilli?.takeIf { it > 0L } ?: return null to null
        return quantity to parsedUnit.id
    }

    /** Returns the existing category name on case-insensitive match, or inserts a new one. */
    private suspend fun canonicalizeAndEnsureCategory(rawCategory: String): String {
        val sanitized = Categories.sanitize(rawCategory) ?: return Categories.UNCATEGORIZED
        val normalized = sanitized.lowercase(Locale.ROOT)
        val existing = categoryDao.findByNormalizedName(normalized)
        if (existing != null) return existing.name

        categoryDao.insert(
            CategoryEntity(
                name = sanitized,
                nameNormalized = normalized,
                sortOrder = (categoryDao.maxSortOrder() ?: -1) + 1,
                isPreset = false,
            ),
        )
        return sanitized
    }

    private fun toSuggestion(row: ItemSuggestionRow): ItemSuggestion = ItemSuggestion(
        name = row.name,
        lastPricePaise = row.lastPricePaise,
        lastDate = LocalDate.ofEpochDay(row.lastExpenseDate),
        usageCount = row.usageCount,
        lastUsedAt = row.lastUsedAt,
        category = row.category,
        quantityMilli = row.quantityMilli,
        unit = row.unit,
    )

    private fun escapeLike(value: String): String = buildString {
        for (char in value) {
            when (char) {
                '\\', '%', '_' -> {
                    append('\\')
                    append(char)
                }
                else -> append(char)
            }
        }
    }

    private companion object {
        /** Defensive cap; the UI asks for five chips. */
        const val MAX_RECENT_ITEMS = 10

        /** Upper bound for catalog browsing / global search results. */
        const val MAX_CATALOG_ITEMS = 500

        /** Upper bound for one item's history; the sheet says when it is truncated. */
        const val MAX_HISTORY_POINTS = 500
    }
}
