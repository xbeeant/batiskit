package io.github.xbeeant.batiskit.aicommit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiProtocolTest {

    @Test
    fun `请求体包含 model messages 与 temperature`() {
        val body = OpenAiProtocol.requestBody(
            OpenAiProtocol.ChatRequest("gpt-4o-mini", "sys", "你好", 0.3, 300)
        )
        assertTrue(body.contains("\"model\":\"gpt-4o-mini\""))
        assertTrue(body.contains("\"role\":\"system\""))
        assertTrue(body.contains("\"role\":\"user\""))
        assertTrue(body.contains("\"temperature\":0.3"))
        assertTrue(body.contains("\"max_tokens\":300"))
    }

    @Test
    fun `字符串转义覆盖引号换行与控制字符`() {
        val body = OpenAiProtocol.requestBody(
            OpenAiProtocol.ChatRequest("m", "s", "a\"b\nc\\d\u0001", 0.0, 0)
        )
        assertTrue(body.contains("a\\\"b\\nc\\\\d\\u0001"))
        assertFalse(body.contains("\n"))
    }

    @Test
    fun `解析标准 choices 响应`() {
        val response = OpenAiProtocol.parseResponse(
            """{"choices":[{"message":{"role":"assistant","content":"feat: 新增能力"}}]}"""
        )
        assertTrue(response.ok)
        assertEquals("feat: 新增能力", response.content)
        assertNull(response.error)
    }

    @Test
    fun `解析 error 响应`() {
        val response = OpenAiProtocol.parseResponse(
            """{"error":{"message":"Incorrect API key provided"}}"""
        )
        assertFalse(response.ok)
        assertEquals("Incorrect API key provided", response.error)
    }

    @Test
    fun `非法 JSON 与非字符串 content 给出明确错误`() {
        assertTrue(OpenAiProtocol.parseResponse("").error!!.contains("为空"))
        assertTrue(OpenAiProtocol.parseResponse("not json").error!!.contains("JSON"))
        assertTrue(
            OpenAiProtocol.parseResponse("""{"choices":[{"message":{"content":123}}]}""")
                .error!!.contains("不是字符串")
        )
    }

    @Test
    fun `stripFence 去掉代码围栏`() {
        assertEquals("feat: x", AiCommitPrompts.stripFence("```\nfeat: x\n```"))
        assertEquals("feat: x", AiCommitPrompts.stripFence("  feat: x  "))
    }

    @Test
    fun `占位符替换未提供的键为空串`() {
        val rendered = AiCommitPrompts.render("A{diff}B{extra}C{count}", mapOf("diff" to "x"))
        assertEquals("AxBC", rendered)
    }

    @Test
    fun `请求体显式声明 stream 开关`() {
        val normal = OpenAiProtocol.requestBody(OpenAiProtocol.ChatRequest("m", "s", "u"))
        val streamed = OpenAiProtocol.requestBody(
            OpenAiProtocol.ChatRequest("m", "s", "u", stream = true)
        )
        assertTrue(normal.contains("\"stream\":false"))
        assertTrue(streamed.contains("\"stream\":true"))
    }

    @Test
    fun `普通响应里思考字段不进正文`() {
        val response = OpenAiProtocol.parseResponse(
            """{"choices":[{"message":{"content":"feat: x","reasoning_content":"先想想","reasoning":"再想想"}}]}"""
        )
        assertTrue(response.ok)
        assertEquals("feat: x", response.content)
    }

    @Test
    fun `只有思考没有正文时给出明确错误`() {
        val json = OpenAiProtocol.parseResponse(
            """{"choices":[{"message":{"content":null,"reasoning_content":"思考了很久"}}]}"""
        )
        assertFalse(json.ok)
        assertTrue(json.error!!.contains("只返回了思考内容"))

        val sse = OpenAiProtocol.parseResponse(
            "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"思考中\"}}]}\n\ndata: [DONE]\n\n"
        )
        assertFalse(sse.ok)
        assertTrue(sse.error!!.contains("只返回了思考内容"))
    }

    @Test
    fun `流式响应自动识别并拼接正文增量`() {
        val sse = listOf(
            "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"先分析\"}}]}",
            "event: message",
            "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"变更意图\"}}]}",
            "data: {\"choices\":[{\"delta\":{\"content\":\"feat: \",\"reasoning_content\":\"继续想\"}}]}",
            "data: {\"choices\":[{\"delta\":{\"content\":\"新增能力\"}}]}",
            "data: {\"choices\":[{\"delta\":{\"content\":null},\"finish_reason\":\"stop\"}]}",
            "data: {\"usage\":{\"total_tokens\":42}}",
            "data: [DONE]",
        ).joinToString("\n\n")
        val response = OpenAiProtocol.parseResponse(sse)
        assertTrue(response.ok)
        assertEquals("feat: 新增能力", response.content)
        assertNull(response.error)
    }

    @Test
    fun `流式响应兼容 message 形态与文本片段数组`() {
        val sse = listOf(
            "data: {\"choices\":[{\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"fix: \"}," +
                "{\"type\":\"thinking\",\"thinking\":\"不应进入正文\"}]}}]}",
            "data: {\"choices\":[{\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"修复空指针\"}]}}]}",
            "data: [DONE]",
        ).joinToString("\n\n")
        val response = OpenAiProtocol.parseStreamResponse(sse)
        assertTrue(response.ok)
        assertEquals("fix: 修复空指针", response.content)
    }

    @Test
    fun `流式中途的错误事件立即失败`() {
        val response = OpenAiProtocol.parseStreamResponse(
            "data: {\"choices\":[{\"delta\":{\"content\":\"feat: \"}}]}\n\n" +
                "data: {\"error\":{\"message\":\"rate limit exceeded\"}}\n\n"
        )
        assertFalse(response.ok)
        assertEquals("rate limit exceeded", response.error)
    }

    @Test
    fun `流式响应没有 data 事件时给出明确错误`() {
        val response = OpenAiProtocol.parseStreamResponse(": ping\n\nevent: opened\n\n")
        assertFalse(response.ok)
        assertTrue(response.error!!.contains("data"))
    }

    @Test
    fun `思考模式按策略追加关闭参数`() {
        fun body(mode: AiThinkingMode) = OpenAiProtocol.requestBody(
            OpenAiProtocol.ChatRequest("m", "s", "u", thinkingMode = mode)
        )
        assertFalse(body(AiThinkingMode.DEFAULT).contains("enable_thinking"))
        assertTrue(body(AiThinkingMode.DISABLE).contains("\"enable_thinking\":false"))
        assertTrue(body(AiThinkingMode.DISABLE_ANTHROPIC).contains("\"thinking\":{\"type\":\"disabled\"}"))
        assertTrue(body(AiThinkingMode.LOW_EFFORT).contains("\"reasoning\":{\"effort\":\"low\"}"))
    }

    @Test
    fun `额外请求参数合并且不覆盖协议字段`() {
        val body = OpenAiProtocol.requestBody(
            OpenAiProtocol.ChatRequest(
                "m", "s", "u", stream = false,
                thinkingMode = AiThinkingMode.DISABLE,
                extraParams = """{"model":"other","enable_thinking":true,"chat_template_kwargs":{"enable_thinking":false},"top_p":0.8}""",
            )
        )
        assertTrue(body.contains("\"chat_template_kwargs\":{\"enable_thinking\":false}"))
        assertTrue(body.contains("\"top_p\":0.8"))
        assertFalse(body.contains("\"model\":\"other\""))
        assertTrue(body.contains("\"enable_thinking\":false"))
    }

    @Test
    fun `非法额外请求参数被忽略`() {
        val body = OpenAiProtocol.requestBody(
            OpenAiProtocol.ChatRequest("m", "s", "u", extraParams = "not json")
        )
        assertFalse(body.contains("not json"))
    }

    @Test
    fun `只有思考的错误文案指向设置页`() {
        val error = OpenAiProtocol.parseResponse(
            """{"choices":[{"message":{"content":null,"reasoning_content":"思考"}}]}"""
        ).error!!
        assertTrue(error.contains("AI Commit 设置页"))
        assertTrue(error.contains("思考模式"))
    }
}
