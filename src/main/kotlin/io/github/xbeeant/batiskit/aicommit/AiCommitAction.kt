package io.github.xbeeant.batiskit.aicommit

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.CommitMessageI
import com.intellij.openapi.vcs.FilePath
import com.intellij.openapi.vcs.VcsDataKeys
import com.intellij.openapi.vcs.changes.Change
import io.github.xbeeant.batiskit.aicommit.ui.AiCommitPreviewDialog
import io.github.xbeeant.batiskit.git.ui.GitNotifications

/**
 * 提交工具栏里的「AI 生成提交信息」按钮。
 *
 * 注册在 `Vcs.MessageActionGroup`（系统「显示提交消息历史」按钮所在组）并放在首位，
 * 从 `VcsDataKeys.COMMIT_WORKFLOW_UI` 读取真正勾选的变更与未跟踪文件，从
 * `VcsDataKeys.COMMIT_MESSAGE_CONTROL` 回填生成的 message。
 *
 * 生成逻辑在 [AiCommitRunner] 中，Action 只负责取上下文和可见性，便于以后换入口而不重复代码。
 */
class AiCommitAction : AnAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val hasCommitUi = e.getData(VcsDataKeys.COMMIT_WORKFLOW_UI) != null &&
            e.getData(VcsDataKeys.COMMIT_MESSAGE_CONTROL) != null
        e.presentation.isEnabledAndVisible = e.project != null && hasCommitUi &&
            AiCommitSettings.getInstance().state.enabled
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val workflow = e.getData(VcsDataKeys.COMMIT_WORKFLOW_UI) ?: return
        val commitMessage = e.getData(VcsDataKeys.COMMIT_MESSAGE_CONTROL) ?: return
        AiCommitRunner.generate(
            project = project,
            changes = workflow.getIncludedChanges(),
            unversionedFiles = workflow.getIncludedUnversionedFiles(),
            commitMessage = commitMessage,
        )
    }
}

/** AI Commit 的 IDE 层编排：校验配置 → 后台生成 → EDT 预览回填。 */
internal object AiCommitRunner {

    fun generate(
        project: Project,
        changes: Collection<Change>,
        unversionedFiles: Collection<FilePath>,
        commitMessage: CommitMessageI,
    ) {
        val settings = AiCommitSettings.getInstance()
        if (!settings.state.enabled) {
            GitNotifications.warn(project, "AI 提交信息生成已在设置里关闭")
            return
        }
        val pairs = settings.providerWithKey(settings.state.activeProviderId)
        if (pairs == null) {
            GitNotifications.warn(project, "没有启用中的 AI provider，请到 Settings → Batis Kit → AI Commit 配置")
            return
        }
        val (provider, apiKey) = pairs
        if (apiKey.isBlank()) {
            GitNotifications.warn(project, "provider ${provider.name} 还没有配置 API Key")
            return
        }
        if (changes.isEmpty() && unversionedFiles.isEmpty()) {
            GitNotifications.warn(project, "没有选中任何变更")
            return
        }

        val extra = settings.state.extraInstruction
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, "AI 生成提交信息", true) {
            override fun run(indicator: ProgressIndicator) {
                indicator.isIndeterminate = false
                val diffs = CommitDiffCollector.collect(changes, unversionedFiles, indicator)
                if (diffs.isEmpty()) throw IllegalStateException("选中的变更没有可读取的文本 diff")
                val generator = AiCommitGenerator(
                    state = settings.state.copyOf(),
                    provider = provider,
                    apiKey = apiKey,
                    transport = OpenAiTransport,
                )
                val result = generator.generate(
                    diffs,
                    extraInstruction = extra,
                    onProgress = { progress ->
                        indicator.text = progress.stage
                        indicator.fraction = if (progress.total > 0) {
                            progress.done.toDouble() / (progress.total + 1)
                        } else {
                            indicator.fraction
                        }
                    },
                    shouldStop = { indicator.isCanceled },
                )
                ApplicationManager.getApplication().invokeLater {
                    val dialog = AiCommitPreviewDialog(project, result)
                    if (dialog.showAndGet()) commitMessage.setCommitMessage(dialog.message())
                }
            }

            override fun onThrowable(error: Throwable) {
                if (error is AiCommitGenerator.Cancelled) return
                val message = error.message ?: error.javaClass.simpleName
                ApplicationManager.getApplication().invokeLater {
                    GitNotifications.error(project, "AI 生成提交信息失败：$message")
                }
            }
        })
    }
}
