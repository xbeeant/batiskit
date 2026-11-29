package io.github.xbeeant.batiskit.aicommit

import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.generateServiceName
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

/**
 * AI Commit 的全局配置（IDE 级，跨工程复用）。
 *
 * **API Key 不写进 XML state**：只存 provider 的元信息，密钥按 provider id 存进平台
 * PasswordSafe（macOS Keychain / Windows Credential Manager / KeePass），既不随设置导出
 * 泄漏，也不进版本库。
 */
@Service(Service.Level.APP)
@State(name = "BatisKitAiCommit", storages = [Storage("batiskit-ai-commit.xml")])
class AiCommitSettings : PersistentStateComponent<AiCommitState> {

    @JvmField
    var state: AiCommitState = AiCommitState()

    override fun getState(): AiCommitState = state

    override fun loadState(value: AiCommitState) {
        // 一次性迁移：旧版本把整段内置模板物化进 state，还写过 UI 的 __custom__ 哨兵。
        // 这里把它们收敛成「合法预设 id + 真正的 override」，之后 state 不再存物化全文。
        val presetId = if (AiCommitPrompts.presetOrNull(value.promptPresetId) != null) {
            value.promptPresetId
        } else {
            AiCommitPrompts.DEFAULT_PRESET_ID
        }
        val preset = AiCommitPrompts.preset(presetId)
        val system = value.systemPrompt.takeIf { it.isNotBlank() && it != preset.system }.orEmpty()
        val map = value.mapPrompt.takeIf { it.isNotBlank() && it != preset.map }.orEmpty()
        val reduce = value.reducePrompt.takeIf { it.isNotBlank() && it != preset.reduce }.orEmpty()
        val final = value.finalPrompt.takeIf { it.isNotBlank() && it != preset.final }.orEmpty()
        val mode = if (listOf(system, map, reduce, final).any { it.isNotBlank() }) {
            AiCommitPromptMode.CUSTOM
        } else {
            AiCommitPromptMode.PRESET
        }
        state = value.copy(
            promptMode = mode,
            promptPresetId = presetId,
            systemPrompt = system,
            mapPrompt = map,
            reducePrompt = reduce,
            finalPrompt = final,
        ).copyOf()
    }

    fun activeProvider(): AiProvider? = state.activeProvider()

    /** 读密钥；无配置返回空串 */
    fun apiKeyOf(providerId: String): String =
        PasswordSafe.instance.getPassword(attributes(providerId)).orEmpty()

    /** 写密钥；传 null / 空串表示清除 */
    fun setApiKey(providerId: String, key: String?) {
        PasswordSafe.instance.setPassword(attributes(providerId), key?.takeIf { it.isNotBlank() })
    }

    /** 测试连接时临时构造一个完整 provider + key */
    fun providerWithKey(providerId: String): Pair<AiProvider, String>? {
        val provider = state.providers.firstOrNull { it.id == providerId } ?: return null
        return provider to apiKeyOf(provider.id)
    }

    companion object {
        fun getInstance(): AiCommitSettings =
            ApplicationManager.getApplication().getService(AiCommitSettings::class.java)

        /** 每个 provider 一个独立条目，改名不影响密钥（按稳定 id 索引） */
        fun attributes(providerId: String): CredentialAttributes =
            CredentialAttributes(generateServiceName("Batis Kit AI Commit", providerId))
    }
}
