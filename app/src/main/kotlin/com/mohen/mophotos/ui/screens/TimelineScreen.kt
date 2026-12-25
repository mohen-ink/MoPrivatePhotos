package com.mohen.mophotos.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mohen.mophotos.data.VaultRepository
import com.mohen.mophotos.data.db.MediaItemWithTags
import com.mohen.mophotos.data.prefs.MediaFilter
import com.mohen.mophotos.data.prefs.UserSettings
import com.mohen.mophotos.data.storage.VaultStorageManager
import com.mohen.mophotos.ui.components.BatchSelectionTopBar
import com.mohen.mophotos.ui.components.PinchableMediaGrid

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(
    timelineItems: List<MediaItemWithTags>,
    settings: UserSettings,
    storage: VaultStorageManager,
    selectedIds: Set<Long>,
    onToggleSelect: (Long) -> Unit,
    onSelectAll: (List<Long>) -> Unit,
    onClearSelection: () -> Unit,
    onOpenImportSheet: () -> Unit,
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
    var mediaFilter by remember { mutableStateOf(MediaFilter.ALL) }
    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    val displayedItems = remember(
        timelineItems,
        mediaFilter,
        settings.sortField,
        settings.sortAscending,
        searchQuery
    ) {
        VaultRepository.filterAndSort(
            items = timelineItems,
            filter = mediaFilter,
            sortField = settings.sortField,
            ascending = settings.sortAscending,
            searchQuery = searchQuery
        )
    }

    val videoItems = remember(displayedItems) { displayedItems.filter { it.item.isVideo } }
    val imageItems = remember(displayedItems) { displayedItems.filter { !it.item.isVideo } }

    BackHandler(enabled = selectedIds.isNotEmpty() || searchExpanded) {
        if (selectedIds.isNotEmpty()) {
            onClearSelection()
        } else {
            searchExpanded = false
            searchQuery = ""
        }
    }

    Scaffold(
        topBar = {
            if (selectedIds.isNotEmpty()) {
                BatchSelectionTopBar(
                    selectedCount = selectedIds.size,
                    onClearSelection = onClearSelection,
                    onSelectAll = { onSelectAll(displayedItems.map { it.item.id }) },
                    onFavoriteSelected = onBatchFavorite,
                    onTagSelected = onBatchTag,
                    onMoveSelected = onBatchMove,
                    onExportSelected = onBatchExport,
                    onTrashSelected = onBatchTrash
                )
            } else {
                TopAppBar(
                    title = { Text("MoPhotos") },
                    actions = {
                        if (videoItems.isNotEmpty()) {
                            IconButton(onClick = { onPlayVideosInList(videoItems, true) }) {
                                Icon(Icons.Outlined.Shuffle, contentDescription = "随机播放视频")
                            }
                            IconButton(onClick = { onPlayVideosInList(videoItems, false) }) {
                                Icon(Icons.Outlined.PlayCircleOutline, contentDescription = "连播视频")
                            }
                        } else if (imageItems.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    onOpenMedia(imageItems.first(), imageItems, true)
                                }
                            ) {
                                Icon(Icons.Outlined.Slideshow, contentDescription = "幻灯片播放")
                            }
                        }
                        IconButton(onClick = {
                            searchExpanded = !searchExpanded
                            if (!searchExpanded) searchQuery = ""
                        }) {
                            Icon(Icons.Outlined.Search, contentDescription = "搜索")
                        }
                        IconButton(onClick = onOpenSortSheet) {
                            Icon(Icons.AutoMirrored.Outlined.Sort, contentDescription = "排序与视图")
                        }
                    }
                )
            }
        },
        floatingActionButton = {
            if (selectedIds.isEmpty()) {
                FloatingActionButton(onClick = onOpenImportSheet) {
                    Icon(Icons.Outlined.Add, contentDescription = "导入")
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (searchExpanded) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜索文件名或标签") },
                    singleLine = true,
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Outlined.Close, contentDescription = "清除")
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }

            // 全部 / 视频 / 图片 筛选条
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                MediaFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = mediaFilter == filter,
                        onClick = { mediaFilter = filter },
                        label = { Text(filter.label) }
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                if (displayedItems.isNotEmpty()) {
                    Text(
                        text = "${displayedItems.size} 项",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (displayedItems.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Outlined.PhotoLibrary,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(56.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = if (searchQuery.isNotBlank()) "没有匹配的内容" else "还没有导入图片或视频",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (searchQuery.isBlank() && mediaFilter == MediaFilter.ALL) {
                            Spacer(modifier = Modifier.height(16.dp))
                            Button(onClick = onOpenImportSheet) {
                                Icon(Icons.Outlined.Add, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("导入媒体")
                            }
                        }
                    }
                }
            } else {
                PinchableMediaGrid(
                    items = displayedItems,
                    columns = settings.gridColumns,
                    onColumnsChange = onColumnsChange,
                    storage = storage,
                    selectedIds = selectedIds,
                    contentPadding = PaddingValues(start = 2.dp, end = 2.dp, top = 2.dp, bottom = 88.dp),
                    onItemClick = { tapped ->
                        if (selectedIds.isNotEmpty()) {
                            onToggleSelect(tapped.item.id)
                        } else {
                            onOpenMedia(tapped, displayedItems, false)
                        }
                    },
                    onItemLongClick = { tapped ->
                        onToggleSelect(tapped.item.id)
                    }
                )
            }
        }
    }
}
