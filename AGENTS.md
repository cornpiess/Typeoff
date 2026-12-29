# 给 AI 编程代理的说明

项目：Typeoff，完全本地运行的安卓语音输入法。界面支持英文和简体中文。早期设计见 `docs/design-zh.md`。

## 硬性约束

- 语音和文字不得离开设备。联网代码只能用于下载模型，且集中在一个下载模块。
- 不引入统计、广告、崩溃上报 SDK；不新增权限（CI 会检查）。现有前台服务和通知权限只给录音笔记用。
- 输入法的录音不落盘。只有录音笔记把音频存在应用私有目录，删除笔记时一并删除。
- 模型只在 `:ai` 进程加载。模型文件不提交到仓库。
- 任何润色失败都要退回识别原文。
- 视觉用 Material 3，只用黑白灰：浅色为白底，深色为黑底，跟随系统设置。
  不启用动态取色，不引入彩色主题。颜色定义在 `ui/Theme.kt`。
- 不复制 Typeless、微信输入法的图标、动效和素材。

## 技术栈与架构

- Android 17（compileSdk/targetSdk 37），minSdk 36（Android 16），只发布 arm64-v8a，原生库需支持 16 KB 页。
- Kotlin、协程与 Flow、Jetpack Compose、Material 3。依赖版本集中在 `gradle/libs.versions.toml`，用最新稳定版。
- 单向数据流：`ui`（无状态 Composable）→ `session/VoiceController`（StateFlow 状态机，不依赖 Android 类）
  → `audio`、`ai`（接口加实现）。`ime` 只做系统对接。
- 手动依赖注入，单模块。规模变大后再考虑 Hilt 和拆模块。
- 状态机的改动要补单元测试。
- 发布包开启 R8。新增依赖时留意体积，有 JNI 回调的库要加 keep 规则，并在真机上验证。

## 构建与测试

界面文字放 `res/values` 和 `res/values-zh`，两边都要加。版本号带构建序号和日期，主分支每次通过都发布一个 Release。

仓库不含 Gradle wrapper，由 GitHub Actions 安装 Gradle 9.9.4。所有者本地没有 Android 开发环境，
每次改动后必须确认 Actions 通过：

- `build`：单元测试、发布包、权限检查、64 位与 16KB 页检查；主分支发布到 Releases。
- `device-test`：模拟器上下载模型并运行识别和整理，再用发布包走引导流程并截图（看 `screenshots` 产物）。

签名密钥在仓库 Secrets（`KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`），不要更换，否则用户无法覆盖安装。
sherpa-onnx 由 `scripts/fetch-deps.sh` 下载，升级时同步改版本和 SHA-256。

## 模型与提示词

- 识别可选 SenseVoice（默认）、X-ASR、Qwen3-ASR（`model/ModelCatalog.kt` 的 `AsrModel`，加载代码在 `ai/SherpaAsrEngine.kt`）。
  选择写在 `filesDir/asr-model`、`llm-model`，不用 SharedPreferences（跨进程读不到更新）。
- 整理默认 Qwen3.5-0.8B mixed48。提示词在 `ai/Prompts.kt`，按内容是否含汉字选中文或英文版。
- 这个小模型会回答问题、执行指令、吞内容，
  `ai/PolishGuard.kt` 是兜底。改提示词或换模型前，用同一批句子回归（含问句、指令句、长句、改口）。
- 可选增强整理模型 Qwen3.5-2B（约 2GB），用 `THOROUGH` 提示词和较宽的校验；电脑实测明显好于 0.8B。
- 整理模型优先 GPU，失败退回 CPU（`LiteRtPolishEngine` 的标记文件机制）。GPU 速度未在所有者手机上验证。
- 电脑端实测（仅 CPU）：Qwen3.5 加示例明显好于 Qwen3-0.6B，后者出现过编造。

## 交互约定

- 整理结果只能是纯文本，聊天框不渲染 Markdown。规则部分在 `ai/TextCleaner.kt`。
- 删除键：点按删字、长按连删、上滑清空、下滑找回。“恢复原话”和“撤销清空”是两个独立按钮。
- 只用地球键切换内部键盘（语音、拼音、英文），长按弹出系统输入法选择；任何键盘长按空格说话。
- 左上角四宫格打开功能面板（整理方式、表情符号、笔记、设置），键盘主界面不放其他选项。
- 拼音在 `pinyin/`（词库来自 AOSP PinyinIME），英文在 `english/`。中文键盘可在设置里关闭，非中文系统默认关。
- 整理方式：轻整理、中度整理、自定义提示词（`ai/PolishRequest.kt`）。自定义结果不做校验。
- 标点和表情收在“符号”面板。底部至少留 48dp，避开系统按钮。

## 录音笔记

- 首页是 `ui/NotesActivity`（双列瀑布流），设置和引导在 `ui/SettingsActivity`。
- `note/RecordingService` 运行在 `:ai` 进程，与输入法共用 `ai/ModelHub` 里的模型，结果写入 `filesDir/notes/<id>/note.json`。
- **首要目标是转写完整**：录音首尾相接地切成 3–8 秒的段（`note/Processing.kt` 的 `Segmenter`），全部识别，不删语气词。
- 边录边出字：空闲时识别正在说的部分，写进 `note.partial`。
- 停止后只用整段分析（pyannote + CAM++）给已有小句分配说话人，**不要重新识别**。超过 20 分钟跳过，单次最长 60 分钟。
- 不自动摘要。用户点“校对错别字”才用整理模型，用户会把文字复制给更强的模型。
- 电脑模拟实测（2026-12-29）：远场、混响、噪声是识别差的主因；降噪（GTCRN、DPDFNet）反而更差，Paraformer 不如 SenseVoice，FireRedASR2 慢 8 倍且无稳定优势。
- 首页按钮：点按录会议，长按口述一条笔记。笔记分 `RECORDING` 和 `MEMO` 两类；`MEMO` 是可编辑的长文本。
- 笔记整理：0.8B 做结构化实测会编内容，所以默认模型只校对，分行由 `TextCleaner.outline` 按规则做；
  更大的模型可直接整理，但必须通过 `PolishGuard.faithful`。原话必须能找回。
- 参考过的同类开源项目：Summarised、Andrecord、MeetingMins（只参考做法，没有复制代码）。

## 待办（按优先级）

1. 根据所有者的真机反馈修问题，记录耗时、内存、改变原意的比例。
2. 热词与个人词库；历史记录（默认关闭）。
3. 长语音按停顿分段（VAD），避免边说边识别越来越慢。
4. 整理模型的中文微调。
5. 界面：声波、无障碍；设置里支持手动导入识别模型。
6. 真机验证可选识别模型的速度和内存。

需要真机才能确认的结果不要声称已验证，请写清楚让所有者测试的步骤。
