package io.github.xbeeant.batiskit.aicommit

import io.github.xbeeant.batiskit.json.JsonParser
import io.github.xbeeant.batiskit.json.JsonValue

/**
 * OpenAI 兼容 `/chat/completions` 协议的请求 / 响应层（纯逻辑，可单测）。
 *
 * 传输层被抽象成 [Transport] 函数：生产环境注入 `OpenAiTransport`（走 JDK HttpClient），
 * 单测注入假实现即可覆盖完整生成流程，不需要 mock WebServer。
 *
 * 响应侧同时接受两种形态：
 *  - 普通 JSON：`choices[0].message.content`；
 *  - SSE 流：一行一个 `data: {...}`，把 `choices[0].delta.content` 增量拼回全文。
 *
 * 思考 / 推理模型（DeepSeek-R1、Qwen 思考模式、部分 o 系列网关）会把推理过程放进
 * `reasoning_content` / `reasoning` / `thinking`。这些字段只用于诊断，不进 commit message；
 * 只有推理没有正文时给出明确错误，而不是把整段思考当提交信息。
 */
object OpenAiProtocol {

    /** `(端点, 请求头, JSON 请求体, 超时秒数) → JSON / SSE 响应体`；抛异常即视为请求失败 */
    fun interface Transport {
        fun send(endpoint: String, headers: Map<String, String>, body: String, timeoutSeconds: Int): String
    }

    data class ChatRequest(
        val model: String,
        val system: String,
        val user: String,
        val temperature: Double = 0.2,
        val maxOutputTokens: Int = 0,
        /** 是否请求 SSE 流；兼容只支持 `stream:true` 的网关 */
        val stream: Boolean = false,
        /** 关闭 / 降低模型思考的请求参数策略 */
        val thinkingMode: AiThinkingMode = AiThinkingMode.DEFAULT,
        /** 追加到请求体的自定义 JSON 对象 */
        val extraParams: String = "",
    )

    data class ChatResponse(
        val content: String?,
        val error: String?,
    ) {
        val ok: Boolean get() = error == null && !content.isNullOrBlank()
    }

    /** 构建 OpenAI 兼容请求体 */
    fun requestBody(request: ChatRequest): String = buildString {
        append('{')
        append("\"model\":").append(jsonString(request.model))
        append(",\"messages\":[")
        append("{\"role\":\"system\",\"content\":").append(jsonString(request.system)).append('}')
        append(",{\"role\":\"user\",\"content\":").append(jsonString(request.user)).append('}')
        append(']')
        append(",\"temperature\":").append(request.temperature.coerceIn(0.0, 2.0).toString())
        if (request.maxOutputTokens > 0) {
            append(",\"max_tokens\":").append(request.maxOutputTokens.coerceIn(1, 32_000).toString())
        }
        append(",\"stream\":").append(request.stream)
        when (request.thinkingMode) {
            AiThinkingMode.DISABLE -> append(",\"enable_thinking\":false")
            AiThinkingMode.DISABLE_ANTHROPIC -> append(",\"thinking\":{\"type\":\"disabled\"}")
            AiThinkingMode.LOW_EFFORT -> append(",\"reasoning\":{\"effort\":\"low\"}")
            AiThinkingMode.DEFAULT -> Unit
        }
        appendExtraParams(this, request.extraParams)
        append('}')
    }

    /** 用户自定义参数只追加非保留键，避免覆盖 model / stream / 思考开关造成重复字段 */
    private fun appendExtraParams(body: StringBuilder, text: String) {
        if (text.isBlank()) return
        val root = runCatching { JsonParser.parse(text) }.getOrNull() as? JsonValue.Obj ?: return
        root.fields.forEach { (key, value) ->
            if (key in RESERVED_PARAMS) return@forEach
            body.append(',').append(jsonString(key)).append(':').append(jsonValue(value))
        }
    }

    private fun jsonValue(value: JsonValue): String = when (value) {
        is JsonValue.Null -> "null"
        is JsonValue.Bool -> value.value.toString()
        is JsonValue.Num -> value.raw
        is JsonValue.Str -> jsonString(value.value)
        is JsonValue.Arr -> value.items.joinToString(",", "[", "]") { jsonValue(it) }
        is JsonValue.Obj -> value.fields.entries.joinToString(",", "{", "}") { (key, child) ->
            jsonString(key) + ":" + jsonValue(child)
        }
    }

    /**
     * 解析响应：普通 JSON 与 SSE 流都走这里，调用方不需要知道服务端实际用了哪种。
     */
    fun parseResponse(text: String): ChatResponse {
        if (text.isBlank()) return ChatResponse(null, "响应为空")
        val body = text.removePrefix("\uFEFF").trim()
        if (looksLikeSse(body)) return parseStreamResponse(body)

        val root = runCatching { JsonParser.parse(body) }.getOrElse {
            return ChatResponse(null, "响应不是合法 JSON：${it.message.orEmpty()}")
        }
        if (root !is JsonValue.Obj) return ChatResponse(null, "响应不是 JSON 对象")
        errorMessage(root)?.let { return ChatResponse(null, it) }

        val choices = root.fields["choices"] as? JsonValue.Arr
        val first = choices?.items?.firstOrNull() as? JsonValue.Obj
            ?: return ChatResponse(null, "响应里没有 choices")
        val message = first.fields["message"] as? JsonValue.Obj
            ?: return ChatResponse(null, "choices[0] 里没有 message")
        val answer = when (val value = message.fields["content"]) {
            is JsonValue.Str -> value.value
            // 少数网关把正文拆成文本片段数组，拼起来即可
            is JsonValue.Arr -> textOf(value)
            is JsonValue.Null, null -> null
            else -> return ChatResponse(null, "message.content 不是字符串")
        }
        if (answer.isNullOrBlank()) {
            return ChatResponse(
                null,
                if (hasReasoning(message)) THINKING_ONLY_ERROR else "message.content 为空",
            )
        }
        return ChatResponse(answer, null)
    }

