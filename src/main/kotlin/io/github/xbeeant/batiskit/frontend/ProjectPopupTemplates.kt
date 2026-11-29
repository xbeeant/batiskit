package io.github.xbeeant.batiskit.frontend

import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 工程内的弹窗模板：项目根下 `.batiskit/popup/` 目录（兼容 `.batiskit/templates/popup/`）里的 .tpl 文件。
 *
 * 与工程代码模板 `.batiskit/templates/` 下各方案目录里的 .tpl 一样随工程进版本库、团队共享；
 * 区别是这里的模板不写工程文件，只渲染成剪贴板文本并在预览弹窗里多占一个标签页。
 *
 * 一个文件 = 一个弹窗产物。`id` 与内置模板相同就覆盖那一个标签页的内容，
 * 新 `id` 则新增标签页。`---` 头部可以写 `id` / `tab` / `name` / `hint` / `order` / `enabled`，
 * 也可以完全不写（此时 id 取文件名、标签名取 id、整个文件都是正文）。
 *
 * 扫描用文件名 + 大小 + mtime 做指纹缓存：弹窗每次勾选变化都会重渲染，
 * 但只有模板真被改动才重新读盘解析。
 */
data class ProjectPopupDefinition(
    val id: String,
    val tab: String?,
    val hint: String?,
    val order: Int,
    val enabled: Boolean,
    /** 相对项目根的路径，报错与模板名里用它定位 */
    val path: String,
    val body: String,
)

object ProjectPopupTemplates {

    /** 相对项目根的弹窗模板目录（首选） */
    const val DIR = ".batiskit/popup"

    /** 与工程代码模板同根时的兼容目录 */
    const val LEGACY_DIR = ".batiskit/templates/popup"

    private val KEYS = setOf("id", "tab", "name", "hint", "order", "enabled")

    /** 一次扫描：按 order / id 排好的定义；`errors` 说明哪个文件为何被跳过 */
    class Scan(
        val definitions: List<ProjectPopupDefinition> = emptyList(),
        val errors: Map<String, String> = emptyMap(),
    )

    private val EMPTY = Scan()
    private class Entry(val fingerprint: List<String>, val scan: Scan)
    private val cache = ConcurrentHashMap<String, Entry>()

    /** 工程内所有弹窗模板目录（不保证存在），首选目录在前 */
    fun dirsOf(basePath: String): List<File> = listOf(File(basePath, DIR), File(basePath, LEGACY_DIR))

    /** `null` / 空 / 目录不存在都返回空结果，不是错误 */
    fun scan(basePath: String?): Scan {
        if (basePath.isNullOrBlank()) return EMPTY
        val files = dirsOf(basePath).flatMap { dir ->
            dir.listFiles().orEmpty()
                .filter { it.isFile && it.extension == "tpl" && !it.name.startsWith(".") }
                .sortedBy { it.name }
        }
        if (files.isEmpty()) {
            cache.remove(basePath)
            return EMPTY
        }
        val fingerprint = files.map { "${it.path}\u0000${it.length()}\u0000${it.lastModified()}" }
        val cached = cache[basePath]
        if (cached != null && cached.fingerprint == fingerprint) return cached.scan
        return parse(files, basePath).also { cache[basePath] = Entry(fingerprint, it) }
    }

    /** 模板在 IDE 之外被替换、mtime 又恰好没变时兜底 */
    fun invalidate(basePath: String? = null) {
        if (basePath == null) cache.clear() else cache.remove(basePath)
    }

    private fun parse(files: List<File>, basePath: String): Scan {
        val errors = LinkedHashMap<String, String>()
        val definitions = mutableListOf<ProjectPopupDefinition>()
        val usedIds = HashSet<String>()

        files.forEach { file ->
            val path = file.relativeTo(File(basePath)).path.replace(File.separatorChar, '/')
            val text = try {
                file.readText(Charsets.UTF_8)
            } catch (e: Exception) {
                errors[path] = "读取失败：${e.message}"
                return@forEach
            }
            val header = LinkedHashMap<String, String>()
            val body: String
            val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
            val lines = normalized.split('\n')
            if (lines.firstOrNull()?.trim() == "---") {
                var end = -1
                for (index in 1 until lines.size) {
                    val line = lines[index]
                    if (line.trim() == "---") {
                        end = index
                        break
                    }
                    if (line.isBlank() || line.trimStart().startsWith("#")) continue
                    val colon = line.indexOf(':')
                    if (colon <= 0) {
                        errors[path] = "第 ${index + 1} 行的头部声明不是 key: value 形式"
                        return@forEach
                    }
                    val key = line.substring(0, colon).trim()
                    if (key !in KEYS) {
                        errors[path] = "第 ${index + 1} 行出现未知的头部字段 $key（可用：${KEYS.joinToString(", ")}）"
                        return@forEach
                    }
                    header[key] = line.substring(colon + 1).trim().replace(Regex("""\s+#.*$"""), "")
                }
                if (end < 0) {
                    errors[path] = "模板头部没有结束标记 ---"
                    return@forEach
                }
                body = lines.drop(end + 1).joinToString("\n")
            } else {
                body = normalized
            }

            val id = header["id"]?.trim().orEmpty().ifBlank { file.nameWithoutExtension }
            if (id.any { it.isWhitespace() }) {
                errors[path] = "弹窗模板 id 不能包含空白：${id}"
                return@forEach
            }
            val order = header["order"]?.toIntOrNull()
            if (header.containsKey("order") && order == null) {
                errors[path] = "order 必须是整数，实际是 ${header["order"]}"
                return@forEach
            }
            val enabled = when (header["enabled"]?.trim()?.lowercase().orEmpty().ifBlank { "true" }) {
                "true" -> true
                "false" -> false
                else -> {
                    errors[path] = "enabled 只能是 true / false"
                    return@forEach
                }
            }
            if (!enabled) return@forEach
            if (!usedIds.add(id)) {
                errors[path] = "已有 id 为 $id 的弹窗模板，这一份被忽略"
                return@forEach
            }
            definitions += ProjectPopupDefinition(
                id = id,
                tab = header["tab"]?.trim()?.ifBlank { null } ?: header["name"]?.trim()?.ifBlank { null },
                hint = header["hint"]?.trim()?.ifBlank { null },
                order = order ?: 100,
                enabled = enabled,
                path = path,
                body = body,
            )
        }

        return Scan(
            definitions.sortedWith(compareBy({ it.order }, { it.id })),
            errors,
        )
    }
}
