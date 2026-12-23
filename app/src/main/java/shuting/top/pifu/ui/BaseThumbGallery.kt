package shuting.top.pifu.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import shuting.top.pifu.AppViewModel
import shuting.top.pifu.model.SkinEntry
import shuting.top.pifu.model.SkinPackageInfo
import kotlin.math.ceil

/** Transparency checkerboard so alpha PNGs (keycaps / icons) are crystal clear. */
fun Modifier.checkerboard(
    cell: Dp = 8.dp,
    light: Color = Color(0xFFFFFFFF),
    dark: Color = Color(0xFFDCE4EE),
): Modifier = this.drawBehind {
    val c = cell.toPx().coerceAtLeast(1f)
    val cols = ceil(size.width / c).toInt().coerceAtLeast(1)
    val rows = ceil(size.height / c).toInt().coerceAtLeast(1)
    drawRect(light)
    for (r in 0 until rows) {
        for (col in 0 until cols) {
            if ((r + col) % 2 == 1) {
                drawRect(dark, topLeft = Offset(col * c, r * c), size = Size(c, c))
            }
        }
    }
}

/**
 * v0.1.2: real decoded PNG preview gallery for the parsed base package.
 *  - demo.png shown large at the top (when present)
 *  - every .png entry shown as a frosted card: real thumbnail + path + W×H + size
 *  - tapping any card opens the in-app full-screen lightbox on a checkerboard
 */
@Composable
fun PngGallerySection(vm: AppViewModel, base: SkinPackageInfo, modifier: Modifier = Modifier) {
    val pngs = base.pngEntries
    if (pngs.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth()) {
        Spacer(Modifier.height(12.dp))
        Text(
            "真实 PNG 预览图（${pngs.size} 张，已解码缩略图 · 点击看大图）",
            style = T.Caption.copy(color = P.Aqua, fontWeight = FontWeight.SemiBold),
        )
        val demo = base.demoEntry
        val demoThumb = demo?.let { base.thumbnails[it.path] }
        if (demo != null && demoThumb != null) {
            Spacer(Modifier.height(8.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Space.InnerRadius))
                    .background(Color(0x99FFFFFF))
                    .border(1.dp, Color(0xF2FFFFFF), RoundedCornerShape(Space.InnerRadius))
                    .clickable { vm.openLightbox(demo) }
                    .padding(8.dp),
            ) {
                val ratio = (demoThumb.width.toFloat() / demoThumb.height.coerceAtLeast(1)).coerceIn(0.85f, 2.4f)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(ratio)
                        .clip(RoundedCornerShape(12.dp))
                        .checkerboard(7.dp),
                ) {
                    Image(
                        bitmap = demoThumb.asImageBitmap(),
                        contentDescription = demo.path,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().padding(4.dp),
                    )
                    PillBadge(
                        text = "demo 预览",
                        tint = P.Ink,
                        bg = Color(0xE6FFFDF8),
                        modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(demo.path, style = T.Mono.copy(fontSize = 10.5.sp, color = P.Ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${demo.width}×${demo.height} px · ${vm.formatBytes(demo.sizeBytes)} · 点按全屏查看",
                    style = T.Tiny,
                )
            }
        }
        Spacer(Modifier.height(9.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            pngs.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    row.forEach { e -> PngCell(vm, base, e, Modifier.weight(1f)) }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun PngCell(vm: AppViewModel, base: SkinPackageInfo, e: SkinEntry, modifier: Modifier = Modifier) {
    val thumb = base.thumbnails[e.path]
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x8CFFFFFF))
            .border(1.dp, Color(0xCCFFFFFF), RoundedCornerShape(16.dp))
            .clickable(enabled = thumb != null) { vm.openLightbox(e) }
            .padding(6.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(10.dp))
                .checkerboard(6.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb != null) {
                Image(
                    bitmap = thumb.asImageBitmap(),
                    contentDescription = e.path,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(3.dp),
                )
            } else {
                Text("无法解码", style = T.Tiny)
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            e.path,
            style = T.Mono.copy(fontSize = 9.sp, color = P.Ink, lineHeight = 11.sp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            "${e.width}×${e.height}",
            style = T.Tiny.copy(fontSize = 9.5.sp, color = P.InkDim),
            maxLines = 1,
        )
        Text(
            vm.formatBytes(e.sizeBytes),
            style = T.Tiny.copy(fontSize = 9.sp),
            maxLines = 1,
        )
    }
}

/** Full-screen in-app lightbox for a real PNG thumbnail from the base package. */
@Composable
fun BaseLightboxOverlay(vm: AppViewModel) {
    val item = vm.lightbox ?: return
    BackHandler { vm.closeLightbox() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xCC0E1524))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { vm.closeLightbox() },
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Space.CardRadius))
                .background(Color(0xF7FFFDF8))
                .border(1.dp, Color(0xCCFFFFFF), RoundedCornerShape(Space.CardRadius))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { },
                )
                .padding(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("底包里的真实 PNG 缩略图", style = T.CardTitle.copy(fontSize = 14.sp))
                    Text(item.path, style = T.Mono.copy(fontSize = 10.5.sp, color = P.InkDim), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${item.width}×${item.height} px · ${vm.formatBytes(item.sizeBytes)}",
                        style = T.Caption,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color(0x1F1E2430))
                        .clickable { vm.closeLightbox() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("×", color = P.Ink, fontSize = 19.sp, fontWeight = FontWeight.Medium)
                }
            }
            Spacer(Modifier.height(10.dp))
            val ratio = (item.bitmap.width.toFloat() / item.bitmap.height.coerceAtLeast(1)).coerceIn(0.85f, 2.4f)
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(ratio)
                    .clip(RoundedCornerShape(16.dp))
                    .checkerboard(10.dp)
                    .border(1.dp, Color(0x331E2430), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = item.bitmap.asImageBitmap(),
                    contentDescription = item.path,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(6.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "棋盘格 = 透明区域。这是底包 ZIP 里该 PNG 解码出的真实缩略图（按比例缩小，不改动原图）。点空白处或按返回键关闭。",
                style = T.Tiny,
                lineHeight = 14.sp,
            )
        }
    }
}
