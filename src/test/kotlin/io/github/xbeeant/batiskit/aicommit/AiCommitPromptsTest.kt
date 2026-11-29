package io.github.xbeeant.batiskit.aicommit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiCommitPromptsTest {

    @Test
    fun `所有内置预设都带齐四段模板和对应占位符`() {
        assertTrue("至少要有四套内置提示词", AiCommitPrompts.PRESETS.size >= 4)
        assertEquals(AiCommitPrompts.CONVENTIONAL_ZH.id, AiCommitPrompts.DEFAULT_PRESET_ID)

        AiCommitPrompts.PRESETS.forEach { preset ->
            assertTrue("${preset.id} 缺少 id", preset.id.isNotBlank())
            assertTrue("${preset.id} 缺少名称", preset.displayName.isNotBlank())
            assertTrue("${preset.id} 缺少说明", preset.description.isNotBlank())
            assertTrue("${preset.id} 缺少 system", preset.system.isNotBlank())
            assertTrue("${preset.id} map 缺少 diff", preset.map.contains("{diff}"))
            assertTrue("${preset.id} map 缺少 files", preset.map.contains("{files}"))
            assertTrue("${preset.id} map 缺少 count", preset.map.contains("{count}"))
            assertTrue("${preset.id} reduce 缺少 summaries", preset.reduce.contains("{summaries}"))
            assertTrue("${preset.id} reduce 缺少 count", preset.reduce.contains("{count}"))
            assertTrue("${preset.id} final 缺少 summaries", preset.final.contains("{summaries}"))
            assertTrue("${preset.id} final 缺少 extra", preset.final.contains("{extra}"))
        }
    }

    @Test
    fun `自定义 prompt 优先 空白时回退到所选内置预设`() {
        val preset = AiCommitPrompts.BRIEF_ZH
        assertEquals("自定义 system", AiCommitPrompts.systemPrompt("自定义 system", preset.id))
        assertEquals(preset.system, AiCommitPrompts.systemPrompt("", preset.id))
        assertEquals(preset.map, AiCommitPrompts.mapPrompt("  ", preset.id))
        assertEquals(preset.reduce, AiCommitPrompts.reducePrompt("", preset.id))
        assertEquals(preset.final, AiCommitPrompts.finalPrompt("", preset.id))
    }

    @Test
    fun `未知预设 id 回退到默认 Conventional 中文模板`() {
        assertEquals(AiCommitPrompts.CONVENTIONAL_ZH.system, AiCommitPrompts.systemPrompt("", "missing"))
        assertEquals(AiCommitPrompts.CONVENTIONAL_ZH.final, AiCommitPrompts.finalPrompt("", null))
    }

    @Test
    fun `替换值里的占位符不会被二次替换`() {
        val rendered = AiCommitPrompts.render(
            "A{diff}B",
            mapOf("diff" to "{summaries}", "summaries" to "不该出现"),
        )

        assertEquals("A{summaries}B", rendered)
    }

    @Test
    fun `状态默认使用内置预设 id`() {
        assertEquals(AiCommitPrompts.DEFAULT_PRESET_ID, AiCommitState().promptPresetId)
    }

    @Test
    fun `自定义模式每段独立回退到所选基础预设 不被 UI 哨兵污染`() {
        val state = AiCommitState(
            promptMode = AiCommitPromptMode.CUSTOM,
            promptPresetId = AiCommitPrompts.BRIEF_ZH.id,
            finalPrompt = "自定义最终模板",
            systemPrompt = "",
            mapPrompt = "",
            reducePrompt = "",
        )
        val resolved = AiCommitPrompts.resolve(state)
        assertEquals(AiCommitPrompts.BRIEF_ZH.system, resolved.system)
        assertEquals(AiCommitPrompts.BRIEF_ZH.map, resolved.map)
        assertEquals(AiCommitPrompts.BRIEF_ZH.reduce, resolved.reduce)
        assertEquals("自定义最终模板", resolved.final)

        val invalid = AiCommitPrompts.resolve(state.copy(promptPresetId = "__custom__"))
        assertEquals(AiCommitPrompts.CONVENTIONAL_ZH.system, invalid.system)
        assertEquals("自定义最终模板", invalid.final)
    }

    @Test
    fun `预设模式忽略残留 override 只使用内置模板`() {
        val state = AiCommitState(
            promptMode = AiCommitPromptMode.PRESET,
            promptPresetId = AiCommitPrompts.GITMOJI.id,
            finalPrompt = "残留的旧 override",
        )

        val resolved = AiCommitPrompts.resolve(state)

        assertEquals(AiCommitPrompts.GITMOJI.final, resolved.final)
    }
}
