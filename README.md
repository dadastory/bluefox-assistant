<p align="center"><img src="docs/bluefox.svg" width="88" alt="小蓝的蓝狐图标"></p>
<h1 align="center">小蓝 · Bluefox</h1>
<p align="center">一款面向 Android 的中英文语音助手，在手机上听写和朗读，按需连接你选择的语言模型。</p>
<p align="center">v0.1.1 体验版 · Android 12+ · ARM64</p>
<p align="center"><a href="https://github.com/dadastory/bluefox-assistant/releases">下载安装包</a> · <a href="docs/guide.md">使用指南</a> · <a href="#构建与启动">从源码运行</a> · <a href="CONTRIBUTING.md">参与贡献</a> · <a href="CHANGELOG.md">更新记录</a></p>

<p align="center">
  <img src="docs/images/home.png" width="30%" alt="小蓝对话首页">
  <img src="docs/images/voice.png" width="30%" alt="语音输入和实时字幕">
  <img src="docs/images/settings.png" width="30%" alt="设置与授权状态">
</p>
<p align="center"><sub>NX1 真机截图 · 对话首页、语音字幕、分类设置（示例数据）</sub></p>

## 现在能做什么

| 场景 | 功能 |
| --- | --- |
| 开口对话 | 按键说话、预设唤醒词、声纹校验、实时字幕、语音播报与连续追问 |
| 离开应用 | 悬浮球轻点说话、长按打开聊天、拖动吸边；可单独关闭口令监听 |
| 日常事务 | 查询时间和电量，管理闹钟、日历、提醒、待办和笔记，按权限调用设备工具 |
| 模型服务 | 支持 DeepSeek、通义千问、智谱、Kimi 等服务，以及兼容接口的自定义地址 |

**离线边界：** 唤醒、声纹、语音识别与合成在本机运行。首次设置需要模型密钥；涉及云端模型的对话会发送文本和必要的工具结果，可能产生费用。

## 项目架构

单个 Android 应用模块，核心代码位于 [`ai.bluefox`](app/src/main/java/ai/bluefox)。

```text
Compose 对话与设置 · 系统助理 · 悬浮球
                  ↓
        MainActivity / Bluefox       会话、权限与生命周期
          ├─ VoiceEngine             本地唤醒、声纹、流式听写与合成
          ├─ AssistantAgent          模型调用与回复流
          ├─ ToolPolicy → Tools      授权判断与设备操作
          └─ Vault / RecordStore     配置、凭据与个人记录
```

## 构建与启动

准备 JDK 17、Python 3.9+、Android SDK 37、Build Tools 37.0.0 和 Platform Tools。设置 `ANDROID_HOME`，将 `platform-tools` 加入 `PATH`。首次准备需联网下载模型与构建依赖。

```bash
# 在仓库根目录准备语音资源和原生桥接代码
python3 -I tools/prepare_jni.py
python3 -I tools/voice.py
python3 -B tools/stream.py

# 运行单元测试，构建并安装到已授权的 ARM64 设备
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n ai.bluefox.assistant/ai.bluefox.MainActivity
```

只需体验版 APK？运行 `./gradlew assemblePreview`，产物在 `app/build/outputs/apk/preview/`。两个版本使用不同包名，升级前请看[安装与更新](docs/guide.md#安装与更新)。

## 路线图

- **交互**：优化小屏、大字体和软键盘下的设置体验，补充真机界面回归测试。
- **语音**：测量噪声环境下的误唤醒率、字幕延迟和持续监听功耗。
- **交付**：完善升级兼容性检查、签名管理和模型分发说明。

## 贡献

一个变更解决一个问题。提交前运行测试，界面变更附脱敏截图，语音变更说明设备与复现条件。详见[贡献指南](CONTRIBUTING.md)。

## 许可证

本项目原创代码采用 [Apache License 2.0](LICENSE)。第三方依赖、模型、音色及相关音频不因本仓库的许可声明而重新授权。资源来源见 [voice.lock](tools/voice.lock)、[stream.lock](tools/stream.lock) 和 [JNI 准备脚本](tools/prepare_jni.py)。
