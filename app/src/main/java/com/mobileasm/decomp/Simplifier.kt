package com.mobileasm.decomp

/**
 * Cleans up expression noise left by lifting and propagation: redundant or collapsible casts,
 * casts of constants, casts on call results, and constant folding.
 */
internal class Simplifier(private val vars: VarTable) {

    fun stmts(list: List<Stmt>): List<Stmt> = peephole(list.map { stmt(it) })

    /** `x = e; return x;` -> `return e;`, and drop code that can no longer be reached. */
    private fun peephole(list: List<Stmt>): List<Stmt> {
        val out = ArrayList<Stmt>(list.size)
        var dead = false
        var i = 0
        while (i < list.size) {
            val s = list[i]
            if (dead) {
                // only a label can make the code reachable again (goto target)
                if (s is Label) dead = false else { i++; continue }
            }
            val next = list.getOrNull(i + 1)
            if (s is Assign && s.dst is Var && next is Return && next.value == s.dst) {
                out += Return(s.src)
                dead = true
                i += 2
                continue
            }
            out += s
            if (s is Return || s is Goto || s === Break || s === Continue || (s is Loop && neverExits(s))) dead = true
            i++
        }
        return out
    }

    /** An endless loop with no `break` of its own and no `goto` can never fall through. */
    private fun neverExits(loop: Loop): Boolean = loop.cond == null && !loop.doWhile && !leavesLoop(loop.body)

    private fun leavesLoop(list: List<Stmt>): Boolean = list.any { s ->
        when (s) {
            Break, is Goto -> true
            is If -> leavesLoop(s.then) || leavesLoop(s.els)
            // `break` inside a nested switch/loop belongs to that construct, but a goto still escapes
            is Switch -> s.cases.any { hasGoto(it.body) } || (s.default?.let { hasGoto(it) } ?: false)
            is Loop -> hasGoto(s.body)
            else -> false
        }
    }

    private fun hasGoto(list: List<Stmt>): Boolean = list.any { s ->
        when (s) {
            is Goto -> true
            is If -> hasGoto(s.then) || hasGoto(s.els)
            is Loop -> hasGoto(s.body)
            is Switch -> s.cases.any { hasGoto(it.body) } || (s.default?.let { hasGoto(it) } ?: false)
            else -> false
        }
    }

    private fun stmt(s: Stmt): Stmt = when (s) {
        is Assign -> Assign(if (s.dst is Deref) Deref(s.dst.type, expr(s.dst.addr)) else s.dst, expr(s.src))
        is ExprStmt -> ExprStmt(expr(s.e))
        is Return -> Return(s.value?.let { expr(it) })
        is If -> If(expr(s.cond), stmts(s.then), stmts(s.els))
        is Loop -> Loop(s.cond?.let { expr(it) }, stmts(s.body), s.doWhile)
        is Switch -> Switch(expr(s.selector), s.cases.map { SwitchCase(it.values, stmts(it.body)) }, s.default?.let { stmts(it) })
        else -> s
    }

    fun expr(e: Expr): Expr = when (e) {
        is Cast -> cast(e.type, expr(e.e))
        is Bin -> {
            val l = expr(e.l)
            val r = expr(e.r)
            when {
                e.op in setOf("+", "-", "*") -> Ex.bin(e.op, l, r)
                (e.op == "==" || e.op == "!=") && r is Const && r.value == 0L && l is Bin && l.op == "-" ->
                    Bin(e.op, l.l, l.r)
                else -> Bin(e.op, l, r)
            }
        }
        is Un -> Un(e.op, expr(e.e))
        is Deref -> Deref(e.type, expr(e.addr))
        is Call -> Call(expr(e.target), e.args.map { expr(it) })
        else -> e
    }

    private fun cast(type: String, inner: Expr): Expr {
        val bits = VarTable.bitsOfType(type)
        val integer = bits > 0 && type != "float" && type != "double"
        if (inner is Cast && inner.type == type) return inner
        if (integer) {
            if (inner is Const) return Const(Ex.mask(inner.value, bits), bits)
            if (inner is Call) return inner
            if (inner is Cast && VarTable.bitsOfType(inner.type) > 0 && bits <= VarTable.bitsOfType(inner.type) &&
                inner.type != "float" && inner.type != "double"
            ) {
                // truncating a value that was already cast: only the narrowest width matters
                return cast(type, inner.e)
            }
        }
        if (typeOf(inner) == type) return inner
        return Cast(type, inner)
    }

    private fun typeOf(e: Expr): String? = when (e) {
        is Var -> vars.types[e.name]
        is Cast -> e.type
        is Deref -> e.type
        is Bin -> when (e.op) {
            "==", "!=", "<", "<=", ">", ">=", "&&", "||" -> "int32_t"
            "<<", ">>" -> typeOf(e.l)
            else -> typeOf(e.l) ?: typeOf(e.r)
        }
        is Un -> typeOf(e.e)
        else -> null
    }
}
