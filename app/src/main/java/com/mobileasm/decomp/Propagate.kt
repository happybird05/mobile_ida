package com.mobileasm.decomp

/**
 * Basic-block-local expression propagation and dead-store removal for registers.
 *
 * A register assignment is inlined into its single use (or dropped when unused) provided
 * nothing between the two can change what the expression evaluates to. Register liveness is
 * computed over the whole CFG so values that flow into other blocks are never touched.
 */
internal object Propagate {
    private const val MAX_PASSES = 24

    fun run(blocks: List<Block>) {
        val live = blocks.filter { it.lifted }
        if (live.isEmpty()) return
        val escaped = HashSet<String>()
        for (b in live) {
            collectEscaped(b.stmts, escaped)
            b.termExpr()?.let { escapedIn(it, escaped) }
        }
        val liveOut = computeLiveOut(live, blocks)
        for (b in live) optimizeBlock(b, liveOut[b.id] ?: emptySet(), escaped)
    }

    // ---- naming ------------------------------------------------------------

    internal fun reg(name: String): RegOpd? = X86Regs.lookup(name)?.takeIf { it.canon != "rip" }

    /** Liveness / dependency key: registers collapse to their canonical register. */
    internal fun key(name: String): String = reg(name)?.canon ?: name

    // ---- expression walking -----------------------------------------------

    internal fun varsIn(e: Expr, out: MutableList<Var>) {
        when (e) {
            is Var -> out += e
            is Bin -> { varsIn(e.l, out); varsIn(e.r, out) }
            is Un -> varsIn(e.e, out)
            is Cast -> varsIn(e.e, out)
            is Deref -> varsIn(e.addr, out)
            is Call -> { varsIn(e.target, out); e.args.forEach { varsIn(it, out) } }
            else -> {}
        }
    }

    private fun containsCall(e: Expr): Boolean = when (e) {
        is Call -> true
        is Bin -> containsCall(e.l) || containsCall(e.r)
        is Un -> containsCall(e.e)
        is Cast -> containsCall(e.e)
        is Deref -> containsCall(e.addr)
        else -> false
    }

    private fun containsDeref(e: Expr): Boolean = when (e) {
        is Deref -> true
        is Bin -> containsDeref(e.l) || containsDeref(e.r)
        is Un -> containsDeref(e.e)
        is Cast -> containsDeref(e.e)
        is Call -> true
        else -> false
    }

    private fun escapedIn(e: Expr, out: MutableSet<String>) {
        when (e) {
            is Un -> {
                if (e.op == "&") {
                    val inner = e.e
                    if (inner is Var) out += inner.name
                }
                escapedIn(e.e, out)
            }
            is Bin -> { escapedIn(e.l, out); escapedIn(e.r, out) }
            is Cast -> escapedIn(e.e, out)
            is Deref -> escapedIn(e.addr, out)
            is Call -> { escapedIn(e.target, out); e.args.forEach { escapedIn(it, out) } }
            else -> {}
        }
    }

    private fun collectEscaped(list: List<Stmt>, out: MutableSet<String>) {
        for (s in list) when (s) {
            is Assign -> { escapedIn(s.dst, out); escapedIn(s.src, out) }
            is ExprStmt -> escapedIn(s.e, out)
            is Return -> s.value?.let { escapedIn(it, out) }
            is If -> { escapedIn(s.cond, out); collectEscaped(s.then, out); collectEscaped(s.els, out) }
            else -> {}
        }
    }

    private fun subst(e: Expr, name: String, repl: Expr): Expr = when (e) {
        is Var -> if (e.name == name) repl else e
        is Bin -> Bin(e.op, subst(e.l, name, repl), subst(e.r, name, repl))
        is Un -> Un(e.op, subst(e.e, name, repl))
        is Cast -> Cast(e.type, subst(e.e, name, repl))
        is Deref -> Deref(e.type, subst(e.addr, name, repl))
        is Call -> Call(subst(e.target, name, repl), e.args.map { subst(it, name, repl) })
        else -> e
    }

    // ---- statement facts ---------------------------------------------------

    /** Variables read by the statement itself (conditions of an `If`, not its branches). */
    internal fun topReads(s: Stmt): List<Var> {
        val out = ArrayList<Var>()
        when (s) {
            is Assign -> {
                varsIn(s.src, out)
                if (s.dst is Deref) varsIn(s.dst.addr, out)
            }
            is ExprStmt -> varsIn(s.e, out)
            is Return -> s.value?.let { varsIn(it, out) }
            is If -> varsIn(s.cond, out)
            else -> {}
        }
        return out
    }

