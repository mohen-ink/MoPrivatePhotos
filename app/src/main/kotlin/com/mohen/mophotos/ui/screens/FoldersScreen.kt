package com.mohen.mophotos.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mohen.mophotos.data.VaultRepository
import com.mohen.mophotos.data.db.FolderEntity
import com.mohen.mophotos.data.db.MediaItemWithTags
import com.mohen.mophotos.data.prefs.MediaFilter
import com.mohen.mophotos.data.prefs.UserSettings
import com.mohen.mophotos.data.storage.VaultStorageManager
import com.mohen.mophotos.ui.components.BatchSelectionTopBar
import com.mohen.mophotos.ui.components.PinchableMediaGrid

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FoldersScreen(
    allFolders: List<FolderEntity>,
    allMedia: List<MediaItemWithTags>,
    currentFolderId: Long?,
    onNavigateFolder: (Long?) -> Unit,
    settings: UserSettings,
    storage: VaultStorageManager,
    selectedIds: Set<Long>,
    onToggleSelect: (Long) -> Unit,
    onSelectAll: (List<Long>) -> Unit,
    onClearSelection: () -> Unit,
    onCreateFolder: (Long?, String) -> Unit,
    onRenameFolder: (Long, String) -> Unit,
    onToggleFolderHideFromTimeline: (Long, Boolean) -> Unit,
    onExportFolder: (Long) -> Unit,
    onDeleteFolder: (Long) -> Unit,
    onOpenImportToCurrentFolder: () -> Unit,
    onOpenSortSheet: () -> Unit,
    onColumnsChange: (Int) -> Unit,
    onOpenMedia: (MediaItemWithTags, List<MediaItemWithTags>, Boolean) -> Unit,
    onPlayVideosInList: (List<MediaItemWithTags>, Boolean) -> Unit,
    onBatchFavorite: () -> Unit,
    onBatchTag: () -> Unit,
    onBatchMove: () -> Unit,
    onBatchExport: () -> Unit,
    onBatchTrash: () -> Unit
) {
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var renamingFolder by remember { mutableStateOf<FolderEntity?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var deletingFolder by remember { mutableStateOf<FolderEntity?>(null) }

    val folderMap = remember(allFolders) { allFolders.associateBy { it.id } }
    val breadcrumbs = remember(currentFolderId, allFolders) {
        val list = ArrayList<FolderEntity>()
        var cur = currentFolderId?.let { folderMap[it] }
        val seen = HashSet<Long>()
        while (cur != null && seen.add(cur.id)) {
            list.add(cur)
            cur = cur.parentId?.let { folderMap[it] }
        }
        list.asReversed()
    }

    val childFolders = remember(allFolders, currentFolderId) {
        allFolders.filter { it.parentId == currentFolderId }
    }

    // 计算每个子文件夹下（含深层子目录）的媒体总数和封面图
    val folderStats = remember(childFolders, allFolders, allMedia) {
        val byParent = allFolders.groupBy { it.parentId }
        val mediaByFolder = allMedia.groupBy { it.item.folderId }

        fun collectSubtree(rootId: Long): Pair<Int, MediaItemWithTags?> {
            var count = 0
            var cover: MediaItemWithTags? = null
            val stack = ArrayDeque<Long>()
            stack.add(rootId)
            val visited = HashSet<Long>()
            while (stack.isNotEmpty()) {
                val fid = stack.removeFirst()
                if (!visited.add(fid)) continue
                val list = mediaByFolder[fid].orEmpty()
                count += list.size
                if (cover == null && list.isNotEmpty()) {
                    cover = list.first()
                }
                byParent[fid]?.forEach { stack.addLast(it.id) }
            }
            return count to cover
        }

        childFolders.associate { it.id to collectSubtree(it.id) }
    }

    val directMedia = remember(
        allMedia,
        currentFolderId,
        settings.sortField,
        settings.sortAscending
    ) {
        val raw = allMedia.filter { it.item.folderId == currentFolderId }
        VaultRepository.filterAndSort(
            items = raw,
            filter = MediaFilter.ALL,
            sortField = settings.sortField,
            ascending = settings.sortAscending
        )
    }

    val currentVideos = remember(directMedia) { directMedia.filter { it.item.isVideo } }
    val currentImages = remember(directMedia) { directMedia.filter { !it.item.isVideo } }

    BackHandler(enabled = selectedIds.isNotEmpty() || currentFolderId != null) {
        if (selectedIds.isNotEmpty()) {
            onClearSelection()
        } else if (currentFolderId != null) {
            onNavigateFolder(folderMap[currentFolderId]?.parentId)
        }
    }

    Scaffold(
        topBar = {
            if (selectedIds.isNotEmpty()) {
                BatchSelectionTopBar(
                    selectedCount = selectedIds.size,
                    onClearSelection = onClearSelection,
                    onSelectAll = { onSelectAll(directMedia.map { it.item.id }) },
                    onFavoriteSelected = onBatchFavorite,
                    onTagSelected = onBatchTag,
                    onMoveSelected = onBatchMove,
                    onExportSelected = onBatchExport,
                    onTrashSelected = onBatchTrash
                )
            } else {
                TopAppBar(
                    navigationIcon = {
                        if (currentFolderId != null) {
                            IconButton(
                                onClick = {
                                    onNavigateFolder(folderMap[currentFolderId]?.parentId)
                                }
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回上一级")
                            }
                        }
                    },
                    title = {
                        Text(
                            text = breadcrumbs.lastOrNull()?.name ?: "文件夹",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    actions = {
                        if (currentVideos.isNotEmpty()) {
                            IconButton(onClick = { onPlayVideosInList(currentVideos, true) }) {
                                Icon(Icons.Outlined.Shuffle, contentDescription = "随机播放当前目录")
                            }
                            IconButton(onClick = { onPlayVideosInList(currentVideos, false) }) {
                                Icon(Icons.Outlined.PlayCircleOutline, contentDescription = "连播当前目录")
                            }
                        }
                        if (currentImages.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    onOpenMedia(currentImages.first(), currentImages, true)
                                }
                            ) {
                                Icon(Icons.Outlined.Slideshow, contentDescription = "幻灯片播放")
                            }
                        }
                        IconButton(onClick = {
                            newFolderName = ""
                            showCreateFolderDialog = true
                        }) {
                            Icon(Icons.Outlined.CreateNewFolder, contentDescription = "新建文件夹")
                        }
                        IconButton(onClick = onOpenSortSheet) {
                            Icon(Icons.AutoMirrored.Outlined.Sort, contentDescription = "排序")
                        }
                    }
                )
            }
        },
        floatingActionButton = {
            if (selectedIds.isEmpty()) {
                FloatingActionButton(onClick = onOpenImportToCurrentFolder) {
                    Icon(Icons.Outlined.Add, contentDescription = "导入到当前目录")
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // 面包屑路径条
            if (breadcrumbs.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "全部目录",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { onNavigateFolder(null) }
                    )
                    breadcrumbs.forEachIndexed { idx, crumb ->
                        Text(
                            text = " / ",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val isLast = idx == breadcrumbs.lastIndex
                        Text(
                            text = crumb.name,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (isLast) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                            modifier = if (!isLast) {
                                Modifier.clickable { onNavigateFolder(crumb.id) }
                            } else Modifier
                        )
                    }
                }
            }

            if (childFolders.isEmpty() && directMedia.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Outlined.Folder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(56.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = if (currentFolderId == null) "暂无文件夹或未分类媒体" else "此文件夹为空",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                val cols = settings.gridColumns.coerceIn(2, 5)
                PinchableMediaGrid(
                    items = directMedia,
                    columns = cols,
                    onColumnsChange = onColumnsChange,
                    storage = storage,
                    selectedIds = selectedIds,
                    contentPadding = PaddingValues(start = 2.dp, end = 2.dp, top = 4.dp, bottom = 88.dp),
                    onItemClick = { tapped ->
                        if (selectedIds.isNotEmpty()) {
                            onToggleSelect(tapped.item.id)
                        } else {
                            onOpenMedia(tapped, directMedia, false)
                        }
                    },
                    onItemLongClick = { tapped ->
                        onToggleSelect(tapped.item.id)
                    },
                    headerContent = {
                        if (childFolders.isNotEmpty()) {
                            items(
                                items = childFolders,
                                key = { "folder_${it.id}" },
                                span = { GridItemSpan(cols) }
                            ) { folder ->
                                val (count, cover) = folderStats[folder.id] ?: (0 to null)
                                FolderRowCard(
                                    folder = folder,
                                    itemCount = count,
                                    coverEntry = cover,
                                    storage = storage,
                                    onClick = { onNavigateFolder(folder.id) },
                                    onToggleHide = {
                                        onToggleFolderHideFromTimeline(folder.id, !folder.hideFromTimeline)
                                    },
                                    onRename = {
                                        renamingFolder = folder
                                        renameInput = folder.name
                                    },
                                    onExport = { onExportFolder(folder.id) },
                                    onDelete = { deletingFolder = folder }
                                )
                            }

                            if (directMedia.isNotEmpty()) {
                                item(span = { GridItemSpan(cols) }) {
                                    Text(
                                        text = if (currentFolderId == null) "未归档文件（${directMedia.size}）" else "文件（${directMedia.size}）",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                )
            }
        }
    }

    if (showCreateFolderDialog) {
        AlertDialog(
            onDismissRequest = { showCreateFolderDialog = false },
            title = { Text("新建文件夹") },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    placeholder = { Text("文件夹名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val clean = newFolderName.trim()
                        if (clean.isNotEmpty()) {
                            onCreateFolder(currentFolderId, clean)
                            showCreateFolderDialog = false
                        }
                    }
                ) {
                    Text("创建")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFolderDialog = false }) {
                    Text("取消")
                }
            }
        )
    }

    renamingFolder?.let { target ->
        AlertDialog(
            onDismissRequest = { renamingFolder = null },
            title = { Text("重命名文件夹") },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val clean = renameInput.trim()
                        if (clean.isNotEmpty()) {
                            onRenameFolder(target.id, clean)
                            renamingFolder = null
                        }
                    }
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingFolder = null }) {
                    Text("取消")
                }
            }
        )
    }

    deletingFolder?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingFolder = null },
            title = { Text("删除文件夹“${target.name}”？") },
            text = { Text("该文件夹内的所有图片和视频将移入回收站。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteFolder(target.id)
                        deletingFolder = null
                    }
                ) {
                    Text("移入回收站", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingFolder = null }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun FolderRowCard(
    folder: FolderEntity,
    itemCount: Int,
    coverEntry: MediaItemWithTags?,
    storage: VaultStorageManager,
    onClick: () -> Unit,
    onToggleHide: () -> Unit,
    onRename: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(10.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surface)
            ) {
                if (coverEntry != null) {
                    val coverFile = remember(coverEntry.item.thumbRelativePath, coverEntry.item.vaultRelativePath) {
                        storage.resolveThumbFile(coverEntry.item.thumbRelativePath)?.takeIf { it.exists() }
                            ?: storage.resolveMediaFile(coverEntry.item.vaultRelativePath)
                    }
                    AsyncImage(
                        model = coverFile,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Folder,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = folder.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (folder.hideFromTimeline) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Outlined.VisibilityOff,
                            contentDescription = "不在全部中显示",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                val subtitle = if (folder.hideFromTimeline) {
                    "$itemCount 项 · 仅目录内显示"
                } else {
                    "$itemCount 项"
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = "目录操作")
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(if (folder.hideFromTimeline) "恢复在“全部”中显示" else "不在“全部”中显示")
                        },
                        onClick = {
                            menuExpanded = false
                            onToggleHide()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("导出此文件夹") },
                        onClick = {
                            menuExpanded = false
                            onExport()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("重命名") },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("删除文件夹", color = MaterialTheme.colorScheme.error) },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}
