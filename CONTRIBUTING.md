# 贡献指南

先按 [README](README.md#构建与启动) 准备资源。在 `main` 最新提交上创建 `feat/`、`fix/` 或 `docs/` 分支，一个变更解决一个问题。

## 提交前

- 新增功能或修复缺陷时，补充能验证行为的测试。界面文案同时更新 `values` 和 `values-zh`。
- 运行 `./gradlew testDebugUnitTest assembleDebug` 和 `git diff --cached --check`。修改语音资源时，再运行 `python3 -I tools/voice.py --verify` 与 `python3 -B tools/stream.py --verify`。
- 界面变更检查窄屏、大字体、深浅色和键盘遮挡。涉及录音、权限或后台服务时，说明机型、系统版本、拒权及取消后的表现。无法验证的项目请明确标注。
- 用 `git diff --cached --stat` 核对提交范围。不要提交密钥、签名文件、私人录音、设备标识、内部规划、安装包或模型权重。截图仅使用示例数据。

## 提交与评审

提交标题写清类型和结果，例如 `fix(voice): 取消录音后立即释放麦克风`。合并请求写明问题、方案、验证方法及结果；涉及数据迁移或权限变化时说明影响和回退方式。

## 版本维护

发布时递增 `app/build.gradle.kts` 的 `versionCode`，更新 `versionName` 和 [更新记录](CHANGELOG.md)。体验版沿用最初的本地调试签名，其他开发机自行构建的 APK 不一定能覆盖已有安装。签名材料需私下安全保管，不能提交到仓库。公开分发前请核对模型、音色、音频和依赖的授权条件。

### Android 发布流程

1. 向 `main` 推送或提交 PR 会运行单元测试。手动运行 Android 工作流可构建完整体验版做验证。
2. 更新版本并推送与 `versionName` 一致的 `vX.Y.Z` 标签。工作流校验模型、构建 APK、检查签名和版本，在成功后创建预发布草稿。已存在的发布不会被覆盖。
3. CI 构件使用临时签名，不能作为升级包。维护者在保有原签名的可信环境执行 `./gradlew testDebugUnitTest assemblePreview`，比对上一版签名和包名，确认版本号递增，生成 SHA-256 校验文件。将签名 APK 和校验文件上传到草稿，复核后发布。不要上传签名密钥。
