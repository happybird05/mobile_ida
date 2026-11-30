package com.mobileasm.decomp

/*
 * Tiny C-like IR used by the decompiler.
 *
 * Expressions are immutable trees; statements form the structured output.
 * Smart constructors in [Ex] do light algebraic simplification so the printed C stays readable.
 */

sealed interface Expr

/** Integer constant. [value] is stored masked to [bits] (zero-extended). */
data class Const(val value: Long, val bits: Int = 64) : Expr {
    fun signed(): Long = if (bits >= 64) value else (value shl (64 - bits)) shr (64 - bits)
}

data class Var(val name: String) : Expr

/** A global symbol (function or data) printed by name. */
data class Sym(val name: String) : Expr

data class Str(val text: String) : Expr

data class Bin(val op: String, val l: Expr, val r: Expr) : Expr

data class Un(val op: String, val e: Expr) : Expr

data class Cast(val type: String, val e: Expr) : Expr

/** `*(type *)addr` */
data class Deref(val type: String, val addr: Expr) : Expr

data class Call(val target: Expr, val args: List<Expr>) : Expr

/** Opaque text (unsupported flag condition, builtin, ...). */
data class Raw(val text: String) : Expr

sealed interface Stmt
data class Assign(val dst: Expr, val src: Expr) : Stmt
data class ExprStmt(val e: Expr) : Stmt
data class Return(val value: Expr?) : Stmt
data class Comment(val text: String) : Stmt
data class If(val cond: Expr, val then: List<Stmt>, val els: List<Stmt> = emptyList()) : Stmt

/** `cond == null` means an endless loop. */
data class Loop(val cond: Expr?, val body: List<Stmt>, val doWhile: Boolean = false) : Stmt
object Break : Stmt
object Continue : Stmt
data class Goto(val label: String) : Stmt
data class Label(val name: String) : Stmt
data class Switch(val selector: Expr, val cases: List<SwitchCase>, val default: List<Stmt>?) : Stmt
data class SwitchCase(val values: List<Long>, val body: List<Stmt>)

/** Marker in [SwitchCase.values] for a `default:` label sharing a body with other labels. */
const val DEFAULT_CASE: Long = Long.MIN_VALUE

/** Expression construction helpers with constant folding. */
object Ex {
    fun const(v: Long, bits: Int = 64): Const = Const(mask(v, bits), bits)

    fun mask(v: Long, bits: Int): Long = if (bits >= 64) v else v and ((1L shl bits) - 1)

    fun add(a: Expr, b: Expr): Expr {
        if (a is Const && b is Const) return const(a.value + b.value, maxOf(a.bits, b.bits))
        if (b is Const && b.signed() == 0L) return a
        if (a is Const && a.signed() == 0L) return b
        // (x + c1) + c2  ->  x + (c1 + c2)
        if (b is Const && a is Bin && a.op == "+" && a.r is Const) {
            val sum = (a.r.signed() + b.signed())
            return add(a.l, const(sum, 64))
        }
        if (a is Const) return Bin("+", b, a) // constants on the right
        return Bin("+", a, b)
    }

    fun sub(a: Expr, b: Expr): Expr {
        if (a is Const && b is Const) return const(a.value - b.value, maxOf(a.bits, b.bits))
        if (b is Const) return add(a, const(-b.signed(), 64))
        if (a == b) return Const(0, 32)
        return Bin("-", a, b)
    }

    fun mul(a: Expr, b: Expr): Expr {
        if (a is Const && b is Const) return const(a.value * b.value, maxOf(a.bits, b.bits))
        if (b is Const && b.signed() == 1L) return a
        if (a is Const && a.signed() == 1L) return b
        if (a is Const) return Bin("*", b, a)
        return Bin("*", a, b)
    }

    fun bin(op: String, a: Expr, b: Expr): Expr = when (op) {
        "+" -> add(a, b)
        "-" -> sub(a, b)
        "*" -> mul(a, b)
        "^" -> if (a == b) Const(0, 32) else Bin(op, a, b)
        "&" -> if (b is Const && b.value == 0L) b else Bin(op, a, b)
        "|" -> if (b is Const && b.value == 0L) a else Bin(op, a, b)
        "<<", ">>" -> if (b is Const && b.value == 0L) a else Bin(op, a, b)
        else -> Bin(op, a, b)
    }

