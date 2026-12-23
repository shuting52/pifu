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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import shuting.top.pifu.ui.AccountDialogs
import shuting.top.pifu.ui.AccountSheetOverlay
import shuting.top.pifu.ui.BackdropHost
import shuting.top.pifu.ui.ExportTab
import shuting.top.pifu.ui.GlassCard
import shuting.top.pifu.ui.P
import shuting.top.pifu.ui.PifuTheme
import shuting.top.pifu.ui.SettingsTab
import shuting.top.pifu.ui.SoundTab
import shuting.top.pifu.ui.T
import shuting.top.pifu.ui.WorkshopTab

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        setContent {
            PifuTheme {
                AppRoot()
            }
        }
    }
}

@Composable
private fun AppRoot() {
    val vm: AppViewModel = viewModel()
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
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
                    .background(Color(0xE61A1438))
                    .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            ) {
                Text(msg, style = T.Body.copy(color = P.Ink, fontSize = 12.5.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }

        // Account pool sheet overlay + dialogs
        AccountSheetOverlay(vm)
        AccountDialogs(vm)

        // Off-screen WebView host for the Muse web-session generator
        val webState = MuseWebGenerator.uiState
        var webHosted by remember { mutableStateOf(false) }
        if (webState.running) webHosted = true
        if (webHosted) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .size(1.dp)
                    .alpha(0.01f),
            ) {
                AndroidView(factory = { MuseWebGenerator.attach(ctx) }, modifier = Modifier.size(1.dp))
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
            .padding(start = 20.dp, end = 16.dp, top = 8.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("淑婷制作机", style = T.Title)
            Text("LiquidGlass 输入法皮肤工坊 · v${vm.currentVersionName}", style = T.Caption)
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
        modifier = Modifier.padding(horizontal = 20.dp),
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
