package io.github.xbeeant.batiskit.frontend

import io.github.xbeeant.batiskit.model.ColumnInfo
import io.github.xbeeant.batiskit.model.TableInfo
import io.github.xbeeant.batiskit.support.Naming

/** 生成哪种表格的列定义 */
enum class AntTableFlavor(val displayName: String) {
    TABLE("Ant Design Table"),
    PRO_TABLE("Ant Design ProTable"),
}

/**
 * Ant Design Table columns 生成选项（纯数据，可在弹窗里逐项勾选）。
 */
data class AntColumnOptions(
    val flavor: AntTableFlavor = AntTableFlavor.TABLE,
    val typescript: Boolean = true,
    val useCommentAsTitle: Boolean = true,
    val useRawColumnAsDataIndex: Boolean = false,
    val sorter: Boolean = true,
    val renderEmpty: Boolean = true,
    val includeRecordType: Boolean = true,
)

/**
 * 由表字段元数据生成 Ant Design Table / ProTable 的列定义（纯逻辑，不依赖 IDE）。
 *
 * 输出格式不在 Kotlin 里拼接，而是走插件自己的模板引擎渲染
 * `resources/popup/antd-columns.tpl`——与工程文件生成、JSON→Java 同一套规矩：
 * 想调整缩进、属性顺序或换成别的写法，改模板即可，弹窗与复制内容同步变化。
 * 类型推导仍留在这里（模型层），模板只负责「长什么样」。
 */
object AntDesignColumns {

    /** 单表生成；[selectedColumnNames] 为空集合表示什么都不生成 */
    fun render(
        table: TableInfo,
        options: AntColumnOptions = AntColumnOptions(),
        selectedColumnNames: Set<String> = table.columns.map { it.columnName }.toSet(),
    ): String = renderFromModel(
        FrontendModel.build(listOf(table), FrontendOptions(columns = options), mapOf(table.tableName to selectedColumnNames))
    )

    /** 多表生成：每张表各导出一份 columns，用空行分隔 */
    fun renderAll(
        tables: List<TableInfo>,
        options: AntColumnOptions = AntColumnOptions(),
        selectedByTable: Map<String, Set<String>> = emptyMap(),
    ): String = renderFromModel(
        FrontendModel.build(tables, FrontendOptions(columns = options), selectedByTable)
    )

    private fun renderFromModel(model: Map<String, Any?>): String {
        val result = PopupTemplates.render(PopupTemplates.ANTD, model)
        require(result.warnings.isEmpty()) {
            "Ant Design columns 模板渲染告警：${result.warnings.joinToString("；")}"
        }
        return result.text.trimEnd()
    }

    /** 数据库 / Java 类型 → TypeScript 类型 */
    fun tsType(column: ColumnInfo): String = when (column.javaType.simple) {
        "Boolean" -> "boolean"
        "Integer", "Long", "Short", "Byte", "Float", "Double", "BigDecimal" -> "number"
        "byte[]" -> "string"
        "String" -> "string"
        else -> when {
            column.javaType.simple.endsWith("Date") || column.javaType.simple.endsWith("Time") -> "string"
            column.jdbcTypeNumeric() -> "number"
            else -> "string"
        }
    }

    /** ProTable 的 valueType：数字、日期、布尔分别给专用编辑器，其余按文本 */
    fun valueType(column: ColumnInfo): String = when {
        column.javaType.simple == "Boolean" -> "select"
        tsType(column) == "number" -> "digit"
        column.javaType.simple.contains("LocalDateTime") ||
            column.javaType.simple.contains("Timestamp") ||
            column.dbType.contains("datetime", ignoreCase = true) ||
            column.dbType.contains("timestamp", ignoreCase = true) -> "dateTime"
        column.isDateLike -> "date"
        else -> "text"
    }

    /** dataIndex / key 取值：默认用 Java 字段名，可切换为数据库原始列名 */
    fun dataIndex(column: ColumnInfo, options: AntColumnOptions): String =
        FrontendText.js(if (options.useRawColumnAsDataIndex) column.columnName else column.fieldName)

    /** 标题优先用列注释，否则用字段名 */
    fun title(column: ColumnInfo, options: AntColumnOptions): String {
        val text = if (options.useCommentAsTitle && column.comment.isNotBlank()) {
            column.comment
        } else {
            column.fieldName
        }
        return FrontendText.js(text)
    }

    /** 常量名：sys_user -> sysUserColumns */
    fun constNameOf(table: TableInfo): String {
        val base = Naming.camel(table.namingBase).ifEmpty { "table" }
        val safe = if (base.first().isDigit()) "f$base" else base
        return safe + "Columns"
    }

    fun recordNameOf(table: TableInfo): String {
        val base = Naming.pascal(table.namingBase).ifEmpty { "Table" }
        val safe = if (base.first().isDigit()) "F$base" else base
        return safe + "Record"
    }

    /** render 里的箭头函数表达式（供模板模型预计算，避免模板做类型判断） */
    fun renderExpression(column: ColumnInfo, options: AntColumnOptions): String = when {
        column.javaType.simple == "Boolean" ->
            "value == null ? '-' : (value ? '是' : '否')"
        column.javaType.simple.contains("LocalDateTime") ||
            column.javaType.simple.contains("Timestamp") ||
            column.dbType.contains("datetime", ignoreCase = true) ||
            column.dbType.contains("timestamp", ignoreCase = true) ->
            "value ? String(value).replace('T', ' ').slice(0, 19) : '-'"
        column.isDateLike ->
            "value ? String(value).slice(0, 10) : '-'"
        else -> "value ?? '-'"
    }

    private fun ColumnInfo.jdbcTypeNumeric(): Boolean = javaType.jdbcType.uppercase() in setOf(
        "INTEGER", "BIGINT", "SMALLINT", "TINYINT", "NUMERIC", "DECIMAL", "FLOAT", "DOUBLE", "REAL", "BIT"
    )
}
