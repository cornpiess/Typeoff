package io.github.cornpiess.typeoff.model

/** 下载后按 [sha256] 校验，任何一个镜像的内容不一致都会被丢弃。 */
data class ModelFile(val path: String, val size: Long, val sha256: String, val urls: List<String>)

object ModelCatalog {
    private const val EMBEDDING_NAME = "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx"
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

    private const val ENHANCED_REPO = "litert-community/Qwen3.5-2B"
    private const val ENHANCED_REVISION = "fd68c5270d9757025b047568ccd08acfbb9b9b29"
    const val ENHANCED_NAME = "polish-enhanced.litertlm"

    /** 可选下载：去口头禅、纠同音字明显更好，需要更多内存。 */
    val enhanced = ModelFile(
        ENHANCED_NAME, 2_043_740_160,
        "b3cb155924a5b60e82063bcfc1e3cdd14914ea58da6667b28ab633121f102e1b",
        urls(ENHANCED_REPO, ENHANCED_REPO, ENHANCED_REVISION, "Qwen3.5-2B_int8_fp16_gpu_composite_v0200.litertlm"),
    )

    /** 录音笔记区分说话人用：pyannote 分段（MIT）和 3D-Speaker CAM++ 声纹（Apache-2.0）。 */
    val speaker = listOf(
        ModelFile(
            "speaker/segmentation.int8.onnx", 1_540_506,
            "d582f4b4c6b48205de7e0643c57df0df5615a3c176189be3fc461e9d18827b5d",
            urls(
                "pengzhendong/sherpa-onnx-pyannote-segmentation-3-0",
                "csukuangfj/sherpa-onnx-pyannote-segmentation-3-0",
                "9403a6902bb58e3d5ae8c7e77c3422de279db2e0", "model.int8.onnx",
            ),
        ),
        ModelFile(
            "speaker/embedding.onnx", 28_281_165,
            "53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b",
            listOf("huggingface.co", "hf-mirror.com").map {
                "https://$it/csukuangfj/speaker-embedding-models/resolve/main/$EMBEDDING_NAME"
            } + "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/$EMBEDDING_NAME",
        ),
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
