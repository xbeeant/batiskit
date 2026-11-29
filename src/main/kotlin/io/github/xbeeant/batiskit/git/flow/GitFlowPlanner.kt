package io.github.xbeeant.batiskit.git.flow

/** 工作流支持的分支种类；[example] 是输入框里应展示的短名示例 */
enum class GitFlowKind(val displayName: String, val example: String) {
    FEATURE("功能分支", "login"),
    RELEASE("发布分支", "1.2"),
    HOTFIX("热修复分支", "1.2.1"),
}

/** 工作流允许使用的原生 git 子命令；类型本身即边界，拼错在编译期暴露 */
enum class GitFlowCommand(val subcommand: String) {
    FETCH("fetch"),
    CHECKOUT("checkout"),
    PULL("pull"),
    TAG("tag"),
    PUSH("push"),
    BRANCH("branch"),
    MERGE("merge"),
    STATUS("status"),
}

/**
 * 一条原生 git 命令。[parameters] 不含子命令；[args] 才包含完整的 argv（不含 `git` 本身）。
 * 执行器按 [command] 直接取 git4idea 的 [git4idea.commands.GitCommand]，不再二次解析字符串。
 */
data class GitFlowStep(
    val title: String,
    val command: GitFlowCommand,
    val parameters: List<String> = emptyList(),
) {
    val args: List<String> get() = listOf(command.subcommand) + parameters

    /** 只用于展示/确认弹窗；带空格的参数加引号，避免看起来像多个参数 */
    val display: String
        get() = "git " + args.joinToString(" ") { arg ->
            if (arg.contains(' ')) "\"${arg.replace('"', '\'')}\"" else arg
        }
}

/** 解析后的工作流分支 */
data class GitFlowBranch(val kind: GitFlowKind, val shortName: String, val fullName: String)

/**
 * Git Flow 风格工作流的命令计划生成器（纯逻辑，不调用 git、不依赖 IDE）。
 *
 * 只用 `checkout / merge / tag / branch / pull / push / fetch` 这些原生 git 子命令，
 * 不要求本机安装 git-flow。每个 plan 方法返回一串 [GitFlowStep]，由执行器顺序执行；
 * 这样既能完整展示将要执行的命令供用户确认，也能在无 IDE 容器的单测里断言命令序列。
 */
object GitFlowPlanner {

    /** 把用户输入整理成分支短名：去首尾空白、空白折叠成 `-` */
    fun normalizeName(raw: String): String =
        raw.trim().replace(Regex("\\s+"), "-")

    /** 校验分支短名，返回错误文案；合法返回 null */
    fun validateName(raw: String): String? {
        val name = normalizeName(raw)
        if (name.isEmpty()) return "分支名不能为空"
        if (name.startsWith("-")) return "分支名不能以 - 开头"
        if (name == "HEAD") return "HEAD 不是合法的分支名"
        if (name.contains("..") || name.contains("@{") || name.contains("//")) {
            return "分支名不能包含 ..、@{ 或 //"
        }
        if (name.startsWith("/") || name.endsWith("/") || name.endsWith(".") || name.endsWith(".lock")) {
            return "分支名不能以 / 开头/结尾，也不能以 . 或 .lock 结尾"
        }
        if (name.any { it.isISOControl() || it in "~^:?*[\\ " }) {
            return "分支名包含 git 不允许的字符（空格、~ ^ : ? * [ \\ 等）"
        }
        return null
    }

    /** 构造完整分支名，例如 `feature/login` */
    fun branchName(kind: GitFlowKind, raw: String, config: GitFlowConfig): String =
        config.prefixOf(kind) + normalizeName(raw)

    /**
     * 输入框提示：短名示例 + 将创建的完整分支名，避免用户把 `feature/login` 再填一遍
     * 或误以为 `1.2` 也适用于热修复。
     */
    fun branchPrompt(kind: GitFlowKind, config: GitFlowConfig): String {
        val base = baseBranchOf(kind, config)
        val full = config.prefixOf(kind) + kind.example
        return "${kind.displayName}短名（例如 ${kind.example}）：\n将基于 $base 创建 $full"
    }

    /** 判断分支属于哪一类工作流分支；主干分支与普通分支返回 null */
    fun parseBranch(branch: String, config: GitFlowConfig): GitFlowBranch? {
        val name = branch.trim()
        for (kind in GitFlowKind.entries) {
            val prefix = config.prefixOf(kind)
            if (name.startsWith(prefix) && name.length > prefix.length) {
                return GitFlowBranch(kind, name.removePrefix(prefix), name)
            }
        }
        return null
    }

    /** 主干分支（生产 / 集成）不允许直接 finish */
    fun isBaseBranch(branch: String, config: GitFlowConfig): Boolean =
        branch.trim() == config.productionBranch || branch.trim() == config.developBranch

    private fun baseBranchOf(kind: GitFlowKind, config: GitFlowConfig): String =
        if (kind == GitFlowKind.HOTFIX) config.productionBranch else config.developBranch

