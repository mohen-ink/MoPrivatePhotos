package com.mohen.mophotos

import android.Manifest
import android.app.ActivityManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mohen.mophotos.security.VaultSecurityController
import com.mohen.mophotos.ui.MainTab
import com.mohen.mophotos.ui.OverlayRoute
import com.mohen.mophotos.ui.VaultViewModel
import com.mohen.mophotos.ui.components.AppUpdateBottomSheet
import com.mohen.mophotos.ui.components.CalculatorDecoyOverlay
import com.mohen.mophotos.ui.components.CalculatorPinSetupDialog
import com.mohen.mophotos.ui.components.ExportChoiceDialog
import com.mohen.mophotos.ui.components.FolderPickerDialog
import com.mohen.mophotos.ui.components.ImportActionBottomSheet
import com.mohen.mophotos.ui.components.ImportProgressBanner
import com.mohen.mophotos.ui.components.PrivacyLockOverlay
import com.mohen.mophotos.ui.components.SortBottomSheet
import com.mohen.mophotos.ui.components.TagAssignmentDialog
import com.mohen.mophotos.ui.screens.FoldersScreen
import com.mohen.mophotos.ui.screens.LanTransferScreen
import com.mohen.mophotos.ui.screens.MoreScreen
import com.mohen.mophotos.ui.screens.RecycleBinScreen
import com.mohen.mophotos.ui.screens.TagsFavoritesScreen
import com.mohen.mophotos.ui.screens.TimelineScreen
import com.mohen.mophotos.ui.theme.MoPhotosTheme
import com.mohen.mophotos.ui.viewer.ImageViewerScreen
import com.mohen.mophotos.ui.viewer.VideoPlayerScreen
import com.mohen.mophotos.update.AppUpdateManager
import com.mohen.mophotos.update.UpdateInstallEvent
import com.mohen.mophotos.update.UpdateUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed interface ExternalTreeAction {
    data class ImportFolder(val targetParentId: Long?) : ExternalTreeAction
    data class ExportItems(val mediaIds: List<Long>) : ExternalTreeAction
    data class ExportFolderTree(val folderId: Long) : ExternalTreeAction
}

class MainActivity : FragmentActivity() {

    private val viewModel: VaultViewModel by viewModels()
    private val securityController = VaultSecurityController()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        securityController.attachScreenOffObserver(this)

        if (savedInstanceState == null) {
            extractSharedUrisFromIntent(intent).takeIf { it.isNotEmpty() }?.let { uris ->
                viewModel.enqueueSharedUris(uris)
            }
        }

        setContent {
            val isDark = isSystemInDarkTheme()
            val loadedSettings by viewModel.loadedSettingsState.collectAsStateWithLifecycle()
            val disguiseActive = loadedSettings?.let {
                it.calculatorDisguiseEnabled && it.calculatorSecretPin.isNotBlank()
            } == true
            MoPhotosTheme(darkTheme = isDark) {
                val backgroundArgb = MaterialTheme.colorScheme.background.toArgb()
                LaunchedEffect(backgroundArgb, disguiseActive) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val label = getString(
                            if (disguiseActive) R.string.calculator_app_name else R.string.app_name
                        )
                        setTaskDescription(
                            ActivityManager.TaskDescription.Builder()
                                .setLabel(label)
                                .setPrimaryColor(backgroundArgb)
                                .setBackgroundColor(backgroundArgb)
                                .build()
                        )
                    }
                }
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    MoPhotosRootApp(
                        activity = this@MainActivity,
                        viewModel = viewModel,
                        securityController = securityController
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractSharedUrisFromIntent(intent).takeIf { it.isNotEmpty() }?.let { uris ->
            viewModel.enqueueSharedUris(uris)
            viewModel.consumePendingSharedUrisIfUnlocked(
                !securityController.isInitialized.value ||
                    securityController.isCalculatorLocked.value ||
                    securityController.isLocked.value
            )
        }
    }

    override fun onStart() {
        super.onStart()
        securityController.onActivityStarted(this)
    }

    override fun onStop() {
        securityController.onActivityStopped()
        super.onStop()
    }

    override fun onDestroy() {
        securityController.detachScreenOffObserver(this)
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun extractSharedUrisFromIntent(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        val result = LinkedHashSet<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val single = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                single?.let { result.add(it) }
            }

            Intent.ACTION_SEND_MULTIPLE -> {
                val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                list?.forEach { result.add(it) }
            }
        }

