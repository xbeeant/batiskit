package io.github.xbeeant.batiskit.frontend

import io.github.xbeeant.batiskit.model.ColumnInfo
import io.github.xbeeant.batiskit.model.JavaType
import io.github.xbeeant.batiskit.model.TableInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** 工程内弹窗模板的发现、覆盖与渲染（纯逻辑，不需要 IDE 容器） */
class ProjectPopupTemplatesTest {

    private val root: File = Files.createTempDirectory("batiskit-popup").toFile()

    @After
    fun cleanUp() {
        root.deleteRecursively()
    }

    private fun write(dir: String, name: String, text: String): File =
        File(root, "$dir/$name").apply {
            parentFile.mkdirs()
            writeText(text)
        }

    private val model by lazy {
        FrontendModel.build(
            listOf(
                TableInfo(
                    tableName = "sys_user", entityName = "SysUserDO", comment = "用户表", baseName = "User",
                    columns = listOf(
                        ColumnInfo(
                            "user_name", "userName", "varchar(64)", JavaType("String", null, "VARCHAR"),
                            "用户名", false, false, false,
                        ),
                    ),
                ),
            ),
        )
    }

    // ---------------------------------------------------------------- 扫描

    @Test
    fun `工程弹窗模板目录不存在时返回空结果`() {
        assertEquals(0, ProjectPopupTemplates.scan(root.path).definitions.size)
        assertTrue(ProjectPopupTemplates.scan(null).definitions.isEmpty())
        assertTrue(ProjectPopupTemplates.scan("").errors.isEmpty())
    }

    @Test
    fun `无头模板用文件名作 id 并保留全文`() {
        write(ProjectPopupTemplates.DIR, "custom.tpl", "hello from project\n")
        val definition = ProjectPopupTemplates.scan(root.path).definitions.single()
        assertEquals("custom", definition.id)
        assertNull(definition.tab) // 没写 tab 时由目录清单回退到 id，便于覆盖内置标签名
        assertEquals("hello from project\n", definition.body)
        assertEquals(".batiskit/popup/custom.tpl", definition.path)
    }

    @Test
    fun `头部字段可用于命名排序和禁用`() {
        write(
            ProjectPopupTemplates.DIR, "b.tpl",
            "---\nid: custom.b\ntab: 自定义 B\nhint: 工程自定义\norder: 5\n---\nsecond",
        )
        write(
            ProjectPopupTemplates.DIR, "a.tpl",
            "---\n# 注释\nid: custom.a\nname: 自定义 A\norder: 20\n---\nfirst",
        )
        write(ProjectPopupTemplates.DIR, "off.tpl", "---\nid: off\nenabled: false\n---\nno")
        val scan = ProjectPopupTemplates.scan(root.path)
        assertTrue(scan.errors.isEmpty())
        assertEquals(listOf("custom.b", "custom.a"), scan.definitions.map { it.id })
        assertEquals("自定义 B", scan.definitions.first().tab)
        assertEquals("工程自定义", scan.definitions.first().hint)
    }

    @Test
    fun `兼容目录也能被扫描且隐藏文件被忽略`() {
        write(ProjectPopupTemplates.LEGACY_DIR, "legacy.tpl", "legacy body")
        write(ProjectPopupTemplates.DIR, ".hidden.tpl", "hidden body")
        val scan = ProjectPopupTemplates.scan(root.path)
        assertEquals(listOf("legacy"), scan.definitions.map { it.id })
    }

