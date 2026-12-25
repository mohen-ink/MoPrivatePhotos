package com.mohen.mophotos.ui.viewer

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PauseCircleOutline
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil3.compose.AsyncImage
import com.mohen.mophotos.data.db.MediaItemWithTags
import com.mohen.mophotos.data.prefs.UserSettings
import com.mohen.mophotos.data.storage.VaultStorageManager
import com.mohen.mophotos.util.Formatters
import kotlinx.coroutines.delay
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.zoomable
import kotlin.random.Random

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImageViewerScreen(
    mediaContextList: List<MediaItemWithTags>,
    initialMediaId: Long,
    startSlideshowImmediately: Boolean,
    settings: UserSettings,
    storage: VaultStorageManager,
    onToggleVerticalMode: (Boolean) -> Unit,
    onUpdateSlideshowConfig: (Int, Boolean) -> Unit,
    onToggleFavorite: (Long, Boolean) -> Unit,
    onOpenTagDialog: (Long) -> Unit,
    onExportSingleToGallery: (Long) -> Unit,
    onTrashItem: (Long) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val view = LocalView.current

    val images = remember(mediaContextList) {
        mediaContextList.filter { !it.item.isVideo }
    }
    if (images.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }

    val initialIdx = remember(images, initialMediaId) {
        images.indexOfFirst { it.item.id == initialMediaId }.coerceIn(0, images.lastIndex)
    }

    var anchorIndex by remember { mutableIntStateOf(initialIdx) }
    var showControls by remember { mutableStateOf(!startSlideshowImmediately) }
    var isSlideshowPlaying by remember { mutableStateOf(startSlideshowImmediately) }
    var showSlideshowSettings by remember { mutableStateOf(false) }
    var showInfoDialog by remember { mutableStateOf(false) }

    val pagerState = rememberPagerState(
        initialPage = anchorIndex.coerceIn(0, images.lastIndex),
        pageCount = { images.size }
    )
    val verticalListState = rememberLazyListState(
        initialFirstVisibleItemIndex = anchorIndex.coerceIn(0, images.lastIndex)
    )

    val currentIndex by remember(settings.imageVerticalMode, images.size) {
        derivedStateOf {
            if (settings.imageVerticalMode) {
                verticalListState.firstVisibleItemIndex.coerceIn(0, images.lastIndex)
            } else {
                pagerState.currentPage.coerceIn(0, images.lastIndex)
            }
        }
    }

    // 切换横竖阅读方向时同步当前页索引
    LaunchedEffect(settings.imageVerticalMode) {
        val target = anchorIndex.coerceIn(0, images.lastIndex)
        if (settings.imageVerticalMode) {
            verticalListState.scrollToItem(target)
        } else {
            pagerState.scrollToPage(target)
        }
    }

    LaunchedEffect(currentIndex) {
        anchorIndex = currentIndex
    }

    // 幻灯片自动轮播引擎
    LaunchedEffect(
        isSlideshowPlaying,
        settings.slideshowIntervalSec,
        settings.slideshowShuffle,
        settings.imageVerticalMode,
        images.size
    ) {
        view.keepScreenOn = isSlideshowPlaying
        if (!isSlideshowPlaying || images.size <= 1) return@LaunchedEffect

        while (isSlideshowPlaying && images.size > 1) {
            delay(settings.slideshowIntervalSec * 1000L)
            val nextIdx = if (settings.slideshowShuffle) {
                var candidate = Random.nextInt(images.size)
                if (candidate == currentIndex) {
                    candidate = (currentIndex + 1) % images.size
                }
                candidate
            } else {
                (currentIndex + 1) % images.size
            }

            if (settings.imageVerticalMode) {
                verticalListState.animateScrollToItem(nextIdx)
            } else {
                pagerState.animateScrollToPage(nextIdx)
            }
        }
    }

    // 沉浸式系统栏切换
    LaunchedEffect(showControls) {
        activity?.let { act ->
            val controller = WindowCompat.getInsetsController(act.window, view)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (showControls) {
                controller.show(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            view.keepScreenOn = false
            activity?.let { act ->
                val controller = WindowCompat.getInsetsController(act.window, view)
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    BackHandler {
        onClose()
    }

    val currentEntry = images[currentIndex.coerceIn(0, images.lastIndex)]

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (!settings.imageVerticalMode) {
            // 模式 1：左右滑动翻页 + Telephoto 分块采样无损超高清缩放
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                val pageItem = images[page].item
                val imageFile = remember(pageItem.vaultRelativePath) {
                    storage.resolveMediaFile(pageItem.vaultRelativePath)
                }
                val zoomState = rememberZoomableImageState()
                ZoomableAsyncImage(
                    model = imageFile,
                    contentDescription = pageItem.displayName,
                    state = zoomState,
                    onClick = { showControls = !showControls },
                    modifier = Modifier.fillMaxSize()
                )
            }
        } else {
            // 模式 2：条漫 / 套图上下无缝连读模式（整体支持双指缩放与单击显隐控制栏）
            val verticalZoomState = rememberZoomableState()
            LazyColumn(
                state = verticalListState,
                modifier = Modifier
                    .fillMaxSize()
                    .zoomable(
                        state = verticalZoomState,
                        onClick = { showControls = !showControls }
                    )
            ) {
                itemsIndexed(images, key = { _, it -> it.item.id }) { _, entry ->
                    val item = entry.item
                    val imageFile = remember(item.vaultRelativePath) {
                        storage.resolveMediaFile(item.vaultRelativePath)
                    }
                    val ratio = if (item.width > 0 && item.height > 0) {
                        (item.width.toFloat() / item.height.toFloat()).coerceIn(0.08f, 10f)
                    } else {
                        null
                    }
                    AsyncImage(
                        model = imageFile,
                        contentDescription = item.displayName,
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier
                            .fillMaxWidth()
                            .let { m -> if (ratio != null) m.aspectRatio(ratio) else m }
                    )
                }
            }
        }

        // 顶部与底部悬浮控制栏
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // 顶栏
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent)
                            )
                        )
                        .windowInsetsPadding(
                            WindowInsets.statusBars
                                .union(WindowInsets.displayCutout)
                                .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                        )
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    IconButton(onClick = onClose) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "返回",
                            tint = Color.White
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = currentEntry.item.displayName,
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${currentIndex + 1} / ${images.size}",
                            color = Color.White.copy(alpha = 0.75f),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }

                    // 一键切换：左右翻页 ↔ 上下无缝连读
                    IconButton(
                        onClick = {
                            anchorIndex = currentIndex
                            onToggleVerticalMode(!settings.imageVerticalMode)
                        }
                    ) {
                        Icon(
                            imageVector = if (settings.imageVerticalMode) Icons.Outlined.SwapHoriz else Icons.Outlined.SwapVert,
                            contentDescription = if (settings.imageVerticalMode) "切换为左右翻页" else "切换为上下连读",
                            tint = Color.White
                        )
                    }

                    // 幻灯片开始/停止
                    IconButton(
                        onClick = {
                            isSlideshowPlaying = !isSlideshowPlaying
                            if (isSlideshowPlaying) showControls = false
                        }
                    ) {
                        Icon(
                            imageVector = if (isSlideshowPlaying) Icons.Outlined.PauseCircleOutline else Icons.Outlined.Slideshow,
                            contentDescription = "幻灯片播放",
                            tint = if (isSlideshowPlaying) MaterialTheme.colorScheme.primary else Color.White
                        )
                    }

                    // 幻灯片间隔与顺序/随机配置
                    IconButton(onClick = { showSlideshowSettings = true }) {
                        Icon(
                            Icons.Outlined.Tune,
                            contentDescription = "幻灯片设置",
                            tint = Color.White
                        )
                    }
                }

                // 底栏操作：收藏、标签、导出到相册、信息、移入回收站
                Row(
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))
                            )
                        )
                        .windowInsetsPadding(
                            WindowInsets.navigationBars
                                .union(WindowInsets.displayCutout)
                                .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                        )
                        .padding(vertical = 8.dp)
                ) {
                    IconButton(
                        onClick = {
                            onToggleFavorite(currentEntry.item.id, currentEntry.item.isFavorite)
                        }
                    ) {
                        Icon(
                            imageVector = if (currentEntry.item.isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = "收藏",
                            tint = if (currentEntry.item.isFavorite) Color(0xFFFF4D6D) else Color.White
                        )
                    }

                    IconButton(onClick = { onOpenTagDialog(currentEntry.item.id) }) {
                        Icon(
                            Icons.AutoMirrored.Outlined.Label,
                            contentDescription = "标签",
                            tint = Color.White
                        )
                    }

                    IconButton(onClick = { onExportSingleToGallery(currentEntry.item.id) }) {
                        Icon(
                            Icons.Outlined.FileDownload,
                            contentDescription = "导出到相册",
                            tint = Color.White
                        )
                    }

                    IconButton(onClick = { showInfoDialog = true }) {
                        Icon(
                            Icons.Outlined.Info,
                            contentDescription = "详情",
                            tint = Color.White
                        )
                    }

                    IconButton(
                        onClick = {
                            val id = currentEntry.item.id
                            onTrashItem(id)
                            if (images.size <= 1) {
                                onClose()
                            }
                        }
                    ) {
                        Icon(
                            Icons.Outlined.DeleteOutline,
                            contentDescription = "删除",
                            tint = Color.White
                        )
                    }
                }
            }
        }
    }

    if (showSlideshowSettings) {
        var interval by remember(settings.slideshowIntervalSec) {
            mutableIntStateOf(settings.slideshowIntervalSec)
        }
        var shuffle by remember(settings.slideshowShuffle) {
            mutableStateOf(settings.slideshowShuffle)
        }

        AlertDialog(
            onDismissRequest = { showSlideshowSettings = false },
            title = { Text("幻灯片轮播设置") },
            text = {
                Column {
                    Text("切换间隔", style = MaterialTheme.typography.labelLarge)
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(3, 5, 8, 12).forEach { sec ->
                            FilterChip(
                                selected = interval == sec,
                                onClick = { interval = sec },
                                label = { Text("${sec}秒") }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("随机顺序播放", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = shuffle,
                            onCheckedChange = { shuffle = it }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateSlideshowConfig(interval, shuffle)
                        showSlideshowSettings = false
                        isSlideshowPlaying = true
                        showControls = false
                    }
                ) {
                    Text("开始轮播")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        onUpdateSlideshowConfig(interval, shuffle)
                        showSlideshowSettings = false
                    }
                ) {
                    Text("保存")
                }
            }
        )
    }

    if (showInfoDialog) {
        val item = currentEntry.item
        AlertDialog(
            onDismissRequest = { showInfoDialog = false },
            title = { Text(item.displayName) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (item.width > 0 && item.height > 0) {
                        Text("分辨率：${item.width} × ${item.height}")
                    }
                    Text("大小：${Formatters.formatBytes(item.sizeBytes)}")
                    Text("时间：${Formatters.formatDateTime(item.capturedAt)}")
                    if (currentEntry.tags.isNotEmpty()) {
                        Text("标签：" + currentEntry.tags.joinToString("  ") { "#${it.name}" })
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showInfoDialog = false }) {
                    Text("关闭")
                }
            }
        )
    }
}
