package io.github.xbeeant.batiskit.aicommit

/**
 * 上下文预算的纯逻辑层：字符估算、单文件 diff 截断、按预算分批。
 *
 * 刻意用「字符数」而不是 token 数：插件不能引入 tokenizer 依赖，字符预算按 4 字符≈1 token
 * 保守换算，再留 20% 余量给 prompt 本身和输出，足以避免常见模型的上下文溢出。
 */
object AiCommitBudget {

    /** 预算中留给 prompt 模板与输出的份额 */
    private const val CONTENT_RATIO = 0.72

    /** prompt 模板本身的保守字符上限 */
    private const val TEMPLATE_RESERVE = 1500

    /** 一次请求里实际可塞进内容的字符数 */
    fun contentBudget(inputBudgetChars: Int): Int {
        val budget = inputBudgetChars.coerceIn(2000, 200_000)
        return ((budget - TEMPLATE_RESERVE) * CONTENT_RATIO)
            .toInt()
            .coerceAtLeast(500)
    }

    /**
     * 单个文件 diff 过长时保留头尾、中间省略。
     *
     * 头尾各占一半的理由：头部通常是文件头 / 类声明 / import，尾部是最新的改动；
     * 只留头部会漏掉「这次到底改了什么」的关键 hunk。
     */
    fun truncate(diff: String, maxChars: Int): Pair<String, Int> {
        if (diff.length <= maxChars) return diff to 0
        val safe = maxChars.coerceAtLeast(200)
        val head = safe * 2 / 3
        val tail = safe - head
        val marker = "\n… (中间省略，原 diff 共 ${diff.length} 字符) …\n"
        val body = diff.take(head) + marker + diff.takeLast(tail)
        val omittedLines = diff.substring(head, diff.length - tail).count { it == '\n' }
        return body to omittedLines.coerceAtLeast(1)
    }

    /**
     * 把文件按预算分批：单个文件超预算先截断；批次内字符总和（含格式开销）不超过预算，
     * 同时不超过 [maxFilesPerBatch]。超长单文件独占一批，不与其它文件拼。
     */
    fun planBatches(
        diffs: List<AiFileDiff>,
        maxFileDiffChars: Int,
        inputBudgetChars: Int,
        maxFilesPerBatch: Int,
    ): List<AiBatch> {
        if (diffs.isEmpty()) return emptyList()
        val budget = contentBudget(inputBudgetChars)
        val fileCap = maxFileDiffChars.coerceIn(1000, 100_000)
        val perBatchCap = maxFilesPerBatch.coerceIn(1, 200)

        val prepared = diffs.map { file ->
            val (text, omitted) = truncate(file.diff, fileCap)
            file.copy(diff = text, truncatedLines = maxOf(file.truncatedLines, omitted))
        }

        val batches = mutableListOf<AiBatch>()
        var current = mutableListOf<AiFileDiff>()
        var used = 0
        var index = 0

        fun flush() {
            if (current.isEmpty()) return
            batches += AiBatch("map-${index++}", current.toList())
            current = mutableListOf()
            used = 0
        }

        prepared.forEach { file ->
            val cost = file.formatted().length + 40 // 批次分隔与序号开销
            if (cost > budget) {
                // 极端情况：单文件截断后仍超预算（maxFileDiffChars 配得比预算还大）
                flush()
                batches += AiBatch("map-${index++}", listOf(file))
                return@forEach
            }
            if (current.isNotEmpty() && (used + cost > budget || current.size >= perBatchCap)) flush()
            current += file
            used += cost
        }
        flush()
        return batches
    }

    /**
     * 摘要归并：按预算把上一轮摘要分批。摘要本身已经很短，通常一轮就够；
     * 只有批次数仍然很多时才会进入下一轮。
     */
    fun planSummaryBatches(summaries: List<String>, inputBudgetChars: Int): List<AiBatch> {
        if (summaries.isEmpty()) return emptyList()
        val budget = contentBudget(inputBudgetChars)
        val batches = mutableListOf<AiBatch>()
        var current = mutableListOf<String>()
        var used = 0
        var index = 0
        summaries.forEach { summary ->
            val text = summary.take(4000)
            val cost = text.length + 30
            if (current.isNotEmpty() && used + cost > budget) {
                batches += AiBatch("reduce-${index++}", emptyList(), current.toList())
                current = mutableListOf()
                used = 0
            }
            current += text
            used += cost
        }
        if (current.isNotEmpty()) {
            batches += AiBatch("reduce-${index++}", emptyList(), current.toList())
        }
        return batches
    }

    /** 估算字符数对应的 token（4 字符≈1 token，向上取整） */
    fun estimateTokens(chars: Int): Int = (chars + 3) / 4
}
