package com.mobileasm.decomp

import java.util.BitSet

/**
 * Turns a control-flow graph into structured statements.
 *
 * - natural loops come from back edges (target dominates source) and become `Loop`s,
 * - two-way branches become `If`s that rejoin at the branch's immediate post-dominator,
 * - everything else (irreducible flow, multi-exit loops) falls back to `goto`.
 *
 * Peephole passes then recover `while`, `do..while`, early returns and `else`-less ifs.
 */
internal class Structurer(private val blocks: List<Block>) {
    private val n = blocks.size
    private val succ: Array<List<Int>> = Array(n) { i ->
        if (!blocks[i].lifted) emptyList() else blocks[i].term.successorIds().distinct()
    }
    private val pred: Array<MutableList<Int>> = Array(n) { ArrayList() }

    private val rpo = ArrayList<Int>()
    private val rpoIndex = IntArray(n) { -1 }
    private lateinit var dom: Array<BitSet>
    private val loops = HashMap<Int, LoopInfo>()
    private val ipdom = arrayOfNulls<Int>(n)

    private val visited = BooleanArray(n)
    private val loopStack = ArrayList<LoopInfo>()

    /** Innermost-last stack of constructs a C `break` could bind to: a [LoopInfo] or [SWITCH]. */
    private val breakables = ArrayList<Any>()

    private object SWITCH

    private class LoopInfo(val header: Int, val body: BitSet) {
        var follow: Int? = null
    }

    fun structure(): List<Stmt> {
        if (n == 0 || !blocks[0].lifted) return emptyList()
        computeOrder()
        if (rpo.size > MAX_STRUCTURED_BLOCKS) return linear()
        computeDominators()
        findLoops()
        computePostDominators()

        val out = ArrayList<Stmt>()
        walk(0, null, out, bypass = false)
        val used = HashSet<String>()
        collectGotos(out, used)
        return simplify(pruneLabels(out, used))
    }

    // =======================================================================
    // Graph analysis
    // =======================================================================

    private fun computeOrder() {
        val seen = BooleanArray(n)
        val post = ArrayList<Int>()
        val stack = ArrayList<Int>()
        val iter = IntArray(n)
        stack += 0
        seen[0] = true
        while (stack.isNotEmpty()) {
            val v = stack.last()
            if (iter[v] < succ[v].size) {
                val s = succ[v][iter[v]++]
                if (!seen[s] && blocks[s].lifted) {
                    seen[s] = true
                    stack += s
                }
            } else {
                post += v
                stack.removeAt(stack.lastIndex)
            }
        }
        rpo.addAll(post.asReversed())
        for ((i, v) in rpo.withIndex()) rpoIndex[v] = i
        for (v in rpo) for (s in succ[v]) if (rpoIndex[s] >= 0) pred[s] += v
    }

    private fun computeDominators() {
        val all = BitSet(n)
        for (v in rpo) all.set(v)
        dom = Array(n) { BitSet(n) }
        for (v in rpo) dom[v].or(all)
        dom[0].clear()
        dom[0].set(0)
        var changed = true
        while (changed) {
            changed = false
            for (v in rpo) {
                if (v == 0) continue
                val nd = BitSet(n)
                nd.or(all)
                for (p in pred[v]) nd.and(dom[p])
                nd.set(v)
                if (nd != dom[v]) {
                    dom[v] = nd
                    changed = true
                }
            }
        }
    }

    private fun findLoops() {
        for (v in rpo) {
            for (s in succ[v]) {
                if (rpoIndex[s] < 0 || !dom[v].get(s)) continue // not a back edge
                val info = loops.getOrPut(s) { LoopInfo(s, BitSet(n).also { it.set(s) }) }
                val work = ArrayList<Int>()
                work += v
                while (work.isNotEmpty()) {
                    val x = work.removeAt(work.lastIndex)
                    if (info.body.get(x)) continue
                    info.body.set(x)
                    for (p in pred[x]) work += p
                }
            }
        }
        for (info in loops.values) {
            val exits = LinkedHashSet<Int>()
            var b = info.body.nextSetBit(0)
            while (b >= 0) {
                for (s in succ[b]) if (!info.body.get(s) && rpoIndex[s] >= 0) exits += s
                b = info.body.nextSetBit(b + 1)
            }
            val headerTerm = blocks[info.header].term
            val outsideFromHeader = if (headerTerm is TBranch) {
                listOf(headerTerm.taken, headerTerm.fall).filter { !info.body.get(it) }
            } else {
                emptyList()
            }
            info.follow = when {
                outsideFromHeader.size == 1 -> outsideFromHeader[0]
                exits.isNotEmpty() -> exits.minByOrNull { rpoIndex[it] }
                else -> null
            }
        }
    }

