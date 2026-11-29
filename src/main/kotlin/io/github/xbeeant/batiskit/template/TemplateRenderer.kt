package io.github.xbeeant.batiskit.template

// ------------------------------------------------------------------ 渲染

internal class Renderer(
    private val scope: MutableMap<String, Any?>,
    private val out: StringBuilder,
    private val warnings: MutableList<String>,
    private val template: Template
) {

    fun renderNodes(nodes: List<Node>) {
        nodes.forEach { node ->
            when (node) {
                is Text -> out.append(node.text)
                is Ref -> out.append(stringify(evaluate(node.expr)))
                is If -> renderIf(node)
                is ForEach -> renderForEach(node)
                is Assign -> scope[node.name] = evaluate(node.value)
            }
        }
    }

    private fun renderIf(node: If) {
        node.branches.forEach { (condition, body) ->
            if (truthy(evaluate(condition))) {
                renderNodes(body)
                return
            }
        }
        node.elseBody?.let { renderNodes(it) }
    }

    private fun renderForEach(node: ForEach) {
        val items = toIterable(evaluate(node.source))
        val previous = scope["foreach"]
        items.forEachIndexed { index, item ->
            scope[node.varName] = item
            scope["foreach"] = mapOf(
                "index" to index,
                "count" to index + 1,
                "first" to (index == 0),
                "last" to (index == items.size - 1)
            )
            renderNodes(node.body)
        }
        // 循环变量用完即弃，避免影响后续同名引用
        scope.remove(node.varName)
        if (previous == null) scope.remove("foreach") else scope["foreach"] = previous
    }

    private fun evaluate(expr: Expr): Any? = when (expr) {
        is Literal -> when (val value = expr.value) {
            // 双引号字符串的插值：直接用当前作用域渲染，不再复制一份
            is Nested -> StringBuilder().also { value.template.appendTo(scope, it, warnings) }.toString()
            else -> value
        }
        is RefExpr -> evaluateRef(expr)
        is Unary -> when (expr.op) {
            "!" -> !truthy(evaluate(expr.operand))
            "-" -> -(toNumber(evaluate(expr.operand)) ?: 0L)
            else -> null
        }

        is Binary -> evaluateBinary(expr)
    }

    private fun evaluateRef(expr: RefExpr): Any? {
        if (!scope.containsKey(expr.name)) {
            warnings += "第 ${template.lineOf(expr.offset)} 行：未定义的变量 \$${expr.name}"
            return null
        }
        var current = scope[expr.name]
        expr.steps.forEach { step ->
            current = applyStep(current, step)
        }
        return current
    }

    private fun applyStep(value: Any?, step: Step): Any? = when (step) {
        is Prop -> property(value, step.name)
        is Index -> when (value) {
            is List<*> -> toNumber(evaluate(step.expr))?.toInt()?.let { value.getOrNull(it) }
            is Map<*, *> -> value[evaluate(step.expr)]
            else -> null
        }

        is Call -> call(value, step.name, step.args.map { evaluate(it) })
    }

    private fun property(value: Any?, name: String): Any? = when (value) {
        is Map<*, *> -> value[name]
        is List<*> -> when (name) {
            "size", "length" -> value.size
            "isEmpty" -> value.isEmpty()
            else -> null
        }

        is String -> when (name) {
            "length", "size" -> value.length
            "isEmpty" -> value.isEmpty()
            else -> null
        }

        else -> null
    }

    private fun call(value: Any?, name: String, args: List<Any?>): Any? {
        if (value is Map<*, *>) {
            val fn = value[name]
            if (fn is TemplateFunction) {
                return fn.call(args)
            }
        }
        // 常用字符串 / 集合方法，模板里做小加工时不必再往模型里塞函数
        return when (value) {
            is String -> when (name) {
                "trim" -> value.trim()
                "toUpperCase" -> value.uppercase()
                "toLowerCase" -> value.lowercase()
                "length", "size" -> value.length
                "isEmpty" -> value.isEmpty()
                "isNotEmpty" -> value.isNotEmpty()
                "contains" -> value.contains(stringify(args.getOrNull(0)))
                "startsWith" -> value.startsWith(stringify(args.getOrNull(0)))
                "endsWith" -> value.endsWith(stringify(args.getOrNull(0)))
                "replace" -> value.replace(
                    stringify(args.getOrNull(0)),
                    stringify(args.getOrNull(1))
                )

                "substring" -> {
                    val from = toNumber(args.getOrNull(0))?.toInt() ?: return null
                    val to = toNumber(args.getOrNull(1))?.toInt()
                    if (to == null) value.substring(from) else value.substring(from, to)
                }

                "cap" -> value.replaceFirstChar { it.uppercaseChar() }
                "uncap" -> value.replaceFirstChar { it.lowercaseChar() }
                else -> null
            }

            is List<*> -> when (name) {
                "size", "length" -> value.size
                "isEmpty" -> value.isEmpty()
                "isNotEmpty" -> value.isNotEmpty()
                "contains" -> value.contains(args.getOrNull(0))
                "join" -> {
                    val sep = stringify(args.getOrNull(0))
                    value.joinToString(sep) { stringify(it) }
                }

                else -> null
            }

            else -> null
        }
    }

    private fun evaluateBinary(expr: Binary): Any? {
        // 短路
        if (expr.op == "&&") {
            return truthy(evaluate(expr.left)) && truthy(evaluate(expr.right))
        }
        if (expr.op == "||") {
            return truthy(evaluate(expr.left)) || truthy(evaluate(expr.right))
        }
        val left = evaluate(expr.left)
        val right = evaluate(expr.right)
        return when (expr.op) {
            "==" -> equalsValue(left, right)
            "!=" -> !equalsValue(left, right)
            "+" -> if (left is String || right is String) {
                stringify(left) + stringify(right)
            } else {
                arithmetic(left, right) { a, b -> a + b }
            }

            "-" -> arithmetic(left, right) { a, b -> a - b }
            "*" -> arithmetic(left, right) { a, b -> a * b }
            "/" -> arithmetic(left, right) { a, b -> if (b == 0L) 0L else a / b }
            "<" -> compare(left, right) < 0
            "<=" -> compare(left, right) <= 0
            ">" -> compare(left, right) > 0
            ">=" -> compare(left, right) >= 0
            else -> null
        }
    }

    private fun arithmetic(left: Any?, right: Any?, op: (Long, Long) -> Long): Any? {
        val a = toNumber(left) ?: return null
        val b = toNumber(right) ?: return null
        return op(a, b)
    }

    private fun compare(left: Any?, right: Any?): Int {
        val a = toNumber(left)
        val b = toNumber(right)
        if (a != null && b != null) {
            return a.compareTo(b)
        }
        return stringify(left).compareTo(stringify(right))
    }

    private fun equalsValue(left: Any?, right: Any?): Boolean {
        if (left == null || right == null) {
            return left == null && right == null
        }
        val a = toNumber(left)
        val b = toNumber(right)
        if (a != null && b != null) {
            return a == b
        }
        return if (left is String || right is String) {
            stringify(left) == stringify(right)
        } else {
            left == right
        }
    }

    private fun stringify(value: Any?): String = value?.toString() ?: ""

    private fun toIterable(value: Any?): List<Any?> = when (value) {
        null -> emptyList()
        is List<*> -> value
        is Collection<*> -> value.toList()
        is Array<*> -> value.toList()
        is Map<*, *> -> value.entries.toList()
        else -> listOf(value)
    }

    private fun toNumber(value: Any?): Long? = when (value) {
        is Number -> value.toLong()
        is String -> value.toLongOrNull()
        is Boolean -> if (value) 1L else 0L
        else -> null
    }

    private fun truthy(value: Any?): Boolean = when (value) {
        null -> false
        is Boolean -> value
        is String -> value.isNotEmpty()
        is Number -> value.toLong() != 0L
        is Collection<*> -> value.isNotEmpty()
        is Map<*, *> -> value.isNotEmpty()
        is Array<*> -> value.isNotEmpty()
        else -> true
    }
}
