package com.mohen.mophotos.domain

import android.content.Context
import android.net.Uri
import com.mohen.mophotos.data.VaultRepository
import com.mohen.mophotos.data.db.FolderEntity
import com.mohen.mophotos.data.db.MediaItemEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable
data class BackupFolderRecord(
    val id: Long,
    val parentId: Long? = null,
    val name: String,
    val hideFromTimeline: Boolean = false
)

@Serializable
data class BackupMediaRecord(
    val archivePath: String,
    val displayName: String,
    val mimeType: String,
    val isVideo: Boolean,
    val contentHash: String,
    val capturedAt: Long,
    val importedAt: Long,
    val lastPositionMs: Long = 0L,
    val isFavorite: Boolean = false,
    val folderId: Long? = null,
    val tags: List<String> = emptyList()
)

@Serializable
data class VaultBackupManifest(
    val version: Int = 1,
    val createdAt: Long = System.currentTimeMillis(),
    val folders: List<BackupFolderRecord> = emptyList(),
    val tags: List<String> = emptyList(),
    val items: List<BackupMediaRecord> = emptyList()
)

data class RestoreSummary(
    val restoredCount: Int,
    val mergedExistingCount: Int,
    val failedCount: Int
) {
    fun toUserMessage(): String {
        val parts = ArrayList<String>()
        if (restoredCount > 0) parts.add("已恢复 $restoredCount 项")
        if (mergedExistingCount > 0) parts.add("合并已有记录 $mergedExistingCount 项")
        if (failedCount > 0) parts.add("$failedCount 项异常")
        return if (parts.isEmpty()) "备份包内无有效媒体" else parts.joinToString("，")
    }
}

