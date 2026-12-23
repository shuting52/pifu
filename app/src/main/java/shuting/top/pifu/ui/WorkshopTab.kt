package shuting.top.pifu.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import shuting.top.pifu.AppViewModel
import shuting.top.pifu.model.EntryKind
import shuting.top.pifu.model.MuseImageModel
import shuting.top.pifu.model.PreviewConcept
import shuting.top.pifu.model.ReplaceRecord
import shuting.top.pifu.model.SoundPreset
import shuting.top.pifu.model.SoundRole

@Composable
fun WorkshopTab(
    vm: AppViewModel,
    onPickReferences: () -> Unit,
    onPickBase: () -> Unit,
    onOpenAccountSheet: () -> Unit,
    onGoExport: () -> Unit,
) {
    val ctx = LocalContext.current
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { WorkshopHero(vm) }
        item { StepOneCard(vm, onPickReferences, onPickBase) }
        vm.basePackage?.let { base ->
            item { StepTwoCard(vm) }
        }
        item { StepThreeCard(vm, onOpenAccountSheet) }
        item { StepFourCard(vm, onGoExport) }
        item { StylePresetCard(vm) }
        item { Spacer(Modifier.height(4.dp)) }
    }
}

@Composable
private fun WorkshopHero(vm: AppViewModel) {
    val acc = vm.activeAccount()
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        strong = true,
        contentPadding = PaddingValues(18.dp),
        onClick = { vm.accountSheetOpen = true },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(Color(0x33FFFFFF))
                    .border(1.dp, Color(0x66FFFFFF), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text("灵", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = P.Ink)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("皮肤制作工作流", style = T.CardTitle.copy(fontSize = 16.sp))
                Text(
                    "参考图 + 皮肤底包 → Muse Image 2 预览 → 1:1 写回底包 → 音效 → 直接应用输入法",
                    style = T.Caption, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Dot(if (acc != null) P.Success else P.Warn)
            Spacer(Modifier.width(7.dp))
            Text(
                text = when {
                    acc != null -> "Muse 账号：${acc.email.ifBlank { "待读取邮箱" }} · 使用 ${vm.imageModel.id}"
                    vm.apiKey.isNotBlank() -> "未登录 Muse 账号 · 将使用 API Key 备用通道"
                    else -> "未登录 Muse 账号 · 点击这里登录（无需 API Key）"
                },
                style = T.Body.copy(fontSize = 12.sp),
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(8.dp))
            SoftButton(text = if (acc != null) "账号池" else "去登录", onClick = { vm.accountSheetOpen = true }, height = 30.dp)
        }
    }
}

@Composable
private fun StepOneCard(vm: AppViewModel, onPickReferences: () -> Unit, onPickBase: () -> Unit) {
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
        StepHeader(1, "参考图与底包", "可多选效果图 + 选一个输入法皮肤底包（.bds / .ssf / .zip）")
        Spacer(Modifier.height(12.dp))
        if (vm.referenceImages.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(vm.referenceImages) { index, ref ->
                    Box(
                        Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0x22FFFFFF))
                            .border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(16.dp)),
                    ) {
                        val thumb = ref.thumb
                        if (thumb != null) {
                            Image(
                                bitmap = thumb.asImageBitmap(),
                                contentDescription = ref.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(72.dp),
                            )
                        }
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp)
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(Color(0x99000000))
                                .clickable { vm.removeReference(index) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("×", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            GlassButton(
                text = if (vm.referenceImages.isEmpty()) "选择参考图（可多选）" else "再加参考图（${vm.referenceImages.size}/9）",
                onClick = onPickReferences,
                modifier = Modifier.weight(1f),
                height = 42.dp,
            )
            GlassButton(
                text = if (vm.basePackage == null) "选择底包" else "更换底包",
                onClick = onPickBase,
                modifier = Modifier.weight(1f),
                height = 42.dp,
                primary = vm.basePackage == null,
            )
        }
        Spacer(Modifier.height(10.dp))
        when {
            vm.baseLoading -> NoticeBanner("正在真实解析底包（ZIP 逐项扫描像素尺寸 / 配置 / 音效）…", tone = 0)
            vm.baseError != null -> NoticeBanner(vm.baseError!!, tone = 3)
            vm.basePackage != null -> {
                val b = vm.basePackage!!
                NoticeBanner(
                    "已载入 ${b.fileName} · ${b.format.label}（.${b.format.ext}）· ${vm.formatBytes(b.totalBytes)} · ${b.entries.size} 个文件",
                    tone = 1,
                )
            }
            else -> Text("还没有选择底包。选一个输入法皮肤包后会自动解析里面的图片尺寸与音效槽位。", style = T.Caption)
        }
    }
}

