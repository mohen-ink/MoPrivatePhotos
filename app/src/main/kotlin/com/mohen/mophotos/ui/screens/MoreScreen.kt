package com.mohen.mophotos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.RestorePage
import androidx.compose.material.icons.outlined.ScreenLockPortrait
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mohen.mophotos.data.prefs.UserSettings
import com.mohen.mophotos.lan.LanServerStatus
import com.mohen.mophotos.update.UpdateUiState
import com.mohen.mophotos.util.Formatters
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoreScreen(
    activeMediaCount: Int,
    activeVideoCount: Int,
    activeImageCount: Int,
    activeTotalBytes: Long,
    trashedCount: Int,
    trashedBytes: Long,
    lanStatus: LanServerStatus,
    settings: UserSettings,
    currentVersionTag: String,
    updateState: UpdateUiState,
    onOpenLanTransfer: () -> Unit,
    onOpenRecycleBin: () -> Unit,
    onCreateFullBackup: () -> Unit,
    onRestoreFullBackup: () -> Unit,
    onToggleBiometricLock: (Boolean) -> Unit,
    onToggleCalculatorDisguise: (Boolean) -> Unit,
    onEditCalculatorPin: () -> Unit,
    onTogglePreventScreenshot: (Boolean) -> Unit,
    onToggleDeleteSourceDefault: (Boolean) -> Unit,
    onOpenUpdateSheet: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("更多") })
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
        ) {
            // 简洁媒体库存储概览卡片
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "已收纳 $activeMediaCount 项",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = Formatters.formatBytes(activeTotalBytes),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "视频 $activeVideoCount · 图片 $activeImageCount",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 传输与数据管理
            ListItem(
                leadingContent = { Icon(Icons.Outlined.Wifi, contentDescription = null) },
                headlineContent = { Text("局域网 Wi-Fi 传输") },
                supportingContent = if (lanStatus.isRunning) {
                    { Text("运行中 · ${lanStatus.baseUrl}") }
                } else null,
                trailingContent = {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
                },
                modifier = Modifier.clickable(onClick = onOpenLanTransfer)
            )

            ListItem(
                leadingContent = { Icon(Icons.Outlined.Backup, contentDescription = null) },
                headlineContent = { Text("生成完整备份包") },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
                },
                modifier = Modifier.clickable(onClick = onCreateFullBackup)
            )

            ListItem(
                leadingContent = { Icon(Icons.Outlined.RestorePage, contentDescription = null) },
                headlineContent = { Text("从备份包恢复") },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
                },
                modifier = Modifier.clickable(onClick = onRestoreFullBackup)
            )

            ListItem(
                leadingContent = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null) },
                headlineContent = { Text("回收站") },
                supportingContent = if (trashedCount > 0) {
                    { Text("$trashedCount 项 · ${Formatters.formatBytes(trashedBytes)}") }
                } else null,
                trailingContent = {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
                },
                modifier = Modifier.clickable(onClick = onOpenRecycleBin)
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            // 隐私与偏好开关（不堆砌冗余解释小字）
            ListItem(
                leadingContent = { Icon(Icons.Outlined.Calculate, contentDescription = null) },
                headlineContent = { Text("计算器伪装") },
                supportingContent = if (settings.calculatorDisguiseEnabled) {
                    { Text("已开启 · 点击可修改解锁密码") }
                } else null,
                trailingContent = {
                    Switch(
                        checked = settings.calculatorDisguiseEnabled,
                        onCheckedChange = onToggleCalculatorDisguise
                    )
                },
                modifier = if (settings.calculatorDisguiseEnabled) {
                    Modifier.clickable(onClick = onEditCalculatorPin)
                } else {
                    Modifier
                }
            )

            ListItem(
                leadingContent = { Icon(Icons.Outlined.Fingerprint, contentDescription = null) },
                headlineContent = { Text("指纹与锁屏验证") },
                trailingContent = {
                    Switch(
                        checked = settings.biometricLockEnabled,
                        onCheckedChange = onToggleBiometricLock
                    )
                }
            )

            ListItem(
                leadingContent = { Icon(Icons.Outlined.ScreenLockPortrait, contentDescription = null) },
                headlineContent = { Text("禁止截屏与录屏") },
                trailingContent = {
                    Switch(
                        checked = settings.preventScreenshot,
                        onCheckedChange = onTogglePreventScreenshot
                    )
                }
            )

            ListItem(
                headlineContent = { Text("导入后默认清理原文件") },
                trailingContent = {
                    Switch(
                        checked = settings.deleteSourceAfterImport,
                        onCheckedChange = onToggleDeleteSourceDefault
                    )
                }
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            val hasNewUpdate = when (updateState) {
                is UpdateUiState.Available,
                is UpdateUiState.Downloading,
                is UpdateUiState.Verifying,
                is UpdateUiState.ReadyToInstall -> true
                is UpdateUiState.Error -> updateState.release != null
                else -> false
            }

            ListItem(
                leadingContent = { Icon(Icons.Outlined.SystemUpdate, contentDescription = null) },
                headlineContent = { Text("版本与更新") },
                supportingContent = {
                    when (updateState) {
                        is UpdateUiState.Available -> {
                            Text(
                                text = "发现新版本 ${updateState.release.tagName}",
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        is UpdateUiState.Downloading -> {
                            val pctText = if (updateState.totalBytes > 0L) {
                                val pct = ((updateState.downloadedBytes.toFloat() / updateState.totalBytes.toFloat()) * 100f)
                                    .roundToInt()
                                    .coerceIn(0, 100)
                                " · $pct%"
                            } else ""
                            Text(
                                text = "正在下载 ${updateState.release.tagName}$pctText",
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        is UpdateUiState.Verifying -> {
                            Text(
                                text = "正在校验安装包…",
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        is UpdateUiState.ReadyToInstall -> {
                            Text(
                                text = "${updateState.release.tagName} 已就绪，点击安装",
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        is UpdateUiState.Error -> {
                            if (updateState.release != null) {
                                Text(
                                    text = "发现新版本 ${updateState.release.tagName}",
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else {
                                Text("当前版本 $currentVersionTag")
                            }
                        }

                        else -> {
                            Text("当前版本 $currentVersionTag")
                        }
                    }
                },
                trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (hasNewUpdate) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .background(MaterialTheme.colorScheme.primary, CircleShape)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Icon(
                            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = null
                        )
                    }
                },
                modifier = Modifier.clickable(onClick = onOpenUpdateSheet)
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
