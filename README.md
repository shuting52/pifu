# 淑婷制作机 · 输入法皮肤制作器（shuting.top.pifu）

纯原生 **Kotlin + Jetpack Compose** Android 应用，使用 **LiquidGlass 液态折射玻璃** 主题（无 WebView UI；唯二 WebView 用途是 Muse 网页登录与 Muse 网页会话生图）。

## 功能总览

### 1. 工坊（制作工作流）
1. **参考图与底包**：多选参考效果图 + 选择输入法皮肤底包（`.bds` 百度 / `.ssf` 搜狗 / `.zip` vivo 或通用）。
2. **真实解析底包**：`ZipInputStream` 逐项扫描，列出每张 `.png` 的真实像素尺寸（`BitmapFactory.inJustDecodeBounds`）、`port/` `land/` `.til` `.ini` `.css` 配置与 `.aiff/.ogg/.wav` 音效。底包 PNG 预览折叠为一张摘要卡片，点开独立全屏窗口查看全部缩略图（支持文件名筛选 + 棋盘格全屏放大）。
3. **生成预览图**：默认使用已登录的 **Muse 账号会话**（登录 Cookie）驱动 `muse.ai` 生图，模型默认 **`muse-image-2.0`（Muse Image 2）**，可选 `muse-image-1.0`；生成 26 键 + 9 键概念图，支持 **确认 / 重新生成**。可在设置里填 API Key 作为备用通道（`https://api.meta.ai/v1/images/generations`，见 https://dev.meta.ai/ ）。
4. **1:1 写回底包**：原生 `Bitmap` / `Canvas` 把确认的概念图按每张原图原始尺寸重绘（按键/图标类保留原始透明通道 `DST_IN`）；`default.css` 等配置原样保留 CRLF；更新 `Info.txt` 的 `Name=`（保留 BOM 与 CRLF）；写入 PCM 音效；用自研 `WindowsZipWriter` 重新打包（MS-DOS `create_system=0`、目录 stored、文件 deflated、纯 ASCII 输出文件名）。提供 **PNG 替换前后预览列表**。

### 2. 音效
- 5 套设备端实时合成音效（真实 PCM，44.1kHz 单声道，无外链）：清透水滴 / 元气积木 / 玻璃泡泡 / 机械脆轴 / 复古打字机。
- 每个角色（字母键 / 空格 / 退格 / 回车）一键试听（`AudioTrack`）。
- **按主题随机生成**：以当前风格预设为基底，随机音高 / 衰减 / 明亮度生成 4 个音效（同一种子可复现）。
- **上传自定义音效**：`OpenDocument(audio/*)`，设备端解析/重采样 PCM WAV / AIFF（最长 3 秒）；MP3/M4A/OGG/FLAC 会给出诚实提示。
- 写入底包时映射到 `aj / ajkg / ajsc / ajhc`（`.wav` 写 WAV、`.aiff` 写 AIFF；OGG 无法在设备端编码会跳过并说明）。

### 3. 导出（直接应用输入法）
- 自动检测已安装输入法（`<queries>` 声明 `com.baidu.input`、`com.baidu.input_vivo`、`com.sohu.inputmethod.sogou`、`com.sohu.inputmethod.sogou.vivo`、`com.vivo.ai.ime`、`com.vivo.inputmethod`）。
- 目标预设：百度（`.bds`）、搜狗（`.ssf`）、vivo（`.zip`，出厂输入法可能限制本地导入，已如实提示）、通用。
- 默认保存到公共 `Download/灵镜皮肤/`（`MediaStore.Downloads`，Android 10+ 零存储权限）；支持一次性 SAF `ACTION_OPEN_DOCUMENT_TREE` 持久授权，之后导出直接写入目标文件夹，无需分享。
- 「保存并应用到输入法」定向 `ACTION_VIEW` + `FileProvider` / `content://` 授权唤起输入法；导出历史（大小 / 目标 / 时间 / 重新应用 / 删除）。

### 4. 设置
- **Muse 账号（主通道）**：App 内唯一登录 WebView 加载 `https://muse.ai/` 完成邮箱验证码登录，只抓取登录邮箱 + `Next-Action` + 登录 Cookie（绝不读取密码/验证码），成功后静默自动返回。
- **账号池**：真实邮箱标题（缺失时「待读取邮箱」可点击补全）；同一邮箱重复登录原地更新不重复；5 跳重定向 + Set-Cookie 合并 + 循环检测的真实 HTTP 诊断（只报真实结果，不编造额度）；一键切换 / 禁用（`quota_full` 额度恢复自动唤醒 / `manual`）/ 重新登录（干净会话 + 邮箱预填 + 邮箱不一致阻断保存）/ NEW 徽标 / 玫瑰色「清空全部」带确认；Cookie 保存在 `EncryptedSharedPreferences`（Android Keystore）。
- **生图模型**：默认严格 `muse-image-2.0`，可选 `muse-image-1.0`。
- **API Key 备用通道**（默认折叠）：加密保存 Key，可改 Base URL / 模型 ID。
- **外观**：极光 / 暖沙丘背景；API 31+ 真实 `RenderEffect` 背景模糊，低版本/Build 自动回退半透明玻璃不崩溃。
- **内置更新器**：App 启动时静默检查 `version.json`（节流），发现新版本自动弹出 LiquidGlass 更新弹窗（更新/修复/优化说明 + 立即更新 / 稍后），进度条下载、SHA-256 校验、`REQUEST_INSTALL_PACKAGES` 引导、`FileProvider` 覆盖安装；设置里只显示当前版本与「检查更新」。

## 签名与发版
- 永久发布密钥库：`/workspace/.tools/ime-skin-maker-release.jks`（**不提交到 git**）。
- 详见 [docs/RELEASE.md](docs/RELEASE.md) 与 [docs/android-workflow.yml](docs/android-workflow.yml)。
- 发版命令：

```bash
./gradlew assembleRelease
bash scripts/sign-release.sh app/build/outputs/apk/release/app-release.apk build/ime-skin-maker.apk
```

## 构建环境
- AGP 8.5.2 / Kotlin 2.0.21 / Compose BOM 2024.12.01 / compileSdk 34 / minSdk 26 / targetSdk 34
- JDK 17

## 仓库
- 目标远程：`https://github.com/shuting52/pifu.git`
- `signing.env`、`*.jks`、`*.env`、`local.properties` 已在 `.gitignore`。