    private val flip = mapOf(
        "==" to "!=", "!=" to "==", "<" to ">=", ">=" to "<", ">" to "<=", "<=" to ">",
    )

    /** Logical negation that folds into relational operators where possible. */
    fun not(e: Expr): Expr = when {
        e is Bin && e.op in flip -> Bin(flip.getValue(e.op), e.l, e.r)
        e is Un && e.op == "!" -> e.e
        e is Bin && e.op == "&&" -> Bin("||", not(e.l), not(e.r))
        e is Bin && e.op == "||" -> Bin("&&", not(e.l), not(e.r))
        e is Const -> Const(if (e.value == 0L) 1 else 0, 32)
        else -> Un("!", e)
    }
}

/** Pretty-prints [Expr] and [Stmt] as C-like text. */
class CPrinter(private val indentUnit: String = "    ") {

    // ---- expressions ----------------------------------------------------

    fun expr(e: Expr): String = expr(e, 0)

    private fun prec(op: String): Int = when (op) {
        "||" -> 1
        "&&" -> 2
        "|" -> 3
        "^" -> 4
        "&" -> 5
        "==", "!=" -> 6
        "<", "<=", ">", ">=" -> 7
        "<<", ">>" -> 8
        "+", "-" -> 9
        "*", "/", "%" -> 10
        else -> 10
    }

    private fun expr(e: Expr, parent: Int): String = when (e) {
        is Const -> constText(e)
        is Var -> e.name
        is Sym -> e.name
        is Str -> quote(e.text)
        is Raw -> e.text
        is Cast -> "(${e.type})" + expr(e.e, UNARY)
        is Un -> e.op + expr(e.e, UNARY)
        is Deref -> indexed(e) ?: ("*(${e.type} *)" + expr(e.addr, UNARY))
        is Call -> {
            val t = e.target
            val callee = if (t is Sym || t is Var) expr(t) else "(" + expr(t) + ")"
            callee + "(" + e.args.joinToString(", ") { expr(it, 0) } + ")"
        }
        is Bin -> {
            var op = e.op
            var right = e.r
            // x + -8  ->  x - 8
            if (op == "+" && right is Const && right.signed() < 0 && right.signed() != Long.MIN_VALUE) {
                op = "-"
                right = Const(-right.signed(), 64)
            }
            val p = prec(op)
            val l = expr(e.l, p)
            val r = expr(right, p + 1)
            val text = "$l $op $r"
            if (p < parent) "($text)" else text
        }
    }

    private fun byteWidth(type: String): Int? = when (type) {
        "uint8_t", "int8_t" -> 1
        "uint16_t", "int16_t" -> 2
        "uint32_t", "int32_t", "float" -> 4
        "uint64_t", "int64_t", "double" -> 8
        else -> null
    }

    /** `*(T *)(base + idx * sizeof(T))` -> `((T *)base)[idx]` (and constant multiples of the size). */
    private fun indexed(d: Deref): String? {
        val size = byteWidth(d.type) ?: return null
        if (size < 2) return null
        val a = d.addr as? Bin ?: return null
        if (a.op != "+") return null
        fun scaled(x: Expr): Expr? = when {
            x is Bin && x.op == "*" && x.r is Const && x.r.signed() == size.toLong() -> x.l
            x is Const && x.signed() > 0 && x.signed() % size == 0L -> Const(x.signed() / size, 64)
            else -> null
        }
        val (base, idx) = when {
            scaled(a.r) != null -> a.l to scaled(a.r)!!
            scaled(a.l) != null && a.l !is Const -> a.r to scaled(a.l)!!
            else -> return null
        }
        // sign/zero extension of the index is noise in this notation
        val index = if (idx is Cast && (idx.type == "int64_t" || idx.type == "uint64_t")) idx.e else idx
        return "((${d.type} *)" + expr(base, UNARY) + ")[" + expr(index, 0) + "]"
    }