    @Test
    fun `坏头部只影响自己且重复 id 报错`() {
        write(ProjectPopupTemplates.DIR, "bad.tpl", "---\nid: bad\nunknown: x\n---\nbody")
        write(ProjectPopupTemplates.DIR, "dup1.tpl", "---\nid: dup\n---\nfirst")
        write(ProjectPopupTemplates.DIR, "dup2.tpl", "---\nid: dup\n---\nsecond")
        write(ProjectPopupTemplates.DIR, "ok.tpl", "fine")
        val scan = ProjectPopupTemplates.scan(root.path)
        assertEquals(listOf("dup", "ok"), scan.definitions.map { it.id }.sorted())
        assertEquals(2, scan.errors.size)
        assertTrue(scan.errors.values.any { it.contains("未知的头部字段 unknown") })
        assertTrue(scan.errors.values.any { it.contains("这一份被忽略") })
    }

    @Test
    fun `指纹缓存感知外部改动和模板目录清空`() {
        val file = write(ProjectPopupTemplates.DIR, "custom.tpl", "old")
        assertEquals("old", ProjectPopupTemplates.scan(root.path).definitions.single().body)
        file.writeText("new")
        file.setLastModified(file.lastModified() + 1000)
        assertEquals("new", ProjectPopupTemplates.scan(root.path).definitions.single().body)
        file.delete()
        assertEquals(0, ProjectPopupTemplates.scan(root.path).definitions.size)
    }

    // ---------------------------------------------------------------- 弹窗接入

    @Test
    fun `工程模板新增标签页且同 id 覆盖内置内容`() {
        write(ProjectPopupTemplates.DIR, "extra.tpl", "custom output")
        write(ProjectPopupTemplates.DIR, "override.tpl", "---\nid: ${PopupTemplates.ANTD}\n---\noverridden antd")
        val catalog = PopupTemplates.catalog(root.path)
        assertEquals(4, catalog.entries.size)
        assertTrue(catalog.errors.isEmpty())
        assertEquals("extra", catalog.entries.last().tab)
        assertEquals("custom output", PopupTemplates.render("extra", model, basePath = root.path).text)
        assertEquals(
            "overridden antd",
            PopupTemplates.render(PopupTemplates.ANTD, model, basePath = root.path).text.trim(),
        )
        assertEquals(PopupTemplateOrigin.PROJECT, catalog.entries.first { it.id == PopupTemplates.ANTD }.origin)
    }

    @Test
    fun `工程模板优先级高于用户模板且用户模板仍覆盖未定义的内置模板`() {
        write(ProjectPopupTemplates.DIR, "user.tpl", "---\nid: ${PopupTemplates.NEXUS_JSON}\n---\nfrom project")
        val user = mapOf(PopupTemplates.NEXUS_JSON to "from user")
        assertEquals("from project", PopupTemplates.render(PopupTemplates.NEXUS_JSON, model, user, root.path).text)
        assertEquals("from user", PopupTemplates.render(PopupTemplates.NEXUS_JSON, model, user).text.trim())
    }

    @Test
    fun `工程里重定义 nexus 字段块会同时影响 JSON 与 TS`() {
        val fragment = "\"custom\": { \"type\": \"string\", \"widget\": \"input\" }"
        write(
            ProjectPopupTemplates.DIR, "properties.tpl",
            "---\nid: ${PopupTemplates.NEXUS_PROPERTIES}\n---\n$fragment",
        )
        val json = PopupTemplates.render(PopupTemplates.NEXUS_JSON, model, basePath = root.path).text
        val ts = PopupTemplates.render(PopupTemplates.NEXUS_TS, model, basePath = root.path).text
        assertTrue(json.contains(fragment))
        assertTrue(ts.contains(fragment))
        assertFalse(json.contains("\"userName\""))
        assertFalse(PopupTemplates.catalog(root.path).entries.any { it.id == PopupTemplates.NEXUS_PROPERTIES })
    }

    @Test
    fun `扫描错误会带到目录清单里供弹窗提示`() {
        write(ProjectPopupTemplates.DIR, "bad.tpl", "---\nid: bad\nbad key: x\n---\nbody")
        val catalog = PopupTemplates.catalog(root.path)
        assertEquals(3, catalog.entries.size)
        assertTrue(catalog.errors.values.any { it.contains("第 3 行") })
    }
}
