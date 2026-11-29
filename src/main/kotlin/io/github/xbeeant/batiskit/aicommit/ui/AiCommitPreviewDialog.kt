package io.github.xbeeant.batiskit.aicommit.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import io.github.xbeeant.batiskit.aicommit.AiCommitResult
import io.github.xbeeant.batiskit.ui.UiTokens
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.JComponent
import javax.swing.JPanel

/** 生成结果的预览 / 编辑弹窗：用户可直接改 message 再回填到提交框 */
class AiCommitPreviewDialog(
    project: Project?,
    private val result: AiCommitResult,
) : DialogWrapper(project) {

    private val area = JBTextArea(result.cleanMessage, 5, 60).apply {
        lineWrap = true
        wrapStyleWord = true
        font = UiTokens.fontBase()
        border = JBUI.Borders.empty(6)
    }

    init {
        title = "AI 生成提交信息"
        setOKButtonText("使用此信息")
        init()
    }

    override fun createCenterPanel(): JComponent = JPanel(BorderLayout(JBUI.scale(8), JBUI.scale(8))).apply {
        border = JBUI.Borders.empty(8)
        add(
            JBLabel("分析 ${result.files} 个文件 · ${result.calls} 次调用 · ${result.rounds} 轮归并"),
            BorderLayout.NORTH
        )
        add(JBScrollPane(area), BorderLayout.CENTER)
        preferredSize = Dimension(JBUI.scale(620), JBUI.scale(320))
    }

    /** 用户编辑后的 message */
    fun message(): String = area.text.trim()
}