@Composable
private fun StepTwoCard(vm: AppViewModel) {
    val base = vm.basePackage ?: return
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
        StepHeader(2, "真实解析底包", base.fileName)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            StatPill("图片 ${base.imageEntries.size}", P.Aqua, Modifier.weight(1f))
            StatPill("配置 ${base.configEntries.size}", P.Violet, Modifier.weight(1f))
            StatPill("音效 ${base.audioEntries.size}", P.Peach, Modifier.weight(1f))
            StatPill("其他 ${base.otherEntries.size}", P.InkDim, Modifier.weight(1f))
        }
        if (base.originalName.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            KeyValueRow("底包名称", base.originalName)
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            SoftButton(
                text = if (vm.parsedExpanded) "收起条目 ▴" else "查看全部条目（${base.entries.size}）▾",
                onClick = { vm.parsedExpanded = !vm.parsedExpanded },
                height = 32.dp,
            )
            Spacer(Modifier.weight(1f))
            SoftButton(text = "清除底包", onClick = { vm.clearBase() }, height = 32.dp, tint = P.Danger)
        }
        if (vm.parsedExpanded) {
            Spacer(Modifier.height(10.dp))
            val images = base.imageEntries
            val configs = base.configEntries
            val audios = base.audioEntries
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0x1A000000))
                    .padding(10.dp),
            ) {
                Text("PNG / 图片（每张的真实像素尺寸）", style = T.Caption.copy(color = P.Aqua, fontWeight = FontWeight.SemiBold))
                Spacer(Modifier.height(4.dp))
                images.forEach { e ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        PillBadge(e.role.label, tint = roleTint(e.role), bg = roleTint(e.role).copy(alpha = 0.14f))
                        Spacer(Modifier.width(7.dp))
                        Text(e.path, style = T.Mono.copy(fontSize = 10.5.sp), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(6.dp))
                        Text("${e.width}×${e.height}", style = T.Tiny.copy(color = P.InkDim))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("布局 / 配置文件（${configs.size}）", style = T.Caption.copy(color = P.Violet, fontWeight = FontWeight.SemiBold))
                Spacer(Modifier.height(3.dp))
                Text(configs.joinToString(" · ") { it.path }, style = T.Tiny, lineHeight = 15.sp)
                if (audios.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("音效文件（${audios.size}）", style = T.Caption.copy(color = P.Peach, fontWeight = FontWeight.SemiBold))
                    Spacer(Modifier.height(3.dp))
                    Text(audios.joinToString(" · ") { "${it.path} (${vm.formatBytes(it.sizeBytes)})" }, style = T.Tiny, lineHeight = 15.sp)
                }
            }
        }
    }
}

@Composable
private fun StatPill(text: String, tint: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(tint.copy(alpha = 0.16f))
            .border(0.8.dp, tint.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = tint, maxLines = 1)
    }
}

private fun roleTint(role: shuting.top.pifu.model.ImageRole): Color = when (role) {
    shuting.top.pifu.model.ImageRole.BACKGROUND -> P.Aqua
    shuting.top.pifu.model.ImageRole.KEYCAP -> P.Violet
    shuting.top.pifu.model.ImageRole.KEYCAP_PRESSED -> P.Peach
    shuting.top.pifu.model.ImageRole.CANDIDATE -> P.Gold
    shuting.top.pifu.model.ImageRole.ICON -> P.Success
    shuting.top.pifu.model.ImageRole.PREVIEW -> P.InkDim
    else -> P.InkDim
}

