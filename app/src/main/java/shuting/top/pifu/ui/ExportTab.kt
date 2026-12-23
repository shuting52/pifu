package shuting.top.pifu.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import shuting.top.pifu.model.ExportRecord
import shuting.top.pifu.platform.ImeApplier
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ExportTab(vm: AppViewModel, onPickTree: () -> Unit, onGoWorkshop: () -> Unit) {
    val ctx = LocalContext.current
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = Space.OuterH, end = Space.OuterH, top = 6.dp, bottom = Space.BottomPad),
        verticalArrangement = Arrangement.spacedBy(Space.CardGap),
    ) {
        item { TargetCard(vm, ctx) }
        item { DestinationCard(vm, onPickTree) }
        item { ExportActionCard(vm, onGoWorkshop) }
        item { HistoryCard(vm) }
        item { Spacer(Modifier.height(4.dp)) }
    }
}

@Composable
private fun TargetCard(vm: AppViewModel, ctx: android.content.Context) {
    val target = ImeApplier.targetOf(vm.targetKey)
    val detected = remember(vm.targetKey, vm.accounts.size) { ImeApplier.detect(ctx, target) }
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Space.CardPad)) {
        Text("目标输入法", style = T.CardTitle)
        Text("选择要应用的输入法：会按每种输入法自己的皮肤包扩展名打包，并尝试直接唤起导入。", style = T.Caption)
        Spacer(Modifier.height(10.dp))
        ImeApplier.TARGETS.chunked(2).forEach { rowTargets ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 7.dp)) {
                rowTargets.forEach { t ->
                    PillChip(
                        text = "${t.label} .${t.ext}",
                        selected = vm.targetKey == t.key,
                        onClick = { vm.selectTarget(t.key) },
                        modifier = Modifier.weight(1f),
                        tint = P.Peach,
                    )
                }
                if (rowTargets.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val tint = when {
                target.packages.isEmpty() -> P.InkDim
                detected.installed -> P.Success
                else -> P.Warn
            }
            Dot(tint)
            Spacer(Modifier.width(7.dp))
            Text(
                text = when {
                    target.packages.isEmpty() -> "通用目标 · 不定向唤起"
                    detected.installed -> "已检测到 ${target.label}（${detected.packageName}）" + if (detected.active) " · 当前输入法" else ""
                    else -> "未检测到 ${target.label} 安装包（${target.packages.joinToString(" / ")}）"
                },
                style = T.Body.copy(fontSize = 12.sp),
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(6.dp))
        KeyValueRow("扩展名", ".${target.ext}")
        KeyValueRow("目标路径", target.dirHint)
        Spacer(Modifier.height(4.dp))
        NoticeBanner(target.note, tone = 0)
    }
}

private fun formatStamp(ms: Long): String = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(ms))

@Composable
private fun DestinationCard(vm: AppViewModel, onPickTree: () -> Unit) {
    val ctx = LocalContext.current
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Space.CardPad)) {
        Text("保存位置", style = T.CardTitle)
        Text("默认保存到公共目录「下载/灵镜皮肤/」（Android 10+ 零存储权限）。也可以一次性授权输入法的皮肤文件夹，之后每次导出直接写入，无需分享。", style = T.Caption)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Dot(if (vm.treeUri != null) P.Success else P.InkDim)
            Spacer(Modifier.width(7.dp))
            Text(
                text = if (vm.treeUri != null) "已授权文件夹：${ImeApplier.treeLabel(ctx, vm.treeUri!!)}" else "未授权目标文件夹（保存到 下载/灵镜皮肤/）",
                style = T.Body.copy(fontSize = 12.5.sp),
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            GlassButton(
                text = if (vm.treeUri != null) "更换目标文件夹" else "选择输入法文件夹（授权一次）",
                onClick = onPickTree,
                modifier = Modifier.weight(1f),
                height = 40.dp,
            )
            if (vm.treeUri != null) {
                GlassButton("清除授权", onClick = { vm.clearTree() }, height = 40.dp, danger = true)
            }
        }
    }
}

