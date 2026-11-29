package io.github.xbeeant.batiskit.git.flow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Git Flow 风格工作流的命令计划测试（纯逻辑，不调用 git / IDE） */
class GitFlowPlannerTest {

    private val config = GitFlowConfig()

    /**
     * 断言真实送给 git4idea 的参数，而不是给弹窗看的 [GitFlowStep.display]。
     * 展示文案会把带空格的参数加引号、把 `"` 换成 `'`，拿它当真值会漏掉参数顺序和转义错误。
     * 按 List<List<String>> 逐参数断言，合并信息里的空格也不会被当成参数分隔。
     */
    private fun commands(steps: List<GitFlowStep>): List<List<String>> = steps.map { it.args }

    private fun cmd(vararg parts: String): List<String> = parts.toList()

    @Test
    fun `确认文案明确展示目标仓库路径与命令`() {
        val steps = listOf(GitFlowStep("拉取", GitFlowCommand.FETCH, listOf("origin")))

        val text = gitFlowConfirmation(steps, "/work/repo-a")

        assertTrue(text.startsWith("目标仓库：/work/repo-a"))
        assertTrue(text.contains("git fetch origin"))
    }

    @Test
    fun `分支提示按类型给出正确示例与完整分支名`() {
        assertTrue(GitFlowPlanner.branchPrompt(GitFlowKind.FEATURE, config).contains("例如 login"))
        assertTrue(GitFlowPlanner.branchPrompt(GitFlowKind.FEATURE, config).contains("feature/login"))
        assertTrue(GitFlowPlanner.branchPrompt(GitFlowKind.RELEASE, config).contains("例如 1.2"))
        assertTrue(GitFlowPlanner.branchPrompt(GitFlowKind.RELEASE, config).contains("release/1.2"))
        assertTrue(GitFlowPlanner.branchPrompt(GitFlowKind.HOTFIX, config).contains("例如 1.2.1"))
        assertTrue(GitFlowPlanner.branchPrompt(GitFlowKind.HOTFIX, config).contains("hotfix/1.2.1"))
        assertTrue(GitFlowPlanner.branchPrompt(GitFlowKind.HOTFIX, config).contains(config.productionBranch))
    }

    @Test
    fun `仓库选择决策覆盖单仓库 文件命中和多仓库询问`() {
        assertEquals(0, chooseRepoIndex(1, null))
        assertEquals(2, chooseRepoIndex(3, 2))
        assertNull(chooseRepoIndex(3, null))
        assertNull(chooseRepoIndex(0, null))
        assertNull(chooseRepoIndex(3, 5))
    }

    // ------------------------------------------------------------------ 分支名

    @Test
    fun `分支名整理空白并折叠为连字符`() {
        assertEquals("login-page", GitFlowPlanner.normalizeName("  login  page  "))
        assertEquals("v1.2", GitFlowPlanner.normalizeName(" v1.2 "))
    }

    @Test
    fun `合法分支名通过校验`() {
        assertNull(GitFlowPlanner.validateName("login"))
        assertNull(GitFlowPlanner.validateName("user/login"))
        assertNull(GitFlowPlanner.validateName("v1.2.0"))
    }

    @Test
    fun `空白与 git 非法字符被拒绝`() {
        assertTrue(GitFlowPlanner.validateName("  ")!!.contains("不能为空"))
        assertTrue(GitFlowPlanner.validateName("../evil")!!.contains(".."))
        assertTrue(GitFlowPlanner.validateName("a@{b")!!.contains("@{"))
        assertTrue(GitFlowPlanner.validateName("a~b")!!.contains("不允许"))
        assertTrue(GitFlowPlanner.validateName("a:b")!!.contains("不允许"))
        assertTrue(GitFlowPlanner.validateName("bad.lock")!!.contains(".lock"))
        assertTrue(GitFlowPlanner.validateName("-x")!!.contains("以 - 开头"))
        assertTrue(GitFlowPlanner.validateName("HEAD")!!.contains("HEAD"))
    }

    @Test
    fun `前缀自动补斜杠并用于完整分支名`() {
        val custom = config.copy(featurePrefix = "feat")
        assertEquals("feat/", custom.featureBranchPrefix)
        assertEquals("feat/login", GitFlowPlanner.branchName(GitFlowKind.FEATURE, "login", custom))
        assertEquals("feature/user/login", GitFlowPlanner.branchName(GitFlowKind.FEATURE, "user/login", config))
    }

    @Test
    fun `按前缀识别分支类型且主干不参与识别`() {
        assertEquals(GitFlowKind.FEATURE, GitFlowPlanner.parseBranch("feature/login", config)!!.kind)
        assertEquals("login", GitFlowPlanner.parseBranch("feature/login", config)!!.shortName)
        assertEquals(GitFlowKind.RELEASE, GitFlowPlanner.parseBranch("release/1.2", config)!!.kind)
        assertEquals(GitFlowKind.HOTFIX, GitFlowPlanner.parseBranch("hotfix/urgent", config)!!.kind)
        assertNull(GitFlowPlanner.parseBranch("main", config))
        assertNull(GitFlowPlanner.parseBranch("develop", config))
        assertTrue(GitFlowPlanner.isBaseBranch("main", config))
        assertTrue(GitFlowPlanner.isBaseBranch("develop", config))
    }

    // ------------------------------------------------------------------ init

