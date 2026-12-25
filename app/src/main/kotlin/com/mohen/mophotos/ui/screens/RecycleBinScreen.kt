package com.mohen.mophotos.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import com.mohen.mophotos.data.db.MediaItemWithTags
import com.mohen.mophotos.data.storage.VaultStorageManager
import com.mohen.mophotos.ui.components.PinchableMediaGrid
import com.mohen.mophotos.util.Formatters

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecycleBinScreen(
    trashedItems: List<MediaItemWithTags>,
    gridColumns: Int,
    onColumnsChange: (Int) -> Unit,
    storage: VaultStorageManager,
    onBack: () -> Unit,
    onRestoreIds: (List<Long>) -> Unit,
    onPermanentDeleteIds: (List<Long>) -> Unit,
    onEmptyTrash: () -> Unit
) {
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var confirmEmptyAll by remember { mutableStateOf(false) }
    var confirmDeleteSelected by remember { mutableStateOf(false) }

    val totalBytes = remember(trashedItems) {
        trashedItems.sumOf { it.item.sizeBytes }
    }

    BackHandler {
        if (selectedIds.isNotEmpty()) {
            selectedIds = emptySet()
        } else {
            onBack()
        }
    }

    Scaffold(
        topBar = {
            if (selectedIds.isNotEmpty()) {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { selectedIds = emptySet() }) {
                            Icon(Icons.Outlined.Close, contentDescription = "取消选择")
                        }
                    },
                    title = { Text("已选 ${selectedIds.size} 项") },
                    actions = {
                        IconButton(
                            onClick = {
                                selectedIds = trashedItems.map { it.item.id }.toSet()
                            }
                        ) {
                            Icon(Icons.Outlined.SelectAll, contentDescription = "全选")
                        }
                        IconButton(
                            onClick = {
                                onRestoreIds(selectedIds.toList())
                                selectedIds = emptySet()
                            }
                        ) {
                            Icon(Icons.Outlined.Restore, contentDescription = "恢复")
                        }
                        IconButton(onClick = { confirmDeleteSelected = true }) {
                            Icon(Icons.Outlined.DeleteForever, contentDescription = "彻底删除")
                        }
                    }
                )
            } else {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                        }
                    },
                    title = {
                        Column {
                            Text("回收站")
                            if (trashedItems.isNotEmpty()) {
                                Text(
                                    text = "${trashedItems.size} 项 · ${Formatters.formatBytes(totalBytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    actions = {
                        if (trashedItems.isNotEmpty()) {
                            TextButton(
                                onClick = {
                                    onRestoreIds(trashedItems.map { it.item.id })
                                }
                            ) {
                                Text("全部恢复")
                            }
                            TextButton(onClick = { confirmEmptyAll = true }) {
                                Text("清空", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                )
            }
        }
    ) { innerPadding ->
        if (trashedItems.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.size(56.dp)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "回收站为空",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            PinchableMediaGrid(
                items = trashedItems,
                columns = gridColumns,
                onColumnsChange = onColumnsChange,
                storage = storage,
                selectedIds = selectedIds,
                modifier = Modifier.padding(innerPadding),
                contentPadding = PaddingValues(2.dp),
                onItemClick = { tapped ->
                    val id = tapped.item.id
                    selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
                },
                onItemLongClick = { tapped ->
                    val id = tapped.item.id
                    selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
                }
            )
        }
    }

    if (confirmEmptyAll) {
        AlertDialog(
            onDismissRequest = { confirmEmptyAll = false },
            title = { Text("清空回收站？") },
            text = { Text("将永久删除 ${trashedItems.size} 项内容并释放 ${Formatters.formatBytes(totalBytes)} 空间，删除后无法恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmEmptyAll = false
                        selectedIds = emptySet()
                        onEmptyTrash()
                    }
                ) {
                    Text("永久清空", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmEmptyAll = false }) {
                    Text("取消")
                }
            }
        )
    }

    if (confirmDeleteSelected) {
        AlertDialog(
            onDismissRequest = { confirmDeleteSelected = false },
            title = { Text("彻底删除所选 ${selectedIds.size} 项？") },
            text = { Text("彻底删除后无法找回。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val ids = selectedIds.toList()
                        confirmDeleteSelected = false
                        selectedIds = emptySet()
                        onPermanentDeleteIds(ids)
                    }
                ) {
                    Text("彻底删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteSelected = false }) {
                    Text("取消")
                }
            }
        )
    }
}