@Composable
private fun ExportActionCard(vm: AppViewModel, onGoWorkshop: () -> Unit) {
    val target = ImeApplier.targetOf(vm.targetKey)
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Space.CardPad)) {
        Text("导出", style = T.CardTitle)
        Text("输出文件名会自动规范成纯 ASCII（兼容 Windows 打包工具与输入法读取）。", style = T.Caption)
        Spacer(Modifier.height(10.dp))
        val composed = vm.composeResult
        if (composed == null) {
            NoticeBanner("还没有合成好的皮肤包：请先在「工坊」完成第 4 步「1:1 写入底包」。", tone = 2)
            Spacer(Modifier.height(8.dp))
            GlassButton("去工坊 →", onClick = onGoWorkshop, modifier = Modifier.fillMaxWidth(), primary = true, height = 42.dp)
            return@GlassCard
        }
        NoticeBanner("待导出：${composed.fileName} · ${vm.formatBytes(composed.sizeBytes)} · 替换 ${composed.records.size} 张图片", tone = 1)
        Spacer(Modifier.height(10.dp))
        Text("输出文件名（可选，留空使用默认名）", style = T.Caption)
        Spacer(Modifier.height(5.dp))
        GlassTextField(
            value = vm.exportName,
            onValueChange = { vm.exportName = it },
            placeholder = composed.fileName.removeSuffix(".${target.ext}"),
            singleLine = true,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            GlassButton(
                text = if (vm.exporting) "正在保存…" else "仅保存皮肤包",
                onClick = { vm.doExport(false) },
                modifier = Modifier.weight(1f),
                enabled = !vm.exporting,
                height = 44.dp,
            )
            GlassButton(
                text = if (vm.exporting) "正在导出…" else "保存并应用",
                onClick = { vm.doExport(true) },
                modifier = Modifier.weight(1f),
                primary = true,
                enabled = !vm.exporting,
                height = 44.dp,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text("应用目标：${target.label}（.${target.ext}）· 会尝试直接唤起该输入法导入", style = T.Tiny, maxLines = 2, overflow = TextOverflow.Ellipsis)
        vm.exportMessage?.let {
            Spacer(Modifier.height(9.dp))
            NoticeBanner(it, tone = vm.exportMessageTone)
        }
    }
}

@Composable
private fun HistoryCard(vm: AppViewModel) {
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Space.CardPad)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("导出历史", style = T.CardTitle)
                Text("共 ${vm.history.size} 条 · 可一键重新应用或删除", style = T.Caption)
            }
            if (vm.history.isNotEmpty()) PillBadge("${vm.history.size}", tint = P.Aqua, bg = P.Aqua.copy(alpha = 0.14f))
        }
        Spacer(Modifier.height(10.dp))
        if (vm.history.isEmpty()) {
            EmptyState("还没有导出记录。导出成功后会出现在这里。")
        } else {
            vm.history.forEach { rec ->
                HistoryRow(vm, rec)
                Spacer(Modifier.height(8.dp))
            }
        }
        if (vm.deleteHistoryConfirm != null) {
            val rec = vm.history.firstOrNull { it.id == vm.deleteHistoryConfirm }
            if (rec != null) {
                Spacer(Modifier.height(4.dp))
                NoticeBanner("确认删除「${rec.fileName}」以及保存的文件？", tone = 2)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton("确认删除", onClick = { vm.deleteRecord(rec) }, modifier = Modifier.weight(1f), danger = true, height = 36.dp)
                    GlassButton("取消", onClick = { vm.deleteHistoryConfirm = null }, modifier = Modifier.weight(1f), height = 36.dp)
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(vm: AppViewModel, rec: ExportRecord) {
    val time = remember(rec.timestamp) { SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(rec.timestamp)) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Space.InnerRadius))
            .background(Color(0x66FFFFFF))
            .border(1.dp, Color(0xCCFFFFFF), RoundedCornerShape(Space.InnerRadius))
            .padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(rec.fileName, style = T.CardTitle.copy(fontSize = 13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${rec.targetLabel} · ${vm.formatBytes(rec.sizeBytes)} · $time", style = T.Caption)
                Text(rec.locationLabel, style = T.Tiny, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(7.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SoftButton("重新应用", onClick = { vm.applyRecord(rec) }, height = 32.dp, tint = P.Aqua)
            SoftButton("删除", onClick = { vm.deleteHistoryConfirm = rec.id }, height = 32.dp, tint = P.Danger)
        }
    }
}