    @Test
    fun `初始化从生产分支创建集成分支并推送上游`() {
        assertEquals(
            listOf(
                cmd("fetch", "origin"),
                cmd("checkout", "main"),
                cmd("pull", "--ff-only", "origin", "main"),
                cmd("checkout", "-b", "develop", "main"),
                cmd("push", "-u", "origin", "develop"),
            ),
            commands(GitFlowPlanner.planInit(config, listOf("main")))
        )
    }

    @Test
    fun `集成分支已存在时只切换不重建`() {
        val cmds = commands(GitFlowPlanner.planInit(config, listOf("main", "develop")))
        assertTrue(cmds.contains(cmd("checkout", "develop")))
        assertTrue(cmds.none { it == cmd("checkout", "-b", "develop", "main") })
    }

    @Test(expected = IllegalArgumentException::class)
    fun `生产分支不存在时不允许初始化`() {
        GitFlowPlanner.planInit(config, listOf("master"))
    }

    // ------------------------------------------------------------------ start

    @Test
    fun `功能分支与发布分支从集成分支切出`() {
        assertEquals(
            listOf(
                cmd("fetch", "origin"),
                cmd("checkout", "develop"),
                cmd("pull", "--ff-only", "origin", "develop"),
                cmd("checkout", "-b", "feature/login", "develop"),
            ),
            commands(GitFlowPlanner.planStart(GitFlowKind.FEATURE, "login", config))
        )
        assertTrue(
            commands(GitFlowPlanner.planStart(GitFlowKind.RELEASE, "1.2", config))
                .contains(cmd("checkout", "-b", "release/1.2", "develop"))
        )
    }

    @Test
    fun `热修复分支从生产分支切出`() {
        val cmds = commands(GitFlowPlanner.planStart(GitFlowKind.HOTFIX, "npe", config))
        assertTrue(cmds.contains(cmd("checkout", "main")))
        assertTrue(cmds.contains(cmd("checkout", "-b", "hotfix/npe", "main")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `重名分支不允许创建`() {
        GitFlowPlanner.planStart(GitFlowKind.FEATURE, "login", config, listOf("feature/login"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `非法分支名不允许创建`() {
        GitFlowPlanner.planStart(GitFlowKind.FEATURE, "a..b", config)
    }

    // ------------------------------------------------------------------ finish

    @Test
    fun `完成功能分支只合回集成分支`() {
        assertEquals(
            listOf(
                cmd("checkout", "develop"),
                cmd("pull", "--ff-only", "origin", "develop"),
                cmd("merge", "--no-ff", "-m", "Merge branch 'feature/login' into develop", "feature/login"),
                cmd("push", "origin", "develop"),
                cmd("branch", "-d", "feature/login"),
            ),
            commands(GitFlowPlanner.planFinish("feature/login", config))
        )
    }

    @Test
    fun `完成发布分支先合生产打标签再同步集成`() {
        val cmds = commands(GitFlowPlanner.planFinish("release/1.2", config))
        assertEquals(
            listOf(
                cmd("checkout", "main"),
                cmd("pull", "--ff-only", "origin", "main"),
                cmd("merge", "--no-ff", "-m", "Merge branch 'release/1.2' into main", "release/1.2"),
                cmd("tag", "-a", "v1.2", "-m", "Release v1.2"),
                cmd("checkout", "develop"),
                cmd("pull", "--ff-only", "origin", "develop"),
                cmd("merge", "--no-ff", "-m", "Merge branch 'release/1.2' into develop", "release/1.2"),
                cmd("push", "origin", "main"),
                cmd("push", "origin", "develop"),
                cmd("push", "origin", "v1.2"),
                cmd("branch", "-d", "release/1.2"),
            ),
            cmds
        )
    }

    @Test
    fun `热修复与发布流程一致但分支来源不同`() {
        val cmds = commands(GitFlowPlanner.planFinish("hotfix/npe", config))
        assertTrue(cmds.contains(cmd("tag", "-a", "vnpe", "-m", "Release vnpe")))
        assertTrue(cmds.contains(cmd("push", "origin", "main")))
        assertTrue(cmds.contains(cmd("branch", "-d", "hotfix/npe")))
    }

    @Test
    fun `关闭推送与快进合并时命令随之变化`() {
        val custom = config.copy(pushOnFinish = false, deleteOnFinish = false, noFastForward = false, remote = "")
        assertEquals(
            listOf(
                cmd("checkout", "develop"),
                cmd("merge", "-m", "Merge branch 'feature/x' into develop", "feature/x"),
            ),
            commands(GitFlowPlanner.planFinish("feature/x", custom))
        )
    }

    @Test
    fun `自定义前缀与标签前缀生效`() {
        val custom = config.copy(featurePrefix = "feat", releasePrefix = "r", tagPrefix = "rel-")
        val cmds = commands(GitFlowPlanner.planFinish("r/2.0", custom))
        assertTrue(cmds.contains(cmd("tag", "-a", "rel-2.0", "-m", "Release rel-2.0")))
        assertEquals("feat/a", GitFlowPlanner.branchName(GitFlowKind.FEATURE, "a", custom))
    }

    @Test
    fun `非工作流分支不能完成`() {
        try {
            GitFlowPlanner.planFinish("random-branch", config)
            fail("普通分支应被拒绝")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("不是"))
        }
    }

    @Test
    fun `中止操作恢复为原生 merge abort`() {
        assertEquals(listOf(cmd("merge", "--abort")), commands(GitFlowPlanner.planAbort()))
    }
}
