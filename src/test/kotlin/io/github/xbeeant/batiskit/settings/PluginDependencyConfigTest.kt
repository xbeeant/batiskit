package io.github.xbeeant.batiskit.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 按需注册的护栏：主配置必须能在没有 Java / Database / Git 的 IDE 里加载，
 * 可选能力的扩展点只能出现在对应的 config-file 中。
 */
class PluginDependencyConfigTest {

    private val metaInf = File("src/main/resources/META-INF")
    private val main by lazy { File(metaInf, "plugin.xml").readText() }
    private val java by lazy { File(metaInf, "plugin-java.xml").readText() }
    private val database by lazy { File(metaInf, "plugin-database.xml").readText() }
    private val git by lazy { File(metaInf, "plugin-git.xml").readText() }

    private val dependsRegex = Regex("""<depends\b([^>]*)>([^<]+)</depends>""")

    @Test
    fun `主配置只有平台是必需依赖`() {
        val hard = dependsRegex.findAll(main)
            .filterNot { it.groupValues[1].contains("optional=\"true\"") }
            .map { it.groupValues[2].trim() }
            .toSet()
        assertEquals(setOf("com.intellij.modules.platform"), hard)
    }

    @Test
    fun `Java 与 Git 是带 config-file 的 optional 依赖`() {
        val byId = dependsRegex.findAll(main).associate { match ->
            match.groupValues[2].trim() to match.groupValues[1]
        }
        assertTrue(byId["com.intellij.modules.java"].orEmpty().contains("optional=\"true\""))
        assertTrue(byId["com.intellij.modules.java"].orEmpty().contains("config-file=\"plugin-java.xml\""))
        assertTrue(byId["Git4Idea"].orEmpty().contains("optional=\"true\""))
        assertTrue(byId["Git4Idea"].orEmpty().contains("config-file=\"plugin-git.xml\""))
    }

    @Test
    fun `Database 依赖挂在 Java 配置里 只在两者都有时加载`() {
        val byId = dependsRegex.findAll(java).associate { match ->
            match.groupValues[2].trim() to match.groupValues[1]
        }
        assertTrue(byId["com.intellij.database"].orEmpty().contains("optional=\"true\""))
        assertTrue(byId["com.intellij.database"].orEmpty().contains("config-file=\"plugin-database.xml\""))
        assertFalse(main.contains("config-file=\"plugin-database.xml\""))
    }

    @Test
    fun `所有 optional 依赖的 config-file 都存在`() {
        val all = listOf(main, java, database, git).joinToString("\n")
        val configs = dependsRegex.findAll(all).mapNotNull { match ->
            val attrs = match.groupValues[1]
            if (attrs.contains("optional=\"true\"")) {
                Regex("""config-file="([^"]+)"""").find(attrs)?.groupValues?.get(1)
            } else {
                null
            }
        }.toList()
        assertTrue(configs.isNotEmpty())
        configs.forEach { name ->
            assertNotNull(name)
            assertTrue("$name 不存在", File(metaInf, name).isFile)
        }
    }

    @Test
    fun `依赖可选模块的实现不注册在主配置`() {
        listOf(
            "MapperLineMarkerProvider",          // Java
            "MapperColumnCompletionContributor", // Java + Database
            "GenerateCodeAction",                // Java + Database
            "SpringApiService",                  // Java
            "GitSettingsConfigurable",           // Git / VCS
            "JavaPsiNavigationImpl",             // Java
        ).forEach { simple ->
            assertFalse("$simple 不应注册在主配置", main.contains(simple))
        }
        assertTrue(java.contains("JavaPsiNavigationImpl"))
        assertTrue(java.contains("MapperLineMarkerProvider"))
        assertTrue(database.contains("GenerateCodeAction"))
        assertTrue(git.contains("GitSettingsConfigurable"))
    }

    @Test
    fun `弹窗模板预览动作只注册在可选的 Database 配置中`() {
        val actionClass = "io.github.xbeeant.batiskit.frontend.GeneratePopupPreviewAction"
        assertFalse("不应出现在主配置", main.contains(actionClass))
        assertFalse("不应出现在无 Database 依赖的配置", java.contains(actionClass))
        assertTrue(database.contains(actionClass))
        assertTrue(database.contains("id=\"BatisKit.GeneratePopupPreview\""))
    }

    @Test
    fun `Git Flow 动作只注册在可选的 Git 配置中`() {
        listOf(
            "BatisKit.GitFlow.Init",
            "BatisKit.GitFlow.StartFeature",
            "BatisKit.GitFlow.StartRelease",
            "BatisKit.GitFlow.StartHotfix",
            "BatisKit.GitFlow.Finish",
            "BatisKit.GitFlow.Abort",
        ).forEach { id ->
            assertFalse("$id 不应出现在主配置", main.contains(id))
            assertTrue("$id 未注册", git.contains("id=\"$id\""))
        }
        assertFalse("不应保留需要二次选择类型的开始动作", git.contains("id=\"BatisKit.GitFlow.Start\""))
        assertTrue(git.contains("BatisKit.GitFlowGroup"))
    }

    @Test
    fun `AI Commit 入口在提交消息历史按钮左侧且不再占用 Before Commit 面板`() {
        assertTrue(git.contains("id=\"BatisKit.AiCommit.Generate\""))
        assertTrue(git.contains("""<add-to-group group-id="Vcs.MessageActionGroup" anchor="first"/>"""))
        assertFalse("不应再注册 checkinHandlerFactory 入口", git.contains("AiCommitCheckinHandlerFactory"))
    }

    @Test
    fun `Git Flow 挂在 Git 主菜单而不是右键菜单`() {
        val flow = git.substringAfter("<group id=\"BatisKit.GitFlowGroup\"").substringBefore("</group>")
        assertTrue(flow.contains("""<add-to-group group-id="Git.MainMenu" anchor="last"/>"""))
        val toolbox = git.substringAfter("<group id=\"BatisKit.GitToolboxGroup\"").substringBefore("</group>")
        assertFalse("GitToolboxGroup 仍在右键里引用 Git Flow", toolbox.contains("BatisKit.GitFlowGroup"))
    }

    @Test
    fun `四份插件配置都是合法 XML`() {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        listOf("plugin.xml", "plugin-java.xml", "plugin-database.xml", "plugin-git.xml").forEach { name ->
            val doc = factory.newDocumentBuilder().parse(File(metaInf, name))
            assertEquals("idea-plugin", doc.documentElement.nodeName)
        }
    }
}
