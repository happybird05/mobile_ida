package com.mobileasm.decomp

import com.mobileasm.disasm.Instruction
import com.mobileasm.elf.ElfFile

data class DecompileResult(
    val code: String,
    val warnings: List<String>,
    val instructionCount: Int,
    val blockCount: Int,
)

/**
 * x86-64 function decompiler producing readable pseudo-C.
 *
 * The output is a best-effort reconstruction, not compilable code: variables are registers and
 * stack slots, types come from access widths, and unsupported instructions are kept as comments.
 */
object Decompiler {
    const val MAX_INSTRUCTIONS = 30_000

    /**
     * @param name function name to print (already demangled / cleaned)
     * @param instructions the function's instructions in address order, decoded as Intel syntax
     */
    fun decompile(
        elf: ElfFile,
        name: String,
        instructions: List<Instruction>,
        /** Optional: integer argument count of an internal function at an address. */
        internalArity: ((Long) -> Int?)? = null,
    ): DecompileResult {
        require(instructions.isNotEmpty()) { "No instructions to decompile" }
        val capped = instructions.size > MAX_INSTRUCTIONS
        val input = if (capped) instructions.take(MAX_INSTRUCTIONS) else instructions

        val lift = X86Lifter(elf, input, internalArity).lift()
        val raw = Structurer(lift.blocks).structure()
        val body = Simplifier(lift.vars).stmts(cleanup(raw, lift))

        val warnings = ArrayList<String>(lift.warnings)
        if (capped) warnings += "Function truncated to $MAX_INSTRUCTIONS instructions"

        val printer = CPrinter()
        val sb = StringBuilder()
        val first = input.first().address
        val last = input.last().let { it.address + it.size }
        sb.append("// 0x%x - 0x%x, %d instructions, %d basic blocks (x86-64, pseudo-C)\n"
            .format(first, last, input.size, lift.blocks.count { it.lifted }))

        val sig = lift.params.joinToString(", ") { "${it.type} ${it.name}" }.ifEmpty { "void" }
        sb.append(lift.returnType).append(' ').append(name).append('(').append(sig).append(")\n{\n")

        // Declarations for everything assigned or read that is not a parameter.
        val paramNames = lift.params.map { it.name }.toSet()
        val used = LinkedHashSet<String>()
        collectVars(body, used)
        val byType = LinkedHashMap<String, MutableList<String>>()
        for (v in used) {
            if (v in paramNames) continue
            val t = lift.vars.types[v] ?: "uint64_t"
            byType.getOrPut(t) { ArrayList() } += v
        }
        for ((t, names) in byType) sb.append("    ").append(t).append(' ').append(names.joinToString(", ")).append(";\n")
        if (byType.isNotEmpty()) sb.append('\n')

        sb.append(printer.statements(body, 1))
        sb.append("}\n")
        return DecompileResult(sb.toString(), warnings, input.size, lift.blocks.count { it.lifted })
    }

    private fun cleanup(list: List<Stmt>, lift: LiftResult): List<Stmt> {
        var out = list
        if (lift.returnVar == null) out = splitTailCalls(out)
        out = removeStackProtector(out)
        if (lift.returnVar == null) {
            val l = out.lastOrNull()
            if (l is Return && l.value == null) out = out.dropLast(1)
        }
        return out
    }

    /** In a void function `return f(x);` is just `f(x); return;`. */
    private fun splitTailCalls(list: List<Stmt>): List<Stmt> {
        val out = ArrayList<Stmt>()
        for (s in list) when {
            s is Return && s.value is Call -> { out += ExprStmt(s.value); out += Return(null) }
            s is If -> out += If(s.cond, splitTailCalls(s.then), splitTailCalls(s.els))
            s is Loop -> out += Loop(s.cond, splitTailCalls(s.body), s.doWhile)
            else -> out += s
        }
        return out
    }

    // ---- stack protector ----------------------------------------------------

    private const val GUARD = "__stack_chk_guard"
    private const val FAIL = "__stack_chk_fail"

    private fun mentionsGuard(e: Expr): Boolean = when (e) {
        is Sym -> e.name == GUARD
        is Bin -> mentionsGuard(e.l) || mentionsGuard(e.r)
        is Un -> mentionsGuard(e.e)
        is Cast -> mentionsGuard(e.e)
        else -> false
    }

    private fun isFailCall(s: Stmt): Boolean =
        s is ExprStmt && s.e is Call && (s.e.target as? Sym)?.name == FAIL

    /** Hide the compiler-inserted canary store and check. */
    private fun removeStackProtector(list: List<Stmt>): List<Stmt> {
        val out = ArrayList<Stmt>()
        var i = 0
        while (i < list.size) {
            val s = list[i]
            val next = list.getOrNull(i + 1)
            when {
                // canary load: local = __stack_chk_guard;
                s is Assign && s.src is Sym && s.src.name == GUARD -> {}
                // if (local == guard) { <epilogue> } __stack_chk_fail();
                s is If && next != null && isFailCall(next) && mentionsGuard(s.cond) && s.els.isEmpty() -> {
                    out += removeStackProtector(s.then)
                    i++ // drop the failure call as well
                }
                // if (local != guard) { __stack_chk_fail(); }
                s is If && mentionsGuard(s.cond) && s.then.size == 1 && isFailCall(s.then[0]) && s.els.isEmpty() -> {}
                s is If -> out += If(s.cond, removeStackProtector(s.then), removeStackProtector(s.els))
                s is Loop -> out += Loop(s.cond, removeStackProtector(s.body), s.doWhile)
                else -> out += s
            }
            i++
        }
        return out
    }

    private fun collectVars(list: List<Stmt>, out: MutableSet<String>) {
        fun expr(e: Expr) {
            when (e) {
                is Var -> out += e.name
                is Bin -> { expr(e.l); expr(e.r) }
                is Un -> expr(e.e)
                is Cast -> expr(e.e)
                is Deref -> expr(e.addr)
                is Call -> { expr(e.target); e.args.forEach { expr(it) } }
                else -> {}
            }
        }
        for (s in list) when (s) {
            is Assign -> { expr(s.dst); expr(s.src) }
            is ExprStmt -> expr(s.e)
            is Return -> s.value?.let { expr(it) }
            is If -> { expr(s.cond); collectVars(s.then, out); collectVars(s.els, out) }
            is Loop -> { s.cond?.let { expr(it) }; collectVars(s.body, out) }
            is Switch -> { expr(s.selector); s.cases.forEach { collectVars(it.body, out) }; s.default?.let { collectVars(it, out) } }
            else -> {}
        }
    }
}
