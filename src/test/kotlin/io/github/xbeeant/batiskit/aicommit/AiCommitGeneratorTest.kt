package io.github.xbeeant.batiskit.aicommit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiCommitGeneratorTest {

    private val state = AiCommitState(
        inputBudgetChars = 4000,
        maxFileDiffChars = 1000,
        maxFilesPerBatch = 2,
    )
    private val provider = AiProvider(model = "test-model")

    /** 假 transport：按一定规则返回，能验证 Map-Reduce 的调用次数与内容传递 */
    private fun transport(handler: (String) -> String) = object : OpenAiProtocol.Transport {
        override fun send(
            endpoint: String,
            headers: Map<String, String>,
            body: String,
            timeoutSeconds: Int,
        ): String = handler(body)
    }

    /** 记录超时的假 transport，验证设置页里的超时配置真的传到传输层 */
    private fun transportWithTimeout(handler: (String, Int) -> String) = object : OpenAiProtocol.Transport {
        override fun send(
            endpoint: String,
            headers: Map<String, String>,
            body: String,
            timeoutSeconds: Int,
        ): String = handler(body, timeoutSeconds)
    }

    private fun reply(content: String): String =
        """{"choices":[{"message":{"role":"assistant","content":"${content.replace("\n", "\\n")}"}}]}"""

    @Test
    fun `少量文件只需一次 map 加一次 final`() {
        val calls = mutableListOf<String>()
        val generator = AiCommitGenerator(state, provider, "key", transport { body ->
            calls += body
            reply(if (calls.size == 1) "摘要：修改登录逻辑" else "feat: 优化登录")
        })
        val diffs = listOf(AiFileDiff("Login.kt", "M", "fun login() {}"))
        val result = generator.generate(diffs)
        assertEquals("feat: 优化登录", result.message)
        assertEquals(2, result.calls)
        assertEquals(1, result.rounds)
        assertEquals(1, result.files)
        assertTrue(calls[0].contains("test-model"))
        assertTrue(calls[1].contains("修改登录逻辑"))
    }

    @Test
    fun `四段自定义 prompt 全空时按所选内置预设生成`() {
        val calls = mutableListOf<String>()
        val presetState = state.copy(promptPresetId = AiCommitPrompts.BRIEF_ZH.id)
        val generator = AiCommitGenerator(presetState, provider, "key", transport { body ->
            calls += body
            reply(if (calls.size == 1) "修改登录逻辑" else "fix: 修复登录")
        })
        generator.generate(listOf(AiFileDiff("Login.kt", "M", "fun login() {}")))
        assertEquals(2, calls.size)
        assertTrue("system 应使用简洁中文预设", calls[0].contains("只输出一条简洁的 Git commit message"))
        assertTrue("final 应使用简洁中文预设", calls[1].contains("只输出一行"))
    }

    @Test
    fun `大量文件触发多轮 map reduce 且摘要全部进入最终 prompt`() {
        val diffs = (1..12).map { AiFileDiff("File$it.kt", "M", "val x = $it\n".repeat(30)) }
        val calls = mutableListOf<String>()
        val generator = AiCommitGenerator(state, provider, "key", transport { body ->
            calls += body
            reply("摘要-${calls.size}")
        })
        val result = generator.generate(diffs)
        assertTrue("应触发多次模型调用", result.calls > 2)
        assertTrue("应至少一轮归并", result.rounds >= 1)
        assertEquals(12, result.files)
        val last = calls.last()
        assertTrue("最终请求应包含归并后的摘要", last.contains("摘要-"))
    }

    @Test
    fun `开始前已取消则不调用模型`() {
        var callCount = 0
        val generator = AiCommitGenerator(state, provider, "key", transport {
            callCount++
            reply("摘要")
        })
        try {
            generator.generate(
                listOf(AiFileDiff("A.kt", "M", "a"), AiFileDiff("B.kt", "M", "b")),
                shouldStop = { true },
            )
            assertTrue("应当抛出取消异常", false)
        } catch (_: AiCommitGenerator.Cancelled) {
            // 预期
        }
        assertEquals(0, callCount)
    }

    @Test(expected = IllegalStateException::class)
    fun `没有 API Key 时直接拒绝`() {
        AiCommitGenerator(state, provider, "", transport { reply("x") })
            .generate(listOf(AiFileDiff("A.kt", "M", "a")))
    }

    @Test
    fun `请求头与端点按 provider 配置生成`() {
        val seen = mutableListOf<Pair<String, Map<String, String>>>()
        val generator = AiCommitGenerator(
            state,
            provider.copy(baseUrl = "http://localhost:11434/v1/", model = "qwen2.5"),
            "sk-test",
            transport { body ->
                seen += Pair(body, emptyMap())
                reply("ok")
            },
        )
        generator.generate(listOf(AiFileDiff("A.kt", "M", "a")))
        assertEquals(2, seen.size)
        assertTrue(seen[0].first.contains("qwen2.5"))
    }

    @Test
    fun `流式 provider 忽略思考增量并把正文回填`() {
        val bodies = mutableListOf<String>()
        val headersSeen = mutableListOf<Map<String, String>>()
        val generator = AiCommitGenerator(
            state,
            provider.copy(stream = true),
            "key",
            object : OpenAiProtocol.Transport {
                override fun send(
                    endpoint: String,
                    headers: Map<String, String>,
                    body: String,
                    timeoutSeconds: Int,
                ): String {
                    bodies += body
                    headersSeen += headers
                    return listOf(
                        "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"先想\"}}]}",
                        "data: {\"choices\":[{\"delta\":{\"content\":\"fix: \"}}]}",
                        "data: {\"choices\":[{\"delta\":{\"content\":\"流式提交信息\"}}]}",
                        "data: [DONE]",
                    ).joinToString("\n\n")
                }
            },
        )

        val result = generator.generate(listOf(AiFileDiff("A.kt", "M", "a")))

        assertEquals("fix: 流式提交信息", result.message)
        assertTrue(bodies.all { it.contains("\"stream\":true") })
        assertTrue(headersSeen.all { it["Accept"] == "text/event-stream" })
    }

    @Test
    fun `provider 的思考模式与额外参数传入请求体`() {
        val bodies = mutableListOf<String>()
        val generator = AiCommitGenerator(
            state,
            provider.copy(
                thinkingMode = AiThinkingMode.DISABLE,
                extraParams = """{"chat_template_kwargs":{"enable_thinking":false}}""",
            ),
            "key",
            transport { body ->
                bodies += body
                reply("ok")
            },
        )
        generator.generate(listOf(AiFileDiff("A.kt", "M", "a")))
        assertTrue(bodies.all { it.contains("\"enable_thinking\":false") })
        assertTrue(bodies.all { it.contains("chat_template_kwargs") })
    }

    @Test
    fun `provider 的超时配置传入传输层`() {
        val timeouts = mutableListOf<Int>()
        val generator = AiCommitGenerator(
            state,
            provider.copy(timeoutSeconds = 137),
            "key",
            transportWithTimeout { _, timeout ->
                timeouts += timeout
                reply("ok")
            },
        )

        generator.generate(listOf(AiFileDiff("A.kt", "M", "a")))

        assertEquals(2, timeouts.size)
        assertTrue(timeouts.all { it == 137 })
    }
}
