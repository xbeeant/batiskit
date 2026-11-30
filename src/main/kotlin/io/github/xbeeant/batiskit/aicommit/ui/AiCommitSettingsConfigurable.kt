package io.github.xbeeant.batiskit.aicommit.ui

import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.ui.components.JBPasswordField
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.COLUMNS_LARGE
import com.intellij.ui.dsl.builder.columns
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import io.github.xbeeant.batiskit.aicommit.AiCommitPrompts
import io.github.xbeeant.batiskit.aicommit.AiCommitPromptMode
import io.github.xbeeant.batiskit.aicommit.AiCommitSettings
import io.github.xbeeant.batiskit.aicommit.AiCommitState
import io.github.xbeeant.batiskit.aicommit.AiProvider
import io.github.xbeeant.batiskit.aicommit.AiThinkingMode
import io.github.xbeeant.batiskit.json.JsonParser
import io.github.xbeeant.batiskit.json.JsonValue
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.event.ItemEvent
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/**
 * Settings → Tools → Batis Kit → AI Commit。
 *
 * 组件手动管理而不是 bindText(KMutableProperty0)：provider 会切换，绑定到一个临时
 * provider 对象的属性引用不会随下拉刷新。这里 reset() 把当前 provider 灌进组件，
 * apply() 从组件写回，切换下拉时重新灌入。
 *
 * Prompt 的选择用 [AiCommitPromptMode] 显式表达：Preset 只存基础预设 id，Custom 才存
 * override；UI 的「自定义（当前编辑内容）」只是展示项，不写进 state，也不靠文本相等反推。
 *
 * API Key 放进 JBPasswordField、存 PasswordSafe，不写进 XML state，导入导出设置不带密钥。
 */
class AiCommitSettingsConfigurable : Configurable {

    private val settings = AiCommitSettings.getInstance()
    private var editing: AiCommitState = settings.state.copyOf()
    private var currentId: String = ""

    private var basePresetId: String = AiCommitPrompts.DEFAULT_PRESET_ID
    private var initialBasePresetId: String = AiCommitPrompts.DEFAULT_PRESET_ID
    private var customSelected: Boolean = false
    private var initialCustomSelected: Boolean = false
    private var initialPromptTexts: List<String> = emptyList()
    private var loadingPrompts = false

    private val presetCombo = JComboBox<String>()
    private val providerCombo = JComboBox<String>()
    private val nameField = JBTextField()
    private val baseUrlField = JBTextField()
    private val modelField = JBTextField()
    private val temperatureField = JBTextField()
    private val maxOutputField = JBTextField()
    private val timeoutField = JBTextField()
    private val thinkingCombo = JComboBox<String>()
    private val extraParamsField = JBTextField()
    private val keyField = JBPasswordField()
    private val budgetField = JBTextField()
    private val fileDiffField = JBTextField()
    private val filesPerBatchField = JBTextField()
    private val systemArea = textArea(3)
    private val mapArea = textArea(5)
    private val reduceArea = textArea(4)
    private val finalArea = textArea(6)
    private val extraArea = textArea(2)
    private val streamBox = JCheckBox("使用流式响应（SSE）")
    private val enabledBox = JCheckBox("启用 AI 提交信息生成")

    override fun getDisplayName(): String = "AI Commit"

    private fun textArea(rows: Int) = JBTextArea(rows, 60).apply {
        lineWrap = true
        wrapStyleWord = true
    }

