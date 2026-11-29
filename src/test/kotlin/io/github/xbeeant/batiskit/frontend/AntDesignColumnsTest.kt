package io.github.xbeeant.batiskit.frontend

import io.github.xbeeant.batiskit.model.ColumnInfo
import io.github.xbeeant.batiskit.model.JavaType
import io.github.xbeeant.batiskit.model.TableInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ant Design Table columns 生成的纯逻辑测试（不依赖 IDE / 数据库） */
class AntDesignColumnsTest {

    private fun column(
        name: String,
        field: String,
        dbType: String = "varchar(64)",
        javaType: String = "String",
        jdbcType: String = "VARCHAR",
        comment: String = "",
        primaryKey: Boolean = false,
        nullable: Boolean = false,
    ) = ColumnInfo(
        columnName = name,
        fieldName = field,
        dbType = dbType,
        javaType = JavaType(javaType, null, jdbcType),
        comment = comment,
        primaryKey = primaryKey,
        autoIncrement = false,
        nullable = nullable,
    )

    private val table = TableInfo(
        tableName = "sys_user",
        entityName = "SysUserDO",
        comment = "用户表",
        baseName = "User",
        columns = listOf(
            column("id", "id", "bigint", "Long", "BIGINT", "主键", primaryKey = true),
            column("user_name", "userName", comment = "用户名"),
            column("create_time", "createTime", "datetime", "LocalDateTime", "TIMESTAMP", "创建时间", nullable = true),
            column("enabled", "enabled", "tinyint(1)", "Boolean", "BOOLEAN", "是否启用"),
        ),
    )

    // ------------------------------------------------------------------ 类型映射

    @Test
    fun `数据库类型映射为 TypeScript 基础类型`() {
        assertEquals("number", AntDesignColumns.tsType(table.columns[0]))
        assertEquals("string", AntDesignColumns.tsType(table.columns[1]))
        assertEquals("string", AntDesignColumns.tsType(table.columns[2]))
        assertEquals("boolean", AntDesignColumns.tsType(table.columns[3]))
        assertEquals("number", AntDesignColumns.tsType(column("amount", "amount", "decimal(10,2)", "BigDecimal", "DECIMAL")))
    }

    @Test
    fun `ProTable 的 valueType 按列语义选择`() {
        assertEquals("digit", AntDesignColumns.valueType(table.columns[0]))
        assertEquals("text", AntDesignColumns.valueType(table.columns[1]))
        assertEquals("dateTime", AntDesignColumns.valueType(table.columns[2]))
        assertEquals("select", AntDesignColumns.valueType(table.columns[3]))
        assertEquals(
            "date",
            AntDesignColumns.valueType(column("birthday", "birthday", "date", "LocalDate", "DATE"))
        )
    }

    // ------------------------------------------------------------------ Table 默认输出

    @Test
    fun `默认生成 ColumnsType 带 Record 接口与注释标题`() {
        val code = AntDesignColumns.render(table)
        assertTrue(code.startsWith("import type { ColumnsType } from 'antd/es/table';"))
        assertTrue(code.contains("interface UserRecord {"))
        assertTrue(code.contains("  userName: string;"))
        assertTrue(code.contains("  createTime: string | null;"))
        assertTrue(code.contains("export const userColumns: ColumnsType<UserRecord> = ["))
        assertTrue(code.contains("title: '用户名'"))
        assertTrue(code.contains("dataIndex: 'userName'"))
        assertTrue(code.contains("key: 'userName'"))
        assertTrue(code.contains("sorter: true"))
        assertTrue(code.contains("render: (value: string | null) => value ? String(value).replace('T', ' ').slice(0, 19) : '-'"))
        assertFalse(code.contains("valueType"))
        assertTrue(code.trimEnd().endsWith("];"))
    }

    @Test
    fun `未配置注释时标题回退为字段名`() {
        val code = AntDesignColumns.render(table)
        assertTrue(code.contains("title: '主键'"))
        val plain = AntDesignColumns.render(table, AntColumnOptions(useCommentAsTitle = false))
        assertTrue(plain.contains("title: 'userName'"))
        assertFalse(plain.contains("title: '用户名'"))
    }

    @Test
    fun `可以切换为数据库原始列名做 dataIndex 与键`() {
        val code = AntDesignColumns.render(table, AntColumnOptions(useRawColumnAsDataIndex = true))
        assertTrue(code.contains("dataIndex: 'user_name'"))
        assertTrue(code.contains("key: 'user_name'"))
        assertFalse(code.contains("dataIndex: 'userName'"))
    }

    @Test
    fun `字段勾选只生成选中的列与接口字段`() {
        val code = AntDesignColumns.render(table, selectedColumnNames = setOf("id", "user_name"))
        assertTrue(code.contains("dataIndex: 'id'"))
        assertTrue(code.contains("dataIndex: 'userName'"))
        assertFalse(code.contains("createTime"))
        assertFalse(code.contains("enabled"))
    }

    // ------------------------------------------------------------------ ProTable / JS

    @Test
    fun `ProTable 生成 ProColumns 与 valueType 和布尔值枚举`() {
        val code = AntDesignColumns.render(table, AntColumnOptions(flavor = AntTableFlavor.PRO_TABLE))
        assertTrue(code.contains("import type { ProColumns } from '@ant-design/pro-components';"))
        assertTrue(code.contains("export const userColumns: ProColumns<UserRecord> = ["))
        assertTrue(code.contains("valueType: 'digit'"))
        assertTrue(code.contains("valueType: 'dateTime'"))
        assertTrue(code.contains("valueEnum: { true: { text: '是' }, false: { text: '否' } }"))
    }

    @Test
    fun `JavaScript 模式不产生类型标注与接口`() {
        val code = AntDesignColumns.render(table, AntColumnOptions(typescript = false))
        assertFalse(code.contains("import type"))
        assertFalse(code.contains("interface UserRecord"))
        assertTrue(code.contains("export const userColumns = ["))
        assertTrue(code.contains("render: (value) => value ?"))
    }

    @Test
    fun `关闭 Record 接口时用通用 Record 类型`() {
        val code = AntDesignColumns.render(table, AntColumnOptions(includeRecordType = false))
        assertFalse(code.contains("interface UserRecord"))
        assertTrue(code.contains("ColumnsType<Record<string, unknown>>"))
    }

    @Test
    fun `可关闭 sorter 与空值 render`() {
        val code = AntDesignColumns.render(table, AntColumnOptions(sorter = false, renderEmpty = false))
        assertFalse(code.contains("sorter: true"))
        assertFalse(code.contains("render:"))
    }

    // ------------------------------------------------------------------ 多表与转义

    @Test
    fun `多表生成各自独立的 columns 常量`() {
        val other = table.copy(tableName = "sys_role", entityName = "SysRoleDO", baseName = "Role")
        val code = AntDesignColumns.renderAll(listOf(table, other))
        assertTrue(code.contains("export const userColumns"))
        assertTrue(code.contains("export const roleColumns"))
    }

    @Test
    fun `标题里的单引号与反斜杠被转义`() {
        val tricky = table.copy(
            columns = listOf(column("note", "note", comment = "Bob's \\ 备注"))
        )
        val code = AntDesignColumns.render(tricky)
        assertTrue(code.contains("title: 'Bob\\'s \\\\ 备注'"))
    }

    @Test
    fun `空字段选择生成空数组`() {
        val code = AntDesignColumns.render(table, selectedColumnNames = emptySet())
        assertTrue(code.contains("export const userColumns: ColumnsType<UserRecord> = [\n];"))
    }
}
