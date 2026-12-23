package shuting.top.pifu.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pre-blurred copy of the LiquidGlass backdrop, kept as a tiny software bitmap
 * (1/8 resolution) and upscaled by the GPU when a glass card samples it.
 *
 * v0.1.1: backdrop sampling no longer uses RenderNode / RenderEffect /
 * GraphicsLayer at all. Those native paths crashed on some vivo Android 13
 * devices, and the old `GraphicsLayer.record(...)` call with a captured outer
 * DrawScope never actually captured the backdrop into the layer. A
 * software-downscaled + box-blurred bitmap is cheap, deterministic and safe on
 * every Android version (minSdk 26).
 */
class BackdropLayers(
    val image: ImageBitmap,
    val bitmapWidth: Int,
    val bitmapHeight: Int,
    val hostWidthPx: Int,
    val hostHeightPx: Int,
)

val LocalBackdrop = staticCompositionLocalOf<BackdropLayers?> { null }
val LocalToast = compositionLocalOf<String?> { null }

private const val BACKDROP_DOWNSCALE = 8

@Composable
fun BackdropHost(style: Int, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    var hostSize by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val backdrop = remember(style, hostSize, density) {
        runCatching {
            if (hostSize.width < 2 || hostSize.height < 2) null
            else buildSoftBackdrop(style, hostSize, density)
        }.getOrNull()
    }
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { s -> if (s.width > 0 && s.height > 0 && s != hostSize) hostSize = s },
        ) {
            LiquidBackdrop(style)
        }
        CompositionLocalProvider(LocalBackdrop provides backdrop) {
            Box(Modifier.fillMaxSize(), content = content)
        }
    }
}

/** Renders the backdrop at 1/8 resolution and box-blurs it in software → frosted backdrop. */
private fun buildSoftBackdrop(style: Int, sizePx: IntSize, density: Density): BackdropLayers? {
    val bw = (sizePx.width / BACKDROP_DOWNSCALE).coerceAtLeast(2)
    val bh = (sizePx.height / BACKDROP_DOWNSCALE).coerceAtLeast(2)
    val image = ImageBitmap(bw, bh)
    val canvas = ComposeCanvas(image)
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, canvas, Size(bw.toFloat(), bh.toFloat())) {
        drawLiquidBackdrop(style)
    }
    val bmp = image.asAndroidBitmap()
    val pixels = IntArray(bw * bh)
    bmp.getPixels(pixels, 0, bw, 0, 0, bw, bh)
    boxBlurArgb(pixels, bw, bh, radius = 4, passes = 2)
    bmp.setPixels(pixels, 0, bw, 0, 0, bw, bh)
    return BackdropLayers(image, bw, bh, sizePx.width, sizePx.height)
}

private fun boxBlurArgb(pixels: IntArray, w: Int, h: Int, radius: Int, passes: Int) {
    if (radius <= 0 || w < 3 || h < 3) return
    val r = radius.coerceAtMost(maxOf(1, minOf(w, h) / 4))
    val div = 2 * r + 1
    val tmp = IntArray(pixels.size)
    repeat(passes) {
        // horizontal pass: pixels -> tmp
        for (y in 0 until h) {
            val row = y * w
            var a = 0; var rr = 0; var g = 0; var b = 0
            for (i in -r..r) {
                val c = pixels[row + i.coerceIn(0, w - 1)]
                a += (c ushr 24) and 0xFF; rr += (c ushr 16) and 0xFF
                g += (c ushr 8) and 0xFF; b += c and 0xFF
            }
            for (x in 0 until w) {
                tmp[row + x] = ((a / div) shl 24) or ((rr / div) shl 16) or ((g / div) shl 8) or (b / div)
                val out = pixels[row + (x - r).coerceIn(0, w - 1)]
                val inn = pixels[row + (x + r + 1).coerceIn(0, w - 1)]
                a += ((inn ushr 24) and 0xFF) - ((out ushr 24) and 0xFF)
                rr += ((inn ushr 16) and 0xFF) - ((out ushr 16) and 0xFF)
                g += ((inn ushr 8) and 0xFF) - ((out ushr 8) and 0xFF)
                b += (inn and 0xFF) - (out and 0xFF)
            }
        }
        // vertical pass: tmp -> pixels
        for (x in 0 until w) {
            var a = 0; var rr = 0; var g = 0; var b = 0
            for (i in -r..r) {
                val c = tmp[i.coerceIn(0, h - 1) * w + x]
                a += (c ushr 24) and 0xFF; rr += (c ushr 16) and 0xFF
                g += (c ushr 8) and 0xFF; b += c and 0xFF
            }
            for (y in 0 until h) {
                pixels[y * w + x] = ((a / div) shl 24) or ((rr / div) shl 16) or ((g / div) shl 8) or (b / div)
                val out = tmp[(y - r).coerceIn(0, h - 1) * w + x]
                val inn = tmp[(y + r + 1).coerceIn(0, h - 1) * w + x]
                a += ((inn ushr 24) and 0xFF) - ((out ushr 24) and 0xFF)
                rr += ((inn ushr 16) and 0xFF) - ((out ushr 16) and 0xFF)
                g += ((inn ushr 8) and 0xFF) - ((out ushr 8) and 0xFF)
                b += (inn and 0xFF) - (out and 0xFF)
            }
        }
    }
}

