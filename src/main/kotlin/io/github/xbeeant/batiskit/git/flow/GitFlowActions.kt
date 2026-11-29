package io.github.xbeeant.batiskit.git.flow

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.VirtualFile
import git4idea.repo.GitRepository
import io.github.xbeeant.batiskit.git.GitRepos
import io.github.xbeeant.batiskit.git.ui.GitNotifications

/** 确认文案单独可测：多仓库时必须让用户看清命令会打到哪个仓库 */
internal fun gitFlowConfirmation(steps: List<GitFlowStep>, repoPath: String): String = buildString {
    append("目标仓库：").append(repoPath).append("\n\n")
    append("将依次执行以下原生 git 命令：\n\n")
    steps.forEach { append(it.display).append('\n') }
    append("\n执行前会检查工作区是否干净；失败会立即停止。")
}

/**
 * 纯仓库选择决策：文件命中优先，单仓库可直接确定，多仓库且无文件上下文返回 null 表示必须询问。
 * 把决策与弹窗副作用分离，便于回归测试防止「静默打第一个仓库」复活。
 */
internal fun chooseRepoIndex(repoCount: Int, fileRepoIndex: Int?): Int? {
    if (repoCount <= 0) return null
    if (fileRepoIndex != null && fileRepoIndex in 0 until repoCount) return fileRepoIndex
    if (repoCount == 1) return 0
    return null
}

/** 所有 Git Flow 动作共用的仓库定位、计划确认与执行入口 */
private object GitFlowUI {

    fun available(event: AnActionEvent): Boolean =
        event.project != null && GitRepos.all(event.project!!).isNotEmpty()

    fun repoOf(event: AnActionEvent): GitRepository? {
        val project = event.project ?: return null
        return resolveRepo(project, event.getData(CommonDataKeys.VIRTUAL_FILE))
    }

    /** 无文件上下文且存在多个仓库时，必须显式选择，不能默认打第一个仓库 */
    fun resolveRepo(project: Project, file: VirtualFile?): GitRepository? {
        val repos = GitRepos.all(project)
        if (repos.isEmpty()) {
            GitNotifications.warn(project, "当前工程没有 Git 仓库")
            return null
        }

        val fileIndex = file?.let { current ->
            val matched = GitRepos.forFile(project, current)
            repos.indexOfFirst { it.root.path == matched?.root?.path }.takeIf { it >= 0 }
        }
        val index = chooseRepoIndex(repos.size, fileIndex) ?: askRepoIndex(project, repos)
        return index?.let { repos[it] }
    }

    private fun askRepoIndex(project: Project, repos: List<GitRepository>): Int? {
        val labels = repos.map { "${it.root.name} — ${it.root.path}" }.toTypedArray()
        val index = Messages.showDialog(
            project,
            "工程包含多个 Git 仓库，请选择 Git Flow 的目标仓库：",
            "Git Flow",
            labels,
            0,
            Messages.getQuestionIcon(),
        )
        return index.takeIf { it in repos.indices }
    }

    fun plan(
        project: Project,
        repo: GitRepository,
        title: String,
        requireClean: Boolean = true,
        block: () -> List<GitFlowStep>,
    ) {
        val steps = try {
            block()
        } catch (e: IllegalArgumentException) {
            GitNotifications.warn(project, e.message ?: "工作流参数不合法")
            return
        }
        if (messagesYes(project, gitFlowConfirmation(steps, repo.root.path), title)) {
            GitFlowRunner.run(project, repo, steps, title, requireClean = requireClean)
        }
    }

    private fun messagesYes(project: Project, text: String, title: String): Boolean =
        Messages.showYesNoDialog(project, text, title, Messages.getQuestionIcon()) == Messages.YES
}

/**
 * Git Flow 的执行入口，与具体 UI 载体解耦。
 *
 * 菜单 action 会优先按当前编辑器文件定位仓库；状态栏 Git Toolbox 快捷菜单没有文件上下文，
 * 直接调用这里按工程解析仓库的重载。
 */