class VaultBackupEngine(
    private val context: Context,
    private val repository: VaultRepository
) {
    private val appContext = context.applicationContext
    private val dao = repository.dao
    private val storage = repository.storage
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _progress = MutableStateFlow<ImportProgress?>(null)
    val progress: StateFlow<ImportProgress?> = _progress.asStateFlow()

    /**
     * 将完整媒体库（物理文件 + 多级文件夹层级 + 标签 + 收藏 + 隐藏设置）单遍流式写入输出流（本地/U盘或局域网下载直出）。
     */
    suspend fun writeFullBackupToStream(
        rawOut: OutputStream,
        reportUiProgress: Boolean = true
    ): Int = withContext(Dispatchers.IO) {
        val folders = dao.getAllFoldersOnce()
        val tags = dao.getAllTagsOnce()
        val mediaWithTags = dao.getAllActiveMediaWithTagsOnce()

        val validEntries = mediaWithTags.filter { entry ->
            storage.resolveMediaFile(entry.item.vaultRelativePath).exists()
        }

        val manifest = VaultBackupManifest(
            version = 1,
            createdAt = System.currentTimeMillis(),
            folders = folders.map { f ->
                BackupFolderRecord(
                    id = f.id,
                    parentId = f.parentId,
                    name = f.name,
                    hideFromTimeline = f.hideFromTimeline
                )
            },
            tags = tags.map { it.name },
            items = validEntries.map { entry ->
                BackupMediaRecord(
                    archivePath = "media/${entry.item.vaultRelativePath}",
                    displayName = entry.item.displayName,
                    mimeType = entry.item.mimeType,
                    isVideo = entry.item.isVideo,
                    contentHash = entry.item.contentHash,
                    capturedAt = entry.item.capturedAt,
                    importedAt = entry.item.importedAt,
                    lastPositionMs = entry.item.lastPositionMs,
                    isFavorite = entry.item.isFavorite,
                    folderId = entry.item.folderId,
                    tags = entry.tags.map { it.name }
                )
            }
        )

        var writtenCount = 0
        try {
            ZipOutputStream(BufferedOutputStream(rawOut, 128 * 1024)).use { zos ->
                // 视频与图片本身已是高压缩格式，使用无二次压缩级别可提升数十倍打包速度且不占额外缓存空间
                zos.setLevel(Deflater.NO_COMPRESSION)

                val manifestBytes = json.encodeToString(manifest).toByteArray(Charsets.UTF_8)
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write(manifestBytes)
                zos.closeEntry()

                validEntries.forEachIndexed { index, entry ->
                    if (reportUiProgress) {
                        _progress.value = ImportProgress(
                            title = "正在生成完整备份",
                            currentName = entry.item.displayName,
                            processedCount = index,
                            totalCount = validEntries.size,
                            importedCount = writtenCount,
                            skippedDuplicates = 0
                        )
                    }
                    val srcFile = storage.resolveMediaFile(entry.item.vaultRelativePath)
                    if (!srcFile.exists()) return@forEachIndexed

                    zos.putNextEntry(ZipEntry("media/${entry.item.vaultRelativePath}"))
                    srcFile.inputStream().use { fis ->
                        fis.copyTo(zos, 128 * 1024)
                    }
                    zos.closeEntry()
                    writtenCount++
                }
                zos.finish()
            }
        } finally {
            if (reportUiProgress) {
                _progress.value = null
            }
        }
        writtenCount
    }

    suspend fun exportFullBackupToUri(destUri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val out = appContext.contentResolver.openOutputStream(destUri)
                ?: throw IllegalStateException("无法写入目标文件")
            out.use { stream ->
                writeFullBackupToStream(stream, reportUiProgress = true)
            }
        }
    }

    /**
     * 从完整备份包恢复媒体文件、多级文件夹结构、标签与收藏标记。
     */
    suspend fun restoreFullBackupFromUri(sourceUri: Uri): Result<RestoreSummary> =
        withContext(Dispatchers.IO) {
            runCatching {
                _progress.value = ImportProgress(
                    title = "正在读取备份清单",
                    currentName = "",
                    processedCount = 0,
                    totalCount = 0,
                    importedCount = 0,
                    skippedDuplicates = 0
                )

                // 第一遍：读取首项 manifest.json
                val manifest: VaultBackupManifest = appContext.contentResolver.openInputStream(sourceUri)
                    ?.use { rawIn ->
                        readManifestFromZip(rawIn)
                    } ?: throw IllegalArgumentException("无法读取备份包清单")

                // 重建多级文件夹树（按父子依赖顺序）
                val oldToNewFolderId = rebuildFolderHierarchy(manifest.folders)

                // 预创建全部标签
                manifest.tags.forEach { repository.createOrGetTag(it) }

                val recordByPath = manifest.items.associateBy { it.archivePath }
                var restored = 0
                var merged = 0
                var failed = 0
                var index = 0

                try {
                    // 第二遍：流式读取每个媒体条目直写私有目录，零中间解压包占用
                    val input = appContext.contentResolver.openInputStream(sourceUri)
                        ?: throw IllegalStateException("无法打开备份文件")
                    ZipInputStream(BufferedInputStream(input, 128 * 1024)).use { zis ->
                        while (true) {
                            val entry = zis.nextEntry ?: break
                            if (entry.isDirectory || entry.name == "manifest.json") {
                                zis.closeEntry()
                                continue
                            }

                            val meta = recordByPath[entry.name]
                            if (meta == null) {
                                zis.closeEntry()
                                continue
                            }

                            _progress.value = ImportProgress(
                                title = "正在恢复备份",
                                currentName = meta.displayName,
                                processedCount = index++,
                                totalCount = manifest.items.size,
                                importedCount = restored,
                                skippedDuplicates = merged
                            )

                            val targetFolderId = meta.folderId?.let { oldToNewFolderId[it] }
                            val entryView = NonClosingInputStream(zis)

                            val itemResult = runCatching {
                                val streamRes = storage.writeStreamWithHash(entryView)
                                val existing = dao.findActiveByHash(streamRes.sha256Hex)
                                if (existing != null && storage.resolveMediaFile(existing.vaultRelativePath).exists()) {
                                    runCatching { streamRes.tempFile.delete() }
                                    // 合并收藏状态、目录（若原先未归档）与标签
                                    if (meta.isFavorite && !existing.isFavorite) {
                                        dao.setFavorite(listOf(existing.id), true)
                                    }
                                    if (existing.folderId == null && targetFolderId != null) {
                                        dao.moveMediaToFolder(listOf(existing.id), targetFolderId)
                                    }
                                    meta.tags.forEach { tagName ->
                                        repository.addTagToMedia(listOf(existing.id), tagName)
                                    }
                                    false
                                } else {
                                    val vaultRel = storage.commitTempFileToVault(
                                        tempFile = streamRes.tempFile,
                                        originalName = meta.displayName,
                                        mimeType = meta.mimeType
                                    )
                                    val committed = storage.resolveMediaFile(vaultRel)
                                    val extracted = storage.extractMetadataAndGenerateThumb(
                                        mediaFile = committed,
                                        vaultRelativePath = vaultRel,
                                        isVideo = meta.isVideo
                                    )
                                    val newId = dao.insertMedia(
                                        MediaItemEntity(
                                            folderId = targetFolderId,
                                            displayName = meta.displayName,
                                            vaultRelativePath = vaultRel,
                                            thumbRelativePath = extracted.thumbRelativePath,
                                            mimeType = meta.mimeType,
                                            isVideo = meta.isVideo,
                                            sizeBytes = streamRes.sizeBytes,
                                            contentHash = streamRes.sha256Hex,
                                            width = extracted.width,
                                            height = extracted.height,
                                            durationMs = extracted.durationMs,
                                            lastPositionMs = meta.lastPositionMs,
                                            isFavorite = meta.isFavorite,
                                            isTrashed = false,
                                            trashedAt = null,
                                            capturedAt = meta.capturedAt,
                                            importedAt = meta.importedAt
                                        )
                                    )
                                    meta.tags.forEach { tagName ->
                                        repository.addTagToMedia(listOf(newId), tagName)
                                    }
                                    true
                                }
                            }

                            itemResult.fold(
                                onSuccess = { isNew -> if (isNew) restored++ else merged++ },
                                onFailure = { failed++ }
                            )
                            zis.closeEntry()
                        }
                    }
                } finally {
                    _progress.value = null
                }

                RestoreSummary(
                    restoredCount = restored,
                    mergedExistingCount = merged,
                    failedCount = failed
                )
            }.also {
                _progress.value = null
            }
        }

    private fun readManifestFromZip(rawIn: InputStream): VaultBackupManifest? {
        ZipInputStream(BufferedInputStream(rawIn, 64 * 1024)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.name == "manifest.json") {
                    val content = zis.readBytes().toString(Charsets.UTF_8)
                    return json.decodeFromString<VaultBackupManifest>(content)
                }
                zis.closeEntry()
            }
        }
        return null
    }

    private suspend fun rebuildFolderHierarchy(records: List<BackupFolderRecord>): Map<Long, Long> {
        if (records.isEmpty()) return emptyMap()
        val mapping = HashMap<Long, Long>()
        val remaining = records.toMutableList()

        var progressMade = true
        while (remaining.isNotEmpty() && progressMade) {
            progressMade = false
            val iterator = remaining.iterator()
            while (iterator.hasNext()) {
                val rec = iterator.next()
                val resolvedParent: Long? = when {
                    rec.parentId == null -> null
                    mapping.containsKey(rec.parentId) -> mapping[rec.parentId]
                    records.none { it.id == rec.parentId } -> null
                    else -> continue
                }

                val existing = dao.findChildFolderByName(resolvedParent, rec.name)
                val newId = if (existing != null) {
                    if (rec.hideFromTimeline && !existing.hideFromTimeline) {
                        dao.setFolderHideFromTimeline(existing.id, true)
                    }
                    existing.id
                } else {
                    dao.insertFolder(
                        FolderEntity(
                            parentId = resolvedParent,
                            name = rec.name,
                            hideFromTimeline = rec.hideFromTimeline
                        )
                    )
                }
                mapping[rec.id] = newId
                iterator.remove()
                progressMade = true
            }
        }
        return mapping
    }

    private class NonClosingInputStream(private val delegate: InputStream) : InputStream() {
        override fun read(): Int = delegate.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = delegate.read(b, off, len)
        override fun close() {
            // 保持外层 ZipInputStream 开启以继续读取后续条目
        }
    }
}