    private fun computePostDominators() {
        val exit = n // virtual exit node
        val size = n + 1
        val succP = Array(size) { v ->
            when {
                v == exit -> emptyList()
                rpoIndex[v] < 0 -> emptyList()
                succ[v].isEmpty() -> listOf(exit)
                else -> succ[v]
            }
        }
        // Which nodes can reach the exit at all (the rest are inside infinite loops).
        val predP = Array(size) { ArrayList<Int>() }
        for (v in 0 until n) if (rpoIndex[v] >= 0) for (s in succP[v]) predP[s] += v
        val reach = BooleanArray(size)
        val work = ArrayList<Int>()
        work += exit
        reach[exit] = true
        while (work.isNotEmpty()) {
            val x = work.removeAt(work.lastIndex)
            for (p in predP[x]) if (!reach[p]) { reach[p] = true; work += p }
        }
        val all = BitSet(size)
        for (v in rpo) if (reach[v]) all.set(v)
        all.set(exit)
        val pdom = Array(size) { BitSet(size) }
        for (v in rpo) if (reach[v]) pdom[v].or(all)
        pdom[exit].set(exit)

        var changed = true
        while (changed) {
            changed = false
            for (v in rpo.asReversed()) {
                if (!reach[v]) continue
                val nd = BitSet(size)
                nd.or(all)
                for (s in succP[v]) if (reach[s]) nd.and(pdom[s])
                nd.set(v)
                if (nd != pdom[v]) {
                    pdom[v] = nd
                    changed = true
                }
            }
        }
        for (v in rpo) {
            if (!reach[v]) continue
            var best = -1
            var bestCard = -1
            var p = pdom[v].nextSetBit(0)
            while (p >= 0) {
                if (p != v) {
                    val card = pdom[p].cardinality()
                    if (card > bestCard) { bestCard = card; best = p }
                }
                p = pdom[v].nextSetBit(p + 1)
            }
            ipdom[v] = if (best < 0 || best == exit) null else best
        }
    }

    // =======================================================================
    // Structured emission
    // =======================================================================

    private fun labelOf(id: Int) = "L_%x".format(blocks[id].start)

    /**
     * Control reaches [target]. Returns the statements that express the transfer when it is
     * not simply "emit the block here", or null when the block should be emitted inline.
     */
    private fun transfer(target: Int, end: Int?): List<Stmt>? {
        val inner = loopStack.lastOrNull()
        if (inner != null) {
            if (target == inner.header) return listOf(Continue)
            // A C `break` inside a switch binds to the switch, so leave the loop with a goto.
            if (target == inner.follow) {
                if (breakables.lastOrNull() === inner) return listOf(Break)
                smallTerminal(target)?.let { return it }
                return listOf(Goto(labelOf(target)))
            }
        }
        for (k in loopStack.size - 2 downTo 0) {
            val l = loopStack[k]
            if (target == l.header || target == l.follow) return listOf(Goto(labelOf(target)))
        }
        if (target == end) return emptyList()
        // A tiny block that just ends the function (typically a shared `return x;`) is cheaper to
        // repeat than to jump to.
        smallTerminal(target)?.let { return it }
        if (visited[target]) return listOf(Goto(labelOf(target)))
        return null
    }

    private fun smallTerminal(id: Int): List<Stmt>? {
        val b = blocks[id]
        if (id == 0 || b.term !== TEnd || b.stmts.size > 3) return null
        if (b.stmts.any { it is If }) return null
        if (b.stmts.none { it is Return || it is ExprStmt }) return null
        return b.stmts.toList()
    }

    private fun walk(start: Int, end: Int?, out: MutableList<Stmt>, bypass: Boolean) {
        var cur: Int? = start
        var first = bypass
        while (cur != null) {
            val c: Int = cur
            if (!first) {
                val tr = transfer(c, end)
                if (tr != null) {
                    out += tr
                    return
                }
                val loop = loops[c]
                if (loop != null && loopStack.none { it === loop }) {
                    loopStack += loop
                    breakables += loop
                    val body = ArrayList<Stmt>()
                    walk(c, null, body, bypass = true)
                    breakables.removeAt(breakables.lastIndex)
                    loopStack.removeAt(loopStack.lastIndex)
                    out += Loop(null, body)
                    cur = loop.follow
                    continue
                }
            }
            first = false

            visited[c] = true
            val b = blocks[c]
            out += Label(labelOf(c))
            out += b.stmts
            when (val t = b.term) {
                TEnd -> return
                is TJump -> cur = t.to
                is TBranch -> {
                    val m = ipdom[c]
                    val thenArm = ArrayList<Stmt>()
                    walk(t.taken, m, thenArm, bypass = false)
                    val elseArm = ArrayList<Stmt>()
                    walk(t.fall, m, elseArm, bypass = false)
                    out += If(t.cond, thenArm, elseArm)
                    if (m == null) return
                    if (endsTerminal(thenArm) && endsTerminal(elseArm)) return
                    cur = m
                }
                is TSwitch -> {
                    // Inside a loop the post-dominator may lie beyond the loop; the arms rejoin earlier.
                    val p = ipdom[c]
                    val enclosing = loopStack.lastOrNull()
                    val m = if (p != null && (enclosing == null || enclosing.body.get(p))) p else (joinOfArms(t) ?: p)
                    val sw = structureSwitch(t, m)
                    out += sw.stmt
                    if (m == null || sw.allTerminal) return
                    cur = m
                }
            }
        }
    }

