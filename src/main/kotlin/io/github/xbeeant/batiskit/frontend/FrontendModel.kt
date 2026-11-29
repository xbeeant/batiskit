package io.github.xbeeant.batiskit.frontend

import io.github.xbeeant.batiskit.model.ColumnInfo
import io.github.xbeeant.batiskit.model.TableInfo
import io.github.xbeeant.batiskit.support.Naming

/**
 * 弹窗里前端代码模板共用的模型：把选中的表 / 字段摊平成纯 Map / List，
 * 供 `resources/popup/` 下的 .tpl 用模板引擎渲染。这里不做任何文件写入。
 *
 * 之所以不在模板里做类型推导：模板负责「长什么样」，模型负责「是什么」，
 * 与项目里 `TemplateModel` + `templates/<方案>` 的分工保持一致。
 */
data class FrontendOptions(
    val columns: AntColumnOptions = AntColumnOptions(),
    /** Nexus Schema 字段是否按 NOT NULL 生成 required */
    val requiredFromNotNull: Boolean = true,
    /** 每张表用一个 card 布局容器包住字段；关闭时所有字段平铺在根 properties 下 */
    val cardLayout: Boolean = true,
    /** 日期字段用 dateString / timeString（字符串传输格式），关闭时用 date / time */
    val dateAsString: Boolean = true,
    /** 是否生成 min/max/pattern 等校验约束 */
    val validation: Boolean = true,
)

/** 模板里直接可用的字符串字面量，避免模板自己处理引号转义 */
object FrontendText {

    /** JavaScript / TypeScript 单引号字面量 */
    fun js(text: String): String = "'" + text
        .replace("\\", "\\\\")
        .replace("'", "\\'")
        .replace("\r", "")
        .replace("\n", " ") + "'"

    /** JSON 双引号字面量 */
    fun json(text: String): String = buildString {
        append('"')
        text.forEach { c ->
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> if (c.code < 0x20) {
                    append("\\u").append(String.format("%04x", c.code))
                } else {
                    append(c)
                }
            }
        }
        append('"')
    }
}

object FrontendModel {

    /** 多表共用一个 schema 时的常量名 */
    fun schemaNameOf(tables: List<TableInfo>): String {
        val base = if (tables.size == 1) {
            Naming.camel(tables.single().namingBase)
        } else {
            "form"
        }
        val safe = base.ifEmpty { "form" }
        return (if (safe.first().isDigit()) "f$safe" else safe) + "Schema"
    }

    fun build(
        tables: List<TableInfo>,
        options: FrontendOptions = FrontendOptions(),
        selectedByTable: Map<String, Set<String>> = emptyMap(),
    ): Map<String, Any?> {
        val tableMaps = tables.map { table ->
            val selected = selectedByTable[table.tableName]
                ?: table.columns.map { it.columnName }.toSet()
            val selectedColumns = table.columns.filter { it.columnName in selected }
            val columnMaps = selectedColumns.map { columnMap(it, options) }.withLast()
            val tableTitle = table.comment.ifBlank { table.namingBase }
            linkedMapOf<String, Any?>(
                "tableName" to table.tableName,
                "comment" to table.comment,
                "keyJson" to FrontendText.json(table.tableName),
                "titleJson" to FrontendText.json(tableTitle),
                "namingBase" to table.namingBase,
                "entityName" to table.entityName,
                "recordName" to AntDesignColumns.recordNameOf(table),
                "constName" to AntDesignColumns.constNameOf(table),
                // 模板里不能写 `#else` 紧跟文本（会被读成 #elseXxx），这里直接备好整段类型
                "typeName" to if (options.columns.flavor == AntTableFlavor.PRO_TABLE) "ProColumns" else "ColumnsType",
                "recordType" to if (options.columns.includeRecordType && options.columns.typescript) {
                    AntDesignColumns.recordNameOf(table)
                } else {
                    "Record<string, unknown>"
                },
                "columns" to columnMaps,
            )
        }.withLast()

        val flatColumns = tableMaps.flatMap { it["columns"] as List<Map<String, Any?>> }.withLast()
        return linkedMapOf<String, Any?>(
            "tables" to tableMaps,
            "flatColumns" to flatColumns,
            "schemaName" to schemaNameOf(tables),
            "typescript" to options.columns.typescript,
            "proTable" to (options.columns.flavor == AntTableFlavor.PRO_TABLE),
            "includeRecord" to options.columns.includeRecordType,
            "sorter" to options.columns.sorter,
            "renderEmpty" to options.columns.renderEmpty,
            "cardLayout" to options.cardLayout,
            "dateAsString" to options.dateAsString,
            "validation" to options.validation,
        )
    }

    /** nexus-form-engine 的 DataPrimitiveType */
    fun nexusType(column: ColumnInfo): String = when {
        column.javaType.simple == "Boolean" -> "boolean"
        AntDesignColumns.tsType(column) != "number" -> "string"
        column.javaType.simple in setOf("Integer", "Long", "Short", "Byte") -> "integer"
        else -> "number"
    }

