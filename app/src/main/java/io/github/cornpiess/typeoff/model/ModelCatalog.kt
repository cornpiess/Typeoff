package io.github.cornpiess.typeoff.model

/** 下载后按 [sha256] 校验，任何一个镜像的内容不一致都会被丢弃。 */
data class ModelFile(val path: String, val size: Long, val sha256: String, val urls: List<String>)

/** 可选的语音识别模型。每一种需要各自的加载代码，所以只提供内置的几个。 */
enum class AsrModel(val directory: String, val files: List<ModelFile>) {
    SENSEVOICE("asr", ModelCatalog.senseVoice),
    XASR("asr-xasr", ModelCatalog.xAsr),
    QWEN3("asr-qwen3", ModelCatalog.qwen3),
    ;

    val size get() = files.sumOf { it.size }
}

object ModelCatalog {
    private fun modelScope(repo: String, name: String) = "https://modelscope.cn/models/$repo/resolve/master/$name"

    private fun huggingFace(repo: String, revision: String, name: String) = listOf(
        "https://huggingface.co/$repo/resolve/$revision/$name",
        "https://hf-mirror.com/$repo/resolve/$revision/$name",
    )

    private const val SENSE_REPO = "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17"
    private const val SENSE_REVISION = "2365baeacb507f821a0c8120fcee3d484dba7a07"
    private const val SENSE_MODELSCOPE = "pengzhendong/sherpa-onnx-sense-voice-zh-en-ja-ko-yue"

    private fun sense(name: String, size: Long, sha: String) = ModelFile(
        "asr/$name", size, sha,
        listOf(modelScope(SENSE_MODELSCOPE, name)) + huggingFace(SENSE_REPO, SENSE_REVISION, name),
    )

    val senseVoice = listOf(
        sense("model.int8.onnx", 239_233_841, "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51"),
        sense("tokens.txt", 315_894, "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc"),
    )

    private const val XASR_REPO = "csukuangfj2/sherpa-onnx-x-asr-zipformer-transducer-zh-en-punct-int8-2026-06-03"
    private const val XASR_REVISION = "ce812cc05d858539a68dd42e86f4fd7a9ce1acf0"

    private fun x(local: String, name: String, size: Long, sha: String) =
        ModelFile("asr-xasr/$local", size, sha, huggingFace(XASR_REPO, XASR_REVISION, name))

    val xAsr = listOf(
        x("encoder.onnx", "encoder-epoch-99-avg-1.int8.onnx", 161_744_450, "fe0198b52626f2a1012ebb6d6a7259c5137c4c964f3a524135e353f4687b5d14"),
        x("decoder.onnx", "decoder-epoch-99-avg-1.onnx", 11_309_084, "a9fe7c320337e6f510809c028a8accf074d45f42aab852e2d29830babc41a3f9"),
        x("joiner.onnx", "joiner-epoch-99-avg-1.int8.onnx", 2_581_422, "aedb7fa697b2ab43f20499826fff7c997eea7d67db77be97769aeeeb726e63b3"),
        x("tokens.txt", "tokens.txt", 58_806, "b818a60878b9aae978cbb8ad594acbd403d76d1af2e31ef4197c84e2dbdba27c"),
    )

    private fun qwen(local: String, remote: String, size: Long, sha: String) =
        ModelFile("asr-qwen3/$local", size, sha, listOf(modelScope("zengshuishui/Qwen3-ASR-onnx", remote)))

    val qwen3 = listOf(
        qwen("conv_frontend.onnx", "model_0.6B/conv_frontend.onnx", 44_148_281, "d22dc4423e0940e49884e903d2ea2f7e5567c14fc1aed97e4e26d6b8f208ef9e"),
        qwen("encoder.onnx", "model_0.6B/encoder.int8.onnx", 182_491_662, "60748d3e6744a57c9c91e1b17424a6c2990567e8adceb0783940c03ed98fa9d9"),
        qwen("decoder.onnx", "model_0.6B/decoder.int8.onnx", 755_914_231, "4f6885be5959ae26af3089d38ee7972c5fafbeeb1cf8d5e76eab6d8b61ca5771"),
        qwen("tokenizer/merges.txt", "tokenizer/merges.txt", 1_671_853, "8831e4f1a044471340f7c0a83d7bd71306a5b867e95fd870f74d0c5308a904d5"),
        qwen("tokenizer/vocab.json", "tokenizer/vocab.json", 2_776_833, "ca10d7e9fb3ed18575dd1e277a2579c16d108e32f27439684afa0e10b1440910"),
        qwen("tokenizer/tokenizer_config.json", "tokenizer/tokenizer_config.json", 12_487, "4942d005604266809309cabc9f4e9cb89ce855d59b14681fdc0e1cc62ea26c4c"),
    )

    private const val EMBEDDING_NAME = "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx"
    private const val SEGMENTATION_REPO = "csukuangfj/sherpa-onnx-pyannote-segmentation-3-0"

    /** 录音笔记区分说话人用：pyannote 分段（MIT）和 3D-Speaker CAM++ 声纹（Apache-2.0）。 */
    val speaker = listOf(
        ModelFile(
            "speaker/segmentation.int8.onnx", 1_540_506,
            "d582f4b4c6b48205de7e0643c57df0df5615a3c176189be3fc461e9d18827b5d",
            listOf(modelScope("pengzhendong/sherpa-onnx-pyannote-segmentation-3-0", "model.int8.onnx")) +
                huggingFace(SEGMENTATION_REPO, "9403a6902bb58e3d5ae8c7e77c3422de279db2e0", "model.int8.onnx"),
        ),
        ModelFile(
            "speaker/embedding.onnx", 28_281_165,
            "53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b",
            huggingFace("csukuangfj/speaker-embedding-models", "main", EMBEDDING_NAME) +
                "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/$EMBEDDING_NAME",
        ),
    )

    private const val POLISH_REPO = "litert-community/Qwen3.5-0.8B"
    private const val ENHANCED_REPO = "litert-community/Qwen3.5-2B"

    private fun llm(path: String, repo: String, revision: String, name: String, size: Long, sha: String) =
        ModelFile(path, size, sha, listOf(modelScope(repo, name)) + huggingFace(repo, revision, name))

    val polish = llm(
        "polish-default.litertlm", POLISH_REPO, "c35e1d1b0a855f085b3ddd970061b0a409293c47",
        "Qwen3.5-0.8B_mixed48_h1024.litertlm", 486_539_264,
        "61c65dbcaa86461184df1b60a82941c5d3e65fb535411d1b2192ccf222e98b35",
    )

    val enhanced = llm(
        "polish-enhanced.litertlm", ENHANCED_REPO, "fd68c5270d9757025b047568ccd08acfbb9b9b29",
        "Qwen3.5-2B_int8_fp16_gpu_composite_v0200.litertlm", 2_043_740_160,
        "b3cb155924a5b60e82063bcfc1e3cdd14914ea58da6667b28ab633121f102e1b",
    )
}