@Composable
private fun StylePresetCard(vm: AppViewModel) {
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
        Text("风格预设", style = T.CardTitle)
        Text("视觉提示词与音效风格会一起切换；也可以在下面单独改提示词。", style = T.Caption)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.fillMaxWidth()) {
            SoundPreset.entries.take(3).forEach { preset ->
                PillChip(
                    text = preset.label,
                    selected = vm.stylePresetId == preset.id,
                    onClick = { vm.selectStylePreset(preset) },
                    modifier = Modifier.weight(1f),
                    tint = P.Aqua,
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.fillMaxWidth()) {
            SoundPreset.entries.drop(3).forEach { preset ->
                PillChip(
                    text = preset.label,
                    selected = vm.stylePresetId == preset.id,
                    onClick = { vm.selectStylePreset(preset) },
                    modifier = Modifier.weight(1f),
                    tint = P.Aqua,
                )
            }
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun StepThreeCard(vm: AppViewModel, onOpenAccountSheet: () -> Unit) {
    val ctx = LocalContext.current
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
        StepHeader(3, "生成预览图", "默认使用已登录的 Muse 账号会话直接调用 muse-image-2.0（Muse Image 2）")
        Spacer(Modifier.height(10.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            MuseImageModel.entries.forEach { model ->
                PillChip(
                    text = model.label + if (model == MuseImageModel.IMAGE_2) " · 默认" else " · 可选",
                    selected = vm.imageModel == model,
                    onClick = { vm.selectImageModel(model) },
                    modifier = Modifier.weight(1f),
                    tint = P.Violet,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("风格提示词", style = T.Caption)
        Spacer(Modifier.height(5.dp))
        GlassTextField(
            value = vm.stylePrompt,
            onValueChange = { vm.updateStylePrompt(it) },
            placeholder = "描述皮肤风格，例如：清透液态玻璃、顶部高光描边、极光渐变背景…",
            singleLine = false,
            minLines = 3,
        )
        Spacer(Modifier.height(10.dp))
        val acc = vm.activeAccount()
        if (acc == null && vm.apiKey.isBlank()) {
            NoticeBanner(
                "还没有可用的生成通道：登录 Muse 账号即可直接用账号会话生成（推荐），无需 API Key。也可以在「设置 → API Key 备用通道」填写 Key（官网 https://dev.meta.ai/）。",
                tone = 2,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton("登录 Muse 账号", onClick = { vm.openLogin() }, modifier = Modifier.weight(1f), height = 40.dp, primary = true)
                GlassButton("打开 dev.meta.ai", onClick = {
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://dev.meta.ai/")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }, modifier = Modifier.weight(1f), height = 40.dp)
            }
        } else if (acc == null && vm.apiKey.isNotBlank()) {
            NoticeBanner("当前将使用「API Key 备用通道」生成（未登录 Muse 账号）。建议登录 Muse 账号使用账号自己的会话。", tone = 0)
        } else {
            NoticeBanner(
                "将使用 ${acc?.email?.ifBlank { "待读取邮箱" }} 的登录会话 · 模型 ${vm.imageModel.id}（提示词中已写明模型；Muse 网页端自动路由最新图片模型）",
                tone = 0,
            )
        }
        Spacer(Modifier.height(10.dp))
        val busy = vm.generatingConceptId != null
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            GlassButton(
                text = if (vm.generatingConceptId == "26") "正在生成 26 键…" else "生成 26 键预览图",
                onClick = { vm.generateConcept("26") },
                modifier = Modifier.weight(1f),
                primary = true,
                enabled = !busy,
                height = 42.dp,
            )
            GlassButton(
                text = if (vm.generatingConceptId == "9") "正在生成 9 键…" else "生成 9 键预览图",
                onClick = { vm.generateConcept("9") },
                modifier = Modifier.weight(1f),
                primary = true,
                enabled = !busy,
                height = 42.dp,
            )
        }
        if (busy) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                NoticeBanner(vm.genStatus.ifBlank { "正在生成…" }, modifier = Modifier.weight(1f), tone = 0)
                Spacer(Modifier.width(8.dp))
                SoftButton("取消", onClick = { vm.cancelGeneration() }, height = 34.dp, tint = P.Danger)
            }
        }
        vm.genError?.let {
            Spacer(Modifier.height(8.dp))
            NoticeBanner(it, tone = 3)
        }
        if (vm.concepts.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            vm.concepts.forEach { concept ->
                ConceptCard(vm, concept)
                Spacer(Modifier.height(10.dp))
            }
        } else if (!busy) {
            Spacer(Modifier.height(8.dp))
            Text("生成的预览图会显示在这里：确认后就会 1:1 写进底包的每个 PNG。", style = T.Caption)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "说明：生成走 Muse 账号会话（Web 端真实登录 Cookie），失败时会如实显示页面状态 / 超时原因，不会伪造图片。",
            style = T.Tiny,
        )
    }
}

@Composable
private fun ConceptCard(vm: AppViewModel, concept: PreviewConcept) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0x1EFFFFFF))
            .border(1.dp, if (concept.confirmed) P.Success.copy(alpha = 0.6f) else Color(0x40FFFFFF), RoundedCornerShape(20.dp))
            .padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(concept.title, style = T.CardTitle)
                Text(concept.subtitle, style = T.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (concept.confirmed) PillBadge("已确认", tint = P.Success, bg = P.Success.copy(alpha = 0.16f))
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 10f)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0x22000000)),
        ) {
            Image(
                bitmap = concept.bitmap.asImageBitmap(),
                contentDescription = concept.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 10f),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(concept.source, style = T.Tiny, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            GlassButton(
                text = if (concept.confirmed) "取消确认" else "确认",
                onClick = { vm.confirmConcept(concept.id) },
                modifier = Modifier.weight(1f),
                primary = !concept.confirmed,
                height = 38.dp,
            )
            GlassButton(
                text = "重新生成",
                onClick = { vm.generateConcept(concept.id) },
                modifier = Modifier.weight(1f),
                enabled = vm.generatingConceptId == null,
                height = 38.dp,
            )
        }
    }
}

