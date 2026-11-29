package io.github.xbeeant.batiskit.git

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.awt.Component
import java.awt.Container
import javax.swing.JComponent
import javax.swing.JTextField

/** 回归：设置页的 Apply 按钮是否随输入框实时变化（Kotlin UI DSL 绑定副本不会自动写回）。 */
class GitSettingsConfigurableTest : BasePlatformTestCase() {

    fun testEditingProductionBranchMarksSettingsModified() {
        val settings = GitSettings.getInstance()
        val original = settings.state.copyOf()
        val configurable = GitSettingsConfigurable()
        try {
            settings.state.flowProductionBranch = "main"
            val root = configurable.createComponent()

            assertFalse("初次打开不应是脏状态", configurable.isModified())
            val field = textFields(root).single { it.text == "main" }
            field.text = "master"

            assertTrue("生产分支 main -> master 后应出现 Apply", configurable.isModified())
            configurable.apply()
            assertEquals("master", settings.state.flowProductionBranch)
            assertFalse("apply 之后不应仍是脏状态", configurable.isModified())

            field.text = "feature"
            configurable.reset()
            assertEquals("reset 应从持久化状态回填", "master", field.text)
            assertFalse("reset 之后不应是脏状态", configurable.isModified())
        } finally {
            settings.loadState(original)
            configurable.disposeUIResources()
        }
    }

    private fun textFields(root: JComponent): List<JTextField> {
        val result = mutableListOf<JTextField>()
        collect(root, result)
        return result
    }

    private fun collect(component: Component, out: MutableList<JTextField>) {
        if (component is JTextField) out += component
        if (component is Container) component.components.forEach { collect(it, out) }
    }
}
