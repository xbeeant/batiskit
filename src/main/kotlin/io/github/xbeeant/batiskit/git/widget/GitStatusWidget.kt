package io.github.xbeeant.batiskit.git.widget

import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.ui.awt.RelativePoint
import com.intellij.ui.components.ActionLink
import com.intellij.util.Consumer
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import io.github.xbeeant.batiskit.git.GitProjectData
import io.github.xbeeant.batiskit.git.GitRepos
import io.github.xbeeant.batiskit.git.GitSettings
import io.github.xbeeant.batiskit.git.GitSettingsConfigurable
import io.github.xbeeant.batiskit.git.blame.BlameInlayManager
import io.github.xbeeant.batiskit.git.flow.GitFlowCommands
import io.github.xbeeant.batiskit.git.flow.GitFlowKind
import java.awt.Component
import java.awt.GridLayout
import java.awt.event.MouseEvent
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JSeparator

/**
 * 状态栏 widget：`main ↑2 ↓5 ~3 [v1.0]`；全部干净时显示 `main ∅`。
 *
 * 点击（右下角）弹出快捷菜单，可开关行内 blame、触发 Git Flow 工作流 / 打开 Git Toolbox 设置，
 * 不用进 Settings 翻页面，也不依赖编辑器右键。
 */
class GitStatusWidget(private val project: Project) : StatusBarWidget, StatusBarWidget.TextPresentation {

    private var statusBar: StatusBar? = null

    override fun ID(): String = ID_VALUE

    override fun getPresentation(): StatusBarWidget.WidgetPresentation = this

    private val updateListener = Runnable { statusBar?.updateWidget(ID_VALUE) }

    override fun install(statusBar: StatusBar) {
        this.statusBar = statusBar
        GitProjectData.getInstance(project).addUpdateListener(updateListener)
        GitProjectData.getInstance(project).refreshAsync()
    }

    override fun dispose() {
        statusBar = null
        GitProjectData.getInstance(project).removeUpdateListener(updateListener)
    }

    override fun getText(): String {
        val data = GitProjectData.getInstance(project)
        if (data.statuses.isEmpty()) {
            return "no git"
        }
        val branch = data.statuses.first().branch
        return buildString {
            append(branch)
            if (data.totalAhead > 0) {
                append(" ↑").append(data.totalAhead)
            }
            if (data.totalBehind > 0) {
                append(" ↓").append(data.totalBehind)
            }
            if (data.uncommittedCount > 0) {
                append(" ~").append(data.uncommittedCount)
            }
            val tags = data.statuses.flatMap { it.tags }.distinct()
            if (tags.isNotEmpty()) {
                append(" ").append(tags.joinToString(" ") { "[$it]" })
            }
            if (data.totalAhead == 0 && data.totalBehind == 0 && data.uncommittedCount == 0) {
                append(" ∅")
            }
        }
    }

    override fun getTooltipText(): String {
        val data = GitProjectData.getInstance(project)
        return buildString {
            if (data.statuses.isEmpty()) {
                return "无 Git 仓库（点击打开 Git Toolbox 快捷菜单）"
            }
            data.statuses.forEach { status ->
                append(status.branch).append("（").append(status.rootPath).append("）")
                append(" ↑").append(status.ahead).append(" ↓").append(status.behind)
                append(" ~").append(status.uncommitted)
                if (status.tags.isNotEmpty()) {
                    append(" tags: ").append(status.tags.joinToString(", "))
                }
                append("\n")
            }
            append("未提交改动：").append(data.uncommittedCount).append(" 个文件")
            append("\n点击可开关行内 blame / 触发 Git Flow / 打开设置")
        }
    }

    override fun getAlignment(): Float = 0.5f

    /** 点击 widget 弹出快捷菜单：行内 blame 开关 + Git Flow 动作 + 设置入口 */
    override fun getClickConsumer(): Consumer<MouseEvent> = Consumer { event ->
        var popup: JBPopup? = null
        val panel = popupPanel { popup?.cancel() }
        val created = JBPopupFactory.getInstance()
            .createComponentPopupBuilder(panel, null)
            .setTitle("Git Toolbox")
            .setRequestFocus(true)
            .setCancelOnClickOutside(true)
            .createPopup()
        popup = created
        created.show(RelativePoint(event))
    }

    /** [onNavigate] 在打开设置或 Git Flow 弹窗前关闭当前快捷菜单，避免两层弹窗叠加。 */
    private fun popupPanel(onNavigate: () -> Unit): JComponent {
        val panel = JPanel(GridLayout(0, 1, 0, JBUI.scale(4)))
        panel.isOpaque = true
        panel.background = UIUtil.getListBackground()
        panel.border = JBUI.Borders.empty(8)

        val settings = GitSettings.getInstance().state
        val blameToggle = JCheckBox("行内 blame（光标行提交信息）", settings.inlineBlameEnabled)
        blameToggle.isOpaque = false
        val wrapToggle = JCheckBox("blame 多行换行显示（提交信息展开在下方）", settings.blameWrapEnabled)
        wrapToggle.isOpaque = false
        wrapToggle.isEnabled = settings.inlineBlameEnabled
        blameToggle.addActionListener {
            BlameInlayManager.getInstance(project).setEnabled(blameToggle.isSelected)
            wrapToggle.isEnabled = blameToggle.isSelected
        }
        wrapToggle.addActionListener {
            settings.blameWrapEnabled = wrapToggle.isSelected
            // 让当前 inlay 按新设置重建
            BlameInlayManager.getInstance(project).reapply()
        }
        panel.add(blameToggle)
        panel.add(wrapToggle)

        val settingsLink = ActionLink("Git Toolbox 设置…") {
            onNavigate()
            ShowSettingsUtil.getInstance().showSettingsDialog(project, GitSettingsConfigurable::class.java)
        }
        settingsLink.alignmentX = Component.LEFT_ALIGNMENT
        panel.add(settingsLink)

        if (GitRepos.all(project).isNotEmpty()) {
            panel.add(JSeparator())
            panel.add(JLabel("Git Flow 风格工作流").apply { alignmentX = Component.LEFT_ALIGNMENT })
            val links = listOf(
                "初始化工作流" to { GitFlowCommands.init(project) },
                "开始功能分支（feature）" to { GitFlowCommands.start(project, GitFlowKind.FEATURE) },
                "开始发布分支（release）" to { GitFlowCommands.start(project, GitFlowKind.RELEASE) },
                "开始热修复分支（hotfix）" to { GitFlowCommands.start(project, GitFlowKind.HOTFIX) },
                "完成当前分支" to { GitFlowCommands.finish(project) },
                "中止合并" to { GitFlowCommands.abort(project) },
            )
            links.forEach { (text, action) ->
                ActionLink(text) {
                    onNavigate()
                    action()
                }.apply {
                    alignmentX = Component.LEFT_ALIGNMENT
                    panel.add(this)
                }
            }
        }
        return panel
    }

    companion object {
        const val ID_VALUE = "BatisKitGitStatusWidget"
    }
}
