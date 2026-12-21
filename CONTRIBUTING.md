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

发布时递增 `app/build.gradle.kts` 的 `versionCode`，更新 `versionName` 和 [更新记录](CHANGELOG.md)。

使用 `feat(scope): 描述`、`fix(scope): 描述`、`docs: 描述` 等标题。PR 需通过单测、发布 Lint、Gradle Wrapper 和仓库文件检查。安全问题请走[私密反馈](SECURITY.md)。

### Android 发布流程

1. 在 `main` 确认测试通过后，推送与 `versionName` 相符的 `vX.Y.Z` 标签。手动运行仅验证构建，不发布。
2. Actions 校验模型和版本，在隔离任务中使用专用证书重新签名，核验证书指纹，发布预发布 APK 和 SHA-256 文件。构建任务和 PR 不使用签名材料。
3. 只分发 Releases 下的签名 APK。不要将签名材料提交至仓库，发布前还需核对第三方资源的授权。
