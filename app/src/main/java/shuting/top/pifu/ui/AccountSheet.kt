package shuting.top.pifu.ui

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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import shuting.top.pifu.model.AccountDiagnostic
import shuting.top.pifu.model.MuseAccount
import shuting.top.pifu.platform.AccountStore

@Composable
fun AccountSheetOverlay(vm: AppViewModel) {
    if (!vm.accountSheetOpen) return
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x66101A2E))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { vm.accountSheetOpen = false },
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
                .background(Color(0xF7FFFDF8))
                .border(1.dp, Color(0xCCFFFFFF), RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { },
                )
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(44.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0x331E2430)),
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Muse 账号池", style = T.PageTitle)
                    Text("标题是真实登录邮箱 · 同一邮箱重复登录会原地更新 · 诊断只报告真实 HTTP 结果", style = T.Caption)
                }
                Spacer(Modifier.width(8.dp))
                if (vm.accounts.isNotEmpty()) {
                    SoftButton(
                        text = "清空全部",
                        onClick = { vm.clearAccountsConfirm = true },
                        height = 32.dp,
                        tint = P.Rose,
                    )
                }
                Spacer(Modifier.width(6.dp))
                SoftButton(text = "收起", onClick = { vm.accountSheetOpen = false }, height = 32.dp)
            }
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (vm.accounts.isEmpty()) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Space.CardRadius))
                            .background(Color(0x66FFFFFF))
                            .border(1.dp, Color(0x99FFFFFF), RoundedCornerShape(Space.CardRadius))
                            .padding(Space.CardPad),
                    ) {
                        Text("还没有登录任何 Muse 账号", style = T.CardTitle)
                        Spacer(Modifier.height(4.dp))
                        Text("登录会在 muse.ai 登录页完成，成功后自动以真实邮箱保存到账号池；之后生成预览图默认直接用账号自己的会话调用 muse-image-2.0。", style = T.Caption)
                    }
                    Spacer(Modifier.height(12.dp))
                } else {
                    vm.accounts.forEach { acc ->
                        AccountCard(vm, acc)
                        Spacer(Modifier.height(10.dp))
                    }
                }
                Spacer(Modifier.height(4.dp))
                GlassButton(
                    text = "登录新账号",
                    onClick = { vm.accountSheetOpen = false; vm.openLogin() },
                    modifier = Modifier.fillMaxWidth(),
                    primary = true,
                    height = 46.dp,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "登录页是 App 内唯一的 WebView：只抓取登录邮箱与登录 Cookie（绝不读取密码或验证码），登录成功后自动返回。重新登录已有账号时会进入干净会话并锁定该邮箱，登录成别的邮箱会被拦下、不会覆盖。",
                    style = T.Tiny,
                )
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun AccountCard(vm: AppViewModel, acc: MuseAccount) {
    val active = vm.activeAccountId == acc.id && !acc.disabled
    val diag = vm.diagnostics[acc.id]
    val isDiag = vm.diagnosing.contains(acc.id)
    var expanded by remember(acc.id) { mutableStateOf(false) }
    val emailText = acc.email.ifBlank { "待读取邮箱" }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Space.CardRadius))
            .background(if (active) Color(0x8CFFFFFF) else Color(0x5CFFFFFF))
            .border(1.dp, if (active) P.Success.copy(alpha = 0.55f) else Color(0x99FFFFFF), RoundedCornerShape(Space.CardRadius))
            .padding(Space.CardPad),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(P.Aqua.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    (acc.email.firstOrNull() ?: '?').uppercase(),
                    color = P.Aqua, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = emailText,
                    style = T.CardTitle.copy(fontSize = 14.sp, color = if (acc.email.isBlank()) P.Gold else P.Ink),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { vm.editEmailAccountId = acc.id },
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (active) {
                        PillBadge("当前账号", tint = P.Success, bg = P.Success.copy(alpha = 0.16f))
                    } else if (acc.disabled) {
                        PillBadge(
                            if (acc.disabledReason == "quota_full") "已禁用 · 额度用完自动唤醒" else "已禁用 · 手动",
                            tint = P.Danger,
                            bg = P.Danger.copy(alpha = 0.14f),
                        )
                    } else {
                        PillBadge("已保存", tint = P.InkDim)
                    }
                    if (AccountStore.isNewBadge(acc)) {
                        PillBadge("NEW", tint = Color(0xFF2A1A05), bg = P.Gold)
                    }
                }
                Text("保存于 ${AccountStore.formatTime(acc.savedAt)}", style = T.Tiny)
            }
            if (active) Dot(P.Success) else if (acc.disabled) Dot(P.Danger)
        }

        Spacer(Modifier.height(9.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!active && !acc.disabled) {
                SoftButton("切换", onClick = { vm.switchAccount(acc.id) }, height = 32.dp, tint = P.Aqua)
            }
            SoftButton("重新登录", onClick = { vm.relogin(acc) }, height = 32.dp)
            SoftButton(
                text = if (expanded) "详情 ▴" else "详情 ▾",
                onClick = {
                    expanded = !expanded
                    if (expanded && diag == null) vm.diagnoseAccount(acc.id)
                },
                height = 32.dp,
            )
            if (expanded) {
                SoftButton("刷新诊断", onClick = { vm.diagnoseAccount(acc.id) }, height = 32.dp, tint = P.Aqua)
            }
        }
        Spacer(Modifier.height(7.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
            if (acc.disabled) {
                SoftButton("启用", onClick = { vm.enableAccount(acc.id) }, height = 32.dp, tint = P.Success)
            } else {
                SoftButton("禁用", onClick = { vm.disableAccount(acc.id) }, height = 32.dp, tint = P.Warn)
            }
            SoftButton(
                text = if (acc.email.isBlank()) "补全邮箱" else "改邮箱",
                onClick = { vm.editEmailAccountId = acc.id },
                height = 32.dp,
            )
            Spacer(Modifier.weight(1f))
            SoftButton("删除", onClick = { vm.deleteAccount(acc.id) }, height = 32.dp, tint = P.Danger)
        }

        if (expanded) {
            Spacer(Modifier.height(9.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Space.InnerRadius))
                    .background(Color(0x24000000))
                    .padding(10.dp),
            ) {
                Text("真实会话诊断（GET muse.ai/api/me 等，5 跳重定向 + Cookie 合并）", style = T.Caption.copy(fontWeight = FontWeight.SemiBold))
                Spacer(Modifier.height(5.dp))
                when {
                    isDiag -> Text("正在发起真实请求…", style = T.Body.copy(fontSize = 12.sp))
                    diag != null -> DiagBlock(diag)
                    else -> Text("点「详情」发起一次真实诊断。", style = T.Body.copy(fontSize = 12.sp))
                }
            }
        }
    }
}