/**
 * v0.1.2 bright backdrops (both luminous, zero murky dark shadows):
 *  - 0 = 明亮晴空沙丘（默认）: soft morning sky blue + sunlit warm ivory-gold dunes
 *  - 1 = 柔光极光（浅彩）: pastel mint/lavender/peach aurora over pearl white
 */
@Composable
fun LiquidBackdrop(style: Int, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxSize()) {
        drawLiquidBackdrop(style)
    }
}

/** Pure 2D Canvas drawing (no layers / RenderEffect) so it is safe everywhere. */
private fun DrawScope.drawLiquidBackdrop(style: Int) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    if (style == 1) {
        // 柔光极光（浅彩）—— pearl white base with airy pastel aurora
        drawRect(
            Brush.verticalGradient(
                0f to Color(0xFFE9F7FF),
                0.30f to Color(0xFFEDF2FF),
                0.58f to Color(0xFFF8EDFF),
                0.82f to Color(0xFFFFF1E4),
                1f to Color(0xFFFFFAEF),
            )
        )
        drawCircle(
            Brush.radialGradient(
                0f to Color(0x99A8ECFF), 0.45f to Color(0x556FDCFF), 1f to Color(0x006FDCFF),
            ),
            radius = w * 0.78f,
            center = Offset(w * 0.10f, h * 0.14f),
        )
        drawCircle(
            Brush.radialGradient(
                0f to Color(0x99D6C4FF), 0.5f to Color(0x55B9A2FF), 1f to Color(0x00B9A2FF),
            ),
            radius = w * 0.72f,
            center = Offset(w * 0.90f, h * 0.26f),
        )
        drawCircle(
            Brush.radialGradient(
                0f to Color(0x99FFD4B0), 0.45f to Color(0x55FFB88C), 1f to Color(0x00FFB88C),
            ),
            radius = w * 0.88f,
            center = Offset(w * 0.55f, h * 1.0f),
        )
        drawCircle(
            Brush.radialGradient(
                0f to Color(0x88B8F7DC), 0.5f to Color(0x44A6F2D2), 1f to Color(0x00A6F2D2),
            ),
            radius = w * 0.60f,
            center = Offset(w * 0.26f, h * 0.66f),
        )
        // flowing pastel ribbons
        val ribbon = Path().apply {
            moveTo(-w * 0.1f, h * 0.32f)
            cubicTo(w * 0.28f, h * 0.18f, w * 0.55f, h * 0.48f, w * 1.1f, h * 0.26f)
        }
        drawPath(
            ribbon,
            Brush.linearGradient(
                listOf(Color(0x006EE4FF), Color(0x667BD9FF), Color(0x55C6ACFF), Color(0x00FFC49A)),
            ),
            style = Stroke(width = w * 0.11f, cap = androidx.compose.ui.graphics.StrokeCap.Round),
        )
        val ribbon2 = Path().apply {
            moveTo(-w * 0.05f, h * 0.58f)
            cubicTo(w * 0.35f, h * 0.74f, w * 0.62f, h * 0.36f, w * 1.08f, h * 0.62f)
        }
        drawPath(
            ribbon2,
            Brush.linearGradient(
                listOf(Color(0x00C6ACFF), Color(0x4DC6ACFF), Color(0x4DFFC49A), Color(0x00FFA98A)),
            ),
            style = Stroke(width = w * 0.08f, cap = androidx.compose.ui.graphics.StrokeCap.Round),
        )
        // tiny soft pearl sparkles
        val rnd = java.util.Random(11L)
        for (i in 0 until 34) {
            val x = rnd.nextFloat() * w
            val y = rnd.nextFloat() * h * 0.72f
            val r = (0.8f + rnd.nextFloat() * 1.6f) * (w / 1080f).coerceIn(0.25f, 3f)
            drawCircle(Color(0x99FFFFFF), radius = r.coerceAtLeast(0.4f), center = Offset(x, y))
        }
    } else {
        // 明亮晴空沙丘（默认）—— morning sky + sunlit warm ivory-gold desert dunes
        drawRect(
            Brush.verticalGradient(
                0f to Color(0xFFA9DBFF),
                0.20f to Color(0xFFCBE9FF),
                0.42f to Color(0xFFE8F5FF),
                0.60f to Color(0xFFFFF8E8),
                0.76f to Color(0xFFFFF0D2),
                1f to Color(0xFFFFE6B8),
            )
        )
        // warm morning sun glow
        drawCircle(
            Brush.radialGradient(
                0f to Color(0xCCFFF9E3),
                0.35f to Color(0x88FFE7B0),
                1f to Color(0x00FFE7B0),
            ),
            radius = w * 0.62f,
            center = Offset(w * 0.80f, h * 0.16f),
        )
        // soft cool air glow on the left
        drawCircle(
            Brush.radialGradient(
                0f to Color(0x66FFFFFF), 0.5f to Color(0x33FFFFFF), 1f to Color(0x00FFFFFF),
            ),
            radius = w * 0.7f,
            center = Offset(w * 0.12f, h * 0.42f),
        )
        // sunlit dune silhouettes (ivory / honey gold, never dark)
        val d1 = Path().apply {
            moveTo(0f, h * 0.70f)
            cubicTo(w * 0.25f, h * 0.62f, w * 0.45f, h * 0.78f, w * 0.68f, h * 0.72f)
            cubicTo(w * 0.82f, h * 0.68f, w * 0.93f, h * 0.74f, w, h * 0.70f)
            lineTo(w, h); lineTo(0f, h); close()
        }
        drawPath(
            d1,
            Brush.verticalGradient(listOf(Color(0xD9FFE3A6), Color(0xD9F7C978))),
        )
        val d2 = Path().apply {
            moveTo(0f, h * 0.83f)
            cubicTo(w * 0.3f, h * 0.76f, w * 0.55f, h * 0.92f, w, h * 0.81f)
            lineTo(w, h); lineTo(0f, h); close()
        }
        drawPath(
            d2,
            Brush.verticalGradient(listOf(Color(0xCCFFE9BE), Color(0xCCF2BC6E))),
        )
        // delicate cloud wisps
        val rnd = java.util.Random(5L)
        for (i in 0 until 9) {
            val cx = rnd.nextFloat() * w
            val cy = h * (0.08f + rnd.nextFloat() * 0.30f)
            val rx = w * (0.10f + rnd.nextFloat() * 0.16f)
            drawOval(
                Color(0x55FFFFFF),
                topLeft = Offset(cx - rx, cy - rx * 0.34f),
                size = Size(rx * 2f, rx * 0.68f),
            )
        }
    }
}