    /**
     * Where the arms of a switch come back together when some arms never rejoin (they return or
     * exit), which leaves the post-dominator undefined: the first block reached, without
     * following back edges, by at least two arms.
     */
    private fun joinOfArms(t: TSwitch): Int? {
        val arms = (t.targets + listOfNotNull(t.default)).distinct()
        if (arms.size < 2) return null
        val count = HashMap<Int, Int>()
        for (arm in arms) {
            val seen = HashSet<Int>()
            val stack = ArrayList<Int>()
            stack += arm
            while (stack.isNotEmpty() && seen.size < 4000) {
                val x = stack.removeAt(stack.lastIndex)
                if (!seen.add(x)) continue
                for (y in succ[x]) {
                    if (rpoIndex[y] < 0) continue
                    if (dom[x].get(y)) continue // back edge
                    stack += y
                }
            }
            for (x in seen) count[x] = (count[x] ?: 0) + 1
        }
        return count.filter { it.value >= 2 }.keys.minByOrNull { rpoIndex[it] }
    }

    private class SwitchResult(val stmt: Switch, val allTerminal: Boolean)

    private fun structureSwitch(t: TSwitch, merge: Int?): SwitchResult {
        // Group case values by the block they lead to (several values often share a body).
        val groups = LinkedHashMap<Int, MutableList<Long>>()
        t.targets.forEachIndexed { index, target -> groups.getOrPut(target) { ArrayList() } += index.toLong() }

        // `switch (x - K)` is really `switch (x)` with case values shifted by K.
        var selector = t.selector
        var shift = 0L
        val sel = selector
        if (sel is Bin && sel.op == "+" && sel.r is Const) {
            shift = -sel.r.signed()
            selector = sel.l
        }

        breakables += SWITCH
        val cases = ArrayList<SwitchCase>()
        var allTerminal = true
        val defaultTarget = t.default
        for ((target, indices) in groups) {
            val values = indices.map { it + shift }.toMutableList()
            if (defaultTarget != null && defaultTarget == target) values += DEFAULT_CASE
            val arm = ArrayList<Stmt>()
            walk(target, merge, arm, bypass = false)
            if (!endsTerminal(arm)) { arm += Break; allTerminal = false }
            cases += SwitchCase(values, arm)
        }
        var defaultArm: List<Stmt>? = null
        if (defaultTarget != null && groups.keys.none { it == defaultTarget } && defaultTarget != merge) {
            val arm = ArrayList<Stmt>()
            walk(defaultTarget, merge, arm, bypass = false)
            if (!endsTerminal(arm)) { arm += Break; allTerminal = false }
            defaultArm = arm
        } else if (defaultTarget == null || defaultTarget == merge) {
            allTerminal = false
        }
        breakables.removeAt(breakables.lastIndex)
        return SwitchResult(Switch(selector, cases, defaultArm), allTerminal)
    }

    /** Fallback for very large functions: a flat listing with explicit gotos. */
    private fun linear(): List<Stmt> {
        val out = ArrayList<Stmt>()
        val order = blocks.filter { it.lifted }.sortedBy { it.start }
        for ((i, b) in order.withIndex()) {
            val nextId = order.getOrNull(i + 1)?.id
            out += Label(labelOf(b.id))
            out += b.stmts
            when (val t = b.term) {
                TEnd -> {}
                is TJump -> if (t.to != nextId) out += Goto(labelOf(t.to))
                is TBranch -> {
                    out += If(t.cond, listOf(Goto(labelOf(t.taken))))
                    if (t.fall != nextId) out += Goto(labelOf(t.fall))
                }
                is TSwitch -> out += Switch(
                    t.selector,
                    t.targets.mapIndexed { i, target -> SwitchCase(listOf(i.toLong()), listOf(Goto(labelOf(target)))) },
                    t.default?.let { listOf(Goto(labelOf(it))) },
                )
            }
        }
        val used = HashSet<String>()
        collectGotos(out, used)
        return pruneLabels(out, used)
    }

    // =======================================================================
    // Peephole simplification
    // =======================================================================