    /** Variables read inside nested statements (the arms of an `If`). */
    internal fun nestedReads(s: Stmt): List<Var> {
        val out = ArrayList<Var>()
        if (s is If) {
            for (t in s.then + s.els) {
                out += topReads(t)
                out += nestedReads(t)
            }
        }
        return out
    }

    internal class Write(val key: String, val full: Boolean)

    internal fun writesOf(s: Stmt): List<Write> {
        val out = ArrayList<Write>()
        when (s) {
            is Assign -> if (s.dst is Var) {
                val r = reg(s.dst.name)
                // 8/16-bit register writes merge into the old value, so they don't kill it.
                out += Write(key(s.dst.name), full = r == null || r.bits >= 32)
            }
            is If -> for (t in s.then + s.els) for (w in writesOf(t)) out += Write(w.key, full = false)
            else -> {}
        }
        return out
    }

    private fun hasCall(s: Stmt): Boolean = when (s) {
        is Assign -> containsCall(s.src) || (s.dst is Deref && containsCall(s.dst.addr))
        is ExprStmt -> containsCall(s.e)
        is Return -> s.value?.let { containsCall(it) } ?: false
        is If -> containsCall(s.cond) || (s.then + s.els).any { hasCall(it) }
        else -> false
    }

    private fun hasStore(s: Stmt): Boolean = when (s) {
        is Assign -> s.dst is Deref
        is If -> (s.then + s.els).any { hasStore(it) }
        else -> false
    }

    // ---- liveness -----------------------------------------------------------

    private fun computeLiveOut(live: List<Block>, all: List<Block>): Map<Int, Set<String>> {
        val use = HashMap<Int, HashSet<String>>()
        val def = HashMap<Int, HashSet<String>>()
        for (b in live) {
            val u = HashSet<String>()
            val d = HashSet<String>()
            fun read(vs: List<Var>) {
                for (v in vs) if (reg(v.name) != null) {
                    val k = key(v.name)
                    if (k !in d) u += k
                }
            }
            for (s in b.stmts) {
                read(topReads(s))
                read(nestedReads(s))
                for (w in writesOf(s)) if (w.full && reg(w.key) != null) d += w.key
            }
            b.termExpr()?.let { te ->
                val vs = ArrayList<Var>()
                varsIn(te, vs)
                read(vs)
            }
            use[b.id] = u
            def[b.id] = d
        }
        val liveIn = HashMap<Int, Set<String>>()
        val liveOut = HashMap<Int, Set<String>>()
        for (b in live) { liveIn[b.id] = use.getValue(b.id); liveOut[b.id] = emptySet() }
        var changed = true
        var rounds = 0
        while (changed && rounds++ < 200) {
            changed = false
            for (b in live.asReversed()) {
                val out = HashSet<String>()
                val succs = b.term.successorIds()
                for (s in succs) if (all[s].lifted) out += liveIn[s].orEmpty()
                val inn = HashSet(use.getValue(b.id))
                for (k in out) if (k !in def.getValue(b.id)) inn += k
                if (out != liveOut[b.id] || inn != liveIn[b.id]) {
                    liveOut[b.id] = out
                    liveIn[b.id] = inn
                    changed = true
                }
            }
        }
        return liveOut
    }

    // ---- per-block optimisation ---------------------------------------------

    private fun optimizeBlock(b: Block, liveOut: Set<String>, escaped: Set<String>) {
        var passes = 0
        var changed: Boolean
        do {
            changed = false
            var i = 0
            while (i < b.stmts.size) {
                val s = b.stmts[i]
                if (s is Assign && s.dst is Var && reg(s.dst.name) != null) {
                    if (tryInline(b, i, liveOut, escaped)) {
                        changed = true
                        continue // statement i was replaced or removed; look at the new one
                    }
                    if ((s.src is Var || s.src is Const) && copyPropagate(b, i, escaped)) changed = true
                }
                i++
            }
        } while (changed && ++passes < MAX_PASSES)
    }

