package io.github.xbeeant.batiskit.frontend

import io.github.xbeeant.batiskit.template.Template
import io.github.xbeeant.batiskit.template.TemplatePlaceholders

/**
 * 弹窗专用模板仓库。
 *
 * 与 `templates/<方案>/` 的区别：那边的模板会渲染成工程文件（有 output/root/merge），
 * 这里的模板只渲染成剪贴板文本。来源有三层：
 *
 * 1. 内置 `resources/popup/` 下的 .tpl；
 * 2. 工作台里同 id 的用户模板（IDE 全局，来自 [io.github.xbeeant.batiskit.template.TemplateSettings]）；
 * 3. 工程内 `.batiskit/popup/` 下的 .tpl，同 id 覆盖前两层，新 id 直接在弹窗里多一个标签页。
 *
 * 优先级「工程 > 用户 > 内置」：工程模板随代码进版本库，团队里每个人看到的定义一致。
 * 模型里的 `properties`（Nexus Schema 字段块）由 `nexus-properties.tpl` 先渲染一次，
 * 再作为变量喂给两份 schema 外壳，避免 JSON / TS 两份模板重复维护字段清单。
 */
data class PopupTemplate(
    val id: String,
    val tab: String,
    val resource: String,
    val hint: String,
)

/** 一个标签页最终采用的模板内容与来源 */
enum class PopupTemplateOrigin(val label: String) {
    BUILTIN("内置"),
    USER("用户"),
    PROJECT("工程"),
}

data class PopupEntry(
    val id: String,
    val tab: String,
    val hint: String,
    /** 已解析好的模板正文（front-matter 已去掉） */
    val source: String,
    /** 出错时定位用的模板名 */
    val resource: String,
    val origin: PopupTemplateOrigin,
)

/** 弹窗标签页清单 + 工程模板扫描错误 */
class PopupCatalog(
    val entries: List<PopupEntry> = emptyList(),
    val errors: Map<String, String> = emptyMap(),
)

object PopupTemplates {

    const val ANTD = "antd.columns"
    const val NEXUS_JSON = "nexus.schema.json"
    const val NEXUS_TS = "nexus.schema.ts"

    /** 不占标签页的内部模板：先渲染字段块，供两份 schema 外壳复用 */
    const val NEXUS_PROPERTIES = "nexus.properties"

    /** 弹窗里从左到右的标签页顺序 */
    val ALL = listOf(
        PopupTemplate(
            id = ANTD,
            tab = "Ant Design Columns",
            resource = "antd-columns.tpl",
            hint = "Table ColumnsType / ProTable ProColumns，可切换 TypeScript / JavaScript",
        ),
        PopupTemplate(
            id = NEXUS_JSON,
            tab = "Nexus Schema · JSON",
            resource = "nexus-schema.tpl",
            hint = "符合 xbeeant/nexus-form-engine 的 NexusSchema（纯 JSON）",
        ),
        PopupTemplate(
            id = NEXUS_TS,
            tab = "Nexus Schema · TS",
            resource = "nexus-schema-ts.tpl",
            hint = "带 NexusSchema 类型标注的 TypeScript 常量",
        ),
    )

    private val NEXUS_IDS = setOf(NEXUS_JSON, NEXUS_TS)
    private val BUILTIN_IDS = ALL.map { it.id }.toSet()

    /** 内置模板正文；测试环境（classpath 含 resources）同样可读 */
    fun builtin(template: PopupTemplate): String = builtin(template.resource)

    fun builtin(resource: String): String =
        PopupTemplates::class.java.getResourceAsStream("/popup/$resource")
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            ?: error("缺少内置弹窗模板 resources/popup/$resource")

    private fun builtinEntry(template: PopupTemplate) = PopupEntry(
        id = template.id,
        tab = template.tab,
        hint = template.hint,
        source = builtin(template),
        resource = "popup/${template.resource}",
        origin = PopupTemplateOrigin.BUILTIN,
    )

