package io.github.xbeeant.batiskit.settings

import com.intellij.openapi.options.Configurable
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.components.JBCheckBox
import io.github.xbeeant.batiskit.config.MapperAssistSettings
import io.github.xbeeant.batiskit.console.GrepConsoleConfigurable
import io.github.xbeeant.batiskit.console.GrepConsoleSettings
import io.github.xbeeant.batiskit.format.MapperXmlFormatConfigurable
import io.github.xbeeant.batiskit.format.MapperXmlFormatSettings
import io.github.xbeeant.batiskit.json.JsonState
import io.github.xbeeant.batiskit.json.ui.JsonSettingsConfigurable
import io.github.xbeeant.batiskit.log.MyBatisLogSettings
import io.github.xbeeant.batiskit.log.MyBatisLogSettingsConfigurable
import io.github.xbeeant.batiskit.rainbow.RainbowSettings
import io.github.xbeeant.batiskit.rainbow.RainbowSettingsConfigurable
import io.github.xbeeant.batiskit.sequence.SequenceDiagramSettings
import java.awt.Component
import java.awt.Container
import javax.swing.JComponent
import javax.swing.text.JTextComponent

/**
 * 设置页脏状态的统一回归：打开时不脏、改输入变脏、apply 落盘后清脏。
 * 重点盯住两类误判：组件值只在 apply 时回写副本（漏判），
 * 以及 apply 里二次改写 state 但没同步组件（应用后一直显示未保存）。
 */
class ConfigurableDirtyStateTest : BasePlatformTestCase() {

    fun testMyBatisLogClampedValuesLeavePageClean() {
        val settings = MyBatisLogSettings.getInstance()
        val original = snapshot(settings.state)
        val configurable = MyBatisLogSettingsConfigurable(project)
        try {
            val root = configurable.createComponent()
            val field = textComponents(root).first { it.text == settings.state.maxEntries.toString() }
            verifyTextFlow("MyBatis Log", configurable, field, "1") {
                assertEquals(20, settings.state.maxEntries)
            }
        } finally {
            settings.loadState(original)
            configurable.disposeUIResources()
        }
    }

    fun testRainbowClampedValuesLeavePageClean() {
        val settings = RainbowSettings.getInstance()
        val original = snapshot(settings.state)
        val configurable = RainbowSettingsConfigurable()
        try {
            val root = configurable.createComponent()
            val field = textComponents(root).first { it.text == settings.state.colorCount.toString() }
            verifyTextFlow("Rainbow Brackets", configurable, field, "0") {
                assertEquals(1, settings.state.colorCount)
            }
        } finally {
            settings.loadState(original)
            configurable.disposeUIResources()
        }
    }

    fun testMapperXmlFormatDirtyFlow() {
        val settings = MapperXmlFormatSettings.getInstance()
        val original = snapshot(settings.state)
        val configurable = MapperXmlFormatConfigurable()
        try {
            configurable.createComponent()
            verifyTextFlow("Mapper XML 格式化", configurable, field(configurable, "indentField"), "6") {
                assertEquals(6, settings.state.indentWidth)
            }
        } finally {
            settings.loadState(original)
            configurable.disposeUIResources()
        }
    }

    fun testSequenceDiagramDirtyFlow() {
        val settings = SequenceDiagramSettings.getInstance()
        val original = snapshot(settings.state)
        val configurable = SequenceDiagramSettingsConfigurable()
        try {
            configurable.createComponent()
            verifyTextFlow("时序图", configurable, field(configurable, "prefixesArea"), "com.example") {
                assertEquals("com.example", settings.state.basicPackagePrefixes)
            }
        } finally {
            settings.loadState(original)
            configurable.disposeUIResources()
        }
    }

    fun testMapperAssistDirtyFlow() {
        val settings = MapperAssistSettings.getInstance()
        val original = snapshot(settings.state)
        val configurable = MapperAssistSettingsConfigurable()
        try {
            configurable.createComponent()
            verifyTextFlow("Mapper 辅助", configurable, field(configurable, "prefixArea"), "custom=select") {
                assertEquals("custom=select", settings.state.prefixRules)
            }
        } finally {
            settings.loadState(original)
            configurable.disposeUIResources()
        }
    }

    fun testGrepConsoleDirtyFlow() {
        val settings = GrepConsoleSettings.getInstance()
        val original = snapshot(settings.config)
        val configurable = GrepConsoleConfigurable(project)
        try {
            configurable.createComponent()
            verifyTextFlow("Grep Console", configurable, field(configurable, "maxEntriesField"), "3000") {
                assertEquals(3000, settings.config.maxEntries)
            }
        } finally {
            settings.loadState(original)
            configurable.disposeUIResources()
        }
    }

    fun testJsonSettingsDirtyFlow() {
        val settings = JsonState.getInstance()
        val original = snapshot(settings.state)
        val configurable = JsonSettingsConfigurable()
        try {
            configurable.createComponent()
            val options = field<Any>(configurable, "options")
            verifyTextFlow("JSON → Java", configurable, field(options, "classNameField"), "Foo") {
                assertEquals("Foo", settings.state.className)
            }
        } finally {
            settings.loadState(original)
            configurable.disposeUIResources()
        }
    }

    fun testModuleTogglesDirtyFlow() {
        val configurable = ModuleTogglesConfigurable()
        try {
            configurable.createComponent()
            configurable.reset()
            assertFalse("模块开关：初次打开不应是脏状态", configurable.isModified)
            @Suppress("UNCHECKED_CAST")
            val boxes = field<LinkedHashMap<String, JBCheckBox>>(configurable, "boxes")
            val box = boxes.values.first()
            box.isSelected = !box.isSelected
            assertTrue("模块开关：切换后应标记为已修改", configurable.isModified)
            configurable.apply()
            assertFalse("模块开关：apply 后不应仍是脏状态", configurable.isModified)
        } finally {
            configurable.disposeUIResources()
        }
    }

    private fun verifyTextFlow(
        name: String,
        configurable: Configurable,
        component: JTextComponent,
        newValue: String,
        onApplied: () -> Unit
    ) {
        configurable.reset()
        assertFalse("$name：初次打开不应是脏状态", configurable.isModified)
        component.text = newValue
        assertTrue("$name：修改后应标记为已修改", configurable.isModified)
        configurable.apply()
        onApplied()
        assertFalse("$name：apply 后不应仍是脏状态", configurable.isModified)
    }

    private fun textComponents(root: JComponent): List<JTextComponent> {
        val result = mutableListOf<JTextComponent>()
        collect(root, result)
        return result
    }

    private fun collect(component: Component, out: MutableList<JTextComponent>) {
        if (component is JTextComponent) out += component
        if (component is Container) component.components.forEach { collect(it, out) }
    }

    private fun <T> field(target: Any, name: String): T {
        @Suppress("UNCHECKED_CAST")
        return target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target) as T
    }

    private fun <T : Any> snapshot(source: T): T {
        @Suppress("UNCHECKED_CAST")
        val copy = source.javaClass.getDeclaredConstructor().newInstance() as T
        source.javaClass.declaredFields.filterNot { it.isSynthetic || java.lang.reflect.Modifier.isStatic(it.modifiers) }
            .forEach { field ->
                field.isAccessible = true
                field.set(copy, field.get(source))
            }
        return copy
    }
}
