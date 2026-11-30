package com.mobileasm.decomp

/**
 * Registers overlap (`rax` / `eax` / `ax` / `al`). When a function touches the same register
 * under several widths, they are folded into one variable named after the widest access:
 * narrower reads become casts of it and narrower writes keep the architectural semantics
 * (32-bit writes zero-extend, 8/16-bit writes merge into the low bits).
 */
internal object AliasUnify {

    /** Returns canonical register -> master register for every register that was merged. */
    fun run(blocks: List<Block>, vars: VarTable): Map<String, RegOpd> {
        val accessed = HashMap<String, MutableSet<RegOpd>>()
        fun scan(e: Expr) {
            when (e) {
                is Var -> regOf(e.name)?.let { accessed.getOrPut(it.canon) { LinkedHashSet() } += it }
                is Bin -> { scan(e.l); scan(e.r) }
                is Un -> scan(e.e)
                is Cast -> scan(e.e)
                is Deref -> scan(e.addr)
                is Call -> { scan(e.target); e.args.forEach { scan(it) } }
                else -> {}
            }
        }
        fun scanStmts(list: List<Stmt>) {
            for (s in list) when (s) {
                is Assign -> { scan(s.dst); scan(s.src) }
                is ExprStmt -> scan(s.e)
                is Return -> s.value?.let { scan(it) }
                is If -> { scan(s.cond); scanStmts(s.then); scanStmts(s.els) }
                else -> {}
            }
        }
        for (b in blocks) {
            if (!b.lifted) continue
            scanStmts(b.stmts)
            b.termExpr()?.let { scan(it) }
        }

        val masters = HashMap<String, RegOpd>()
        for ((canon, regs) in accessed) {
            if (regs.size < 2) continue
            masters[canon] = regs.sortedWith(compareByDescending<RegOpd> { it.bits }.thenBy { it.high8 }).first()
        }
        if (masters.isEmpty()) return masters

        for ((_, m) in masters) vars.declare(m.name, VarTable.typeForBits(m.bits))

        val rewriter = Rewriter(masters, vars)
        for (b in blocks) {
            if (!b.lifted) continue
            val out = rewriter.stmts(b.stmts)
            b.stmts.clear()
            b.stmts += out
            b.termExpr()?.let { b.replaceTermExpr(rewriter.expr(it)) }
        }
        return masters
    }

    private fun regOf(name: String): RegOpd? {
        val r = X86Regs.lookup(name) ?: return null
        return if (r.canon == "rip" || r.canon.startsWith("xmm")) null else r
    }

    private class Rewriter(val masters: Map<String, RegOpd>, val vars: VarTable) {
        fun stmts(list: List<Stmt>): List<Stmt> = list.map { stmt(it) }

        fun stmt(s: Stmt): Stmt = when (s) {
            is Assign -> assign(s)
            is ExprStmt -> ExprStmt(expr(s.e))
            is Return -> Return(s.value?.let { expr(it) })
            is If -> If(expr(s.cond), stmts(s.then), stmts(s.els))
            else -> s
        }

        private fun assign(s: Assign): Stmt {
            val dst = s.dst
            val src = expr(s.src)
            if (dst is Var) {
                val r = regOf(dst.name)
                val master = r?.let { masters[it.canon] }
                if (r != null && master != null && r.name != master.name) {
                    val m = Var(master.name)
                    val value: Expr = when {
                        // 32-bit writes zero-extend into the full register
                        r.bits == 32 && master.bits == 64 -> if (typeBits(src) == 64) Cast("uint32_t", src) else src
                        r.bits == 32 -> src
                        r.high8 -> {
                            val keep = Bin("&", m, Const(0xff00L.inv(), 64))
                            Bin("|", keep, Bin("<<", Cast("uint64_t", Cast("uint8_t", src)), Const(8, 8)))
                        }
                        else -> {
                            val mask = (1L shl r.bits) - 1
                            Bin("|", Bin("&", m, Const(mask.inv(), 64)), Cast(VarTable.typeForBits(r.bits), src))
                        }
                    }
                    return Assign(m, value)
                }
                return Assign(dst, src)
            }
            return Assign(expr(dst), src)
        }

        fun expr(e: Expr): Expr = when (e) {
            is Var -> {
                val r = regOf(e.name)
                val master = r?.let { masters[it.canon] }
                if (r == null || master == null || r.name == master.name) {
                    e
                } else if (r.high8) {
                    Cast("uint8_t", Bin(">>", Var(master.name), Const(8, 8)))
                } else {
                    Cast(VarTable.typeForBits(r.bits), Var(master.name))
                }
            }
            is Bin -> Bin(e.op, expr(e.l), expr(e.r))
            is Un -> Un(e.op, expr(e.e))
            is Cast -> Cast(e.type, expr(e.e))
            is Deref -> Deref(e.type, expr(e.addr))
            is Call -> Call(expr(e.target), e.args.map { expr(it) })
            else -> e
        }

        private fun typeBits(e: Expr): Int? = when (e) {
            is Var -> vars.types[e.name]?.let { VarTable.bitsOfType(it) }
            is Cast -> VarTable.bitsOfType(e.type)
            is Deref -> VarTable.bitsOfType(e.type)
            is Const -> e.bits
            is Bin -> typeBits(e.l) ?: typeBits(e.r)
            is Un -> typeBits(e.e)
            else -> null
        }

        private fun regOf(name: String): RegOpd? {
            val r = X86Regs.lookup(name) ?: return null
            return if (r.canon == "rip" || r.canon.startsWith("xmm")) null else r
        }
    }
}
