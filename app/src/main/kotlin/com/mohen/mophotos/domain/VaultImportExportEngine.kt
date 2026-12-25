package com.mohen.mophotos.domain

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.mohen.mophotos.data.VaultRepository
import com.mohen.mophotos.data.db.FolderEntity
import com.mohen.mophotos.data.db.MediaItemEntity
import com.mohen.mophotos.data.storage.VaultStorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.InputStream

data class ImportProgress(
    val title: String,
    val currentName: String,
    val processedCount: Int,
    val totalCount: Int,
    val importedCount: Int,
    val skippedDuplicates: Int
)

data class ImportBatchSummary(
    val importedCount: Int,
    val skippedDuplicateCount: Int,
    val failedCount: Int,
    val pendingDeleteIntentSender: IntentSender? = null
) {
    fun toUserMessage(): String {
        val parts = ArrayList<String>()
        if (importedCount > 0) parts.add("已导入 $importedCount 项")
        if (skippedDuplicateCount > 0) parts.add("跳过 $skippedDuplicateCount 项重复")
        if (failedCount > 0) parts.add("$failedCount 项失败")
        return if (parts.isEmpty()) "未发现可导入的图片或视频" else parts.joinToString("，")
    }
}

private data class SourceDeleteCandidate(
    val uri: Uri,
    val isVideo: Boolean,
    val sizeBytes: Long,
    val fromSafTreeDoc: DocumentFile? = null
)

