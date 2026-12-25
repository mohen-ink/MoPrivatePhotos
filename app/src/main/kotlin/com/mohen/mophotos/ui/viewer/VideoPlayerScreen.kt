package com.mohen.mophotos.ui.viewer

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.provider.Settings
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.BrightnessMedium
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.RepeatOne
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.ZoomOutMap
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.mohen.mophotos.data.db.MediaItemWithTags
import com.mohen.mophotos.data.prefs.VideoPlayMode
import com.mohen.mophotos.data.storage.VaultStorageManager
import com.mohen.mophotos.util.Formatters
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class DragGestureType {
    NONE,
    SEEK,
    BRIGHTNESS,
    VOLUME,
    ZOOM_PAN
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VideoPlayerScreen(
    playlist: List<MediaItemWithTags>,
    initialMediaId: Long,
    playMode: VideoPlayMode,
    storage: VaultStorageManager,
    onPlayModeChange: (VideoPlayMode) -> Unit,
    onSavePosition: (Long, Long) -> Unit,
    onToggleFavorite: (Long, Boolean) -> Unit,
    onOpenTagDialog: (Long) -> Unit,
    onTrashItem: (Long) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val videoList = remember(playlist) { playlist.filter { it.item.isVideo } }
    if (videoList.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }

    val mediaMap = remember(videoList) { videoList.associateBy { it.item.id } }
    val latestMediaMap by rememberUpdatedState(mediaMap)
    val latestOnSavePosition by rememberUpdatedState(onSavePosition)

    val initialIndex = remember(videoList, initialMediaId) {
        videoList.indexOfFirst { it.item.id == initialMediaId }.coerceAtLeast(0)
    }

    var currentMediaId by remember { mutableLongStateOf(videoList[initialIndex].item.id) }
    var isPlaying by remember { mutableStateOf(true) }
    var currentPosMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(videoList[initialIndex].item.durationMs) }
    var videoAspectRatio by remember { mutableFloatStateOf(16f / 9f) }

    var showControls by remember { mutableStateOf(true) }
    var baseSpeed by remember { mutableFloatStateOf(1.0f) }
    var isLongPressBoost by remember { mutableStateOf(false) }
    var speedMenuExpanded by remember { mutableStateOf(false) }

    // 视频画面双指缩放与平移状态
    var videoScale by remember { mutableFloatStateOf(1f) }
    var videoPan by remember { mutableStateOf(Offset.Zero) }

    // 手势悬浮提示 HUD
    var hudIcon by remember { mutableStateOf<ImageVector?>(null) }
    var hudText by remember { mutableStateOf<String?>(null) }

    val exoPlayer = remember(context) {
        ExoPlayer.Builder(context).build()
    }

    // 辅助保存当前播放进度
    fun persistCurrentProgress() {
        val id = currentMediaId
        val dur = exoPlayer.duration.takeIf { it > 0L } ?: durationMs
        val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
        if (dur > 0L) {
            val saved = if (pos >= dur - 3_000L || pos.toFloat() / dur.toFloat() > 0.97f) 0L else pos
            latestOnSavePosition(id, saved)
        }
    }

    // 初始化播放列表
    LaunchedEffect(exoPlayer, videoList.map { it.item.id }) {
        val mediaItems = videoList.map { entry ->
            val file = storage.resolveMediaFile(entry.item.vaultRelativePath)
            MediaItem.Builder()
                .setMediaId(entry.item.id.toString())
                .setUri(Uri.fromFile(file))
                .build()
        }
        val targetIdx = videoList.indexOfFirst { it.item.id == currentMediaId }.coerceAtLeast(0)
        val resumePos = videoList[targetIdx].item.let { ent ->
            if (ent.lastPositionMs in 2_500L..<(ent.durationMs - 3_500L).coerceAtLeast(2_501L)) {
                ent.lastPositionMs
            } else {
                0L
            }
        }
        exoPlayer.setMediaItems(mediaItems, targetIdx, resumePos)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    // 同步循环与随机播放模式
    LaunchedEffect(exoPlayer, playMode) {
        when (playMode) {
            VideoPlayMode.SEQUENTIAL -> {
                exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
                exoPlayer.shuffleModeEnabled = false
            }

            VideoPlayMode.LIST_LOOP -> {
                exoPlayer.repeatMode = Player.REPEAT_MODE_ALL
                exoPlayer.shuffleModeEnabled = false
            }

            VideoPlayMode.SINGLE_LOOP -> {
                exoPlayer.repeatMode = Player.REPEAT_MODE_ONE
                exoPlayer.shuffleModeEnabled = false
            }

            VideoPlayMode.SHUFFLE -> {
                exoPlayer.repeatMode = Player.REPEAT_MODE_ALL
                exoPlayer.shuffleModeEnabled = true
            }
        }
    }

    // 同步倍速（长按 2.0x 优先）
    LaunchedEffect(exoPlayer, baseSpeed, isLongPressBoost) {
        val effective = if (isLongPressBoost) 2.0f else baseSpeed
        exoPlayer.setPlaybackSpeed(effective)
    }

    // 监听播放器事件与生命周期
    DisposableEffect(exoPlayer, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                view.keepScreenOn = playing
                if (!playing) {
                    persistCurrentProgress()
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val ratio = (videoSize.width * videoSize.pixelWidthHeightRatio) / videoSize.height.toFloat()
                    if (ratio.isFinite() && ratio > 0.1f) {
                        videoAspectRatio = ratio
                    }
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val newId = mediaItem?.mediaId?.toLongOrNull() ?: return
                if (newId != currentMediaId) {
                    currentMediaId = newId
                    videoScale = 1f
                    videoPan = Offset.Zero
                    val entry = latestMediaMap[newId]?.item
                    if (entry != null) {
                        durationMs = entry.durationMs
                        if (entry.lastPositionMs in 2_500L..<(entry.durationMs - 3_500L).coerceAtLeast(2_501L)) {
                            exoPlayer.seekTo(entry.lastPositionMs)
                        }
                    }
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    val d = exoPlayer.duration
                    if (d > 0L) durationMs = d
                }
            }
        }
        exoPlayer.addListener(listener)

        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                persistCurrentProgress()
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

        onDispose {
            persistCurrentProgress()
            view.keepScreenOn = false
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            exoPlayer.removeListener(listener)
            exoPlayer.release()
            activity?.let { act ->
                val lp = act.window.attributes
                lp.screenBrightness = -1f
                act.window.attributes = lp
                act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                val controller = WindowCompat.getInsetsController(act.window, view)
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // 沉浸式状态栏跟随控制栏显隐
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
        if (showControls && isPlaying && !speedMenuExpanded) {
            delay(4_000L)
            showControls = false
        }
    }

    // 定时刷新进度与定期落盘保存断点
    LaunchedEffect(exoPlayer, isPlaying) {
        var ticks = 0
        while (true) {
            currentPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            val d = exoPlayer.duration
            if (d > 0L) durationMs = d
            if (isPlaying) {
                ticks++
                if (ticks % 12 == 0) {
                    persistCurrentProgress()
                }
            }
            delay(250L)
        }
    }

    BackHandler {
        persistCurrentProgress()
        onClose()
    }

    val currentEntry = mediaMap[currentMediaId] ?: videoList.first()
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clipToBounds()
            // 点击、双击快进/暂停、长按 2x 倍速手势层
            .pointerInput(exoPlayer) {
                detectTapGestures(
                    onTap = { showControls = !showControls },
                    onDoubleTap = { offset ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        when {
                            offset.x < w * 0.3f -> {
                                val target = (exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)
                                exoPlayer.seekTo(target)
                            }

                            offset.x > w * 0.7f -> {
                                val maxDur = exoPlayer.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                                val target = (exoPlayer.currentPosition + 10_000L).coerceAtMost(maxDur)
                                exoPlayer.seekTo(target)
                            }

                            else -> {
                                if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                            }
                        }
                    },
                    onLongPress = {
                        isLongPressBoost = true
                    }
                )
            }
            // 滑动调亮度/音量/进度 + 双指无极缩放画面 + 长按松手复位
            .pointerInput(exoPlayer) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startX = down.position.x
                    var accumDx = 0f
                    var accumDy = 0f
                    var gestureType = DragGestureType.NONE

                    var startPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                    var pendingSeekMs = startPosMs

                    val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    var startVolFloat = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()

                    var startBrightness = activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0f }
                        ?: runCatching {
                            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
                        }.getOrDefault(0.5f)

                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }

                        if (pressedCount >= 2 || gestureType == DragGestureType.ZOOM_PAN) {
                            gestureType = DragGestureType.ZOOM_PAN
                            isLongPressBoost = false
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            val nextScale = (videoScale * zoom).coerceIn(1f, 4f)
                            videoScale = nextScale
                            if (nextScale <= 1.02f) {
                                videoScale = 1f
                                videoPan = Offset.Zero
                            } else {
                                val maxX = (size.width * (nextScale - 1f)) / 2f
                                val maxY = (size.height * (nextScale - 1f)) / 2f
                                videoPan = Offset(
                                    x = (videoPan.x + pan.x).coerceIn(-maxX, maxX),
                                    y = (videoPan.y + pan.y).coerceIn(-maxY, maxY)
                                )
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (pressedCount == 1 && !isLongPressBoost) {
                            val change = event.changes.firstOrNull { it.pressed }
                            if (change != null) {
                                val dx = change.position.x - change.previousPosition.x
                                val dy = change.position.y - change.previousPosition.y
                                accumDx += dx
                                accumDy += dy

                                if (videoScale > 1.03f && gestureType == DragGestureType.NONE) {
                                    if (abs(accumDx) > touchSlop || abs(accumDy) > touchSlop) {
                                        gestureType = DragGestureType.ZOOM_PAN
                                    }
                                } else if (gestureType == DragGestureType.NONE) {
                                    if (abs(accumDx) > touchSlop || abs(accumDy) > touchSlop) {
                                        gestureType = if (abs(accumDx) > abs(accumDy) * 1.15f) {
                                            startPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                                            pendingSeekMs = startPosMs
                                            DragGestureType.SEEK
                                        } else if (startX < size.width * 0.5f) {
                                            DragGestureType.BRIGHTNESS
                                        } else {
                                            startVolFloat = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                                            DragGestureType.VOLUME
                                        }
                                    }
                                }

                                when (gestureType) {
                                    DragGestureType.SEEK -> {
                                        val totalDur = (exoPlayer.duration.takeIf { it > 0L } ?: durationMs)
                                            .coerceAtLeast(10_000L)
                                        val sweepRangeMs = minOf(180_000L, maxOf(45_000L, totalDur / 2L))
                                        val deltaMs = ((accumDx / size.width.toFloat().coerceAtLeast(1f)) * sweepRangeMs).toLong()
                                        pendingSeekMs = (startPosMs + deltaMs).coerceIn(0L, totalDur)
                                        val diffSec = (pendingSeekMs - startPosMs) / 1000L
                                        val sign = if (diffSec >= 0) "+${diffSec}s" else "${diffSec}s"
                                        hudIcon = Icons.Outlined.FastForward
                                        hudText = "${Formatters.formatDuration(pendingSeekMs)} / ${Formatters.formatDuration(totalDur)} ($sign)"
                                        change.consume()
                                    }

                                    DragGestureType.BRIGHTNESS -> {
                                        val delta = -dy / (size.height.toFloat().coerceAtLeast(1f) * 0.75f)
                                        startBrightness = (startBrightness + delta).coerceIn(0.02f, 1.0f)
                                        activity?.let { act ->
                                            val lp = act.window.attributes
                                            lp.screenBrightness = startBrightness
                                            act.window.attributes = lp
                                        }
                                        hudIcon = Icons.Outlined.BrightnessMedium
                                        hudText = "亮度 ${(startBrightness * 100).roundToInt()}%"
                                        change.consume()
                                    }

                                    DragGestureType.VOLUME -> {
                                        val delta = (-dy / (size.height.toFloat().coerceAtLeast(1f) * 0.75f)) * maxVol
                                        startVolFloat = (startVolFloat + delta).coerceIn(0f, maxVol.toFloat())
                                        val newVolInt = startVolFloat.roundToInt().coerceIn(0, maxVol)
                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, newVolInt, 0)
                                        hudIcon = Icons.AutoMirrored.Outlined.VolumeUp
                                        hudText = "音量 ${((newVolInt.toFloat() / maxVol) * 100).roundToInt()}%"
                                        change.consume()
                                    }

                                    DragGestureType.ZOOM_PAN, DragGestureType.NONE -> Unit
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })

                    if (gestureType == DragGestureType.SEEK) {
                        exoPlayer.seekTo(pendingSeekMs)
                        currentPosMs = pendingSeekMs
                    }
                    isLongPressBoost = false
                    hudIcon = null
                    hudText = null
                }
            }
    ) {
        // 视频渲染层（TextureView 支持完美双指缩放与平移）
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = videoScale
                    scaleY = videoScale
                    translationX = videoPan.x
                    translationY = videoPan.y
                }
        ) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).also { tv ->
                        exoPlayer.setVideoTextureView(tv)
                    }
                },
                update = { tv ->
                    exoPlayer.setVideoTextureView(tv)
                },
                modifier = Modifier
                    .aspectRatio(videoAspectRatio, matchHeightConstraintsFirst = false)
            )
        }

        // 画面放大时提供一键还原胶囊
        if (videoScale > 1.05f && showControls) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color.Black.copy(alpha = 0.65f),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 16.dp)
                    .clickable {
                        videoScale = 1f
                        videoPan = Offset.Zero
                    }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(
                        Icons.Outlined.ZoomOutMap,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = String.format("%.1fx 还原", videoScale),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }

        // 亮度 / 音量 / 进度滑动中心悬浮 HUD
        if (hudText != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color.Black.copy(alpha = 0.75f),
                modifier = Modifier.align(Alignment.Center)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
                ) {
                    hudIcon?.let { icon ->
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        text = hudText.orEmpty(),
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
        }

        // 顶部与底部控制栏
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // 顶部栏（兼顾状态栏与摄像头挖孔区域）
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
                    IconButton(onClick = {
                        persistCurrentProgress()
                        onClose()
                    }) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "返回",
                            tint = Color.White
                        )
                    }

                    Text(
                        text = currentEntry.item.displayName,
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    // 收藏按钮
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

                    // 标签按钮
                    IconButton(onClick = { onOpenTagDialog(currentEntry.item.id) }) {
                        Icon(
                            Icons.AutoMirrored.Outlined.Label,
                            contentDescription = "标签",
                            tint = Color.White
                        )
                    }

                    // 移入回收站
                    IconButton(
                        onClick = {
                            val idToRemove = currentEntry.item.id
                            onTrashItem(idToRemove)
                            if (videoList.size <= 1) {
                                onClose()
                            } else if (exoPlayer.hasNextMediaItem()) {
                                exoPlayer.seekToNextMediaItem()
                            } else {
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

                // 底部控制面板
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))
                            )
                        )
                        .windowInsetsPadding(
                            WindowInsets.navigationBars
                                .union(WindowInsets.displayCutout)
                                .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                        )
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    // 进度条
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = Formatters.formatDuration(currentPosMs),
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium
                        )
                        Slider(
                            value = if (durationMs > 0L) {
                                (currentPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                            } else 0f,
                            onValueChange = { fraction ->
                                if (durationMs > 0L) {
                                    val target = (fraction * durationMs).toLong()
                                    currentPosMs = target
                                    exoPlayer.seekTo(target)
                                }
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = Color.White.copy(alpha = 0.3f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 10.dp)
                        )
                        Text(
                            text = Formatters.formatDuration(durationMs),
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }

                    // 播放控制与模式/倍速/旋转行
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        // 播放模式切换（顺序 / 列表循环 / 单集循环 / 随机）
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = Color.White.copy(alpha = 0.14f),
                            modifier = Modifier.clickable {
                                onPlayModeChange(playMode.next())
                            }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                val modeIcon = when (playMode) {
                                    VideoPlayMode.SEQUENTIAL -> Icons.Outlined.PlayArrow
                                    VideoPlayMode.LIST_LOOP -> Icons.Outlined.Repeat
                                    VideoPlayMode.SINGLE_LOOP -> Icons.Outlined.RepeatOne
                                    VideoPlayMode.SHUFFLE -> Icons.Outlined.Shuffle
                                }
                                Icon(
                                    imageVector = modeIcon,
                                    contentDescription = playMode.label,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = playMode.label,
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }

                        // 上一集 / 播放暂停 / 下一集
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    if (exoPlayer.hasPreviousMediaItem()) {
                                        persistCurrentProgress()
                                        exoPlayer.seekToPreviousMediaItem()
                                    } else {
                                        exoPlayer.seekTo(0L)
                                    }
                                }
                            ) {
                                Icon(
                                    Icons.Outlined.SkipPrevious,
                                    contentDescription = "上一个",
                                    tint = Color.White,
                                    modifier = Modifier.size(28.dp)
                                )
                            }

                            Surface(
                                shape = CircleShape,
                                color = Color.White.copy(alpha = 0.2f),
                                modifier = Modifier
                                    .padding(horizontal = 8.dp)
                                    .size(48.dp)
                                    .clickable {
                                        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                        contentDescription = if (isPlaying) "暂停" else "播放",
                                        tint = Color.White,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            }

                            IconButton(
                                onClick = {
                                    if (exoPlayer.hasNextMediaItem()) {
                                        persistCurrentProgress()
                                        exoPlayer.seekToNextMediaItem()
                                    }
                                }
                            ) {
                                Icon(
                                    Icons.Outlined.SkipNext,
                                    contentDescription = "下一个",
                                    tint = Color.White,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }

                        // 倍速菜单 + 横竖屏旋转
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = Color.White.copy(alpha = 0.14f),
                                    modifier = Modifier.clickable { speedMenuExpanded = true }
                                ) {
                                    Text(
                                        text = "${baseSpeed}x",
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                                DropdownMenu(
                                    expanded = speedMenuExpanded,
                                    onDismissRequest = { speedMenuExpanded = false }
                                ) {
                                    listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f).forEach { spd ->
                                        DropdownMenuItem(
                                            text = { Text("${spd}x") },
                                            onClick = {
                                                baseSpeed = spd
                                                speedMenuExpanded = false
                                            }
                                        )
                                    }
                                }
                            }

                            IconButton(
                                onClick = {
                                    activity?.let { act ->
                                        val isLandscape =
                                            act.resources.configuration.orientation ==
                                                android.content.res.Configuration.ORIENTATION_LANDSCAPE
                                        act.requestedOrientation = if (isLandscape) {
                                            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                        } else {
                                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    Icons.Outlined.ScreenRotation,
                                    contentDescription = "横竖屏切换",
                                    tint = Color.White
                                )
                            }
                        }
                    }
                }
            }
        }

        // 长按 2.0x 倍速提示胶囊：始终避开摄像头挖孔与状态栏区域，并在显示顶部控制栏时顺延到控制栏下方
        val safeTopPadding = WindowInsets.statusBarsIgnoringVisibility
            .union(WindowInsets.displayCutout)
            .asPaddingValues()
            .calculateTopPadding()
        val boostPillExtraTop by animateDpAsState(
            targetValue = if (showControls) 72.dp else 18.dp,
            label = "boostPillExtraTop"
        )
        AnimatedVisibility(
            visible = isLongPressBoost,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = safeTopPadding + boostPillExtraTop)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xFF1A1D24).copy(alpha = 0.86f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f))
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FastForward,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("2.0x 倍速播放中", color = Color.White, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
