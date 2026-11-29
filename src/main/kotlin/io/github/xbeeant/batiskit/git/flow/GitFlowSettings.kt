package io.github.xbeeant.batiskit.git.flow

import io.github.xbeeant.batiskit.git.GitSettings
import io.github.xbeeant.batiskit.git.GitSettingsState

/** 把持久化设置转换成工作流参数 */
object GitFlowSettings {

    fun config(state: GitSettingsState = GitSettings.getInstance().state): GitFlowConfig = GitFlowConfig(
        production = state.flowProductionBranch,
        develop = state.flowDevelopBranch,
        featurePrefix = state.flowFeaturePrefix,
        releasePrefix = state.flowReleasePrefix,
        hotfixPrefix = state.flowHotfixPrefix,
        tagPrefix = state.flowTagPrefix,
        remote = state.flowRemote,
        pushOnFinish = state.flowPushOnFinish,
        deleteOnFinish = state.flowDeleteOnFinish,
        noFastForward = state.flowNoFastForward,
    )
}