    /**
     * 解析 SSE 流：只取正文增量，`reasoning_content` / `reasoning` / `thinking` 与 `[DONE]` 全部跳过。
     *
     * 网关可能夹带 `event:`、心跳注释或只有 `usage` 的尾包，这些都忽略；流中途的 `error`
     * 事件立即失败。尾部被截断的半包在已经拿到正文时容忍，避免整段生成白跑。
     */
    fun parseStreamResponse(text: String): ChatResponse {
        val content = StringBuilder()
        val reasoning = StringBuilder()
        var sawData = false

        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (!line.startsWith("data:", ignoreCase = true)) return@forEach
            val payload = line.substringAfter(':').trim()
            if (payload.isEmpty() || payload.equals("[DONE]", ignoreCase = true)) return@forEach
            sawData = true

            val root = runCatching { JsonParser.parse(payload) }.getOrElse {
                if (content.isNotEmpty() || reasoning.isNotEmpty()) return@forEach
                return ChatResponse(null, "流式响应不是合法 JSON：${it.message.orEmpty()}")
            }
            if (root !is JsonValue.Obj) return@forEach
            errorMessage(root)?.let { return ChatResponse(null, it) }

            val choices = root.fields["choices"] as? JsonValue.Arr ?: return@forEach
            val first = choices.items.firstOrNull() as? JsonValue.Obj ?: return@forEach
            val delta = (first.fields["delta"] ?: first.fields["message"]) as? JsonValue.Obj
                ?: return@forEach
            REASONING_KEYS.forEach { key ->
                delta.fields[key]?.let { reasoning.append(textOf(it)) }
            }
            delta.fields["content"]?.let { content.append(textOf(it)) }
        }

        if (!sawData) return ChatResponse(null, "流式响应没有 data 事件")
        val answer = content.toString()
        if (answer.isBlank()) {
            return ChatResponse(
                null,
                if (reasoning.toString().isNotBlank()) THINKING_ONLY_ERROR else "流式响应没有生成文本内容",
            )
        }
        return ChatResponse(answer, null)
    }

    private fun looksLikeSse(text: String): Boolean {
        if (text.startsWith("{") || text.startsWith("[")) return false
        return text.lineSequence().any { it.trimStart().startsWith("data:", ignoreCase = true) }
    }

    private fun errorMessage(root: JsonValue.Obj): String? {
        val error = root.fields["error"] ?: return null
        val message = when (error) {
            is JsonValue.Obj -> (error.fields["message"] as? JsonValue.Str)?.value
                ?: (error.fields["code"] as? JsonValue.Str)?.value
            is JsonValue.Str -> error.value
            else -> null
        }
        return message?.takeIf { it.isNotBlank() }
    }

    private fun hasReasoning(message: JsonValue.Obj): Boolean = REASONING_KEYS.any { key ->
        message.fields[key]?.let { textOf(it).isNotBlank() } == true
    }

    /** 正文 / 思考值都可能是字符串、null 或文本片段数组 */
    private fun textOf(value: JsonValue): String = when (value) {
        is JsonValue.Str -> value.value
        is JsonValue.Arr -> value.items.joinToString("") { part ->
            when (part) {
                is JsonValue.Str -> part.value
                is JsonValue.Obj -> {
                    val kind = (part.fields["type"] as? JsonValue.Str)?.value.orEmpty()
                    if (kind.equals("thinking", true) || kind.equals("reasoning", true)) {
                        ""
                    } else {
                        (part.fields["text"] as? JsonValue.Str)?.value.orEmpty()
                    }
                }
                else -> ""
            }
        }
        else -> ""
    }

    /** 最小 JSON 字符串转义：覆盖控制字符与引号 / 反斜杠 */
    fun jsonString(value: String): String = buildString {
        append('"')
        value.forEach { c ->
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> if (c < ' ') {
                    append("\\u").append(c.code.toString(16).padStart(4, '0'))
                } else {
                    append(c)
                }
            }
        }
        append('"')
    }

    private const val THINKING_ONLY_ERROR =
        "模型只返回了思考内容，没有生成提交信息；请在 AI Commit 设置页调整「思考模式」或填写「额外请求参数」关闭思考，也可增大最大输出 token / 换模型"
    private val REASONING_KEYS = setOf("reasoning_content", "reasoning", "reasoning_text", "thinking")
    private val RESERVED_PARAMS = setOf(
        "model", "messages", "temperature", "max_tokens", "stream",
        "enable_thinking", "thinking", "reasoning",
    )
}
