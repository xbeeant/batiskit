package io.github.xbeeant.batiskit.frontend

import io.github.xbeeant.batiskit.model.ColumnInfo
import io.github.xbeeant.batiskit.model.JavaType
import io.github.xbeeant.batiskit.model.TableInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 弹窗模板（Ant Design Columns + nexus-form-engine Schema）的纯逻辑测试 */
class FrontendTemplatesTest {

    private fun column(
        name: String,
        field: String,
        dbType: String = "varchar(64)",
        javaType: String = "String",
        jdbcType: String = "VARCHAR",
        comment: String = "",
        nullable: Boolean = false,
        autoIncrement: Boolean = false,
    ) = ColumnInfo(name, field, dbType, JavaType(javaType, null, jdbcType), comment, false, autoIncrement, nullable)

    private val table = TableInfo(
        tableName = "sys_user", entityName = "SysUserDO", comment = "用户表", baseName = "User",
        columns = listOf(
            column("id", "id", "bigint", "Long", "BIGINT", "主键", autoIncrement = true),
            column("user_name", "userName", "varchar(64)", "String", "VARCHAR", "用户名"),
            column("email", "email", "varchar(128)", "String", "VARCHAR", "邮箱"),
            column("create_time", "createTime", "datetime", "LocalDateTime", "TIMESTAMP", "创建时间", nullable = true),
            column("enabled", "enabled", "tinyint(1)", "Boolean", "BOOLEAN", "是否启用"),
            column("remark", "remark", "text", "String", "VARCHAR", "备注"),
        ),
    )

    private fun render(id: String, options: FrontendOptions = FrontendOptions()): String {
        val result = PopupTemplates.render(id, FrontendModel.build(listOf(table), options))
        assertTrue("模板渲染告警：$id ${result.warnings}", result.warnings.isEmpty())
        return result.text
    }

    // ---------------------------------------------------------------- 模板注册

    @Test
    fun `每个弹窗模板都能从资源加载并渲染`() {
        PopupTemplates.ALL.forEach { template ->
            assertTrue(template.resource, PopupTemplates.builtin(template).isNotBlank())
            val result = PopupTemplates.render(template.id, FrontendModel.build(listOf(table)))
            assertTrue("${template.id} 渲染告警：${result.warnings}", result.warnings.isEmpty())
            assertTrue(template.id, result.text.isNotBlank())
        }
    }

    @Test
    fun `用户模板覆盖会去掉 front-matter`() {
        val text = PopupTemplates.stripFrontMatter("---\nid: x\nname: y\n---\nhello \$x")
        assertEquals("hello \$x", text)
        assertEquals("plain", PopupTemplates.stripFrontMatter("plain"))
        val overridden = PopupTemplates.render(
            PopupTemplates.NEXUS_JSON,
            FrontendModel.build(listOf(table)),
            mapOf(PopupTemplates.NEXUS_JSON to "overridden"),
        )
        assertEquals("overridden", overridden.text.trim())
    }

    // ---------------------------------------------------------------- Nexus Schema

    @Test
    fun `生成的 Nexus Schema 是合法 JSON 且遵循 NexusSchema 根节点`() {
        val json = render(PopupTemplates.NEXUS_JSON)
        JsonChecker(json).check()
        assertTrue(json.contains("\"type\": \"object\""))
        assertTrue(json.contains("\"displayType\": \"row\""))
        assertTrue(json.contains("\"labelWidth\": 110"))
        assertTrue(json.contains("\"widget\": \"\""))
        assertTrue(json.contains("\"type\": \"card\""))
        assertTrue(json.contains("\"sys_user\": {")) // card 布局的 key 是数据库表名
    }

    @Test
    fun `字段类型与控件来自 nexus-form-engine 已注册的名字`() {
        val json = render(PopupTemplates.NEXUS_JSON)
        assertTrue(json.contains("\"widget\": \"number\""))       // bigint -> 数字输入
        assertTrue(json.contains("\"widget\": \"input\""))        // varchar -> 输入框
        assertTrue(json.contains("\"widget\": \"dateString\""))   // datetime -> 字符串日期
        assertTrue(json.contains("\"widget\": \"switch\""))       // boolean -> 开关
        assertTrue(json.contains("\"widget\": \"textarea\""))     // text -> 多行文本
        assertTrue(json.contains("\"type\": \"integer\""))        // Long -> integer
        assertTrue(json.contains("\"type\": \"boolean\""))
    }

    @Test
    fun `NOT NULL 字段生成 required 且长度与邮箱约束来自列定义`() {
        val json = render(PopupTemplates.NEXUS_JSON)
        assertTrue(json.contains("\"required\": true"))
        assertEquals(4, Regex("\"required\": true").findAll(json).count()) // 自增主键与可空字段不要求
        assertTrue(json.contains("\"max\": 64"))
        assertTrue(json.contains("\"max\": 128"))
        assertTrue(json.contains("\\.")) // email pattern 里的转义点
    }