    override fun createComponent(): JComponent {
        fillThinkingCombo()
        reset()
        watchPrompts(systemArea, mapArea, reduceArea, finalArea)
        presetCombo.addItemListener { e ->
            if (e.stateChange != ItemEvent.SELECTED || loadingPrompts) return@addItemListener
            val label = e.item as? String ?: return@addItemListener
            if (label == CUSTOM_LABEL) {
                customSelected = true
            } else {
                loadPreset(idFromLabel(label))
            }
        }
        providerCombo.addItemListener { e ->
            if (e.stateChange == ItemEvent.SELECTED) {
                currentId = e.item as? String ?: return@addItemListener
                loadProvider()
            }
        }
        val addButton = JButton("新增 provider").apply {
            addActionListener {
                var n = editing.providers.size + 1
                while (editing.providers.any { it.id == "provider-$n" }) n++
                val provider = AiProvider(id = "provider-$n", name = "Provider $n")
                editing = editing.copy(providers = editing.providers + provider)
                currentId = provider.id
                fillCombo()
                loadProvider()
            }
        }
        val removeButton = JButton("删除当前").apply {
            addActionListener {
                if (editing.providers.size <= 1) return@addActionListener
                editing = editing.copy(providers = editing.providers.filterNot { it.id == currentId })
                currentId = editing.providers.first().id
                fillCombo()
                loadProvider()
            }
        }
        val body = panel {
            group("模型服务（OpenAI 兼容协议）") {
                row("当前 provider") {
                    cell(providerCombo)
                    cell(addButton)
                    cell(removeButton)
                }
                row("名称") { cell(nameField).columns(COLUMNS_LARGE) }
                row("Base URL") {
                    cell(baseUrlField).columns(COLUMNS_LARGE)
                        .comment("如 https://api.openai.com/v1；Ollama 为 http://localhost:11434/v1")
                }
                row("模型") { cell(modelField).columns(COLUMNS_LARGE) }
                row("API Key") { cell(keyField).columns(COLUMNS_LARGE).comment("存系统凭据库，不写入设置文件") }
                row("Temperature") { cell(temperatureField).comment("0 ~ 2") }
                row("最大输出 token") { cell(maxOutputField).comment("0 = 服务端默认") }
                row("超时（秒）") { cell(timeoutField) }
                row { cell(streamBox).comment("兼容只支持 stream 的网关；思考内容自动忽略，只取最终文本") }
                row("思考模式") {
                    cell(thinkingCombo).comment("模型只返回思考内容时，在这里选一个关闭写法")
                }
                row("额外请求参数") {
                    cell(extraParamsField).columns(COLUMNS_LARGE)
                        .comment("JSON 对象，原样合并到请求体；如 {\"chat_template_kwargs\":{\"enable_thinking\":false}}")
                }
            }
            group("上下文与批处理") {
                row("单次输入预算（字符）") {
                    cell(budgetField).comment("约 4 字符≈1 token；大量文件自动分批 Map-Reduce")
                }
                row("单文件 diff 上限（字符）") { cell(fileDiffField) }
                row("每批最多文件数") { cell(filesPerBatchField) }
            }
            group("Prompt 模板") {
                row("内置模板") { cell(presetCombo) }
                row { comment("选择即载入四段模板；继续编辑会自动标记为自定义") }
                row { comment("自定义优先；留空的段回退到基础预设。占位符：{diff} {summaries} {files} {count} {extra}") }
                row("System") { cell(JBScrollPane(systemArea)) }
                row("分批摘要") { cell(JBScrollPane(mapArea)) }
                row("摘要归并") { cell(JBScrollPane(reduceArea)) }
                row("最终生成") { cell(JBScrollPane(finalArea)) }
                row("额外要求") { cell(JBScrollPane(extraArea)) }
            }
            row { cell(enabledBox) }
        }
        return JPanel(BorderLayout()).apply {
            border = JBUI.Borders.empty(8)
            add(JBScrollPane(body), BorderLayout.CENTER)
            preferredSize = Dimension(JBUI.scale(720), JBUI.scale(660))
        }
    }

    private fun idFromLabel(label: String?): String =
        AiCommitPrompts.PRESETS.firstOrNull { it.displayName == label }?.id
            ?: AiCommitPrompts.DEFAULT_PRESET_ID

    private fun fillPromptCombo() {
        presetCombo.removeAllItems()
        presetCombo.addItem(CUSTOM_LABEL)
        AiCommitPrompts.PRESETS.forEach { presetCombo.addItem(it.displayName) }
        presetCombo.selectedItem = if (customSelected) {
            CUSTOM_LABEL
        } else {
            AiCommitPrompts.preset(basePresetId).displayName
        }
    }

    /** 载入内置预设的四段模板；载入过程不触发「自定义」标记 */
    private fun loadPreset(id: String) {
        val preset = AiCommitPrompts.presetOrNull(id) ?: return
        basePresetId = preset.id
        customSelected = false
        loadingPrompts = true
        systemArea.text = preset.system
        mapArea.text = preset.map
        reduceArea.text = preset.reduce
        finalArea.text = preset.final
        loadingPrompts = false
    }

    private fun watchPrompts(vararg areas: JBTextArea) {
        areas.forEach { area ->
            area.document.addDocumentListener(object : DocumentListener {
                override fun insertUpdate(e: DocumentEvent) = markPromptCustom()
                override fun removeUpdate(e: DocumentEvent) = markPromptCustom()
                override fun changedUpdate(e: DocumentEvent) = markPromptCustom()
            })
        }
    }

    private fun markPromptCustom() {
        if (loadingPrompts || customSelected) return
        customSelected = true
        loadingPrompts = true
        presetCombo.selectedItem = CUSTOM_LABEL
        loadingPrompts = false
    }

    private fun fillCombo() {
        providerCombo.removeAllItems()
        editing.providers.forEach { providerCombo.addItem(it.id) }
        providerCombo.selectedItem = currentId
    }

    private fun fillThinkingCombo() {
        thinkingCombo.removeAllItems()
        AiThinkingMode.values().forEach { thinkingCombo.addItem(it.label) }
    }

    private fun loadProvider() {
        val p = active()
        nameField.text = p.name
        baseUrlField.text = p.baseUrl
        modelField.text = p.model
        temperatureField.text = p.temperature.toString()
        maxOutputField.text = p.maxOutputTokens.toString()
        timeoutField.text = p.timeoutSeconds.toString()
        streamBox.isSelected = p.stream
        thinkingCombo.selectedItem = p.thinkingMode.label
        extraParamsField.text = p.extraParams
        keyField.text = settings.apiKeyOf(currentId)
    }

    private fun active(): AiProvider =
        editing.providers.firstOrNull { it.id == currentId } ?: editing.providers.firstOrNull() ?: AiProvider()

