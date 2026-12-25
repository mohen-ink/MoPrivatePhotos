package com.mohen.mophotos.data

import com.mohen.mophotos.data.db.FolderEntity
import com.mohen.mophotos.data.db.MediaItemEntity
import com.mohen.mophotos.data.db.MediaItemWithTags
import com.mohen.mophotos.data.db.MediaTagCrossRef
import com.mohen.mophotos.data.db.TagEntity
import com.mohen.mophotos.data.db.TagWithCount
import com.mohen.mophotos.data.db.VaultDao
import com.mohen.mophotos.data.prefs.MediaFilter
import com.mohen.mophotos.data.prefs.SortField
import com.mohen.mophotos.data.storage.VaultStorageManager
import com.mohen.mophotos.util.NaturalSort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class VaultRepository(
    val dao: VaultDao,
    val storage: VaultStorageManager
) {
    private val folderMutex = Mutex()

    val allFoldersFlow: Flow<List<FolderEntity>> = dao.observeAllFolders()
    val allActiveMediaFlow: Flow<List<MediaItemWithTags>> = dao.observeActiveMediaWithTags()
    val trashedMediaFlow: Flow<List<MediaItemWithTags>> = dao.observeTrashedMediaWithTags()
    val tagsWithCountsFlow: Flow<List<TagWithCount>> = dao.observeTagsWithCounts()

    /**
     * 首页“全部媒体流”：自动过滤开启了“不在全部中显示”的文件夹及其所有子孙文件夹下的媒体。
     */
    val timelineMediaFlow: Flow<List<MediaItemWithTags>> = combine(
        allActiveMediaFlow,
        allFoldersFlow
    ) { items, folders ->
        val hiddenIds = computeHiddenFolderTreeIds(folders)
        if (hiddenIds.isEmpty()) {
            items
        } else {
            items.filter { it.item.folderId == null || it.item.folderId !in hiddenIds }
        }
    }

    fun observeMediaById(id: Long): Flow<MediaItemWithTags?> = dao.observeMediaWithTagsById(id)

    fun computeHiddenFolderTreeIds(folders: List<FolderEntity>): Set<Long> {
        val byParent = folders.groupBy { it.parentId }
        val hidden = HashSet<Long>()

        fun markSubtree(folderId: Long) {
            if (!hidden.add(folderId)) return
            byParent[folderId]?.forEach { child -> markSubtree(child.id) }
        }

        folders.filter { it.hideFromTimeline }.forEach { markSubtree(it.id) }
        return hidden
    }

    fun computeDescendantFolderIds(rootId: Long, folders: List<FolderEntity>): Set<Long> {
        val byParent = folders.groupBy { it.parentId }
        val result = LinkedHashSet<Long>()

        fun walk(id: Long) {
            if (!result.add(id)) return
            byParent[id]?.forEach { walk(it.id) }
        }

        walk(rootId)
        return result
    }

    fun buildFolderBreadcrumbs(folderId: Long?, folders: List<FolderEntity>): List<FolderEntity> {
        if (folderId == null) return emptyList()
        val map = folders.associateBy { it.id }
        val chain = ArrayList<FolderEntity>()
        var curr = map[folderId]
        val visited = HashSet<Long>()
        while (curr != null && visited.add(curr.id)) {
            chain.add(curr)
            curr = curr.parentId?.let { map[it] }
        }
        return chain.asReversed()
    }

    fun buildRelativeFolderPath(folderId: Long?, foldersMap: Map<Long, FolderEntity>): String {
        if (folderId == null) return ""
        val parts = ArrayList<String>()
        var curr = foldersMap[folderId]
        val visited = HashSet<Long>()
        while (curr != null && visited.add(curr.id)) {
            parts.add(curr.name)
            curr = curr.parentId?.let { foldersMap[it] }
        }
        return parts.asReversed().joinToString("/")
    }

    /**
     * 按相对目录路径（如 "旅行/日本/第一天"）自动逐级查找或创建多级文件夹。
     */
    suspend fun ensureFolderPath(
        baseParentId: Long?,
        relativePath: String
    ): Long? = folderMutex.withLock {
        val segments = relativePath
            .replace('\\', '/')
            .split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." }

        var currentParent = baseParentId
        for (seg in segments) {
            val existing = dao.findChildFolderByName(currentParent, seg)
            currentParent = existing?.id ?: dao.insertFolder(
                FolderEntity(
                    parentId = currentParent,
                    name = seg
                )
            )
        }
        currentParent
    }

    suspend fun createFolder(parentId: Long?, name: String): Result<Long> = folderMutex.withLock {
        val clean = name.trim().replace('/', '_')
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("名称不能为空"))
        val existing = dao.findChildFolderByName(parentId, clean)
        if (existing != null) {
            return Result.failure(IllegalArgumentException("同名文件夹已存在"))
        }
        val id = dao.insertFolder(FolderEntity(parentId = parentId, name = clean))
        Result.success(id)
    }

    suspend fun renameFolder(folderId: Long, newName: String): Result<Unit> = folderMutex.withLock {
        val clean = newName.trim().replace('/', '_')
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("名称不能为空"))
        val folder = dao.getFolderById(folderId)
            ?: return Result.failure(IllegalArgumentException("文件夹不存在"))
        val dup = dao.findChildFolderByName(folder.parentId, clean)
        if (dup != null && dup.id != folderId) {
            return Result.failure(IllegalArgumentException("同名文件夹已存在"))
        }
        dao.renameFolder(folderId, clean)
        Result.success(Unit)
    }

    suspend fun setFolderHideFromTimeline(folderId: Long, hide: Boolean) {
        dao.setFolderHideFromTimeline(folderId, hide)
    }

    /**
     * 删除文件夹：将该文件夹及子目录内所有未删除的媒体先安全移入回收站，再移除空文件夹记录。
     */
    suspend fun trashMediaAndDeleteFolder(folderId: Long) {
        val allFolders = dao.getAllFoldersOnce()
        val treeIds = computeDescendantFolderIds(folderId, allFolders).toList()
        val items = dao.getActiveMediaInFolders(treeIds)
        if (items.isNotEmpty()) {
            dao.moveToTrash(items.map { it.id })
        }
        dao.deleteFolderById(folderId)
    }

    suspend fun toggleFavorite(mediaId: Long, current: Boolean) {
        dao.setFavorite(listOf(mediaId), !current)
    }

    suspend fun setFavoriteBatch(mediaIds: List<Long>, favorite: Boolean) {
        if (mediaIds.isNotEmpty()) {
            dao.setFavorite(mediaIds, favorite)
        }
    }

    suspend fun moveMediaToFolder(mediaIds: List<Long>, targetFolderId: Long?) {
        if (mediaIds.isNotEmpty()) {
            dao.moveMediaToFolder(mediaIds, targetFolderId)
        }
    }

    suspend fun moveToTrash(mediaIds: List<Long>) {
        if (mediaIds.isNotEmpty()) {
            dao.moveToTrash(mediaIds)
        }
    }

    suspend fun restoreFromTrash(mediaIds: List<Long>) {
        if (mediaIds.isNotEmpty()) {
            dao.restoreFromTrash(mediaIds)
        }
    }

    suspend fun permanentlyDelete(mediaIds: List<Long>) {
        if (mediaIds.isEmpty()) return
        val entities = dao.getMediaByIds(mediaIds)
        entities.forEach { entity ->
            storage.deletePhysicalMedia(entity.vaultRelativePath, entity.thumbRelativePath)
        }
        dao.deleteMediaByIds(mediaIds)
    }

    suspend fun emptyTrash(): Int {
        val trashed = dao.getAllTrashedMediaOnce()
        if (trashed.isEmpty()) return 0
        trashed.forEach { entity ->
            storage.deletePhysicalMedia(entity.vaultRelativePath, entity.thumbRelativePath)
        }
        dao.deleteMediaByIds(trashed.map { it.id })
        return trashed.size
    }

    suspend fun updatePlaybackPosition(mediaId: Long, positionMs: Long) {
        dao.updatePlaybackPosition(mediaId, positionMs)
    }

    // ---------- Tags ----------

    suspend fun createOrGetTag(rawName: String): TagEntity? {
        val clean = rawName.trim()
        if (clean.isEmpty()) return null
        val existing = dao.findTagByName(clean)
        if (existing != null) return existing
        val id = dao.insertTag(TagEntity(name = clean))
        return if (id > 0L) dao.findTagByName(clean) else dao.findTagByName(clean)
    }

    suspend fun addTagToMedia(mediaIds: List<Long>, tagName: String) {
        if (mediaIds.isEmpty()) return
        val tag = createOrGetTag(tagName) ?: return
        val refs = mediaIds.map { MediaTagCrossRef(mediaId = it, tagId = tag.id) }
        dao.insertMediaTagRefs(refs)
    }

    suspend fun assignTagsToMedia(mediaIds: List<Long>, tagIds: Set<Long>) {
        if (mediaIds.isEmpty() || tagIds.isEmpty()) return
        val refs = ArrayList<MediaTagCrossRef>(mediaIds.size * tagIds.size)
        for (mId in mediaIds) {
            for (tId in tagIds) {
                refs.add(MediaTagCrossRef(mediaId = mId, tagId = tId))
            }
        }
        dao.insertMediaTagRefs(refs)
    }

    suspend fun removeTagFromMedia(mediaIds: List<Long>, tagId: Long) {
        if (mediaIds.isNotEmpty()) {
            dao.removeTagFromMedia(mediaIds, tagId)
        }
    }

    suspend fun deleteTag(tagId: Long) {
        dao.deleteTag(tagId)
    }

    suspend fun renameTag(tagId: Long, newName: String): Result<Unit> {
        val clean = newName.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("标签名不能为空"))
        val dup = dao.findTagByName(clean)
        if (dup != null && dup.id != tagId) {
            return Result.failure(IllegalArgumentException("该标签已存在"))
        }
        dao.renameTag(tagId, clean)
        return Result.success(Unit)
    }

    companion object {
        fun filterAndSort(
            items: List<MediaItemWithTags>,
            filter: MediaFilter,
            sortField: SortField,
            ascending: Boolean,
            searchQuery: String = ""
        ): List<MediaItemWithTags> {
            val q = searchQuery.trim().lowercase()
            val filtered = items.filter { entry ->
                val matchesType = when (filter) {
                    MediaFilter.ALL -> true
                    MediaFilter.VIDEOS -> entry.item.isVideo
                    MediaFilter.IMAGES -> !entry.item.isVideo
                }
                if (!matchesType) return@filter false
                if (q.isEmpty()) return@filter true
                entry.item.displayName.lowercase().contains(q) ||
                    entry.tags.any { it.name.lowercase().contains(q) }
            }

            val baseComparator = Comparator<MediaItemWithTags> { a, b ->
                val cmp = when (sortField) {
                    SortField.IMPORTED_AT -> a.item.importedAt.compareTo(b.item.importedAt)
                    SortField.CAPTURED_AT -> a.item.capturedAt.compareTo(b.item.capturedAt)
                    SortField.NAME -> NaturalSort.compareNatural(a.item.displayName, b.item.displayName)
                    SortField.SIZE -> a.item.sizeBytes.compareTo(b.item.sizeBytes)
                    SortField.DURATION -> a.item.durationMs.compareTo(b.item.durationMs)
                }
                if (cmp != 0) cmp else a.item.id.compareTo(b.item.id)
            }

            return filtered.sortedWith(if (ascending) baseComparator else baseComparator.reversed())
        }
    }
}
