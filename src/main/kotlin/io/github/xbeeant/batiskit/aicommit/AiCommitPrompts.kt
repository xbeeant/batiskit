package io.github.xbeeant.batiskit.aicommit

/**
 * Prompt 模板与占位符替换（纯逻辑）。
 *
 * 占位符约定：`{diff}` / `{summaries}` / `{files}` / `{extra}` / `{count}`。
 * 自定义 prompt 非空时优先使用；为空时按 [AiCommitState.promptPresetId] 回退到对应内置预设。
 * 替换只扫描模板本身一遍，避免把用户 prompt / diff 里的 `$` / `{` 当模板语法解释，
 * 也避免刚替换进来的内容被后续占位符再次改写。
 */

/** 一套可直接载入设置页、也可继续编辑的内置提示词 */
data class AiCommitPromptPreset(
    val id: String,
    val displayName: String,
    val description: String,
    val system: String,
    val map: String,
    val reduce: String,
    val final: String,
)

/** 四段模板最终生效的值：每段独立按「自定义优先、空白回退基础预设」解析 */
data class AiCommitResolvedPrompts(
    val system: String,
    val map: String,
    val reduce: String,
    val final: String,
)

object AiCommitPrompts {

    const val DEFAULT_PRESET_ID = "conventional-zh"

    /** 中文 Conventional Commits：主题 + 2~5 条要点 */
    val CONVENTIONAL_ZH = AiCommitPromptPreset(
        id = DEFAULT_PRESET_ID,
        displayName = "Conventional Commits（中文）",
        description = "type: 简述 + 2~5 条要点，中文动词开头",
        system = "你是一位资深软件工程师，擅长根据代码变更撰写清晰、简洁的 Git commit message。只输出 commit message 本身，不要解释、不加引号、不加 markdown 围栏。",
        map = """以下是 {count} 个文件的代码变更（diff）。请用中文为每个文件写一行要点，说明「改了什么、为什么」，保留关键标识符（类名 / 方法名 / 配置键）。不要写代码、不要总结全文，只列要点：

{files}

{diff}""",
        reduce = """以下是 {count} 组变更摘要，请把它们合并成一份不重复的中文要点清单（每行一条，保留关键标识符），不要新增原文没有的信息：

{summaries}""",
        final = """根据以下变更要点，撰写一条 Git commit message。

要求：
- 第一行是主题，格式 `<type>: <简述>`，type 取 feat / fix / refactor / docs / test / chore / perf；
- 主题不超过 72 字符，中文简述用动词开头，不以句号结尾；
- 若变更涉及多个方面，主题后空一行，用 `- ` 列出 2~5 条要点；
- 只输出 commit message 本身。

变更要点：
{summaries}
{extra}""",
    )

    /** 英文 Conventional Commits：适合英文仓库与海外团队 */
    val CONVENTIONAL_EN = AiCommitPromptPreset(
        id = "conventional-en",
        displayName = "Conventional Commits（English）",
        description = "English subject + optional bullets, Conventional Commits format",
        system = "You are a senior software engineer. Write a clear, concise Git commit message. Output only the message; no explanation, quotes, or markdown fences.",
        map = """Below are code changes for {count} files. For each file, write one concise English bullet describing what changed and why. Keep key identifiers (class, method, config key). Output bullets only:

{files}

{diff}""",
        reduce = """Below are {count} groups of change summaries. Merge them into one deduplicated English bullet list. Keep key identifiers and add no new information:

{summaries}""",
        final = """Write a Git commit message from the change summaries below.

Rules:
- First line is the subject in Conventional Commits format `<type>: <short summary>`; type is one of feat / fix / refactor / docs / test / chore / perf.
- Subject must be imperative, under 72 characters, and end without a period.
- If multiple concerns were changed, leave a blank line and add 2~5 `- ` bullets.
- Output only the commit message.

Change summaries:
{summaries}
{extra}""",
    )

    /** 极简中文：默认只出一行，避免小改动写出长篇 */
    val BRIEF_ZH = AiCommitPromptPreset(
        id = "brief-zh",
        displayName = "简洁中文（单行优先）",
        description = "默认只输出一行 type: 简述，多个独立变更才补要点",
        system = "你是资深软件工程师。只输出一条简洁的 Git commit message，不要解释、不加引号、不加 markdown 围栏。",
        map = """以下是 {count} 个文件的变更。每个文件只写一行中文要点，说明改了什么，保留关键标识符。不要写代码或全文总结：

{files}

{diff}""",
        reduce = """把以下 {count} 组要点合并为不重复的中文清单，每行一条，不新增信息：

{summaries}""",
        final = """根据以下要点写一条 Git commit message。

要求：
- 只输出一行 `<type>: <简述>`；type 取 feat / fix / refactor / docs / test / chore / perf。
- 简述用中文动词开头，不超过 50 个汉字，不以句号结尾。
- 只有确实存在多个独立变更时，才在空行后补 1~3 条 `- ` 要点。
- 不要解释，不要 markdown 围栏。

变更要点：
{summaries}
{extra}""",
    )