    private fun constText(c: Const): String {
        val v = c.signed()
        return when {
            v in 0..9 -> v.toString()
            v in -256..-1 -> v.toString()
            v < 0 && v != Long.MIN_VALUE -> "-0x" + java.lang.Long.toHexString(-v)
            else -> "0x" + java.lang.Long.toHexString(c.value)
        }
    }

    private fun quote(s: String): String {
        val sb = StringBuilder("\"")
        for (ch in s) {
            when (ch) {
                '\n' -> sb.append("\\n")
                '\t' -> sb.append("\\t")
                '\r' -> sb.append("\\r")
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                else -> sb.append(ch)
            }
        }
        return sb.append('"').toString()
    }

    // ---- statements -----------------------------------------------------

    fun statements(list: List<Stmt>, depth: Int = 1): String {
        val sb = StringBuilder()
        for (s in list) print(s, depth, sb)
        return sb.toString()
    }

    private fun print(s: Stmt, depth: Int, sb: StringBuilder) {
        val pad = indentUnit.repeat(depth)
        when (s) {
            is Assign -> sb.append(pad).append(assign(s)).append(";\n")
            is ExprStmt -> sb.append(pad).append(expr(s.e)).append(";\n")
            is Return -> sb.append(pad).append(if (s.value == null) "return;" else "return ${expr(s.value)};").append('\n')
            is Comment -> sb.append(pad).append("/* ").append(s.text).append(" */\n")
            Break -> sb.append(pad).append("break;\n")
            Continue -> sb.append(pad).append("continue;\n")
            is Goto -> sb.append(pad).append("goto ").append(s.label).append(";\n")
            is Label -> sb.append(indentUnit.repeat(maxOf(depth - 1, 0))).append(s.name).append(":\n")
            is If -> {
                sb.append(pad).append("if (").append(expr(s.cond)).append(") {\n")
                sb.append(statements(s.then, depth + 1))
                var els = s.els
                // else if chain
                while (els.size == 1 && els[0] is If) {
                    val inner = els[0] as If
                    sb.append(pad).append("} else if (").append(expr(inner.cond)).append(") {\n")
                    sb.append(statements(inner.then, depth + 1))
                    els = inner.els
                }
                if (els.isNotEmpty()) {
                    sb.append(pad).append("} else {\n")
                    sb.append(statements(els, depth + 1))
                }
                sb.append(pad).append("}\n")
            }
            is Loop -> {
                if (s.doWhile) {
                    sb.append(pad).append("do {\n")
                    sb.append(statements(s.body, depth + 1))
                    sb.append(pad).append("} while (").append(s.cond?.let { expr(it) } ?: "1").append(");\n")
                } else {
                    sb.append(pad).append("while (").append(s.cond?.let { expr(it) } ?: "1").append(") {\n")
                    sb.append(statements(s.body, depth + 1))
                    sb.append(pad).append("}\n")
                }
            }
            is Switch -> {
                sb.append(pad).append("switch (").append(expr(s.selector)).append(") {\n")
                for (c in s.cases) {
                    for (v in c.values) {
                        if (v == DEFAULT_CASE) sb.append(pad).append("default:\n")
                        else sb.append(pad).append("case ").append(v).append(":\n")
                    }
                    sb.append(statements(c.body, depth + 1))
                }
                if (s.default != null) {
                    sb.append(pad).append("default:\n")
                    sb.append(statements(s.default, depth + 1))
                }
                sb.append(pad).append("}\n")
            }
        }
    }

    private fun assign(a: Assign): String {
        val src = a.src
        if (src is Bin && src.l == a.dst && src.op in COMPOUND) {
            val r = src.r
            if (src.op == "+" && r is Const && r.signed() < 0) return "${expr(a.dst)} -= ${expr(Const(-r.signed(), 64))}"
            if (r is Const && r.signed() == 1L && (src.op == "+" || src.op == "-")) {
                return "${expr(a.dst)} ${src.op}= 1"
            }
            return "${expr(a.dst)} ${src.op}= ${expr(r, prec(src.op) + 1)}"
        }
        return "${expr(a.dst)} = ${expr(src)}"
    }

    private companion object {
        const val UNARY = 11
        const val POSTFIX = 12
        val COMPOUND = setOf("+", "-", "*", "/", "%", "&", "|", "^", "<<", ">>")
    }
}
