package io.github.xbeeant.batiskit.aicommit

import io.github.xbeeant.batiskit.json.JsonParser
import io.github.xbeeant.batiskit.json.JsonValue

/**
 * OpenAI 兼容 `/chat/completions` 协议的请求 / 响应层（纯逻辑，可单测）。
 *
 * 传输层被抽象成 [Transport] 函数：生产环境注入 `OpenAiTransport`（走 JDK HttpClient），
 * 单测注入假实现即可覆盖完整生成流程，不需要 mock WebServer。
 */
object OpenAiProtocol {

    /** `(端点, 请求头, JSON 请求体, 超时秒数) → JSON 响应体`；抛异常即视为请求失败 */
    fun interface Transport {
        fun send(endpoint: String, headers: Map<String, String>, body: String, timeoutSeconds: Int): String
    }

    data class ChatRequest(
        val model: String,
        val system: String,
        val user: String,
        val temperature: Double = 0.2,
        val maxOutputTokens: Int = 0,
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
        append('}')
    }

    /** 解析响应：兼容 `choices[0].message.content` 与 `error.message` 两种形态 */
    fun parseResponse(text: String): ChatResponse {
        if (text.isBlank()) return ChatResponse(null, "响应为空")
        val root = runCatching { JsonParser.parse(text) }.getOrElse {
            return ChatResponse(null, "响应不是合法 JSON：${it.message.orEmpty()}")
        }
        if (root !is JsonValue.Obj) return ChatResponse(null, "响应不是 JSON 对象")
        val error = root.fields["error"]
        if (error is JsonValue.Obj) {
            val message = (error.fields["message"] as? JsonValue.Str)?.value
                ?: (error.fields["code"] as? JsonValue.Str)?.value
            if (!message.isNullOrBlank()) return ChatResponse(null, message)
        }
        val choices = root.fields["choices"] as? JsonValue.Arr
        val first = choices?.items?.firstOrNull() as? JsonValue.Obj
            ?: return ChatResponse(null, "响应里没有 choices")
        val message = first.fields["message"] as? JsonValue.Obj
            ?: return ChatResponse(null, "choices[0] 里没有 message")
        val content = message.fields["content"] as? JsonValue.Str
            ?: return ChatResponse(null, "message.content 不是字符串")
        return ChatResponse(content.value, null)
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
}
