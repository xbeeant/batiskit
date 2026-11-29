package io.github.xbeeant.batiskit.template

// ------------------------------------------------------------------ AST

internal sealed interface Node

internal class Text(val text: String) : Node

internal class Ref(val expr: Expr) : Node

internal class If(val branches: List<Pair<Expr, List<Node>>>, val elseBody: List<Node>?, val offset: Int) : Node

internal class ForEach(val varName: String, val source: Expr, val body: List<Node>, val offset: Int) : Node

internal class Assign(val name: String, val value: Expr, val offset: Int) : Node

internal sealed interface Expr

internal class Literal(val value: Any?) : Expr

/** 需要按当前作用域插值的字符串字面量（双引号） */
internal class Nested(val template: Template)

/** `$a.b.c()` 拆成「根名 + 一串访问步骤」 */
internal class RefExpr(val name: String, val steps: List<Step>, val offset: Int = 0) : Expr

internal class Binary(val op: String, val left: Expr, val right: Expr) : Expr

internal class Unary(val op: String, val operand: Expr) : Expr

internal sealed interface Step

internal class Prop(val name: String) : Step

internal class Index(val expr: Expr) : Step

internal class Call(val name: String, val args: List<Expr>) : Step