    /**
     * 三层来源合并后的全部模板（含不显示的 `nexus.properties`）。
     * [overrides] 是工作台用户模板的 id → 正文；工程模板在最后覆盖。
     */
    private fun resolved(
        basePath: String?,
        overrides: Map<String, String>,
    ): Pair<Map<String, PopupEntry>, Map<String, String>> {
        val entries = LinkedHashMap<String, PopupEntry>()
        val builtinProperties = PopupTemplate(
            id = NEXUS_PROPERTIES,
            tab = "Nexus Schema · 字段块",
            resource = "nexus-properties.tpl",
            hint = "内部模板：先渲染字段清单再喂给 JSON / TS 外壳",
        )
        (ALL + builtinProperties).forEach { entries[it.id] = builtinEntry(it) }

        overrides.forEach { (id, text) ->
            val previous = entries[id] ?: return@forEach
            if (text.isBlank()) return@forEach
            entries[id] = previous.copy(
                source = stripFrontMatter(text),
                resource = "用户模板/$id",
                origin = PopupTemplateOrigin.USER,
            )
        }

        val scan = ProjectPopupTemplates.scan(basePath)
        scan.definitions.forEach { definition ->
            val previous = entries[definition.id]
            entries[definition.id] = PopupEntry(
                id = definition.id,
                tab = definition.tab ?: previous?.tab ?: definition.id,
                hint = definition.hint ?: previous?.hint ?: "工程模板：${definition.path}",
                source = definition.body,
                resource = definition.path,
                origin = PopupTemplateOrigin.PROJECT,
            )
        }
        return entries to scan.errors
    }

    /** 弹窗要显示的标签页：内置顺序在前，工程新增的按 order / id 追加在后 */
    fun catalog(
        basePath: String? = null,
        overrides: Map<String, String> = emptyMap(),
    ): PopupCatalog {
        val (entries, errors) = resolved(basePath, overrides)
        val tabs = BUILTIN_IDS.mapNotNull { entries[it] }.toMutableList()
        val projectOnly = ProjectPopupTemplates.scan(basePath).definitions
            .filter { it.id !in BUILTIN_IDS && it.id != NEXUS_PROPERTIES }
            .mapNotNull { entries[it.id] }
        tabs += projectOnly
        return PopupCatalog(tabs, errors)
    }

    /**
     * 渲染一个弹窗产物。[overrides] 是用户模板覆盖，[basePath] 用于读取工程模板。
     */
    fun render(
        id: String,
        model: Map<String, Any?>,
        overrides: Map<String, String> = emptyMap(),
        basePath: String? = null,
    ): Template.RenderResult {
        val (entries, _) = resolved(basePath, overrides)
        val entry = entries[id] ?: error("未知的弹窗模板 id：$id")
        val scope = if (id in NEXUS_IDS && !model.containsKey("properties")) {
            enrich(model, overrides, basePath)
        } else {
            model
        }
        return Template.compile(
            entry.source,
            entry.resource,
            TemplatePlaceholders.namesOf(scope),
        ).render(scope)
    }

    /** 先把字段块渲染好塞进模型，供两份 schema 外壳复用 */
    fun enrich(
        model: Map<String, Any?>,
        overrides: Map<String, String> = emptyMap(),
        basePath: String? = null,
    ): Map<String, Any?> {
        if (model.containsKey("properties")) return model
        val body = render(NEXUS_PROPERTIES, model, overrides, basePath)
        require(body.warnings.isEmpty()) {
            "Nexus Schema 字段模板渲染告警：${body.warnings.joinToString("；")}"
        }
        return LinkedHashMap<String, Any?>(model).apply {
            put("properties", body.text.trimEnd())
        }
    }

    /**
     * 用户在工作台里保存的模板带 front-matter（`---` 包裹），弹窗模板只要正文。
     * 没有 front-matter 时原样返回，方便直接贴一份纯 tpl。
     */
    fun stripFrontMatter(text: String): String {
        val trimmed = text.trimStart()
        if (!trimmed.startsWith("---")) return text
        val firstBreak = trimmed.indexOf('\n')
        if (firstBreak < 0) return text
        val end = trimmed.indexOf("\n---", firstBreak + 1)
        if (end < 0) return text
        return trimmed.substring(end + 4).trimStart()
    }

    /** 内置标签页正文，用于不需要工程上下文的调用方 */
    fun renderAll(
        model: Map<String, Any?>,
        overrides: Map<String, String> = emptyMap(),
        basePath: String? = null,
    ): List<Pair<PopupTemplate, String>> = ALL.map { it to render(it.id, model, overrides, basePath).text }
}
