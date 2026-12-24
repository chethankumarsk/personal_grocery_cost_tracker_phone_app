package dev.groceryledger.domain.repository

import kotlinx.coroutines.flow.Flow

/**
 * Learned raw-name to canonical-name mappings confirmed during bill and list review.
 * Stored locally on the device only.
 */
interface ItemAliasRepository {
    fun observeCount(): Flow<Int>
    suspend fun getAll(): Map<String, String>
    suspend fun saveAliases(aliases: Map<String, String>)
    suspend fun clearAll()
}
