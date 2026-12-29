package io.github.cornpiess.typeoff.ai

/** 整理方式。CUSTOM 使用用户自己写的提示词。 */
enum class Preset(val label: String) {
    LIGHT("轻整理"), MEDIUM("中度整理"), CUSTOM("自定义"),

    /** 自己的笔记：分标题和要点。只在笔记里用，键盘上不出现。 */
    NOTE("笔记整理"),
    ;

    companion object {
        val keyboard = listOf(LIGHT, MEDIUM, CUSTOM)
    }
}

data class PolishRequest(val preset: Preset, val prompt: String = "")
