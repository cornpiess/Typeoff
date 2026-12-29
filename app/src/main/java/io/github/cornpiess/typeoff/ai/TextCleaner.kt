package io.github.cornpiess.typeoff.ai

/** 用确定的规则做整理，不依赖模型能力；没装整理模型时也生效。 */
object TextCleaner {
    private val hesitations = Regex("[嗯呃唔]+[，,、。…]*")
    private val englishHesitations = Regex("\\b(um+|uh+|erm)\\b[,.]? *", RegexOption.IGNORE_CASE)
    private val sentenceEnd = Regex("(?<=[。！？；])|(?<=[.!?;]) +|(?<=，)(?=然后|还有|另外|对了|最后)")

    /**
     * 把一段话排成要点。只加“· ”和换行，不增加任何文字，所以不会编内容。
     */
    fun outline(text: String): String {
        if (text.contains('\n') || text.startsWith("· ")) return text
        val lines = text.split(sentenceEnd).map { it.trim().trimEnd('，', '。', '；', ';') }.filter { it.isNotEmpty() }
        return if (lines.size < 2) text else lines.joinToString("\n") { "· $it" }
    }
    private val saying = Regex("(?<!也)就是说[，,、]?")
    private val repeatedWords = Regex("(这个|那个|然后|就是|所以|但是|因为|我们|你们|他们)([，,、]?\\1)+")
    private val repeatedPronoun = Regex("([我你他她])([，,、]?\\1)+(?!们)")
    // 只删后面带停顿的口头禅，“那个报告”这类指代要保留
    private val verbalPause = Regex("(?<=^|[，,。！？])(那个|就是|其实我是想说|怎么说呢)[，,]")
    private val particle = Regex("(?<=觉得)吧(?=[，,])|哈(?=[，,。])")
    private val leading = Regex("^[，,、。…\\s]+")
    private val doubledComma = Regex("[，,、]{2,}")
    private val commaAfterStop = Regex("([。！？])[，,、]+")

    fun clean(text: String): String = text
        .replace(hesitations, "")
        .replace(englishHesitations, "")
        .replace(saying, "")
        .replace(verbalPause, "")
        .replace(particle, "")
        .replace(repeatedWords, "$1")
        .replace(repeatedPronoun, "$1")
        .replace(doubledComma, "，")
        .replace(commaAfterStop, "$1")
        .replace(leading, "")

    // “第一个方案不行”这类不算列举，带“个、件”时必须跟着“是”或停顿
    private val marker = Regex(
        "(?<=^|[。！？；，,：:])第([一二三四五六七八九十])" +
            "(?:(?:个|件事|件)(?:是|，|,|、|：)|(?![个件次天年名章节季期层位届代批周月号])(?:点|步)?(?:是(?!否)|，|,|、|：)?)",
    )
    private const val NUMERALS = "一二三四五六七八九十"

    // 聊天框不渲染 Markdown，模型偶尔带出的符号要去掉
    private val markdown = Regex("\\*\\*|__|`|(?m)^\\s*(#{1,6}|[-*>])\\s+")
    private val newTopic = Regex("(?<=[。！？])(?=另外|还有就是|还有一件事|还有个事|对了|最后)")
    private const val LONG_TEXT = 50

    fun plain(text: String): String = text.replace(markdown, "")

    /** 轻量排版：列举排成纯文本编号，长段话在换话题处分段。 */
    fun format(text: String): String {
        val plain = plain(text)
        val listed = list(plain)
        return if (listed != plain || plain.length < LONG_TEXT) listed else plain.replace(newTopic, "\n")
    }

    /** 说话人按“第一、第二”列举时排成编号列表。用纯文本编号，聊天软件里不渲染 Markdown。 */
    private fun list(text: String): String {
        val found = marker.findAll(text).toList()
        val inOrder = found.withIndex().all { (index, match) -> NUMERALS.indexOf(match.groupValues[1]) == index }
        if (found.size < 2 || !inOrder) return text
        val items = found.mapIndexed { index, match ->
            val end = found.getOrNull(index + 1)?.range?.first ?: text.length
            text.substring(match.range.last + 1, end).trim().trimEnd('，', ',', '、', '；', ';', '。')
        }
        if (items.any { it.isEmpty() }) return text
        val intro = text.substring(0, found.first().range.first).trim().trimEnd('，', ',', '。', '：', ':')
        val list = items.mapIndexed { index, item -> "${index + 1}. $item" }.joinToString("\n")
        return if (intro.isEmpty()) list else "$intro：\n$list"
    }
}