    private fun writeProvider(): AiProvider = active().copy(
        name = nameField.text.trim().ifBlank { "Provider" },
        baseUrl = baseUrlField.text.trim().ifBlank { AiProvider().baseUrl },
        model = modelField.text.trim().ifBlank { AiProvider().model },
        temperature = temperatureField.text.toDoubleOrNull()?.coerceIn(0.0, 2.0) ?: 0.2,
        maxOutputTokens = maxOutputField.text.toIntOrNull()?.coerceIn(0, 32_000) ?: 0,
        timeoutSeconds = timeoutField.text.toIntOrNull()?.coerceIn(5, 300) ?: 60,
        stream = streamBox.isSelected,
        thinkingMode = AiThinkingMode.fromLabel(thinkingCombo.selectedItem as? String),
        extraParams = extraParamsField.text.trim(),
    )

    private fun promptTexts(): List<String> =
        listOf(systemArea.text, mapArea.text, reduceArea.text, finalArea.text)

    override fun isModified(): Boolean {
        val p = active()
        return editing.providers.map { it.id } != settings.state.providers.map { it.id } ||
            editing.activeProviderId != settings.state.activeProviderId ||
            currentId != editing.activeProviderId ||
            basePresetId != initialBasePresetId || customSelected != initialCustomSelected ||
            promptTexts() != initialPromptTexts ||
            nameField.text != p.name || baseUrlField.text != p.baseUrl || modelField.text != p.model ||
            temperatureField.text != p.temperature.toString() || maxOutputField.text != p.maxOutputTokens.toString() ||
            timeoutField.text != p.timeoutSeconds.toString() || streamBox.isSelected != p.stream ||
            thinkingCombo.selectedItem != p.thinkingMode.label || extraParamsField.text.trim() != p.extraParams ||
            keyField.text != settings.apiKeyOf(currentId) ||
            budgetField.text != editing.inputBudgetChars.toString() ||
            fileDiffField.text != editing.maxFileDiffChars.toString() ||
            filesPerBatchField.text != editing.maxFilesPerBatch.toString() ||
            extraArea.text != editing.extraInstruction || enabledBox.isSelected != editing.enabled
    }

    override fun apply() {
        val extra = extraParamsField.text.trim()
        if (extra.isNotBlank() && runCatching { JsonParser.parse(extra) }.getOrNull() !is JsonValue.Obj) {
            throw ConfigurationException("额外请求参数必须是合法的 JSON 对象")
        }
        val updated = writeProvider()
        val custom = customSelected
        editing = editing.copy(
            providers = editing.providers.map { if (it.id == currentId) updated else it },
            activeProviderId = currentId,
            inputBudgetChars = budgetField.text.toIntOrNull()?.coerceIn(2000, 200_000) ?: AiCommitState.DEFAULT_INPUT_BUDGET,
            maxFileDiffChars = fileDiffField.text.toIntOrNull()?.coerceIn(1000, 100_000) ?: AiCommitState.DEFAULT_FILE_DIFF_CHARS,
            maxFilesPerBatch = filesPerBatchField.text.toIntOrNull()?.coerceIn(1, 200) ?: AiCommitState.DEFAULT_FILES_PER_BATCH,
            promptMode = if (custom) AiCommitPromptMode.CUSTOM else AiCommitPromptMode.PRESET,
            promptPresetId = basePresetId,
            systemPrompt = if (custom) systemArea.text.trim() else "",
            mapPrompt = if (custom) mapArea.text.trim() else "",
            reducePrompt = if (custom) reduceArea.text.trim() else "",
            finalPrompt = if (custom) finalArea.text.trim() else "",
            extraInstruction = extraArea.text.trim(),
            enabled = enabledBox.isSelected,
        )
        settings.loadState(editing)
        settings.setApiKey(currentId, keyField.text)
        reset()
    }

    override fun reset() {
        editing = settings.state.copyOf()
        currentId = editing.activeProviderId.ifBlank { editing.providers.firstOrNull()?.id.orEmpty() }

        basePresetId = AiCommitPrompts.preset(editing.promptPresetId).id
        initialBasePresetId = basePresetId
        customSelected = editing.promptMode == AiCommitPromptMode.CUSTOM
        initialCustomSelected = customSelected

        val prompts = AiCommitPrompts.resolve(editing)
        loadingPrompts = true
        fillPromptCombo()
        fillCombo()
        loadProvider()
        budgetField.text = editing.inputBudgetChars.toString()
        fileDiffField.text = editing.maxFileDiffChars.toString()
        filesPerBatchField.text = editing.maxFilesPerBatch.toString()
        systemArea.text = prompts.system
        mapArea.text = prompts.map
        reduceArea.text = prompts.reduce
        finalArea.text = prompts.final
        extraArea.text = editing.extraInstruction
        enabledBox.isSelected = editing.enabled
        loadingPrompts = false
        initialPromptTexts = promptTexts()
    }

    override fun disposeUIResources() {}

    companion object {
        private const val CUSTOM_LABEL = "自定义（当前编辑内容）"
    }
}
