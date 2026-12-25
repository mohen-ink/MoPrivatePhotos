package com.mohen.mophotos.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.mohen.mophotos.data.db.FolderEntity
import com.mohen.mophotos.data.db.MediaItemWithTags
import com.mohen.mophotos.data.db.TagWithCount
import com.mohen.mophotos.data.prefs.SortField
import com.mohen.mophotos.data.storage.VaultStorageManager
import com.mohen.mophotos.domain.ImportProgress
import com.mohen.mophotos.util.Formatters

/**
 * 支持双指捏合切换网格列数（2~5 列）的媒体网格视图。
 */
@Composable
fun PinchableMediaGrid(
    items: List<MediaItemWithTags>,
    columns: Int,
    onColumnsChange: (Int) -> Unit,
    storage: VaultStorageManager,
    selectedIds: Set<Long>,
    onItemClick: (MediaItemWithTags) -> Unit,
    onItemLongClick: (MediaItemWithTags) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(2.dp),
    headerContent: (LazyGridScope.() -> Unit)? = null
) {
    val selectionMode = selectedIds.isNotEmpty()
    var zoomAccumulator by remember(columns) { mutableFloatStateOf(1f) }

    LazyVerticalGrid(
        columns = GridCells.Fixed(columns.coerceIn(2, 5)),
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier
            .fillMaxSize()
            .pointerInput(columns) {
                awaitEachGesture {
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.count { it.pressed } >= 2) {
                            val zoom = event.calculateZoom()
                            if (zoom != 1f) {
                                zoomAccumulator *= zoom
                                if (zoomAccumulator > 1.32f && columns > 2) {
                                    onColumnsChange(columns - 1)
                                    zoomAccumulator = 1f
                                } else if (zoomAccumulator < 0.74f && columns < 5) {
                                    onColumnsChange(columns + 1)
                                    zoomAccumulator = 1f
                                }
                                event.changes.forEach { it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                    zoomAccumulator = 1f
                }
            }
    ) {
        headerContent?.invoke(this)

        items(items, key = { it.item.id }) { entry ->
            val isSelected = entry.item.id in selectedIds
            MediaGridCell(
                entry = entry,
                storage = storage,
                selectionMode = selectionMode,
                isSelected = isSelected,
                showFileName = columns <= 2,
                onClick = { onItemClick(entry) },
                onLongClick = { onItemLongClick(entry) }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaGridCell(
    entry: MediaItemWithTags,
    storage: VaultStorageManager,
    selectionMode: Boolean,
    isSelected: Boolean,
    showFileName: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val item = entry.item
    val modelFile = remember(item.thumbRelativePath, item.vaultRelativePath) {
        storage.resolveThumbFile(item.thumbRelativePath)?.takeIf { it.exists() }
            ?: storage.resolveMediaFile(item.vaultRelativePath)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        AsyncImage(
            model = modelFile,
            contentDescription = item.displayName,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .padding(if (isSelected) 6.dp else 0.dp)
                .clip(RoundedCornerShape(if (isSelected) 8.dp else 0.dp))
        )

        // 视频时长与续播进度条，或 GIF 标识
        if (item.isVideo || item.mimeType == "image/gif" || showFileName) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f))
                        )
                    )
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (showFileName) {
                        Text(
                            text = item.displayName,
                            color = Color.White,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }

                    if (item.isVideo) {
                        Icon(
                            imageVector = Icons.Outlined.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                        Text(
                            text = Formatters.formatDuration(item.durationMs),
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    } else if (item.mimeType == "image/gif") {
                        Text(
                            text = "GIF",
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // 视频已观看断点续播细条
            if (item.isVideo && item.durationMs > 0L && item.lastPositionMs > 2_000L) {
                val progress = (item.lastPositionMs.toFloat() / item.durationMs.toFloat()).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .height(2.5.dp)
                        .align(Alignment.BottomStart)
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
        }

        // 左上角收藏小红心
        if (item.isFavorite && !selectionMode) {
            Icon(
                imageVector = Icons.Filled.Favorite,
                contentDescription = null,
                tint = Color(0xFFFF4D6D),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .size(16.dp)
            )
        }

        // 多选勾选框
        if (selectionMode) {
            Icon(
                imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.White,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(22.dp)
                    .background(
                        color = if (isSelected) Color.White else Color.Black.copy(alpha = 0.25f),
                        shape = CircleShape
                    )
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatchSelectionTopBar(
    selectedCount: Int,
    onClearSelection: () -> Unit,
    onSelectAll: () -> Unit,
    onFavoriteSelected: () -> Unit,
    onTagSelected: () -> Unit,
    onMoveSelected: () -> Unit,
    onExportSelected: () -> Unit,
    onTrashSelected: () -> Unit
) {
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onClearSelection) {
                Icon(Icons.Outlined.Close, contentDescription = "退出选择")
            }
        },
        title = { Text("已选 $selectedCount 项") },
        actions = {
            IconButton(onClick = onSelectAll) {
                Icon(Icons.Outlined.SelectAll, contentDescription = "全选")
            }
            IconButton(onClick = onFavoriteSelected) {
                Icon(Icons.Outlined.FavoriteBorder, contentDescription = "收藏")
            }
            IconButton(onClick = onTagSelected) {
                Icon(Icons.AutoMirrored.Outlined.Label, contentDescription = "标签")
            }
            IconButton(onClick = onMoveSelected) {
                Icon(Icons.AutoMirrored.Outlined.DriveFileMove, contentDescription = "移动到文件夹")
            }
            IconButton(onClick = onExportSelected) {
                Icon(Icons.Outlined.FileDownload, contentDescription = "导出")
            }
            IconButton(onClick = onTrashSelected) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = "移入回收站")
            }
        }
    )
}

@Composable
fun ImportProgressBanner(
    progress: ImportProgress,
    modifier: Modifier = Modifier
) {
    Surface(
        tonalElevation = 6.dp,
        shadowElevation = 4.dp,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = progress.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1
                )
                if (progress.totalCount > 0) {
                    Text(
                        text = "${progress.processedCount} / ${progress.totalCount}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = progress.currentName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(8.dp))
            if (progress.totalCount > 0) {
                LinearProgressIndicator(
                    progress = { (progress.processedCount.toFloat() / progress.totalCount.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportActionBottomSheet(
    deleteSourceAfterImport: Boolean,
    onToggleDeleteSource: (Boolean) -> Unit,
    onPickVisualMedia: () -> Unit,
    onPickDocuments: () -> Unit,
    onPickFolder: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        ) {
            Text(
                text = "导入媒体",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
            ListItem(
                headlineContent = { Text("从相册选择图片与视频") },
                leadingContent = {
                    Icon(Icons.Outlined.PhotoLibrary, contentDescription = null)
                },
                modifier = Modifier.clickable {
                    onDismiss()
                    onPickVisualMedia()
                }
            )
            ListItem(
                headlineContent = { Text("从文件选择器多选") },
                leadingContent = {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = null)
                },
                modifier = Modifier.clickable {
                    onDismiss()
                    onPickDocuments()
                }
            )
            ListItem(
                headlineContent = { Text("导入整个文件夹") },
                leadingContent = {
                    Icon(Icons.Outlined.Folder, contentDescription = null)
                },
                modifier = Modifier.clickable {
                    onDismiss()
                    onPickFolder()
                }
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            ListItem(
                headlineContent = { Text("导入后清理原文件") },
                trailingContent = {
                    Switch(
                        checked = deleteSourceAfterImport,
                        onCheckedChange = onToggleDeleteSource
                    )
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SortBottomSheet(
    currentField: SortField,
    ascending: Boolean,
    gridColumns: Int,
    onSelectSort: (SortField, Boolean) -> Unit,
    onColumnsChange: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        ) {
            Text(
                text = "排序与视图",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "每行列数",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                for (col in 2..5) {
                    FilterChip(
                        selected = gridColumns == col,
                        onClick = { onColumnsChange(col) },
                        label = { Text("${col}列") }
                    )
                }
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
            SortField.entries.forEach { field ->
                val selected = field == currentField
                ListItem(
                    headlineContent = {
                        Text(
                            text = field.label,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    },
                    trailingContent = {
                        if (selected) {
                            Icon(
                                imageVector = if (ascending) Icons.Outlined.ArrowUpward else Icons.Outlined.ArrowDownward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    },
                    modifier = Modifier.clickable {
                        val nextAsc = if (selected) !ascending else (field == SortField.NAME)
                        onSelectSort(field, nextAsc)
                    }
                )
            }
        }
    }
}

@Composable
fun FolderPickerDialog(
    title: String,
    folders: List<FolderEntity>,
    onSelectFolder: (Long?) -> Unit,
    onCreateNewFolder: (Long?, String) -> Unit,
    onDismiss: () -> Unit
) {
    var showNewInput by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var browsingParentId by remember { mutableStateOf<Long?>(null) }

    val folderMap = remember(folders) { folders.associateBy { it.id } }
    val currentChildren = remember(folders, browsingParentId) {
        folders.filter { it.parentId == browsingParentId }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(title)
                val pathLabel = remember(browsingParentId, folderMap) {
                    if (browsingParentId == null) "当前位置：未分类根目录"
                    else {
                        val names = ArrayList<String>()
                        var cur = folderMap[browsingParentId]
                        while (cur != null) {
                            names.add(cur.name)
                            cur = cur.parentId?.let { folderMap[it] }
                        }
                        "当前位置：" + names.asReversed().joinToString(" / ")
                    }
                }
                Text(
                    text = pathLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (browsingParentId != null) {
                    TextButton(
                        onClick = {
                            browsingParentId = folderMap[browsingParentId]?.parentId
                        }
                    ) {
                        Text("← 返回上一级")
                    }
                }

                if (showNewInput) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = newFolderName,
                            onValueChange = { newFolderName = it },
                            placeholder = { Text("新文件夹名称") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                val trimmed = newFolderName.trim()
                                if (trimmed.isNotEmpty()) {
                                    onCreateNewFolder(browsingParentId, trimmed)
                                    newFolderName = ""
                                    showNewInput = false
                                }
                            }
                        ) {
                            Text("创建")
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                } else {
                    TextButton(onClick = { showNewInput = true }) {
                        Icon(Icons.Outlined.CreateNewFolder, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("在此新建子文件夹")
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp)
                ) {
                    if (currentChildren.isEmpty()) {
                        item {
                            Text(
                                text = "此层级暂无子文件夹",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp)
                            )
                        }
                    } else {
                        items(currentChildren, key = { it.id }) { folder ->
                            ListItem(
                                leadingContent = {
                                    Icon(
                                        Icons.Outlined.Folder,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                },
                                headlineContent = { Text(folder.name) },
                                trailingContent = {
                                    TextButton(onClick = { onSelectFolder(folder.id) }) {
                                        Text("选此目录")
                                    }
                                },
                                modifier = Modifier.clickable {
                                    browsingParentId = folder.id
                                }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSelectFolder(browsingParentId) }) {
                Text(if (browsingParentId == null) "移至未分类根目录" else "移动到当前目录")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagAssignmentDialog(
    allTags: List<TagWithCount>,
    initialSelectedTagIds: Set<Long> = emptySet(),
    isSingleItemMode: Boolean = false,
    onAddTagByName: (String) -> Unit,
    onToggleTag: (Long, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var inputTag by remember { mutableStateOf("") }
    var selectedIds by remember(initialSelectedTagIds) { mutableStateOf(initialSelectedTagIds) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置标签") },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = inputTag,
                        onValueChange = { inputTag = it },
                        placeholder = { Text("输入新标签") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    IconButton(
                        onClick = {
                            val clean = inputTag.trim()
                            if (clean.isNotEmpty()) {
                                onAddTagByName(clean)
                                inputTag = ""
                            }
                        }
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = "添加标签")
                    }
                }

                if (allTags.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        allTags.forEach { tag ->
                            val checked = tag.id in selectedIds
                            FilterChip(
                                selected = checked,
                                onClick = {
                                    val next = !checked
                                    selectedIds = if (next) selectedIds + tag.id else selectedIds - tag.id
                                    onToggleTag(tag.id, next)
                                },
                                label = { Text(tag.name) }
                            )
                        }
                    }
                } else if (!isSingleItemMode) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "暂无已有标签，直接输入即可创建并绑定",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val clean = inputTag.trim()
                    if (clean.isNotEmpty()) {
                        onAddTagByName(clean)
                    }
                    onDismiss()
                }
            ) {
                Text("完成")
            }
        }
    )
}

@Composable
fun ExportChoiceDialog(
    title: String = "导出媒体",
    onExportToGallery: () -> Unit,
    onExportToFolder: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                ListItem(
                    headlineContent = { Text("导出到系统相册") },
                    leadingContent = { Icon(Icons.Outlined.PhotoLibrary, contentDescription = null) },
                    modifier = Modifier.clickable {
                        onDismiss()
                        onExportToGallery()
                    }
                )
                ListItem(
                    headlineContent = { Text("导出到指定文件夹或 U 盘") },
                    leadingContent = { Icon(Icons.Outlined.FolderOpen, contentDescription = null) },
                    modifier = Modifier.clickable {
                        onDismiss()
                        onExportToFolder()
                    }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
