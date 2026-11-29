package io.github.xbeeant.batiskit.aicommit

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

/**
 * 真实的 OpenAI 兼容传输层：JBR 自带 `java.net.http.HttpClient`，零第三方依赖。
 *
 * 每次请求新建 client（与 ApiRequestExecutor 一致），交给调用方在后台线程执行；
 * 本类只负责「发请求 → 返回响应体」，便于注入到 [AiCommitGenerator] 做单测。
 */
object OpenAiTransport : OpenAiProtocol.Transport {

    /** 响应体上限，防止异常服务端返回超大内容 */
    private const val MAX_RESPONSE_CHARS = 200_000

    override fun send(endpoint: String, headers: Map<String, String>, body: String, timeoutSeconds: Int): String {
        val uri = runCatching { URI.create(endpoint.trim()) }
            .getOrElse { throw IllegalArgumentException("端点 URL 不合法：${it.message.orEmpty()}") }
        if (uri.scheme?.lowercase() !in setOf("http", "https")) {
            throw IllegalArgumentException("端点只支持 http / https")
        }
        val timeout = Duration.ofSeconds(timeoutSeconds.coerceIn(5, 300).toLong())
        val request = HttpRequest.newBuilder(uri)
            .timeout(timeout)
            .header("Content-Type", "application/json")
        headers.forEach { (key, value) ->
            if (key.equals("Content-Type", true)) return@forEach
            request.header(key, value)
        }
        request.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))

        val client = HttpClient.newBuilder()
            .connectTimeout(timeout)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()
        val response = client.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
        val text = response.body().take(MAX_RESPONSE_CHARS)
        if (response.statusCode() !in 200..299) {
            throw IllegalStateException("HTTP ${response.statusCode()}：${text.take(500)}")
        }
        return text
    }
}