@Composable
private fun DiagBlock(diag: AccountDiagnostic) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Dot(if (diag.httpStatus in 200..299) P.Success else P.Warn, 6.dp)
        Spacer(Modifier.width(6.dp))
        Text(diag.summary, style = T.Body.copy(fontSize = 12.sp, color = P.Ink))
    }
    Spacer(Modifier.height(3.dp))
    if (diag.planLabel.isNotBlank()) Text("方案：${diag.planLabel}", style = T.Tiny)
    if (diag.remainingPercent != null) Text("剩余额度（接口返回的真实数字）：${diag.remainingPercent}%", style = T.Tiny)
    if (diag.quotaStatus.isNotBlank()) Text("额度状态：${diag.quotaStatus}", style = T.Tiny)
    Text("测量时间 ${AccountStore.formatTime(diag.at)} · 只报告真实 HTTP 结果，找不到额度字段时不会编造数字", style = T.Tiny)
}

@Composable
fun AccountDialogs(vm: AppViewModel) {
    if (vm.clearAccountsConfirm) {
        GlassDialog(onDismiss = { vm.clearAccountsConfirm = false }) {
            Text("清空全部账号？", style = T.PageTitle)
            Spacer(Modifier.height(8.dp))
            Text(
                "将删除账号池里的 ${vm.accounts.size} 个 Muse 账号以及本机保存的登录 Cookie（包括当前账号）。此操作不可撤销，需要重新登录。",
                style = T.Body,
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                GlassButton("取消", onClick = { vm.clearAccountsConfirm = false }, modifier = Modifier.weight(1f), height = 42.dp)
                GlassButton("确认清空", onClick = { vm.clearAllAccounts() }, modifier = Modifier.weight(1f), danger = true, height = 42.dp)
            }
        }
    }
    val editId = vm.editEmailAccountId
    if (editId != null) {
        val acc = vm.accounts.firstOrNull { it.id == editId }
        if (acc == null) {
            vm.editEmailAccountId = null
        } else {
            var text by remember(editId) { mutableStateOf(acc.email) }
            GlassDialog(onDismiss = { vm.editEmailAccountId = null }) {
                Text("编辑账号邮箱", style = T.PageTitle)
                Spacer(Modifier.height(6.dp))
                Text("账号标题始终显示真实登录邮箱；登录时没抓到邮箱时可以在这里补全（仅本地标记，不会伪造登录）。", style = T.Caption)
                Spacer(Modifier.height(10.dp))
                GlassTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = "name@example.com",
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Email,
                    singleLine = true,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    GlassButton("取消", onClick = { vm.editEmailAccountId = null }, modifier = Modifier.weight(1f), height = 40.dp)
                    GlassButton("保存", onClick = { vm.updateAccountEmail(editId, text) }, modifier = Modifier.weight(1f), primary = true, height = 40.dp)
                }
            }
        }
    }
}
