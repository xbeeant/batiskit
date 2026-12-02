package io.github.xbeeant.batiskit.aicommit

/**
 * AI 提交信息生成的**纯数据模型**：不含 IDE / 网络依赖，可直接单测。
 *
 * 上下文机制的核心是把「N 个文件的 diff」变成一棵 Map-Reduce 树：
 *  - Map：每批文件各自生成一份变更摘要（短文本）；
 *  - Reduce：摘要仍超预算时继续两两归并，直到能塞进一次请求；
 *  - Final：最终摘要 + 用户 prompt 生成 commit message。
 *
 * 这样无论提交多少文件，单次请求永远受 [AiCommitBudget] 控制，不会撞模型上下文上限。
 */

/**
 * 思考 / 推理模式的请求参数策略。各家 OpenAI 兼容网关的开关并不统一，
 * 因此提供几种常见写法，外加 [AiProvider.extraParams] 兜底任意自定义参数。
 */
enum class AiThinkingMode(val label: String) {
    /** 不追加任何参数，由服务端决定 */
    DEFAULT("默认（由模型决定）"),
    /** Qwen / 通义 / 多数国内兼容网关 */
    DISABLE("关闭思考（enable_thinking=false）"),
    /** Anthropic 兼容网关 */
    DISABLE_ANTHROPIC("关闭思考（thinking.type=disabled）"),
    /** OpenAI o 系列兼容网关：降低推理量而非彻底关闭 */
    LOW_EFFORT("低推理（reasoning.effort=low）"),
    ;

    companion object {
        fun fromLabel(label: String?): AiThinkingMode =
            values().firstOrNull { it.label == label } ?: DEFAULT
    }
}

/** 一个 OpenAI 兼容 provider 的可持久化配置（**不含 apiKey**，密钥走 PasswordSafe） */
data class AiProvider(
    // 这些字段必须可写：IntelliJ XmlSerializer 只序列化有 getter/setter 的 bean 属性，
    // Kotlin val 会被判定为「No accessors」，整段 state 存成空标签，换项目 / 重启后配置全丢。
    var id: String = "default",
    var name: String = "Default",
    /** OpenAI 兼容根地址，如 `https://api.openai.com/v1`，结尾斜杠无所谓 */
    var baseUrl: String = "https://api.openai.com/v1",
    var model: String = "gpt-4o-mini",
    var temperature: Double = 0.2,
    /** 单次响应最大 token；0 表示让服务端决定 */
    var maxOutputTokens: Int = 500,
    /** 单请求超时（秒） */
    var timeoutSeconds: Int = 60,
    /** 请求 SSE 流式响应；兼容只支持 stream 的网关，思考增量由协议层丢弃 */
    var stream: Boolean = false,
    /** 关闭 / 降低思考的通用写法；具体网关不支持时改用 extraParams */
    var thinkingMode: AiThinkingMode = AiThinkingMode.DEFAULT,
    /** 追加到请求体的 JSON 对象字符串，如 `{"chat_template_kwargs":{"enable_thinking":false}}` */
    var extraParams: String = "",
    var enabled: Boolean = true,
) {
    /** `https://api.openai.com/v1` + `chat/completions` → 完整端点 */
    fun endpoint(): String = baseUrl.trim().trimEnd('/') + "/chat/completions"
}

/**
 * Prompt 选择模式。PRESET 表示四段完全使用内置模板；CUSTOM 表示以 [AiCommitState.promptPresetId]
 * 为基础，仅覆盖非空段。模式是显式类型，不再用 UI 的 `__custom__` 哨兵或文本相等反推。
 */
enum class AiCommitPromptMode { PRESET, CUSTOM }

/** 可持久化的全局状态 */
data class AiCommitState(
    // 同上：IDE 级持久化要求每个字段都有 setter，不能用只读 val。
    var providers: List<AiProvider> = listOf(AiProvider()),
    var activeProviderId: String = "default",
    /** Prompt 选择模式；PRESET 只存基础预设 id，CUSTOM 才使用下面的 override */
    var promptMode: AiCommitPromptMode = AiCommitPromptMode.PRESET,
    /** 内置提示词预设 id；CUSTOM 模式下空白段按它回退 */
    var promptPresetId: String = AiCommitPrompts.DEFAULT_PRESET_ID,
    /** CUSTOM 模式下的段落 override；PRESET 模式下应全为空 */
    var mapPrompt: String = "",
    var reducePrompt: String = "",
    var finalPrompt: String = "",
    var systemPrompt: String = "",
    /** 单次请求输入预算（字符数，非 token；按 4 字符≈1 token 保守换算） */
    var inputBudgetChars: Int = DEFAULT_INPUT_BUDGET,
    /** 单个文件 diff 超过该字符数就截断（保留头尾） */
    var maxFileDiffChars: Int = DEFAULT_FILE_DIFF_CHARS,
    /** 每批最多文件数，防止小文件过多时批次过大 */
    var maxFilesPerBatch: Int = DEFAULT_FILES_PER_BATCH,
    /** 允许用户在生成前补充的额外要求，拼进 final prompt */
    var extraInstruction: String = "",
    var enabled: Boolean = true,
) {
    fun copyOf(): AiCommitState = copy(providers = providers.toList())

    fun activeProvider(): AiProvider? = providers.firstOrNull { it.id == activeProviderId && it.enabled }

    companion object {
        const val DEFAULT_INPUT_BUDGET = 12000
        const val DEFAULT_FILE_DIFF_CHARS = 8000
        const val DEFAULT_FILES_PER_BATCH = 20
    }
}

/** 一个待送入模型的文件变更 */
data class AiFileDiff(
    val path: String,
    /** A / M / D / R，来自 git status 首列 */
    val status: String,
    val diff: String,
    /** diff 被截断时记录原始行数，供 prompt 里提示模型「中间省略」 */
    val truncatedLines: Int = 0,
) {
    val isTruncated: Boolean get() = truncatedLines > 0

    /** 送进 prompt 的紧凑表示 */
    fun formatted(): String = buildString {
        append("### ").append(path).append(" [").append(status).append("]\n")
        if (isTruncated) append("(diff 中间省略 ").append(truncatedLines).append(" 行)\n")
        append(diff)
    }
}

/** Map 或 Reduce 阶段的一个批次 */
data class AiBatch(
    val id: String,
    val items: List<AiFileDiff>,
    /** Reduce 阶段的输入是上一轮摘要文本，不是文件 diff */
    val summaries: List<String> = emptyList(),
) {
    val isReduce: Boolean get() = summaries.isNotEmpty()
}

/** 最终的 commit message 结果 */
data class AiCommitResult(
    val message: String,
    /** 实际调用模型的次数（Map + Reduce + Final） */
    val calls: Int,
    val files: Int,
    val rounds: Int,
) {
    /** 去掉模型可能包裹的 markdown 代码围栏 */
    val cleanMessage: String get() = AiCommitPrompts.stripFence(message)
}
