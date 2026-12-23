package shuting.top.pifu.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import shuting.top.pifu.AppViewModel
import shuting.top.pifu.skin.KeycapPreset
import shuting.top.pifu.skin.KeycapPresets

/**
 * v0.1.2: built-in selectable keycap presets with live rendered Compose/Bitmap
 * thumbnails (real plump keycap shapes / bevels / colors / lettering).
 * Selecting one pre-fills its tailored muse-image-2.0 prompt and supplies real
 * color / bevel / shading parameters so composing works even offline.
 */
@Composable
fun KeycapPresetCard(vm: AppViewModel) {
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(Space.CardPad)) {
        StepHeader(2, "内置键帽风格", "点一个就会自动填入对应的 muse-image-2.0 提示词；不登录 Muse 也能离线把键帽写进底包")
        Spacer(Modifier.height(10.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(KeycapPresets.all, key = { it.id }) { preset ->
                KeycapPresetTile(
                    preset = preset,
                    selected = vm.keycapPresetId == preset.id,
                    onClick = { vm.selectKeycapPreset(preset) },
                )
            }
        }
        val active = vm.keycapPreset
        if (active != null) {
            Spacer(Modifier.height(10.dp))
            NoticeBanner(
                "已选内置键帽「${active.name}」：风格提示词已自动填入第 3 步（模型 muse-image-2.0）。可以直接生成预览图；也可以跳过 AI，直接到第 4 步「离线写入底包」，全部键帽用这套预设的颜色/倒角/高光本地渲染。再点一次卡片可取消。",
                tone = 1,
            )
        } else {
            Spacer(Modifier.height(8.dp))
            Text("缩略图是按预设参数实时绘制的真实键帽预览（非 AI 假图）。", style = T.Tiny)
        }
    }
}

@Composable
private fun KeycapPresetTile(preset: KeycapPreset, selected: Boolean, onClick: () -> Unit) {
    val thumb = remember(preset.id) { KeycapPresets.thumbnail(preset, 300, 168) }
    Column(
        modifier = Modifier
            .width(148.dp)
            .clip(RoundedCornerShape(Space.InnerRadius))
            .background(if (selected) Color(0xB8FFFFFF) else Color(0x80FFFFFF))
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) P.Aqua else Color(0xCCFFFFFF),
                shape = RoundedCornerShape(Space.InnerRadius),
            )
            .clickable(onClick = onClick)
            .padding(7.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(300f / 168f)
                .clip(RoundedCornerShape(12.dp)),
        ) {
            Image(
                bitmap = thumb.asImageBitmap(),
                contentDescription = preset.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(300f / 168f),
            )
            if (selected) {
                PillBadge(
                    text = "✓ 已选",
                    tint = Color.White,
                    bg = P.Aqua,
                    modifier = Modifier.align(Alignment.TopEnd).padding(5.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(preset.name, style = T.CardTitle.copy(fontSize = 13.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(preset.tagline, style = T.Tiny.copy(fontSize = 9.5.sp), maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 12.sp)
    }
}