/**
 * Translucent LiquidGlass card: re-samples the pre-blurred backdrop bitmap at
 * its own window position inside its rounded clip, adds a frosted tint,
 * specular top rim and gloss line.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(Space.CardRadius),
    strong: Boolean = false,
    fillOverride: Color? = null,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(Space.CardPad),
    content: @Composable ColumnScope.() -> Unit,
) {
    val backdrop = LocalBackdrop.current
    var pos by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val borderPx = with(density) { 1.2.dp.toPx() }
    var base = modifier
        .onGloballyPositioned { pos = it.positionInRoot() }
        .clip(shape)
    if (onClick != null) {
        base = base.clickable(onClick = onClick)
    }
    base = base.drawBehind {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@drawBehind
        val radius = runCatching { shape.topStart.toPx(size, this) }.getOrDefault(0f).coerceAtLeast(0f)
        val path = Path().apply {
            addRoundRect(RoundRect(Rect(Offset.Zero, Size(w, h)), CornerRadius(radius, radius)))
        }
        if (backdrop != null && backdrop.hostWidthPx > 0 && backdrop.hostHeightPx > 0) {
            clipPath(path) {
                translate(left = -pos.x, top = -pos.y) {
                    drawImage(
                        image = backdrop.image,
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(backdrop.hostWidthPx, backdrop.hostHeightPx),
                        filterQuality = FilterQuality.Low,
                    )
                }
            }
        }
        // Bright frosted-white glass tint so dark espresso text stays crisp on the sunlit backdrop.
        drawPath(
            path,
            Brush.verticalGradient(
                listOf(
                    fillOverride ?: if (strong) Color(0x99FFFFFF) else Color(0x78FFFFFF),
                    fillOverride?.copy(alpha = (fillOverride.alpha * 0.86f).coerceIn(0f, 1f)) ?: if (strong) Color(0x7AFFFFFF) else Color(0x62FFFFFF),
                    fillOverride?.copy(alpha = (fillOverride.alpha * 0.72f).coerceIn(0f, 1f)) ?: if (strong) Color(0x66FFFFFF) else Color(0x52FFFFFF),
                )
            )
        )
        // soft cool drop shadow under card for airy depth
        drawPath(
            path,
            Color(0x14203048),
            style = Stroke(width = borderPx * 2.2f),
        )
        // top specular rim + delicate bounce
        drawPath(
            path,
            Brush.verticalGradient(
                0f to Color(0xFFFFFFFF),
                0.18f to Color(0xB8FFFFFF),
                0.55f to Color(0x66FFFFFF),
                1f to Color(0xB3FFFFFF),
            ),
            style = Stroke(width = borderPx),
        )
        // crisp gloss line near the top edge
        val glossW = (w - radius * 1.1f).coerceAtLeast(0f)
        if (glossW > borderPx) {
            val gloss = Path().apply {
                addRoundRect(
                    RoundRect(
                        Rect(Offset(radius * 0.55f, borderPx * 1.25f), Size(glossW, borderPx * 2.1f)),
                        CornerRadius(borderPx, borderPx),
                    )
                )
            }
            drawPath(gloss, Color(0xCCFFFFFF))
        }
    }
    Column(modifier = base.padding(contentPadding), content = content)
}

@Composable
fun GlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true,
    height: Dp = 44.dp,
    leading: String? = null,
    dense: Boolean = false,
) {
    val shape = RoundedCornerShape(50)
    val bgBrush = when {
        danger -> Brush.verticalGradient(listOf(Color(0xFFFDE4E8), Color(0xFFF9CBD4)))
        primary -> Brush.verticalGradient(listOf(Color(0xFFBFEFFF), Color(0xFF8FC4FF), Color(0xFFC3B0FF)))
        else -> Brush.verticalGradient(listOf(Color(0xB8FFFFFF), Color(0x8CFFFFFF)))
    }
    Box(
        modifier = modifier
            .height(height)
            .alpha(if (enabled) 1f else 0.42f)
            .clip(shape)
            .background(bgBrush)
            .border(
                1.dp,
                if (primary && !danger) Color(0xF2FFFFFF) else if (danger) Color(0x80D1435B) else Color(0xD9FFFFFF),
                shape,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = if (dense) 8.dp else 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (leading != null) {
                Text(leading, fontSize = if (dense) 12.sp else 14.sp, color = if (primary && !danger) Color(0xFF102A4C) else if (danger) P.Danger else P.Ink, maxLines = 1)
                Spacer(Modifier.width(if (dense) 3.dp else 5.dp))
            }
            Text(
                text = text,
                style = T.Button.copy(fontSize = if (dense) 12.sp else 13.5.sp, color = if (primary && !danger) Color(0xFF102A4C) else if (danger) P.Danger else P.Ink),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun SoftButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = P.Ink,
    height: Dp = 34.dp,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .height(height)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(shape)
            .background(Color(0x99FFFFFF))
            .border(0.9.dp, Color(0xCCFFFFFF), shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun PillChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = P.Aqua,
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (selected) tint.copy(alpha = 0.22f) else Color(0x80FFFFFF))
            .border(1.dp, if (selected) tint.copy(alpha = 0.85f) else Color(0x99FFFFFF), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) tint else P.InkDim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    isPassword: Boolean = false,
    enabled: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    trailing: String? = null,
    onTrailingClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(16.dp)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        singleLine = singleLine,
        minLines = minLines,
        textStyle = T.Body.copy(color = P.Ink, fontSize = 13.5.sp),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(P.Aqua),
        visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        keyboardActions = KeyboardActions.Default,
        decorationBox = { inner ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(Color(0x80FFFFFF))
                    .border(1.dp, Color(0xB3FFFFFF), shape)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
            ) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(placeholder, style = T.Body.copy(color = P.InkFaint))
                    inner()
                }
                if (trailing != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        trailing,
                        fontSize = 12.sp,
                        color = P.Aqua,
                        modifier = if (onTrailingClick != null) Modifier.clickable(onClick = onTrailingClick) else Modifier,
                    )
                }
            }
        },
    )
}

@Composable
fun GlassDialog(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x59101A2E))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        GlassCard(
            modifier = Modifier.fillMaxWidth().clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { },
            ),
            shape = RoundedCornerShape(Space.CardRadius),
            fillOverride = Color(0xF7FFFDF8),
            contentPadding = PaddingValues(20.dp),
            content = content,
        )
    }
}

@Composable
fun NoticeBanner(
    text: String,
    modifier: Modifier = Modifier,
    tone: Int = 0, // 0 info, 1 ok, 2 warn, 3 error
) {
    val color = when (tone) {
        1 -> P.Success
        2 -> P.Warn
        3 -> P.Danger
        else -> P.Aqua
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(color.copy(alpha = 0.14f))
            .border(0.9.dp, color.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .padding(top = 5.dp)
                .size(7.dp)
                .clip(CircleShape)
                .background(color),
        )
        Spacer(Modifier.width(8.dp))
        Text(text, style = T.Body.copy(color = color.copy(alpha = 0.96f), fontSize = 12.5.sp))
    }
}

@Composable
fun PillBadge(text: String, tint: Color = P.InkDim, bg: Color = Color(0x26FFFFFF), modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(0.8.dp, tint.copy(alpha = 0.45f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 2.5.dp),
    ) {
        Text(text, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = tint, maxLines = 1)
    }
}

@Composable
fun Dot(tint: Color, size: Dp = 7.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(tint))
}

@Composable
fun StepHeader(step: Int, title: String, subtitle: String, modifier: Modifier = Modifier, right: @Composable RowScope.() -> Unit = {}) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(Color(0x66FFFFFF), Color(0x2AFFFFFF))))
                .border(1.dp, Color(0x66FFFFFF), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("$step", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = P.Ink)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = T.CardTitle)
            if (subtitle.isNotBlank()) Text(subtitle, style = T.Caption, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        right()
    }
}

@Composable
fun KeyValueRow(key: String, value: String, valueColor: Color = P.Ink) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Text(key, style = T.Caption, modifier = Modifier.width(74.dp))
        Text(value, style = T.Body.copy(color = valueColor, fontSize = 12.sp), modifier = Modifier.weight(1f))
    }
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = T.Caption,
        textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth().padding(vertical = 14.dp),
    )
}
