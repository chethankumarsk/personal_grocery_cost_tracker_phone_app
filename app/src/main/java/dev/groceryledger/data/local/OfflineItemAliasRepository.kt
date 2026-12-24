package dev.groceryledger.data.local

import dev.groceryledger.domain.repository.ItemAliasRepository
import dev.groceryledger.domain.scan.BillScanNormalizer
import dev.groceryledger.domain.suggestion.ItemNames
import kotlinx.coroutines.flow.Flow

class OfflineItemAliasRepository(
    private val dao: ItemAliasDao,
) : ItemAliasRepository {

    override fun observeCount(): Flow<Int> = dao.observeCount()

    override suspend fun getAll(): Map<String, String> =
        dao.getAll().associate { it.rawNameNormalized to it.canonicalName }

    override suspend fun saveAliases(aliases: Map<String, String>) {
        if (aliases.isEmpty()) return
        val now = System.currentTimeMillis()
        val entitiesByKey = linkedMapOf<String, ItemAliasEntity>()
        for ((rawName, canonicalName) in aliases) {
            val rawNormalized = ItemNames.normalize(rawName)
            val canonical = canonicalName
                .trim()
                .take(BillScanNormalizer.MAX_ITEM_NAME_LENGTH)
                .trim()
            if (rawNormalized.isEmpty() || canonical.isEmpty()) continue
            if (rawNormalized == ItemNames.normalize(canonical)) continue
            entitiesByKey[rawNormalized] = ItemAliasEntity(
                rawNameNormalized = rawNormalized,
                canonicalName = canonical,
                updatedAt = now,
            )
        }
        if (entitiesByKey.isNotEmpty()) {
            dao.upsertAll(entitiesByKey.values.toList())
        }
    }

    override suspend fun clearAll() {
        dao.clear()
    }
}
