package io.github.xbeeant.batiskit.frontend.ui

import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.table.JBTable
import io.github.xbeeant.batiskit.frontend.AntColumnOptions
import io.github.xbeeant.batiskit.frontend.AntTableFlavor
import io.github.xbeeant.batiskit.frontend.FrontendModel
import io.github.xbeeant.batiskit.frontend.FrontendOptions
import io.github.xbeeant.batiskit.frontend.PopupEntry
import io.github.xbeeant.batiskit.frontend.PopupTemplates
import io.github.xbeeant.batiskit.model.ColumnInfo
import io.github.xbeeant.batiskit.model.TableInfo
import io.github.xbeeant.batiskit.template.TemplateSettings
import io.github.xbeeant.batiskit.ui.TableSearchSupport
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Font
import java.awt.FlowLayout
import java.awt.datatransfer.StringSelection
import javax.swing.BorderFactory
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JSplitPane
import javax.swing.border.TitledBorder
import javax.swing.table.AbstractTableModel

/**
 * 模板代码预览弹窗：左侧勾选字段，右侧选项，下方按模板分页预览（默认 Ant Design Columns /
 * Nexus Form Schema JSON / TS，工程模板可覆盖或新增标签页）。点「复制」只写剪贴板，
 * 不落盘、不改 PSI。
 *
 * 标签页来自三层模板：内置 `resources/popup/`、工作台用户模板、工程内
 * `.batiskit/popup/` 目录。同 id 的工程模板覆盖前两层，新 id 自动多一个标签页，
 * 不需要改弹窗代码。
 */
class PopupPreviewDialog(private val project: Project, private val tables: List<TableInfo>) : DialogWrapper(project, true) {

    private data class Row(val table: TableInfo, val column: ColumnInfo, var enabled: Boolean = true)

    private val rows: List<Row> = tables.flatMap { table -> table.columns.map { Row(table, it) } }

    private val model = ColumnTableModel()
    private val columnsTable = JBTable(model).apply {
        setShowGrid(true)
        columnModel.getColumn(0).preferredWidth = 52
        columnModel.getColumn(1).preferredWidth = 130
        columnModel.getColumn(2).preferredWidth = 150
        columnModel.getColumn(3).preferredWidth = 130
        columnModel.getColumn(4).preferredWidth = 220
    }
    private val searchSupport = TableSearchSupport(columnsTable, model)

    private val proTableBox = JCheckBox("ProTable（ProColumns）", false)
    private val typeScriptBox = JCheckBox("TypeScript（类型标注与 import）", true)
    private val commentTitleBox = JCheckBox("用列注释作 title", true)
    private val rawColumnBox = JCheckBox("dataIndex 用数据库列名", false)
    private val sorterBox = JCheckBox("数值 / 日期列生成 sorter", true)
    private val renderBox = JCheckBox("空值显示 '-'（render）", true)
    private val recordBox = JCheckBox("生成 Record 接口", true)
    private val requiredBox = JCheckBox("按 NOT NULL 生成 required", true)
    private val cardBox = JCheckBox("每张表用 card 布局分组", true)
    private val dateStringBox = JCheckBox("日期用 dateString / timeString", true)
    private val validationBox = JCheckBox("生成 max / pattern 等约束", true)

    private val tabs = JBTabbedPane()
    private val areas: MutableMap<String, JBTextArea> = linkedMapOf()
    private val warningLabel = JBLabel()

    private val overrides: Map<String, String> by lazy {
        val ids = (PopupTemplates.ALL.map { it.id } + PopupTemplates.NEXUS_PROPERTIES).toSet()
        TemplateSettings.getInstance().state.templates
            .filter { it.enabled && it.id in ids && it.text.isNotBlank() }
            .associate { it.id to PopupTemplates.stripFrontMatter(it.text) }
    }

    /** 一次扫描确定标签页；工程模板扫描错误一并显示在告警行 */
    private val catalog by lazy { PopupTemplates.catalog(project.basePath, overrides) }

    init {
        title = "模板代码预览（Ant Design / Nexus Form / 工程模板）"
        setOKButtonText("复制当前标签并关闭")
        setCancelButtonText("关闭")

        catalog.entries.forEach { entry ->
            val area = JBTextArea().apply {
                font = Font(Font.MONOSPACED, Font.PLAIN, 12)
                isEditable = false
                tabSize = 2
            }
            areas[entry.id] = area
            tabs.addTab(entry.tab, JBScrollPane(area))
            tabs.setToolTipTextAt(tabs.tabCount - 1, "${entry.hint}（${entry.origin.label}模板：${entry.resource}）")
        }

        listOf(
            proTableBox, typeScriptBox, commentTitleBox, rawColumnBox, sorterBox, renderBox,
            recordBox, requiredBox, cardBox, dateStringBox, validationBox,
        ).forEach { it.addActionListener { refreshPreview() } }
        recordBox.isEnabled = typeScriptBox.isSelected
        typeScriptBox.addActionListener { recordBox.isEnabled = typeScriptBox.isSelected }

        refreshPreview()
        init()
    }

    private fun options() = FrontendOptions(
        columns = AntColumnOptions(
            flavor = if (proTableBox.isSelected) AntTableFlavor.PRO_TABLE else AntTableFlavor.TABLE,
            typescript = typeScriptBox.isSelected,
            useCommentAsTitle = commentTitleBox.isSelected,
            useRawColumnAsDataIndex = rawColumnBox.isSelected,
            sorter = sorterBox.isSelected,
            renderEmpty = renderBox.isSelected,
            includeRecordType = recordBox.isSelected && typeScriptBox.isSelected,
        ),
        requiredFromNotNull = requiredBox.isSelected,
        cardLayout = cardBox.isSelected,
        dateAsString = dateStringBox.isSelected,
        validation = validationBox.isSelected,
    )

