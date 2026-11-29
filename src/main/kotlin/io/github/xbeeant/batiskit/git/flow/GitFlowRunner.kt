package io.github.xbeeant.batiskit.git.flow

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import git4idea.commands.Git
import git4idea.commands.GitCommand
import git4idea.commands.GitLineHandler
import git4idea.repo.GitRepository
import io.github.xbeeant.batiskit.git.GitProjectData
import io.github.xbeeant.batiskit.git.ui.GitNotifications

/**
 * 顺序执行 [GitFlowPlanner] 生成的原生 git 命令。
 *
 * 所有命令都通过 git4idea 的 [GitLineHandler] 执行：使用 IDE 配置的 git 可执行文件、
 * 支持 SSH / HTTPS 认证与进度提示。任一步失败立即停止，剩余步骤不再执行，
 * 并提示用「中止合并」回到操作前的状态。
 *
 * 所有 git IO（包括开始前的 `git status --porcelain`）都在后台任务里执行；
 * 只有通知与刷新通过 `invokeLater` 回到 EDT。
 */
object GitFlowRunner {

    /**
     * @param requireClean 是否在开始前要求工作区干净。merge --abort 需要在冲突状态下执行，须关闭。
     */
    fun run(
        project: Project,
        repo: GitRepository,
        steps: List<GitFlowStep>,
        title: String,
        requireClean: Boolean = true,
        onSuccess: () -> Unit = {},
    ) {
        if (steps.isEmpty()) return

        ProgressManager.getInstance().run(object : Task.Backgroundable(project, title, true) {
            override fun run(indicator: ProgressIndicator) {
                if (requireClean && !ensureClean(project, repo)) return

                steps.forEachIndexed { index, step ->
                    if (indicator.isCanceled) return
                    indicator.fraction = index.toDouble() / steps.size
                    indicator.text = step.title

                    val handler = GitLineHandler(project, repo.root, step.command.toGitCommand())
                    if (step.parameters.isNotEmpty()) {
                        handler.addParameters(*step.parameters.toTypedArray())
                    }
                    val result = runCatching { Git.getInstance().runCommand(handler) }
                    val outcome = result.getOrNull()
                    when {
                        result.isFailure -> {
                            failInUI(project, step, result.exceptionOrNull()?.message ?: "命令执行失败")
                            return
                        }
                        outcome == null || !outcome.success() -> {
                            val detail = outcome?.errorOutputAsJoinedString?.ifBlank { outcome.outputAsJoinedString }
                                ?: "命令执行失败"
                            failInUI(project, step, detail)
                            return
                        }
                    }
                }
                indicator.fraction = 1.0
                ApplicationManager.getApplication().invokeLater {
                    GitProjectData.getInstance(project).refreshAsync()
                    repo.update()
                    onSuccess()
                }
            }
        })
    }

    /** 工作流类型到 git4idea 命令的穷举映射；没有字符串解析，也没有静默 null 分支 */
    private fun GitFlowCommand.toGitCommand(): GitCommand = when (this) {
        GitFlowCommand.FETCH -> GitCommand.FETCH
        GitFlowCommand.CHECKOUT -> GitCommand.CHECKOUT
        GitFlowCommand.PULL -> GitCommand.PULL
        GitFlowCommand.TAG -> GitCommand.TAG
        GitFlowCommand.PUSH -> GitCommand.PUSH
        GitFlowCommand.BRANCH -> GitCommand.BRANCH
        GitFlowCommand.MERGE -> GitCommand.MERGE
        GitFlowCommand.STATUS -> GitCommand.STATUS
    }

    /** 工作区有未提交改动时拒绝执行，避免 checkout / merge 覆盖用户修改 */
    private fun ensureClean(project: Project, repo: GitRepository): Boolean {
        val handler = GitLineHandler(project, repo.root, GitCommand.STATUS)
        handler.addParameters("--porcelain")
        val result = runCatching { Git.getInstance().runCommand(handler) }.getOrNull()
        return when {
            result == null || !result.success() -> {
                notifyInUI(project) { GitNotifications.error(project, "无法检查工作区状态，请先确认 git 配置正常") }
                false
            }
            result.outputAsJoinedString.isNotBlank() -> {
                notifyInUI(project) {
                    GitNotifications.warn(project, "工作区有未提交的改动，请先提交或 stash 后再执行工作流操作")
                }
                false
            }
            else -> true
        }
    }

    private fun failInUI(project: Project, step: GitFlowStep, detail: String) {
        val message = buildString {
            append(step.title).append(" 失败\n")
            append(step.display).append('\n')
            append(detail.take(800))
            if (detail.length > 800) append(" …")
            append("\n剩余步骤已停止；如处于合并冲突中，可执行「Git Flow → 中止合并」。")
        }
        notifyInUI(project) { GitNotifications.error(project, message) }
    }

    private fun notifyInUI(project: Project, block: () -> Unit) {
        ApplicationManager.getApplication().invokeLater(block)
    }
}
