package shuting.top.pifu

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import shuting.top.pifu.model.SoundRole
import shuting.top.pifu.net.MuseWebGenerator
import shuting.top.pifu.platform.MuseSessionCapture
import shuting.top.pifu.ui.AccountDialogs
import shuting.top.pifu.ui.AccountSheetOverlay
import shuting.top.pifu.ui.BackdropHost
import shuting.top.pifu.ui.BaseLightboxOverlay
import shuting.top.pifu.ui.BasePngGalleryDialog
import shuting.top.pifu.ui.ExportTab
import shuting.top.pifu.ui.GlassCard
import shuting.top.pifu.ui.P
import shuting.top.pifu.ui.PifuTheme
import shuting.top.pifu.ui.SettingsTab
import shuting.top.pifu.ui.SoundTab
import shuting.top.pifu.ui.T
import shuting.top.pifu.ui.UpdateDialogOverlay
import shuting.top.pifu.ui.WorkshopTab

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        CrashGuard.install(applicationContext)
        CrashGuard.mark("MainActivity.onCreate")
        super.onCreate(savedInstanceState)
        runCatching {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            )
        }.onFailure {
            CrashGuard.mark("enableEdgeToEdge 异常: ${it.javaClass.simpleName}: ${it.message}")
        }
        setContent {
            PifuTheme {
                // 上次启动如果崩过：先展示纯文本报错安全页（不创建 ViewModel / 玻璃背景，避免崩溃循环）。
                var crashLog by remember { mutableStateOf(CrashGuard.readPendingCrash(applicationContext)) }
                val pending = crashLog
                if (pending != null) {
                    CrashReportScreen(log = pending, onDismiss = {
                        CrashGuard.clearPendingCrash(applicationContext)
                        crashLog = null
                    })
                } else {
                    AppRoot()
                }
            }
        }
    }
}

@Composable
private fun CrashReportScreen(log: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFFFF8EC))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text("上次启动遇到错误", color = P.Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(
            "日志已经保存在本机。点「复制报错日志」发给我就行；也可以先忽略继续进入 App。",
            color = P.InkDim, fontSize = 12.5.sp, lineHeight = 18.sp,
        )
        Spacer(Modifier.height(10.dp))
        SelectionContainer(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFFFFFDF8), RoundedCornerShape(16.dp))
                    .border(1.dp, Color(0x331E2430), RoundedCornerShape(16.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
            ) {
                Text(
                    text = log,
                    color = P.Ink,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp)
                    .background(Color(0xFF2F7BFF), RoundedCornerShape(50))
                    .clickable { copied = CrashGuard.copyToClipboard(ctx, log) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (copied) "已复制 ✓ 发给我即可" else "复制报错日志",
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp)
                    .background(Color(0xCCFFFFFF), RoundedCornerShape(50))
                    .border(1.dp, Color(0x551E2430), RoundedCornerShape(50))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Text("忽略继续", color = P.Ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun AppRoot() {
    val vm: AppViewModel = viewModel()
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) {
        CrashGuard.mark("AppRoot 首帧已提交")
        // v0.1.3: silent throttled update check on launch; auto-pops the update dialog if newer.
        runCatching { vm.autoCheckUpdateOnLaunch() }
    }
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.onActivityResumed()
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val pickReferences = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(9)) { uris ->
        vm.addReferenceImages(uris)
    }
    val pickBase = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.setBaseFromUri(uri)
    }
    val pickTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.onTreePicked(uri)
    }
    var pendingSoundRole by remember { mutableStateOf<SoundRole?>(null) }
    val pickSound = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val role = pendingSoundRole
        pendingSoundRole = null
        if (uri != null && role != null) vm.setCustomSound(role, uri)
    }
    // v0.1.5: visible Muse live session returns the pulled latest generated image here.
    val launchMuseSession = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == android.app.Activity.RESULT_OK) {
            val bmp = MuseSessionCapture.pending
            MuseSessionCapture.pending = null
            if (bmp != null) vm.acceptMuseSessionCapture(bmp)
        }
    }
    DisposableEffect(Unit) {
        vm.museSessionLauncher = { intent -> runCatching { launchMuseSession.launch(intent) } }
        onDispose { vm.museSessionLauncher = null }
    }

    LaunchedEffect(vm.toast) {
        if (vm.toast != null) {
            delay(2800)
            vm.clearToast()
        }
    }

    BackdropHost(style = vm.backdrop) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            TopBar(vm)
            Box(modifier = Modifier.weight(1f)) {
                Crossfade(targetState = vm.tab, label = "pifu-tabs") { tab ->
                    when (tab) {
                        0 -> WorkshopTab(
                            vm = vm,
                            onPickReferences = {
                                runCatching {
                                    pickReferences.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                }
                            },
                            onPickBase = { runCatching { pickBase.launch(arrayOf("*/*")) } },
                            onOpenAccountSheet = { vm.accountSheetOpen = true },
                            onGoExport = { vm.tab = 2 },
                        )
                        1 -> SoundTab(
                            vm = vm,
                            onPickCustomSound = { role ->
                                pendingSoundRole = role
                                runCatching { pickSound.launch(arrayOf("audio/*")) }
                            },
                        )
                        2 -> ExportTab(
                            vm = vm,
                            onPickTree = { runCatching { pickTree.launch(null) } },
                            onGoWorkshop = { vm.tab = 0 },
                        )
                        else -> SettingsTab(vm = vm)
                    }
                }
            }
        }

        // Floating capsule dock
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 12.dp),
        ) {
            LiquidDock(selected = vm.tab, onSelect = { vm.tab = it })
        }

        // Toast pill
        vm.toast?.let { msg ->
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 56.dp, start = 24.dp, end = 24.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xF5FFFDF8))
                    .border(1.dp, Color(0x331E2430), RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            ) {
                Text(msg, style = T.Body.copy(color = P.Ink, fontSize = 12.5.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }

        // Account pool sheet overlay + dialogs
        AccountSheetOverlay(vm)
        AccountDialogs(vm)

        // v0.1.3: dedicated full-screen PNG gallery dialog (all base package PNG previews)
        BasePngGalleryDialog(vm)

        // Real PNG thumbnail lightbox (base package parser gallery)
        BaseLightboxOverlay(vm)

        // v0.1.3: auto-popup LiquidGlass update dialog
        UpdateDialogOverlay(vm)

        // Off-screen 390×844 dp WebView host for the Muse web-session generator.
        // v0.1.5: a real mobile viewport (not 1×1) so React visibility / getBoundingClientRect
        // checks match a visible phone browser; placed off-screen so it never intercepts touches.
        val webState = MuseWebGenerator.uiState
        var webHosted by remember { mutableStateOf(false) }
        if (webState.running) webHosted = true
        if (webHosted) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = (-2000).dp, y = (-2000).dp)
                    .size(390.dp, 844.dp),
            ) {
                AndroidView(
                    factory = { MuseWebGenerator.attach(ctx) },
                    modifier = Modifier.size(390.dp, 844.dp),
                )
            }
        }
    }
}

