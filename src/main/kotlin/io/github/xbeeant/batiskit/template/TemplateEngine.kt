package io.github.xbeeant.batiskit.template

import java.util.concurrent.ConcurrentHashMap

/**
 * 模板语法错误的定位信息：模板名 + 行列 + 原因。
 *
 * 用户自己写模板时，报错必须能指到具体位置，否则「模板渲染失败」等于没报。
 */
class TemplateException(
    val templateName: String,
    val line: Int,
    val column: Int,
    val reason: String
) : RuntimeException("$templateName:$line:$column $reason")

/** 模板里可调用的函数（由模型注入，例如 `$util.param($c)`） */
fun interface TemplateFunction {
    fun call(args: List<Any?>): Any?
}

/**
 * 轻量模板引擎：Velocity 语法的一个子集，零第三方依赖。
 *
 * 支持的语法：
 *  - 引用：`$name`、`$name.prop`、`$list.size()`、`${name}`、`$obj.method($arg)`
 *  - 大括号占位符：`{Model}`、`{pkg.entity}`、`{fields}` —— 编译前降级成 `${...}`，
 *    只认 [TemplatePlaceholders.NAMES] 里的词表，`/{id}`、`#{key}` 这类原样保留
 *  - 指令：`#if(...)` / `#elseif(...)` / `#else` / `#end`
 *          `#foreach($c in $list)` / `#end`（循环内可用 `$foreach.index` / `$foreach.count` /
 *          `$foreach.first` / `$foreach.last`）
 *          `#set($x = ...)`
 *  - 注释：`## 行注释`、`#* 块注释 *#`
 *  - 原样输出：`#[[ ... ]]#`（里面不解析任何语法，写 JS/CSS 模板时用）
 *  - 转义：`\$`、`\#`、`\\`
 *
 * 表达式：`+ - * /`（`+` 在任一侧是字符串时做拼接）、`== != < <= > >=`、`&& || !`、括号、字符串字面量、
 * 数字、布尔、null。真值判定与 Velocity 一致：null / false / 空串 / 空集合 / 0 为假。
 *
 * 未定义的变量输出空串而不是抛异常（Velocity 语义），但会记录在 [render] 的 warnings 里，
 * 便于把「模板写错了」和「这段本来就没有值」区分开。
 */
class Template private constructor(
    private val nodes: List<Node>,
    private val lineStarts: IntArray
) {

    companion object {

        /** 缓存上限：用户反复改同一份模板时不让它无限长（超了整表清空，重建代价很低） */
        private const val MAX_CACHED = 256

        /** 编译结果缓存：键是「模板名 + 源码 + 大括号词表」，用内容相等而不是 hashCode，避免撞键 */
        private val CACHE = ConcurrentHashMap<Key, Template>()

        private data class Key(val name: String, val source: String, val names: Set<String>)

        /**
         * 编译模板；结果按「源码 + 词表」缓存（内置模板每次生成都编译代价太高）。
         *
         * @param names 大括号占位符认可的根名字，传 [TemplatePlaceholders.namesOf] 的结果；
         *              不传时只用兜底词表（模板还没建模型、只做语法校验的场景）
         */
        fun compile(
            source: String,
            name: String = "template",
            names: Set<String> = TemplatePlaceholders.NAMES
        ): Template {
            val key = Key(name, source, names)
            CACHE[key]?.let { return it }
            // 大括号占位符先降级成 `${...}`：引擎只认一种引用语法，模板作者两种都能写
            val parser = Parser(TemplatePlaceholders.lower(source, names), name, names)
            val created = Template(parser.parse(), parser.lineStarts)
            if (CACHE.size >= MAX_CACHED) {
                CACHE.clear()
            }
            // 并发下可能有人先塞了同一份，那就用它的（两者内容必然一致）
            return CACHE.putIfAbsent(key, created) ?: created
        }
    }

    /**
     * 渲染模板。
     *
     * @param overlay 只对本次渲染可见、且优先于 [model] 的追加变量（例如按 output 路径推出的 `package`）。
     *                传这个参数比自己 `HashMap(model)` 复制一份再塞进去省一次复制——调用方的模型也不被改动。
     */
    fun render(model: Map<String, Any?>, overlay: Map<String, Any?> = emptyMap()): RenderResult {
        val scope = HashMap<String, Any?>(model.size + overlay.size)
        scope.putAll(model)
        scope.putAll(overlay)
        val out = StringBuilder()
        val warnings = mutableListOf<String>()
        appendTo(scope, out, warnings)
        return RenderResult(out.toString(), warnings)
    }

    /**
     * 在既有作用域里就地渲染，结果追加到 [out]。
     *
     * 双引号字符串的插值（`"${cfg.basePackage}.model.${entity}"`）走这里：不复制整份作用域，
     * 告警也回归同一个列表——否则字符串里写错变量名会静悄悄地渲染成空串。
     */
    internal fun appendTo(scope: MutableMap<String, Any?>, out: StringBuilder, warnings: MutableList<String>) {
        Renderer(scope, out, warnings, this).renderNodes(nodes)
    }

    /** 渲染时出现的问题都不会中断渲染，收集起来交给调用方展示 */
    class RenderResult(val text: String, val warnings: List<String>) {
        val hasWarnings: Boolean get() = warnings.isNotEmpty()
    }

    internal fun lineOf(offset: Int): Int = lineOf(lineStarts, offset)
}

/** 偏移量 → 行号（从 1 开始）：在每行起始偏移上二分。解析报错与渲染告警共用 */
internal fun lineOf(lineStarts: IntArray, offset: Int): Int {
    var low = 0
    var high = lineStarts.size - 1
    while (low < high) {
        val mid = (low + high + 1) / 2
        if (lineStarts[mid] <= offset) low = mid else high = mid - 1
    }
    return low + 1
}