    /** Gitmoji：面向喜欢 emoji 前缀的团队 */
    val GITMOJI = AiCommitPromptPreset(
        id = "gitmoji",
        displayName = "Gitmoji + Conventional",
        description = "emoji type: 简述，适合使用 Gitmoji 的仓库",
        system = "你是资深工程师，熟悉 Gitmoji 与 Conventional Commits。只输出 commit message 本身，不要解释、不加引号、不加 markdown 围栏。",
        map = """以下是 {count} 个文件的变更。请用中文为每个文件写一行要点，说明改了什么，保留关键标识符。不要写代码或全文总结：

{files}

{diff}""",
        reduce = """把以下 {count} 组要点合并为不重复的中文清单，每行一条，不新增信息：

{summaries}""",
        final = """根据以下要点写一条 Git commit message。

要求：
- 第一行格式 `<emoji> <type>: <简述>`，例如 `✨ feat: 新增导出`、`🐛 fix: 修复空指针`、`♻️ refactor: 抽取服务`；
- emoji 从常用 Gitmoji 中选择：✨ 新功能、🐛 修复、♻️ 重构、📝 文档、✅ 测试、🔧 配置、⚡ 性能、🚀 部署；
- 简述用中文动词开头，不超过 60 字符，不以句号结尾；
- 多个独立变更时，空行后用 `- ` 列 2~4 条要点；
- 只输出 commit message 本身。

变更要点：
{summaries}
{extra}""",
    )

    /** 设置页下拉顺序，第一项即默认项 */
    val PRESETS: List<AiCommitPromptPreset> = listOf(CONVENTIONAL_ZH, CONVENTIONAL_EN, BRIEF_ZH, GITMOJI)

    private val PLACEHOLDERS = listOf("diff", "summaries", "files", "count", "extra")

    /** 单遍匹配模板占位符；替换值里的 `{...}` 不会进入下一轮扫描 */
    private val PLACEHOLDER_PATTERN = Regex("\\{(${PLACEHOLDERS.joinToString("|")})\\}")

    /** 按 id 取预设；未知或空 id 回退到默认预设 */
    fun preset(id: String?): AiCommitPromptPreset =
        PRESETS.firstOrNull { it.id == id } ?: CONVENTIONAL_ZH

    fun presetOrNull(id: String?): AiCommitPromptPreset? =
        PRESETS.firstOrNull { it.id == id }

    /** 用值表替换模板里的 `{name}`；未提供的占位符替换为空串 */
    fun render(template: String, values: Map<String, String>): String =
        PLACEHOLDER_PATTERN.replace(template) { values[it.groupValues[1]].orEmpty() }

    /** 取自定义模板，空白则回退到所选内置预设 */
    fun systemPrompt(custom: String, presetId: String? = null): String =
        custom.takeIf { it.isNotBlank() } ?: preset(presetId).system

    fun mapPrompt(custom: String, presetId: String? = null): String =
        custom.takeIf { it.isNotBlank() } ?: preset(presetId).map

    fun reducePrompt(custom: String, presetId: String? = null): String =
        custom.takeIf { it.isNotBlank() } ?: preset(presetId).reduce

    fun finalPrompt(custom: String, presetId: String? = null): String =
        custom.takeIf { it.isNotBlank() } ?: preset(presetId).final

    /** 唯一的 prompt 解析入口：PRESET 直接用预设，CUSTOM 对非空 override 逐段覆盖 */
    fun resolve(state: AiCommitState): AiCommitResolvedPrompts {
        val preset = preset(state.promptPresetId)
        if (state.promptMode == AiCommitPromptMode.PRESET) {
            return AiCommitResolvedPrompts(preset.system, preset.map, preset.reduce, preset.final)
        }
        return AiCommitResolvedPrompts(
            system = state.systemPrompt.takeIf { it.isNotBlank() } ?: preset.system,
            map = state.mapPrompt.takeIf { it.isNotBlank() } ?: preset.map,
            reduce = state.reducePrompt.takeIf { it.isNotBlank() } ?: preset.reduce,
            final = state.finalPrompt.takeIf { it.isNotBlank() } ?: preset.final,
        )
    }

    /** 去掉模型偶尔包裹的 ``` 代码围栏 */
    fun stripFence(text: String): String {
        val trimmed = text.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val firstNewline = trimmed.indexOf('\n')
        if (firstNewline < 0) return trimmed
        val body = trimmed.substring(firstNewline + 1)
        val closing = body.lastIndexOf("```")
        return if (closing >= 0) body.substring(0, closing).trim() else body.trim()
    }

    /** 把文件列表拼成 `{files}` 的值 */
    fun fileList(files: List<AiFileDiff>): String =
        files.joinToString("\n") { "- ${it.path} [${it.status}]" }

    /** 把 diff 拼成 `{diff}` 的值 */
    fun diffText(files: List<AiFileDiff>): String =
        files.joinToString("\n\n") { it.formatted() }

    /** 把摘要拼成 `{summaries}` 的值 */
    fun summariesText(summaries: List<String>): String =
        summaries.joinToString("\n") { "- " + it.trim().trimStart('-').trim() }

    /** 把额外要求拼成 `{extra}` 的值；为空时给出明确空串，避免模型脑补 */
    fun extraText(extra: String): String =
        if (extra.isBlank()) "" else "\n\n用户额外要求：\n${extra.trim()}"
}