    private fun selected(): Map<String, Set<String>> = rows
        .filter { it.enabled }
        .groupBy({ it.table.tableName }, { it.column.columnName })
        .mapValues { it.value.toSet() }

    private fun refreshPreview() {
        val model = FrontendModel.build(tables, options(), selected())
        val warnings = mutableListOf<String>()
        catalog.entries.forEach { entry ->
            val result = PopupTemplates.render(entry.id, model, overrides, project.basePath)
            areas.getValue(entry.id).text = result.text
            result.warnings.forEach { warnings += "${entry.tab}：$it" }
        }
        catalog.errors.forEach { (path, error) -> warnings += "$path：$error" }
        warningLabel.text = if (warnings.isEmpty()) "" else "模板告警：${warnings.joinToString("；")}"
    }

    override fun createCenterPanel(): JComponent = JPanel(BorderLayout(8, 8)).apply {
        preferredSize = Dimension(1180, 760)

        val left = JPanel(BorderLayout(4, 4)).apply {
            val header = JPanel(BorderLayout(6, 0)).apply {
                add(JBLabel("字段（首列勾选生成）"), BorderLayout.WEST)
                add(searchSupport.field, BorderLayout.CENTER)
                add(searchSupport.countLabel, BorderLayout.EAST)
            }
            add(header, BorderLayout.NORTH)
            add(JBScrollPane(columnsTable), BorderLayout.CENTER)
            add(
                JPanel(FlowLayout(FlowLayout.LEFT)).apply {
                    add(JButton("全选").apply { addActionListener { setAll(true) } })
                    add(JButton("全不选").apply { addActionListener { setAll(false) } })
                },
                BorderLayout.SOUTH
            )
        }

        val optionsPanel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = titled("生成选项")
            listOf(
                proTableBox, typeScriptBox, recordBox, commentTitleBox, rawColumnBox,
                sorterBox, renderBox, requiredBox, cardBox, dateStringBox, validationBox,
            ).forEach { add(it) }
            add(JBLabel(" "))
            add(JBLabel("模板来源：内置 resources/popup/ · 用户工作台 · 工程 .batiskit/popup/"))
            add(JBLabel("工程模板同 id 覆盖前两层，新 id 自动增加标签页"))
            add(JBLabel("只生成代码片段；不会写入工程文件"))
        }

        add(JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, optionsPanel).apply {
            resizeWeight = 0.72
        }, BorderLayout.CENTER)

        add(
            JPanel(BorderLayout()).apply {
                border = titled("代码预览（按模板分页，可直接复制）")
                preferredSize = Dimension(1180, 320)
                add(tabs, BorderLayout.CENTER)
                add(
                    JPanel(FlowLayout(FlowLayout.LEFT)).apply {
                        add(warningLabel)
                        add(JButton("复制当前").apply { addActionListener { copyCurrent() } })
                        add(JButton("复制全部").apply { addActionListener { copyAll() } })
                    },
                    BorderLayout.SOUTH
                )
            },
            BorderLayout.SOUTH
        )
    }

    private fun setAll(enabled: Boolean) {
        rows.forEach { it.enabled = enabled }
        model.fireTableDataChanged()
        searchSupport.refreshCount()
        refreshPreview()
    }

    private fun currentEntry(): PopupEntry {
        val index = tabs.selectedIndex.coerceAtLeast(0)
        return catalog.entries[index.coerceAtMost(catalog.entries.lastIndex)]
    }

    private fun copyCurrent() {
        CopyPasteManager.getInstance().setContents(StringSelection(areas.getValue(currentEntry().id).text))
    }

    private fun copyAll() {
        val text = catalog.entries.joinToString("\n\n") { entry ->
            "// ${entry.tab}\n${areas.getValue(entry.id).text}"
        }
        CopyPasteManager.getInstance().setContents(StringSelection(text))
    }

    override fun doOKAction() {
        if (selected().values.none { it.isNotEmpty() }) {
            Messages.showWarningDialog(project, "请至少勾选一列", title)
            return
        }
        copyCurrent()
        super.doOKAction()
    }

    private fun titled(text: String): TitledBorder =
        BorderFactory.createTitledBorder(BorderFactory.createEtchedBorder(), text)

    private inner class ColumnTableModel : AbstractTableModel() {
        private val headers = arrayOf("生成", "表", "字段", "数据库类型", "注释")

        override fun getRowCount(): Int = rows.size
        override fun getColumnCount(): Int = headers.size
        override fun getColumnName(column: Int): String = headers[column]
        override fun getColumnClass(column: Int): Class<*> =
            if (column == 0) java.lang.Boolean::class.java else String::class.java

        override fun isCellEditable(row: Int, column: Int): Boolean = column == 0

        override fun getValueAt(row: Int, column: Int): Any = when (column) {
            0 -> rows[row].enabled
            1 -> rows[row].table.tableName
            2 -> rows[row].column.columnName
            3 -> rows[row].column.dbType
            else -> rows[row].column.comment.ifBlank { "-" }
        }

        override fun setValueAt(value: Any?, row: Int, column: Int) {
            if (column != 0 || value !is Boolean) return
            rows[row].enabled = value
            fireTableCellUpdated(row, column)
            refreshPreview()
        }
    }
}
