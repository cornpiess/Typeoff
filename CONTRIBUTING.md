# Contributing / 参与贡献

Issues and pull requests are welcome, in English or Chinese. 欢迎用中文或英文提 issue 和 PR。

## Before a pull request

1. Open an issue first for larger changes.
2. Keep one topic per pull request.
3. Make sure CI is green: unit tests, release build, permission and 16 KB page checks, emulator run.
4. User-visible text goes into both `res/values/strings.xml` and `res/values-zh/strings.xml`.

## Ground rules

- Voice and text never leave the device. Network code is only for downloading models.
- No analytics, ads or crash-reporting SDKs. New permissions need a very good reason.
- Model files are never committed; downloads are checked against SHA-256.
- If you change a prompt or a model, test it with questions, commands, long sentences and self-corrections.
- Don't copy icons, animations or assets from other products.

Architecture notes for contributors (and coding agents) are in [AGENTS.md](AGENTS.md).

By contributing you agree that your work is licensed under Apache-2.0.
