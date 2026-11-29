package io.github.xbeeant.batiskit.git.commit

import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vcs.CheckinProjectPanel
import com.intellij.openapi.vcs.changes.CommitContext
import com.intellij.openapi.vcs.checkin.CheckinHandler
import com.intellij.openapi.vcs.checkin.CheckinHandlerFactory
import io.github.xbeeant.batiskit.git.GitRepos
import io.github.xbeeant.batiskit.git.GitSettings
import io.github.xbeeant.batiskit.git.issue.IssueLinks
import io.github.xbeeant.batiskit.support.SafeRegex

/**
 * 提交信息校验（GitToolBox 的 Commit message validation）：
 * - 必须匹配配置的正则；
 * - 必须包含 issue 引用（按 IDE Issue Navigation 配置识别）。
 *
 * 不满足时弹确认框，用户可以选择「仍然提交」。
 */
class CommitMessageCheckinHandlerFactory : CheckinHandlerFactory() {

    override fun createHandler(panel: CheckinProjectPanel, commitContext: CommitContext): CheckinHandler {
        // 只对 Git 工程生效（SVN 等其它 VCS 的提交信息规则不归本插件管）
        if (GitRepos.all(panel.project).isEmpty()) {
            return CheckinHandler.DUMMY
        }
        return object : CheckinHandler() {

            override fun beforeCheckin(): ReturnResult {
                val state = GitSettings.getInstance().state
                if (!state.commitMessageCheckEnabled) {
                    return ReturnResult.COMMIT
                }
                val message = panel.commitMessage
                val issueKeys = if (state.commitMessageRequireIssue) {
                    IssueLinks.findIn(panel.project, message).map { it.key }
                } else {
                    emptyList()
                }
            // 用户配置的正则在 EDT 上跑，必须限时；含灾难性回溯时宁可放行也不能冻住 IDE
            val problem = CommitMessageRules.checkWithTimeout(
                message = message,
                regex = state.commitMessageRegex,
                requireIssue = state.commitMessageRequireIssue,
                issueKeys = issueKeys
            ) ?: return ReturnResult.COMMIT

                val choice = Messages.showYesNoDialog(
                    panel.project,
                    "$problem\n\n仍然提交？",
                    "提交信息校验",
                    "仍然提交",
                    "返回修改",
                    Messages.getWarningIcon()
                )
                return if (choice == Messages.YES) {
                    ReturnResult.COMMIT
                } else {
                    ReturnResult.CANCEL
                }
            }
        }
    }
}

/** 校验规则（纯函数，便于单测） */
object CommitMessageRules {

    /** 提交信息最长 4000 字符：日志里的整段粘贴不该让正则校验变成拒绝服务 */
    private const val MAX_MESSAGE_LENGTH = 4000

    /** 正则匹配最多占用 200ms；超时后放行并给出提示，不阻塞 EDT */
    private const val MATCH_TIMEOUT_MS = 200L

    /** 返回第一条不满足的提示；全部通过返回 null */
    fun check(message: String, regex: String, requireIssue: Boolean, issueKeys: List<String>): String? {
        val trimmed = regex.trim()
        if (trimmed.isNotEmpty()) {
            val pattern = SafeRegex.compile(trimmed).getOrNull()
                ?: return "提交信息校验正则无效或过于复杂：$trimmed"
            if (!pattern.containsMatchIn(message)) {
                return "提交信息必须匹配正则：$trimmed"
            }
        }
        if (requireIssue && issueKeys.isEmpty()) {
            return "提交信息必须包含 issue 引用（规则来自 Settings / Version Control / Issue Navigation）"
        }
        return null
    }

    /**
     * 供 EDT 调用：先截断超长输入，再在独立线程里限时匹配。
     *
     * Java/Kotlin 的 `Regex` 不能中断回溯中的线程，所以超时后不能强行取消那个线程；
     * 这里用 daemon 线程 + 短暂等待，让最坏情况只是后台多耗一会儿 CPU，而不是卡死 IDE。
     */
    fun checkWithTimeout(
        message: String,
        regex: String,
        requireIssue: Boolean,
        issueKeys: List<String>
    ): String? {
        val subject = if (message.length > MAX_MESSAGE_LENGTH) message.take(MAX_MESSAGE_LENGTH) else message
        val trimmed = regex.trim()
        val regexProblem = if (trimmed.isEmpty()) {
            null
        } else {
            val pattern = SafeRegex.compile(trimmed).getOrNull()
                ?: return "提交信息校验正则无效或过于复杂：$trimmed"
            val matched = java.util.concurrent.CompletableFuture<Boolean>()
            val worker = Thread {
                try {
                    matched.complete(pattern.containsMatchIn(subject))
                } catch (_: Throwable) {
                    matched.complete(true)
                }
            }.apply { isDaemon = true }
            worker.start()
            val ok = try {
                matched.get(MATCH_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (_: java.util.concurrent.TimeoutException) {
                return "提交信息校验正则超时（可能存在灾难性回溯），请简化设置里的正则"
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return null
            } catch (_: java.util.concurrent.ExecutionException) {
                true
            }
            if (ok) null else "提交信息必须匹配正则：$trimmed"
        }
        if (regexProblem != null) return regexProblem
        if (requireIssue && issueKeys.isEmpty()) {
            return "提交信息必须包含 issue 引用（规则来自 Settings / Version Control / Issue Navigation）"
        }
        return null
    }
}