    private fun endsTerminal(list: List<Stmt>): Boolean {
        return when (val last = list.lastOrNull()) {
            is Return, Break, Continue, is Goto -> true
            is If -> last.then.isNotEmpty() && last.els.isNotEmpty() && endsTerminal(last.then) && endsTerminal(last.els)
            else -> false
        }
    }

    private fun collectGotos(list: List<Stmt>, out: MutableSet<String>) {
        for (s in list) when (s) {
            is Goto -> out += s.label
            is If -> { collectGotos(s.then, out); collectGotos(s.els, out) }
            is Loop -> collectGotos(s.body, out)
            is Switch -> { s.cases.forEach { collectGotos(it.body, out) }; s.default?.let { collectGotos(it, out) } }
            else -> {}
        }
    }

    private fun pruneLabels(list: List<Stmt>, used: Set<String>): List<Stmt> {
        val out = ArrayList<Stmt>(list.size)
        for (s in list) when (s) {
            is Label -> if (s.name in used) out += s
            is If -> out += If(s.cond, pruneLabels(s.then, used), pruneLabels(s.els, used))
            is Loop -> out += Loop(s.cond, pruneLabels(s.body, used), s.doWhile)
            is Switch -> out += Switch(
                s.selector,
                s.cases.map { SwitchCase(it.values, pruneLabels(it.body, used)) },
                s.default?.let { pruneLabels(it, used) },
            )
            else -> out += s
        }
        return out
    }

    private fun simplify(list: List<Stmt>): List<Stmt> {
        val out = ArrayList<Stmt>()
        for (s in list) when (s) {
            is If -> out += simplifyIf(s)
            is Loop -> out += simplifyLoop(s)
            is Switch -> out += Switch(
                s.selector,
                s.cases.map { SwitchCase(it.values, simplify(it.body)) },
                s.default?.let { simplify(it) },
            )
            else -> out += s
        }
        return out
    }

    private fun simplifyIf(s: If): List<Stmt> {
        val t = simplify(s.then)
        val e = simplify(s.els)
        if (t.isEmpty() && e.isEmpty()) return emptyList()
        if (t.isEmpty()) return listOf(If(Ex.not(s.cond), e))
        if (e.isEmpty()) return listOf(If(s.cond, t))
        val tt = endsTerminal(t)
        val et = endsTerminal(e)
        return when {
            tt && et -> when {
                t.size == 1 && e.size == 1 -> listOf(If(s.cond, t, e))
                t.size <= e.size -> listOf<Stmt>(If(s.cond, t)) + e
                else -> listOf<Stmt>(If(Ex.not(s.cond), e)) + t
            }
            tt -> listOf<Stmt>(If(s.cond, t)) + e
            et -> listOf<Stmt>(If(Ex.not(s.cond), e)) + t
            else -> listOf(If(s.cond, t, e))
        }
    }

    private fun simplifyLoop(loop: Loop): List<Stmt> {
        var body = simplify(loop.body)
        while (body.lastOrNull() === Continue) body = body.dropLast(1)

        val first = body.firstOrNull()
        if (first is If && first.els.isEmpty() && first.then.size == 1 && first.then[0] === Break) {
            return listOf(Loop(Ex.not(first.cond), body.drop(1)))
        }
        val last = body.lastOrNull()
        if (last is If && last.then.size == 1 && last.els.size == 1) {
            val rest = body.dropLast(1)
            if (countContinues(rest) == 0) {
                if (last.then[0] === Continue && last.els[0] === Break) return listOf(Loop(last.cond, rest, doWhile = true))
                if (last.then[0] === Break && last.els[0] === Continue) return listOf(Loop(Ex.not(last.cond), rest, doWhile = true))
            }
        }
        // Falling off the end of the body is already a `continue`.
        val trimmed = simplify(trimTrailingContinue(body))
        return listOf(Loop(null, trimmed))
    }

    /** Remove `continue`s that sit in tail position of the loop body (recursively through the last `if`). */
    private fun trimTrailingContinue(list: List<Stmt>): List<Stmt> {
        var l = list
        while (l.lastOrNull() === Continue) l = l.dropLast(1)
        val last = l.lastOrNull()
        if (last is If) {
            return l.dropLast(1) + If(last.cond, trimTrailingContinue(last.then), trimTrailingContinue(last.els))
        }
        return l
    }

    /** `continue`s that belong to this loop (not to nested loops). */
    private fun countContinues(list: List<Stmt>): Int {
        var c = 0
        for (s in list) when (s) {
            Continue -> c++
            is If -> c += countContinues(s.then) + countContinues(s.els)
            is Switch -> { c += s.cases.sumOf { countContinues(it.body) }; c += s.default?.let { countContinues(it) } ?: 0 }
            else -> {}
        }
        return c
    }

    private companion object {
        const val MAX_STRUCTURED_BLOCKS = 1500
    }
}
