package io.github.cornpiess.typeoff.ai

/** 输入法进程与 AI 进程之间的消息。Message.arg1 是会话编号。 */
object Protocol {
    const val START = 1
    const val AUDIO = 2
    /** arg2 = 1 表示需要整理 */
    const val STOP = 3
    const val CANCEL = 4
    /** 整理一段已有文字。 */
    const val TEXT = 5

    const val RAW = 101
    const val FINAL = 102
    const val ERROR = 103
    const val PARTIAL = 104

    const val KEY_AUDIO = "audio"
    const val KEY_TEXT = "text"
    const val KEY_PRESET = "preset"
    const val KEY_PROMPT = "prompt"
}
