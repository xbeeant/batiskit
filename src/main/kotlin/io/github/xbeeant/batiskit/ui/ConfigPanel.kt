package io.github.xbeeant.batiskit.ui

import com.intellij.openapi.module.Module
import com.intellij.ui.SimpleListCellRenderer
import io.github.xbeeant.batiskit.config.GenerationConfig
import io.github.xbeeant.batiskit.template.TemplateRegistry
import javax.swing.JComponent

/** 下拉项：值 + 展示文本 */
data class Choice(val value: String, val label: String) {
    override fun toString(): String = label
}

/**
 * 生成配置表单（弹窗与设置页共用）。
 *
 * 布局选型（彻底重写）：
 *  - 行 = BorderLayout（标签 WEST + 控件 CENTER）：行高恒定 = 控件高 + 8，标签左置省一半纵向空间；
 *  - 纵向堆叠 = BoxLayout(Y_AXIS)：严格按子组件 preferred 高度排列——
 *    之前 FormBuilder 内部的 GridLayoutManager 实现了 Scrollable（视口追踪/行拉伸），
 *    与 JBScrollPane 叠加后 preferred 高度与实际渲染高度不一致，反复出现"最后一行只显示一半"；
 *  - 每个 Tab = JBScrollPane（NORTH 锚定 + 底部 16px）：内容贴顶，永不与视口边缘齐平；
 *  - 弹窗固定 740 × 640（含标题/按钮约 750，768 小屏完整显示），两个 Tab 的内容均小于视口，全程无滚动。
 *
 * 布局按「修改频率」分为两个 Tab：
 *  - 生成：每次生成都可能调整的项（模块、包名、模板方案 / 目标框架）
 *  - 代码风格：偶尔调整的项（命名、字段与注入、写入策略、SQL 保留字）
 *
 * 代码风格相关的「行为开关」（swagger / 事务 / 批量方法 / 基类 / 覆盖 XML…）已经全部下线：
 * 这些内容由模板正文直接书写，配置只管跟表结构、命名、文件落点有关的部分。
 * 例外是 lombok（[GenerationConfig.useLombok]）：内置模板按 `$cfg.useLombok` 分支，
 * 用类级 @Getter / @Setter 代替手写访问器，默认开启。
 *
 * @param preview 可选的预览组件（如「待生成的表」表格），嵌入「生成」Tab 顶部随 Tab 滚动
 * @param basePath 项目根目录提供者：项目模板（`.batiskit/templates/`）靠它定位。
 *   设置页是**应用级**配置、拿不到当前工程，传默认值（null）时只展示目录约定与说明
 */
class ConfigPanel(
    private val showModuleChooser: Boolean,
    private val preview: JComponent? = null,
    private val basePath: () -> String? = { null }
) {
    private val bindings = ConfigPanelBindings()
    private val templateSets = ConfigPanelTemplateSets(basePath)

    val component: JComponent

    init {
        bindings.moduleCombo.renderer = SimpleListCellRenderer.create("") { module: Module? -> module?.name ?: "" }
        component = ConfigPanelUi.build(bindings, templateSets, preview, showModuleChooser)
    }

    fun resetFrom(config: GenerationConfig, modules: List<Module>) {
        bindings.resetFrom(config, modules, showModuleChooser)
        templateSets.resetFrom(config)
    }

    fun applyTo(config: GenerationConfig) {
        bindings.applyTo(config, showModuleChooser)
        templateSets.applyTo(config)
    }

    fun selectedModule(): Module? = bindings.moduleCombo.selectedItem as? Module

    /** 校验，返回错误信息 */
    fun validate(): String? {
        if (showModuleChooser && selectedModule() == null) {
            return "请选择目标模块"
        }
        val pkg = bindings.basePackageField.text.trim()
        if (pkg.isEmpty()) {
            return "基础包名不能为空"
        }
        if (!PKG_PATTERN.matches(pkg)) {
            return "基础包名不合法：$pkg"
        }
        val setId = templateSets.selectedSetId()
        if (setId.isBlank()) {
            return "请选择模板方案"
        }
        if (TemplateRegistry.forSet(setId, basePath()).isEmpty()) {
            return "模板方案 $setId 里没有可用模板，请先在设置里添加模板或改用其他方案"
        }
        return null
    }

    fun tablePrefixComponent(): JComponent = bindings.tablePrefixField

    fun entitySuffixComponent(): JComponent = bindings.entitySuffixField

    companion object {
        private val PKG_PATTERN = Regex("^[a-zA-Z_$][a-zA-Z\\d_$]*(\\.[a-zA-Z_$][a-zA-Z\\d_$]*)*$")
    }
}
