package io.github.xbeeant.batiskit.aicommit

/**
 * Map-Reduce 生成流程编排（纯逻辑，可单测）：
 *
 * 1. Map：把文件按上下文预算分批，每批产出一份摘要；
 * 2. Reduce：摘要仍多于一轮预算时继续归并，直到收敛成一份；
 * 3. Final：用摘要 + 用户 prompt 生成 commit message。
 *
 * [onProgress] 在每轮开始/结束时回调，供 UI 显示进度；取消由调用方通过 [shouldStop] 决定。
 * 传输、密钥、模型配置全部由外部注入，本类不碰 IDE / 网络。
 */
class AiCommitGenerator(
    private val state: AiCommitState,
    private val provider: AiProvider,
    private val apiKey: String,
    private val transport: OpenAiProtocol.Transport,
) {

    class Cancelled : RuntimeException("用户取消了生成")

    /** 统计与进度：当前阶段、已完成调用数、总调用预估 */
    data class Progress(val stage: String, val done: Int, val total: Int)

    fun generate(
        diffs: List<AiFileDiff>,
        extraInstruction: String = "",
        onProgress: (Progress) -> Unit = {},
        shouldStop: () -> Boolean = { false },
    ): AiCommitResult {
        if (diffs.isEmpty()) throw IllegalArgumentException("没有可生成提交信息的变更")
        if (apiKey.isBlank()) throw IllegalStateException("未配置 ${provider.name} 的 API Key")

        var calls = 0
        var rounds = 0

        fun call(system: String, user: String): String {
            if (shouldStop()) throw Cancelled()
            val request = OpenAiProtocol.ChatRequest(
                model = provider.model,
                system = system,
                user = user,
                temperature = provider.temperature,
                maxOutputTokens = provider.maxOutputTokens,
                stream = provider.stream,
                thinkingMode = provider.thinkingMode,
                extraParams = provider.extraParams,
            )
            val response = OpenAiProtocol.parseResponse(
                transport.send(
                    provider.endpoint(),
                    headers(),
                    OpenAiProtocol.requestBody(request),
                    provider.timeoutSeconds,
                )
            )
            calls++
            if (!response.ok) throw IllegalStateException("模型调用失败：${response.error}")
            return response.content!!
        }

        // ---------- Map ----------
        val mapBatches = AiCommitBudget.planBatches(
            diffs, state.maxFileDiffChars, state.inputBudgetChars, state.maxFilesPerBatch
        )
        val prompts = AiCommitPrompts.resolve(state)
        val system = prompts.system
        val mapTemplate = prompts.map
        val reduceTemplate = prompts.reduce
        val contentBudget = AiCommitBudget.contentBudget(state.inputBudgetChars)

        var summaries = mapBatches.mapIndexed { index, batch ->
            onProgress(Progress("分析变更 ${index + 1}/${mapBatches.size}", calls, mapBatches.size + 2))
            call(
                system,
                AiCommitPrompts.render(
                    mapTemplate,
                    mapOf(
                        "files" to AiCommitPrompts.fileList(batch.items),
                        "diff" to AiCommitPrompts.diffText(batch.items),
                        "count" to batch.items.size.toString(),
                        "extra" to "",
                        "summaries" to "",
                    )
                )
            ).also { if (shouldStop()) throw Cancelled() }
        }

        // ---------- Reduce ----------
        rounds = 1
        while (summaries.size > 1) {
            val groups = AiCommitBudget.planSummaryBatches(summaries, state.inputBudgetChars)
            if (groups.size >= summaries.size) {
                // 无法进一步收敛（每组至多一条），避免死循环：强制合并成一组，
                // 但仍按预算截断，不能因为兜底分支就把全部摘要无界塞进一次请求。
                val (bounded, _) = AiCommitBudget.truncate(
                    AiCommitPrompts.summariesText(summaries),
                    contentBudget,
                )
                summaries = listOf(
                    call(
                        system,
                        AiCommitPrompts.render(
                            reduceTemplate,
                            mapOf("summaries" to bounded, "count" to summaries.size.toString()),
                        )
                    )
                )
                rounds++
                break
            }
            summaries = groups.mapIndexed { index, group ->
                onProgress(Progress("归并摘要 ${index + 1}/${groups.size}（第 $rounds 轮）", calls, groups.size + 1))
                call(
                    system,
                    AiCommitPrompts.render(
                        reduceTemplate,
                        mapOf(
                            "summaries" to AiCommitPrompts.summariesText(group.summaries),
                            "count" to group.summaries.size.toString(),
                        )
                    )
                )
            }
            rounds++
        }

        // ---------- Final ----------
        onProgress(Progress("生成提交信息", calls, calls + 1))
        val finalTemplate = prompts.final
        val (boundedSummaries, _) = AiCommitBudget.truncate(
            AiCommitPrompts.summariesText(summaries),
            contentBudget,
        )
        val message = call(
            system,
            AiCommitPrompts.render(
                finalTemplate,
                mapOf(
                    "summaries" to boundedSummaries,
                    "extra" to AiCommitPrompts.extraText(extraInstruction),
                    "count" to diffs.size.toString(),
                )
            )
        )
        return AiCommitResult(message, calls, diffs.size, rounds)
    }

    private fun headers(): Map<String, String> = buildMap {
        put("Content-Type", "application/json")
        put("Authorization", "Bearer $apiKey")
        if (provider.stream) put("Accept", "text/event-stream")
    }
}
