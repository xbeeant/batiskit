package io.github.xbeeant.batiskit.sequence

import com.intellij.icons.AllIcons
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiMethod
import com.intellij.psi.util.PsiTreeUtil
import io.github.xbeeant.batiskit.sequence.SequenceDiagramSettings
import java.awt.event.ActionEvent
import javax.swing.Action
import javax.swing.JComponent
import javax.swing.SwingUtilities

/**
 * 编辑器右键「生成时序图（Sequence Diagram）」：光标放在一个 Java / Kotlin 方法内，
 * 从该方法出发做调用链分析并弹出时序图（对标原版 SequencePlugin 的 `Alt S` / `⌥S`）。
 * Java 走 PSI 分析器，Kotlin 走 UAST 分析器，两者共用同一份模型与对话框。
 */
class SequenceDiagramAction :
    AnAction("生成时序图（Sequence Diagram）", "从光标所在方法生成调用链时序图，可导出 SVG / PlantUML / Mermaid",
        AllIcons.Toolwindows.ToolWindowHierarchy) {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        val root = rootAt(event)
        event.presentation.isEnabledAndVisible = root != null
        if (root != null) {
            event.presentation.text = "生成时序图（${root.displayName}）"
        }
    }

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        val root = rootAt(event) ?: return
        showSequenceDiagram(project, root)
    }

    /** 光标所在的 Java 方法或 Kotlin / UAST 方法；两者都找不到时菜单项隐藏 */
    private fun rootAt(event: AnActionEvent): DiagramRoot? {
        val project = event.project ?: return null
        val editor = event.getData(CommonDataKeys.EDITOR) ?: return null
        // update() 跑在 BGT，文档 / caret / PSI 的读取必须放进 read action；
        // actionPerformed 在 EDT 上复用同一入口，包一层读动作也不会改变行为。
        return ReadAction.compute<DiagramRoot?, RuntimeException> {
            val file = PsiDocumentManager.getInstance(project).getPsiFile(editor.document) ?: return@compute null
            val element = file.findElementAt(editor.caretModel.offset) ?: return@compute null
            // Java 优先：保持原来的 PSI 分析器与行为
            PsiTreeUtil.getParentOfType(element, PsiMethod::class.java, false)?.let {
                return@compute DiagramRoot.Java(it)
            }
            // Kotlin（以及其它 UAST 语言）：从光标元素逐级向上找 UMethod
            UastCallChainAnalyzer.rootAt(element)?.let { return@compute DiagramRoot.Uast(it) }
            null
        }
    }
}

/**
 * 生成时序图的公共入口：编辑器右键与 Spring API 面板右键共用。
 * PSI 分析放后台读动作，完成后在 EDT 弹对话框（大方法不会冻结 UI）。
 */
fun showSequenceDiagram(project: Project, method: PsiMethod) =
    showSequenceDiagram(project, DiagramRoot.Java(method))

/** 语言无关入口：Java / Kotlin 起点都走这里，对话框只认 [DiagramRoot] */
fun showSequenceDiagram(project: Project, root: DiagramRoot) {
    // 深度 / 开关按工程记忆，基础类名单是 IDE 级设置：每次打开都现读，改完设置不用重启 IDE
    val options = SequenceDiagramOptionsService.getInstance(project).load()
        .copy(basicClassRules = SequenceDiagramSettings.getInstance().rules())
    ProgressManager.getInstance().run(object : Task.Backgroundable(project, "分析调用链…", true) {
        private var diagram: SequenceDiagram? = null

        override fun run(indicator: ProgressIndicator) {
            diagram = ReadAction.compute<SequenceDiagram, RuntimeException> {
                root.analyze(project, options)
            }
        }

        override fun onSuccess() {
            diagram?.let { SequenceDiagramDialog(project, root, it, options).show() }
        }
    })
}

/** 上次使用的生成选项（工程级 `PropertiesComponent`，对话框「关闭」时保存） */
@Service(Service.Level.PROJECT)
class SequenceDiagramOptionsService(private val project: Project) {

    fun load(): DiagramOptions =
        DiagramOptions.fromName(PropertiesComponent.getInstance(project).getValue(PREF_KEY))

    fun save(options: DiagramOptions) {
        PropertiesComponent.getInstance(project).setValue(PREF_KEY, options.toName())
    }

    companion object {
        private const val PREF_KEY = "batiskit.sequence.diagram.options"
        fun getInstance(project: Project): SequenceDiagramOptionsService = project.service()
    }
}

/**
 * 时序图对话框：顶部一排选项（改动即时重新分析），中间三个页签——图形 / PlantUML / Mermaid，
 * 左下导出按钮。选项在对话框关闭时记进工程设置，下次打开自动带回。
 * 「追踪到数据库层」控制 MyBatis / MyBatis-Plus 的 Mapper 调用是否继续画到 SQL 与表。
 */
