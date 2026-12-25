package com.mohen.mophotos.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface VaultDao {

    // ---------- Folders ----------

    @Query("SELECT * FROM folders ORDER BY name COLLATE NOCASE ASC")
    fun observeAllFolders(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders ORDER BY id ASC")
    suspend fun getAllFoldersOnce(): List<FolderEntity>

    @Query("SELECT * FROM folders WHERE id = :id LIMIT 1")
    suspend fun getFolderById(id: Long): FolderEntity?

    @Query(
        """
        SELECT * FROM folders 
        WHERE ((:parentId IS NULL AND parentId IS NULL) OR parentId = :parentId) 
          AND name = :name 
        LIMIT 1
        """
    )
    suspend fun findChildFolderByName(parentId: Long?, name: String): FolderEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertFolder(folder: FolderEntity): Long

    @Update
    suspend fun updateFolder(folder: FolderEntity)

    @Query("UPDATE folders SET hideFromTimeline = :hide WHERE id = :folderId")
    suspend fun setFolderHideFromTimeline(folderId: Long, hide: Boolean)

    @Query("UPDATE folders SET name = :newName WHERE id = :folderId")
    suspend fun renameFolder(folderId: Long, newName: String)

    @Query("UPDATE folders SET parentId = :newParentId WHERE id = :folderId")
    suspend fun moveFolder(folderId: Long, newParentId: Long?)

    @Query("DELETE FROM folders WHERE id = :folderId")
    suspend fun deleteFolderById(folderId: Long)

    // ---------- Media Items ----------

    @Transaction
    @Query("SELECT * FROM media_items WHERE isTrashed = 0 ORDER BY importedAt DESC, id DESC")
    fun observeActiveMediaWithTags(): Flow<List<MediaItemWithTags>>

    @Transaction
    @Query("SELECT * FROM media_items WHERE isTrashed = 1 ORDER BY trashedAt DESC, id DESC")
    fun observeTrashedMediaWithTags(): Flow<List<MediaItemWithTags>>

    @Transaction
    @Query("SELECT * FROM media_items WHERE id = :id LIMIT 1")
    fun observeMediaWithTagsById(id: Long): Flow<MediaItemWithTags?>

    @Transaction
    @Query("SELECT * FROM media_items WHERE isTrashed = 0 ORDER BY id ASC")
    suspend fun getAllActiveMediaWithTagsOnce(): List<MediaItemWithTags>

    @Query("SELECT * FROM media_items WHERE id IN (:ids)")
    suspend fun getMediaByIds(ids: List<Long>): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE id = :id LIMIT 1")
    suspend fun getMediaById(id: Long): MediaItemEntity?

    @Query("SELECT * FROM media_items WHERE isTrashed = 1")
    suspend fun getAllTrashedMediaOnce(): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE folderId IN (:folderIds) AND isTrashed = 0")
    suspend fun getActiveMediaInFolders(folderIds: List<Long>): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE contentHash = :hash AND isTrashed = 0 LIMIT 1")
    suspend fun findActiveByHash(hash: String): MediaItemEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertMedia(item: MediaItemEntity): Long

    @Query("UPDATE media_items SET isFavorite = :favorite WHERE id IN (:ids)")
    suspend fun setFavorite(ids: List<Long>, favorite: Boolean)

    @Query("UPDATE media_items SET folderId = :targetFolderId WHERE id IN (:ids)")
    suspend fun moveMediaToFolder(ids: List<Long>, targetFolderId: Long?)

    @Query("UPDATE media_items SET displayName = :newName WHERE id = :id")
    suspend fun renameMedia(id: Long, newName: String)

    @Query("UPDATE media_items SET lastPositionMs = :positionMs WHERE id = :id")
    suspend fun updatePlaybackPosition(id: Long, positionMs: Long)

    @Query("UPDATE media_items SET isTrashed = 1, trashedAt = :now WHERE id IN (:ids)")
    suspend fun moveToTrash(ids: List<Long>, now: Long = System.currentTimeMillis())

    @Query("UPDATE media_items SET isTrashed = 0, trashedAt = NULL WHERE id IN (:ids)")
    suspend fun restoreFromTrash(ids: List<Long>)

    @Query("DELETE FROM media_items WHERE id IN (:ids)")
    suspend fun deleteMediaByIds(ids: List<Long>)

    // ---------- Tags ----------

    @Query(
        """
        SELECT t.id, t.name, t.createdAt, COUNT(m.id) AS mediaCount
        FROM tags t
        LEFT JOIN media_tag_cross_ref ref ON t.id = ref.tagId
        LEFT JOIN media_items m ON ref.mediaId = m.id AND m.isTrashed = 0
        GROUP BY t.id
        ORDER BY mediaCount DESC, t.name COLLATE NOCASE ASC
        """
    )
    fun observeTagsWithCounts(): Flow<List<TagWithCount>>

    @Query("SELECT * FROM tags ORDER BY name COLLATE NOCASE ASC")
    suspend fun getAllTagsOnce(): List<TagEntity>

    @Query("SELECT * FROM tags WHERE name = :name COLLATE NOCASE LIMIT 1")
    suspend fun findTagByName(name: String): TagEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTag(tag: TagEntity): Long

    @Query("UPDATE tags SET name = :newName WHERE id = :tagId")
    suspend fun renameTag(tagId: Long, newName: String)

    @Query("DELETE FROM tags WHERE id = :tagId")
    suspend fun deleteTag(tagId: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMediaTagRefs(refs: List<MediaTagCrossRef>)

    @Query("DELETE FROM media_tag_cross_ref WHERE mediaId IN (:mediaIds) AND tagId = :tagId")
    suspend fun removeTagFromMedia(mediaIds: List<Long>, tagId: Long)

    @Query("DELETE FROM media_tag_cross_ref WHERE mediaId = :mediaId")
    suspend fun clearTagsForMedia(mediaId: Long)
}
