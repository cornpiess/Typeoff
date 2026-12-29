# Typeoff

[English](README.md) | **简体中文**

完全在手机本地运行的安卓语音输入法和语音笔记。语音识别、文字整理、说话人区分都在手机上完成，联网只用于下载模型。

[下载最新 APK](../../releases/latest) · arm64 · Android 16 及以上

> 项目还在早期。能用，但会有毛刺，欢迎提 issue。

## 项目目标

好用的语音输入通常意味着把声音传到别人的服务器。Typeoff 想看看一台手机单靠自己能做到什么程度：不要账号、不上云、
不做统计，并且代码公开，任何人都能核查。

## 功能

**语音输入法**
- 按住说话，边说边出字，松手后整理；一键恢复原话。
- 轻整理、中度整理，或自己写提示词。
- 内置轻量的拼音键盘和英文键盘用来改字，统一由一个地球键管理：点按切换，长按换其他输入法；任何键盘按住空格都能说话。
- 删除键上滑清空，下滑撤回。

**笔记本**
- **录音**：实时转写、区分说话人、改名、校对错别字、重新转写、导出音频。
- **笔记**：打字，或按住按钮口述，自动排成要点。

## 技术方案

| 任务 | 模型 | 运行时 |
|---|---|---|
| 语音识别 | SenseVoice-Small（默认）、X-ASR 或 Qwen3-ASR 0.6B | [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) |
| 文字整理 | Qwen3.5 0.8B（默认）、2B，或导入自己的 `.litertlm` | [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM)，优先 GPU，失败退回 CPU |
| 说话人 | pyannote segmentation 3.0 + 3D-Speaker CAM++ | sherpa-onnx |

几个关键设计：

- **AI 在独立进程**，按需加载，闲置或内存紧张时释放；模型被系统回收时键盘不会跟着崩。
- **不轻信小模型**：回答问题、编造内容、吞掉内容的输出会被拒绝，保留原文。
- **录音不丢内容**：首尾相接地切成短段并全部识别；事后的说话人分析只分配标签，不改写文字。
- Kotlin、Jetpack Compose、Material 3，黑白配色跟随系统；支持简体中文和英文。

## 目前的局限

- 远场、嘈杂、混响的声音依然很难。在模拟的嘈杂多人对话里，试过的所有模型都错了一半以上。请让手机靠近说话人。
- 说话人标签会分错，可以指定人数重新区分。
- 默认整理模型很小，想要更好的改写请用 2B。
- 首次使用要下载约 270MB（语音）和 490MB（整理）。

## 隐私

- 权限：麦克风、联网（仅下载模型）、录音笔记用的前台服务和通知。
- 输入法从不保存录音。笔记的录音只存在应用私有目录，删除笔记即删除。
- 没有统计、广告和崩溃上报；出现新权限时 CI 会直接失败。

## 构建

需要 JDK 21、Android SDK 37、Gradle 9.9.4（仓库不带 wrapper）。

```bash
bash scripts/fetch-deps.sh          # 下载 sherpa-onnx AAR 并校验 SHA-256
gradle testDebugUnitTest assembleRelease
```

每次推送由 GitHub Actions 编译，并在模拟器上实际运行模型。参与方式见 [CONTRIBUTING.md](CONTRIBUTING.md)，
早期设计思路见 [docs/design-zh.md](docs/design-zh.md)。

## 许可证与署名

[Apache License 2.0](LICENSE)。可以自由使用、修改、分发（含商用），请保留 [NOTICE](NOTICE) 并注明来源。

模型从各自发布方下载，遵循各自的协议：SenseVoice（FunASR 模型协议）、X-ASR 与 Qwen（见模型页，Qwen 为 Apache-2.0）、
pyannote segmentation（MIT）、3D-Speaker CAM++（Apache-2.0）。
