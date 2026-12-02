package io.github.xbeeant.batiskit.aicommit

import com.intellij.util.xmlb.XmlSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** AI Commit 配置必须落在 IDE 级服务里，且序列化往返不能丢字段。 */
class AiCommitSettingsPersistenceTest {

    @Test
    fun `状态经平台 XML 往返保留 provider 全部配置`() {
        val state = AiCommitState(
            providers = listOf(
                AiProvider(
                    id = "p1",
                    name = "P1",
                    baseUrl = "https://gateway.example/v1",
                    model = "think-model",
                    stream = true,
                    thinkingMode = AiThinkingMode.DISABLE,
                    extraParams = """{"chat_template_kwargs":{"enable_thinking":false}}""",
                )
            ),
            activeProviderId = "p1",
            extraInstruction = "简短一点",
        )

        val restored = XmlSerializer.deserialize(XmlSerializer.serialize(state), AiCommitState::class.java)

        assertEquals(1, restored.providers.size)
        val provider = restored.providers.first()
        assertEquals("p1", provider.id)
        assertEquals("P1", provider.name)
        assertEquals("https://gateway.example/v1", provider.baseUrl)
        assertEquals("think-model", provider.model)
        assertTrue(provider.stream)
        assertEquals(AiThinkingMode.DISABLE, provider.thinkingMode)
        assertEquals("""{"chat_template_kwargs":{"enable_thinking":false}}""", provider.extraParams)
        assertEquals("p1", restored.activeProviderId)
        assertEquals("简短一点", restored.extraInstruction)
    }

    @Test
    fun `AI Commit 在插件配置里注册为应用级服务和设置页`() {
        val pluginXml = File("src/main/resources/META-INF/plugin.xml").readText()
        assertTrue(
            pluginXml.contains(
                "<applicationService serviceImplementation=\"io.github.xbeeant.batiskit.aicommit.AiCommitSettings\"/>"
            )
        )
        assertTrue(pluginXml.contains("id=\"io.github.xbeeant.batiskit.aicommit.settings\""))
        assertTrue(pluginXml.contains("instance=\"io.github.xbeeant.batiskit.aicommit.ui.AiCommitSettingsConfigurable\""))
        assertFalse(
            pluginXml.contains("<projectService serviceImplementation=\"io.github.xbeeant.batiskit.aicommit.AiCommitSettings\"")
        )
    }
}
