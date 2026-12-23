package shuting.top.pifu.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import shuting.top.pifu.AppViewModel

/**
 * v0.1.3: crisp LiquidGlass update dialog that pops up automatically on launch (or after a
 * manual 检查更新) whenever remote.versionCode > BuildConfig.VERSION_CODE.
 * Shows 发现新版本 vX.Y.Z, structured release notes (更新 / 修复 / 优化), 立即更新 / 稍后,
 * a download progress bar, SHA-256 verification and the system in-place installer.
 */
@Composable
fun UpdateDialogOverlay(vm: AppViewModel) {
    if (!vm.updateDialogOpen) return
    val m = vm.updateManifest ?: return
    if (m.versionCode <= vm.currentVersionCode) return
    BackHandler(enabled = !vm.downloading) { vm.updateDialogOpen = false }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x66101A2E))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { if (!vm.downloading) vm.updateDialogOpen = false }
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { },
                ),
            shape = RoundedCornerShape(Space.CardRadius),
            fillOverride = Color(0xF7FFFDF8),
            contentPadding = PaddingValues(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("发现新版本 v${m.versionName}", style = T.CardTitle.copy(fontSize = 17.sp))
                    Text(
                        "当前 v${vm.currentVersionName} → 新版本 v${m.versionName}（${m.versionCode}）" +
                            if (m.publishedAt.isNotBlank()) " · ${m.publishedAt}" else "",
                        style = T.Caption,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(0x1F1E2430))
                        .clickable(enabled = !vm.downloading) { vm.updateDialogOpen = false },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("×", color = P.Ink, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                }
            }
            Spacer(Modifier.height(10.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (m.notes.added.isNotEmpty()) UpdateNotesBlock("更新", m.notes.added, P.Success)
                if (m.notes.fixes.isNotEmpty()) UpdateNotesBlock("修复", m.notes.fixes, P.Peach)
                if (m.notes.improvements.isNotEmpty()) UpdateNotesBlock("优化", m.notes.improvements, P.Aqua)
                if (m.notes.added.isEmpty() && m.notes.fixes.isEmpty() && m.notes.improvements.isEmpty()) {
                    Text(
                        "新版本已发布，建议立即更新以获得最新的修复与功能。",
                        style = T.Body.copy(fontSize = 12.5.sp),
                    )
                }
            }
            if (vm.downloading) {
                Spacer(Modifier.height(12.dp))
                val frac = (vm.downloadProgress / 100f).coerceIn(0f, 1f)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0x33FFFFFF)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(frac)
                            .height(10.dp)
                            .clip(RoundedCornerShape(50))
                            .background(P.Aqua),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "正在下载 APK… ${vm.downloadProgress}%（完成后自动校验 SHA-256 并打开系统安装器）",
                    style = T.Caption,
                )
            } else {
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    GlassButton(
                        text = "稍后",
                        onClick = { vm.updateDialogOpen = false },
                        modifier = Modifier.weight(1f),
                        height = 44.dp,
                    )
                    GlassButton(
                        text = "立即更新",
                        onClick = { vm.downloadAndInstall() },
                        modifier = Modifier.weight(1f),
                        primary = true,
                        height = 44.dp,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text("下载后校验 SHA-256，并用同一永久签名直接覆盖安装，无需卸载。", style = T.Tiny)
            }
            vm.updateError?.let {
                Spacer(Modifier.height(8.dp))
                NoticeBanner(it, tone = 3)
            }
            if (!vm.downloading && vm.updateMessage != null && vm.updateMessageTone != 0) {
                Spacer(Modifier.height(8.dp))
                NoticeBanner(vm.updateMessage!!, tone = vm.updateMessageTone)
            }
        }
    }
}

@Composable
private fun UpdateNotesBlock(label: String, lines: List<String>, tint: Color) {
    Spacer(Modifier.height(6.dp))
    Text(label, style = T.Caption.copy(color = tint, fontWeight = FontWeight.SemiBold))
    lines.forEach { line ->
        Text("· $line", style = T.Body.copy(fontSize = 12.sp, color = P.InkDim))
    }
}
