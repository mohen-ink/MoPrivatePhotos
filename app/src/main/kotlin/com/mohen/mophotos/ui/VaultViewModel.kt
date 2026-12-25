package com.mohen.mophotos.ui

import android.app.Application
import android.content.IntentSender
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mohen.mophotos.MoPhotosApp
import com.mohen.mophotos.data.db.FolderEntity
import com.mohen.mophotos.data.db.MediaItemWithTags
import com.mohen.mophotos.data.db.TagWithCount
import com.mohen.mophotos.data.prefs.SortField
import com.mohen.mophotos.data.prefs.UserSettings
import com.mohen.mophotos.data.prefs.VideoPlayMode
import com.mohen.mophotos.domain.ImportProgress
import com.mohen.mophotos.domain.VaultBackupEngine
import com.mohen.mophotos.domain.VaultImportExportEngine
import com.mohen.mophotos.lan.LanServerStatus
import com.mohen.mophotos.lan.LanTransferServer
import com.mohen.mophotos.update.AppUpdateManager
import com.mohen.mophotos.update.UpdateUiState
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class MainTab(val label: String) {
    TIMELINE("全部"),
    FOLDERS("文件夹"),
    TAGS("收藏与标签"),
    MORE("更多")
}

sealed interface OverlayRoute {
    data object None : OverlayRoute
    data object RecycleBin : OverlayRoute
    data object LanTransfer : OverlayRoute
    data class VideoViewer(
        val initialMediaId: Long,
        val orderedIds: List<Long>
    ) : OverlayRoute

    data class ImageViewer(
        val initialMediaId: Long,
        val orderedIds: List<Long>,
        val startSlideshow: Boolean
    ) : OverlayRoute
}

class VaultViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MoPhotosApp
    val repository = app.repository
    val storage = app.storageManager
    val preferences = app.preferences

    val importExportEngine = VaultImportExportEngine(app, repository)
    val backupEngine = VaultBackupEngine(app, repository)
    val lanServer = LanTransferServer(app, repository, importExportEngine, backupEngine)
    val updateManager = AppUpdateManager(app, viewModelScope)

    val loadedSettingsState: StateFlow<UserSettings?> = preferences.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val settingsState: StateFlow<UserSettings> = loadedSettingsState
        .map { it ?: UserSettings() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, UserSettings())

    val timelineMediaState: StateFlow<List<MediaItemWithTags>> = repository.timelineMediaFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val allActiveMediaState: StateFlow<List<MediaItemWithTags>> = repository.allActiveMediaFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val allFoldersState: StateFlow<List<FolderEntity>> = repository.allFoldersFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val trashedMediaState: StateFlow<List<MediaItemWithTags>> = repository.trashedMediaFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val tagsState: StateFlow<List<TagWithCount>> = repository.tagsWithCountsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val activeProgressState: StateFlow<ImportProgress?> = combine(
        importExportEngine.progress,
        backupEngine.progress
    ) { imp, bak -> imp ?: bak }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val lanStatusState: StateFlow<LanServerStatus> = lanServer.status
    val updateState: StateFlow<UpdateUiState> = updateManager.state
    val updateInstallEventFlow = updateManager.installEventFlow
    private var handledPostUpdateCheck = false

    private val _currentTab = MutableStateFlow(MainTab.TIMELINE)
    val currentTab: StateFlow<MainTab> = _currentTab.asStateFlow()

    private val _currentFolderId = MutableStateFlow<Long?>(null)
    val currentFolderId: StateFlow<Long?> = _currentFolderId.asStateFlow()

    private val _selectedIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedIds: StateFlow<Set<Long>> = _selectedIds.asStateFlow()

    private val _overlayRoute = MutableStateFlow<OverlayRoute>(OverlayRoute.None)
    val overlayRoute: StateFlow<OverlayRoute> = _overlayRoute.asStateFlow()

    private val _pendingSharedUris = MutableStateFlow<List<Uri>>(emptyList())

    private val _toastChannel = Channel<String>(Channel.BUFFERED)
    val toastFlow = _toastChannel.receiveAsFlow()

    private val _deleteSourceSenderChannel = Channel<IntentSender>(Channel.BUFFERED)
    val deleteSourceSenderFlow = _deleteSourceSenderChannel.receiveAsFlow()

    fun showMessage(msg: String) {
        if (msg.isNotBlank()) {
            _toastChannel.trySend(msg)
        }
    }

    fun selectTab(tab: MainTab) {
        if (_currentTab.value != tab) {
            _selectedIds.value = emptySet()
            _currentTab.value = tab
        }
    }

    fun navigateFolder(folderId: Long?) {
        _selectedIds.value = emptySet()
        _currentFolderId.value = folderId
    }

    fun toggleSelectItem(id: Long) {
        val current = _selectedIds.value
        _selectedIds.value = if (id in current) current - id else current + id
    }

    fun selectAllItems(ids: List<Long>) {
        _selectedIds.value = ids.toSet()
    }

    fun clearSelection() {
        _selectedIds.value = emptySet()
    }

    fun openOverlay(route: OverlayRoute) {
        _overlayRoute.value = route
    }

    fun closeOverlay() {
        _overlayRoute.value = OverlayRoute.None
    }

    fun openMediaViewer(
        tapped: MediaItemWithTags,
        contextList: List<MediaItemWithTags>,
        startSlideshow: Boolean
    ) {
        if (tapped.item.isVideo) {
            val videoIds = contextList.filter { it.item.isVideo }.map { it.item.id }
            _overlayRoute.value = OverlayRoute.VideoViewer(
                initialMediaId = tapped.item.id,
                orderedIds = videoIds.ifEmpty { listOf(tapped.item.id) }
            )
        } else {
            val imageIds = contextList.filter { !it.item.isVideo }.map { it.item.id }
            _overlayRoute.value = OverlayRoute.ImageViewer(
                initialMediaId = tapped.item.id,
                orderedIds = imageIds.ifEmpty { listOf(tapped.item.id) },
                startSlideshow = startSlideshow
            )
        }
    }

    fun playVideoList(videoEntries: List<MediaItemWithTags>, shuffleStart: Boolean) {
        val onlyVideos = videoEntries.filter { it.item.isVideo }
        if (onlyVideos.isEmpty()) return
        viewModelScope.launch {
            if (shuffleStart) {
                preferences.setVideoPlayMode(VideoPlayMode.SHUFFLE)
            } else if (settingsState.value.videoPlayMode == VideoPlayMode.SHUFFLE) {
                preferences.setVideoPlayMode(VideoPlayMode.LIST_LOOP)
            }
            val startEntry = if (shuffleStart) onlyVideos.random() else onlyVideos.first()
            _overlayRoute.value = OverlayRoute.VideoViewer(
                initialMediaId = startEntry.item.id,
                orderedIds = onlyVideos.map { it.item.id }
            )
        }
    }

    // ---------- 导入与分享处理 ----------

    fun importPickedUris(uris: List<Uri>, targetFolderId: Long?) {
        if (uris.isEmpty()) return
        val cleanup = settingsState.value.deleteSourceAfterImport
        viewModelScope.launch {
            val summary = importExportEngine.importUris(
                uris = uris,
                targetFolderId = targetFolderId,
                requestSourceCleanup = cleanup
            )
            showMessage(summary.toUserMessage())
            summary.pendingDeleteIntentSender?.let { sender ->
                _deleteSourceSenderChannel.trySend(sender)
            }
        }
    }

    fun importFolderTree(treeUri: Uri, baseFolderId: Long?) {
        val cleanup = settingsState.value.deleteSourceAfterImport
        viewModelScope.launch {
            val summary = importExportEngine.importFolderTree(
                treeUri = treeUri,
                baseParentFolderId = baseFolderId,
                requestSourceCleanup = cleanup
            )
            showMessage(summary.toUserMessage())
            summary.pendingDeleteIntentSender?.let { sender ->
                _deleteSourceSenderChannel.trySend(sender)
            }
        }
    }

    fun enqueueSharedUris(uris: List<Uri>) {
        if (uris.isNotEmpty()) {
            _pendingSharedUris.value = _pendingSharedUris.value + uris
        }
    }

    fun consumePendingSharedUrisIfUnlocked(isLocked: Boolean) {
        if (isLocked) return
        val pending = _pendingSharedUris.value
        if (pending.isEmpty()) return
        _pendingSharedUris.value = emptyList()
        viewModelScope.launch {
            val summary = importExportEngine.importUris(
                uris = pending,
                targetFolderId = null,
                requestSourceCleanup = false
            )
            showMessage(summary.toUserMessage())
        }
    }

    // ---------- 目录、标签、收藏、回收站 ----------

    fun createFolder(parentId: Long?, name: String) {
        viewModelScope.launch {
            repository.createFolder(parentId, name).onFailure { err ->
                showMessage(err.message ?: "新建失败")
            }
        }
    }

    fun renameFolder(folderId: Long, newName: String) {
        viewModelScope.launch {
            repository.renameFolder(folderId, newName).onFailure { err ->
                showMessage(err.message ?: "重命名失败")
            }
        }
    }

    fun setFolderHideFromTimeline(folderId: Long, hide: Boolean) {
        viewModelScope.launch {
            repository.setFolderHideFromTimeline(folderId, hide)
            showMessage(if (hide) "已设为仅在文件夹内显示" else "已恢复在“全部”中显示")
        }
    }

    fun deleteFolder(folderId: Long) {
        viewModelScope.launch {
            repository.trashMediaAndDeleteFolder(folderId)
            showMessage("已移入回收站")
        }
    }

    fun toggleSingleFavorite(mediaId: Long, current: Boolean) {
        viewModelScope.launch {
            repository.toggleFavorite(mediaId, current)
        }
    }

    fun toggleBatchFavorite(ids: List<Long>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val map = allActiveMediaState.value.associateBy { it.item.id }
            val allFav = ids.all { map[it]?.item?.isFavorite == true }
            repository.setFavoriteBatch(ids, !allFav)
            clearSelection()
            showMessage(if (!allFav) "已添加收藏" else "已取消收藏")
        }
    }

    fun moveItemsToFolder(ids: List<Long>, targetFolderId: Long?) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            repository.moveMediaToFolder(ids, targetFolderId)
            clearSelection()
            showMessage("已移动 ${ids.size} 项")
        }
    }

    fun moveItemsToTrash(ids: List<Long>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            repository.moveToTrash(ids)
            clearSelection()
            showMessage("已移入回收站")
        }
    }

    fun restoreItemsFromTrash(ids: List<Long>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            repository.restoreFromTrash(ids)
            showMessage("已恢复 ${ids.size} 项")
        }
    }

    fun permanentlyDeleteItems(ids: List<Long>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            repository.permanentlyDelete(ids)
            showMessage("已彻底删除 ${ids.size} 项")
        }
    }

    fun emptyRecycleBin() {
        viewModelScope.launch {
            val count = repository.emptyTrash()
            if (count > 0) showMessage("已清空回收站")
        }
    }

    fun createTag(name: String) {
        viewModelScope.launch {
            repository.createOrGetTag(name)
        }
    }

    fun deleteTag(tagId: Long) {
        viewModelScope.launch {
            repository.deleteTag(tagId)
        }
    }

    fun addTagByNameToMedia(mediaIds: List<Long>, tagName: String) {
        viewModelScope.launch {
            repository.addTagToMedia(mediaIds, tagName)
        }
    }

    fun setTagForMedia(mediaIds: List<Long>, tagId: Long, attach: Boolean) {
        viewModelScope.launch {
            if (attach) {
                repository.assignTagsToMedia(mediaIds, setOf(tagId))
            } else {
                repository.removeTagFromMedia(mediaIds, tagId)
            }
        }
    }

    fun saveVideoPosition(mediaId: Long, positionMs: Long) {
        viewModelScope.launch {
            repository.updatePlaybackPosition(mediaId, positionMs)
        }
    }

    // ---------- 导出与完整备份恢复 ----------

    fun exportToGallery(mediaIds: List<Long>) {
        if (mediaIds.isEmpty()) return
        viewModelScope.launch {
            val count = importExportEngine.exportItemsToSystemGallery(mediaIds)
            clearSelection()
            showMessage(if (count > 0) "已导出 $count 项到系统相册" else "导出失败")
        }
    }

    fun exportToExternalTree(
        treeUri: Uri,
        mediaIds: List<Long>,
        folderIdForHierarchy: Long?
    ) {
        viewModelScope.launch {
            val count = importExportEngine.exportToExternalDirectory(
                treeUri = treeUri,
                mediaIds = mediaIds,
                rootFolderIdToPreserveHierarchy = folderIdForHierarchy
            )
            clearSelection()
            showMessage(if (count > 0) "已导出 $count 项到目标目录" else "无可导出的文件")
        }
    }

    fun createFullBackup(destUri: Uri) {
        viewModelScope.launch {
            backupEngine.exportFullBackupToUri(destUri)
                .onSuccess { count -> showMessage("备份完成，共打包 $count 项") }
                .onFailure { showMessage("备份失败") }
        }
    }

    fun restoreFullBackup(sourceUri: Uri) {
        viewModelScope.launch {
            backupEngine.restoreFullBackupFromUri(sourceUri)
                .onSuccess { summary -> showMessage(summary.toUserMessage()) }
                .onFailure { showMessage("备份包无法解析或已损坏") }
        }
    }

    // ---------- 局域网传输服务 ----------

    fun startLanServer() {
        lanServer.start().onFailure { err ->
            showMessage(err.message ?: "无法启动局域网服务")
        }
    }

    fun stopLanServer() {
        lanServer.stop()
    }

    // ---------- 应用内版本检查与覆盖更新 ----------

    fun onAppReadyAndUnlocked(loadedSettings: UserSettings) {
        if (!handledPostUpdateCheck) {
            handledPostUpdateCheck = true
            val currentTag = updateManager.currentTag
            val prevTag = loadedSettings.lastKnownAppVersion
            if (prevTag.isNotBlank() && prevTag != currentTag) {
                showMessage("已更新至 $currentTag")
            }
            if (prevTag != currentTag) {
                viewModelScope.launch {
                    preferences.setLastKnownAppVersion(currentTag)
                }
            }
        }
        updateManager.runSilentStartupCheckOnce()
    }

    fun checkForUpdatesManual() {
        updateManager.checkForUpdates(silent = false)
    }

    fun startAppUpdate() {
        updateManager.startDownloadAndInstall()
    }

    fun cancelAppUpdateDownload() {
        updateManager.cancelDownload()
    }

    fun onInstallPermissionActivityReturned() {
        updateManager.onUnknownSourcesPermissionResult()
    }

    // ---------- 偏好设置 ----------

    fun setBiometricLockEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setBiometricLockEnabled(enabled) }
    }

    fun enableCalculatorDisguise(pin: String) {
        viewModelScope.launch {
            preferences.setCalculatorDisguise(enabled = true, pin = pin)
            showMessage("已开启计算器伪装，返回桌面后生效")
        }
    }

    fun updateCalculatorPin(pin: String) {
        viewModelScope.launch {
            preferences.setCalculatorDisguise(enabled = true, pin = pin)
            showMessage("计算器解锁密码已更新")
        }
    }

    fun disableCalculatorDisguise() {
        viewModelScope.launch {
            preferences.setCalculatorDisguise(enabled = false)
            showMessage("已恢复 MoPhotos 图标，桌面即将刷新")
        }
    }

    fun setPreventScreenshot(enabled: Boolean) {
        viewModelScope.launch { preferences.setPreventScreenshot(enabled) }
    }

    fun setDeleteSourceAfterImport(enabled: Boolean) {
        viewModelScope.launch { preferences.setDeleteSourceAfterImport(enabled) }
    }

    fun setGridColumns(columns: Int) {
        viewModelScope.launch { preferences.setGridColumns(columns) }
    }

    fun setSort(field: SortField, ascending: Boolean) {
        viewModelScope.launch { preferences.setSort(field, ascending) }
    }

    fun setImageVerticalMode(vertical: Boolean) {
        viewModelScope.launch { preferences.setImageVerticalMode(vertical) }
    }

    fun setSlideshowConfig(intervalSec: Int, shuffle: Boolean) {
        viewModelScope.launch { preferences.setSlideshowConfig(intervalSec, shuffle) }
    }

    fun setVideoPlayMode(mode: VideoPlayMode) {
        viewModelScope.launch { preferences.setVideoPlayMode(mode) }
    }

    override fun onCleared() {
        lanServer.stop()
        super.onCleared()
    }
}