        if (result.isEmpty() && (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE)) {
            val clip = intent.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { result.add(it) }
                }
            }
        }
        return result.toList()
    }
}

@Composable
private fun MoPhotosRootApp(
    activity: FragmentActivity,
    viewModel: VaultViewModel,
    securityController: VaultSecurityController
) {
    val loadedSettings by viewModel.loadedSettingsState.collectAsStateWithLifecycle()
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()
    val timelineMedia by viewModel.timelineMediaState.collectAsStateWithLifecycle()
    val allActiveMedia by viewModel.allActiveMediaState.collectAsStateWithLifecycle()
    val allFolders by viewModel.allFoldersState.collectAsStateWithLifecycle()
    val trashedMedia by viewModel.trashedMediaState.collectAsStateWithLifecycle()
    val tags by viewModel.tagsState.collectAsStateWithLifecycle()
    val activeProgress by viewModel.activeProgressState.collectAsStateWithLifecycle()
    val lanStatus by viewModel.lanStatusState.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()

    val currentTab by viewModel.currentTab.collectAsStateWithLifecycle()
    val currentFolderId by viewModel.currentFolderId.collectAsStateWithLifecycle()
    val selectedIds by viewModel.selectedIds.collectAsStateWithLifecycle()
    val overlayRoute by viewModel.overlayRoute.collectAsStateWithLifecycle()

    val isSecurityInitialized by securityController.isInitialized.collectAsStateWithLifecycle()
    val isCalculatorLocked by securityController.isCalculatorLocked.collectAsStateWithLifecycle()
    val isLocked by securityController.isLocked.collectAsStateWithLifecycle()
    val isInBackgroundShield by securityController.isInBackgroundShield.collectAsStateWithLifecycle()

    val isDarkTheme = isSystemInDarkTheme()
    val isDarkViewer = overlayRoute is OverlayRoute.VideoViewer || overlayRoute is OverlayRoute.ImageViewer
    val rootView = LocalView.current

    // 同步状态栏与导航栏图标明暗色（进入纯黑看图/播放视频且未锁定时切换为浅色系统栏图标）
    LaunchedEffect(
        isDarkTheme,
        isDarkViewer,
        isCalculatorLocked,
        isLocked,
        isInBackgroundShield,
        isSecurityInitialized
    ) {
        val useDarkSurface = isDarkTheme ||
            (isDarkViewer && isSecurityInitialized && !isCalculatorLocked && !isLocked && !isInBackgroundShield)
        val controller = WindowCompat.getInsetsController(activity.window, rootView)
        controller.isAppearanceLightStatusBars = !useDarkSurface
        controller.isAppearanceLightNavigationBars = !useDarkSurface
    }

    val snackbarHostState = remember { SnackbarHostState() }

    // 等待 DataStore 真实设置加载完成后再同步防截屏、计算器伪装与生物识别锁
    LaunchedEffect(
        loadedSettings?.biometricLockEnabled,
        loadedSettings?.preventScreenshot,
        loadedSettings?.calculatorDisguiseEnabled,
        loadedSettings?.calculatorSecretPin
    ) {
        val current = loadedSettings ?: return@LaunchedEffect
        securityController.syncSettings(
            activity = activity,
            biometricLockEnabled = current.biometricLockEnabled,
            preventScreenshot = current.preventScreenshot,
            calculatorDisguiseEnabled = current.calculatorDisguiseEnabled,
            hasCalculatorPin = current.calculatorSecretPin.isNotBlank()
        )
        if (!securityController.isCalculatorLocked.value &&
            securityController.isLocked.value &&
            activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        ) {
            securityController.requestUnlock(activity)
        }
    }

    // 解锁且安全状态初始化完成后，立即消费待处理的外部应用分享直存请求，并执行启动后版本检测
    LaunchedEffect(isSecurityInitialized, isCalculatorLocked, isLocked, loadedSettings) {
        if (isSecurityInitialized) {
            val anyLocked = isCalculatorLocked || isLocked
            viewModel.consumePendingSharedUrisIfUnlocked(anyLocked)
            val currentSettings = loadedSettings
            if (!anyLocked && currentSettings != null) {
                viewModel.onAppReadyAndUnlocked(currentSettings)
            }
        }
    }

    // 轻量消息提示（位于底部导航上方，不遮挡核心区域）
    LaunchedEffect(Unit) {
        viewModel.toastFlow.collect { msg ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    // 弹窗状态
    var importTargetFolderId by remember { mutableStateOf<Long?>(null) }
    var showImportSheet by remember { mutableStateOf(false) }
    var showSortSheet by remember { mutableStateOf(false) }
    var showUpdateSheet by remember { mutableStateOf(false) }
    var calculatorPinEditingExisting by remember { mutableStateOf<Boolean?>(null) }
    var movingMediaIds by remember { mutableStateOf<List<Long>?>(null) }
    var taggingMediaIds by remember { mutableStateOf<List<Long>?>(null) }
    var exportingMediaIds by remember { mutableStateOf<List<Long>?>(null) }
    var pendingTreeAction by remember { mutableStateOf<ExternalTreeAction?>(null) }

    // 未知来源安装授权返回后自动继续调起安装
    val unknownSourcesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.onInstallPermissionActivityReturned()
    }

    LaunchedEffect(Unit) {
        viewModel.updateInstallEventFlow.collect { event ->
            when (event) {
                is UpdateInstallEvent.RequestUnknownSourcesPermission -> {
                    securityController.markLaunchingSystemPicker()
                    runCatching {
                        unknownSourcesLauncher.launch(
                            AppUpdateManager.buildUnknownSourcesSettingsIntent(activity)
                        )
                    }.onFailure {
                        viewModel.showMessage("无法打开安装权限设置")
                    }
                }

                is UpdateInstallEvent.LaunchPackageInstaller -> {
                    securityController.markLaunchingSystemPicker()
                    runCatching {
                        activity.startActivity(
                            AppUpdateManager.buildInstallApkIntent(activity, event.apkFile)
                        )
                    }.onFailure {
                        viewModel.showMessage("无法调起系统安装器")
                    }
                }
            }
        }
    }

    // 系统原生一键删除原图弹窗
    val deleteSourceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { _ -> }

    LaunchedEffect(Unit) {
        viewModel.deleteSourceSenderFlow.collect { sender ->
            securityController.markLaunchingSystemPicker()
            runCatching {
                deleteSourceLauncher.launch(IntentSenderRequest.Builder(sender).build())
            }
        }
    }

    // 相册选择器与媒体权限配合（仅当开启“导入后清理原文件”时用于精准定位系统相册原图）
    val visualMediaPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importPickedUris(uris, importTargetFolderId)
        }
    }

    val mediaReadPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        securityController.markLaunchingSystemPicker()
        visualMediaPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
        )
    }

    fun launchPhotoPickerWithOptionalCleanupPerm() {
        if (settings.deleteSourceAfterImport) {
            val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
            } else {
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            val allGranted = perms.all {
                ContextCompat.checkSelfPermission(activity, it) == PackageManager.PERMISSION_GRANTED
            }
            if (!allGranted) {
                securityController.markLaunchingSystemPicker()
                mediaReadPermissionLauncher.launch(perms)
                return
            }
        }
        securityController.markLaunchingSystemPicker()
        visualMediaPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
        )
    }

    // 文件多选导入
    val openDocumentsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importPickedUris(uris, importTargetFolderId)
        }
    }

    // SAF 文件夹选择（用于导入整目录 / 导出到外部文件夹或 U 盘）
    val documentTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        val action = pendingTreeAction
        pendingTreeAction = null
        if (treeUri != null && action != null) {
            when (action) {
                is ExternalTreeAction.ImportFolder -> {
                    viewModel.importFolderTree(treeUri, action.targetParentId)
                }

                is ExternalTreeAction.ExportItems -> {
                    viewModel.exportToExternalTree(treeUri, action.mediaIds, null)
                }

                is ExternalTreeAction.ExportFolderTree -> {
                    viewModel.exportToExternalTree(treeUri, emptyList(), action.folderId)
                }
            }
        }
    }

    // 完整备份包导出与恢复
    val createBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { destUri ->
        if (destUri != null) {
            viewModel.createFullBackup(destUri)
        }
    }

    val restoreBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { srcUri ->
        if (srcUri != null) {
            viewModel.restoreFullBackup(srcUri)
        }
    }

    val activeMediaMap = remember(allActiveMedia) {
        allActiveMedia.associateBy { it.item.id }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 主界面与底部四栏导航
        Scaffold(
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = currentTab == MainTab.TIMELINE,
                        onClick = { viewModel.selectTab(MainTab.TIMELINE) },
                        icon = { Icon(Icons.Outlined.PhotoLibrary, contentDescription = null) },
                        label = { Text(MainTab.TIMELINE.label) }
                    )
                    NavigationBarItem(
                        selected = currentTab == MainTab.FOLDERS,
                        onClick = { viewModel.selectTab(MainTab.FOLDERS) },
                        icon = { Icon(Icons.Outlined.Folder, contentDescription = null) },
                        label = { Text(MainTab.FOLDERS.label) }
                    )
                    NavigationBarItem(
                        selected = currentTab == MainTab.TAGS,
                        onClick = { viewModel.selectTab(MainTab.TAGS) },
                        icon = { Icon(Icons.AutoMirrored.Outlined.Label, contentDescription = null) },
                        label = { Text(MainTab.TAGS.label) }
                    )
                    val hasNewUpdate = when (updateState) {
                        is UpdateUiState.Available,
                        is UpdateUiState.Downloading,
                        is UpdateUiState.Verifying,
                        is UpdateUiState.ReadyToInstall -> true
                        is UpdateUiState.Error -> (updateState as UpdateUiState.Error).release != null
                        else -> false
                    }
                    NavigationBarItem(
                        selected = currentTab == MainTab.MORE,
                        onClick = { viewModel.selectTab(MainTab.MORE) },
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (hasNewUpdate) {
                                        Badge()
                                    }
                                }
                            ) {
                                Icon(Icons.Outlined.MoreHoriz, contentDescription = null)
                            }
                        },
                        label = { Text(MainTab.MORE.label) }
                    )
                }
            }
        ) { rootPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = rootPadding.calculateBottomPadding())
            ) {
                when (currentTab) {
                    MainTab.TIMELINE -> {
                        TimelineScreen(
                            timelineItems = timelineMedia,
                            settings = settings,
                            storage = viewModel.storage,
                            selectedIds = selectedIds,
                            onToggleSelect = viewModel::toggleSelectItem,
                            onSelectAll = viewModel::selectAllItems,
                            onClearSelection = viewModel::clearSelection,
                            onOpenImportSheet = {
                                importTargetFolderId = null
                                showImportSheet = true
                            },
                            onOpenSortSheet = { showSortSheet = true },
                            onColumnsChange = viewModel::setGridColumns,
                            onOpenMedia = viewModel::openMediaViewer,
                            onPlayVideosInList = viewModel::playVideoList,
                            onBatchFavorite = { viewModel.toggleBatchFavorite(selectedIds.toList()) },
                            onBatchTag = { taggingMediaIds = selectedIds.toList() },
                            onBatchMove = { movingMediaIds = selectedIds.toList() },
                            onBatchExport = { exportingMediaIds = selectedIds.toList() },
                            onBatchTrash = { viewModel.moveItemsToTrash(selectedIds.toList()) }
                        )
                    }

                    MainTab.FOLDERS -> {
                        FoldersScreen(
                            allFolders = allFolders,
                            allMedia = allActiveMedia,
                            currentFolderId = currentFolderId,
                            onNavigateFolder = viewModel::navigateFolder,
                            settings = settings,
                            storage = viewModel.storage,
                            selectedIds = selectedIds,
                            onToggleSelect = viewModel::toggleSelectItem,
                            onSelectAll = viewModel::selectAllItems,
                            onClearSelection = viewModel::clearSelection,
                            onCreateFolder = viewModel::createFolder,
                            onRenameFolder = viewModel::renameFolder,
                            onToggleFolderHideFromTimeline = viewModel::setFolderHideFromTimeline,
                            onExportFolder = { fid ->
                                pendingTreeAction = ExternalTreeAction.ExportFolderTree(fid)
                                securityController.markLaunchingSystemPicker()
                                documentTreeLauncher.launch(null)
                            },
                            onDeleteFolder = viewModel::deleteFolder,
                            onOpenImportToCurrentFolder = {
                                importTargetFolderId = currentFolderId
                                showImportSheet = true
                            },
                            onOpenSortSheet = { showSortSheet = true },
                            onColumnsChange = viewModel::setGridColumns,
                            onOpenMedia = viewModel::openMediaViewer,
                            onPlayVideosInList = viewModel::playVideoList,
                            onBatchFavorite = { viewModel.toggleBatchFavorite(selectedIds.toList()) },
                            onBatchTag = { taggingMediaIds = selectedIds.toList() },
                            onBatchMove = { movingMediaIds = selectedIds.toList() },
                            onBatchExport = { exportingMediaIds = selectedIds.toList() },
                            onBatchTrash = { viewModel.moveItemsToTrash(selectedIds.toList()) }
                        )
                    }

                    MainTab.TAGS -> {
                        TagsFavoritesScreen(
                            allMedia = allActiveMedia,
                            tags = tags,
                            settings = settings,
                            storage = viewModel.storage,
                            selectedIds = selectedIds,
                            onToggleSelect = viewModel::toggleSelectItem,
                            onSelectAll = viewModel::selectAllItems,
                            onClearSelection = viewModel::clearSelection,
                            onCreateTag = viewModel::createTag,
                            onDeleteTag = viewModel::deleteTag,
                            onOpenSortSheet = { showSortSheet = true },
                            onColumnsChange = viewModel::setGridColumns,
                            onOpenMedia = viewModel::openMediaViewer,
                            onPlayVideosInList = viewModel::playVideoList,
                            onBatchFavorite = { viewModel.toggleBatchFavorite(selectedIds.toList()) },
                            onBatchTag = { taggingMediaIds = selectedIds.toList() },
                            onBatchMove = { movingMediaIds = selectedIds.toList() },
                            onBatchExport = { exportingMediaIds = selectedIds.toList() },
                            onBatchTrash = { viewModel.moveItemsToTrash(selectedIds.toList()) }
                        )
                    }

                    MainTab.MORE -> {
                        val videoCount = remember(allActiveMedia) { allActiveMedia.count { it.item.isVideo } }
                        val totalBytes = remember(allActiveMedia) { allActiveMedia.sumOf { it.item.sizeBytes } }
                        val trashBytes = remember(trashedMedia) { trashedMedia.sumOf { it.item.sizeBytes } }

                        MoreScreen(
                            activeMediaCount = allActiveMedia.size,
                            activeVideoCount = videoCount,
                            activeImageCount = allActiveMedia.size - videoCount,
                            activeTotalBytes = totalBytes,
                            trashedCount = trashedMedia.size,
                            trashedBytes = trashBytes,
                            lanStatus = lanStatus,
                            settings = settings,
                            currentVersionTag = viewModel.updateManager.currentTag,
                            updateState = updateState,
                            onOpenLanTransfer = { viewModel.openOverlay(OverlayRoute.LanTransfer) },
                            onOpenRecycleBin = { viewModel.openOverlay(OverlayRoute.RecycleBin) },
                            onCreateFullBackup = {
                                val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                                securityController.markLaunchingSystemPicker()
                                createBackupLauncher.launch("MoPhotos_备份_$stamp.zip")
                            },
                            onRestoreFullBackup = {
                                securityController.markLaunchingSystemPicker()
                                restoreBackupLauncher.launch(
                                    arrayOf("application/zip", "application/octet-stream", "*/*")
                                )
                            },
                            onToggleBiometricLock = { enable ->
                                if (enable) {
                                    if (!securityController.canUseSystemCredential(activity)) {
                                        viewModel.showMessage("请先在系统设置中开启锁屏密码或指纹")
                                    } else {
                                        securityController.requestUnlock(activity) { passed ->
                                            if (passed) {
                                                viewModel.setBiometricLockEnabled(true)
                                            }
                                        }
                                    }
                                } else {
                                    viewModel.setBiometricLockEnabled(false)
                                }
                            },
                            onToggleCalculatorDisguise = { enable ->
                                if (enable) {
                                    calculatorPinEditingExisting = false
                                } else {
                                    viewModel.disableCalculatorDisguise()
                                }
                            },
                            onEditCalculatorPin = {
                                calculatorPinEditingExisting = true
                            },
                            onTogglePreventScreenshot = viewModel::setPreventScreenshot,
                            onToggleDeleteSourceDefault = viewModel::setDeleteSourceAfterImport,
                            onOpenUpdateSheet = {
                                showUpdateSheet = true
                                if (updateState is UpdateUiState.Idle || updateState is UpdateUiState.UpToDate) {
                                    viewModel.checkForUpdatesManual()
                                }
                            }
                        )
                    }
                }

                // 后台导入/导出/备份实时进度浮条
                activeProgress?.let { prog ->
                    ImportProgressBanner(
                        progress = prog,
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }
            }
        }

        // 全屏子页面与观看器覆盖层
        when (val route = overlayRoute) {
            OverlayRoute.None -> Unit

            OverlayRoute.RecycleBin -> {
                RecycleBinScreen(
                    trashedItems = trashedMedia,
                    gridColumns = settings.gridColumns,
                    onColumnsChange = viewModel::setGridColumns,
                    storage = viewModel.storage,
                    onBack = viewModel::closeOverlay,
                    onRestoreIds = viewModel::restoreItemsFromTrash,
                    onPermanentDeleteIds = viewModel::permanentlyDeleteItems,
                    onEmptyTrash = viewModel::emptyRecycleBin
                )
            }

            OverlayRoute.LanTransfer -> {
                LanTransferScreen(
                    status = lanStatus,
                    onStartServer = viewModel::startLanServer,
                    onStopServer = viewModel::stopLanServer,
                    onCopiedAddress = { viewModel.showMessage("地址已复制") },
                    onBack = viewModel::closeOverlay
                )
            }

            is OverlayRoute.VideoViewer -> {
                val livePlaylist = remember(route.orderedIds, activeMediaMap) {
                    route.orderedIds.mapNotNull { activeMediaMap[it] }
                }
                VideoPlayerScreen(
                    playlist = livePlaylist,
                    initialMediaId = route.initialMediaId,
                    playMode = settings.videoPlayMode,
                    storage = viewModel.storage,
                    onPlayModeChange = viewModel::setVideoPlayMode,
                    onSavePosition = viewModel::saveVideoPosition,
                    onToggleFavorite = viewModel::toggleSingleFavorite,
                    onOpenTagDialog = { mediaId -> taggingMediaIds = listOf(mediaId) },
                    onTrashItem = { mediaId -> viewModel.moveItemsToTrash(listOf(mediaId)) },
                    onClose = viewModel::closeOverlay
                )
            }

            is OverlayRoute.ImageViewer -> {
                val liveImages = remember(route.orderedIds, activeMediaMap) {
                    route.orderedIds.mapNotNull { activeMediaMap[it] }
                }
                ImageViewerScreen(
                    mediaContextList = liveImages,
                    initialMediaId = route.initialMediaId,
                    startSlideshowImmediately = route.startSlideshow,
                    settings = settings,
                    storage = viewModel.storage,
                    onToggleVerticalMode = viewModel::setImageVerticalMode,
                    onUpdateSlideshowConfig = viewModel::setSlideshowConfig,
                    onToggleFavorite = viewModel::toggleSingleFavorite,
                    onOpenTagDialog = { mediaId -> taggingMediaIds = listOf(mediaId) },
                    onExportSingleToGallery = { mediaId -> viewModel.exportToGallery(listOf(mediaId)) },
                    onTrashItem = { mediaId -> viewModel.moveItemsToTrash(listOf(mediaId)) },
                    onClose = viewModel::closeOverlay
                )
            }
        }

        // 全局轻量提示：渲染在所有全屏子页面之上，确保局域网传输、回收站和观看器内提示始终可见
        val snackbarBottomPadding = when (overlayRoute) {
            OverlayRoute.None -> 84.dp
            OverlayRoute.LanTransfer, OverlayRoute.RecycleBin -> 12.dp
            is OverlayRoute.ImageViewer, is OverlayRoute.VideoViewer -> 84.dp
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = snackbarBottomPadding)
        )

        // 全局弹窗：导入菜单、排序菜单、移动目录、打标签、导出方式
        if (showImportSheet) {
            ImportActionBottomSheet(
                deleteSourceAfterImport = settings.deleteSourceAfterImport,
                onToggleDeleteSource = viewModel::setDeleteSourceAfterImport,
                onPickVisualMedia = { launchPhotoPickerWithOptionalCleanupPerm() },
                onPickDocuments = {
                    securityController.markLaunchingSystemPicker()
                    openDocumentsLauncher.launch(arrayOf("image/*", "video/*"))
                },
                onPickFolder = {
                    pendingTreeAction = ExternalTreeAction.ImportFolder(importTargetFolderId)
                    securityController.markLaunchingSystemPicker()
                    documentTreeLauncher.launch(null)
                },
                onDismiss = { showImportSheet = false }
            )
        }

        if (showSortSheet) {
            SortBottomSheet(
                currentField = settings.sortField,
                ascending = settings.sortAscending,
                gridColumns = settings.gridColumns,
                onSelectSort = viewModel::setSort,
                onColumnsChange = viewModel::setGridColumns,
                onDismiss = { showSortSheet = false }
            )
        }

        if (showUpdateSheet) {
            AppUpdateBottomSheet(
                state = updateState,
                currentTag = viewModel.updateManager.currentTag,
                onStartUpdate = viewModel::startAppUpdate,
                onCancelDownload = viewModel::cancelAppUpdateDownload,
                onRetryCheck = viewModel::checkForUpdatesManual,
                onRequestInstallPermission = {
                    securityController.markLaunchingSystemPicker()
                    runCatching {
                        unknownSourcesLauncher.launch(
                            AppUpdateManager.buildUnknownSourcesSettingsIntent(activity)
                        )
                    }.onFailure {
                        viewModel.showMessage("无法打开安装权限设置")
                    }
                },
                onDismiss = { showUpdateSheet = false }
            )
        }

        movingMediaIds?.let { ids ->
            FolderPickerDialog(
                title = "移动 ${ids.size} 项到文件夹",
                folders = allFolders,
                onSelectFolder = { targetId ->
                    movingMediaIds = null
                    viewModel.moveItemsToFolder(ids, targetId)
                },
                onCreateNewFolder = { parentId, name ->
                    viewModel.createFolder(parentId, name)
                },
                onDismiss = { movingMediaIds = null }
            )
        }

        taggingMediaIds?.let { ids ->
            val initialTags = remember(ids, activeMediaMap) {
                if (ids.size == 1) {
                    activeMediaMap[ids.first()]?.tags?.map { it.id }?.toSet().orEmpty()
                } else {
                    emptySet()
                }
            }
            TagAssignmentDialog(
                allTags = tags,
                initialSelectedTagIds = initialTags,
                isSingleItemMode = ids.size == 1,
                onAddTagByName = { name -> viewModel.addTagByNameToMedia(ids, name) },
                onToggleTag = { tagId, attach -> viewModel.setTagForMedia(ids, tagId, attach) },
                onDismiss = {
                    taggingMediaIds = null
                    viewModel.clearSelection()
                }
            )
        }

        exportingMediaIds?.let { ids ->
            ExportChoiceDialog(
                title = "导出所选 ${ids.size} 项",
                onExportToGallery = {
                    exportingMediaIds = null
                    viewModel.exportToGallery(ids)
                },
                onExportToFolder = {
                    exportingMediaIds = null
                    pendingTreeAction = ExternalTreeAction.ExportItems(ids)
                    securityController.markLaunchingSystemPicker()
                    documentTreeLauncher.launch(null)
                },
                onDismiss = { exportingMediaIds = null }
            )
        }

        calculatorPinEditingExisting?.let { isModifying ->
            CalculatorPinSetupDialog(
                isModifyingExisting = isModifying,
                initialPin = if (isModifying) settings.calculatorSecretPin else "",
                onConfirmPin = { newPin ->
                    calculatorPinEditingExisting = null
                    if (isModifying) {
                        viewModel.updateCalculatorPin(newPin)
                    } else {
                        viewModel.enableCalculatorDisguise(newPin)
                    }
                },
                onDismiss = { calculatorPinEditingExisting = null }
            )
        }

        // 最顶层：计算器伪装层 / 隐私防窥遮罩与系统生物识别解锁界面
        if (!isSecurityInitialized) {
            PrivacyLockOverlay(
                isLocked = false,
                onUnlockClick = {}
            )
        } else if (isCalculatorLocked) {
            CalculatorDecoyOverlay(
                secretPin = settings.calculatorSecretPin,
                onSecretPinMatched = { securityController.unlockCalculatorDecoy(activity) },
                onExitApp = { activity.moveTaskToBack(true) }
            )
        } else if (isLocked || isInBackgroundShield) {
            PrivacyLockOverlay(
                isLocked = isLocked,
                onUnlockClick = { securityController.requestUnlock(activity) }
            )
        }
    }
}
