package io.github.xbeeant.batiskit.aicommit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiCommitBudgetTest {

    @Test
    fun `单文件不超上限时原样返回`() {
        val (text, omitted) = AiCommitBudget.truncate("a\nb\nc", 100)
        assertEquals("a\nb\nc", text)
        assertEquals(0, omitted)
    }

    @Test
    fun `超长 diff 截断后保留头尾并记录省略行数`() {
        val original = (1..200).joinToString("\n") { "line-$it" }
        val (text, omitted) = AiCommitBudget.truncate(original, 200)
        assertTrue(text.startsWith("line-1"))
        assertTrue(text.contains("中间省略"))
        assertTrue(text.contains("line-200"))
        assertTrue(omitted > 0)
        assertTrue(text.length < 260)
    }

    @Test
    fun `大量文件按预算分批且每批不超文件数上限`() {
        val diffs = (1..100).map { AiFileDiff("src/File$it.kt", "M", "line-$it\n".repeat(20)) }
        val batches = AiCommitBudget.planBatches(diffs, 8000, 6000, 8)
        assertTrue("100 个文件不应挤在一批", batches.size > 1)
        assertEquals(100, batches.sumOf { it.items.size })
        batches.forEach {
            assertTrue("单批文件数超限", it.items.size <= 8)
            val cost = it.items.sumOf { f -> f.formatted().length + 40 }
            assertTrue("单批字符数超预算：$cost", cost <= AiCommitBudget.contentBudget(6000) + 200)
        }
    }

    @Test
    fun `单文件超预算时独占一批`() {
        val huge = AiFileDiff("big.kt", "M", "x".repeat(5000))
        val small = listOf(AiFileDiff("a.kt", "M", "a"), AiFileDiff("b.kt", "A", "b"))
        val batches = AiCommitBudget.planBatches(small + huge, 3000, 4000, 20)
        assertTrue(batches.any { it.items.size == 1 && it.items[0].path == "big.kt" })
    }

    @Test
    fun `摘要归并按预算收敛且轮次递减`() {
        val summaries = (1..60).map { "第 $it 组：修改了 File$it 的查询逻辑" }
        var current = summaries
        var rounds = 0
        while (current.size > 1 && rounds < 10) {
            val groups = AiCommitBudget.planSummaryBatches(current, 4000)
            assertTrue("归并后批次数应减少", groups.size < current.size)
            current = groups.map { it.summaries.joinToString("；") }
            rounds++
        }
        assertEquals(1, current.size)
        assertTrue(rounds > 0)
    }

    @Test
    fun `token 估算向上取整`() {
        assertEquals(0, AiCommitBudget.estimateTokens(0))
        assertEquals(1, AiCommitBudget.estimateTokens(1))
        assertEquals(1, AiCommitBudget.estimateTokens(4))
        assertEquals(2, AiCommitBudget.estimateTokens(5))
    }
}