    @Test
    fun `标题与占位符使用列注释并做了 JSON 转义`() {
        val tricky = table.copy(
            columns = listOf(column("note", "note", comment = "Bob's \"备注\"\n第二行")),
        )
        val result = PopupTemplates.render(
            PopupTemplates.NEXUS_JSON,
            FrontendModel.build(listOf(tricky)),
        )
        assertTrue(result.warnings.isEmpty())
        assertTrue(result.text.contains("\"title\": \"Bob's \\\"备注\\\"\\n第二行\""))
        assertTrue(JsonChecker(result.text).check())
    }

    @Test
    fun `平铺模式把字段直接放到根 properties 并且 JSON 合法`() {
        val json = render(PopupTemplates.NEXUS_JSON, FrontendOptions(cardLayout = false))
        assertFalse(json.contains("\"type\": \"card\""))
        assertTrue(json.contains("\"userName\": {"))
        assertTrue(JsonChecker(json).check())
    }

    @Test
    fun `关闭校验与字符串日期后不再产出约束且控件切回 date`() {
        val json = render(
            PopupTemplates.NEXUS_JSON,
            FrontendOptions(validation = false, dateAsString = false),
        )
        assertFalse(json.contains("\"required\""))
        assertFalse(json.contains("\"max\":"))
        assertFalse(json.contains("\"pattern\":"))
        assertTrue(json.contains("\"widget\": \"date\""))
        assertTrue(JsonChecker(json).check())
    }

    @Test
    fun `TS 模式复用同一份 properties 且带 NexusSchema 类型`() {
        val ts = render(PopupTemplates.NEXUS_TS)
        assertTrue(ts.startsWith("import type { NexusSchema } from '@xbeeant/form-engine';"))
        assertTrue(ts.contains("export const userSchema: NexusSchema = {"))
        assertTrue(ts.contains("\"userName\": {"))
        assertTrue(ts.trimEnd().endsWith("};"))
        assertFalse(ts.contains("\${"))
    }

    @Test
    fun `多表生成仍然合法且共用一份 schema 常量`() {
        val role = table.copy(tableName = "sys_role", entityName = "SysRoleDO", baseName = "Role")
        val model = FrontendModel.build(listOf(table, role))
        val json = PopupTemplates.render(PopupTemplates.NEXUS_JSON, model)
        assertTrue(json.warnings.isEmpty())
        assertTrue(JsonChecker(json.text).check())
        assertEquals("formSchema", model["schemaName"])
    }

    // ---------------------------------------------------------------- 极简 JSON 校验器

    /** 只为校验插件产出的 JSON 语法，不引入额外测试依赖 */
    private class JsonChecker(private val text: String) {
        private var pos = 0

        fun check(): Boolean {
            value()
            skip()
            require(pos == text.length) { "末尾有额外字符：$pos" }
            return true
        }

        private fun skip() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        private fun expect(c: Char) {
            skip()
            require(pos < text.length && text[pos] == c) { "期望 $c，实际 ${text.getOrNull(pos)} @$pos" }
            pos++
        }

        private fun value() {
            skip()
            require(pos < text.length) { "值缺失 @$pos" }
            when (text[pos]) {
                '{' -> {
                    pos++
                    skip()
                    if (text.getOrNull(pos) == '}') {
                        pos++
                        return
                    }
                    while (true) {
                        string()
                        expect(':')
                        value()
                        skip()
                        if (text.getOrNull(pos) == ',') {
                            pos++
                            continue
                        }
                        expect('}')
                        return
                    }
                }
                '[' -> {
                    pos++
                    skip()
                    if (text.getOrNull(pos) == ']') {
                        pos++
                        return
                    }
                    while (true) {
                        value()
                        skip()
                        if (text.getOrNull(pos) == ',') {
                            pos++
                            continue
                        }
                        expect(']')
                        return
                    }
                }
                '"' -> string()
                else -> {
                    val rest = text.substring(pos)
                    val token = Regex("^(true|false|null|-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?)")
                        .find(rest)?.value ?: throw IllegalArgumentException("非法值 @$pos：${rest.take(20)}")
                    pos += token.length
                }
            }
        }

        private fun string() {
            expect('"')
            while (pos < text.length) {
                when (val c = text[pos++]) {
                    '"' -> return
                    '\\' -> {
                        require(pos < text.length) { "字符串转义未结束 @$pos" }
                        if (text[pos++] == 'u') {
                            repeat(4) { require(pos < text.length && (text[pos].isDigit() || text[pos] in 'a'..'f' || text[pos] in 'A'..'F')) { "非法 unicode 转义" }; pos++ }
                        }
                    }
                    else -> require(c.code >= 0x20) { "字符串里有裸控制字符 @$pos" }
                }
            }
            throw IllegalArgumentException("字符串未闭合")
        }
    }
}
