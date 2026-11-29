package io.github.xbeeant.batiskit.support

/**
 * 用户可配置正则的安全编译入口。
 *
 * Kotlin/Java 的正则引擎没有回溯步数上限，像 `(a+)+$` 这种嵌套量词会在长行上指数爆炸。
 * 这里的规则来自 IDE 设置页，最终会在 EDT 上执行，所以编译阶段就把已知的高危结构挡掉：
 *  - 超长表达式；
 *  - 量词直接作用在含量词的分组上（嵌套量词）；
 *  - 多行表达式中的嵌套量词（同上，允许分组内有空白）。
 *
 * 这是保守的拦挡，会误杀少数合法但同样危险的写法；对日志过滤来说宁可不用这条规则，
 * 也不能让 IDE 卡死。真正的超时保护在调用方（见 CommitMessageRules.checkWithTimeout）。
 */
object SafeRegex {

    const val MAX_PATTERN_LENGTH = 500

    /** 量词紧跟一个内部已含量词的分组：`(a+)+`、`(\w+\s*)*`、`((ab)*)+` */
    private val NESTED_QUANTIFIER = Regex("""\([^()]*[+*][^()]*\)\s*[+*{]""")

    /** 按 flags 安全编译；返回失败时调用方应跳过该规则而不是抛异常 */
    fun compile(pattern: String, flags: Set<RegexOption> = emptySet()): Result<Regex> {
        if (pattern.length > MAX_PATTERN_LENGTH) {
            return Result.failure(IllegalArgumentException("正则过长（上限 $MAX_PATTERN_LENGTH 字符）"))
        }
        if (NESTED_QUANTIFIER.containsMatchIn(pattern)) {
            return Result.failure(IllegalArgumentException("正则包含嵌套量词，可能导致灾难性回溯"))
        }
        return runCatching { pattern.toRegex(flags) }
    }
}
