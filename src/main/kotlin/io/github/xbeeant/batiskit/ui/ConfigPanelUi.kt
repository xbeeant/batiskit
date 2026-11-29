package io.github.xbeeant.batiskit.ui

import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.TitledSeparator
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.GridLayout
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JPanel

/** 从给定的一组 [Choice] 构造下拉，按传入顺序填充 */
internal fun choiceCombo(vararg items: Choice): ComboBox<Choice> =
    ComboBox<Choice>().apply { items.forEach { addItem(it) } }

/** 在下拉里选中值等于 value 的项（找不到则保持原选中） */
internal fun select(combo: ComboBox<Choice>, value: String) {
    val model = combo.model
    for (i in 0 until model.size) {
        if (model.getElementAt(i).value == value) {
            combo.selectedIndex = i
            return
        }
    }
}

/** 生成配置表单的界面构建：布局原语、两个 Tab 的内容，以及尺寸 / 提示统一设置 */
internal object ConfigPanelUi {
    fun build(
        bindings: ConfigPanelBindings,
        templateSets: ConfigPanelTemplateSets,
        preview: JComponent?,
        showModuleChooser: Boolean
    ): JComponent {
        // ---------------------------------------------------------- 布局原语（纯 Swing 组合，无 Scrollable 副作用）

        /** 单行：标签在上、控件在下（中文标签较长，横向排布会被截断；行高 = 标签 + 30 + 6 间距） */
        fun row(label: String, field: JComponent): JComponent =
            JPanel(BorderLayout(0, 2)).apply {
                border = JBUI.Borders.emptyBottom(6)
                add(JBLabel(label), BorderLayout.NORTH)
                add(field, BorderLayout.CENTER)
            }

        /** 多列组：每组单元格 = 标签在上、控件在下 */
        fun grid(columns: Int, items: List<Pair<String, JComponent>>): JComponent =
            JPanel(GridLayout(0, columns, 10, 6)).apply {
                items.forEach { (label, field) -> add(row(label, field)) }
            }

        /** 区块标题 */
        fun section(title: String): JComponent = TitledSeparator(title)

        /** 纵向堆叠：严格按子组件 preferred 高度排列，宽度拉伸填满 */
        fun vertical(vararg comps: JComponent): JComponent =
            JPanel().apply {
                layout = BoxLayout(this, BoxLayout.Y_AXIS)
                comps.forEach { add(it) }
            }

        /** Tab 内容包滚动条：NORTH 锚定贴顶 + 底部 16px，内容超出才滚动 */
        fun scrollable(content: JComponent): JComponent {
            val host = JPanel(BorderLayout()).apply {
                add(content, BorderLayout.NORTH)
                border = JBUI.Borders.emptyBottom(16)
            }
            return JBScrollPane(
                host,
                JBScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JBScrollPane.HORIZONTAL_SCROLLBAR_NEVER
            ).apply { border = null }
        }

        // ---------------------------------------------------------- Tab 1：生成（每次都可能调整，约 420px，一屏放下）

        val generateContent = vertical(
            *(buildList {
                preview?.let { add(it) }
                if (showModuleChooser) {
                    add(row("目标模块：", bindings.moduleCombo))
                }
                add(row("基础包名：", bindings.basePackageField))
                add(row("库名（XML 路径 mybatis/数据库类型/库名）：", bindings.databaseNameField))
                add(section("模板方案与类型"))
                // 一行一项
                add(row("模板方案（整套模板）", templateSets.templateSetCombo))
                add(templateSets.projectTemplatesRow())
                add(row("日期类型", bindings.dateKindCombo))
                add(row("SQL 方言", bindings.dialectCombo))
            }.toTypedArray())
        )

        // ---------------------------------------------------------- Tab 2：代码风格（偶尔调整，约 500px）

        val styleContent = vertical(
            section("命名（影响预览与生成类名）"),
            grid(
                2,
                listOf(
                    "表前缀（逗号分隔，生成类名时去掉）" to bindings.tablePrefixField,
                    "实体类后缀" to bindings.entitySuffixField,
                    "作者" to bindings.authorField
                )
            ),
            // Search / Replace 配套使用，固定放同一行
            grid(
                2,
                listOf(
                    "Search String（表名替换，配合 Replace String 生成类名）" to bindings.searchStringField,
                    "Replace String（与 Search String 配套）" to bindings.replaceStringField
                )
            ),
            section("字段与注入"),
            // 一行一项（长标签 + 长取值，双列会挤在一起）
            row("Mapper 注入方式", bindings.injectionCombo),
            row("Lombok", bindings.useLombok),
            row("忽略字段（逗号分隔，不生成，例如审计字段）", bindings.ignoreFieldsField),
            row("非模糊查询列（逗号分隔，不生成 Like 条件）", bindings.nonFuzzyFieldsField),
            section("写入策略"),
            row("Java 合并", bindings.overwriteMethods),
            row("生成安全", bindings.previewBeforeWrite),
            row("产物标记", bindings.markGenerated),
            section("SQL"),
            row("SQL 保留字（非 MySQL 方言列名命中时加双引号；标签可增删，清空全部恢复内置默认）", bindings.sqlKeywordsEditor)
        )

        val tabs = JBTabbedPane()
        tabs.addTab("生成", scrollable(generateContent))
        tabs.addTab("代码风格", scrollable(styleContent))

        // 固定标准尺寸 740 × 660：单列排布后内容变高，留出余量避免底部裁切；
        // 两个 Tab 的内容都小于视口，全程无滚动；窗口可手动拖拽
        tabs.preferredSize = Dimension(740, 660)
        tabs.minimumSize = Dimension(600, 420)

        // 单行输入框与下拉框统一首选高度，保证所有行等高
        val uniformHeight = JBUI.scale(30)
        listOf(
            bindings.basePackageField, bindings.tablePrefixField,
            bindings.entitySuffixField, bindings.authorField, bindings.searchStringField, bindings.replaceStringField,
            bindings.ignoreFieldsField, bindings.nonFuzzyFieldsField, bindings.databaseNameField
        ).forEach { field ->
            field.preferredSize = Dimension(field.preferredSize.width, uniformHeight)
        }
        listOf(
            bindings.moduleCombo, templateSets.templateSetCombo, bindings.dateKindCombo,
            bindings.dialectCombo, bindings.injectionCombo
        ).forEach { combo ->
            combo.preferredSize = Dimension(combo.preferredSize.width, uniformHeight)
        }

        bindings.databaseNameField.toolTipText = "用于 Mapper XML 路径的库名层级（src/main/resources/mybatis/数据库类型/库名/xxxMapper.xml）；留空则省略该层级"
        bindings.overwriteMethods.toolTipText = "开启：二次生成时，同签名方法（方法名 + 参数类型）的实现与本次生成不一致时，用新实现整体替换旧方法（含文档）——适合跟随插件升级同步生成器演进。关闭：维持只补缺策略，用户手改过的方法不会被冲掉。用户自定义的新增方法（生成器不产出的）永远不受影响"
        bindings.useLombok.toolTipText = "开启（默认）：实体 / DTO / VO / QueryDTO 用类级 @Getter / @Setter（import lombok）代替手写访问器，要求工程已引入 lombok 依赖。关闭：照旧展开每个字段的 getter / setter。内置模板按 \$cfg.useLombok 分支，自建模板同样可以读这个变量"
        bindings.ignoreFieldsField.toolTipText = "列名或字段名均可，默认 create_by,update_by,create_at,update_at（参考插件 ignoreColumns）"
        bindings.nonFuzzyFieldsField.toolTipText = "列名或字段名均可，默认 create_by, update_by（参考插件 nonFuzzySearchColumn）"
        bindings.searchStringField.toolTipText = "表名替换规则：生成类名前把表名里的 Search String 替换为 Replace String（对应原插件 DomainObjectRenamingRule）"
        bindings.replaceStringField.toolTipText = "与 Search String 配套使用，Search String 为空时不生效"

        return tabs
    }
}
