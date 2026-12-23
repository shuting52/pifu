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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import shuting.top.pifu.AppViewModel
import shuting.top.pifu.model.ImageRole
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
 * v0.1.3: ONE compact frosted summary card on the 工坊 scroll page instead of rendering all
 * 257 PNG cards inline. Tapping it opens the dedicated full-screen [BasePngGalleryDialog].
 */
@Composable
fun PngGallerySummaryCard(vm: AppViewModel, base: SkinPackageInfo, modifier: Modifier = Modifier) {
    val pngs = base.pngEntries
    if (pngs.isEmpty()) return
    val demo = base.demoEntry
    val cover = demo?.let { base.thumbnails[it.path] }
        ?: pngs.firstNotNullOfOrNull { base.thumbnails[it.path] }
    Column(modifier = modifier.fillMaxWidth()) {
        Spacer(Modifier.height(12.dp))
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            onClick = { vm.pngGalleryOpen = true },
            contentPadding = PaddingValues(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .checkerboard(5.dp)
                        .border(0.8.dp, Color(0x66FFFFFF), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (cover != null) {
                        Image(
                            bitmap = cover.asImageBitmap(),
                            contentDescription = "底包 PNG 缩略图",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize().padding(2.dp),
                        )
                    } else {
                        Text("PNG", style = T.Tiny)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "底包 PNG 素材（${pngs.size} 张）",
                        style = T.CardTitle.copy(fontSize = 14.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "含 demo 预览 · 点击查看全部图片",
                        style = T.Caption,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                SoftButton(
                    text = "查看全部 ›",
                    onClick = { vm.pngGalleryOpen = true },
                    tint = P.Aqua,
                    height = 30.dp,
                )
            }
        }
    }
}

private fun isDemoEntry(e: SkinEntry): Boolean =
    e.path.substringAfterLast('/').equals("demo.png", ignoreCase = true) || e.role == ImageRole.PREVIEW

/**
 * v0.1.3: dedicated full-screen LiquidGlass modal window showing ALL decoded PNG thumbnails.
 *  - header: count + filename search/filter input + × close button
 *  - scrollable LazyVerticalGrid of every PNG (demo.png pinned full-width at the top)
 *  - tapping any thumbnail opens the checkerboard full-screen zoom lightbox
 *  - keeps statusBarsPadding() and 116dp bottom clearance
 */
@Composable
fun BasePngGalleryDialog(vm: AppViewModel) {
    if (!vm.pngGalleryOpen) return
    val base = vm.basePackage ?: return
    val pngs = base.pngEntries
    if (pngs.isEmpty()) return
    var query by remember { mutableStateOf("") }
    BackHandler { vm.pngGalleryOpen = false }
    val q = query.trim().lowercase()
    val filtered = if (q.isEmpty()) pngs else pngs.filter { it.path.lowercase().contains(q) }
    val demoEntry = filtered.firstOrNull { isDemoEntry(it) }
    val gridEntries = if (demoEntry == null) filtered else filtered.filter { it.path != demoEntry.path }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x73101A2E))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { vm.pngGalleryOpen = false }
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        GlassCard(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { },
                ),
            fillOverride = Color(0xF2FFFDF8),
            contentPadding = PaddingValues(0.dp),
        ) {
            Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("底包 PNG 素材（${pngs.size} 张）", style = T.CardTitle.copy(fontSize = 15.sp))
                        Text(
                            if (q.isEmpty()) "demo.png 置顶 · 点击任意图片全屏放大"
                            else "筛选出 ${filtered.size} / ${pngs.size} 张",
                            style = T.Caption,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color(0x1F1E2430))
                            .clickable { vm.pngGalleryOpen = false },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("×", color = P.Ink, fontSize = 19.sp)
                    }
                }
                Spacer(Modifier.height(8.dp))
                GlassTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "按文件名筛选，例如 demo / key / icon",
                    singleLine = true,
                    trailing = if (query.isNotEmpty()) "清除" else null,
                    onTrailingClick = { query = "" },
                )
                Spacer(Modifier.height(10.dp))
                if (filtered.isEmpty()) {
                    EmptyState("没有匹配「$query」的 PNG 文件")
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = Space.BottomPad),
                    ) {
                        if (demoEntry != null) {
                            item(key = "demo-${demoEntry.path}", span = { GridItemSpan(maxLineSpan) }) {
                                PngDemoCell(vm, base, demoEntry)
                            }
                        }
                        items(gridEntries, key = { it.path }) { e ->
                            PngGridCell(vm, base, e)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PngDemoCell(vm: AppViewModel, base: SkinPackageInfo, e: SkinEntry) {
    val thumb = base.thumbnails[e.path]
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Space.InnerRadius))
            .background(Color(0x99FFFFFF))
            .border(1.dp, Color(0xF2FFFFFF), RoundedCornerShape(Space.InnerRadius))
            .clickable(enabled = thumb != null) { vm.openLightbox(e) }
            .padding(8.dp),
    ) {
        val w = thumb?.width ?: e.width.coerceAtLeast(1)
        val h = thumb?.height ?: e.height.coerceAtLeast(1)
        val ratio = (w.toFloat() / h.coerceAtLeast(1)).coerceIn(0.85f, 2.4f)
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(ratio)
                .clip(RoundedCornerShape(12.dp))
                .checkerboard(7.dp),
        ) {
            if (thumb != null) {
                Image(
                    bitmap = thumb.asImageBitmap(),
                    contentDescription = e.path,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(4.dp),
                )
            }
            PillBadge(
                text = "demo 预览",
                tint = P.Ink,
                bg = Color(0xE6FFFDF8),
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(e.path, style = T.Mono.copy(fontSize = 10.5.sp, color = P.Ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            "${e.width}×${e.height} px · ${vm.formatBytes(e.sizeBytes)} · 点按全屏查看",
            style = T.Tiny,
        )
    }
}

@Composable
private fun PngGridCell(vm: AppViewModel, base: SkinPackageInfo, e: SkinEntry) {
    val thumb = base.thumbnails[e.path]
    Column(
        modifier = Modifier
            .fillMaxWidth()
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
                    Text("×", color = P.Ink, fontSize = 19.sp)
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
