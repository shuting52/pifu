package shuting.top.pifu

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import shuting.top.pifu.model.AccountDiagnostic
import shuting.top.pifu.model.BaseThumbView
import shuting.top.pifu.model.BatchItemStatus
import shuting.top.pifu.model.BatchPngItem
import shuting.top.pifu.model.ComposeResult
import shuting.top.pifu.model.ExportRecord
import shuting.top.pifu.model.ImageRole
import shuting.top.pifu.model.MuseAccount
import shuting.top.pifu.model.MuseApiConfig
import shuting.top.pifu.model.MuseImageModel
import shuting.top.pifu.model.PcmClip
import shuting.top.pifu.model.PreviewConcept
import shuting.top.pifu.model.ReferenceImage
import shuting.top.pifu.model.ReplaceRecord
import shuting.top.pifu.model.SkinFormat
import shuting.top.pifu.model.SkinPackageInfo
import shuting.top.pifu.model.SoundChoice
import shuting.top.pifu.model.SoundPreset
import shuting.top.pifu.model.SoundRole
import shuting.top.pifu.model.SoundSlotState
import shuting.top.pifu.model.VersionManifest
import shuting.top.pifu.net.AppUpdater
import shuting.top.pifu.net.MuseClient
import shuting.top.pifu.net.MuseHttp
import shuting.top.pifu.net.MuseWebGenerator
import shuting.top.pifu.net.UpdateException
import shuting.top.pifu.platform.AccountStore
import shuting.top.pifu.platform.ImeApplier
import shuting.top.pifu.platform.MuseSessionActivity
import shuting.top.pifu.platform.NativeMuseAuthActivity
import shuting.top.pifu.platform.SettingsStore
import shuting.top.pifu.skin.AudioFormatException
import shuting.top.pifu.skin.KeycapPreset
import shuting.top.pifu.skin.KeycapPresets
import shuting.top.pifu.skin.SkinComposer
import shuting.top.pifu.skin.SkinPackageParser
import shuting.top.pifu.skin.SoundStudio
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Context get() = getApplication()

    // ------------------------------------------------------------ shell
    var tab by mutableStateOf(0)
    var toast by mutableStateOf<String?>(null)
    var backdrop by mutableStateOf(SettingsStore.getBackdrop(ctx))

    fun showToast(msg: String) { toast = msg }
    fun clearToast() { toast = null }

    fun chooseBackdrop(style: Int) {
        backdrop = style
        SettingsStore.setBackdrop(ctx, style)
    }

    // ------------------------------------------------------------ Muse accounts
    val accounts = mutableStateListOf<MuseAccount>()
    var activeAccountId by mutableStateOf(AccountStore.activeAccountId(ctx))
    val diagnostics = mutableStateMapOf<String, AccountDiagnostic>()
    val diagnosing = mutableStateListOf<String>()
    var accountSheetOpen by mutableStateOf(false)
    var clearAccountsConfirm by mutableStateOf(false)
    var editEmailAccountId by mutableStateOf<String?>(null)

    init {
        // v0.1.1: every startup step is guarded — a broken store / Keystore must never crash launch.
        CrashGuard.mark("AppViewModel.init")
        runCatching { reloadAccounts() }
            .onFailure { CrashGuard.mark("reloadAccounts 异常: ${it.javaClass.simpleName}: ${it.message}") }
        runCatching { initDefaultSounds() }
            .onFailure { CrashGuard.mark("initDefaultSounds 异常: ${it.javaClass.simpleName}: ${it.message}") }
        runCatching { loadHistory() }
            .onFailure { CrashGuard.mark("loadHistory 异常: ${it.javaClass.simpleName}: ${it.message}") }
        runCatching { restoreTreeForTarget(SettingsStore.getImageModel(ctx).let { currentTargetKey() }) }
            .onFailure { CrashGuard.mark("restoreTree 异常: ${it.javaClass.simpleName}: ${it.message}") }
        CrashGuard.mark("AppViewModel.init 完成")
    }

    fun reloadAccounts() {
        val list = runCatching { AccountStore.loadAccounts(ctx) }.getOrDefault(mutableListOf())
        accounts.clear()
        accounts.addAll(list)
        activeAccountId = AccountStore.activeAccountId(ctx)
        if (list.isNotEmpty() && list.none { it.id == activeAccountId && !it.disabled }) {
            val fallback = list.firstOrNull { !it.disabled } ?: list.first()
            activeAccountId = fallback.id
            AccountStore.setActiveAccountId(ctx, fallback.id)
        }
    }

    fun activeAccount(): MuseAccount? = accounts.firstOrNull { it.id == activeAccountId && !it.disabled }
        ?: accounts.firstOrNull { !it.disabled }

    fun openLogin(expectedEmail: String? = null) {
        val i = Intent(ctx, NativeMuseAuthActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (!expectedEmail.isNullOrBlank()) putExtra(NativeMuseAuthActivity.EXTRA_EXPECTED_EMAIL, expectedEmail.trim())
        }
        ctx.startActivity(i)
    }

    fun relogin(account: MuseAccount) = openLogin(account.email.takeIf { it.isNotBlank() })

    fun switchAccount(id: String) {
        val acc = accounts.firstOrNull { it.id == id } ?: return
        if (acc.disabled) {
            showToast("该账号已禁用，请先点「启用」")
            return
        }
        activeAccountId = id
        AccountStore.setActiveAccountId(ctx, id)
        if (acc.cookies.isNotBlank()) AccountStore.applyCookies(acc.cookies)
        showToast("已切换到 ${acc.email.ifBlank { "待读取邮箱" }}")
    }

    fun enableAccount(id: String) {
        val updated = AccountStore.update(ctx, accounts, id) { it.copy(disabled = false, disabledReason = "") }
        reloadAccounts()
        val acc = updated.firstOrNull { it.id == id }
        if (acc != null && activeAccountId.isBlank()) switchAccount(id)
        showToast("已启用账号")
    }

    fun disableAccount(id: String) {
        val diag = diagnostics[id]
        val reason = if (diag?.remainingPercent == 0) "quota_full" else "manual"
        AccountStore.update(ctx, accounts, id) { it.copy(disabled = true, disabledReason = reason) }
        val list = AccountStore.loadAccounts(ctx)
        if (activeAccountId == id) {
            val next = list.firstOrNull { !it.disabled && it.id != id }
            activeAccountId = next?.id.orEmpty()
            AccountStore.setActiveAccountId(ctx, activeAccountId)
        }
        reloadAccounts()
        showToast(if (reason == "quota_full") "已禁用（额度用完 · 恢复后自动唤醒）" else "已禁用账号")
    }

    fun updateAccountEmail(id: String, raw: String) {
        val email = raw.trim()
        if (!MuseHttp.isValidUserEmail(email)) {
            showToast("邮箱格式不正确")
            return
        }
        if (accounts.any { it.id != id && AccountStore.normalizeEmail(it.email) == AccountStore.normalizeEmail(email) }) {
            showToast("该邮箱已在账号池中，无需重复")
            return
        }
        AccountStore.update(ctx, accounts, id) { it.copy(email = email) }
        reloadAccounts()
        editEmailAccountId = null
        showToast("已更新邮箱：$email")
    }

    fun deleteAccount(id: String) {
        val list = AccountStore.loadAccounts(ctx)
        AccountStore.deleteAccount(ctx, list, id)
        diagnostics.remove(id)
        reloadAccounts()
        showToast("已删除账号")
    }

    fun clearAllAccounts() {
        AccountStore.clearAll(ctx)
        diagnostics.clear()
        reloadAccounts()
        clearAccountsConfirm = false
        showToast("已清空全部 Muse 账号")
    }

    fun diagnoseAccount(id: String) {
        val acc = accounts.firstOrNull { it.id == id } ?: return
        if (diagnosing.contains(id)) return
        diagnosing.add(id)
        viewModelScope.launch {
            val diag = withContext(Dispatchers.IO) { MuseHttp.probeAccount(acc) }
            diagnosing.remove(id)
            diagnostics[id] = diag
            if (diag.email.isNotBlank() && acc.email.isBlank() && MuseHttp.isValidUserEmail(diag.email)) {
                AccountStore.update(ctx, accounts, id) { it.copy(email = diag.email) }
                reloadAccounts()
            }
            val latest = accounts.firstOrNull { it.id == id }
            if (latest != null && latest.disabled && latest.disabledReason == "quota_full" && diag.httpStatus in 200..299) {
                AccountStore.update(ctx, accounts, id) { it.copy(disabled = false, disabledReason = "") }
                reloadAccounts()
                showToast("账号额度已恢复，已自动唤醒")
            }
        }
    }

    // ------------------------------------------------------------ settings
    var apiKey by mutableStateOf(SettingsStore.getApiKey(ctx))
    var apiBaseUrl by mutableStateOf(SettingsStore.getBaseUrl(ctx))
    var apiModel by mutableStateOf(SettingsStore.getApiModel(ctx))
    var imageModelId by mutableStateOf(SettingsStore.getImageModel(ctx))
    /** v0.1.3: fixed built-in update manifest URL (never shown in the UI). */
    val updateUrl: String get() = SettingsStore.DEFAULT_UPDATE_URL
    var stylePresetId by mutableStateOf(SettingsStore.getStylePreset(ctx))
    var keycapPresetId by mutableStateOf(SettingsStore.getKeycapPreset(ctx))

    val keycapPreset: KeycapPreset?
        get() = KeycapPresets.byId(keycapPresetId)

    /** Selecting a built-in keycap preset pre-fills its tailored muse-image-2.0 prompt + syncs sound. */
    fun selectKeycapPreset(preset: KeycapPreset) {
        val same = keycapPresetId == preset.id
        keycapPresetId = if (same) "" else preset.id
        SettingsStore.setKeycapPreset(ctx, keycapPresetId)
        if (same) {
            showToast("已取消内置键帽「${preset.name}」")
            return
        }
        stylePrompt = preset.stylePrompt
        SettingsStore.setStylePrompt(ctx, stylePrompt)
        val soundPreset = SoundPreset.entries.firstOrNull { it.id == preset.soundPresetId } ?: SoundPreset.LIQUID_GLASS
        stylePresetId = soundPreset.id
        SettingsStore.setStylePreset(ctx, soundPreset.id)
        for (role in SoundRole.entries) {
            soundSlots[role] = SoundSlotState(role, SoundChoice.Preset(soundPreset), null, null)
        }
        composeResult = null
        composeRecords = emptyList()
        showToast("已选内置键帽：${preset.name}（提示词已填入 · 离线也能写入底包）")
    }

    val imageModel: MuseImageModel
        get() = MuseImageModel.entries.firstOrNull { it.id == imageModelId } ?: MuseImageModel.IMAGE_2

    fun selectImageModel(model: MuseImageModel) {
        imageModelId = model.id
        SettingsStore.setImageModel(ctx, model.id)
    }

    fun saveApiSettings(key: String, base: String, model: String) {
        apiKey = key.trim()
        apiBaseUrl = base.trim().ifBlank { SettingsStore.DEFAULT_BASE_URL }
        apiModel = model.trim().ifBlank { "muse-image-2.0" }
        SettingsStore.setApiKey(ctx, apiKey)
        SettingsStore.setBaseUrl(ctx, apiBaseUrl)
        SettingsStore.setApiModel(ctx, apiModel)
        showToast("已保存 API 备用通道设置")
    }

    // ------------------------------------------------------------ workshop
    val referenceImages = mutableStateListOf<ReferenceImage>()
    var basePackage by mutableStateOf<SkinPackageInfo?>(null)
    var baseLoading by mutableStateOf(false)
    var baseError by mutableStateOf<String?>(null)
    var stylePrompt by mutableStateOf(SettingsStore.getStylePrompt(ctx).ifBlank { MuseClient.buildStylePrompt(SettingsStore.getStylePreset(ctx)) })
    var skinName by mutableStateOf(SettingsStore.getSkinName(ctx))
    val concepts = mutableStateListOf<PreviewConcept>()
    var generatingConceptId by mutableStateOf<String?>(null)
    var genError by mutableStateOf<String?>(null)
    var composing by mutableStateOf(false)
    var composeError by mutableStateOf<String?>(null)
    var composeResult by mutableStateOf<ComposeResult?>(null)
    var composeRecords by mutableStateOf<List<ReplaceRecord>>(emptyList())
    var composeTargetKey by mutableStateOf("")
    var parsedExpanded by mutableStateOf(false)
    var replaceListExpanded by mutableStateOf(false)
    var lightbox by mutableStateOf<BaseThumbView?>(null)
    /** v0.1.3: dedicated full-screen PNG gallery dialog (all base package PNG previews). */
    var pngGalleryOpen by mutableStateOf(false)

    fun openLightbox(entry: shuting.top.pifu.model.SkinEntry) {
        val bmp = basePackage?.thumbnails?.get(entry.path) ?: return
        lightbox = BaseThumbView(entry.path, entry.width, entry.height, entry.sizeBytes, bmp)
    }

    fun closeLightbox() { lightbox = null }

    fun addReferenceImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val added = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching {
                        val name = queryDisplayName(uri) ?: "reference-${System.currentTimeMillis()}.jpg"
                        val thumb = loadSmallBitmap(uri, 320)
                        ReferenceImage(uri, name, thumb, thumb?.width ?: 0, thumb?.height ?: 0)
                    }.getOrNull()
                }
            }
            referenceImages.addAll(added.take((9 - referenceImages.size).coerceAtLeast(0)))
            if (added.isNotEmpty()) showToast("已添加 ${added.size} 张参考图")
        }
    }

    fun removeReference(index: Int) {
        if (index in referenceImages.indices) referenceImages.removeAt(index)
    }

    private fun queryDisplayName(uri: Uri): String? {
        runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) return c.getString(0)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun loadSmallBitmap(uri: Uri, maxEdge: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val t = runCatching { ctx.contentResolver.loadThumbnail(uri, android.util.Size(maxEdge, maxEdge), null) }.getOrNull()
            if (t != null) return t
        }
        return runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            var sample = 1
            while (opts.outWidth / sample > maxEdge * 2 || opts.outHeight / sample > maxEdge * 2) sample *= 2
            val opts2 = BitmapFactory.Options().apply { inSampleSize = sample }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts2) }
        }.getOrNull()
    }

    fun setBaseFromUri(uri: Uri) {
        baseError = null
        baseLoading = true
        composeResult = null
        composeRecords = emptyList()
        cancelBatchInternal(notify = false)
        viewModelScope.launch {
            try {
                val parsed = withContext(Dispatchers.IO) {
                    val name = SkinPackageParser.displayName(ctx, uri)
                    SkinPackageParser.parseUri(ctx, uri, name)
                }
                val initialBatch = withContext(Dispatchers.IO) { buildInitialBatch(parsed) }
                basePackage = parsed
                batchItems.clear()
                batchItems.addAll(initialBatch)
                batchError = null
                batchExpanded = false
                batchRunning = false
                batchPaused = false
                batchCompleted = 0
                batchTotal = 0
                batchCurrentPath = ""
                batchAccountLabel = ""
                if (skinName.isBlank()) {
                    val baseName = parsed.originalName.ifBlank { parsed.format.label + "皮肤" }
                    skinName = "$baseName·淑婷"
                }
                SettingsStore.setSkinName(ctx, skinName)
                showToast("已解析底包：${parsed.entries.size} 个文件 · PNG ${parsed.pngEntries.size} 张")
            } catch (e: Exception) {
                basePackage = null
                batchItems.clear()
                baseError = "底包解析失败：${e.message ?: e.javaClass.simpleName}"
            } finally {
                baseLoading = false
            }
        }
    }

    fun clearBase() {
        cancelBatchInternal(notify = false)
        basePackage = null
        baseError = null
        composeResult = null
        composeRecords = emptyList()
        batchItems.clear()
        batchError = null
        batchExpanded = false
        lightbox = null
        pngGalleryOpen = false
    }

    fun updateStylePrompt(v: String) {
        stylePrompt = v
        SettingsStore.setStylePrompt(ctx, v)
    }

    fun updateSkinName(v: String) {
        skinName = v
        SettingsStore.setSkinName(ctx, v)
    }

    fun selectStylePreset(preset: SoundPreset) {
        val oldAuto = MuseClient.buildStylePrompt(stylePresetId)
        val newAuto = MuseClient.buildStylePrompt(preset.id)
        stylePresetId = preset.id
        SettingsStore.setStylePreset(ctx, preset.id)
        if (stylePrompt.isBlank() || stylePrompt == oldAuto) {
            stylePrompt = newAuto
            SettingsStore.setStylePrompt(ctx, stylePrompt)
        }
        // keep the sound pack in step with the selected visual style
        for (role in SoundRole.entries) {
            val state = SoundSlotState(role, SoundChoice.Preset(preset), null, null)
            soundSlots[role] = state
        }
        showToast("已切换风格：${preset.label}（音效同步）")
    }

    /** v0.1.2: per-concept status chip: "queued" | "generating" | "done" | "error". */
    val conceptPhase = mutableStateMapOf<String, String>()
    private val genQueue = ArrayDeque<String>()
    private var cancelRequested = false

    /** One tap: generate BOTH the 26-key and 9-key preview concepts in one sequential flow. */
    fun generateAllConcepts() {
        if (anyGenerationBusy) {
            showToast(if (batchRunning) "正在逐张生成中，请先暂停或取消后再生成 26+9 预览" else "正在生成中，请稍候…")
            return
        }
        startGeneration(listOf("26", "9"))
    }

    fun generateConcept(id: String) {
        if (anyGenerationBusy) {
            showToast(if (batchRunning) "正在逐张生成中，请先暂停或取消后再生成预览" else "正在生成中，请稍候…")
            return
        }
        startGeneration(listOf(id))
    }

    val anyGenerationBusy: Boolean get() = generatingConceptId != null || batchRunning || recoveringLatest

    private fun startGeneration(ids: List<String>) {
        genError = null
        val account = activeAccount()
        val useWeb = account != null && account.cookies.isNotBlank()
        if (!useWeb && apiKey.isBlank()) {
            genError = "还没有可用的生成通道：请到「设置 → Muse 账号」登录 Muse 账号（推荐，走账号会话），或在「设置 → API Key 备用通道」填写 API Key。"
            ids.forEach { conceptPhase[it] = "error" }
            return
        }
        cancelRequested = false
        genQueue.clear()
        genQueue.addAll(ids)
        conceptPhase.clear()
        ids.forEach { conceptPhase[it] = "queued" }
        startNextGeneration()
    }

    private fun startNextGeneration() {
        val id = genQueue.removeFirstOrNull()
        if (id == null) {
            generatingConceptId = null
            genStatus = ""
            return
        }
        val concept26 = id == "26"
        val label = if (concept26) "26 键" else "9 键"
        val prompt = MuseClient.buildConceptPrompt(concept26, stylePrompt.ifBlank { MuseClient.buildStylePrompt(stylePresetId) }, referenceImages.size, imageModel)
        val account = activeAccount()
        val useWeb = account != null && account.cookies.isNotBlank()
        if (!useWeb && apiKey.isBlank()) {
            conceptPhase[id] = "error"
            genError = "还没有可用的生成通道：请先登录 Muse 账号，或在设置里填写 API Key。"
            startNextGeneration()
            return
        }
        generatingConceptId = id
        conceptPhase[id] = "generating"
        genStatus = if (useWeb) "正在生成 $label 预览图（Muse 账号会话 · ${imageModel.id}）…" else "正在生成 $label 预览图（Meta API · ${imageModel.id}）…"
        val size = if (concept26) "1536x1024" else "1024x1024"

        fun finishWith(result: Result<Pair<Bitmap, String>>, promptForConcept: String) {
            generatingConceptId = null
            val cancelled = cancelRequested || (result.exceptionOrNull()?.message?.contains("已取消") == true)
            result.onSuccess { (bmp, source) ->
                val title = if (concept26) "26 键概念图" else "9 键概念图"
                val subtitle = if (concept26) "全键盘布局 · 用于背景/宽幅素材" else "九宫格布局 · 用于按键/方形素材"
                val existingIdx = concepts.indexOfFirst { it.id == id }
                val concept = PreviewConcept(
                    id = id, title = title, subtitle = subtitle, prompt = promptForConcept, size = size,
                    bitmap = bmp, confirmed = false, source = source,
                )
                if (existingIdx >= 0) concepts[existingIdx] = concept else concepts.add(concept)
                composeResult = null
                composeRecords = emptyList()
                conceptPhase[id] = "done"
                showToast(if (genQueue.isNotEmpty() && !cancelled) "$title 生成完成，继续生成下一张…" else "$title 生成完成，请点「确认」")
            }.onFailure { err ->
                if (cancelled) {
                    conceptPhase.remove(id)
                } else {
                    conceptPhase[id] = "error"
                    genError = "${if (concept26) "26 键" else "9 键"}预览图生成失败：${err.message ?: "未知错误"}"
                }
            }
            if (!cancelled && genQueue.isNotEmpty()) {
                genStatus = "正在准备下一张预览图…"
                viewModelScope.launch {
                    kotlinx.coroutines.delay(700)
                    if (generatingConceptId == null && genQueue.isNotEmpty() && !cancelRequested) startNextGeneration()
                }
            } else {
                genStatus = ""
                if (cancelled) {
                    genQueue.clear()
                    conceptPhase.entries.filter { it.value == "queued" }.forEach { conceptPhase.remove(it.key) }
                }
            }
        }

        if (useWeb) {
            val acc = account!!
            MuseWebGenerator.prepare(ctx)
            MuseWebGenerator.generate(acc.cookies, prompt, imageModel) { result ->
                val mapped = result.map { bmp ->
                    bmp to "Muse 账号会话 · ${acc.email.ifBlank { "待读取邮箱" }} · ${imageModel.id}"
                }.recoverCatching { e ->
                    // surface the real VM layer's error prefix only for non-cancel failures
                    throw Exception(if (e.message?.contains("已取消") == true) e.message else "Muse 网页会话生成失败：${e.message ?: "未知错误"}")
                }
                finishWith(mapped, prompt)
            }
        } else {
            viewModelScope.launch {
                val res: Result<Pair<Bitmap, String>> = try {
                    val cfg = MuseApiConfig(apiKey, apiBaseUrl, if (apiModel.isBlank()) imageModel.id else apiModel)
                    val cfgUse = cfg.copy(model = imageModel.id)
                    val r = withContext(Dispatchers.IO) { MuseClient.generateWithApiKey(cfgUse, prompt, size) }
                    Result.success(r.bitmap to "Meta API 备用通道 · ${imageModel.id}")
                } catch (e: Exception) {
                    Result.failure(Exception("API 通道生成失败：${e.message ?: e.javaClass.simpleName}"))
                }
                finishWith(res, prompt)
            }
        }
    }

    var genStatus by mutableStateOf("")

    fun cancelGeneration() {
        if (generatingConceptId != null || genQueue.isNotEmpty()) {
            cancelRequested = true
            genQueue.clear()
            MuseWebGenerator.cancel()
            generatingConceptId = null
            genStatus = ""
            conceptPhase.entries.filter { it.value == "queued" || it.value == "generating" }.forEach { conceptPhase.remove(it.key) }
            showToast("已取消生成")
        }
    }

    // ------------------------------------------------------------ v0.1.5 抓回最新生成图 / 实时会话
    var recoveringLatest by mutableStateOf(false)

    /** Pull the latest generated image from the logged-in Muse conversation with 1 tap. */
    fun recoverLatestFromMuse() {
        if (recoveringLatest) return
        if (anyGenerationBusy) {
            showToast("正在生成中，请稍候…")
            return
        }
        val acc = activeAccount()
        if (acc == null) {
            genError = "请先登录 Muse 账号，再从 Muse 会话抓回最新生成图"
            return
        }
        if (acc.cookies.isBlank()) {
            genError = "当前账号没有可用的登录 Cookie，请重新登录"
            return
        }
        recoveringLatest = true
        genError = null
        genStatus = "正在从 Muse 会话抓回最新生成图…"
        MuseWebGenerator.prepare(ctx)
        MuseWebGenerator.recoverLatest(acc.cookies) { result ->
            recoveringLatest = false
            genStatus = ""
            result.onSuccess { bmp ->
                acceptRecoveredBitmap(bmp, "Muse 会话抓回 · ${acc.email.ifBlank { "待读取邮箱" }}")
            }.onFailure { e ->
                genError = "抓回最新生成图失败：${e.message ?: "未知错误"}"
            }
        }
    }

    /** Open the visible in-app Muse live session (active account cookies). */
    var museSessionLauncher: ((Intent) -> Unit)? = null

    private fun buildMuseSessionIntent(): Intent? {
        val acc = activeAccount()
        if (acc == null) {
            showToast("请先登录 Muse 账号")
            return null
        }
        if (acc.cookies.isBlank()) {
            showToast("当前账号没有可用的登录 Cookie，请重新登录")
            return null
        }
        return Intent(ctx, MuseSessionActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(MuseSessionActivity.EXTRA_COOKIE, acc.cookies)
            putExtra(MuseSessionActivity.EXTRA_ACCOUNT, acc.email.ifBlank { "待读取邮箱" })
            val liveUrl = runCatching { MuseWebGenerator.currentUrl() }.getOrNull().orEmpty()
            if (liveUrl.startsWith("https://muse.ai") || liveUrl.startsWith("https://www.muse.ai")) {
                putExtra(MuseSessionActivity.EXTRA_URL, liveUrl)
            }
        }
    }

    fun openMuseSession() {
        val i = buildMuseSessionIntent() ?: return
        val launcher = museSessionLauncher
        if (launcher != null) {
            runCatching { launcher(i) }.onFailure {
                runCatching { ctx.startActivity(i) }
            }
        } else {
            runCatching { ctx.startActivity(i) }.onFailure {
                showToast("无法打开实时会话：${it.message ?: it.javaClass.simpleName}")
            }
        }
    }

    fun acceptMuseSessionCapture(bmp: Bitmap) {
        acceptRecoveredBitmap(bmp, "Muse 实时会话抓回")
    }

    fun acceptRecoveredBitmap(bmp: Bitmap, sourceLabel: String = "Muse 会话抓回") {
        val target = listOf("26", "9").firstOrNull { conceptPhase[it] == "error" }
            ?: if (concepts.none { it.id == "26" }) "26" else if (concepts.none { it.id == "9" }) "9" else "26"
        val concept26 = target == "26"
        val title = if (concept26) "26 键概念图" else "9 键概念图"
        val subtitle = if (concept26) "全键盘布局 · 用于背景/宽幅素材" else "九宫格布局 · 用于按键/方形素材"
        val size = if (concept26) "1536x1024" else "1024x1024"
        val concept = PreviewConcept(
            id = target, title = title, subtitle = subtitle,
            prompt = "抓回自 Muse 会话最新生成图", size = size,
            bitmap = bmp, confirmed = false, source = sourceLabel,
        )
        val idx = concepts.indexOfFirst { it.id == target }
        if (idx >= 0) concepts[idx] = concept else concepts.add(concept)
        conceptPhase[target] = "done"
        genError = null
        composeResult = null
        composeRecords = emptyList()
        showToast("已抓回最新生成图 → 放入 $title（请点确认）")
    }

    // ------------------------------------------------------------ v0.1.5 按底包 PNG 数量逐张生成
    val batchItems = mutableStateListOf<BatchPngItem>()
    var batchRunning by mutableStateOf(false)
    var batchPaused by mutableStateOf(false)
    var batchExpanded by mutableStateOf(false)
    var batchCompleted by mutableStateOf(0)
    var batchTotal by mutableStateOf(0)
    var batchCurrentPath by mutableStateOf("")
    var batchAccountLabel by mutableStateOf("")
    var batchError by mutableStateOf<String?>(null)
    private var batchJob: Job? = null
    private var batchCancelled = false
    private val batchBlockedAccounts = mutableSetOf<String>()

    private fun enabledMuseAccounts(): List<MuseAccount> =
        accounts.filter { !it.disabled && it.cookies.isNotBlank() }

    private fun shouldRotateAccount(msg: String): Boolean {
        val m = msg.lowercase(Locale.ROOT)
        return listOf(
            "额度", "quota", "rate limit", "rate_limit", "too many", "429", "上限", "次数",
            "频繁", "登录已失效", "登录已过期", "未登录", "unauthorized", "401", "403",
        ).any { m.contains(it) }
    }

    private fun batchDir(): File = File(ctx.cacheDir, "skinmaker/batch").apply { mkdirs() }

    private fun batchManifestFile(): File = File(batchDir(), "manifest.json")

    private fun baseKeyOf(base: SkinPackageInfo): String {
        val f = File(base.cachePath)
        return "${base.fileName}|${f.length()}"
    }

    private data class RestoredBatchAsset(val file: File, val label: String)

    private fun loadBatchManifest(base: SkinPackageInfo): Map<String, RestoredBatchAsset> {
        val out = LinkedHashMap<String, RestoredBatchAsset>()
        try {
            val f = batchManifestFile()
            if (!f.exists()) return out
            val root = JSONObject(f.readText())
            if (root.optString("baseKey", "") != baseKeyOf(base)) return out
            val arr = root.optJSONArray("items") ?: return out
            val dir = batchDir()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val path = o.optString("path", "")
                val name = o.optString("file", "")
                if (path.isBlank() || name.isBlank()) continue
                val file = File(dir, name)
                if (file.exists() && file.length() > 0L) {
                    out[path] = RestoredBatchAsset(file, o.optString("source", ""))
                }
            }
        } catch (_: Throwable) { /* corrupt manifest ignored */ }
        return out
    }

    private fun saveBatchManifest(base: SkinPackageInfo) {
        runCatching {
            val root = JSONObject()
            root.put("baseKey", baseKeyOf(base))
            val arr = JSONArray()
            batchItems.forEach { item ->
                val f = File(item.outFile)
                if (item.status == BatchItemStatus.DONE && item.outFile.isNotBlank() && f.exists() && f.length() > 0L) {
                    arr.put(
                        JSONObject()
                            .put("path", item.path)
                            .put("file", f.name)
                            .put("source", item.source)
                    )
                }
            }
            root.put("items", arr)
            batchManifestFile().writeText(root.toString())
        }
    }

    private fun isFullyTransparent(bmp: Bitmap): Boolean {
        if (!bmp.hasAlpha()) return false
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return true
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        for (p in px) {
            if (((p ushr 24) and 0xFF) != 0) return false
        }
        return true
    }

    private fun batchSkipReason(base: SkinPackageInfo, e: shuting.top.pifu.model.SkinEntry): String? {
        if (e.width <= 0 || e.height <= 0) return "无法读取尺寸"
        if (e.width <= 16 && e.height <= 16) return "≤16×16 占位图"
        val th = base.thumbnails[e.path]
        if (th != null && isFullyTransparent(th)) return "完全透明占位图"
        return null
    }

    private fun decodeThumbFile(path: String, maxEdge: Int = 168): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxEdge || bounds.outHeight / (sample * 2) >= maxEdge) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeFile(path, opts) ?: return null
        val dm = maxOf(bmp.width, bmp.height)
        if (dm > maxEdge) {
            val scale = maxEdge.toFloat() / dm
            val tw = (bmp.width * scale).toInt().coerceAtLeast(1)
            val th = (bmp.height * scale).toInt().coerceAtLeast(1)
            val scaled = runCatching { Bitmap.createScaledBitmap(bmp, tw, th, true) }.getOrNull()
            if (scaled != null && scaled !== bmp) {
                bmp.recycle()
                return scaled
            }
        }
        return bmp
    }

    private fun buildInitialBatch(base: SkinPackageInfo): List<BatchPngItem> {
        val restored = loadBatchManifest(base)
        return base.pngEntries.map { e ->
            val skip = batchSkipReason(base, e)
            val saved = restored[e.path]
            val savedThumb = saved?.let { decodeThumbFile(it.file.absolutePath) }
            val restoredOk = saved != null && savedThumb != null
            val restoredPath = if (restoredOk) saved?.file?.absolutePath.orEmpty() else ""
            BatchPngItem(
                path = e.path,
                role = e.role,
                width = e.width,
                height = e.height,
                sizeBytes = e.sizeBytes,
                skippedByDefault = skip != null,
                skipReason = skip ?: "",
                selected = if (restoredOk) true else skip == null,
                status = if (restoredOk) BatchItemStatus.DONE else BatchItemStatus.QUEUED,
                bitmap = savedThumb,
                source = if (restoredOk) saved?.label.orEmpty().ifBlank { "已保存的逐张生成图" } else "",
                error = null,
                outFile = restoredPath,
            )
        }
    }

    fun toggleBatchItem(index: Int) {
        if (index !in batchItems.indices) return
        if (batchRunning) {
            showToast("逐张生成进行中，暂停或取消后再调整勾选")
            return
        }
        val cur = batchItems[index]
        batchItems[index] = cur.copy(selected = !cur.selected)
    }

    fun setAllBatchSelected(select: Boolean) {
        if (batchRunning) {
            showToast("逐张生成进行中，暂停或取消后再调整勾选")
            return
        }
        for (i in batchItems.indices) batchItems[i] = batchItems[i].copy(selected = select)
    }

    fun startBatch() {
        if (anyGenerationBusy || batchJob?.isActive == true) {
            showToast("正在生成中，请稍候…")
            return
        }
        if (generatingConceptId != null) {
            showToast("正在生成 26/9 预览图，请等它完成后再逐张生成")
            return
        }
        val base = basePackage ?: return
        val targets = batchItems.withIndex()
            .filter { it.value.selected && it.value.status != BatchItemStatus.DONE }
            .map { it.index }
        if (targets.isEmpty()) {
            val selected = batchItems.count { it.selected }
            batchError = if (selected == 0) {
                "没有勾选要生成的 PNG：展开列表勾选后再生成。"
            } else {
                "所选 $selected 张 PNG 已全部生成，可用单张「重新生成」或取消勾选后重新生成。"
            }
            return
        }
        val accounts = enabledMuseAccounts()
        if (accounts.isEmpty() && apiKey.isBlank()) {
            batchError = "还没有可用的生成通道：请到「设置 → Muse 账号」登录 Muse 账号（推荐），或在「设置 → API Key 备用通道」填写 API Key。"
            return
        }
        batchError = null
        batchPaused = false
        batchCancelled = false
        batchBlockedAccounts.clear()
        batchRunning = true
        batchTotal = targets.size
        batchCompleted = 0
        targets.forEach { i -> batchItems[i] = batchItems[i].copy(status = BatchItemStatus.QUEUED, error = null) }
        batchJob = viewModelScope.launch {
            var nextAccount = accounts.indexOfFirst { it.id == activeAccountId }.let { if (it < 0) 0 else it }
            try {
                for (idx in targets) {
                    while (batchPaused && isActive) delay(300)
                    if (!isActive || batchCancelled) break
                    if (idx !in batchItems.indices) continue
                    nextAccount = runBatchItem(idx, accounts, nextAccount, base)
                    if (batchItems[idx].status == BatchItemStatus.DONE) {
                        batchCompleted += 1
                        saveBatchManifest(base)
                    }
                }
            } catch (_: CancellationException) {
                // cancelled by user
            } finally {
                batchRunning = false
                batchPaused = false
                batchCurrentPath = ""
                batchAccountLabel = ""
                batchItems.indices.forEach { i ->
                    if (batchItems[i].status == BatchItemStatus.GENERATING) {
                        batchItems[i] = batchItems[i].copy(
                            status = if (batchItems[i].bitmap != null) BatchItemStatus.DONE else BatchItemStatus.QUEUED,
                        )
                    }
                }
                batchJob = null
            }
        }
    }

    fun toggleBatchPause() {
        if (!batchRunning) return
        batchPaused = !batchPaused
        showToast(if (batchPaused) "已暂停：当前这一张完成后暂停后续任务" else "已继续逐张生成")
    }

    fun cancelBatch() = cancelBatchInternal(notify = true)

    private fun cancelBatchInternal(notify: Boolean) {
        if (!batchRunning && batchJob == null) return
        batchCancelled = true
        batchPaused = false
        batchJob?.cancel()
        batchJob = null
        if (batchRunning) runCatching { MuseWebGenerator.cancel() }
        batchRunning = false
        batchCurrentPath = ""
        batchAccountLabel = ""
        batchItems.indices.forEach { i ->
            val cur = batchItems[i]
            if (cur.status == BatchItemStatus.GENERATING) {
                batchItems[i] = cur.copy(
                    status = if (cur.bitmap != null) BatchItemStatus.DONE else BatchItemStatus.QUEUED,
                    error = null,
                )
            }
        }
        if (notify) showToast("已取消逐张生成（已完成的会保留）")
    }

    fun resetBatchDoneItems() {
        if (anyGenerationBusy) {
            showToast("正在生成中，请稍候…")
            return
        }
        for (i in batchItems.indices) {
            val cur = batchItems[i]
            if (cur.selected && cur.status == BatchItemStatus.DONE) {
                batchItems[i] = cur.copy(status = BatchItemStatus.QUEUED, error = null)
            }
        }
        batchError = null
        showToast("已把已完成的逐张生成重置为待生成（重新生成后会覆盖旧文件）")
    }

    fun retryBatchItem(index: Int) {
        if (index !in batchItems.indices) return
        if (anyGenerationBusy) {
            showToast(if (batchRunning) "逐张生成进行中，请暂停或取消后再重试单张" else "正在生成中，请稍候…")
            return
        }
        val base = basePackage ?: return
        val accounts = enabledMuseAccounts()
        if (accounts.isEmpty() && apiKey.isBlank()) {
            batchError = "还没有可用的生成通道：请先登录 Muse 账号，或在设置里填写 API Key。"
            return
        }
        batchError = null
        batchCancelled = false
        batchPaused = false
        batchBlockedAccounts.clear()
        batchRunning = true
        batchTotal = 1
        batchCompleted = 0
        batchItems[index] = batchItems[index].copy(selected = true, status = BatchItemStatus.QUEUED, error = null)
        batchJob = viewModelScope.launch {
            val nextAccount = accounts.indexOfFirst { it.id == activeAccountId }.let { if (it < 0) 0 else it }
            try {
                runBatchItem(index, accounts, nextAccount, base)
                if (batchItems[index].status == BatchItemStatus.DONE) {
                    batchCompleted = 1
                    saveBatchManifest(base)
                }
            } catch (_: CancellationException) {
                if (index in batchItems.indices && batchItems[index].status == BatchItemStatus.GENERATING) {
                    val cur = batchItems[index]
                    batchItems[index] = cur.copy(status = if (cur.bitmap != null) BatchItemStatus.DONE else BatchItemStatus.QUEUED)
                }
            } finally {
                batchRunning = false
                batchPaused = false
                batchCurrentPath = ""
                batchAccountLabel = ""
                batchJob = null
            }
        }
    }

    private suspend fun runBatchItem(
        index: Int,
        accounts: List<MuseAccount>,
        startAccountIndex: Int,
        base: SkinPackageInfo,
    ): Int {
        val item = batchItems[index]
        batchItems[index] = item.copy(status = BatchItemStatus.GENERATING, error = null)
        batchCurrentPath = item.path
        val style = stylePrompt.ifBlank { MuseClient.buildStylePrompt(stylePresetId) }
        val prompt = MuseClient.buildBatchAssetPrompt(style, item.path, item.role, item.width, item.height, imageModel)
        val aspect = item.width.toFloat() / item.height.coerceAtLeast(1).toFloat()

        if (accounts.isEmpty()) {
            val sizeArg = when {
                aspect > 1.25f -> "1536x1024"
                aspect < 0.8f -> "1024x1536"
                else -> "1024x1024"
            }
            val res: Result<Bitmap> = try {
                val cfg = MuseApiConfig(apiKey, apiBaseUrl, imageModel.id)
                val r = withContext(Dispatchers.IO) { MuseClient.generateWithApiKey(cfg, prompt, sizeArg) }
                Result.success(r.bitmap)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Result.failure(Exception("API 通道生成失败：${e.message ?: e.javaClass.simpleName}"))
            }
            return if (res.isSuccess) {
                finalizeBatchItem(index, item.path, res.getOrThrow(), "Meta API 备用通道 · ${imageModel.id}", base)
                batchError = null
                startAccountIndex
            } else {
                val msg = res.exceptionOrNull()?.message ?: "未知错误"
                batchItems[index] = batchItems[index].copy(status = BatchItemStatus.ERROR, error = msg)
                batchError = "${item.path}：$msg"
                startAccountIndex
            }
        }

        var lastErr = "未知错误"
        val pos = startAccountIndex.coerceAtLeast(0)
        val ordered = accounts.indices
            .map { accounts[(pos + it) % accounts.size] }
            .filter { it.id !in batchBlockedAccounts }
            .ifEmpty { accounts.indices.map { accounts[(pos + it) % accounts.size] } }
        var attempt = 0
        while (attempt < ordered.size) {
            if (batchCancelled) throw CancellationException("batch-cancelled")
            val acc = ordered[attempt]
            batchAccountLabel = acc.email.ifBlank { "待读取邮箱" }
            val result: Result<Bitmap> = suspendCancellableCoroutine { cont ->
                MuseWebGenerator.prepare(ctx)
                MuseWebGenerator.generate(acc.cookies, prompt, imageModel) { r ->
                    if (cont.isActive) cont.resume(r)
                }
                cont.invokeOnCancellation { MuseWebGenerator.cancel() }
            }
            if (result.isSuccess) {
                val source = "Muse 账号会话 · ${acc.email.ifBlank { "待读取邮箱" }} · ${imageModel.id}"
                finalizeBatchItem(index, item.path, result.getOrThrow(), source, base)
                batchError = null
                return (accounts.indexOf(acc) + 1) % accounts.size
            }
            val msg = result.exceptionOrNull()?.message ?: "未知错误"
            if (msg.contains("已取消")) throw CancellationException(msg)
            lastErr = msg
            if (shouldRotateAccount(msg) && attempt < ordered.size - 1) {
                batchBlockedAccounts.add(acc.id)
                attempt += 1
                batchError = "账号 ${acc.email.ifBlank { "待读取邮箱" }} 额度受限，正在切换下一个账号重试（$attempt/${ordered.size - 1}）…"
                continue
            }
            break
        }
        val errText = "Muse 网页会话生成失败：$lastErr"
        batchItems[index] = batchItems[index].copy(status = BatchItemStatus.ERROR, error = errText)
        batchError = "${item.path}：$errText"
        return startAccountIndex
    }

    private suspend fun finalizeBatchItem(
        index: Int,
        path: String,
        raw: Bitmap,
        source: String,
        base: SkinPackageInfo,
    ) {
        val cur = batchItems[index]
        val w = cur.width.coerceAtLeast(1)
        val h = cur.height.coerceAtLeast(1)
        val outPath: String
        val thumb: Bitmap?
        val saved = withContext(Dispatchers.IO) {
            val fitted = SkinComposer.fitExact(raw, base.thumbnails[path], cur.role, w, h)
            runCatching { raw.recycle() }
            val dir = batchDir()
            val safe = path.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(48).ifBlank { "asset" }
            val outFile = File(dir, "${index}_${Integer.toHexString(path.hashCode())}_${safe}.png")
            FileOutputStream(outFile).use { out -> fitted.compress(Bitmap.CompressFormat.PNG, 100, out) }
            val th = decodeThumbFile(outFile.absolutePath)
            fitted.recycle()
            outFile.absolutePath to th
        }
        outPath = saved.first
        thumb = saved.second
        batchItems[index] = cur.copy(
            status = BatchItemStatus.DONE,
            bitmap = thumb,
            source = source,
            error = null,
            outFile = outPath,
        )
        saveBatchManifest(base)
    }

    fun confirmConcept(id: String) {
        val idx = concepts.indexOfFirst { it.id == id }
        if (idx < 0) return
        val c = concepts[idx]
        concepts[idx] = c.copy(confirmed = !c.confirmed)
        if (c.confirmed) {
            composeResult = null
            composeRecords = emptyList()
        }
    }

    fun composeBase() {
        val base = basePackage ?: run { composeError = "请先在第 1 步选择皮肤底包"; return }
        val confirmed = concepts.filter { it.confirmed }
        val preset = keycapPreset
        val perAssetFiles = batchItems
            .filter { it.selected && it.status == BatchItemStatus.DONE && it.outFile.isNotBlank() && File(it.outFile).exists() }
            .associate { it.path to it.outFile }
        if (confirmed.isEmpty() && preset == null && perAssetFiles.isEmpty()) {
            composeError = "请先在生成的预览图上点「确认」、完成「按底包逐张生成」，或在上方选择一个内置键帽预设（可离线写入），再写入底包"
            return
        }
        if (composing) return
        composeError = null
        composing = true
        composeResult = null
        val target = ImeApplier.targetOf(targetKey)
        val c26 = confirmed.firstOrNull { it.id == "26" }?.bitmap
        val c9 = confirmed.firstOrNull { it.id == "9" }?.bitmap
        val sounds = SoundRole.entries.associateWith { role -> clipOf(role) }
        val stamp = SimpleDateFormat("yyMMdd-HHmm", Locale.US).format(Date())
        val presetTag = if (confirmed.isEmpty() && preset != null) "Builtin-${preset.id}" else stylePresetId.take(12)
        val baseName = "ShutingPifu-$presetTag-$stamp"
        val outName = SkinComposer.sanitizeAscii(baseName, target.ext)
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    SkinComposer.compose(
                        base = base,
                        skinName = skinName.ifBlank { "淑婷制作机皮肤" },
                        concept26 = c26,
                        concept9 = c9,
                        sounds = sounds,
                        outputDir = File(ctx.cacheDir, "skinmaker/out"),
                        outputName = outName,
                        keycapPreset = preset,
                        perAssetFiles = perAssetFiles,
                    )
                }
                val extraNotes = ArrayList<String>(result.notes)
                val baseTarget = formatTargetKey(base.format)
                if (baseTarget != target.key) {
                    extraNotes.add("底包是 ${base.format.label}（.${base.format.ext}）结构，当前导出目标为 ${target.label}（.${target.ext}）：已按底包原结构重打包，跨输入法格式可能无法直接导入。")
                }
                val withNotes = if (extraNotes == result.notes) result else result.copy(notes = extraNotes)
                composeResult = withNotes
                composeRecords = withNotes.records
                composeTargetKey = target.key
                replaceListExpanded = true
                showToast("已 1:1 写入底包：替换 ${withNotes.records.size} 张图片")
            } catch (e: Exception) {
                composeError = "写入底包失败：${e.message ?: e.javaClass.simpleName}"
            } finally {
                composing = false
            }
        }
    }

    private fun formatTargetKey(f: SkinFormat): String = when (f) {
        SkinFormat.BAIDU -> "baidu"
        SkinFormat.SOGOU -> "sogou"
        SkinFormat.VIVO -> "vivo"
        SkinFormat.GENERIC -> "generic"
    }

    // ------------------------------------------------------------ sounds
    val soundSlots = mutableStateMapOf<SoundRole, SoundSlotState>()
    var lastRandomSeed by mutableStateOf<Long?>(null)
    var playingRole by mutableStateOf<SoundRole?>(null)

    private fun initDefaultSounds() {
        val preset = SoundPreset.entries.firstOrNull { it.id == stylePresetId } ?: SoundPreset.LIQUID_GLASS
        for (role in SoundRole.entries) {
            soundSlots[role] = SoundSlotState(role, SoundChoice.Preset(preset), null, null)
        }
    }

    fun clipOf(role: SoundRole): PcmClip {
        val state = soundSlots[role]
        return state?.clip ?: SoundStudio.clipFor(state?.choice ?: SoundChoice.Preset(SoundPreset.LIQUID_GLASS), role)
    }

    fun applyPresetToAll(preset: SoundPreset) {
        for (role in SoundRole.entries) {
            soundSlots[role] = SoundSlotState(role, SoundChoice.Preset(preset), null, null)
        }
        showToast("已选用音效包：${preset.label}")
    }

    fun auditionRole(role: SoundRole) {
        val clip = clipOf(role)
        val err = SoundStudio.play(clip)
        if (err != null) {
            playingRole = null
            showToast("试听播放失败：$err")
            return
        }
        playingRole = role
        viewModelScope.launch {
            kotlinx.coroutines.delay(clip.durationMs + 200)
            if (playingRole == role) playingRole = null
        }
    }

    fun auditionPreset(preset: SoundPreset, role: SoundRole) {
        val clip = SoundStudio.synthesize(preset, role)
        val err = SoundStudio.play(clip)
        if (err != null) {
            playingRole = null
            showToast("试听播放失败：$err")
            return
        }
        playingRole = role
        viewModelScope.launch {
            kotlinx.coroutines.delay(clip.durationMs + 200)
            if (playingRole == role) playingRole = null
        }
    }

    fun auditionChoice(choice: SoundChoice, role: SoundRole) {
        val clip = SoundStudio.clipFor(choice, role)
        val err = SoundStudio.play(clip)
        if (err != null) {
            playingRole = null
            showToast("试听播放失败：$err")
        }
    }

    fun randomizeSounds(seedText: String) {
        val preset = SoundPreset.entries.firstOrNull { it.id == stylePresetId } ?: SoundPreset.LIQUID_GLASS
        val seed = seedText.trim().toLongOrNull() ?: System.currentTimeMillis()
        lastRandomSeed = seed
        for (role in SoundRole.entries) {
            val choice = SoundChoice.Random(preset, seed)
            val clip = SoundStudio.synthesize(preset, role, seed * 31 + role.ordinal * 9973)
            soundSlots[role] = SoundSlotState(role, choice, clip, null)
        }
        showToast("已按主题「${preset.label}」随机生成 4 个音效（种子 $seed）")
    }

    fun useRandomSeed(seed: Long) {
        randomizeSounds(seed.toString())
    }

    fun setCustomSound(role: SoundRole, uri: Uri) {
        viewModelScope.launch {
            try {
                val (clip, name) = withContext(Dispatchers.IO) {
                    val name = queryDisplayName(uri) ?: "custom-${role.fileBase}.wav"
                    val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw AudioFormatException("无法读取所选音频文件")
                    val clip = SoundStudio.decode(bytes, name)
                    clip to name
                }
                soundSlots[role] = SoundSlotState(role, SoundChoice.Custom(clip, name), clip, null)
                showToast("已设置${role.label}自定义音效：$name（${SoundStudio.formatDuration(clip)}）")
            } catch (e: Exception) {
                val msg = when (e) {
                    is AudioFormatException -> e.message ?: "音频格式不支持"
                    else -> "读取音频失败：${e.message ?: e.javaClass.simpleName}"
                }
                val prev = soundSlots[role] ?: SoundSlotState(role, SoundChoice.Preset(SoundPreset.LIQUID_GLASS))
                soundSlots[role] = prev.copy(error = msg)
                showToast(msg)
            }
        }
    }

    fun clearCustomSound(role: SoundRole) {
        val preset = SoundPreset.entries.firstOrNull { it.id == stylePresetId } ?: SoundPreset.LIQUID_GLASS
        soundSlots[role] = SoundSlotState(role, SoundChoice.Preset(preset), null, null)
        showToast("已恢复${role.label}为内置音效")
    }

    // ------------------------------------------------------------ export
    var targetKey by mutableStateOf("baidu")
    var treeUri by mutableStateOf<Uri?>(null)
    var exportName by mutableStateOf("")
    var exporting by mutableStateOf(false)
    var exportMessage by mutableStateOf<String?>(null)
    var exportMessageTone by mutableStateOf(0)
    val history = mutableStateListOf<ExportRecord>()
    var deleteHistoryConfirm by mutableStateOf<String?>(null)

    private fun currentTargetKey(): String = targetKey

    private fun treePrefKey(key: String) = "tree_uri_$key"

    private fun restoreTreeForTarget(key: String) {
        val raw = ctx.getSharedPreferences("pifu_trees_v1", Context.MODE_PRIVATE).getString(treePrefKey(key), null)
        treeUri = raw?.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
    }

    fun selectTarget(key: String) {
        targetKey = key
        restoreTreeForTarget(key)
        exportMessage = null
    }

    fun onTreePicked(uri: Uri) {
        if (ImeApplier.persistTree(ctx, uri)) {
            treeUri = uri
            ctx.getSharedPreferences("pifu_trees_v1", Context.MODE_PRIVATE).edit().putString(treePrefKey(targetKey), uri.toString()).apply()
            showToast("已授权目标文件夹：${ImeApplier.treeLabel(ctx, uri)}（以后导出直接写入）")
        } else {
            showToast("无法持久化文件夹授权，请重新选择")
        }
    }

    fun clearTree() {
        treeUri = null
        ctx.getSharedPreferences("pifu_trees_v1", Context.MODE_PRIVATE).edit().remove(treePrefKey(targetKey)).apply()
        showToast("已清除目标文件夹授权")
    }

    private fun loadHistory() {
        history.clear()
        history.addAll(ImeApplier.loadHistory(ctx))
    }

    fun doExport(applyAfter: Boolean) {
        val composed = composeResult ?: run {
            exportMessage = "还没有可导出的皮肤包：请先在「工坊」完成「1:1 写入底包」"
            exportMessageTone = 2
            return
        }
        val target = ImeApplier.targetOf(targetKey)
        if (composeTargetKey.isNotBlank() && composeTargetKey != target.key) {
            exportMessage = "当前目标已切换为 ${target.label}，请回到「工坊」重新点「1:1 写入底包」以生成对应格式"
            exportMessageTone = 2
            return
        }
        if (exporting) return
        exporting = true
        exportMessage = null
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val src = File(composed.filePath).readBytes()
                    val ext = target.ext
                    val desired = if (exportName.isBlank()) composed.fileName
                    else SkinComposer.sanitizeAscii(exportName, ext)
                    val fileName = if (desired.substringAfterLast('.', "").equals(ext, true)) desired else SkinComposer.sanitizeAscii(desired, ext)
                    val mime = ImeApplier.mimeFor(ext)
                    val tree = treeUri
                    var uri: Uri? = null
                    var location = ""
                    if (tree != null) {
                        uri = ImeApplier.writeToTree(ctx, tree, fileName, mime, src)
                        if (uri != null) location = "${ImeApplier.treeLabel(ctx, tree)}/$fileName"
                    }
                    if (uri == null) {
                        val (u, loc) = ImeApplier.saveToDownloads(ctx, fileName, mime, src)
                        uri = u
                        location = loc
                    }
                    var record = ExportRecord(
                        id = AccountStore.newId("exp"),
                        fileName = fileName,
                        targetKey = target.key,
                        targetLabel = target.label,
                        savedUri = uri.toString(),
                        locationLabel = location,
                        sizeBytes = src.size.toLong(),
                        timestamp = System.currentTimeMillis(),
                    )
                    val list = ImeApplier.loadHistory(ctx).toMutableList()
                    list.add(0, record)
                    ImeApplier.saveHistory(ctx, list.take(60))
                    record
                }
                history.add(0, result)
                exporting = false
                if (applyAfter) {
                    val (ok, msg) = ImeApplier.applyToIme(ctx, Uri.parse(result.savedUri), ImeApplier.mimeFor(target.ext), target)
                    exportMessage = if (ok) "已保存到 ${result.locationLabel} · $msg" else "已保存到 ${result.locationLabel}，但$msg"
                    exportMessageTone = if (ok) 1 else 2
                } else {
                    exportMessage = "已导出：${result.fileName} → ${result.locationLabel}（${formatBytes(result.sizeBytes)}）"
                    exportMessageTone = 1
                }
            } catch (e: Exception) {
                exporting = false
                exportMessage = "导出失败：${e.message ?: e.javaClass.simpleName}"
                exportMessageTone = 3
            }
        }
    }

    fun applyRecord(record: ExportRecord) {
        val target = ImeApplier.targetOf(record.targetKey)
        val (ok, msg) = ImeApplier.openUri(ctx, record.savedUri, ImeApplier.mimeFor(target.ext), target)
        exportMessage = if (ok) msg else "无法应用：$msg"
        exportMessageTone = if (ok) 1 else 2
    }

    fun deleteRecord(record: ExportRecord) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                ImeApplier.deleteSavedFile(ctx, record.savedUri)
                val list = ImeApplier.loadHistory(ctx).filter { it.id != record.id }
                ImeApplier.saveHistory(ctx, list)
            }
            history.removeAll { it.id == record.id }
            deleteHistoryConfirm = null
            showToast("已删除导出记录与文件")
        }
    }

    // ------------------------------------------------------------ updater
    var updateChecking by mutableStateOf(false)
    var updateManifest by mutableStateOf<VersionManifest?>(null)
    var updateError by mutableStateOf<String?>(null)
    var updateMessage by mutableStateOf<String?>(null)
    var updateMessageTone by mutableStateOf(0)
    var downloading by mutableStateOf(false)
    var downloadProgress by mutableStateOf(0)
    var pendingInstallFile by mutableStateOf<File?>(null)
    /** v0.1.3: auto-popup update dialog (launch auto-check or manual check found a newer version). */
    var updateDialogOpen by mutableStateOf(false)
    private var launchUpdateCheckStarted = false
    private var pendingAutoUpdateAfterPermission = false

    val currentVersionName: String get() = BuildConfig.VERSION_NAME
    val currentVersionCode: Int get() = BuildConfig.VERSION_CODE

    /** Silent, throttled launch check: pops the LiquidGlass update dialog only when a newer build exists. */
    fun autoCheckUpdateOnLaunch() {
        if (launchUpdateCheckStarted) return
        launchUpdateCheckStarted = true
        val now = System.currentTimeMillis()
        val last = runCatching { SettingsStore.getLastUpdateCheckAt(ctx) }.getOrDefault(0L)
        if (now - last in 0 until 5 * 60_000L) return
        runCatching { SettingsStore.setLastUpdateCheckAt(ctx, now) }
        viewModelScope.launch {
            try {
                val m = withContext(Dispatchers.IO) { AppUpdater.check(SettingsStore.DEFAULT_UPDATE_URL) }
                if (m.versionCode > BuildConfig.VERSION_CODE) {
                    updateManifest = m
                    updateMessage = "发现新版本 v${m.versionName}（${m.versionCode}）"
                    updateMessageTone = 0
                    updateError = null
                    updateDialogOpen = true
                }
            } catch (_: Exception) {
                // Silent on launch: no network / offline must never bother the user.
            }
        }
    }

    fun checkUpdate() {
        if (updateChecking) return
        updateChecking = true
        updateError = null
        updateMessage = null
        updateManifest = null
        runCatching { SettingsStore.setLastUpdateCheckAt(ctx, System.currentTimeMillis()) }
        viewModelScope.launch {
            try {
                val m = withContext(Dispatchers.IO) { AppUpdater.check(SettingsStore.DEFAULT_UPDATE_URL) }
                updateManifest = m
                if (m.versionCode <= BuildConfig.VERSION_CODE) {
                    updateMessage = "已是最新版本（v$currentVersionName）"
                    updateMessageTone = 1
                } else {
                    updateMessage = "发现新版本 v${m.versionName}"
                    updateMessageTone = 0
                    updateDialogOpen = true
                }
            } catch (e: Exception) {
                updateError = e.message ?: e.javaClass.simpleName
            } finally {
                updateChecking = false
            }
        }
    }

    fun downloadAndInstall() {
        val m = updateManifest ?: return
        if (downloading) return
        if (!AppUpdater.canInstall(ctx)) {
            pendingAutoUpdateAfterPermission = true
            AppUpdater.openInstallPermission(ctx)
            showToast("请先允许「安装未知应用」，返回后将自动开始下载更新")
            return
        }
        downloading = true
        downloadProgress = 0
        updateError = null
        viewModelScope.launch {
            try {
                val file = AppUpdater.download(ctx, m) { pct -> downloadProgress = pct }
                downloading = false
                pendingInstallFile = file
                val (ok, msg) = AppUpdater.installApk(ctx, file)
                updateMessage = msg
                updateMessageTone = if (ok) 1 else 3
            } catch (e: Exception) {
                downloading = false
                updateError = (e as? UpdateException)?.message ?: (e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** Called from Activity.onResume: finish installation after the user returns from the permission screen. */
    fun onActivityResumed() {
        runCatching { reloadAccounts() }
            .onFailure { CrashGuard.mark("onActivityResumed 异常: ${it.javaClass.simpleName}: ${it.message}") }
        if (pendingAutoUpdateAfterPermission && updateManifest != null && !downloading && pendingInstallFile == null) {
            if (AppUpdater.canInstall(ctx)) {
                pendingAutoUpdateAfterPermission = false
                downloadAndInstall()
                return
            }
        }
        val f = pendingInstallFile ?: return
        if (AppUpdater.canInstall(ctx)) {
            pendingInstallFile = null
            val (ok, msg) = AppUpdater.installApk(ctx, f)
            updateMessage = msg
            updateMessageTone = if (ok) 1 else 3
        }
    }

    fun formatBytes(size: Long): String = when {
        size >= 1024 * 1024 -> String.format(Locale.ROOT, "%.2f MB", size / 1048576.0)
        size >= 1024 -> String.format(Locale.ROOT, "%.1f KB", size / 1024.0)
        else -> "$size B"
    }
}
