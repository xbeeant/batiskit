package io.github.xbeeant.batiskit.sequence

import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.event.ItemListener
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JSpinner
import javax.swing.SpinnerNumberModel
import javax.swing.event.ChangeListener
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/**
 * 时序图对话框的中心 UI：顶部一排选项、三个页签（图形 / PlantUML / Mermaid）与状态栏。
 * 选项改动通过 [onRebuild] / [onRebuildNow] 回调交给对话框做防抖重算，Dialog 本体只保留编排。
 */
internal class SequenceDiagramUi(
    private val project: Project,
    options: DiagramOptions,
    initialDiagram: SequenceDiagram,
    private val onRebuild: () -> Unit,
    private val onRebuildNow: () -> Unit,
) {
    var diagram: SequenceDiagram = initialDiagram
        private set
    private var panel: SequenceDiagramPanel = SequenceDiagramPanel(diagram, project)
    var tabs: JBTabbedPane? = null
        private set
    /** createCenterPanel 里造出来的内容根，用来反查底层 AWT 窗口（不依赖平台版本特有的 API） */
    var contentRoot: JPanel? = null
        private set

    val status = JBLabel(" ")
    val plantUmlArea = textArea()
    val mermaidArea = textArea()

    private val depthSpinner = JSpinner(SpinnerNumberModel(options.maxDepth, 1, 10, 1))
    /** 默认不限消息数：勾选时 [messagesSpinner] 禁用，[currentOptions] 写 0 */
    private val unlimitedBox = JBCheckBox("不限消息数",
        options.maxMessages <= DiagramOptions.NO_MAX_MESSAGES).apply {
        toolTipText = "默认不限制消息条数，调用链完整展开；取消勾选后可在右侧输入上限"
    }
    /** 消息上限：选项记忆串的第 7 段，0 = 不限；不限时仍显示一个可改的备用值 */
    private val messagesSpinner = JSpinner(
        SpinnerNumberModel(
            (if (options.maxMessages > DiagramOptions.NO_MAX_MESSAGES) options.maxMessages else 300)
                .coerceIn(DiagramOptions.MIN_MAX_MESSAGES, DiagramOptions.MAX_MAX_MESSAGES),
            DiagramOptions.MIN_MAX_MESSAGES,
            DiagramOptions.MAX_MAX_MESSAGES,
            50,
        ),
    )
    private val trivialBox = JBCheckBox("跳过 getter/setter 与日志", options.skipTrivial)
    private val basicBox = JBCheckBox("跳过基础类（JDK/集合/工具类）", options.skipBasicClasses).apply {
        toolTipText = "基础类与工具类的调用连箭头和生命线都不画；具体名单在 Settings → Tools → Batis Kit → 时序图 里编辑"
    }
    private val smartBox = JBCheckBox("智能接口（唯一实现自动展开）", options.smartInterface)
    private val projectBox = JBCheckBox("只展开本工程代码", options.projectOnly)
    private val returnBox = JBCheckBox("显示返回箭头", options.showReturns)
    private val databaseBox = JBCheckBox("追踪到数据库层", options.traceDatabase).apply {
        toolTipText = "MyBatis / MyBatis-Plus 工程：Mapper 方法继续画到 SQL 与数据库表，双击箭头跳语句、双击表头跳 Database 视图"
    }

    fun buildCenterPanel(): JComponent {
        // FlowLayout 会自动换行：窗口缩小时多出来的选项不会像 BoxLayout 那样被裁掉
        val optionsRow = JPanel(FlowLayout(FlowLayout.LEFT, 10, 2))
        optionsRow.border = JBUI.Borders.empty(4, 4, 8, 4)
        optionsRow.add(JBLabel("深度上限："))
        depthSpinner.preferredSize = Dimension(56, depthSpinner.preferredSize.height)
        optionsRow.add(depthSpinner)
        optionsRow.add(JBLabel("消息上限："))
        messagesSpinner.preferredSize = Dimension(76, messagesSpinner.preferredSize.height)
        messagesSpinner.toolTipText = "取消「不限消息数」后生效：消息条数达到上限就截断并补备注（10–10000）"
        optionsRow.add(unlimitedBox)
        optionsRow.add(messagesSpinner)
        listOf(trivialBox, basicBox, smartBox, projectBox, returnBox, databaseBox).forEach { optionsRow.add(it) }
        // 明确的重绘入口：改完上限不用等失焦 / 回车，点一下立即按当前选项重新分析
        optionsRow.add(JButton("重新生成").apply {
            toolTipText = "按当前选项立即重新分析并重绘（改动消息上限后可直接点这里）"
            addActionListener { onRebuildNow() }
        })

        val root = JPanel(BorderLayout())
        root.border = JBUI.Borders.empty(8)
        val north = JPanel(BorderLayout())
        north.add(optionsRow, BorderLayout.CENTER)
        status.border = BorderFactory.createEmptyBorder(0, 4, 2, 4)
        north.add(status, BorderLayout.SOUTH)
        root.add(north, BorderLayout.NORTH)
        root.add(tabs(), BorderLayout.CENTER)
        root.preferredSize = Dimension(1000, 640)
        contentRoot = root

        // 选项改动即时重新分析（深度 / 消息上限 / 七个开关）
        val relisten = ChangeListener { onRebuild() }
        depthSpinner.addChangeListener(relisten)
        messagesSpinner.addChangeListener(relisten)
        val itemListen = ItemListener { syncSpinnerEnabled(); onRebuild() }
        listOf(unlimitedBox, trivialBox, basicBox, smartBox, projectBox, returnBox, databaseBox)
            .forEach { it.addItemListener(itemListen) }
        // JSpinner 手输数字不会即时 commit（要回车 / 失焦才发 stateChanged），以前改完上限
        // 看不到重绘就差在这里：补文档监听「边输边防抖重绘」，回车立即提交并重绘。
        val spinnerField = (messagesSpinner.editor as? JSpinner.DefaultEditor)?.textField
        spinnerField?.document?.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = onRebuild()
            override fun removeUpdate(e: DocumentEvent) = onRebuild()
            override fun changedUpdate(e: DocumentEvent) = onRebuild()
        })
        spinnerField?.addActionListener {
            runCatching { messagesSpinner.commitEdit() }
            onRebuildNow()
        }
        syncSpinnerEnabled()
        return root
    }

    /** 勾了「不限消息数」就把上限输入框置灰，避免显示一个并不生效的数字误导用户 */
    private fun syncSpinnerEnabled() {
        messagesSpinner.isEnabled = !unlimitedBox.isSelected
    }

    private fun tabs(): JComponent {
        val tabs = JBTabbedPane()
        val scroll = JBScrollPane(panel)
        scroll.verticalScrollBar.unitIncrement = 24
        tabs.addTab("图形", scroll)
        tabs.addTab("PlantUML", JBScrollPane(plantUmlArea))
        tabs.addTab("Mermaid", JBScrollPane(mermaidArea))
        this.tabs = tabs
        return tabs
    }

    private fun textArea() = JBTextArea().apply {
        isEditable = false
        lineWrap = false
        font = JBFont.create(java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, 13))
    }

    fun refreshTexts() {
        plantUmlArea.text = SequenceTextGenerator.plantUml(diagram)
        mermaidArea.text = SequenceTextGenerator.mermaid(diagram)
        plantUmlArea.caretPosition = 0
        mermaidArea.caretPosition = 0
        status.text = buildString {
            append("参与者 ${diagram.participants.size} 个 · 消息 ${diagram.messages.size} 条")
            val tables = diagram.participants.count { it.isDatabase }
            if (tables > 0) append(" · 数据库表 $tables 张")
            if (diagram.truncated) append(" · 已达消息上限（${currentOptions().maxMessages} 条），剩余调用被截断")
        }
    }

    fun currentOptions(): DiagramOptions = DiagramOptions(
        maxDepth = depthSpinner.value as Int,
        skipTrivial = trivialBox.isSelected,
        skipBasicClasses = basicBox.isSelected,
        smartInterface = smartBox.isSelected,
        projectOnly = projectBox.isSelected,
        showReturns = returnBox.isSelected,
        traceDatabase = databaseBox.isSelected,
        maxMessages = if (unlimitedBox.isSelected) DiagramOptions.NO_MAX_MESSAGES
        else (messagesSpinner.value as Number).toInt()
            .coerceIn(DiagramOptions.MIN_MAX_MESSAGES, DiagramOptions.MAX_MAX_MESSAGES),
        // 对话框开着时也能改设置页：每次重算现读名单，点「重新生成」立即生效
        basicClassRules = SequenceDiagramSettings.getInstance().rules(),
    )

    /** 重算完成：替换图形页签的面板，再刷新文本与状态栏 */
    fun applyDiagram(next: SequenceDiagram) {
        diagram = next
        panel = SequenceDiagramPanel(next, project)
        val scroll = JBScrollPane(panel)
        scroll.verticalScrollBar.unitIncrement = 24
        tabs?.setComponentAt(0, scroll)
        refreshTexts()
    }
}
