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
}
