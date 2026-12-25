package com.mohen.mophotos.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.RestorePage
import androidx.compose.material.icons.outlined.ScreenLockPortrait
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mohen.mophotos.data.prefs.UserSettings
import com.mohen.mophotos.lan.LanServerStatus
import com.mohen.mophotos.util.Formatters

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
    onOpenLanTransfer: () -> Unit,
    onOpenRecycleBin: () -> Unit,
    onCreateFullBackup: () -> Unit,
    onRestoreFullBackup: () -> Unit,
    onToggleBiometricLock: (Boolean) -> Unit,
    onTogglePreventScreenshot: (Boolean) -> Unit,
    onToggleDeleteSourceDefault: (Boolean) -> Unit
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

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
