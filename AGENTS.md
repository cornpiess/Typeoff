# 给 AI 编程代理的说明

项目：完全本地运行的安卓语音输入法。先读 `产品与技术方案.md`。

## 硬性约束

- 语音和文字不得离开设备。联网代码只能用于下载模型，且集中在一个下载模块。
- 不引入统计、广告、崩溃上报 SDK；不新增权限（CI 会检查）。
- 录音不落盘。
- 模型只在 `:ai` 进程加载。模型文件不提交到仓库。
- 任何润色失败都要退回识别原文。
- 视觉用 Material 3，只用黑白灰：浅色为白底，深色为黑底，跟随系统设置。
  不启用动态取色，不引入彩色主题。颜色定义在 `ui/Theme.kt`。
- 不复制 Typeless、微信输入法的图标、动效和素材。

## 技术栈与架构

- Android 17（compileSdk/targetSdk 37），minSdk 28，只发布 arm64-v8a，原生库需支持 16 KB 页。
- Kotlin、协程与 Flow、Jetpack Compose、Material 3。依赖版本集中在 `gradle/libs.versions.toml`，用最新稳定版。
- 单向数据流：`ui`（无状态 Composable）→ `session/VoiceController`（StateFlow 状态机，不依赖 Android 类）
  → `audio`、`ai`（接口加实现）。`ime` 只做系统对接。
- 手动依赖注入，单模块。规模变大后再考虑 Hilt 和拆模块。
- 状态机的改动要补单元测试。
- 发布包开启 R8。新增依赖时留意体积，有 JNI 回调的库要加 keep 规则，并在真机上验证。

## 构建

仓库不含 Gradle wrapper，由 GitHub Actions 安装 Gradle 9.9.4 并编译，APK 在运行结果的 Artifacts 里。
所有者本地没有 Android 开发环境，所以每次改动后都要确认 Actions 通过。

## 现状

框架能否编译以 GitHub Actions 结果为准；**还没有在真机上运行过**。
识别是占位实现；模型下载未实现。

## 任务（按顺序，一项一个提交）

1. 保持 CI 通过。
2. 固定调试签名（目前每次 CI 生成的签名不同，覆盖安装会失败，卸载会丢模型）。
   用仓库 Secrets 保存密钥库，不要提交到仓库。
3. 接入 sherpa-onnx + SenseVoice-Small int8，替换 `PlaceholderAsrEngine`。
   AAR 从官方 Release 下载并校验 SHA-256。
4. 模型下载模块：HTTPS、断点续传、SHA-256 校验、国内镜像。同时支持手动导入识别模型。
5. 导入润色模型后先试运行，失败则保留原模型；设置页可删除和恢复默认。
6. 在真机上对比 Qwen3.5-0.8B、Qwen3 0.6B，记录耗时、内存、改变原意的比例。
7. 界面打磨：声波、60 秒倒计时、应用图标、无障碍。

注意：`app/build.gradle.kts` 排除了 litertlm 带来的 Play 和 WorkManager 传递依赖，
编译通过不代表运行正常，导入模型后需要在真机上确认不崩溃。

需要真机才能确认的结果不要声称已验证，请写清楚让所有者测试的步骤。
