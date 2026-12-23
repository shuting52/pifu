package shuting.top.pifu.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import shuting.top.pifu.AppViewModel
import shuting.top.pifu.model.MuseImageModel
import shuting.top.pifu.net.AppUpdater

@Composable
fun SettingsTab(vm: AppViewModel) {
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = Space.OuterH, end = Space.OuterH, top = 6.dp, bottom = Space.BottomPad),
        verticalArrangement = Arrangement.spacedBy(Space.CardGap),
    ) {
        item { MuseAccountCard(vm) }
        item { ModelCard(vm) }
        item { ApiKeyCard(vm) }
        item { BackdropCard(vm) }
        item { UpdateCard(vm) }
        item { SigningCard(vm) }
        item { Spacer(Modifier.height(4.dp)) }
    }
}

@Composable
private fun MuseAccountCard(vm: AppViewModel) {
    val acc = vm.activeAccount()
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Space.CardPad)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Muse 账号（主通道）", style = T.CardTitle)
                Text("登录后直接用账号自己的会话调用 muse-image-2.0，无需 API Key，支持多账号池。", style = T.Caption)
            }
            PillBadge("${vm.accounts.size} 个账号", tint = P.Aqua, bg = P.Aqua.copy(alpha = 0.14f))
        }
        Spacer(Modifier.height(10.dp))
        if (acc != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0x1FFFFFFF))
                    .border(1.dp, P.Success.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
                    .padding(11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(P.Aqua.copy(alpha = 0.22f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        (acc.email.firstOrNull() ?: 'M').uppercase(),
                        fontWeight = FontWeight.Bold, color = P.Aqua, fontSize = 14.sp,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(acc.email.ifBlank { "待读取邮箱" }, style = T.CardTitle.copy(fontSize = 13.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("当前账号 · 保存于 ${shuting.top.pifu.platform.AccountStore.formatTime(acc.savedAt)}", style = T.Caption)
                }
                Dot(P.Success)
            }
        } else {
            NoticeBanner("还没有登录 Muse 账号。点下面「登录新账号」在 muse.ai 登录页完成邮箱验证码登录即可。", tone = 2)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            GlassButton("账号池", onClick = { vm.accountSheetOpen = true }, modifier = Modifier.weight(1f), height = 42.dp)
            GlassButton("登录新账号", onClick = { vm.openLogin() }, modifier = Modifier.weight(1f), primary = true, height = 42.dp)
        }
    }
}

@Composable
private fun ModelCard(vm: AppViewModel) {
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Space.CardPad)) {
        Text("生图模型", style = T.CardTitle)
        Text("默认严格使用 muse-image-2.0（Muse Image 2）；muse-image-1.0 仅作为可选备用。", style = T.Caption)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            MuseImageModel.entries.forEach { model ->
                PillChip(
                    text = model.label,
                    selected = vm.imageModel == model,
                    onClick = { vm.selectImageModel(model) },
                    modifier = Modifier.weight(1f),
                    tint = P.Violet,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("当前模型 ID：${vm.imageModel.id}", style = T.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ApiKeyCard(vm: AppViewModel) {
    val ctx = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf(vm.apiKey) }
    var base by remember { mutableStateOf(vm.apiBaseUrl) }
    var model by remember { mutableStateOf(vm.apiModel) }
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Space.CardPad)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("API Key 备用通道（可选）", style = T.CardTitle)
                Text(
                    if (vm.apiKey.isBlank()) "未配置 · 登录 Muse 账号后完全不需要填" else "已配置 · 仅在未登录 Muse 账号时使用",
                    style = T.Caption,
                )
            }
            SoftButton(
                text = if (expanded) "收起 ▴" else "展开 ▾",
                onClick = { expanded = !expanded },
                height = 30.dp,
            )
        }
        if (expanded) {
            Spacer(Modifier.height(10.dp))
            Text("API Key（加密保存，仅存本机）", style = T.Caption)
            Spacer(Modifier.height(5.dp))
            GlassTextField(
                value = key,
                onValueChange = { key = it },
                placeholder = "留空表示不使用 API 备用通道",
                isPassword = true,
                singleLine = true,
            )
            Spacer(Modifier.height(8.dp))
            Text("Base URL", style = T.Caption)
            Spacer(Modifier.height(5.dp))
            GlassTextField(value = base, onValueChange = { base = it }, placeholder = "https://api.meta.ai/v1", singleLine = true)
            Spacer(Modifier.height(8.dp))
            Text("API 模型 ID", style = T.Caption)
            Spacer(Modifier.height(5.dp))
            GlassTextField(value = model, onValueChange = { model = it }, placeholder = "muse-image-2.0", singleLine = true)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                GlassButton("保存", onClick = { vm.saveApiSettings(key, base, model) }, modifier = Modifier.weight(1f), primary = true, height = 40.dp)
                GlassButton("打开 dev.meta.ai", onClick = {
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://dev.meta.ai/")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }, modifier = Modifier.weight(1f), height = 40.dp)
            }
            Spacer(Modifier.height(6.dp))
            Text("备用通道直接请求 {Base URL}/images/generations（Bearer API Key），实测地址见 https://dev.meta.ai/ 。", style = T.Tiny)
        }
    }
}

