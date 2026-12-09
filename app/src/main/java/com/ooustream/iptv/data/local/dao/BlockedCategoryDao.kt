package com.ooustream.iptv.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.ooustream.iptv.data.local.entity.BlockedCategoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BlockedCategoryDao {

    /**
     * Swaps a section's rows in one transaction. A death between a separate delete and insert
     * would leave the section with no blocks at all.
     */
    /**
     * Reads a section's blocks, lets [build] decide the new set, and writes it, all in one
     * transaction: a block the parent adds while a re-match is running cannot be lost between
     * the read and the write. Returns (before, after); an empty section is left alone.
     */
    @Transaction
    suspend fun rebuildSection(
        section: String,
        build: (List<BlockedCategoryEntity>) -> List<BlockedCategoryEntity>
    ): Pair<List<BlockedCategoryEntity>, List<BlockedCategoryEntity>> {
        val existing = getListBySection(section)
        if (existing.isEmpty()) return existing to existing
        val rebuilt = build(existing)
        deleteBySection(section)
        if (rebuilt.isNotEmpty()) insertAll(rebuilt)
        return existing to rebuilt
    }

    @Transaction
    suspend fun replaceSection(section: String, rows: List<BlockedCategoryEntity>) {
        deleteBySection(section)
        if (rows.isNotEmpty()) insertAll(rows)
    }


    @Query("SELECT * FROM blocked_categories")
    fun getAll(): Flow<List<BlockedCategoryEntity>>

    @Query("SELECT * FROM blocked_categories WHERE section = :section")
    fun getBySection(section: String): Flow<List<BlockedCategoryEntity>>

    @Query("SELECT * FROM blocked_categories WHERE section = :section")
    suspend fun getListBySection(section: String): List<BlockedCategoryEntity>

    @Query("SELECT COUNT(*) > 0 FROM blocked_categories WHERE section = :section AND categoryId = :categoryId")
    suspend fun isBlocked(section: String, categoryId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: BlockedCategoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<BlockedCategoryEntity>)

    @Query("DELETE FROM blocked_categories WHERE section = :section AND categoryId = :categoryId")
    suspend fun delete(section: String, categoryId: String)

    @Query("DELETE FROM blocked_categories WHERE section = :section")
    suspend fun deleteBySection(section: String)

    @Query("DELETE FROM blocked_categories")
    suspend fun clearAll()

    @Query("SELECT COUNT(*) FROM blocked_categories")
    fun getCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM blocked_categories WHERE section = :section")
    fun getCountBySection(section: String): Flow<Int>
}
