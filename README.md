# TinyASR Android IME — 上游核验包

**这是上游核验包，不是 APK 成品。** 先运行一次工作流，收集 TinyASR 当前 C API、模型清单和许可证信息；根据真实接口生成 JNI/Android 适配层后，才能可靠地开启 APK 自动发布。

## 为什么不直接沿用之前的 ZIP
之前的草稿把未经核实的 JNI 函数名、模型路径和模型加载方式写成了固定实现，存在编译失败或运行时不可用的风险。请不要使用旧 ZIP，也不要把旧草稿上传到正式仓库。

## 使用方法
1. 在 GitHub 创建一个空仓库。
2. 解压本 ZIP，将全部文件上传到仓库根目录。必须包含隐藏目录 `.github`。
3. 打开仓库的 **Actions**，启用工作流。
4. 选择 **Inspect TinyASR upstream**，点击 **Run workflow**。
5. 工作流完成后，从 Artifacts 下载 `tinyasr-upstream-inspection`。
6. 将 ZIP 中的 `REPORT.md` 和 `model-repo-files.txt` 发回本对话。

## 当前确认的上游事实
- TinyASR 是 Rust 库，提供 C API；上游文档给出的原生构建命令为 `cargo build --release --features c-api`，并声明头文件位于 `include/tinyasr.h` 与 `include/tinylid.h`。
- 上游模型仓库包含中文、英语等压缩模型；模型文件和引擎代码许可为 GPL-3.0-or-later。
- `tinylid` 提供语音语言识别能力。
- 以上不代表 Android NDK 交叉编译、JNI 适配和 APK 已验证。

## 后续交付目标
核验报告返回后，下一版才会包含真正匹配上游头文件的 JNI 适配、Android 输入法服务、ARM64 NDK 构建和 Release 工作流。最终工作流将生成 unsigned APK Artifact 和 GitHub Release；安装前还需考虑签名。