object GitFlowCommands {

    fun init(project: Project) {
        val repo = repoOrWarn(project) ?: return
        init(project, repo)
    }

    fun init(project: Project, repo: GitRepository) {
        val config = GitFlowSettings.config()
        GitFlowUI.plan(project, repo, "初始化 Git Flow 工作流") {
            GitFlowPlanner.planInit(config, GitRepos.localBranchNames(repo))
        }
    }

    /** 直接开始指定类型：菜单里三种分支各自一个动作，不再先选类型再选开始 */
    fun start(project: Project, kind: GitFlowKind) {
        val repo = repoOrWarn(project) ?: return
        start(project, repo, kind)
    }

    fun start(project: Project, repo: GitRepository, kind: GitFlowKind) {
        val config = GitFlowSettings.config()
        val raw = Messages.showInputDialog(
            project,
            GitFlowPlanner.branchPrompt(kind, config),
            "开始${kind.displayName}",
            Messages.getQuestionIcon(),
        )?.trim()?.removePrefix(config.prefixOf(kind)) ?: return
        askName(project, repo, kind, raw, config)
    }

    fun finish(project: Project) {
        val repo = repoOrWarn(project) ?: return
        finish(project, repo)
    }

    fun finish(project: Project, repo: GitRepository) {
        val config = GitFlowSettings.config()
        val branch = repo.currentBranch?.name
        if (branch == null) {
            GitNotifications.warn(project, "当前处于 detached HEAD，请先切换到工作流分支")
            return
        }
        GitFlowUI.plan(project, repo, "完成工作流分支 $branch") {
            GitFlowPlanner.planFinish(branch, config)
        }
    }

    fun abort(project: Project) {
        val repo = repoOrWarn(project) ?: return
        abort(project, repo)
    }

    fun abort(project: Project, repo: GitRepository) {
        GitFlowUI.plan(project, repo, "中止 Git Flow 合并", requireClean = false) {
            GitFlowPlanner.planAbort()
        }
    }

    private fun askName(project: Project, repo: GitRepository, kind: GitFlowKind, raw: String, config: GitFlowConfig) {
        GitFlowPlanner.validateName(raw)?.let {
            GitNotifications.warn(project, it)
            return
        }
        GitFlowUI.plan(project, repo, "开始${kind.displayName}") {
            GitFlowPlanner.planStart(kind, raw, config, GitRepos.localBranchNames(repo))
        }
    }

    private fun repoOrWarn(project: Project): GitRepository? = GitFlowUI.resolveRepo(project, null)
}

/** 初始化：从生产分支创建 / 切换到集成分支 */
class GitFlowInitAction : AnAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = GitFlowUI.available(e)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val repo = GitFlowUI.repoOf(e) ?: return
        GitFlowCommands.init(project, repo)
    }
}

/** 开始工作流分支的共用骨架：三个具体动作各带一个类型，不再二次选择 */
abstract class GitFlowStartBaseAction(private val kind: GitFlowKind) : AnAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = GitFlowUI.available(e)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val repo = GitFlowUI.repoOf(e) ?: return
        GitFlowCommands.start(project, repo, kind)
    }
}

class GitFlowStartFeatureAction : GitFlowStartBaseAction(GitFlowKind.FEATURE)
class GitFlowStartReleaseAction : GitFlowStartBaseAction(GitFlowKind.RELEASE)
class GitFlowStartHotfixAction : GitFlowStartBaseAction(GitFlowKind.HOTFIX)

/** 完成：按当前分支类型自动生成合并 / 打标签 / 推送 / 删除命令 */
class GitFlowFinishAction : AnAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = GitFlowUI.available(e)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val repo = GitFlowUI.repoOf(e) ?: return
        GitFlowCommands.finish(project, repo)
    }
}

/** 中止：合并出现冲突时回到操作前状态 */
class GitFlowAbortAction : AnAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = GitFlowUI.available(e)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val repo = GitFlowUI.repoOf(e) ?: return
        GitFlowCommands.abort(project, repo)
    }
}
