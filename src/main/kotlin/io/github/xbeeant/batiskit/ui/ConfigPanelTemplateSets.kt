package io.github.xbeeant.batiskit.ui

import com.intellij.ide.actions.ShowFilePathAction
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.labels.LinkLabel
import com.intellij.util.ui.JBUI
import io.github.xbeeant.batiskit.config.GenerationConfig
import io.github.xbeeant.batiskit.config.TargetFramework
import io.github.xbeeant.batiskit.config.frameworkEnum
import io.github.xbeeant.batiskit.template.ProjectTemplates
import io.github.xbeeant.batiskit.template.TemplateRegistry
import java.awt.BorderLayout
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * 模板方案下拉与项目模板提示。
 *
 * 模板方案（套）：选项来自模板仓库——内置 MyBatis / MyBatis-Plus 两套 + 用户自建套 + 项目模板套。
 * 选定方案即选定目标框架，不再单独维护「目标框架」下拉。
 */
internal class ConfigPanelTemplateSets(private val basePath: () -> String?) {
    val templateSetCombo = ComboBox<Choice>()

    /** 项目模板的只读状态：只告诉用户「有没有、几个、在哪」，编辑直接改工程里的 .tpl */
    private val projectHint = JBLabel()

    /** 打开项目模板目录（不存在就建出来，省得用户自己拼路径） */
    private val openProjectDirLink = LinkLabel<Any?>("打开目录", null) { _, _ -> openProjectTemplatesDir() }

    /** 方案 id → 该方案的框架（重建下拉时填充） */
    private val setFrameworks = mutableMapOf<String, TargetFramework?>()

    /** 上一次生效的目标框架（自定义套没声明框架时兜底，保证代码语义不会莫名回退） */
    private var currentFramework: TargetFramework = TargetFramework.MYBATIS

    /** 把配置里的模板方案回填到下拉 */
    fun resetFrom(config: GenerationConfig) {
        currentFramework = config.frameworkEnum
        // 方案清单只算一次：resolveSet 与下拉填充用的是同一份（项目模板扫描虽缓存，也没必要跑两遍）
        val sets = TemplateRegistry.sets(basePath())
        refreshTemplateSets(TemplateRegistry.resolveSet(config, sets), sets)
    }

    /** 把下拉里选定的模板方案与目标框架写回配置 */
    fun applyTo(config: GenerationConfig) {
        // 方案决定框架：选中方案即选定目标框架（自定义套没声明框架时沿用上一次）
        config.templateSet = selectedSetId()
        config.frameworkEnum = selectedFramework()
    }

    /** 下拉里重建模板方案清单：内置 + 全局 + 当前项目的模板取并集 */
    private fun refreshTemplateSets(
        selected: String,
        sets: List<TemplateRegistry.TemplateSet> = TemplateRegistry.sets(basePath())
    ) {
        setFrameworks.clear()
        templateSetCombo.removeAllItems()
        sets.forEach { set ->
            setFrameworks[set.id] = set.framework
            val origin = if (set.source == TemplateRegistry.TemplateSet.SOURCE_PROJECT) " · 项目" else ""
            templateSetCombo.addItem(Choice(set.id, "${set.id}（${set.count} 个模板$origin）"))
        }
        select(templateSetCombo, selected)
        if (templateSetCombo.selectedIndex < 0 && templateSetCombo.itemCount > 0) {
            templateSetCombo.selectedIndex = 0
        }
        refreshProjectHint()
    }

    /** 项目模板只读提示行：一行统计 + 右侧「打开目录」 */
    fun projectTemplatesRow(): JComponent = JPanel(BorderLayout(8, 0)).apply {
        border = JBUI.Borders.emptyBottom(6)
        add(projectHint, BorderLayout.CENTER)
        add(openProjectDirLink, BorderLayout.EAST)
    }

    /**
     * 刷新项目模板提示。
     *
     * 设置页是应用级配置、拿不到当前工程（[basePath] 为 null），那里只展示目录约定；
     * 生成弹窗里才有工程上下文，能报出真实数量并打开目录。
     */
    private fun refreshProjectHint() {
        val path = basePath()
        if (path == null) {
            projectHint.text = "项目模板：项目根的 ${ProjectTemplates.DIR}/<方案>/*.tpl（随工程提交，生成时与内置方案并列可选）"
            openProjectDirLink.isVisible = false
            openProjectDirLink.parent?.revalidate()
            return
        }
        openProjectDirLink.isVisible = true
        val scan = ProjectTemplates.scan(path)
        projectHint.text = if (scan.sets.isEmpty()) {
            "项目模板：未使用（可选：${ProjectTemplates.DIR}/<方案>/*.tpl）"
        } else {
            "项目模板：${scan.sets.size} 套 / ${scan.count} 个模板（${ProjectTemplates.DIR}）"
        }
        openProjectDirLink.parent?.revalidate()
    }

    /** 用系统文件管理器打开项目模板目录（平台该版本只有单参重载，双参版本在更新的 SDK 里） */
    @Suppress("DEPRECATION")
    private fun openProjectTemplatesDir() {
        val path = basePath() ?: return
        val dir = ProjectTemplates.dirOf(path)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        ShowFilePathAction.openFile(dir)
    }

    /** 当前选中的方案 id */
    fun selectedSetId(): String =
        (templateSetCombo.selectedItem as? Choice)?.value.orEmpty()

    /**
     * 选中方案对应的目标框架：自定义套没声明框架时沿用上一次的选择。
     *
     * 框架值在 [refreshTemplateSets] 里就跟着下拉存好了——设置页的 isModified() 会被平台高频调用，
     * 这里再去问模板仓库（重读重解析全部模板）会明显卡顿。
     */
    private fun selectedFramework(): TargetFramework =
        setFrameworks[selectedSetId()] ?: currentFramework
}
