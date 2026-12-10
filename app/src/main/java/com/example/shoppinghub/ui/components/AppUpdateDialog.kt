package com.example.shoppinghub.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.shoppinghub.data.update.AppUpdate
import com.example.shoppinghub.ui.theme.*

@Composable
fun AppUpdateDialog(
    update: AppUpdate,
    currentVersionName: String,
    isDownloading: Boolean,
    progressPercent: Int?,
    isDownloaded: Boolean,
    status: String,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
    onIgnore: () -> Unit,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val progress by animateFloatAsState((progressPercent ?: 0).coerceIn(0, 100) / 100f, tween(220), label = "updateProgress")
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(22.dp), color = colors.sheetBg, border = appleGlassBorder(colors)) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("应用更新", color = colors.blue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text("发现新版本", color = colors.ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Surface(color = colors.accent.copy(alpha = 0.12f), shape = RoundedCornerShape(50)) {
                    Text("v$currentVersionName → v${update.versionName}", Modifier.padding(horizontal = 12.dp, vertical = 6.dp), color = colors.accent, fontSize = 12.sp)
                }
                Surface(shape = RoundedCornerShape(16.dp), color = colors.surfaceElevated, border = appleGlassBorder(colors)) {
                    Column(Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("更新内容", color = colors.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(update.releaseNotes.ifBlank { "优化使用体验，修复已知问题，提升应用稳定性。" }, color = colors.secondaryInk, fontSize = 13.sp)
                    }
                }
                if (isDownloading) {
                    if (progressPercent == null || progressPercent < 0) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = colors.accent, trackColor = colors.divider)
                    } else {
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = colors.accent, trackColor = colors.divider)
                    }
                    Text(if (progressPercent != null && progressPercent >= 0) "下载中 $progressPercent%" else "正在连接下载…", color = colors.mutedInk, fontSize = 12.sp)
                } else if (status.isNotBlank()) {
                    Text(status, color = if (status.contains("失败")) colors.rose else colors.mutedInk, fontSize = 12.sp)
                }
                LinearButton(onClick = { if (isDownloaded) onInstall() else onDownload() }, enabled = !isDownloading, modifier = Modifier.fillMaxWidth()) {
                    Text(if (isDownloading) "下载中…" else if (isDownloaded) "立即安装" else "立即更新", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
                LinearGhostButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("暂不更新", color = colors.ink) }
                TextButton(onClick = { LinearHaptics.tick(view); onIgnore() }, modifier = Modifier.fillMaxWidth()) {
                    Text("不再提醒", color = colors.mutedInk)
                }
            }
        }
    }
}