@Composable
private fun TopBar(vm: AppViewModel) {
    val acc = vm.activeAccount()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("淑婷制作机", style = T.Title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "LiquidGlass 输入法皮肤工坊 · v${vm.currentVersionName}",
                style = T.Caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(Color(0x2BFFFFFF))
                .border(1.dp, Color(0x4DFFFFFF), RoundedCornerShape(50))
                .clickable { vm.accountSheetOpen = true }
                .padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (acc != null) P.Success else P.Warn),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = when {
                    acc != null -> acc.email.ifBlank { "待读取邮箱" }.let { if (it.length > 16) it.take(14) + "…" else it }
                    else -> "登录 Muse"
                },
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = P.Ink,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun LiquidDock(selected: Int, onSelect: (Int) -> Unit) {
    val items = listOf("工坊" to "✦", "音效" to "♪", "导出" to "⇪", "设置" to "⚙")
    GlassCard(
        modifier = Modifier.padding(horizontal = 16.dp),
        shape = RoundedCornerShape(50),
        strong = true,
        contentPadding = PaddingValues(5.dp),
    ) {
        BoxWithConstraints(modifier = Modifier.height(56.dp)) {
            val cell = maxWidth / items.size
            val pillOffset by animateDpAsState(
                targetValue = cell * selected,
                animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow),
                label = "dock-pill",
            )
            Box(
                Modifier
                    .offset(x = pillOffset)
                    .width(cell)
                    .height(56.dp)
                    .padding(2.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0x5CFFFFFF), Color(0x26FFFFFF), Color(0x1AFFFFFF)),
                        )
                    )
                    .border(1.dp, Color(0x8CFFFFFF), RoundedCornerShape(50)),
            )
            Row(Modifier.fillMaxSize()) {
                items.forEachIndexed { index, (label, glyph) ->
                    val active = index == selected
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(56.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable { onSelect(index) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            glyph,
                            fontSize = 16.sp,
                            color = if (active) P.Ink else P.InkFaint,
                        )
                        Text(
                            label,
                            fontSize = 10.5.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) P.Ink else P.InkFaint,
                        )
                    }
                }
            }
        }
    }
}
