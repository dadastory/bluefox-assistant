# 离线语音准备与接入

在项目根目录、打包前运行（Python 3.9+，只用标准库）：

```sh
python3 -I tools/voice.py
python3 -I tools/voice.py --verify
```

第一条按 `tools/voice.lock` 的 SHA-256、字节数、目录、ModelScope 仓库、文件修订和文件名准备 `app/src/main/assets/voice/`。只从 `www.modelscope.cn` 请求，重定向逐跳限制为该站及 `cdn-lfs-cn-1.modelscope.cn`、`cdn-lfs-cn-2.modelscope.cn` 的 HTTPS。校验后才替换，超时重跑可跳过已验证文件。第二条完全离线，同时核对生成的中英文关键词和英文发音词典。24 个源文件及派生资源约 363 MiB，不纳入 Git；新工作树需重新准备或复制后校验。发布前另核对各模型、训练数据与声音的分发许可。

- `kws`：WenetSpeech Zipformer 3.3M 三个 int8 网络和词表。只配置“小蓝小蓝”。
- `speaker`：3D-Speaker CAM++，192 维归一化声纹；更换模型后需重新注册。
- `asr`：中文 Paraformer small int8，单句离线解码。
- `tts`：中文 VITS zh-ll，含词典、词表和四份文本规范化规则。

- `en/kws`：GigaSpeech Zipformer 3.3M int8，唤醒词“Hey Blue”，内部标签 `HeyBlue`。
- `en/asr`：Whisper tiny.en int8。`en/tts`：Piper Amy medium int8，准备脚本将 Kokoro 美式英语词典转换为 Piper 音素与间隔符。未收录词语、数字和专名可能漏读。

## 调用约定

调用方集成匹配的 sherpa-onnx Kotlin/JNI、处理权限和前台服务。单个后台线程串行使用一个 `VoiceEngine`，取消时先让 `active()` 返回 false，等待调用结束再 `close()`；原生推理不会被立即打断。`VoiceEngine(context, english = false)` 默认中文；改为 true 使用英文。单 APK 包含两种语言，每个实例只按需加载所选语言，声纹模型共用。切换前关闭旧实例，包括独立播报实例。

`record(onLevel, active)` 和 `listen(profile, onWake, onLevel, active)` 的 `onLevel` 可省略。录音线程每 80 ms 回调一次归一化 PCM 的 RMS × 10（限幅 0..1），不要阻塞。验证成功后先释放麦克风，再调用 `onWake`，可同步播放“我在”或“I'm here”；回调返回且仍 active 时才重新开麦录指令。

注册时引导用户在安静环境分别说三次当前唤醒词。每次调用 `record`，空数组需重录；`enroll` 只检查长度、能量与声纹一致性，不检查注册用语，失败抛出异常。调用方只加密保存最终向量，不保存原始音频。`listen` 在本地持续检测，声纹不匹配时继续等待；通过后回调一次，用户稍停后说指令。5 秒未开口、取消或识别为空时不要发请求；单条指令最长约 15 秒。`speak` 播放完成后再监听。

## 固定应答与试听

在已安装 sherpa-onnx 2.0.4 的开发机上，先运行 `python3 -I tools/voice.py --verify`，再运行 `python3 -I tools/render_prompts.py build/prompts-review`，目标目录必须不存在。脚本按应用双语文案和原模型合成，不在手机上运行。`compare/` 中每个 WAV 先播放旧版、停一秒、再播放新版。重点听 `zh_ack.wav` 的收尾、两种语言的 `preview_line` 和英文密钥提示是否漏读。发音有随机性，重新生成不保证逐字节相同。

确认后将 `new/` 下的 14 个 PCM 复制到 `app/src/main/assets/prompts/`；如需回退，使用同一批次的 `old/`。清理 build 目录前另存需要保留的备份。使用 JDK 17 执行 `./gradlew --offline testDebugUnitTest assembleDebug`，重新打包后生效。长提示在逗号和句末分别预留约 140 和 250 毫秒停顿；不改变动态回答的语速。

## 真机验收

断网实测注册、本人唤醒、他人拒绝、中文识别、播报、取消和麦克风释放；再测嘈杂环境、锁屏、长时间功耗和峰值内存。固定能量门限和 0.55 余弦阈值是初始值，需要按设备和实录样本评估误唤醒、漏检。短语声纹不能防重放，不可作为解锁或敏感操作授权依据。