@Composable
private fun BackdropCard(vm: AppViewModel) {
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Space.CardPad)) {
        Text("外观", style = T.CardTitle)
        Text("LiquidGlass 明亮液态玻璃主题 · 背景可切换（两种都是明亮透彻的浅色背景，深色文字更易读；玻璃卡片采样软件磨砂模糊背景，所有安卓版本一致）。", style = T.Caption)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            PillChip("明亮晴空沙丘", selected = vm.backdrop == 0, onClick = { vm.chooseBackdrop(0) }, modifier = Modifier.weight(1f), tint = P.Aqua)
            PillChip("柔光极光（浅彩）", selected = vm.backdrop == 1, onClick = { vm.chooseBackdrop(1) }, modifier = Modifier.weight(1f), tint = P.Violet)
        }
    }
}

@Composable
private fun UpdateCard(vm: AppViewModel) {
    val ctx = LocalContext.current
    var urlText by remember { mutableStateOf(vm.updateUrl) }
    var editingUrl by remember { mutableStateOf(false) }
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Space.CardPad)) {
        Text("版本与更新", style = T.CardTitle)
        Spacer(Modifier.height(8.dp))
        KeyValueRow("当前版本", "v${vm.currentVersionName}（versionCode ${vm.currentVersionCode}）")
        KeyValueRow("更新地址", vm.updateUrl)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            GlassButton(
                text = if (vm.updateChecking) "正在检查…" else "检查更新",
                onClick = { vm.checkUpdate() },
                modifier = Modifier.weight(1f),
                height = 40.dp,
                primary = true,
                enabled = !vm.updateChecking && !vm.downloading,
            )
            GlassButton(
                text = if (editingUrl) "收起地址" else "自定义更新地址",
                onClick = { editingUrl = !editingUrl },
                modifier = Modifier.weight(1f),
                height = 40.dp,
            )
        }
        if (editingUrl) {
            Spacer(Modifier.height(8.dp))
            GlassTextField(value = urlText, onValueChange = { urlText = it }, placeholder = "https://…/version.json", singleLine = false, minLines = 2)
            Spacer(Modifier.height(6.dp))
            GlassButton("保存更新地址", onClick = { vm.saveUpdateUrl(urlText); editingUrl = false }, modifier = Modifier.fillMaxWidth(), height = 36.dp)
        }
        vm.updateMessage?.let {
            Spacer(Modifier.height(9.dp))
            NoticeBanner(it, tone = vm.updateMessageTone)
        }
        vm.updateError?.let {
            Spacer(Modifier.height(9.dp))
            NoticeBanner(it, tone = 3)
        }
        val m = vm.updateManifest
        if (m != null && m.versionCode > vm.currentVersionCode) {
            Spacer(Modifier.height(10.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0x1F000000))
                    .padding(11.dp),
            ) {
                Text("v${m.versionName}（${m.versionCode}）更新内容${if (m.publishedAt.isNotBlank()) " · ${m.publishedAt}" else ""}", style = T.CardTitle.copy(fontSize = 13.sp))
                if (m.notes.added.isNotEmpty()) NotesBlock("更新", m.notes.added, P.Success)
                if (m.notes.fixes.isNotEmpty()) NotesBlock("修复", m.notes.fixes, P.Peach)
                if (m.notes.improvements.isNotEmpty()) NotesBlock("优化", m.notes.improvements, P.Aqua)
                Spacer(Modifier.height(8.dp))
                if (vm.downloading) {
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
                    Spacer(Modifier.height(5.dp))
                    Text("正在下载 APK… ${vm.downloadProgress}%", style = T.Caption)
                } else {
                    GlassButton(
                        text = "下载并安装（覆盖升级，无需卸载）",
                        onClick = { vm.downloadAndInstall() },
                        modifier = Modifier.fillMaxWidth(),
                        primary = true,
                        height = 42.dp,
                    )
                    Spacer(Modifier.height(5.dp))
                    Text("下载后会校验 SHA-256（若 version.json 提供）并打开系统安装器；同一永久签名，可直接覆盖升级。", style = T.Tiny)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("更新清单地址默认：GitHub Release 的 version.json（可在 GitHub 仓库发布新版本时一起上传）。", style = T.Tiny)
    }
}

@Composable
private fun NotesBlock(label: String, lines: List<String>, tint: Color) {
    Spacer(Modifier.height(6.dp))
    Text(label, style = T.Caption.copy(color = tint, fontWeight = FontWeight.SemiBold))
    lines.forEach { line ->
        Text("· $line", style = T.Body.copy(fontSize = 12.sp, color = P.InkDim))
    }
}

@Composable
private fun SigningCard(vm: AppViewModel) {
    val ctx = LocalContext.current
    val fingerprint = remember { AppUpdater.certSha256(ctx) }
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Space.CardPad)) {
        Text("签名统一 · 覆盖升级", style = T.CardTitle)
        Text("本 App 的所有版本都使用同一张永久发布证书（RSA 4096）签名，因此新版本可以直接覆盖安装、无需先卸载；内置更新器也靠它校验升级。", style = T.Caption)
        Spacer(Modifier.height(8.dp))
        Text("签名证书 SHA-256", style = T.Caption)
        Spacer(Modifier.height(4.dp))
        Text(
            fingerprint,
            style = T.Mono.copy(fontSize = 10.5.sp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0x1F000000))
                .padding(9.dp),
        )
    }
}
