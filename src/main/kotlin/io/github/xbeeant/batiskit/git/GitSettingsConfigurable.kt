package io.github.xbeeant.batiskit.git

import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.COLUMNS_LARGE
import com.intellij.ui.dsl.builder.COLUMNS_MEDIUM
import com.intellij.ui.dsl.builder.COLUMNS_TINY
import com.intellij.ui.dsl.builder.bindIntText
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.columns
import com.intellij.ui.dsl.builder.panel
import javax.swing.JComponent

/**
 * Settings → Tools → Batis Kit → Git Toolbox
 *
 * 用 Kotlin UI DSL v2 构建（与 IDEA 原生设置页同源）：group 分组、row 标签左对齐、
 * comment 弱化说明文字；控件通过 KMutableProperty0 直接绑定到设置 state，
 * isModified / apply / reset 委托给 DialogPanel，不手工维护 dirty 比较。
 */
class GitSettingsConfigurable : SearchableConfigurable {

    override fun getId(): String = "io.github.xbeeant.batiskit.git.settings"

    /**
     * 面板绑定到副本而不是应用级单例 state：直接绑定会让每次勾选即时写进全局配置，
     * Cancel / reset 无法回滚。apply 时才通过 [GitSettings.loadState] 就地提交。
     */
    private val editing: GitSettingsState = GitSettings.getInstance().state.copyOf()

    private var panel: DialogPanel? = null

    override fun getDisplayName(): String = "Git Toolbox"

    override fun createComponent(): JComponent = panel {
        group("编辑器") {
            row {
                checkBox("在行尾显示当前行 blame（作者 · 时间 · 摘要）")
                    .bindSelected(editing::inlineBlameEnabled)
            }
            row {
                checkBox("多行提交信息在下方换行展开显示")
                    .bindSelected(editing::blameWrapEnabled)
                    .comment("仅在上一项开启时生效")
            }
            row {
                comment(
                    "光标停在代码行上时，行尾以灰字显示该行最后的提交信息；issue 引用会高亮。" +
                        "默认不启用 blame；换行显示默认关闭——多行提交只显示首行摘要，超宽时省略号截断"
                )
            }
        }
        group("后台同步与提醒") {
            row {
                checkBox("定时 fetch 所有远程仓库")
                    .bindSelected(editing::autoFetchEnabled)
            }
            row("Fetch 间隔（分钟）") {
                textField()
                    .columns(COLUMNS_TINY)
                    .bindIntText(editing::autoFetchIntervalMinutes)
                    .comment("取值 1 ~ 1440")
            }
            row {
                checkBox("打开工程后立即 fetch 一次")
                    .bindSelected(editing::autoFetchOnStartup)
            }
            row("Fetch 排除项") {
                textField()
                    .columns(COLUMNS_LARGE)
                    .bindText(editing::autoFetchExclusions)
            }
            row {
                comment("逗号分隔：仓库绝对路径（整仓跳过）或 remote 名（只跳过该 remote）")
            }
            row {
                checkBox("本地分支落后远程（behind）时通知")
                    .bindSelected(editing::behindTrackerEnabled)
            }
            row {
                checkBox("关闭工程时提醒未提交 / 待推送内容")
                    .bindSelected(editing::pendingCheckEnabled)
            }
        }
        group("分支清理") {
            row("基础分支") {
                textField()
                    .columns(COLUMNS_MEDIUM)
                    .bindText(editing::branchCleanupBase)
                    .comment("留空自动取 main / master / 当前分支")
            }
            row("排除 glob") {
                textField()
                    .columns(COLUMNS_LARGE)
                    .bindText(editing::branchCleanupExcludes)
            }
            row("陈旧判定（天）") {
                textField()
                    .columns(COLUMNS_TINY)
                    .bindIntText(editing::branchStaleDays)
                    .comment("未合并分支超过该天数没有提交，视为陈旧，可被清理")
            }
        }
        group("提交信息") {
            row {
                checkBox("提交前校验提交信息")
                    .bindSelected(editing::commitMessageCheckEnabled)
            }
            row("必须匹配正则") {
                textField()
                    .columns(COLUMNS_LARGE)
                    .bindText(editing::commitMessageRegex)
                    .comment("留空不校验，例如 ^(feat|fix|docs|refactor|test|chore)(\\(.+\\))?: .+")
            }
            row {
                checkBox("必须包含 issue 引用（Issue Navigation）")
                    .bindSelected(editing::commitMessageRequireIssue)
            }
        }
        group("Git Flow 风格工作流") {
            row("生产分支") {
                textField()
                    .columns(COLUMNS_MEDIUM)
                    .bindText(editing::flowProductionBranch)
            }
            row("集成分支") {
                textField()
                    .columns(COLUMNS_MEDIUM)
                    .bindText(editing::flowDevelopBranch)
            }
            row("分支前缀") {
                textField().columns(COLUMNS_TINY).bindText(editing::flowFeaturePrefix)
                textField().columns(COLUMNS_TINY).bindText(editing::flowReleasePrefix)
                textField().columns(COLUMNS_TINY).bindText(editing::flowHotfixPrefix)
            }
            row {
                comment("依次为 feature / release / hotfix，留空恢复默认前缀")
            }
            row("标签前缀 / 远程") {
                textField().columns(COLUMNS_TINY).bindText(editing::flowTagPrefix)
                textField().columns(COLUMNS_MEDIUM).bindText(editing::flowRemote)
            }
            row {
                checkBox("完成后推送主干与标签").bindSelected(editing::flowPushOnFinish)
                checkBox("完成后删除工作分支").bindSelected(editing::flowDeleteOnFinish)
            }
            row {
                checkBox("合并时保留分支拓扑（--no-ff）").bindSelected(editing::flowNoFastForward)
            }
            row {
                comment(
                    "工作流动作只调用原生 git 命令（checkout / merge / tag / push 等），不依赖 git-flow。" +
                        "远程名为空时不会执行 fetch / pull / push。"
                )
            }
        }
        group("远程仓库链接") {
            row("自定义模板") {
                textField()
                    .columns(COLUMNS_LARGE)
                    .bindText(editing::remoteLinkTemplate)
            }
            row {
                comment(
                    "留空时按 GitHub / GitLab / Gitee / Bitbucket / Azure DevOps 自动识别；" +
                        "配置后对所有仓库生效。占位符：{remoteUrl} {path} {line} {branch} {sha}，" +
                        "例如 https://git.example.com/{path}#L{line}"
                )
            }
        }
    }.also {
        panel = it
        it.reset()
    }

    // DialogPanel 比较的是组件里的实时值与上次 apply/reset 的基线：
    // bindText/bindSelected 只在 apply() 时写回 editing，直接比较副本会漏掉尚未应用的输入。
    override fun isModified(): Boolean = panel?.isModified() ?: false

    override fun apply() {
        panel?.apply()
        GitSettings.getInstance().loadState(editing)
    }

    override fun reset() {
        editing.copyFrom(GitSettings.getInstance().state)
        panel?.reset()
    }
}
