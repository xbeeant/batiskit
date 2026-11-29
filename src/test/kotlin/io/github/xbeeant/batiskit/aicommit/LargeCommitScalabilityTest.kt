package io.github.xbeeant.batiskit.aicommit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 大量文件场景的可扩展性回归：验证 Map-Reduce 在几十~几百文件、超长 diff 下
 *  - 收敛到 1 份摘要，不死循环；
 *  - 每次请求的 user prompt 都不超预算；
 *  - 所有文件的变更都至少进入过一次 Map 请求。
 */
class LargeCommitScalabilityTest {

    private fun reply(content: String): String =
        """{"choices":[{"message":{"role":"assistant","content":"$content"}}]}"""

    @Test
    fun `200 个文件在预算内收敛且每次请求都不超预算`() {
        val state = AiCommitState(
            inputBudgetChars = 6000,
            maxFileDiffChars = 1500,
            maxFilesPerBatch = 6,
        )
        val diffs = (1..200).map { i ->
            AiFileDiff("src/main/kotlin/Module$i.kt", "M", "fun method$i() {\n  // 修改点 $i\n}\n".repeat(40))
        }
        val prompts = mutableListOf<String>()
        val generator = AiCommitGenerator(state, AiProvider(), "key", object : OpenAiProtocol.Transport {
            override fun send(
                endpoint: String,
                headers: Map<String, String>,
                body: String,
                timeoutSeconds: Int,
            ): String {
                prompts += body
                return reply("摘要-${prompts.size}")
            }
        })
        val result = generator.generate(diffs)

        assertTrue("200 文件应触发多轮调用，实际 ${result.calls}", result.calls > 10)
        assertTrue("应发生归并，轮数 ${result.rounds}", result.rounds >= 1)
        assertEquals(200, result.files)

        // 每个请求体（JSON 转义后）的字符数受控：不超过预算 + 模板开销 + JSON 转义膨胀
        val hardLimit = AiCommitBudget.contentBudget(state.inputBudgetChars) * 3 + 4000
        prompts.forEachIndexed { index, prompt ->
            assertTrue("第 ${index + 1} 次请求过大：${prompt.length}", prompt.length <= hardLimit)
        }

        // 前若干次 Map 请求应覆盖全部 200 个文件名
        val mapCalls = prompts.take(result.calls - 1).joinToString(" ")
        diffs.forEach { file ->
            assertTrue("文件 ${file.path} 未进入任何 Map 请求", mapCalls.contains(file.path))
        }
    }

    @Test
    fun `单个超大文件被截断后仍可生成`() {
        val state = AiCommitState(inputBudgetChars = 5000, maxFileDiffChars = 2000)
        val huge = AiFileDiff("BigGenerated.java", "M", "x".repeat(100_000))
        var seen = ""
        val generator = AiCommitGenerator(state, AiProvider(), "key", object : OpenAiProtocol.Transport {
            override fun send(
                endpoint: String,
                headers: Map<String, String>,
                body: String,
                timeoutSeconds: Int,
            ): String {
                if (seen.isEmpty()) seen = body
                return reply("feat: 更新生成文件")
            }
        })
        val result = generator.generate(listOf(huge))
        assertEquals("feat: 更新生成文件", result.message)
        assertTrue(seen.contains("中间省略"))
        assertTrue(seen.length < 20_000)
    }

    @Test
    fun `无法再分组时强制合并仍受预算约束`() {
        val state = AiCommitState(
            inputBudgetChars = 2000,
            maxFileDiffChars = 1000,
            maxFilesPerBatch = 1,
        )
        val bodies = mutableListOf<String>()
        val generator = AiCommitGenerator(state, AiProvider(), "key", object : OpenAiProtocol.Transport {
            override fun send(
                endpoint: String,
                headers: Map<String, String>,
                body: String,
                timeoutSeconds: Int,
            ): String {
                bodies += body
                return reply("x".repeat(4000))
            }
        })

        generator.generate(
            listOf(
                AiFileDiff("A.kt", "M", "a"),
                AiFileDiff("B.kt", "M", "b"),
            )
        )

        assertTrue("兜底合并应标记截断", bodies.any { it.contains("中间省略") })
    }
}