class SequenceDiagramDialog(
    private val project: Project,
    private val root: DiagramRoot,
    diagram: SequenceDiagram,
    private var options: DiagramOptions,
) : DialogWrapper(project) {

    /** 中心 UI：选项面板与三个页签，改动通过回调触发下面的防抖重算 */
    private val ui = SequenceDiagramUi(project, options, diagram, { recompute() }, { recomputeNow() })
    /** 窗口几何：可缩放 / 最大化 / 尺寸记忆 */
    private val windowHelper = SequenceDiagramWindowHelper(
        project,
        { ui.contentRoot?.let { SwingUtilities.getWindowAncestor(it) } },
        { name -> maximizeAction?.putValue(Action.NAME, name) },
    )
    /** 选项改动频繁（Spinner / CheckBox），防抖后再起后台分析，连点不会排队跑多轮 */
    private val debounce = javax.swing.Timer(220) { recomputeInBackground() }.apply { isRepeats = false }
    private var analysisSequence = 0L
    private var closed = false
    private var maximizeAction: DialogWrapperAction? = null

    init {
        title = "时序图 — ${root.displayName}"
        setOKButtonText("关闭")
        isModal = false
        init()
        // init() 里已经建好底层 AWT 窗口；等 EDT 队列里 show() 也走完再开口子 / 恢复尺寸，
        // 免得平台随后 pack() 把我们设的 bounds 覆盖掉
        SwingUtilities.invokeLater { windowHelper.configureWindow() }
        ui.refreshTexts()
    }

    override fun createCenterPanel(): JComponent = ui.buildCenterPanel()

    /** 只在 EDT 上排一个防抖请求，真正的 PSI 分析交给后台任务 */
    private fun recompute() {
        debounce.restart()
    }

    /** 跳过防抖立即重算：给「重新生成」按钮与输入框回车用，改完消息上限马上能看到结果 */
    private fun recomputeNow() {
        debounce.stop()
        recomputeInBackground()
    }

    private fun recomputeInBackground() {
        if (closed) return
        options = ui.currentOptions()
        val seq = ++analysisSequence
        ui.status.text = "正在重新分析调用链…"
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, "重新分析调用链…", true) {
            private var result: SequenceDiagram? = null

            override fun run(indicator: ProgressIndicator) {
                result = ReadAction.compute<SequenceDiagram, RuntimeException> {
                    root.analyze(project, options)
                }
            }

            override fun onSuccess() {
                val next = result ?: return
                // 过期结果 / 对话框已关闭：直接丢弃，不能覆盖更新的图
                if (closed || seq != analysisSequence) return
                ui.applyDiagram(next)
            }
        })
    }

    override fun doOKAction() {
        debounce.stop()
        closed = true
        SequenceDiagramOptionsService.getInstance(project).save(options)
        windowHelper.saveWindowBounds()
        super.doOKAction()
    }

    override fun doCancelAction() {
        debounce.stop()
        closed = true
        SequenceDiagramOptionsService.getInstance(project).save(options)
        windowHelper.saveWindowBounds()
        super.doCancelAction()
    }

    override fun createActions(): Array<DialogWrapper.DialogWrapperAction> {
        val saveAction = object : DialogWrapperAction("保存…") {
            override fun doAction(e: ActionEvent?) {
                SequenceDiagramExports.saveCurrent(
                    project, root.displayName, ui.tabs?.selectedIndex,
                    ui.plantUmlArea.text, ui.mermaidArea.text, ui.diagram,
                ) { ui.status.text = it }
            }
        }
        val savePngAction = object : DialogWrapperAction("保存 PNG…") {
            override fun doAction(e: ActionEvent?) {
                SequenceDiagramExports.savePng(project, root.displayName, ui.diagram) { ui.status.text = it }
            }
        }
        val copyPuml = object : DialogWrapperAction("复制 PlantUML") {
            override fun doAction(e: ActionEvent?) {
                SequenceDiagramExports.copy(SequenceTextGenerator.plantUml(ui.diagram), "PlantUML") { ui.status.text = it }
            }
        }
        val copyMermaid = object : DialogWrapperAction("复制 Mermaid") {
            override fun doAction(e: ActionEvent?) {
                SequenceDiagramExports.copy(SequenceTextGenerator.mermaid(ui.diagram), "Mermaid") { ui.status.text = it }
            }
        }
        val maximize = object : DialogWrapperAction("最大化") {
            override fun doAction(e: ActionEvent?) {
                windowHelper.toggleMaximize()
            }
        }
        maximizeAction = maximize
        @Suppress("UNCHECKED_CAST")
        return arrayOf(saveAction, savePngAction, copyPuml, copyMermaid, maximize,
            myOKAction as DialogWrapper.DialogWrapperAction)
    }
}