@Composable
private fun StepFourCard(vm: AppViewModel, onGoExport: () -> Unit) {
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
        StepHeader(4, "确认后 1:1 写回底包", "把确认的预览图按每个 PNG 的原始像素尺寸重绘，并写入音效 / 更新 Info.txt")
        Spacer(Modifier.height(10.dp))
        Text("新皮肤名称（写入 Info.txt 的 Name=）", style = T.Caption)
        Spacer(Modifier.height(5.dp))
        GlassTextField(
            value = vm.skinName,
            onValueChange = { vm.updateSkinName(it) },
            placeholder = "例如：LiquidGlass·液态玻璃_浅色",
            singleLine = true,
        )
        Spacer(Modifier.height(10.dp))
        val canCompose = vm.basePackage != null && vm.concepts.any { it.confirmed } && !vm.composing
        GlassButton(
            text = when {
                vm.composing -> "正在合成并打包…"
                vm.basePackage == null -> "请先在第 1 步选择底包"
                vm.concepts.none { it.confirmed } -> "请先确认至少一张预览图"
                else -> "1:1 写入底包（${vm.concepts.count { it.confirmed }} 张预览图 + 音效）"
            },
            onClick = { vm.composeBase() },
            modifier = Modifier.fillMaxWidth(),
            primary = true,
            enabled = canCompose,
            height = 46.dp,
        )
        vm.composeError?.let {
            Spacer(Modifier.height(8.dp))
            NoticeBanner(it, tone = 3)
        }
        vm.composeResult?.let { res ->
            Spacer(Modifier.height(10.dp))
            NoticeBanner(
                "已生成 ${res.fileName} · ${vm.formatBytes(res.sizeBytes)} · 替换 ${res.records.size} 张图片" +
                    if (res.skippedImages > 0) " · 跳过 ${res.skippedImages} 张" else "",
                tone = 1,
            )
            res.notes.forEach { note ->
                Spacer(Modifier.height(5.dp))
                Text("· $note", style = T.Tiny)
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SoftButton(
                    text = if (vm.replaceListExpanded) "收起 PNG 替换预览 ▴" else "展开 PNG 替换预览（${res.records.size}）▾",
                    onClick = { vm.replaceListExpanded = !vm.replaceListExpanded },
                    height = 32.dp,
                )
                Spacer(Modifier.weight(1f))
                GlassButton("去导出 →", onClick = onGoExport, height = 34.dp, primary = true)
            }
            if (vm.replaceListExpanded) {
                Spacer(Modifier.height(8.dp))
                vm.composeRecords.forEach { rec ->
                    ReplaceRow(rec)
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun ReplaceRow(rec: ReplaceRecord) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0x19000000))
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumb(rec.before)
        Text(" → ", fontSize = 12.sp, color = P.InkFaint)
        Thumb(rec.after)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(rec.path, style = T.Mono.copy(fontSize = 10.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                PillBadge(rec.role.label, tint = roleTint(rec.role), bg = roleTint(rec.role).copy(alpha = 0.14f))
                Spacer(Modifier.width(6.dp))
                Text("${rec.width}×${rec.height} · ${rec.sourceLabel}", style = T.Tiny, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Thumb(bmp: android.graphics.Bitmap?) {
    Box(
        Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0x26FFFFFF))
            .border(0.8.dp, Color(0x33FFFFFF), RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(44.dp),
            )
        } else {
            Text("无", style = T.Tiny)
        }
    }
}