class VaultImportExportEngine(
    private val context: Context,
    private val repository: VaultRepository
) {
    private val appContext = context.applicationContext
    private val storage = repository.storage
    private val dao = repository.dao

    private val _progress = MutableStateFlow<ImportProgress?>(null)
    val progress: StateFlow<ImportProgress?> = _progress.asStateFlow()

    /**
     * 批量导入相册/文件选择器/外部应用分享的 URI 列表。
     */
    suspend fun importUris(
        uris: List<Uri>,
        targetFolderId: Long?,
        requestSourceCleanup: Boolean
    ): ImportBatchSummary = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) {
            return@withContext ImportBatchSummary(0, 0, 0, null)
        }

        var imported = 0
        var skipped = 0
        var failed = 0
        val deleteCandidates = ArrayList<SourceDeleteCandidate>()

        try {
            uris.forEachIndexed { index, uri ->
                val meta = queryUriMetadata(uri)
                _progress.value = ImportProgress(
                    title = "正在导入媒体",
                    currentName = meta.displayName,
                    processedCount = index,
                    totalCount = uris.size,
                    importedCount = imported,
                    skippedDuplicates = skipped
                )

                val mime = VaultStorageManager.guessMimeType(meta.displayName, meta.mimeType)
                if (!VaultStorageManager.isSupportedMediaMime(mime, meta.displayName)) {
                    failed++
                    return@forEachIndexed
                }

                val outcome = runCatching {
                    appContext.contentResolver.openInputStream(uri)?.use { input ->
                        importSingleStreamInternal(
                            input = input,
                            displayName = meta.displayName,
                            mimeType = mime,
                            targetFolderId = targetFolderId,
                            capturedAt = meta.lastModified.takeIf { it > 0L }
                                ?: System.currentTimeMillis()
                        )
                    } ?: SingleImportOutcome.Failed
                }.getOrElse { SingleImportOutcome.Failed }

                when (outcome) {
                    is SingleImportOutcome.Imported -> {
                        imported++
                        if (requestSourceCleanup) {
                            deleteCandidates.add(
                                SourceDeleteCandidate(
                                    uri = uri,
                                    isVideo = mime.startsWith("video/"),
                                    sizeBytes = outcome.sizeBytes
                                )
                            )
                        }
                    }

                    is SingleImportOutcome.Duplicate -> {
                        skipped++
                        if (requestSourceCleanup && outcome.existingVaultFileExists) {
                            deleteCandidates.add(
                                SourceDeleteCandidate(
                                    uri = uri,
                                    isVideo = mime.startsWith("video/"),
                                    sizeBytes = outcome.sizeBytes
                                )
                            )
                        }
                    }

                    SingleImportOutcome.Failed -> failed++
                }
            }
        } finally {
            _progress.value = null
        }

        val deleteSender = if (requestSourceCleanup && deleteCandidates.isNotEmpty()) {
            cleanupOrBuildDeleteRequest(deleteCandidates)
        } else {
            null
        }

        ImportBatchSummary(
            importedCount = imported,
            skippedDuplicateCount = skipped,
            failedCount = failed,
            pendingDeleteIntentSender = deleteSender
        )
    }

    /**
     * 递归导入整个外部文件夹并完整保留多级目录层级。
     */
    suspend fun importFolderTree(
        treeUri: Uri,
        baseParentFolderId: Long?,
        requestSourceCleanup: Boolean
    ): ImportBatchSummary = withContext(Dispatchers.IO) {
        val rootDoc = DocumentFile.fromTreeUri(appContext, treeUri)
            ?: return@withContext ImportBatchSummary(0, 0, 1, null)

        data class QueuedDoc(val doc: DocumentFile, val relativeDirPath: String)

        val queue = ArrayList<QueuedDoc>()
        val rootName = (rootDoc.name ?: "导入文件夹").trim().ifEmpty { "导入文件夹" }

        fun collectDocs(dir: DocumentFile, currentRelPath: String) {
            dir.listFiles().forEach { child ->
                val childName = child.name ?: return@forEach
                if (childName.startsWith(".")) return@forEach
                if (child.isDirectory) {
                    collectDocs(child, "$currentRelPath/$childName")
                } else if (child.isFile) {
                    val mime = VaultStorageManager.guessMimeType(childName, child.type)
                    if (VaultStorageManager.isSupportedMediaMime(mime, childName)) {
                        queue.add(QueuedDoc(child, currentRelPath))
                    }
                }
            }
        }

        _progress.value = ImportProgress(
            title = "正在扫描文件夹",
            currentName = rootName,
            processedCount = 0,
            totalCount = 0,
            importedCount = 0,
            skippedDuplicates = 0
        )
        collectDocs(rootDoc, rootName)

        if (queue.isEmpty()) {
            _progress.value = null
            return@withContext ImportBatchSummary(0, 0, 0, null)
        }

        var imported = 0
        var skipped = 0
        var failed = 0
        val folderPathCache = HashMap<String, Long?>()
        val deleteCandidates = ArrayList<SourceDeleteCandidate>()

        try {
            queue.forEachIndexed { index, entry ->
                val name = entry.doc.name ?: "media_$index"
                _progress.value = ImportProgress(
                    title = "正在导入文件夹",
                    currentName = name,
                    processedCount = index,
                    totalCount = queue.size,
                    importedCount = imported,
                    skippedDuplicates = skipped
                )

                val folderId = folderPathCache.getOrPut(entry.relativeDirPath) {
                    repository.ensureFolderPath(baseParentFolderId, entry.relativeDirPath)
                }
                val mime = VaultStorageManager.guessMimeType(name, entry.doc.type)

                val outcome = runCatching {
                    appContext.contentResolver.openInputStream(entry.doc.uri)?.use { input ->
                        importSingleStreamInternal(
                            input = input,
                            displayName = name,
                            mimeType = mime,
                            targetFolderId = folderId,
                            capturedAt = entry.doc.lastModified().takeIf { it > 0L }
                                ?: System.currentTimeMillis()
                        )
                    } ?: SingleImportOutcome.Failed
                }.getOrElse { SingleImportOutcome.Failed }

                when (outcome) {
                    is SingleImportOutcome.Imported -> {
                        imported++
                        if (requestSourceCleanup) {
                            deleteCandidates.add(
                                SourceDeleteCandidate(
                                    uri = entry.doc.uri,
                                    isVideo = mime.startsWith("video/"),
                                    sizeBytes = outcome.sizeBytes,
                                    fromSafTreeDoc = entry.doc
                                )
                            )
                        }
                    }

                    is SingleImportOutcome.Duplicate -> {
                        skipped++
                        if (requestSourceCleanup && outcome.existingVaultFileExists) {
                            deleteCandidates.add(
                                SourceDeleteCandidate(
                                    uri = entry.doc.uri,
                                    isVideo = mime.startsWith("video/"),
                                    sizeBytes = outcome.sizeBytes,
                                    fromSafTreeDoc = entry.doc
                                )
                            )
                        }
                    }

                    SingleImportOutcome.Failed -> failed++
                }
            }
        } finally {
            _progress.value = null
        }

        val deleteSender = if (requestSourceCleanup && deleteCandidates.isNotEmpty()) {
            cleanupOrBuildDeleteRequest(deleteCandidates)
        } else {
            null
        }

        ImportBatchSummary(
            importedCount = imported,
            skippedDuplicateCount = skipped,
            failedCount = failed,
            pendingDeleteIntentSender = deleteSender
        )
    }

    /**
     * 供局域网 Wi-Fi 浏览器拖拽直传使用的流式入库方法（支持携带子文件夹相对路径）。
     */
    suspend fun importStreamFromLan(
        input: InputStream,
        contentLength: Long?,
        fileName: String,
        relativeFolderPath: String?,
        baseFolderId: Long?,
        lastModifiedMs: Long?
    ): SingleImportOutcome = withContext(Dispatchers.IO) {
        val cleanName = fileName.substringAfterLast('/').substringAfterLast('\\').trim()
            .ifEmpty { "upload_${System.currentTimeMillis()}" }
        val mime = VaultStorageManager.guessMimeType(cleanName, null)
        if (!VaultStorageManager.isSupportedMediaMime(mime, cleanName)) {
            return@withContext SingleImportOutcome.Failed
        }

        val resolvedFolderId = if (!relativeFolderPath.isNullOrBlank()) {
            repository.ensureFolderPath(baseFolderId, relativeFolderPath)
        } else {
            baseFolderId
        }

        importSingleStreamInternal(
            input = input,
            maxBytes = contentLength?.takeIf { it >= 0L },
            displayName = cleanName,
            mimeType = mime,
            targetFolderId = resolvedFolderId,
            capturedAt = lastModifiedMs?.takeIf { it > 0L } ?: System.currentTimeMillis()
        )
    }

    sealed interface SingleImportOutcome {
        data class Imported(val mediaId: Long, val sizeBytes: Long) : SingleImportOutcome
        data class Duplicate(val existingId: Long, val sizeBytes: Long, val existingVaultFileExists: Boolean) : SingleImportOutcome
        data object Failed : SingleImportOutcome
    }

    private suspend fun importSingleStreamInternal(
        input: InputStream,
        maxBytes: Long? = null,
        displayName: String,
        mimeType: String,
        targetFolderId: Long?,
        capturedAt: Long
    ): SingleImportOutcome {
        val streamResult = storage.writeStreamWithHash(input, maxBytes = maxBytes)
        if (streamResult.sizeBytes <= 0L) {
            runCatching { streamResult.tempFile.delete() }
            return SingleImportOutcome.Failed
        }

        val existing = dao.findActiveByHash(streamResult.sha256Hex)
        if (existing != null) {
            val physicalExists = storage.resolveMediaFile(existing.vaultRelativePath).exists()
            if (physicalExists) {
                runCatching { streamResult.tempFile.delete() }
                return SingleImportOutcome.Duplicate(
                    existingId = existing.id,
                    sizeBytes = streamResult.sizeBytes,
                    existingVaultFileExists = true
                )
            }
        }

        val isVideo = mimeType.startsWith("video/")
        val vaultRelPath = storage.commitTempFileToVault(
            tempFile = streamResult.tempFile,
            originalName = displayName,
            mimeType = mimeType
        )
        val committedFile = storage.resolveMediaFile(vaultRelPath)
        if (!committedFile.exists() || committedFile.length() != streamResult.sizeBytes) {
            runCatching { committedFile.delete() }
            return SingleImportOutcome.Failed
        }

        val info = storage.extractMetadataAndGenerateThumb(
            mediaFile = committedFile,
            vaultRelativePath = vaultRelPath,
            isVideo = isVideo
        )

        val now = System.currentTimeMillis()
        val id = dao.insertMedia(
            MediaItemEntity(
                folderId = targetFolderId,
                displayName = displayName,
                vaultRelativePath = vaultRelPath,
                thumbRelativePath = info.thumbRelativePath,
                mimeType = mimeType,
                isVideo = isVideo,
                sizeBytes = streamResult.sizeBytes,
                contentHash = streamResult.sha256Hex,
                width = info.width,
                height = info.height,
                durationMs = info.durationMs,
                lastPositionMs = 0L,
                isFavorite = false,
                isTrashed = false,
                trashedAt = null,
                capturedAt = capturedAt,
                importedAt = now
            )
        )
        return SingleImportOutcome.Imported(mediaId = id, sizeBytes = streamResult.sizeBytes)
    }

    /**
     * 安全清理外部原文件：
     * 1. 若来自用户授权过的 SAF 树目录且具备写权限，直接移除；
     * 2. 其余转换为标准 MediaStore URI，通过 MediaStore.createDeleteRequest 调起系统一键确认框。
     */
    private fun cleanupOrBuildDeleteRequest(candidates: List<SourceDeleteCandidate>): IntentSender? {
        val mediaStoreUris = LinkedHashSet<Uri>()

        for (candidate in candidates) {
            val safDoc = candidate.fromSafTreeDoc
            if (safDoc != null && safDoc.canWrite()) {
                val deleted = runCatching { safDoc.delete() }.getOrDefault(false)
                if (deleted) continue
            }

            // 尝试若是可写 DocumentUri（例如用户通过系统文件管理器授权的文档）
            if (safDoc == null && DocumentsContract.isDocumentUri(appContext, candidate.uri)) {
                val flags = queryDocumentFlags(candidate.uri)
                if ((flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE) != 0) {
                    val deleted = runCatching {
                        DocumentsContract.deleteDocument(appContext.contentResolver, candidate.uri)
                    }.getOrDefault(false)
                    if (deleted) continue
                }
            }

            resolveToMediaStoreUri(candidate)?.let { mediaStoreUris.add(it) }
        }

        if (mediaStoreUris.isEmpty()) return null
        return runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                MediaStore.createDeleteRequest(appContext.contentResolver, mediaStoreUris).intentSender
            } else {
                // Android 10 (API 29) 尝试直接通过 ContentResolver 删除，受限项忽略不报错
                mediaStoreUris.forEach { uri ->
                    runCatching { appContext.contentResolver.delete(uri, null, null) }
                }
                null
            }
        }.getOrNull()
    }

    private fun resolveToMediaStoreUri(candidate: SourceDeleteCandidate): Uri? {
        val uri = candidate.uri
        val authority = uri.authority.orEmpty()

        // 已经是标准 MediaStore external URI
        if (authority == MediaStore.AUTHORITY && !uri.path.orEmpty().contains("/picker/")) {
            return uri
        }

        // 标准 MediaStore.getMediaUri 转换（支持 SAF MediaProvider 与具备媒体读权限下的 PhotoPicker URI）
        val converted = runCatching { MediaStore.getMediaUri(appContext, uri) }.getOrNull()
        if (converted != null) return converted

        // Android 13+ Photo Picker URI 尾部数值 ID 兜底匹配（需先校验文件大小一致以绝对防误删）
        val numericId = uri.lastPathSegment?.toLongOrNull()
        if (numericId != null) {
            val base = if (candidate.isVideo) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val guessed = ContentUris.withAppendedId(base, numericId)
            val verified = runCatching {
                appContext.contentResolver.query(
                    guessed,
                    arrayOf(MediaStore.MediaColumns.SIZE),
                    null,
                    null,
                    null
                )?.use { c ->
                    if (c.moveToFirst()) {
                        val size = c.getLong(0)
                        size == candidate.sizeBytes
                    } else {
                        false
                    }
                } ?: false
            }.getOrDefault(false)
            if (verified) return guessed
        }

        return null
    }

    private fun queryDocumentFlags(uri: Uri): Int {
        return runCatching {
            appContext.contentResolver.query(
                uri,
                arrayOf(DocumentsContract.Document.COLUMN_FLAGS),
                null,
                null,
                null
            )?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getInt(0) else 0
            } ?: 0
        }.getOrDefault(0)
    }

    private data class UriMeta(
        val displayName: String,
        val mimeType: String?,
        val lastModified: Long
    )

    private fun queryUriMetadata(uri: Uri): UriMeta {
        val resolver = appContext.contentResolver
        val mime = runCatching { resolver.getType(uri) }.getOrNull()
        var name: String? = null
        var lastMod = 0L

        runCatching {
            resolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        name = cursor.getString(nameIdx)
                    }
                    val docModIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    if (docModIdx >= 0 && !cursor.isNull(docModIdx)) {
                        lastMod = cursor.getLong(docModIdx)
                    }
                    if (lastMod <= 0L) {
                        val dateTakenIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN)
                        if (dateTakenIdx >= 0 && !cursor.isNull(dateTakenIdx)) {
                            lastMod = cursor.getLong(dateTakenIdx)
                        }
                    }
                    if (lastMod <= 0L) {
                        val dateModIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                        if (dateModIdx >= 0 && !cursor.isNull(dateModIdx)) {
                            lastMod = cursor.getLong(dateModIdx) * 1000L
                        }
                    }
                }
            }
        }

        val fallbackName = name?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "media_${System.currentTimeMillis()}"

        return UriMeta(
            displayName = fallbackName,
            mimeType = mime,
            lastModified = lastMod
        )
    }

    // ==================== 导出功能（相册 & 外部文件夹 / U 盘） ====================

    /**
     * 将选中的图片/视频导出回系统相册（Pictures/MoPhotos 或 Movies/MoPhotos）。
     */
    suspend fun exportItemsToSystemGallery(mediaIds: List<Long>): Int = withContext(Dispatchers.IO) {
        val items = dao.getMediaByIds(mediaIds)
        if (items.isEmpty()) return@withContext 0
        var exported = 0

        items.forEachIndexed { index, item ->
            _progress.value = ImportProgress(
                title = "正在导出到相册",
                currentName = item.displayName,
                processedCount = index,
                totalCount = items.size,
                importedCount = exported,
                skippedDuplicates = 0
            )
            val srcFile = storage.resolveMediaFile(item.vaultRelativePath)
            if (!srcFile.exists()) return@forEachIndexed

            val collection = if (item.isVideo) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val relDir = if (item.isVideo) {
                "${Environment.DIRECTORY_MOVIES}/MoPhotos"
            } else {
                "${Environment.DIRECTORY_PICTURES}/MoPhotos"
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, item.displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, item.mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relDir)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val insertedUri = runCatching {
                appContext.contentResolver.insert(collection, values)
            }.getOrNull() ?: return@forEachIndexed

            val ok = runCatching {
                appContext.contentResolver.openOutputStream(insertedUri)?.use { out ->
                    srcFile.inputStream().use { input ->
                        input.copyTo(out, 128 * 1024)
                    }
                } ?: false
                val doneValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                appContext.contentResolver.update(insertedUri, doneValues, null, null)
                true
            }.getOrElse {
                runCatching { appContext.contentResolver.delete(insertedUri, null, null) }
                false
            }
            if (ok) exported++
        }

        _progress.value = null
        exported
    }

    /**
     * 将选中的媒体或整个文件夹（含多级子文件夹层级）导出到用户指定的外部文件夹或 Type-C U 盘。
     */
    suspend fun exportToExternalDirectory(
        treeUri: Uri,
        mediaIds: List<Long>,
        rootFolderIdToPreserveHierarchy: Long? = null
    ): Int = withContext(Dispatchers.IO) {
        val destRoot = DocumentFile.fromTreeUri(appContext, treeUri) ?: return@withContext 0
        val allFolders = dao.getAllFoldersOnce()
        val folderMap = allFolders.associateBy { it.id }

        val itemsToExport: List<MediaItemEntity> = if (rootFolderIdToPreserveHierarchy != null && mediaIds.isEmpty()) {
            val treeIds = repository.computeDescendantFolderIds(rootFolderIdToPreserveHierarchy, allFolders).toList()
            dao.getActiveMediaInFolders(treeIds)
        } else {
            dao.getMediaByIds(mediaIds)
        }

        if (itemsToExport.isEmpty()) return@withContext 0

        val dirCache = HashMap<String, DocumentFile>()
        dirCache[""] = destRoot

        fun ensureDestSubdir(relPath: String): DocumentFile {
            dirCache[relPath]?.let { return it }
            val segments = relPath.split('/').filter { it.isNotBlank() }
            var current = destRoot
            val built = StringBuilder()
            for (seg in segments) {
                if (built.isNotEmpty()) built.append('/')
                built.append(seg)
                val key = built.toString()
                val cached = dirCache[key]
                if (cached != null) {
                    current = cached
                } else {
                    val found = current.findFile(seg)?.takeIf { it.isDirectory }
                        ?: current.createDirectory(seg)
                        ?: current
                    dirCache[key] = found
                    current = found
                }
            }
            return current
        }

        val rootAncestorsToStrip = if (rootFolderIdToPreserveHierarchy != null) {
            val rootFolder = folderMap[rootFolderIdToPreserveHierarchy]
            val parentRel = repository.buildRelativeFolderPath(rootFolder?.parentId, folderMap)
            if (parentRel.isEmpty()) "" else "$parentRel/"
        } else {
            null
        }

        var exported = 0
        try {
            itemsToExport.forEachIndexed { index, item ->
                _progress.value = ImportProgress(
                    title = "正在导出文件",
                    currentName = item.displayName,
                    processedCount = index,
                    totalCount = itemsToExport.size,
                    importedCount = exported,
                    skippedDuplicates = 0
                )

                val srcFile = storage.resolveMediaFile(item.vaultRelativePath)
                if (!srcFile.exists()) return@forEachIndexed

                val relFolder = if (rootAncestorsToStrip != null) {
                    val fullRel = repository.buildRelativeFolderPath(item.folderId, folderMap)
                    fullRel.removePrefix(rootAncestorsToStrip)
                } else {
                    ""
                }

                val targetDir = ensureDestSubdir(relFolder)
                val createdDoc = targetDir.createFile(item.mimeType, item.displayName)
                    ?: return@forEachIndexed

                val ok = runCatching {
                    appContext.contentResolver.openOutputStream(createdDoc.uri)?.use { out ->
                        srcFile.inputStream().use { input ->
                            input.copyTo(out, 128 * 1024)
                        }
                    } != null
                }.getOrDefault(false)

                if (ok) exported++
            }
        } finally {
            _progress.value = null
        }

        exported
    }
}
