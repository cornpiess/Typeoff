package io.github.cornpiess.hushtype.model

/** 下载后按 [sha256] 校验，任何一个镜像的内容不一致都会被丢弃。 */
data class ModelFile(val path: String, val size: Long, val sha256: String, val urls: List<String>)

object ModelCatalog {
    private const val ASR_REPO = "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17"
    private const val ASR_REVISION = "2365baeacb507f821a0c8120fcee3d484dba7a07"
    private const val ASR_MODELSCOPE = "pengzhendong/sherpa-onnx-sense-voice-zh-en-ja-ko-yue"
    private const val POLISH_REPO = "litert-community/Qwen3.5-0.8B"
    private const val POLISH_REVISION = "c35e1d1b0a855f085b3ddd970061b0a409293c47"

    // 国内源优先
    private fun urls(scopeRepo: String, repo: String, revision: String, name: String) = listOf(
        "https://modelscope.cn/models/$scopeRepo/resolve/master/$name",
        "https://huggingface.co/$repo/resolve/$revision/$name",
        "https://hf-mirror.com/$repo/resolve/$revision/$name",
    )

    val asr = listOf(
        ModelFile(
            "asr/model.int8.onnx", 239_233_841,
            "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51",
            urls(ASR_MODELSCOPE, ASR_REPO, ASR_REVISION, "model.int8.onnx"),
        ),
        ModelFile(
            "asr/tokens.txt", 315_894,
            "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc",
            urls(ASR_MODELSCOPE, ASR_REPO, ASR_REVISION, "tokens.txt"),
        ),
    )

    val polish = ModelFile(
        "polish-default.litertlm", 486_539_264,
        "61c65dbcaa86461184df1b60a82941c5d3e65fb535411d1b2192ccf222e98b35",
        urls(POLISH_REPO, POLISH_REPO, POLISH_REVISION, "Qwen3.5-0.8B_mixed48_h1024.litertlm"),
    )
}
