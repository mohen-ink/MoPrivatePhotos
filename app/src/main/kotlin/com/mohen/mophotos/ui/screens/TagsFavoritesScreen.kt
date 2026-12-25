package com.mohen.mophotos.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mohen.mophotos.data.VaultRepository
import com.mohen.mophotos.data.db.MediaItemWithTags
import com.mohen.mophotos.data.db.TagWithCount
import com.mohen.mophotos.data.prefs.MediaFilter
import com.mohen.mophotos.data.prefs.UserSettings
import com.mohen.mophotos.data.storage.VaultStorageManager
import com.mohen.mophotos.ui.components.BatchSelectionTopBar
import com.mohen.mophotos.ui.components.PinchableMediaGrid

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TagsFavoritesScreen(
    allMedia: List<MediaItemWithTags>,
    tags: List<TagWithCount>,
    settings: UserSettings,
    storage: VaultStorageManager,
    selectedIds: Set<Long>,
    onToggleSelect: (Long) -> Unit,
    onSelectAll: (List<Long>) -> Unit,
    onClearSelection: () -> Unit,
    onCreateTag: (String) -> Unit,
    onDeleteTag: (Long) -> Unit,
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
    var filterFavoritesOnly by remember { mutableStateOf(true) }
    var selectedTagIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var showCreateTagDialog by remember { mutableStateOf(false) }
    var newTagName by remember { mutableStateOf("") }
    var tagToDelete by remember { mutableStateOf<TagWithCount?>(null) }

    val favoriteCount = remember(allMedia) { allMedia.count { it.item.isFavorite } }

    val filteredItems = remember(
        allMedia,
        filterFavoritesOnly,
        selectedTagIds,
        settings.sortField,
        settings.sortAscending
    ) {
        val base = allMedia.filter { entry ->
            val favMatch = if (filterFavoritesOnly) entry.item.isFavorite else true
            val tagsMatch = if (selectedTagIds.isEmpty()) {
                true
            } else {
                val itemTagIds = entry.tags.map { it.id }.toSet()
                selectedTagIds.all { it in itemTagIds }
            }
            if (!filterFavoritesOnly && selectedTagIds.isEmpty()) {
                entry.tags.isNotEmpty() || entry.item.isFavorite
            } else {
                favMatch && tagsMatch
            }
        }
        VaultRepository.filterAndSort(
            items = base,
            filter = MediaFilter.ALL,
            sortField = settings.sortField,
            ascending = settings.sortAscending
        )
    }

    val videoItems = remember(filteredItems) { filteredItems.filter { it.item.isVideo } }
    val imageItems = remember(filteredItems) { filteredItems.filter { !it.item.isVideo } }

    BackHandler(enabled = selectedIds.isNotEmpty()) {
        onClearSelection()
    }

    Scaffold(
        topBar = {
            if (selectedIds.isNotEmpty()) {
                BatchSelectionTopBar(
                    selectedCount = selectedIds.size,
                    onClearSelection = onClearSelection,
                    onSelectAll = { onSelectAll(filteredItems.map { it.item.id }) },
                    onFavoriteSelected = onBatchFavorite,
                    onTagSelected = onBatchTag,
                    onMoveSelected = onBatchMove,
                    onExportSelected = onBatchExport,
                    onTrashSelected = onBatchTrash
                )
            } else {
                TopAppBar(
                    title = { Text("收藏与标签") },
                    actions = {
                        if (videoItems.isNotEmpty()) {
                            IconButton(onClick = { onPlayVideosInList(videoItems, true) }) {
                                Icon(Icons.Outlined.Shuffle, contentDescription = "随机播放")
                            }
                            IconButton(onClick = { onPlayVideosInList(videoItems, false) }) {
                                Icon(Icons.Outlined.PlayCircleOutline, contentDescription = "连播")
                            }
                        }
                        if (imageItems.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    onOpenMedia(imageItems.first(), imageItems, true)
                                }
                            ) {
                                Icon(Icons.Outlined.Slideshow, contentDescription = "幻灯片")
                            }
                        }
                        IconButton(onClick = {
                            newTagName = ""
                            showCreateTagDialog = true
                        }) {
                            Icon(Icons.Outlined.Add, contentDescription = "新建标签")
                        }
                        IconButton(onClick = onOpenSortSheet) {
                            Icon(Icons.AutoMirrored.Outlined.Sort, contentDescription = "排序")
                        }
                    }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                FilterChip(
                    selected = filterFavoritesOnly,
                    onClick = { filterFavoritesOnly = !filterFavoritesOnly },
                    leadingIcon = {
                        Icon(
                            imageVector = if (filterFavoritesOnly) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = null,
                            tint = if (filterFavoritesOnly) Color(0xFFFF4D6D) else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text("收藏 ($favoriteCount)") }
                )

                tags.forEach { tag ->
                    val selected = tag.id in selectedTagIds
                    FilterChip(
                        selected = selected,
                        onClick = {
                            selectedTagIds = if (selected) {
                                selectedTagIds - tag.id
                            } else {
                                if (filterFavoritesOnly && selectedTagIds.isEmpty()) {
                                    filterFavoritesOnly = false
                                }
                                selectedTagIds + tag.id
                            }
                        },
                        trailingIcon = if (selected) {
                            {
                                IconButton(
                                    onClick = { tagToDelete = tag },
                                    modifier = Modifier.size(18.dp)
                                ) {
                                    Icon(
                                        Icons.Outlined.DeleteOutline,
                                        contentDescription = "删除标签",
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        } else null,
                        label = { Text("#${tag.name} (${tag.mediaCount})") }
                    )
                }
            }

            if (filteredItems.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.Label,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(56.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = if (filterFavoritesOnly && selectedTagIds.isEmpty()) "还没有收藏的内容" else "当前筛选下暂无媒体",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                PinchableMediaGrid(
                    items = filteredItems,
                    columns = settings.gridColumns,
                    onColumnsChange = onColumnsChange,
                    storage = storage,
                    selectedIds = selectedIds,
                    contentPadding = PaddingValues(2.dp),
                    onItemClick = { tapped ->
                        if (selectedIds.isNotEmpty()) {
                            onToggleSelect(tapped.item.id)
                        } else {
                            onOpenMedia(tapped, filteredItems, false)
                        }
                    },
                    onItemLongClick = { tapped ->
                        onToggleSelect(tapped.item.id)
                    }
                )
            }
        }
    }

    if (showCreateTagDialog) {
        AlertDialog(
            onDismissRequest = { showCreateTagDialog = false },
            title = { Text("新建标签") },
            text = {
                OutlinedTextField(
                    value = newTagName,
                    onValueChange = { newTagName = it },
                    placeholder = { Text("标签名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val clean = newTagName.trim()
                        if (clean.isNotEmpty()) {
                            onCreateTag(clean)
                            showCreateTagDialog = false
                        }
                    }
                ) {
                    Text("创建")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateTagDialog = false }) {
                    Text("取消")
                }
            }
        )
    }

    tagToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { tagToDelete = null },
            title = { Text("删除标签“#${target.name}”？") },
            text = { Text("仅移除该标签标记，不会删除任何视频或图片。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        selectedTagIds = selectedTagIds - target.id
                        onDeleteTag(target.id)
                        tagToDelete = null
                    }
                ) {
                    Text("删除标签", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { tagToDelete = null }) {
                    Text("取消")
                }
            }
        )
    }
}
