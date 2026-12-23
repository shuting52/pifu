# 淑婷制作机（shuting.top.pifu）发版说明

## 永久签名（统一签名 · 覆盖升级）
- 永久发布密钥库：`/workspace/.tools/ime-skin-maker-release.jks`（别名 `skinsmith`，RSA 4096，有效期至 2059 年）。
- 密码只在 `/workspace/.tools/ime-skin-maker-release.env` 与本地 gitignored 的 `signing.env` 中，**绝不提交到 git**。
- 所有版本必须用同一张证书签名，Android 才能直接覆盖安装（无需卸载），内置更新器也依赖它。
- 构建后需再用 `scripts/sign-release.sh` 做 zipalign + v1 + v2 + v3 签名：

```bash
./gradlew assembleRelease
bash scripts/sign-release.sh \
  app/build/outputs/apk/release/app-release.apk \
  build/ime-skin-maker.apk
```

## GitHub Actions 自动构建
- 工作流文件在 `docs/android-workflow.yml`（GitHub App 令牌没有 workflows 权限，无法直接提交到 `.github/workflows/`；需要自动构建时在 GitHub 网页新建 `.github/workflows/android.yml` 粘贴该文件即可）。
仓库 Secrets 需要配置：
- `SKINMAKER_KEYSTORE_BASE64`：`base64 -w0 /workspace/.tools/ime-skin-maker-release.jks`
- `SKINMAKER_STORE_PASSWORD`
- `SKINMAKER_KEY_ALIAS`（`skinsmith`）
- `SKINMAKER_KEY_PASSWORD`

推一个 `v*` tag（例如 `v0.1.1`）即可自动构建并发布 Release：上传 `ime-skin-maker.apk` 与仓库根目录的 `version.json`。
发新版本前请：把 `app/build.gradle.kts` 的 `versionCode` 加 1、`versionName` 更新，并更新 `version.json`（`sha256` 可填构建产物 SHA-256，更新器会校验）。

## App 内更新地址
默认：`https://github.com/shuting52/pifu/releases/latest/download/version.json`
可在 App「设置 → 版本与更新 → 自定义更新地址」改成任意镜像。
