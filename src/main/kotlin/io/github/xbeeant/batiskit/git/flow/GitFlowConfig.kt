package io.github.xbeeant.batiskit.git.flow

/**
 * Git Flow 风格工作流的参数（纯数据，不依赖 IDE / git4idea）。
 *
 * 默认值遵循常见约定：main 为生产分支、develop 为集成分支，
 * feature / release / hotfix 三类分支各带前缀。所有字段都可以在
 * Settings → Tools → Batis Kit → Git Toolbox 中修改。
 */
data class GitFlowConfig(
    val production: String = "main",
    val develop: String = "develop",
    val featurePrefix: String = "feature/",
    val releasePrefix: String = "release/",
    val hotfixPrefix: String = "hotfix/",
    val tagPrefix: String = "v",
    val remote: String = "origin",
    val pushOnFinish: Boolean = true,
    val deleteOnFinish: Boolean = true,
    val noFastForward: Boolean = true,
) {

    /** 生产分支：留空时按约定依次尝试 main / master */
    val productionBranch: String get() = production.trim().ifBlank { "main" }

    /** 集成分支：留空时按约定依次尝试 develop / dev */
    val developBranch: String get() = develop.trim().ifBlank { "develop" }

    /** 远程名：留空表示不产生任何 fetch / pull / push 命令 */
    val remoteName: String get() = remote.trim()

    val featureBranchPrefix: String get() = normalizePrefix(featurePrefix, "feature/")

    val releaseBranchPrefix: String get() = normalizePrefix(releasePrefix, "release/")

    val hotfixBranchPrefix: String get() = normalizePrefix(hotfixPrefix, "hotfix/")

    val versionTagPrefix: String get() = tagPrefix.trim()

    fun prefixOf(kind: GitFlowKind): String = when (kind) {
        GitFlowKind.FEATURE -> featureBranchPrefix
        GitFlowKind.RELEASE -> releaseBranchPrefix
        GitFlowKind.HOTFIX -> hotfixBranchPrefix
    }

    companion object {
        /** 前缀统一补尾部斜杠；用户写 `feat` 与 `feat/` 等价 */
        fun normalizePrefix(raw: String, fallback: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return fallback
            return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
        }
    }
}