    /**
     * 初始化工作流：从生产分支创建集成分支（已存在则直接切过去），可选推送并设置上游。
     */
    fun planInit(config: GitFlowConfig, localBranches: Collection<String>): List<GitFlowStep> {
        val existing = localBranches.toSet()
        val production = config.productionBranch
        val develop = config.developBranch
        require(production in existing) { "生产分支 $production 不存在，请先创建并推送该分支" }
        require(production != develop) { "生产分支与集成分支不能相同" }

        val steps = mutableListOf<GitFlowStep>()
        if (config.remoteName.isNotEmpty()) {
            steps += GitFlowStep("拉取远程分支", GitFlowCommand.FETCH, listOf(config.remoteName))
        }
        steps += GitFlowStep("切换到生产分支 $production", GitFlowCommand.CHECKOUT, listOf(production))
        if (config.remoteName.isNotEmpty()) {
            steps += GitFlowStep("同步生产分支 $production", GitFlowCommand.PULL, listOf("--ff-only", config.remoteName, production))
        }
        if (develop in existing) {
            steps += GitFlowStep("切换到集成分支 $develop", GitFlowCommand.CHECKOUT, listOf(develop))
        } else {
            steps += GitFlowStep("从 $production 创建集成分支 $develop", GitFlowCommand.CHECKOUT, listOf("-b", develop, production))
        }
        if (config.pushOnFinish && config.remoteName.isNotEmpty()) {
            steps += GitFlowStep(
                "推送并设置上游 $develop",
                GitFlowCommand.PUSH,
                listOf("-u", config.remoteName, develop),
            )
        }
        return steps
    }

    /**
     * 开始一个工作流分支：feature / release 从集成分支切出，hotfix 从生产分支切出。
     */
    fun planStart(
        kind: GitFlowKind,
        rawName: String,
        config: GitFlowConfig,
        localBranches: Collection<String> = emptyList(),
    ): List<GitFlowStep> {
        validateName(rawName)?.let { throw IllegalArgumentException(it) }
        val branch = branchName(kind, rawName, config)
        require(branch !in localBranches.toSet()) { "分支 $branch 已存在" }
        val base = baseBranchOf(kind, config)
        require(branch != base) { "新分支不能与基础分支 $base 相同" }

        val steps = mutableListOf<GitFlowStep>()
        if (config.remoteName.isNotEmpty()) {
            steps += GitFlowStep("拉取远程分支", GitFlowCommand.FETCH, listOf(config.remoteName))
        }
        steps += GitFlowStep("切换到基础分支 $base", GitFlowCommand.CHECKOUT, listOf(base))
        if (config.remoteName.isNotEmpty()) {
            steps += GitFlowStep("同步基础分支 $base", GitFlowCommand.PULL, listOf("--ff-only", config.remoteName, base))
        }
        steps += GitFlowStep("从 $base 创建 ${kind.displayName} $branch", GitFlowCommand.CHECKOUT, listOf("-b", branch, base))
        return steps
    }

    /**
     * 完成当前工作流分支：
     * - feature → 合回集成分支；
     * - release / hotfix → 先合回生产分支并打 tag，再同步回集成分支；
     * - 可选推送主干与 tag、删除已合并的工作分支。
     */
    fun planFinish(currentBranch: String, config: GitFlowConfig): List<GitFlowStep> {
        val parsed = parseBranch(currentBranch, config)
            ?: throw IllegalArgumentException("当前分支 $currentBranch 不是 ${config.featureBranchPrefix} / ${config.releaseBranchPrefix} / ${config.hotfixBranchPrefix} 工作流分支")
        val branch = parsed.fullName
        val production = config.productionBranch
        val develop = config.developBranch
        require(production != develop) { "生产分支与集成分支不能相同" }

        val steps = mutableListOf<GitFlowStep>()
        val mergeArgs = { target: String ->
            buildList {
                if (config.noFastForward) add("--no-ff")
                add("-m")
                add("Merge branch '$branch' into $target")
                add(branch)
            }
        }
        val pullStep = { target: String ->
            if (config.remoteName.isNotEmpty()) {
                GitFlowStep("同步 $target", GitFlowCommand.PULL, listOf("--ff-only", config.remoteName, target))
            } else null
        }

        if (parsed.kind == GitFlowKind.FEATURE) {
            steps += GitFlowStep("切换到集成分支 $develop", GitFlowCommand.CHECKOUT, listOf(develop))
            pullStep(develop)?.let { steps += it }
            steps += GitFlowStep("合并 $branch 到 $develop", GitFlowCommand.MERGE, mergeArgs(develop))
            if (config.pushOnFinish && config.remoteName.isNotEmpty()) {
                steps += GitFlowStep("推送 $develop", GitFlowCommand.PUSH, listOf(config.remoteName, develop))
            }
        } else {
            val tag = config.versionTagPrefix + parsed.shortName
            steps += GitFlowStep("切换到生产分支 $production", GitFlowCommand.CHECKOUT, listOf(production))
            pullStep(production)?.let { steps += it }
            steps += GitFlowStep("合并 $branch 到 $production", GitFlowCommand.MERGE, mergeArgs(production))
            steps += GitFlowStep("打版本标签 $tag", GitFlowCommand.TAG, listOf("-a", tag, "-m", "Release $tag"))
            steps += GitFlowStep("切换到集成分支 $develop", GitFlowCommand.CHECKOUT, listOf(develop))
            pullStep(develop)?.let { steps += it }
            steps += GitFlowStep("把 $branch 同步回 $develop", GitFlowCommand.MERGE, mergeArgs(develop))
            if (config.pushOnFinish && config.remoteName.isNotEmpty()) {
                steps += GitFlowStep("推送 $production", GitFlowCommand.PUSH, listOf(config.remoteName, production))
                steps += GitFlowStep("推送 $develop", GitFlowCommand.PUSH, listOf(config.remoteName, develop))
                steps += GitFlowStep("推送标签 $tag", GitFlowCommand.PUSH, listOf(config.remoteName, tag))
            }
        }
        if (config.deleteOnFinish) {
            steps += GitFlowStep("删除已合并的 $branch", GitFlowCommand.BRANCH, listOf("-d", branch))
        }
        return steps
    }

    /** 合并冲突后回到合并前的状态 */
    fun planAbort(): List<GitFlowStep> =
        listOf(GitFlowStep("中止合并并恢复原分支", GitFlowCommand.MERGE, listOf("--abort")))
}
