package io.github.xbeeant.batiskit.aicommit.ui

import com.intellij.openapi.options.ConfigurationException
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import io.github.xbeeant.batiskit.aicommit.AiCommitPrompts
import javax.swing.JCheckBox
import io.github.xbeeant.batiskit.aicommit.AiCommitSettings
import io.github.xbeeant.batiskit.aicommit.AiCommitState
import io.github.xbeeant.batiskit.aicommit.AiProvider
import io.github.xbeeant.batiskit.aicommit.AiThinkingMode
import javax.swing.JComboBox

/** 回归：UI 的「自定义」标记不能污染持久化的 prompt 模型，provider 切换也不能被丢弃。 */
class AiCommitSettingsConfigurableTest : BasePlatformTestCase() {

    fun testApplyKeepsBasePresetWhenUiMarksCustom() {
        val settings = AiCommitSettings.getInstance()
        val original = settings.state.copyOf()
        val originalKey = settings.apiKeyOf("default")
        val configurable = AiCommitSettingsConfigurable()
        try {
            settings.loadState(AiCommitState(promptPresetId = AiCommitPrompts.BRIEF_ZH.id))
            configurable.createComponent()

            val finalArea = field(configurable, "finalArea") as JBTextArea
            finalArea.text = "自定义最终模板"

            configurable.apply()

            assertEquals(AiCommitPrompts.BRIEF_ZH.id, settings.state.promptPresetId)
            assertEquals("自定义最终模板", settings.state.finalPrompt)
            assertEquals("空白段不固化预设文本", "", settings.state.systemPrompt)
        } finally {
            settings.loadState(original)
            settings.setApiKey("default", originalKey)
            configurable.disposeUIResources()
        }
    }

    fun testSwitchingProviderMarksModifiedAndApplyPersistsActiveId() {
        val settings = AiCommitSettings.getInstance()
        val original = settings.state.copyOf()
        val firstKey = settings.apiKeyOf("default")
        val secondKey = settings.apiKeyOf("second")
        val configurable = AiCommitSettingsConfigurable()
        try {
            settings.loadState(
                AiCommitState(
                    providers = listOf(AiProvider(id = "default"), AiProvider(id = "second", name = "Second")),
                    activeProviderId = "default",
                )
            )
            configurable.createComponent()
            @Suppress("UNCHECKED_CAST")
            val combo = field(configurable, "providerCombo") as JComboBox<String>

            combo.selectedItem = "second"
            assertTrue(configurable.isModified())
            configurable.apply()

            assertEquals("second", settings.state.activeProviderId)
        } finally {
            settings.loadState(original)
            settings.setApiKey("default", firstKey)
            settings.setApiKey("second", secondKey)
            configurable.disposeUIResources()
        }
    }

    fun testLoadStateMigratesLegacyMaterializedPromptToOverride() {
        val settings = AiCommitSettings.getInstance()
        val original = settings.state.copyOf()
        try {
            settings.loadState(
                AiCommitState(
                    promptPresetId = "__custom__",
                    finalPrompt = "真正改过的最终模板",
                    systemPrompt = AiCommitPrompts.CONVENTIONAL_ZH.system,
                )
            )

            assertEquals(AiCommitPrompts.DEFAULT_PRESET_ID, settings.state.promptPresetId)
            assertEquals("真正改过的最终模板", settings.state.finalPrompt)
            assertEquals("", settings.state.systemPrompt)
        } finally {
            settings.loadState(original)
        }
    }

    fun testStreamOptionIsPersistedPerProvider() {
        val settings = AiCommitSettings.getInstance()
        val original = settings.state.copyOf()
        val configurable = AiCommitSettingsConfigurable()
        try {
            settings.loadState(AiCommitState())
            configurable.createComponent()

            val streamBox = field(configurable, "streamBox") as JCheckBox
            assertFalse(streamBox.isSelected)
            streamBox.isSelected = true
            assertTrue(configurable.isModified())
            configurable.apply()

            assertTrue(settings.state.activeProvider()!!.stream)
            configurable.reset()
            assertTrue((field(configurable, "streamBox") as JCheckBox).isSelected)
        } finally {
            settings.loadState(original)
            configurable.disposeUIResources()
        }
    }

    fun testThinkingModeAndExtraParamsRoundTrip() {
        val settings = AiCommitSettings.getInstance()
        val original = settings.state.copyOf()
        val configurable = AiCommitSettingsConfigurable()
        try {
            settings.loadState(AiCommitState())
            configurable.createComponent()

            @Suppress("UNCHECKED_CAST")
            val combo = field(configurable, "thinkingCombo") as JComboBox<String>
            combo.selectedItem = AiThinkingMode.DISABLE_ANTHROPIC.label
            (field(configurable, "extraParamsField") as JBTextField).text = """{"top_p":0.7}"""
            assertTrue(configurable.isModified())
            configurable.apply()

            val provider = settings.state.activeProvider()!!
            assertEquals(AiThinkingMode.DISABLE_ANTHROPIC, provider.thinkingMode)
            assertEquals("""{"top_p":0.7}""", provider.extraParams)
        } finally {
            settings.loadState(original)
            configurable.disposeUIResources()
        }
    }

    fun testInvalidExtraParamsRejected() {
        val settings = AiCommitSettings.getInstance()
        val original = settings.state.copyOf()
        val configurable = AiCommitSettingsConfigurable()
        try {
            settings.loadState(AiCommitState())
            configurable.createComponent()
            (field(configurable, "extraParamsField") as JBTextField).text = "not json"

            val error = try {
                configurable.apply()
                null
            } catch (e: ConfigurationException) {
                e.message
            }
            assertNotNull(error)
            assertTrue(error!!.contains("JSON"))
        } finally {
            settings.loadState(original)
            configurable.disposeUIResources()
        }
    }

    private fun field(target: Any, name: String): Any =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
}
