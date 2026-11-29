package io.github.xbeeant.batiskit.template

// ------------------------------------------------------------------ 解析

internal class Parser(
    private val source: String,
    private val name: String,
    private val names: Set<String>
) {

    private var pos = 0

    /** 每行起始偏移，报错时把偏移量换成行列号；解析与报错共用这一份，不重复扫源码 */
    val lineStarts: IntArray = run {
        val starts = mutableListOf(0)
        source.forEachIndexed { index, c ->
            if (c == '\n') starts += index + 1
        }
        starts.toIntArray()
    }

    fun parse(): List<Node> {
        val result = parseBlock(emptySet())
        if (result.terminator != null) {
            // 多余的 #end / #else：语法错误
            fail(result.terminatorOffset, "多余的 #${result.terminator}")
        }
        return result.nodes
    }

    private class BlockResult(val nodes: List<Node>, val terminator: String?, val terminatorOffset: Int)

    private fun parseBlock(stopOn: Set<String>): BlockResult {
        val nodes = mutableListOf<Node>()
        val text = StringBuilder()

        fun flush() {
            if (text.isNotEmpty()) {
                nodes += Text(text.toString())
                text.clear()
            }
        }

        while (pos < source.length) {
            val c = source[pos]
            when {
                c == '\\' && pos + 1 < source.length && source[pos + 1] in "\\$#{" -> {
                    text.append(source[pos + 1])
                    pos += 2
                }

                c == '#' && source.startsWith("#[[", pos) -> {
                    val end = source.indexOf("]]#", pos + 3)
                    if (end < 0) fail(pos, "#[[ 没有对应的 ]]#")
                    text.append(source, pos + 3, end)
                    pos = end + 3
                }

                c == '#' && source.startsWith("##", pos) -> {
                    // 行注释把行尾换行一起吃掉，模板排版才不会被空行撑开
                    val end = source.indexOf('\n', pos)
                    pos = if (end < 0) source.length else end + 1
                }

                c == '#' && source.startsWith("#*", pos) -> {
                    val end = source.indexOf("*#", pos + 2)
                    if (end < 0) fail(pos, "#* 没有对应的 *#")
                    pos = end + 2
                }

                c == '#' -> {
                    val start = pos
                    val word = readWord(pos + 1)
                    if (word.isEmpty()) {
                        text.append('#')
                        pos++
                    } else if (word in stopOn) {
                        val aloneOnLine = standalone(start)
                        if (aloneOnLine) trimLeader(text)
                        flush()
                        pos += 1 + word.length
                        // #else / #end 独占一行时连同换行一起吃掉（行级修剪）；
                        // 写在行中间的 `#if($x),#end` 不能吃换行，否则整段会挤成一行
                        if (aloneOnLine && word != "elseif") skipBlankTail()
                        return BlockResult(nodes, word, start)
                    } else {
                        when (word) {
                            "if" -> {
                                trimLeader(text, start)
                                flush()
                                nodes += parseIf(start)
                            }

                            "foreach" -> {
                                trimLeader(text, start)
                                flush()
                                nodes += parseForEach(start)
                            }

                            "set" -> {
                                trimLeader(text, start)
                                flush()
                                nodes += parseSet(start)
                            }

                            "else", "elseif", "end" -> fail(start, "多余的 #$word")
                            else -> {
                                // 不认识的 #word 原样输出（例如 #{} 之外的井号）
                                text.append('#')
                                pos++
                            }
                        }
                    }
                }

                c == '$' -> {
                    val expr = tryParseRef()
                    if (expr == null) {
                        text.append('$')
                        pos++
                    } else {
                        flush()
                        nodes += Ref(expr)
                    }
                }

                else -> {
                    text.append(c)
                    pos++
                }
            }
        }
        flush()
        return BlockResult(nodes, null, pos)
    }

    private fun parseIf(offset: Int): Node {
        pos += 3 // if
        val branches = mutableListOf<Pair<Expr, List<Node>>>()
        val condition = parseCondition("if")
        var body = parseBlock(setOf("elseif", "else", "end"))
        branches += condition to body.nodes
        var elseBody: List<Node>? = null
        while (true) {
            when (body.terminator) {
                "elseif" -> {
                    val condition2 = parseCondition("elseif")
                    body = parseBlock(setOf("elseif", "else", "end"))
                    branches += condition2 to body.nodes
                }

                "else" -> {
                    val result = parseBlock(setOf("end"))
                    elseBody = result.nodes
                    if (result.terminator != "end") fail(offset, "#if 缺少 #end")
                    break
                }

                "end" -> break
                else -> fail(offset, "#if 缺少 #end")
            }
        }
        return If(branches, elseBody, offset)
    }

    /** 解析 `#if(...)` 的括号表达式，括号可省略（容错） */
    private fun parseCondition(directive: String): Expr {
        skipSpaces()
        if (pos < source.length && source[pos] == '(') {
            pos++
            val expr = parseExpression()
            skipSpaces()
            if (pos >= source.length || source[pos] != ')') fail(pos, "#$directive 的括号没有闭合")
            pos++
            skipBlankTail()
            return expr
        }
        fail(pos, "#$directive 后面缺少条件表达式")
    }

    private fun parseForEach(offset: Int): Node {
        pos += 1 + "foreach".length
        skipSpaces()
        if (pos >= source.length || source[pos] != '(') fail(pos, "#foreach 后面缺少 (")
        pos++
        skipSpaces()
        if (pos < source.length && source[pos] == '$') pos++
        val varName = readIdentifier()
        if (varName.isEmpty()) fail(pos, "#foreach 缺少循环变量")
        skipSpaces()
        val keyword = readWord(pos)
        if (keyword != "in") fail(pos, "#foreach 只支持 `in`，实际是 `$keyword`")
        pos += keyword.length
        val expr = parseExpression()
        skipSpaces()
        if (pos >= source.length || source[pos] != ')') fail(pos, "#foreach 的括号没有闭合")
        pos++
        skipBlankTail()
        val body = parseBlock(setOf("end"))
        if (body.terminator != "end") fail(offset, "#foreach 缺少 #end")
        return ForEach(varName, expr, body.nodes, offset)
    }

    private fun parseSet(offset: Int): Node {
        pos += 1 + "set".length
        skipSpaces()
        if (pos >= source.length || source[pos] != '(') fail(pos, "#set 后面缺少 (")
        pos++
        skipSpaces()
        val varStart = pos
        if (pos < source.length && source[pos] == '$') pos++
        val varName = readIdentifier()
        if (varName.isEmpty()) fail(varStart, "#set 缺少变量名")
        skipSpaces()
        if (pos >= source.length || source[pos] != '=') fail(pos, "#set 缺少 =")
        pos++
        val value = parseExpression()
        skipSpaces()
        if (pos >= source.length || source[pos] != ')') fail(pos, "#set 的括号没有闭合")
        pos++
        skipBlankTail()
        return Assign(varName, value, offset)
    }

    // -------------------------------------------------------------- 引用

    /** `$name.prop(...)[i]`；不是合法引用时返回 null（当成普通 `$` 字符） */
    private fun tryParseRef(): RefExpr? {
        val start = pos
        pos++ // $
        val braced = pos < source.length && source[pos] == '{'
        if (braced) pos++
        skipSpacesForRef()
        val name = readIdentifier()
        if (name.isEmpty()) {
            pos = start
            return null
        }
        val steps = mutableListOf<Step>()
        while (pos < source.length) {
            when (source[pos]) {
                '.' -> {
                    val dotStart = pos
                    pos++
                    val member = readIdentifier()
                    if (member.isEmpty()) {
                        pos = dotStart
                        break
                    }
                    if (pos < source.length && source[pos] == '(') {
                        steps += Call(member, parseArguments())
                    } else {
                        steps += Prop(member)
                    }
                }

                '[' -> {
                    pos++
                    steps += Index(parseExpression())
                    if (pos >= source.length || source[pos] != ']') fail(pos, "下标表达式没有闭合")
                    pos++
                }

                else -> break
            }
        }
        if (braced) {
            if (pos >= source.length || source[pos] != '}') fail(pos, "\${...} 缺少 }")
            pos++
        }
        return RefExpr(name, steps, start)
    }

    private fun parseArguments(): List<Expr> {
        pos++ // (
        val args = mutableListOf<Expr>()
        skipSpaces()
        if (pos < source.length && source[pos] == ')') {
            pos++
            return args
        }
        while (true) {
            args += parseExpression()
            skipSpaces()
            if (pos < source.length && source[pos] == ',') {
                pos++
                continue
            }
            if (pos < source.length && source[pos] == ')') {
                pos++
                return args
            }
            fail(pos, "函数调用的参数列表没有闭合")
        }
    }

    // -------------------------------------------------------------- 表达式

    private fun parseExpression(): Expr = parseOr()

    private fun parseOr(): Expr {
        var left = parseAnd()
        while (true) {
            skipSpaces()
            if (source.startsWith("||", pos)) {
                pos += 2
                left = Binary("||", left, parseAnd())
            } else {
                return left
            }
        }
    }

    private fun parseAnd(): Expr {
        var left = parseEquality()
        while (true) {
            skipSpaces()
            if (source.startsWith("&&", pos)) {
                pos += 2
                left = Binary("&&", left, parseEquality())
            } else {
                return left
            }
        }
    }

    private fun parseEquality(): Expr {
        var left = parseRelational()
        while (true) {
            skipSpaces()
            when {
                source.startsWith("==", pos) -> {
                    pos += 2
                    left = Binary("==", left, parseRelational())
                }

                source.startsWith("!=", pos) -> {
                    pos += 2
                    left = Binary("!=", left, parseRelational())
                }

                else -> return left
            }
        }
    }

    private fun parseRelational(): Expr {
        var left = parseAdditive()
        while (true) {
            skipSpaces()
            when {
                source.startsWith("<=", pos) -> {
                    pos += 2
                    left = Binary("<=", left, parseAdditive())
                }

                source.startsWith(">=", pos) -> {
                    pos += 2
                    left = Binary(">=", left, parseAdditive())
                }

                source.startsWith("<", pos) && !source.startsWith("<=", pos) -> {
                    pos += 1
                    left = Binary("<", left, parseAdditive())
                }

                source.startsWith(">", pos) && !source.startsWith(">=", pos) -> {
                    pos += 1
                    left = Binary(">", left, parseAdditive())
                }

                else -> return left
            }
        }
    }

    private fun parseAdditive(): Expr {
        var left = parseMultiplicative()
        while (true) {
            skipSpaces()
            when {
                source.startsWith("+", pos) -> {
                    pos += 1
                    left = Binary("+", left, parseMultiplicative())
                }

                source.startsWith("-", pos) -> {
                    pos += 1
                    left = Binary("-", left, parseMultiplicative())
                }

                else -> return left
            }
        }
    }

    private fun parseMultiplicative(): Expr {
        var left = parseUnary()
        while (true) {
            skipSpaces()
            when {
                source.startsWith("*", pos) -> {
                    pos += 1
                    left = Binary("*", left, parseUnary())
                }

                source.startsWith("/", pos) -> {
                    pos += 1
                    left = Binary("/", left, parseUnary())
                }

                else -> return left
            }
        }
    }

    private fun parseUnary(): Expr {
        skipSpaces()
        if (pos < source.length && source[pos] == '!') {
            pos++
            return Unary("!", parseUnary())
        }
        if (pos < source.length && source[pos] == '-') {
            pos++
            return Unary("-", parseUnary())
        }
        return parsePrimary()
    }

    private fun parsePrimary(): Expr {
        skipSpaces()
        if (pos >= source.length) fail(pos, "表达式不完整")
        val c = source[pos]
        if (c == '(') {
            pos++
            val expr = parseExpression()
            skipSpaces()
            if (pos >= source.length || source[pos] != ')') fail(pos, "括号没有闭合")
            pos++
            return expr
        }
        if (c == '\'' || c == '"') {
            return Literal(readStringLiteral(c))
        }
        if (c == '$') {
            return tryParseRef() ?: fail(pos, "$ 后面不是合法的变量名")
        }
        if (c.isDigit()) {
            return Literal(readNumber())
        }
        val word = readIdentifier()
        return when (word) {
            "true" -> Literal(true)
            "false" -> Literal(false)
            "null" -> Literal(null)
            "" -> fail(pos, "无法解析的表达式")
            else -> {
                // 不带 $ 的标识符按变量引用处理（Velocity 允许 #if($x) 之外写成 #if(x) 的容错）
                RefExpr(word, emptyList())
            }
        }
    }

    /**
     * 字符串字面量：单引号是纯文本（Velocity 语义），双引号支持 `$` 插值——
     * 模板里写 `"${pkg.entity}.${entity}"` 才符合直觉，否则全靠 `+` 拼会很啰嗦。
     */
    private fun readStringLiteral(quote: Char): Any {
        pos++
        if (quote == '"') {
            val sb = StringBuilder()
            while (pos < source.length) {
                val c = source[pos]
                if (c == '\\' && pos + 1 < source.length && source[pos + 1] == '"') {
                    sb.append('"')
                    pos += 2
                    continue
                }
                if (c == quote) {
                    pos++
                    return Nested(Template.compile(sb.toString(), "$name:string", names))
                }
                sb.append(c)
                pos++
            }
            fail(pos, "字符串字面量没有闭合")
        }
        val sb = StringBuilder()
        while (pos < source.length) {
            val c = source[pos]
            if (c == '\\' && pos + 1 < source.length) {
                val next = source[pos + 1]
                sb.append(
                    when (next) {
                        'n' -> '\n'
                        't' -> '\t'
                        'r' -> '\r'
                        else -> next
                    }
                )
                pos += 2
                continue
            }
            if (c == quote) {
                pos++
                return sb.toString()
            }
            sb.append(c)
            pos++
        }
        fail(pos, "字符串字面量没有闭合")
    }

    private fun readNumber(): Any {
        val start = pos
        while (pos < source.length && (source[pos].isDigit() || source[pos] == '.')) pos++
        val text = source.substring(start, pos)
        return if (text.contains('.')) text.toDouble() else text.toLong()
    }

    // -------------------------------------------------------------- 扫描

    private fun readWord(offset: Int): String {
        var index = offset
        while (index < source.length && (source[index].isLetter() || source[index] == '_')) index++
        return source.substring(offset, index)
    }

    private fun readIdentifier(): String {
        val start = pos
        while (pos < source.length && (source[pos].isLetterOrDigit() || source[pos] == '_')) pos++
        return source.substring(start, pos)
    }

    /** 指令是否独占一行（前面只有空白） */
    private fun standalone(start: Int): Boolean {
        var index = start - 1
        while (index >= 0 && (source[index] == ' ' || source[index] == '\t')) index--
        return index < 0 || source[index] == '\n'
    }

    /** 去掉已经攒进正文的行首缩进，让独占一行的指令不留痕 */
    private fun trimLeader(buf: StringBuilder, start: Int) {
        if (standalone(start)) trimLeader(buf)
    }

    private fun trimLeader(buf: StringBuilder) {
        while (buf.isNotEmpty() && (buf.last() == ' ' || buf.last() == '\t')) {
            buf.setLength(buf.length - 1)
        }
    }

    /** 指令后面若只剩空白，把这一行（含换行）整行吃掉 */
    private fun skipBlankTail() {
        var index = pos
        while (index < source.length && (source[index] == ' ' || source[index] == '\t' || source[index] == '\r')) index++
        if (index < source.length && source[index] == '\n') {
            pos = index + 1
        }
    }

    private fun skipSpaces() {
        while (pos < source.length && (source[pos] == ' ' || source[pos] == '\t' || source[pos] == '\n' || source[pos] == '\r')) pos++
    }

    private fun skipSpacesForRef() {
        while (pos < source.length && (source[pos] == ' ' || source[pos] == '\t')) pos++
    }

    private fun fail(offset: Int, reason: String): Nothing {
        val line = lineOf(lineStarts, offset)
        val column = offset - lineStarts[line - 1] + 1
        throw TemplateException(name, line, column, reason)
    }
}
