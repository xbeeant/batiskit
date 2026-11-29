package io.github.xbeeant.batiskit.aicommit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitDiffCollectorTest {

    @Test
    fun `相同内容只输出上下文行`() {
        val ops = CommitDiffCollector.diffLines(listOf("a", "b"), listOf("a", "b"))
        assertEquals(listOf(' ' to "a", ' ' to "b"), ops)
    }

    @Test
    fun `新增行标记为加号`() {
        val ops = CommitDiffCollector.diffLines(listOf("a"), listOf("a", "b"))
        assertEquals(listOf(' ' to "a", '+' to "b"), ops)
    }

    @Test
    fun `删除行标记为减号`() {
        val ops = CommitDiffCollector.diffLines(listOf("a", "b"), listOf("a"))
        assertEquals(listOf(' ' to "a", '-' to "b"), ops)
    }

    @Test
    fun `修改行同时输出减号与加号`() {
        val ops = CommitDiffCollector.diffLines(listOf("a", "old"), listOf("a", "new"))
        assertTrue(ops.contains('-' to "old"))
        assertTrue(ops.contains('+' to "new"))
        assertTrue(ops.contains(' ' to "a"))
    }

    @Test
    fun `超大输入降级为全删全增且不卡死`() {
        val old = (1..3000).map { "old-$it" }
        val new = (1..3000).map { "new-$it" }
        val ops = CommitDiffCollector.diffLines(old, new)
        assertEquals(6000, ops.size)
        assertTrue(ops.take(3000).all { it.first == '-' })
        assertTrue(ops.drop(3000).all { it.first == '+' })
    }

    @Test
    fun `预览超过四十行时标记省略行数`() {
        val text = (1..41).joinToString("\n") { "line-$it" }

        val preview = CommitDiffCollector.head(text)

        assertTrue(preview.contains("line-1"))
        assertFalse(preview.contains("line-41"))
        assertTrue(preview.contains("已省略 1 行"))
    }

    @Test
    fun `读取字符上限时保留说明`() {
        val note = "… 文件过大，仅读取前 60000 字符"

        val preview = CommitDiffCollector.head("line-1", tailNote = note)

        assertTrue(preview.endsWith(note))
    }
}
