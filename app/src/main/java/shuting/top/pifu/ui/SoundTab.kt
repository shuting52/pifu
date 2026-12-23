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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import shuting.top.pifu.AppViewModel
import shuting.top.pifu.model.SoundChoice
import shuting.top.pifu.model.SoundPreset
import shuting.top.pifu.model.SoundRole
import shuting.top.pifu.skin.SoundStudio

@Composable
fun SoundTab(vm: AppViewModel, onPickCustomSound: (SoundRole) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = Space.OuterH, end = Space.OuterH, top = 6.dp, bottom = Space.BottomPad),
        verticalArrangement = Arrangement.spacedBy(Space.CardGap),
    ) {
        item { SoundHero(vm) }
        item { PresetPacksCard(vm) }
        item { RandomCard(vm) }
        item { CustomCard(vm, onPickCustomSound) }
        item { CurrentSlotsCard(vm) }
        item { Spacer(Modifier.height(4.dp)) }
    }
}

@Composable
private fun SoundHero(vm: AppViewModel) {
    val preset = SoundPreset.entries.firstOrNull { it.id == vm.stylePresetId } ?: SoundPreset.LIQUID_GLASS
    GlassCard(modifier = Modifier.fillMaxWidth(), strong = true, contentPadding = PaddingValues(Space.CardPad)) {
        Text("音效工作室", style = T.CardTitle)
        Text(
            "5 套内置音效全部在设备端合成真实 PCM（44.1kHz 单声道），一键试听、按主题随机生成、还支持上传自定义音效。",
            style = T.Caption,
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            PillBadge("当前风格 · ${preset.label}", tint = P.Aqua, bg = P.Aqua.copy(alpha = 0.14f))
            Spacer(Modifier.width(8.dp))
            Text("写入底包时映射到 aj / ajkg / ajsc / ajhc", style = T.Tiny, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun PresetPacksCard(vm: AppViewModel) {
    val allChoices = SoundRole.entries.map { vm.soundSlots[it]?.choice }
    val selectedPreset = SoundPreset.entries.firstOrNull { preset ->
        allChoices.all { it is SoundChoice.Preset && it.preset == preset }
    }
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Space.CardPad)) {
        Text("内置音效包", style = T.CardTitle)
        Text("点每个角色试听；「选用」会把 4 个按键槽位都换成这套音效。", style = T.Caption)
        Spacer(Modifier.height(10.dp))
        SoundPreset.entries.forEach { preset ->
            val selected = selectedPreset == preset
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(Space.InnerRadius))
                    .background(if (selected) P.Aqua.copy(alpha = 0.14f) else Color(0x66FFFFFF))
                    .border(1.dp, if (selected) P.Aqua.copy(alpha = 0.65f) else Color(0xCCFFFFFF), RoundedCornerShape(Space.InnerRadius))
                    .padding(11.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(preset.label, style = T.CardTitle.copy(fontSize = 14.sp))
                        Text(preset.desc, style = T.Caption)
                    }
                    if (selected) PillBadge("当前选用", tint = P.Success, bg = P.Success.copy(alpha = 0.16f))
                    Spacer(Modifier.width(6.dp))
                    SoftButton(text = if (selected) "已选用" else "选用", onClick = { vm.applyPresetToAll(preset) }, height = 30.dp)
                }
                Spacer(Modifier.height(8.dp))
                SoundRole.entries.chunked(2).forEach { rowRoles ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 5.dp)) {
                        rowRoles.forEach { role ->
                            SoftButton(
                                text = if (vm.playingRole == role) "♪ 播放中…" else "▶ ${role.label}",
                                onClick = { vm.auditionPreset(preset, role) },
                                modifier = Modifier.weight(1f),
                                height = 32.dp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RandomCard(vm: AppViewModel) {
    val preset = SoundPreset.entries.firstOrNull { it.id == vm.stylePresetId } ?: SoundPreset.LIQUID_GLASS
    var seedText by remember { mutableStateOf("") }
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Space.CardPad)) {
        Text("按主题随机生成", style = T.CardTitle)
        Text(
            "以当前风格「${preset.label}」为基底，随机变化音高、衰减与明亮度，生成 4 个各不相同但同属一套的音效，并直接应用到 4 个槽位。",
            style = T.Caption,
        )
        Spacer(Modifier.height(10.dp))
        GlassTextField(
            value = seedText,
            onValueChange = { seedText = it.filter { ch -> ch.isDigit() }.take(12) },
            placeholder = "随机种子（可选，留空=当前时间）",
            singleLine = true,
            keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            GlassButton("随机生成 4 个音效", onClick = { vm.randomizeSounds(seedText) }, modifier = Modifier.weight(1f), primary = true, height = 42.dp)
            if (vm.lastRandomSeed != null) {
                GlassButton("再随机一次", onClick = { seedText = ""; vm.randomizeSounds("") }, modifier = Modifier.weight(1f), height = 42.dp)
            }
        }
        vm.lastRandomSeed?.let { seed ->
            Spacer(Modifier.height(8.dp))
            NoticeBanner("已生成随机音效 · 种子 $seed（同一个种子可复现同一套音效）", tone = 1)
            Spacer(Modifier.height(8.dp))
            SoundRole.entries.chunked(2).forEach { rowRoles ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 5.dp)) {
                    rowRoles.forEach { role ->
                        SoftButton(
                            text = if (vm.playingRole == role) "♪ 播放中…" else "▶ ${role.label}",
                            onClick = { vm.auditionRole(role) },
                            modifier = Modifier.weight(1f),
                            height = 32.dp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CustomCard(vm: AppViewModel, onPickCustomSound: (SoundRole) -> Unit) {
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Space.CardPad)) {
        Text("上传自定义音效", style = T.CardTitle)
        Text(
            "支持 PCM WAV / AIFF（自动混合单声道并重采样到 44.1kHz，最长 3 秒）。MP3 / M4A / OGG / FLAC 无法在设备端解码，会明确提示而不是静默失败。",
            style = T.Caption,
        )
        Spacer(Modifier.height(10.dp))
        SoundRole.entries.forEach { role ->
            val state = vm.soundSlots[role]
            val choice = state?.choice
            val isCustom = choice is SoundChoice.Custom
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(Space.InnerRadius))
                    .background(Color(0x66FFFFFF))
                    .border(1.dp, Color(0xCCFFFFFF), RoundedCornerShape(Space.InnerRadius))
                    .padding(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(role.label, style = T.CardTitle.copy(fontSize = 13.5.sp))
                        Text(
                            text = choice?.let { SoundStudio.describe(it) } ?: "未设置",
                            style = T.Caption,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (isCustom) {
                            val clip = state?.clip
                            if (clip != null) Text(SoundStudio.formatDuration(clip), style = T.Tiny)
                        }
                    }
                    SoftButton(if (vm.playingRole == role) "♪ 播放中…" else "试听", onClick = { vm.auditionRole(role) }, height = 30.dp)
                    Spacer(Modifier.width(6.dp))
                    SoftButton("上传", onClick = { onPickCustomSound(role) }, height = 30.dp, tint = P.Aqua)
                    if (isCustom) {
                        Spacer(Modifier.width(6.dp))
                        SoftButton("恢复", onClick = { vm.clearCustomSound(role) }, height = 30.dp, tint = P.Danger)
                    }
                }
                state?.error?.let { err ->
                    Spacer(Modifier.height(5.dp))
                    Text("⚠ $err", style = T.Caption.copy(color = P.Warn))
                }
            }
        }
    }
}

@Composable
private fun CurrentSlotsCard(vm: AppViewModel) {
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Space.CardPad)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("当前 4 个槽位（将写入底包）", style = T.CardTitle)
                Text("导出时写为 aj / ajkg / ajsc / ajhc 对应的 .aiff / .wav 音效", style = T.Caption)
            }
            if (vm.playingRole != null) PillBadge("播放中 · ${vm.playingRole?.label}", tint = P.Aqua, bg = P.Aqua.copy(alpha = 0.16f))
        }
        Spacer(Modifier.height(10.dp))
        SoundRole.entries.forEach { role ->
            val state = vm.soundSlots[role]
            val choice = state?.choice ?: SoundChoice.Preset(SoundPreset.LIQUID_GLASS)
            val clip = vm.clipOf(role)
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PillBadge(role.label, tint = P.Aqua, bg = P.Aqua.copy(alpha = 0.14f))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(SoundStudio.describe(choice), style = T.Body.copy(fontSize = 12.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(SoundStudio.formatDuration(clip) + " · 写入 ${role.fileBase}", style = T.Tiny)
                }
                SoftButton(if (vm.playingRole == role) "♪ 播放中…" else "▶ 试听", onClick = { vm.auditionRole(role) }, height = 30.dp)
            }
        }
    }
}