    private fun tryInline(b: Block, i: Int, liveOut: Set<String>, escaped: Set<String>): Boolean {
        val def = b.stmts[i] as Assign
        val name = (def.dst as Var).name
        val k = key(name)
        val value = def.src
        val valueHasCall = containsCall(value)

        var reads = 0
        var useIndex = -1 // index into stmts; stmts.size means the terminator
        var killed = false
        val modified = HashSet<String>()
        var sawCall = false
        var sawStore = false
        var modifiedAtUse: Set<String> = emptySet()
        var callAtUse = false
        var storeAtUse = false

        var j = i + 1
        while (j < b.stmts.size) {
            val t = b.stmts[j]
            if (nestedReads(t).any { key(it.name) == k }) return false
            val direct = topReads(t).filter { key(it.name) == k }
            if (direct.isNotEmpty()) {
                if (direct.any { it.name != name }) return false // read through a different width
                reads += direct.size
                if (reads > 1) return false
                useIndex = j
                modifiedAtUse = HashSet(modified)
                callAtUse = sawCall
                storeAtUse = sawStore
            }
            val writes = writesOf(t)
            for (w in writes) modified += w.key
            if (hasCall(t)) sawCall = true
            if (hasStore(t)) sawStore = true
            if (writes.any { it.key == k && it.full }) { killed = true; break }
            j++
        }
        if (!killed) {
            val cond = b.termExpr()
            if (cond != null) {
                val vs = ArrayList<Var>()
                varsIn(cond, vs)
                val direct = vs.filter { key(it.name) == k }
                if (direct.isNotEmpty()) {
                    if (direct.any { it.name != name }) return false
                    reads += direct.size
                    if (reads > 1) return false
                    useIndex = b.stmts.size
                    modifiedAtUse = HashSet(modified)
                    callAtUse = sawCall
                    storeAtUse = sawStore
                }
            }
            if (k in liveOut) return false // value flows into another block
        }

        if (reads == 0) {
            if (valueHasCall) {
                b.stmts[i] = ExprStmt(value)
            } else {
                b.stmts.removeAt(i)
            }
            return true
        }

        // reads == 1: move `value` to the use site if that cannot change its meaning
        if (valueHasCall && useIndex != i + 1) return false
        val used = ArrayList<Var>()
        varsIn(value, used)
        for (v in used) if (key(v.name) in modifiedAtUse) return false
        val memoryDependent = containsDeref(value) || used.any { it.name in escaped }
        if (memoryDependent && (callAtUse || storeAtUse)) return false

        if (useIndex == b.stmts.size) {
            b.replaceTermExpr(subst(b.termExpr()!!, name, value))
        } else {
            b.stmts[useIndex] = substStmt(b.stmts[useIndex], name, value)
        }
        b.stmts.removeAt(i)
        return true
    }

    /**
     * `r = x;` with `x` a variable or constant: replace later reads of `r` by `x` while neither
     * is redefined. The now-redundant copy is removed by [tryInline] on the next round.
     */
    private fun copyPropagate(b: Block, i: Int, escaped: Set<String>): Boolean {
        val def = b.stmts[i] as Assign
        val name = (def.dst as Var).name
        val k = key(name)
        val value = def.src
        val srcKey = (value as? Var)?.let { key(it.name) }
        if (value is Var && value.name == name) return false
        var changedAny = false
        var j = i + 1
        while (j < b.stmts.size) {
            val t = b.stmts[j]
            if (nestedReads(t).any { key(it.name) == k }) break
            val direct = topReads(t).filter { key(it.name) == k }
            if (direct.any { it.name != name }) break
            if (direct.isNotEmpty()) {
                b.stmts[j] = substStmt(t, name, value)
                changedAny = true
            }
            val writes = writesOf(t)
            if (writes.any { it.key == k } || (srcKey != null && writes.any { it.key == srcKey })) break
            if (value is Var && value.name in escaped && (hasCall(t) || hasStore(t))) break
            j++
        }
        return changedAny
    }

    private fun substStmt(s: Stmt, name: String, value: Expr): Stmt = when (s) {
        is Assign -> Assign(
            if (s.dst is Deref) Deref(s.dst.type, subst(s.dst.addr, name, value)) else s.dst,
            subst(s.src, name, value),
        )
        is ExprStmt -> ExprStmt(subst(s.e, name, value))
        is Return -> Return(s.value?.let { subst(it, name, value) })
        is If -> If(subst(s.cond, name, value), s.then, s.els)
        else -> s
    }
}
