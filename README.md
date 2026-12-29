# TinyASR Offline IME — Android ARM64 实时语音输入法

基于 TinyASR + TinyLID 的 Android 离线输入法工程。此版本采用 **流式实时识别**：录音过程中按约 100 ms 音频块送入识别会话，语言判断完成后持续接收 TinyASR 的 `commit` / `partial` 事件；稳定文字立即提交到当前输入框，未稳定文字显示在键盘状态栏。支持简体中文和英语自动判断。

- **平台**：Android 8.0+（API 26）
- **ABI**：arm64-v8a
- **模型**：中文、英文识别模型 + TinyLID + Silero VAD，原始模型文件打包进 APK
- **运行方式**：识别完全在设备本地执行，安装后语音识别不需要网络
- **发布**：GitHub Actions 自动编译、上传 Artifact，并自动创建 GitHub Release 附带 APK

> 本项目是社区集成，不是 Telegram 官方应用，也不隶属于 Telegram。

## 使用方式

1. 在 GitHub 新建一个空仓库。
2. 解压本 ZIP，将其中所有文件（包括隐藏目录 `.github`）上传到仓库根目录，提交到 `main` 分支。
3. 打开仓库 **Actions**，等待 `Build and publish TinyASR Offline IME` 工作流完成。
4. 工作流会同时上传 `TinyASR-IME-ARM64-APK` Artifact，并自动在 **Releases** 创建一个预发布版本，APK 文件名为 `TinyASR-IME-arm64-debug.apk`。
5. 下载 APK 并安装到 ARM64 Android 设备。打开应用，授予麦克风权限；再按页面提示启用 TinyASR 输入法并设为当前输入法。
6. 在任意输入框调出 TinyASR 键盘，点击“开始实时语音输入”。语言识别开始后，稳定文字会持续写入输入框；再次点击按钮停止录音并完成最后一段识别。

之后每次向 `main` / `master` 推送代码，都会自动构建 APK 并创建新的 `build-*` GitHub Release。推送 `v*` 格式标签（例如 `v1.0.1`）时，会按该版本标签发布正式 Release。

## GitHub Actions 做什么

- 检出固定 TinyASR 上游提交 `39021c5372df3d311c9968583c60331e03ab097b`。
- 使用 Rust stable + Android NDK 为 `aarch64-linux-android` 编译 TinyASR C API 静态库。
- 从模型仓库下载 `zh.tzf.gz`、`en-ru-uk.tzf.gz`、`tinylid.bin.gz`、`silero_vad.onnx.gz`，验证 gzip 并解压为 APK assets。
- 用 Gradle 构建仅含 `arm64-v8a` 的 APK。
- 上传 Actions Artifact，自动创建 GitHub Release 并附带 APK、模型校验值及上游许可证。

## 实时识别逻辑

1. 录音采样率为 16 kHz、单声道、PCM16，并转换为 TinyASR 所需的 float PCM。
2. 先积累约 3 秒语音，由 TinyLID 在 `zh,en` 候选中自动判断语言；无语音时最多等待约 8 秒后回退中文。
3. 创建对应语言的 `tinyasr_session`，把缓冲音频送入会话，之后持续推送新音频块。
4. `commit` 事件的稳定词立即写入当前输入框；`partial` 事件只显示为临时状态，不重复写入输入框。
5. 停止录音时调用 `tinyasr_session_finish`，提交最后稳定结果。

## 签名说明

默认使用 Android Gradle 自动生成的 **debug 签名**，适合安装和测试。它不是长期正式分发用的个人签名。若要正式分发并保证后续版本可覆盖升级，请在后续版本中接入你自己保管的 release keystore，并将密钥放在 GitHub Secrets；不要把 keystore 或密码提交到仓库。自动 Release 当前会附带可安装的 debug APK。

## 许可与合规

TinyASR 上游声明采用 **GPL-3.0-or-later**。Actions 会从固定上游提交复制其完整 `LICENSE` 并随 Release 发布。分发包含 TinyASR 的二进制时，应遵守 GPL 对对应源代码、许可证和修改说明的要求。模型文件的许可及再分发条件以模型托管方提供的条款为准，发布前请单独核对。

## 验证状态与限制

本工程按已检查的 TinyASR C API 实现流式会话接口，但尚未在真实 Android 设备完成端到端测试。首次云端构建成功只证明 APK 编译通过，不等同于设备实测。若 Actions 失败，请把失败日志发回以便针对性修复。
