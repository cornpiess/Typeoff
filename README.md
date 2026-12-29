# Typeoff

**English** | [简体中文](README.zh-CN.md)

A private, on-device voice keyboard and voice notebook for Android. Speech recognition, text polishing and speaker
recognition all run on your phone. The network is only used to download models.

[Download the latest APK](../../releases/latest) · arm64 · Android 16+

> Early stage. Things work, but expect rough edges and please report them.

## Why

Good voice typing usually means sending your voice to someone's server. Typeoff explores how far a phone can go on its
own: no account, no cloud, no analytics, and code you can read to check that.

## What it does

**Voice keyboard**
- Hold to talk. Text appears while you speak and is polished when you let go; one tap brings back the original.
- Light, medium or your own prompt for polishing.
- Small built-in pinyin and English keyboards for fixing words, all behind one globe key: tap to cycle, long-press to
  switch input methods. Hold the space bar to talk from any of them.
- Delete key: swipe up to clear, swipe down to bring it back.

**Notebook**
- **Recordings**: live transcript, speaker labels, rename speakers, fix typos, re-transcribe, export audio.
- **Notes**: type, or hold the button and talk. Dictation is laid out as points.

## How it works

| Job | Model | Runtime |
|---|---|---|
| Speech recognition | SenseVoice-Small (default), X-ASR or Qwen3-ASR 0.6B | [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) |
| Text polishing | Qwen3.5 0.8B (default), 2B, or your own `.litertlm` | [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM), GPU with CPU fallback |
| Speakers | pyannote segmentation 3.0 + 3D-Speaker CAM++ | sherpa-onnx |

Design choices worth knowing:

- **AI runs in a separate process**, loaded on demand and released when idle or under memory pressure, so the keyboard
  survives if the system reclaims the model.
- **Small models are not trusted.** Output that answers a question, invents words or drops content is rejected and the
  original text is kept.
- **Recordings lose nothing.** Audio is cut into short back-to-back segments and every one is transcribed; speaker
  analysis afterwards only assigns labels and never rewrites the text.
- Kotlin, Jetpack Compose, Material 3, monochrome, follows system light/dark. English and Simplified Chinese.

## Limitations

- Far-field, noisy or reverberant audio is still hard. In our simulated noisy multi-speaker test every model we tried got
  more than half of it wrong. Keep the phone close to whoever is talking.
- Speaker labels can be wrong; you can set the number of speakers and regroup.
- The default text model is small. Use the 2B model for better rewriting.
- First run downloads roughly 270 MB (speech) plus 490 MB (text).

## Privacy

- Permissions: microphone, network (model downloads only), and a foreground service with notification for recordings.
- The keyboard never stores audio. Notebook recordings stay in app-private storage until you delete them.
- No analytics, ads or crash reporting. CI fails if a new permission sneaks in.

## Build

You need JDK 21, Android SDK 37 and Gradle 9.9.4 (no wrapper is committed).

```bash
bash scripts/fetch-deps.sh          # downloads the sherpa-onnx AAR and checks its SHA-256
gradle testDebugUnitTest assembleRelease
```

Every push is built by GitHub Actions, which also runs the models on an emulator. See
[CONTRIBUTING.md](CONTRIBUTING.md).

## License and attribution

[Apache License 2.0](LICENSE). You may use, modify and redistribute it, including commercially; keep the
[NOTICE](NOTICE) file and credit this project.

Models are downloaded from their publishers and keep their own licenses: SenseVoice (FunASR Model License), X-ASR and
Qwen (see their model cards; Qwen is Apache-2.0), pyannote segmentation (MIT), 3D-Speaker CAM++ (Apache-2.0).

## Thanks

[sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx), [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM),
[SenseVoice](https://github.com/QwenAudio/SenseVoice), [Qwen](https://github.com/QwenLM), [pyannote](https://github.com/pyannote),
[3D-Speaker](https://github.com/modelscope/3D-Speaker) and the Android Open Source Project.