    /** 从已注册 antdWidgets 里挑控件名，不发明引擎不认识的名字 */
    fun widget(column: ColumnInfo, dateAsString: Boolean = true): String = when {
        column.javaType.simple == "Boolean" -> "switch"
        AntDesignColumns.tsType(column) == "number" -> "number"
        isDateTime(column) || isTimeOnly(column) || column.isDateLike -> when {
            !dateAsString -> if (isTimeOnly(column)) "time" else "date"
            isTimeOnly(column) -> "timeString"
            else -> "dateString"
        }
        column.isString && (maxLength(column) >= 500 || longText(column)) -> "textarea"
        else -> "input"
    }

    /** 与 widget 配套的 format（x-render 对齐的日期字符串格式） */
    fun formatOf(column: ColumnInfo): String = when {
        isTimeOnly(column) -> "HH:mm:ss"
        isDateTime(column) -> "YYYY-MM-DD HH:mm:ss"
        column.isDateLike -> "YYYY-MM-DD"
        else -> ""
    }

    fun maxLength(column: ColumnInfo): Int {
        val raw = column.dbType.substringAfter('(', "").substringBefore(')').trim()
        return raw.toIntOrNull()?.takeIf { it > 0 } ?: 0
    }

    fun isDateTime(column: ColumnInfo): Boolean =
        column.dbType.contains("datetime", ignoreCase = true) ||
            column.dbType.contains("timestamp", ignoreCase = true) ||
            column.javaType.simple.contains("LocalDateTime") ||
            column.javaType.simple.contains("Timestamp")

    fun isTimeOnly(column: ColumnInfo): Boolean =
        !isDateTime(column) &&
            (column.dbType.trim().startsWith("time", ignoreCase = true) ||
                column.javaType.simple.contains("LocalTime"))

    /** 只有看起来像邮箱的字段才附加格式校验，避免乱猜业务规则 */
    fun emailPattern(column: ColumnInfo): String =
        if (column.fieldName.contains("email", ignoreCase = true)) {
            "^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$"
        } else {
            ""
        }

    private fun longText(column: ColumnInfo): Boolean =
        column.dbType.contains("text", ignoreCase = true) ||
            column.dbType.contains("clob", ignoreCase = true) ||
            column.dbType.contains("longtext", ignoreCase = true)

    private fun columnMap(column: ColumnInfo, options: FrontendOptions): Map<String, Any?> {
        val key = if (options.columns.useRawColumnAsDataIndex) column.columnName else column.fieldName
        val title = if (options.columns.useCommentAsTitle && column.comment.isNotBlank()) {
            column.comment
        } else {
            column.fieldName
        }
        val tsType = AntDesignColumns.tsType(column)
        val numeric = tsType == "number"
        val widget = widget(column, options.dateAsString)
        val format = formatOf(column)
        val max = maxLength(column)
        val pattern = emailPattern(column)
        val placeholder = if (widget == "input" || widget == "textarea" || widget == "number") {
            "请输入$title"
        } else {
            ""
        }
        val required = !column.nullable && !column.autoIncrement

        return linkedMapOf<String, Any?>(
            // —— Ant Design columns ——
            "key" to key,
            "keyJs" to FrontendText.js(key),
            "keyJson" to FrontendText.json(key),
            "columnName" to column.columnName,
            "fieldName" to column.fieldName,
            "title" to title,
            "titleJs" to FrontendText.js(title),
            "titleJson" to FrontendText.json(title),
            "tsType" to tsType,
            "nullable" to column.nullable,
            "boolean" to (column.javaType.simple == "Boolean"),
            "sortable" to (options.columns.sorter && (numeric || column.isDateLike)),
            "valueType" to AntDesignColumns.valueType(column),
            "valueTypeJs" to FrontendText.js(AntDesignColumns.valueType(column)),
            "renderExpr" to AntDesignColumns.renderExpression(column, options.columns),
            "last" to false,
            // —— nexus-form-engine schema ——
            "nexusTypeJson" to FrontendText.json(nexusType(column)),
            "widgetJson" to FrontendText.json(widget),
            "formatJson" to if (format.isEmpty()) "" else FrontendText.json(format),
            "maxJson" to if (options.validation && max > 0 && widget in setOf("input", "textarea")) max.toString() else "",
            "patternJson" to if (options.validation && pattern.isNotEmpty()) FrontendText.json(pattern) else "",
            "placeholderJson" to FrontendText.json(placeholder),
            "required" to (options.validation && options.requiredFromNotNull && required),
        )
    }

    /** 给列表最后一项打上 last 标记，模板不用靠嵌套 foreach 判断逗号 */
    private fun <T : Map<String, Any?>> List<T>.withLast(): List<Map<String, Any?>> {
        val size = size
        return mapIndexed { index, item ->
            if (item["last"] == true || index == size - 1) {
                LinkedHashMap<String, Any?>(item).apply { put("last", true) }
            } else {
                item
            }
        }
    }
}
