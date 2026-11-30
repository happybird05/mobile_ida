package com.mobileasm.decomp

import com.mobileasm.disasm.Demangler
import com.mobileasm.disasm.Instruction
import com.mobileasm.elf.ElfFile

// ---------------------------------------------------------------------------
// CFG types shared with the structurer
// ---------------------------------------------------------------------------

internal sealed interface Term
internal data class TJump(val to: Int) : Term
internal data class TBranch(val cond: Expr, val taken: Int, val fall: Int) : Term

/** Multi-way jump through a table. [targets] is indexed by the selector value; [default] may be null. */
internal data class TSwitch(val selector: Expr, val targets: List<Int>, val default: Int?) : Term

/** Block ends the function (return, trap, indirect jump, no-return call). */
internal object TEnd : Term

internal class Block(val id: Int, val start: Long) {
    val insns = ArrayList<Instruction>()
    val stmts = ArrayList<Stmt>()
    var term: Term = TEnd
    var lifted = false
}

/** The expression a terminator evaluates (branch condition / switch selector). */
internal fun Block.termExpr(): Expr? = when (val t = term) {
    is TBranch -> t.cond
    is TSwitch -> t.selector
    else -> null
}

internal fun Block.replaceTermExpr(e: Expr) {
    term = when (val t = term) {
        is TBranch -> t.copy(cond = e)
        is TSwitch -> t.copy(selector = e)
        else -> t
    }
}

internal fun Term.successorIds(): List<Int> = when (this) {
    is TJump -> listOf(to)
    is TBranch -> listOf(taken, fall)
    is TSwitch -> (targets + listOfNotNull(default)).distinct()
    TEnd -> emptyList()
}

internal class Param(val name: String, val type: String)

internal class LiftResult(
    val blocks: List<Block>,
    val vars: VarTable,
    val params: List<Param>,
    val returnVar: String?,
    val returnType: String,
    val warnings: List<String>,
    /** Highest integer argument register read before being written, plus one. */
    val intArgCount: Int,
)

/** Declared C types for registers and stack slots. */
internal class VarTable {
    val types = LinkedHashMap<String, String>()
    fun declare(name: String, type: String) {
        val old = types[name]
        if (old == null || bitsOfType(type) > bitsOfType(old)) types[name] = type
    }

    companion object {
        fun typeForBits(bits: Int): String = when (bits) {
            8 -> "uint8_t"
            16 -> "uint16_t"
            32 -> "int32_t"
            64 -> "uint64_t"
            128, 256 -> "double"
            else -> "uint64_t"
        }

        fun bitsOfType(type: String): Int = when (type) {
            "uint8_t", "int8_t" -> 8
            "uint16_t", "int16_t" -> 16
            "uint32_t", "int32_t", "float" -> 32
            "double" -> 64
            "uint64_t", "int64_t" -> 64
            else -> 0
        }
    }
}

// ---------------------------------------------------------------------------
// Flags -> condition expressions
// ---------------------------------------------------------------------------

private sealed interface Flags
private data class CmpFlags(val l: Expr, val r: Expr, val bits: Int) : Flags
private data class TestFlags(val value: Expr, val bits: Int) : Flags
private data class ResultFlags(val value: Expr, val bits: Int) : Flags
private data class FpFlags(val l: Expr, val r: Expr) : Flags

/** Only the carry flag is known (bit tests); [carry] is the boolean it holds. */
private data class CarryFlags(val carry: Expr) : Flags

private fun mentions(e: Expr, name: String): Boolean = when (e) {
    is Var -> e.name == name
    is Bin -> mentions(e.l, name) || mentions(e.r, name)
    is Un -> mentions(e.e, name)
    is Cast -> mentions(e.e, name)
    is Deref -> mentions(e.addr, name)
    is Call -> mentions(e.target, name) || e.args.any { mentions(it, name) }
    else -> false
}

private fun flagsMention(f: Flags?, name: String): Boolean = when (f) {
    null -> false
    is CmpFlags -> mentions(f.l, name) || mentions(f.r, name)
    is TestFlags -> mentions(f.value, name)
    is ResultFlags -> mentions(f.value, name)
    is FpFlags -> mentions(f.l, name) || mentions(f.r, name)
    is CarryFlags -> mentions(f.carry, name)
}

// ---------------------------------------------------------------------------
// Lifter
// ---------------------------------------------------------------------------

private val ARG_REGS = listOf("rdi", "rsi", "rdx", "rcx", "r8", "r9")
private val CALLER_SAVED = listOf("rax", "rcx", "rdx", "rsi", "rdi", "r8", "r9", "r10", "r11") +
    (0..15).map { "xmm$it" }
private val CALLEE_SAVED = setOf("rbx", "rbp", "r12", "r13", "r14", "r15")

private val NORETURN = setOf(
    "exit", "_exit", "_Exit", "abort", "quick_exit", "__stack_chk_fail", "__assert_fail", "__assert",
    "__cxa_throw", "__cxa_rethrow", "__cxa_bad_cast", "__cxa_bad_typeid", "longjmp", "_longjmp",
    "siglongjmp", "pthread_exit", "err", "errx", "verr", "verrx", "__fortify_fail", "__chk_fail",
    "__libc_fatal", "_ZSt9terminatev", "__cxa_call_unexpected", "__builtin_trap",
)

private val VARIADIC = setOf(
    "printf", "fprintf", "sprintf", "snprintf", "dprintf", "scanf", "sscanf", "fscanf", "syslog",
    "__printf_chk", "__fprintf_chk", "__sprintf_chk", "__snprintf_chk", "__isoc99_scanf",
    "__isoc99_sscanf", "execl", "execlp", "open", "fcntl", "ioctl", "asprintf", "__asprintf_chk",
)

/** Argument counts of common libc functions (variadic ones are intentionally absent). */
private val KNOWN_ARITY: Map<String, Int> = mapOf(
    "puts" to 1, "putchar" to 1, "strlen" to 1, "strnlen" to 2, "strcpy" to 2, "strncpy" to 3, "strcmp" to 2,
    "strncmp" to 3, "strcasecmp" to 2, "strcat" to 2, "strncat" to 3, "strchr" to 2, "strrchr" to 2,
    "strstr" to 2, "strdup" to 1, "strtok" to 2, "memcpy" to 3, "memmove" to 3, "memset" to 3, "memcmp" to 3,
    "memchr" to 3, "malloc" to 1, "calloc" to 2, "realloc" to 2, "free" to 1, "exit" to 1, "_exit" to 1,
    "abort" to 0, "atoi" to 1, "atol" to 1, "atof" to 1, "strtol" to 3, "strtoul" to 3, "strtoll" to 3,
    "fopen" to 2, "fclose" to 1, "fread" to 4, "fwrite" to 4, "fgets" to 3, "fputs" to 2, "fputc" to 2,
    "fgetc" to 1, "fflush" to 1, "fseek" to 3, "ftell" to 1, "getenv" to 1, "setenv" to 3, "read" to 3,
    "write" to 3, "close" to 1, "sleep" to 1, "usleep" to 1, "time" to 1, "rand" to 0, "srand" to 1,
    "qsort" to 4, "bsearch" to 5, "__stack_chk_fail" to 0, "__cxa_atexit" to 3, "pthread_create" to 4,
    "pthread_join" to 2, "pthread_mutex_lock" to 1, "pthread_mutex_unlock" to 1, "toupper" to 1, "tolower" to 1,
    "isdigit" to 1, "isalpha" to 1, "isspace" to 1, "isalnum" to 1, "abs" to 1, "labs" to 1, "perror" to 1,
    "getchar" to 0, "mmap" to 6, "munmap" to 2, "socket" to 3, "connect" to 3, "bind" to 3, "listen" to 2,
    "accept" to 3, "send" to 4, "recv" to 4, "dlopen" to 2, "dlsym" to 2, "dlclose" to 1, "access" to 2,
    "unlink" to 1, "stat" to 2, "fstat" to 2, "lseek" to 3, "dup2" to 2, "pipe" to 1, "fork" to 0, "wait" to 1,
    "waitpid" to 3, "kill" to 2, "signal" to 2, "sigaction" to 3, "getpid" to 0, "gettimeofday" to 2,
    "clock_gettime" to 2, "nanosleep" to 2, "__errno_location" to 0, "bzero" to 2, "__memcpy_chk" to 4,
    "__memset_chk" to 4, "__strcpy_chk" to 3, "__strncpy_chk" to 4, "__strcat_chk" to 3,
)

private val CC_ALIASES = mapOf(
    "z" to "e", "nz" to "ne", "c" to "b", "nc" to "ae", "nae" to "b", "nb" to "ae", "na" to "be",
    "nbe" to "a", "nge" to "l", "nl" to "ge", "ng" to "le", "nle" to "g", "pe" to "p", "po" to "np",
)
private val CC_NAMES = setOf("e", "ne", "a", "ae", "b", "be", "g", "ge", "l", "le", "s", "ns", "o", "no", "p", "np") +
    CC_ALIASES.keys

private val PREFIXES = setOf("rep", "repe", "repz", "repne", "repnz", "lock", "bnd", "notrack", "data16", "cs", "ds", "es", "ss", "fs", "gs", "xacquire", "xrelease")

private val WRITE_ONLY_DST = setOf(
    "mov", "movabs", "movzx", "movsx", "movsxd", "lea", "pop", "movss", "movsd", "movaps", "movups",
    "movapd", "movupd", "movdqa", "movdqu", "movq", "movd", "cvtsi2sd", "cvtsi2ss", "cvttsd2si",
    "cvttss2si", "cvtss2sd", "cvtsd2ss", "sqrtsd", "sqrtss",
)

internal class X86Lifter(
    private val elf: ElfFile,
    instructions: List<Instruction>,
    /** Number of integer arguments of the internal function at an address, if known. */
    private val internalArity: ((Long) -> Int?)? = null,
) {
    private val insns = instructions.sortedBy { it.address }
    private val vars = VarTable()
    private val warnings = ArrayList<String>()

    private val funcStart = insns.first().address
    private val funcEnd = insns.last().let { it.address + it.size }
    private val insnAt = HashMap<Long, Int>().also { m -> insns.forEachIndexed { i, ins -> m[ins.address] = i } }

    private class JumpTable(
        val targets: List<Long>,
        val defaultAddr: Long?,
        val index: RegOpd,
        /** Table setup instructions that must not be lifted as ordinary code. */
        val suppress: Set<Long>,
    )

    /** Indirect `jmp` address -> recovered table. */
    private val jumpTables = HashMap<Long, JumpTable>()
    private val suppressed = HashSet<Long>()

    /** Address of an instruction already folded into its predecessor. */
    private var skipAddr = -1L

    private val blocks = ArrayList<Block>()
    private val blockAt = HashMap<Long, Int>()
    private val predCount = HashMap<Int, Int>()

    // parameter detection
    private val paramNames = LinkedHashMap<String, MutableSet<String>>() // canon -> names read
    private val stackArgBits = HashMap<Int, Int>()

    // ---- state carried along CFG edges -----------------------------------

    private class St(
        var sp: Int = 0,
        var rbp: Int? = null,
        var flags: Flags? = null,
        val written: HashSet<String> = HashSet(),
        val saved: HashSet<Int> = HashSet(),
        val pending: HashMap<String, String> = HashMap(),
    ) {
        fun copy() = St(sp, rbp, flags, HashSet(written), HashSet(saved), HashMap(pending))
    }

    // =======================================================================
    // Public entry
    // =======================================================================

    fun lift(): LiftResult {
        buildBlocks()
        liftReachable()

        // Which register (if any) carries a value into `ret`?
        val retName = analyzeReturnRegister()
        val written = HashSet<String>()
        for (blk in blocks) if (blk.lifted) collectAssignedVars(blk.stmts, written)
        val retVar: String? = when {
            retName != null -> retName
            written.none { Propagate.key(it) == "rax" } && "xmm0" in written -> "xmm0"
            else -> null
        }
        val retType = when {
            retVar == null -> "void"
            retVar == "xmm0" -> "double"
            else -> VarTable.typeForBits(X86Regs.lookup(retVar)!!.bits)
        }
        // Resolve return placeholders so liveness sees the return register being read.
        for (blk in blocks) {
            if (!blk.lifted) continue
            val fixed = blk.stmts.map { replaceReturn(it, retVar) }
            blk.stmts.clear()
            blk.stmts += fixed
        }

        // Propagate first (leaves fewer names), then fold overlapping register names, then
        // propagate again for the opportunities the folding opens up.
        Propagate.run(blocks)
        val merged = mergeSwitchBounds()
        val masters = AliasUnify.run(blocks, vars)
        if (masters.isNotEmpty() || merged) Propagate.run(blocks)

        val params = ArrayList<Param>()
        val order = ARG_REGS + (0..7).map { "xmm$it" }
        for (canon in order) {
            val names = paramNames[canon] ?: continue
            val reg = masters[canon]
                ?: names.mapNotNull { X86Regs.lookup(it) }.maxByOrNull { it.bits }
                ?: continue
            val type = VarTable.typeForBits(reg.bits)
            vars.declare(reg.name, type)
            params += Param(reg.name, type)
        }
        for ((slot, bits) in stackArgBits.toSortedMap()) {
            params += Param(slotName(slot), VarTable.typeForBits(bits))
        }
        val intArgs = ARG_REGS.indexOfLast { it in paramNames } + 1
        return LiftResult(blocks, vars, params, retVar, retType, warnings, intArgs)
    }

    /**
     * `if (x > N) goto D; switch (x) {...}` -> `switch (x) {... default: D}`.
     * The range check that guards a jump table is part of the switch, not a separate branch.
     */
    private fun mergeSwitchBounds(): Boolean {
        val preds = HashMap<Int, Int>()
        for (b in blocks) if (b.lifted) for (s in b.term.successorIds()) preds[s] = (preds[s] ?: 0) + 1
        var changed = false
        for (b in blocks) {
            if (!b.lifted) continue
            val t = b.term as? TBranch ?: continue
            val f = blocks[t.fall]
            val sw = f.term as? TSwitch ?: continue
            if (!f.lifted || f.stmts.isNotEmpty() || preds[f.id] != 1) continue
            if (sw.default != null && sw.default != t.taken) continue
            b.term = sw.copy(default = t.taken)
            f.lifted = false
            changed = true
        }
        return changed
    }

    /**
     * Forward data-flow over the CFG tracking rax-family definitions that no instruction has
     * read yet. A definition still unread when `ret` executes is a return value; temporaries
     * (loaded, compared, consumed) are not. Returns the widest register name seen that way.
     */
    private fun analyzeReturnRegister(): String? {
        val inState = HashMap<Int, Set<String>>()
        val work = ArrayDeque<Int>()
        inState[0] = emptySet()
        work.add(0)
        val retNames = LinkedHashSet<String>()
        var guard = 0
        while (work.isNotEmpty() && guard++ < 200_000) {
            val b = blocks[work.removeFirst()]
            val cur = HashSet(inState[b.id].orEmpty())
            for (st in b.stmts) {
                if (st is Return && st.value is Raw && st.value.text == RET_MARK) {
                    retNames += cur
                    continue
                }
                val reads = Propagate.topReads(st) + Propagate.nestedReads(st)
                if (reads.any { Propagate.key(it.name) == "rax" }) cur.clear()
                cur += raxWriteNames(st)
            }
            b.termExpr()?.let { te ->
                val vs = ArrayList<Var>()
                Propagate.varsIn(te, vs)
                if (vs.any { Propagate.key(it.name) == "rax" }) cur.clear()
            }
            for (succ in successors(b)) {
                if (!blocks[succ].lifted) continue
                val old = inState[succ]
                val merged = if (old == null) HashSet(cur) else HashSet(old).also { it += cur }
                if (old == null || merged != old) {
                    inState[succ] = merged
                    work.add(succ)
                }
            }
        }
        return retNames.mapNotNull { X86Regs.lookup(it) }.maxByOrNull { it.bits }?.name
    }

    private fun raxWriteNames(s: Stmt): List<String> = when (s) {
        is Assign -> (s.dst as? Var)?.takeIf { Propagate.key(it.name) == "rax" }?.let { listOf(it.name) } ?: emptyList()
        is If -> (s.then + s.els).flatMap { raxWriteNames(it) }
        else -> emptyList()
    }

    private fun replaceReturn(s: Stmt, retVar: String?): Stmt = when {
        s is Return && s.value is Raw && s.value.text == RET_MARK -> Return(retVar?.let { Var(it) })
        s is If -> If(s.cond, s.then.map { replaceReturn(it, retVar) }, s.els.map { replaceReturn(it, retVar) })
        else -> s
    }

    private fun collectAssignedVars(list: List<Stmt>, out: MutableSet<String>) {
        for (s in list) when (s) {
            is Assign -> (s.dst as? Var)?.let { out += it.name }
            is If -> { collectAssignedVars(s.then, out); collectAssignedVars(s.els, out) }
            else -> {}
        }
    }

    // =======================================================================
    // CFG construction
    // =======================================================================

    private fun coreMn(ins: Instruction): String = ins.mnemonic.trim().lowercase().substringAfterLast(' ')

    private fun prefixesOf(ins: Instruction): List<String> =
        ins.mnemonic.trim().lowercase().split(' ').filter { it in PREFIXES }

    private fun isJcc(core: String): Boolean =
        core.length >= 2 && core[0] == 'j' && core != "jmp" && (core.substring(1) in CC_NAMES || core == "jecxz" || core == "jrcxz")

    private fun inFunction(addr: Long): Boolean = insnAt.containsKey(addr)

    private fun buildBlocks() {
        recoverJumpTables()
        val leaders = java.util.TreeSet<Long>()
        leaders += funcStart
        for (jt in jumpTables.values) for (t in jt.targets) leaders += t
        for (jt in jumpTables.values) jt.defaultAddr?.let { if (inFunction(it)) leaders += it }
        for (ins in insns) {
            val core = coreMn(ins)
            val next = ins.address + ins.size
            when {
                core == "jmp" || isJcc(core) -> {
                    val t = X86OperandParser.parseAll(ins.operands).firstOrNull()
                    if (t is ImmOpd && inFunction(t.value)) leaders += t.value
                    if (inFunction(next)) leaders += next
                }
                core == "ret" || core == "retn" || core == "ud2" || core == "hlt" -> if (inFunction(next)) leaders += next
                core == "call" -> {
                    val t = X86OperandParser.parseAll(ins.operands).firstOrNull()
                    if (isNoReturnCall(t) && inFunction(next)) leaders += next
                }
            }
        }
        for (l in leaders) {
            val b = Block(blocks.size, l)
            blockAt[l] = b.id
            blocks += b
        }
        var bi = -1
        for (ins in insns) {
            if (blockAt.containsKey(ins.address)) bi = blockAt.getValue(ins.address)
            blocks[bi].insns += ins
        }
        // Predecessor counts (used to decide whether flags may flow across an edge).
        fun edge(to: Int) { predCount[to] = (predCount[to] ?: 0) + 1 }
        predCount[0] = 1 // function entry
        for (b in blocks) {
            val last = b.insns.last()
            val core = coreMn(last)
            val next = last.address + last.size
            val t = X86OperandParser.parseAll(last.operands).firstOrNull()
            when {
                core == "jmp" && jumpTables.containsKey(last.address) -> {
                    val jt = jumpTables.getValue(last.address)
                    for (target in jt.targets.distinct()) blockAt[target]?.let { edge(it) }
                }
                core == "jmp" -> if (t is ImmOpd) blockAt[t.value]?.let { edge(it) }
                isJcc(core) -> {
                    if (t is ImmOpd) blockAt[t.value]?.let { edge(it) }
                    blockAt[next]?.let { edge(it) }
                }
                core == "ret" || core == "retn" || core == "ud2" || core == "hlt" -> {}
                core == "call" && isNoReturnCall(t) -> {}
                else -> blockAt[next]?.let { edge(it) }
            }
        }
    }

    // =======================================================================
    // Jump tables (switch statements)
    // =======================================================================

    private fun recoverJumpTables() {
        for ((k, ins) in insns.withIndex()) {
            if (coreMn(ins) != "jmp") continue
            val target = X86OperandParser.parseAll(ins.operands).firstOrNull()
            val table = try {
                when (target) {
                    is RegOpd -> tableFromRegisterJump(k, target)
                    is MemOpd -> tableFromMemoryJump(k, target)
                    else -> null
                }
            } catch (e: IndexOutOfBoundsException) {
                null
            }
            if (table != null) {
                jumpTables[ins.address] = table
                suppressed += table.suppress
            }
        }
    }

    private fun opsOf(idx: Int) = X86OperandParser.parseAll(insns[idx].operands)

    /**
     * Table dispatch through a register. Two shapes are recognised:
     *  - position independent: `lea B,[rip+T]; movsxd R,[B+I*4]; add R,B; jmp R` (and the -O0
     *    variant that pre-scales the index into another register),
     *  - absolute: `mov R,[I*8+T]; jmp R`.
     */
    private fun tableFromRegisterJump(k: Int, jmpReg: RegOpd): JumpTable? {
        val lowest = maxOf(0, k - 16)

        // `add R, B` closest to the jump
        var addIdx = -1
        var base: RegOpd? = null
        for (j in k - 1 downTo lowest) {
            val ops = opsOf(j)
            val d = ops.firstOrNull() as? RegOpd
            if (d == null || d.canon != jmpReg.canon) continue
            if (coreMn(insns[j]) == "add" && ops.getOrNull(1) is RegOpd) {
                addIdx = j
                base = ops[1] as RegOpd
            }
            break // first writer of the jump register decides
        }

        if (addIdx < 0) return absoluteRegisterTable(k, jmpReg)
        val baseReg = base ?: return null

        // table address from the closest rip-relative `lea B, [rip + T]` before the add
        var tableAddr = 0L
        var haveTable = false
        for (j in addIdx - 1 downTo lowest) {
            val ops = opsOf(j)
            val d = ops.firstOrNull() as? RegOpd
            val m = ops.getOrNull(1) as? MemOpd
            if (coreMn(insns[j]) == "lea" && d != null && d.canon == baseReg.canon && m != null && m.isRipRelative) {
                tableAddr = insns[j].address + insns[j].size + m.disp
                haveTable = true
                break
            }
        }
        if (!haveTable) return null

        // the 32-bit load of the entry into the jump register
        var loadIdx = -1
        for (j in addIdx - 1 downTo lowest) {
            val core = coreMn(insns[j])
            val ops = opsOf(j)
            val d = ops.firstOrNull() as? RegOpd
            if ((core == "movsxd" || core == "mov") && d != null && d.canon == jmpReg.canon && ops.getOrNull(1) is MemOpd) {
                loadIdx = j
                break
            }
        }
        if (loadIdx < 0) return null
        val mem = opsOf(loadIdx)[1] as MemOpd

        // which register holds the case index?
        var index: RegOpd? = null
        if (mem.index != null && mem.scale == 4 && mem.base != null) {
            index = mem.index
        } else if (mem.base != null && mem.index != null) {
            // -O0: the index was pre-scaled into one of the address registers: `lea X, [I*4]`
            for (j in loadIdx - 1 downTo lowest) {
                val ops = opsOf(j)
                val d = ops.firstOrNull() as? RegOpd
                val m = ops.getOrNull(1) as? MemOpd
                if (coreMn(insns[j]) == "lea" && d != null && m != null && m.base == null && m.index != null && m.scale == 4 &&
                    (d.canon == mem.base.canon || d.canon == mem.index.canon)
                ) {
                    index = m.index
                    break
                }
            }
        }
        val idx = index ?: return null

        val suppress = HashSet<Long>()
        suppress += insns[loadIdx].address
        suppress += insns[addIdx].address
        for (j in lowest until k) {
            val core = coreMn(insns[j])
            val ops = opsOf(j)
            val m = ops.getOrNull(1) as? MemOpd
            if (core == "lea" && m != null && m.isRipRelative && insns[j].address + insns[j].size + m.disp == tableAddr) {
                suppress += insns[j].address
            }
            if (core == "cdqe" && j in (loadIdx + 1) until addIdx) suppress += insns[j].address
        }

        val bound = findBound(loadIdx, idx.canon)
        val targets = readTable(tableAddr, relative = true, count = bound?.count ?: -1) ?: return null
        val selector = bound?.reg ?: X86Regs.aliases(idx.canon).firstOrNull { it.bits == 32 } ?: idx
        return JumpTable(targets, bound?.defaultAddr, selector, suppress)
    }

    private fun absoluteRegisterTable(k: Int, jmpReg: RegOpd): JumpTable? {
        for (j in k - 1 downTo maxOf(0, k - 4)) {
            val ops = opsOf(j)
            val d = ops.firstOrNull() as? RegOpd
            if (d == null || d.canon != jmpReg.canon) continue
            val m = ops.getOrNull(1) as? MemOpd
            if (coreMn(insns[j]) != "mov" || m == null || m.base != null || m.index == null || m.scale != 8) return null
            val bound = findBound(j, m.index.canon)
            val targets = readTable(m.disp, relative = false, count = bound?.count ?: -1) ?: return null
            val selector = bound?.reg ?: X86Regs.aliases(m.index.canon).firstOrNull { it.bits == 32 } ?: m.index
            return JumpTable(targets, bound?.defaultAddr, selector, setOf(insns[j].address))
        }
        return null
    }

    /** Non-PIE style: jmp qword ptr [I*8 + T]. */
    private fun tableFromMemoryJump(k: Int, mem: MemOpd): JumpTable? {
        if (mem.base != null || mem.index == null || mem.scale != 8) return null
        val bound = findBound(k, mem.index.canon)
        val targets = readTable(mem.disp, relative = false, count = bound?.count ?: -1) ?: return null
        val shown = RegOpd(bound?.reg?.name ?: mem.index.name, bound?.reg?.bits ?: mem.index.bits, mem.index.canon)
        return JumpTable(targets, bound?.defaultAddr, shown, emptySet())
    }

    private class Bound(val count: Int, val defaultAddr: Long?, val reg: RegOpd?)

    /** Find `cmp I, N; ja/jae default` shortly before the table dispatch. */
    private fun findBound(from: Int, indexCanon: String): Bound? {
        for (j in from - 1 downTo maxOf(0, from - 40)) {
            val core = coreMn(insns[j])
            if (core != "ja" && core != "jae") continue
            val target = (opsOf(j).firstOrNull() as? ImmOpd)?.value
            for (c in j - 1 downTo maxOf(0, j - 6)) {
                if (coreMn(insns[c]) != "cmp") continue
                val ops = opsOf(c)
                val first = ops.getOrNull(0)
                val n = (ops.getOrNull(1) as? ImmOpd)?.value
                if (n == null || n !in 0..4096) continue
                // `cmp edi, 4` on the index register, or `cmp dword ptr [rbp - 4], 6` at -O0
                if (first is RegOpd && first.canon == indexCanon) {
                    return Bound(if (core == "ja") n.toInt() + 1 else n.toInt(), target, first)
                }
                if (first is MemOpd) {
                    return Bound(if (core == "ja") n.toInt() + 1 else n.toInt(), target, null)
                }
            }
        }
        return null
    }

    /** Read jump-table entries and validate that every target is an instruction in this function. */
    private fun readTable(tableAddr: Long, relative: Boolean, count: Int): List<Long>? {
        val mapped = elf.mapAddress(tableAddr) ?: return null
        val entrySize = if (relative) 4 else 8
        val limit = if (count > 0) count else MAX_UNBOUNDED_TABLE
        val out = ArrayList<Long>()
        for (i in 0 until limit) {
            val o = mapped.fileOffset + i.toLong() * entrySize
            if (i.toLong() * entrySize + entrySize > mapped.remaining || o + entrySize > elf.data.size) break
            val target = if (relative) {
                var v = 0L
                for (b in 3 downTo 0) v = (v shl 8) or (elf.data[(o + b).toInt()].toLong() and 0xff)
                tableAddr + v.toInt() // sign-extend the 32-bit offset
            } else {
                var v = 0L
                for (b in 7 downTo 0) v = (v shl 8) or (elf.data[(o + b).toInt()].toLong() and 0xff)
                v
            }
            if (!insnAt.containsKey(target)) {
                if (count > 0) return null // a bounded table with a bad entry: misparse
                break
            }
            out += target
        }
        if (out.size < 2) return null
        if (count > 0 && out.size != count) return null
        return out
    }

    // =======================================================================
    // Lifting driver
    // =======================================================================

    private fun liftReachable() {
        val queue = ArrayDeque<Pair<Block, St>>()
        val queued = HashSet<Int>()
        queue.add(blocks[0] to St())
        queued += 0
        while (queue.isNotEmpty()) {
            val (b, st) = queue.removeFirst()
            if (b.lifted) continue // synthetic blocks arrive pre-filled
            liftBlock(b, st)
            for (succ in successors(b)) {
                if (succ in queued) continue
                queued += succ
                val s = st.copy()
                if ((predCount[succ] ?: 0) != 1) s.flags = null
                queue.add(blocks[succ] to s)
            }
        }
    }

    private fun successors(b: Block): List<Int> = b.term.successorIds()

    private fun newSyntheticBlock(addr: Long, stmts: List<Stmt>): Int {
        val b = Block(blocks.size, addr)
        b.stmts += stmts
        b.lifted = true
        blocks += b
        return b.id
    }

    private fun liftBlock(b: Block, st: St) {
        b.lifted = true
        val last = b.insns.lastIndex
        var terminated = false
        for (i in b.insns.indices) {
            val ins = b.insns[i]
            if (ins.address == skipAddr) { skipAddr = -1L; continue }
            if (ins.address in suppressed && i != last) continue
            if (i == last) terminated = liftTerminatorOrInsn(b, i, st)
            else liftInsn(b, i, st)
        }
        if (!terminated) {
            val lastIns = b.insns[last]
            val next = lastIns.address + lastIns.size
            val id = blockAt[next]
            if (id != null) {
                b.term = TJump(id)
            } else {
                b.stmts += Comment("execution falls off the end of the function")
                b.term = TEnd
            }
        }
    }

    /** Handles the final instruction of a block. Returns true if it set a terminator. */
    private fun liftTerminatorOrInsn(b: Block, i: Int, st: St): Boolean {
        val ins = b.insns[i]
        val core = coreMn(ins)
        val ops = X86OperandParser.parseAll(ins.operands)
        val next = ins.address + ins.size
        when {
            core == "jmp" -> {
                val t = ops.firstOrNull()
                if (t is ImmOpd) {
                    val id = blockAt[t.value]
                    if (id != null) {
                        b.term = TJump(id)
                    } else {
                        b.stmts += Return(Call(callTarget(t, ins, st), buildArgs(st)))
                        b.term = TEnd
                    }
                } else if (jumpTables.containsKey(ins.address)) {
                    val jt = jumpTables.getValue(ins.address)
                    val ids = jt.targets.map { blockAt.getValue(it) }
                    val defId = jt.defaultAddr?.let { blockAt[it] }
                    b.term = TSwitch(readReg(jt.index, st), ids, defId)
                } else {
                    val target = t?.let { readOperand(it, 64, ins, st) } ?: Raw("?")
                    b.stmts += Comment("indirect jump (jump table or computed goto not recovered)")
                    b.stmts += ExprStmt(Raw("goto *" + CPrinter().expr(target)))
                    b.term = TEnd
                }
                return true
            }
            isJcc(core) -> {
                val t = ops.firstOrNull()
                val cond = if (core == "jecxz" || core == "jrcxz") {
                    Bin("==", readReg(X86Regs.lookup(if (core == "jecxz") "ecx" else "rcx")!!, st), Const(0, 32))
                } else {
                    condition(core.substring(1), st.flags)
                }
                val takenId = when {
                    t is ImmOpd && blockAt.containsKey(t.value) -> blockAt.getValue(t.value)
                    t is ImmOpd -> newSyntheticBlock(
                        t.value,
                        listOf(Return(Call(callTarget(t, ins, st), emptyList()))),
                    )
                    else -> newSyntheticBlock(ins.address, listOf(Comment("unsupported branch target")))
                }
                val fallId = blockAt[next] ?: newSyntheticBlock(next, listOf(Comment("execution falls off the end of the function")))
                b.term = TBranch(cond, takenId, fallId)
                return true
            }
            core == "ret" || core == "retn" -> {
                b.stmts += Return(Raw(RET_MARK))
                b.term = TEnd
                return true
            }
            core == "ud2" || core == "hlt" -> {
                b.stmts += ExprStmt(Call(Sym("__builtin_trap"), emptyList()))
                b.term = TEnd
                return true
            }
            core == "call" && isNoReturnCall(ops.firstOrNull()) -> {
                liftInsn(b, i, st)
                b.term = TEnd
                return true
            }
        }
        liftInsn(b, i, st)
        return false
    }

    // =======================================================================
    // Names and addresses
    // =======================================================================

    private fun cleanName(raw: String): String {
        val n = raw.removeSuffix("@plt")
        return Demangler.demangle(n).substringBefore('(').trim().ifEmpty { n }
    }

    private fun functionName(addr: Long): String? {
        elf.pltNames[addr]?.let { return cleanName(it) }
        elf.labels[addr]?.let { return cleanName(it) }
        return null
    }

    private fun isNoReturnCall(t: Opd?): Boolean {
        val addr = (t as? ImmOpd)?.value ?: return false
        val raw = elf.pltNames[addr] ?: elf.labels[addr]?.removeSuffix("@plt") ?: return false
        return raw in NORETURN
    }

    private fun callTarget(t: Opd, ins: Instruction, st: St): Expr = when (t) {
        is ImmOpd -> Sym(functionName(t.value) ?: "sub_%x".format(t.value))
        is MemOpd -> {
            val got = if (t.isRipRelative) elf.gotNames[ins.address + ins.size + t.disp] else null
            if (got != null) Sym(cleanName(got)) else readOperand(t, 64, ins, st)
        }
        else -> readOperand(t, 64, ins, st)
    }

    private fun slotName(slot: Int): String = when {
        slot < 0 -> "local_%x".format(-slot)
        slot >= 8 -> "stack_arg_%x".format(slot)
        else -> "retaddr_$slot"
    }

    /** Resolve a link-time address used as a *value* (lea of a global, string, function). */
    private fun staticAddress(addr: Long): Expr {
        elf.readCString(addr)?.let { return Str(it) }
        functionName(addr)?.let { return Sym(it) }
        elf.dataLabels[addr]?.let { return Un("&", Sym(cleanName(it))) }
        return Const(addr, 64)
    }

    // =======================================================================
    // Register / memory access
    // =======================================================================

    private fun readReg(r: RegOpd, st: St): Expr {
        if (r.canon in ARG_REGS || (r.canon.startsWith("xmm") && r.canon.removePrefix("xmm").toIntOrNull()?.let { it < 8 } == true)) {
            if (r.canon !in st.written) paramNames.getOrPut(r.canon) { LinkedHashSet() } += r.name
        }
        // Read as an input to other code: it was a temporary, not a call argument.
        if (r.canon in ARG_REGS) st.pending.remove(r.canon)
        vars.declare(r.name, VarTable.typeForBits(r.bits))
        return Var(r.name)
    }

    private fun noteWrite(r: RegOpd, st: St) {
        st.written += r.canon
        if (r.canon in ARG_REGS || r.canon == "r10" || r.canon.startsWith("xmm")) st.pending[r.canon] = r.name
        vars.declare(r.name, VarTable.typeForBits(r.bits))
    }

    private fun frameSlot(m: MemOpd, st: St): Int? {
        if (m.seg != null) return null
        val b = m.base ?: return null
        val off = when (b.canon) {
            "rsp" -> st.sp
            "rbp" -> st.rbp ?: return null
            else -> return null
        }
        if (b.bits != 64) return null
        val slot = off.toLong() + m.disp
        return if (slot in Int.MIN_VALUE..Int.MAX_VALUE) slot.toInt() else null
    }

    private fun localVar(slot: Int, bits: Int): Var {
        val name = slotName(slot)
        if (bits > 0) vars.declare(name, VarTable.typeForBits(bits))
        else if (name !in vars.types) vars.declare(name, "uint64_t")
        return Var(name)
    }

    private fun effectiveAddress(m: MemOpd, ins: Instruction, st: St, narrowTo32: Boolean = false): Expr {
        if (m.isRipRelative) return staticAddress(ins.address + ins.size + m.disp)
        frameSlot(m, st)?.let { slot ->
            val addr = Un("&", localVar(slot, 0))
            return if (m.index == null) addr else Ex.add(addr, scaledIndex(m, st))
        }
        var e: Expr? = null
        m.base?.let { e = readReg(if (narrowTo32) narrow(it) else it, st) }
        if (m.index != null) {
            val scaled = scaledIndex(m, st, narrowTo32)
            e = e?.let { Ex.add(it, scaled) } ?: scaled
        }
        val base = e
        if (base == null) return Const(m.disp, 64)
        return if (m.disp != 0L) Ex.add(base, Const(m.disp, 64)) else base
    }

    /** `lea eax, [rdi + rsi]` only needs the low halves, so name the 32-bit aliases. */
    private fun narrow(r: RegOpd): RegOpd =
        if (r.bits == 64 && r.canon != "rip" && r.canon != "rsp" && r.canon != "rbp") {
            X86Regs.aliases(r.canon).firstOrNull { it.bits == 32 } ?: r
        } else {
            r
        }

    private fun scaledIndex(m: MemOpd, st: St, narrowTo32: Boolean = false): Expr {
        val idx = readReg(if (narrowTo32) narrow(m.index!!) else m.index!!, st)
        return if (m.scale == 1) idx else Ex.mul(idx, Const(m.scale.toLong(), 64))
    }

    /** The lvalue/rvalue for a memory operand of the given access width. */
    private fun memExpr(m: MemOpd, bits: Int, ins: Instruction, st: St, typeOverride: String? = null): Expr {
        val type = typeOverride ?: VarTable.typeForBits(if (bits > 0) bits else 64)
        if (m.seg == "fs" || m.seg == "gs") {
            if (m.seg == "fs" && m.base == null && m.index == null && m.disp == 0x28L) return Sym("__stack_chk_guard")
            val off = effectiveAddress(m.copy(seg = null), ins, st)
            return Deref(type, Raw("${m.seg}:" + CPrinter().expr(off)))
        }
        if (m.isRipRelative) {
            val a = ins.address + ins.size + m.disp
            elf.dataLabels[a]?.let { return Sym(cleanName(it)) }
            return Deref(type, Const(a, 64))
        }
        frameSlot(m, st)?.let { slot ->
            if (m.index == null) return localVar(slot, bits).also { if (slot >= 8) noteStackArg(slot, bits) }
        }
        return Deref(type, effectiveAddress(m, ins, st))
    }

    private fun noteStackArg(slot: Int, bits: Int) {
        stackArgBits[slot] = maxOf(stackArgBits[slot] ?: 0, if (bits > 0) bits else 64)
    }

    private fun bitsOf(vararg ops: Opd): Int {
        for (o in ops) {
            when (o) {
                is RegOpd -> return o.bits
                is MemOpd -> if (o.bits > 0) return o.bits
                else -> {}
            }
        }
        return 64
    }

    private fun readOperand(o: Opd, bits: Int, ins: Instruction, st: St): Expr = when (o) {
        is RegOpd -> when {
            o.name == "rip" -> Const(ins.address + ins.size, 64)
            // the stack/frame pointer used as a value is the address of the slot it points at
            o.name == "rsp" -> Un("&", localVar(st.sp, 0))
            o.name == "rbp" && st.rbp != null -> Un("&", localVar(st.rbp!!, 0))
            else -> readReg(o, st)
        }
        is ImmOpd -> Const(Ex.mask(o.value, bits), bits)
        is MemOpd -> memExpr(o, if (o.bits > 0) o.bits else bits, ins, st)
        is OtherOpd -> Raw(o.text)
    }

    private fun writeOperand(o: Opd, value: Expr, bits: Int, ins: Instruction, st: St): Stmt {
        return when (o) {
            is RegOpd -> {
                noteWrite(o, st)
                Assign(Var(o.name), value)
            }
            is MemOpd -> Assign(memExpr(o, if (o.bits > 0) o.bits else bits, ins, st), value)
            else -> Comment("write to unsupported operand ${ins.operands}")
        }
    }

    private fun emit(b: Block, s: Stmt, st: St) {
        if (s is Assign && s.dst is Var && flagsMention(st.flags, s.dst.name)) st.flags = null
        b.stmts += s
    }

    // =======================================================================
    // Typing helpers
    // =======================================================================

    private fun typeOf(e: Expr): String? = when (e) {
        is Var -> vars.types[e.name]
        is Cast -> e.type
        is Deref -> e.type
        is Bin -> if (e.op in setOf("==", "!=", "<", "<=", ">", ">=", "&&", "||")) "int32_t" else typeOf(e.l) ?: typeOf(e.r)
        is Un -> typeOf(e.e)
        else -> null
    }

    private fun typeFor(signed: Boolean, bits: Int): String = (if (signed) "int" else "uint") + "${if (bits in listOf(8, 16, 32, 64)) bits else 64}_t"

    /** View [e] as the given integer type, adding a cast only when the type differs. */
    private fun asType(e: Expr, type: String): Expr = when {
        e is Const -> e
        typeOf(e) == type -> e
        else -> Cast(type, e)
    }

    // =======================================================================
    // Conditions
    // =======================================================================

    private fun normCc(cc: String): String = CC_ALIASES[cc] ?: cc

    private fun condition(ccRaw: String, f: Flags?): Expr {
        val cc = normCc(ccRaw)
        val c = when (f) {
            null -> null
            is CmpFlags -> cmpCondition(cc, f)
            is TestFlags -> testCondition(cc, f.value, f.bits, logic = true)
            is ResultFlags -> testCondition(cc, f.value, f.bits, logic = false)
            is CarryFlags -> when (cc) {
                "b" -> f.carry
                "ae" -> Ex.not(f.carry)
                else -> null
            }
            is FpFlags -> when (cc) {
                "e" -> Bin("==", f.l, f.r)
                "ne" -> Bin("!=", f.l, f.r)
                "a" -> Bin(">", f.l, f.r)
                "ae" -> Bin(">=", f.l, f.r)
                "b" -> Bin("<", f.l, f.r)
                "be" -> Bin("<=", f.l, f.r)
                else -> null
            }
        }
        return c ?: Raw("/* flags: j$ccRaw */ cond_$cc")
    }

    private fun cmpCondition(cc: String, f: CmpFlags): Expr? {
        fun signed(op: String) = Bin(op, asType(f.l, typeFor(true, f.bits)), asType(f.r, typeFor(true, f.bits)))
        fun unsigned(op: String) = Bin(op, asType(f.l, typeFor(false, f.bits)), asType(f.r, typeFor(false, f.bits)))
        return when (cc) {
            "e" -> Bin("==", f.l, f.r)
            "ne" -> Bin("!=", f.l, f.r)
            "g" -> signed(">")
            "ge" -> signed(">=")
            "l" -> signed("<")
            "le" -> signed("<=")
            "a" -> unsigned(">")
            "ae" -> unsigned(">=")
            "b" -> unsigned("<")
            "be" -> unsigned("<=")
            "s" -> Bin("<", Bin("-", asType(f.l, typeFor(true, f.bits)), f.r), Const(0, 32))
            "ns" -> Bin(">=", Bin("-", asType(f.l, typeFor(true, f.bits)), f.r), Const(0, 32))
            else -> null
        }
    }

    private fun testCondition(cc: String, v: Expr, bits: Int, logic: Boolean): Expr? {
        val zero = Const(0, 32)
        val sv = asType(v, typeFor(true, bits))
        return when (cc) {
            "e" -> Bin("==", v, zero)
            "ne" -> Bin("!=", v, zero)
            "s", "l" -> Bin("<", sv, zero)
            "ns", "ge" -> Bin(">=", sv, zero)
            "le" -> Bin("<=", sv, zero)
            "g" -> Bin(">", sv, zero)
            // After test/and/or/xor CF is 0.
            "b" -> if (logic) Const(0, 32) else null
            "ae" -> if (logic) Const(1, 32) else null
            "be" -> if (logic) Bin("==", v, zero) else null
            "a" -> if (logic) Bin("!=", v, zero) else null
            else -> null
        }
    }

    // =======================================================================
    // Calls
    // =======================================================================

    private fun buildArgs(st: St, count: Int? = null): List<Expr> {
        var highest = -1
        for ((i, r) in ARG_REGS.withIndex()) if (r in st.pending) highest = i
        if (count != null) highest = minOf(count, ARG_REGS.size) - 1
        val args = ArrayList<Expr>()
        for (i in 0..highest) {
            val canon = ARG_REGS[i]
            val name = st.pending[canon]
            args += if (name != null) {
                Var(name)
            } else {
                readReg(X86Regs.lookup(canon)!!, st)
            }
        }
        if (count == null) for (i in 0..7) st.pending["xmm$i"]?.let { args += Var(it) }
        return args
    }

    /**
     * Name of the rax-family register that the code after a call reads first (so the call
     * result can be assigned to it), or null if the result is never used in this block.
     */
    private fun resultRegisterUsed(b: Block, idx: Int): String? {
        for (j in idx + 1 until b.insns.size) {
            val ins = b.insns[j]
            val core = coreMn(ins)
            if (core == "ret" || core == "retn") return "rax"
            if (core == "call") return null
            val r = scanRax(ins, core)
            if (r.read != null) return r.read
            if (r.wrote) return null
            if (core == "jmp" || isJcc(core)) return null
        }
        return null
    }

    private class RaxScan(val read: String?, val wrote: Boolean)

    private fun scanRax(ins: Instruction, core: String): RaxScan {
        val ops = X86OperandParser.parseAll(ins.operands)
        var read: String? = null
        var wrote = false
        // implicit uses
        when (core) {
            "cdq", "cwde", "cdqe" -> read = "eax"
            "cqo" -> read = "rax"
            "div", "idiv", "mul" -> read = "rax"
            "imul" -> if (ops.size == 1) read = "rax"
        }
        val sameRegTwice = ops.size == 2 && ops[0] is RegOpd && ops[0] == ops[1] && (core == "xor" || core == "sub")
        for ((k, o) in ops.withIndex()) {
            when (o) {
                is RegOpd -> if (o.canon == "rax") {
                    if (k == 0 && (core in WRITE_ONLY_DST || sameRegTwice || core.startsWith("set"))) {
                        wrote = true
                    } else if (read == null) {
                        read = o.name
                    }
                    if (k == 0 && core !in WRITE_ONLY_DST && !sameRegTwice && !core.startsWith("set") &&
                        core !in setOf("cmp", "test")
                    ) wrote = true
                }
                is MemOpd -> {
                    if (o.base?.canon == "rax" && read == null) read = o.base.name
                    if (o.index?.canon == "rax" && read == null) read = o.index.name
                }
                else -> {}
            }
        }
        return RaxScan(read, wrote)
    }

    // =======================================================================
    // Instruction semantics
    // =======================================================================

    private fun liftInsn(b: Block, i: Int, st: St) {
        val ins = b.insns[i]
        val core = coreMn(ins)
        val prefixes = prefixesOf(ins)
        val ops = X86OperandParser.parseAll(ins.operands)
        fun put(s: Stmt) = emit(b, s, st)

        when {
            core.startsWith("nop") || core == "endbr64" || core == "endbr32" || core == "pause" ||
                core == "cdq" || core == "cqo" || core == "fnop" || core == "lfence" || core == "mfence" ||
                core == "sfence" || core == "prefetcht0" || core == "prefetchw" -> return

            core == "mov" || core == "movabs" -> liftMov(b, ops, ins, st)

            core == "movzx" || core == "movsx" || core == "movsxd" -> {
                val dst = ops[0]
                val src = ops[1]
                val dstBits = bitsOf(dst)
                val srcBits = when (src) {
                    is RegOpd -> src.bits
                    is MemOpd -> if (src.bits > 0) src.bits else if (core == "movsxd") 32 else 8
                    else -> 32
                }
                val signed = core != "movzx"
                val t = typeFor(signed, srcBits)
                val srcExpr = when (src) {
                    is MemOpd -> {
                        val e = memExpr(src, srcBits, ins, st, typeOverride = t)
                        if (e is Deref) e else asType(e, t)
                    }
                    else -> asType(readOperand(src, srcBits, ins, st), t)
                }
                val v = if (signed && dstBits > 32) Cast(typeFor(true, dstBits), srcExpr) else srcExpr
                put(writeOperand(dst, v, dstBits, ins, st))
            }

            core == "lea" -> {
                val dst = ops[0]
                val m = ops[1] as? MemOpd ?: return unsupported(b, ins)
                put(writeOperand(dst, effectiveAddress(m, ins, st, narrowTo32 = bitsOf(dst) == 32), bitsOf(dst), ins, st))
            }

            core == "add" || core == "sub" || core == "and" || core == "or" || core == "xor" -> liftArith(b, core, ops, ins, st)

            core == "cmp" -> {
                val bits = bitsOf(ops[0], ops[1])
                st.flags = CmpFlags(readOperand(ops[0], bits, ins, st), readOperand(ops[1], bits, ins, st), bits)
            }

            core == "test" -> {
                val bits = bitsOf(ops[0], ops[1])
                val a = readOperand(ops[0], bits, ins, st)
                st.flags = if (ops[0] == ops[1]) TestFlags(a, bits) else TestFlags(Bin("&", a, readOperand(ops[1], bits, ins, st)), bits)
            }

            core == "inc" || core == "dec" -> {
                val dst = ops[0]
                val bits = bitsOf(dst)
                val v = Ex.bin(if (core == "inc") "+" else "-", readOperand(dst, bits, ins, st), Const(1, bits))
                put(writeOperand(dst, v, bits, ins, st))
                st.flags = ResultFlags(readOperand(dst, bits, ins, st), bits)
            }

            core == "neg" || core == "not" -> {
                val dst = ops[0]
                val bits = bitsOf(dst)
                val a = readOperand(dst, bits, ins, st)
                put(writeOperand(dst, Un(if (core == "neg") "-" else "~", a), bits, ins, st))
                if (core == "neg") st.flags = ResultFlags(readOperand(dst, bits, ins, st), bits)
            }

            core == "imul" && ops.size >= 2 -> {
                val dst = ops[0]
                val bits = bitsOf(dst)
                val v = if (ops.size == 3) {
                    Ex.mul(readOperand(ops[1], bits, ins, st), readOperand(ops[2], bits, ins, st))
                } else {
                    Ex.mul(readOperand(dst, bits, ins, st), readOperand(ops[1], bits, ins, st))
                }
                put(writeOperand(dst, v, bits, ins, st))
                st.flags = null
            }

            core == "imul" || core == "mul" -> {
                val src = ops[0]
                val bits = bitsOf(src)
                val a = readReg(X86Regs.lookup(accName(bits))!!, st)
                put(writeOperand(X86Regs.lookup(accName(bits))!!, Ex.mul(a, readOperand(src, bits, ins, st)), bits, ins, st))
                put(Comment("high half of the product is in ${dxName(bits)}"))
                st.flags = null
            }

            core == "div" || core == "idiv" -> liftDivide(b, core == "idiv", ops, ins, st)

            core == "shl" || core == "sal" || core == "shr" || core == "sar" -> {
                val dst = ops[0]
                val bits = bitsOf(dst)
                val count = if (ops.size > 1) readOperand(ops[1], 8, ins, st) else Const(1, 8)
                val a = readOperand(dst, bits, ins, st)
                val v = when (core) {
                    "shr" -> Bin(">>", asType(a, typeFor(false, bits)), count)
                    "sar" -> Bin(">>", asType(a, typeFor(true, bits)), count)
                    else -> Bin("<<", a, count)
                }
                put(writeOperand(dst, v, bits, ins, st))
                st.flags = ResultFlags(readOperand(dst, bits, ins, st), bits)
            }

            core == "rol" || core == "ror" -> {
                val dst = ops[0]
                val bits = bitsOf(dst)
                val count = if (ops.size > 1) readOperand(ops[1], 8, ins, st) else Const(1, 8)
                put(writeOperand(dst, Call(Sym("__$core$bits"), listOf(readOperand(dst, bits, ins, st), count)), bits, ins, st))
                st.flags = null
            }

            core == "cdqe" -> put(writeOperand(X86Regs.lookup("rax")!!, Cast("int64_t", readReg(X86Regs.lookup("eax")!!, st)), 64, ins, st))
            core == "cwde" -> put(writeOperand(X86Regs.lookup("eax")!!, Cast("int16_t", readReg(X86Regs.lookup("ax")!!, st)), 32, ins, st))

            core.startsWith("set") && core.substring(3) in CC_NAMES -> {
                val cond = condition(core.substring(3), st.flags)
                // `setcc al; movzx eax, al` is one logical "eax = (cond)"
                val next = b.insns.getOrNull(i + 1)
                val nextOps = next?.let { X86OperandParser.parseAll(it.operands) }
                val fused = next != null && coreMn(next) == "movzx" && nextOps != null && nextOps.size == 2 &&
                    nextOps[0] is RegOpd && nextOps[1] is RegOpd && ops[0] is RegOpd &&
                    (nextOps[1] as RegOpd).name == (ops[0] as RegOpd).name
                if (fused) {
                    skipAddr = next!!.address
                    put(writeOperand(nextOps!![0], cond, bitsOf(nextOps[0]), next, st))
                } else {
                    put(writeOperand(ops[0], cond, 8, ins, st))
                }
            }

            core.startsWith("cmov") && core.substring(4) in CC_NAMES -> {
                val bits = bitsOf(ops[0], ops[1])
                val cond = condition(core.substring(4), st.flags)
                val assign = writeOperand(ops[0], readOperand(ops[1], bits, ins, st), bits, ins, st)
                put(If(cond, listOf(assign)))
            }

            core == "push" -> {
                val src = ops[0]
                val newSp = st.sp - 8
                val slot = newSp
                st.sp = newSp
                val reg = src as? RegOpd
                if (reg != null && reg.canon in CALLEE_SAVED && reg.canon !in st.written) {
                    st.saved += slot // prologue register save, not interesting
                } else {
                    put(Assign(localVar(slot, 64), readOperand(src, 64, ins, st)))
                }
            }

            core == "pop" -> {
                val slot = st.sp
                st.sp += 8
                val dst = ops[0]
                if (slot in st.saved) {
                    (dst as? RegOpd)?.let { st.written += it.canon }
                } else {
                    put(writeOperand(dst, localVar(slot, 64), 64, ins, st))
                }
            }

            core == "leave" -> {
                st.sp = (st.rbp ?: st.sp) + 8
                st.rbp = null
            }

            core == "call" -> liftCall(b, i, ops, ins, st)

            core == "xchg" && ops.size == 2 && ops[0] == ops[1] -> return

            core == "stosb" || core == "stosw" || core == "stosd" || core == "stosq" ||
                core == "movsb" || core == "movsw" || core == "movsd" && ops.isEmpty() || core == "movsq" -> liftStringOp(b, core, prefixes, st)

            core == "syscall" -> {
                val regs = listOf("rdi", "rsi", "rdx", "r10", "r8", "r9")
                var highest = -1
                for ((idx, r) in regs.withIndex()) if (r in st.pending) highest = idx
                val args = ArrayList<Expr>()
                args += readReg(X86Regs.lookup("rax")!!, st)
                for (idx in 0..highest) {
                    val canon = regs[idx]
                    args += st.pending[canon]?.let { Var(it) } ?: readReg(X86Regs.lookup(canon)!!, st)
                }
                for (c in CALLER_SAVED) st.written += c
                st.pending.clear()
                st.flags = null
                vars.declare("rax", "uint64_t")
                b.stmts += Assign(Var("rax"), Call(Sym("syscall"), args))
            }

            core == "xchg" && ops.size == 2 -> {
                val bits = bitsOf(ops[0], ops[1])
                val a = ops[0]
                val c = ops[1]
                if (a is MemOpd || c is MemOpd) {
                    val mem = (if (a is MemOpd) a else c) as MemOpd
                    val reg = if (a is MemOpd) c else a
                    val addr = effectiveAddress(mem, ins, st)
                    put(writeOperand(reg, Call(Sym("__atomic_exchange_$bits"), listOf(addr, readOperand(reg, bits, ins, st))), bits, ins, st))
                } else {
                    val t = Var("tmp")
                    vars.declare("tmp", VarTable.typeForBits(bits))
                    put(Assign(t, readOperand(a, bits, ins, st)))
                    put(writeOperand(a, readOperand(c, bits, ins, st), bits, ins, st))
                    put(writeOperand(c, t, bits, ins, st))
                }
            }

            core == "sbb" && ops.size == 2 && ops[0] == ops[1] && ops[0] is RegOpd -> {
                // `sbb r, r` materialises the carry flag as 0 or -1
                val carry = condition("b", st.flags)
                put(writeOperand(ops[0], Un("-", carry), bitsOf(ops[0]), ins, st))
                st.flags = null
            }

            core == "bswap" -> {
                val bits = bitsOf(ops[0])
                put(writeOperand(ops[0], Call(Sym("__builtin_bswap$bits"), listOf(readOperand(ops[0], bits, ins, st))), bits, ins, st))
            }

            core == "bsf" || core == "bsr" || core == "tzcnt" || core == "lzcnt" || core == "popcnt" -> {
                val bits = bitsOf(ops[0], ops[1])
                val fn = when (core) {
                    "bsf", "tzcnt" -> "__builtin_ctz"
                    "bsr", "lzcnt" -> "__builtin_clz"
                    else -> "__builtin_popcount"
                } + if (bits == 64) "ll" else ""
                put(writeOperand(ops[0], Call(Sym(fn), listOf(readOperand(ops[1], bits, ins, st))), bits, ins, st))
                st.flags = ResultFlags(readOperand(ops[1], bits, ins, st), bits)
            }

            core == "bt" && ops.size == 2 -> {
                val bits = bitsOf(ops[0], ops[1])
                val value = readOperand(ops[0], bits, ins, st)
                val bit = readOperand(ops[1], bits, ins, st)
                st.flags = CarryFlags(Bin("&", Bin(">>", value, bit), Const(1, 32)))
            }

            core in SSE_MOVES -> liftSseMove(b, core, ops, ins, st)
            core == "pxor" || core == "xorps" || core == "xorpd" -> {
                val dst = ops[0]
                val v = if (ops[0] == ops[1]) Const(0, 64) else Bin("^", readOperand(dst, 128, ins, st), readOperand(ops[1], 128, ins, st))
                put(writeOperand(dst, v, 128, ins, st))
            }
            core in SSE_ARITH -> {
                val (op, _) = SSE_ARITH.getValue(core)
                val dst = ops[0]
                put(writeOperand(dst, Ex.bin(op, readOperand(dst, 128, ins, st), readOperand(ops[1], 128, ins, st, "double")), 128, ins, st))
            }
            core == "cvtsi2sd" || core == "cvtsi2ss" -> {
                val bits = bitsOf(ops[1])
                val t = if (core == "cvtsi2sd") "double" else "float"
                put(writeOperand(ops[0], Cast(t, asType(readOperand(ops[1], bits, ins, st), typeFor(true, bits))), 128, ins, st))
            }
            core == "cvttsd2si" || core == "cvttss2si" || core == "cvtsd2si" || core == "cvtss2si" -> {
                val bits = bitsOf(ops[0])
                put(writeOperand(ops[0], Cast(typeFor(true, bits), readOperand(ops[1], 128, ins, st, "double")), bits, ins, st))
            }
            core == "cvtss2sd" || core == "cvtsd2ss" -> {
                put(writeOperand(ops[0], Cast(if (core == "cvtss2sd") "double" else "float", readOperand(ops[1], 128, ins, st, "double")), 128, ins, st))
            }
            core == "sqrtsd" || core == "sqrtss" -> {
                put(writeOperand(ops[0], Call(Sym("sqrt"), listOf(readOperand(ops[1], 128, ins, st, "double"))), 128, ins, st))
            }
            core == "ucomisd" || core == "comisd" || core == "ucomiss" || core == "comiss" -> {
                st.flags = FpFlags(readOperand(ops[0], 128, ins, st), readOperand(ops[1], 128, ins, st, "double"))
            }

            else -> unsupported(b, ins)
        }
    }

    private fun unsupported(b: Block, ins: Instruction) {
        b.stmts += Comment("asm: ${ins.mnemonic} ${ins.operands}".trim())
    }

    private fun accName(bits: Int) = when (bits) { 8 -> "al"; 16 -> "ax"; 32 -> "eax"; else -> "rax" }
    private fun dxName(bits: Int) = when (bits) { 8 -> "ah"; 16 -> "dx"; 32 -> "edx"; else -> "rdx" }

    private fun readOperand(o: Opd, bits: Int, ins: Instruction, st: St, memType: String): Expr =
        if (o is MemOpd) memExpr(o, 0, ins, st, typeOverride = memType) else readOperand(o, bits, ins, st)

    private fun liftMov(b: Block, ops: List<Opd>, ins: Instruction, st: St) {
        val dst = ops[0]
        val src = ops[1]
        val d = dst as? RegOpd
        val s = src as? RegOpd
        // frame pointer setup / teardown
        if (d != null && s != null) {
            if (d.canon == "rbp" && s.canon == "rsp") { st.rbp = st.sp; return }
            if (d.canon == "rsp" && s.canon == "rbp") { st.sp = st.rbp ?: st.sp; return }
        }
        // saving / restoring callee-saved registers through the frame
        if (dst is MemOpd && s != null && s.canon in CALLEE_SAVED && s.canon !in st.written) {
            frameSlot(dst, st)?.let { st.saved += it; return }
        }
        if (d != null && src is MemOpd && d.canon in CALLEE_SAVED) {
            val slot = frameSlot(src, st)
            if (slot != null && slot in st.saved) { st.written += d.canon; return }
        }
        val bits = bitsOf(dst, src)
        val value = readOperand(src, bits, ins, st)
        emit(b, writeOperand(dst, value, bits, ins, st), st)
    }

    private fun liftArith(b: Block, core: String, ops: List<Opd>, ins: Instruction, st: St) {
        val dst = ops[0]
        val src = ops[1]
        val d = dst as? RegOpd
        // stack pointer adjustments
        if (d != null && d.canon == "rsp") {
            val imm = (src as? ImmOpd)?.value
            if (imm != null) {
                when (core) {
                    "sub" -> st.sp -= imm.toInt()
                    "add" -> st.sp += imm.toInt()
                }
            }
            return
        }
        val bits = bitsOf(dst, src)
        val sameReg = d != null && src is RegOpd && d.name == src.name
        val op = when (core) { "add" -> "+"; "sub" -> "-"; "and" -> "&"; "or" -> "|"; else -> "^" }
        val value: Expr = if (sameReg && (core == "xor" || core == "sub")) {
            Const(0, bits)
        } else {
            Ex.bin(op, readOperand(dst, bits, ins, st), readOperand(src, bits, ins, st))
        }
        emit(b, writeOperand(dst, value, bits, ins, st), st)
        val after = readOperand(dst, bits, ins, st)
        st.flags = if (core == "add" || core == "sub") ResultFlags(after, bits) else TestFlags(after, bits)
    }

    private fun liftDivide(b: Block, signed: Boolean, ops: List<Opd>, ins: Instruction, st: St) {
        val src = ops[0]
        val bits = bitsOf(src)
        if (bits == 8) {
            unsupported(b, ins)
            return
        }
        val a = X86Regs.lookup(accName(bits))!!
        val d = X86Regs.lookup(dxName(bits))!!
        val t = typeFor(signed, bits)
        val dividend = asType(readReg(a, st), t)
        val divisor = asType(readOperand(src, bits, ins, st), t)
        // remainder first: the quotient assignment overwrites the dividend
        emit(b, writeOperand(d, Bin("%", dividend, divisor), bits, ins, st), st)
        emit(b, writeOperand(a, Bin("/", dividend, divisor), bits, ins, st), st)
        st.flags = null
    }

    private fun liftCall(b: Block, idx: Int, ops: List<Opd>, ins: Instruction, st: St) {
        val target = ops.firstOrNull() ?: return unsupported(b, ins)
        val callee = callTarget(target, ins, st)
        val name = (callee as? Sym)?.name
        val arity: Int? = name?.let { KNOWN_ARITY[it] }
            ?: (target as? ImmOpd)?.let { internalArity?.invoke(it.value) }
        val args = buildArgs(st, arity)
        if (name != null && name.removePrefix("__") .let { it in VARIADIC || name in VARIADIC }) {
            // `mov eax, <n vector regs>` before a variadic call is plumbing, not logic
            val last = b.stmts.lastOrNull()
            if (last is Assign && last.dst is Var && last.dst.name in setOf("eax", "al", "rax") && last.src is Const) {
                b.stmts.removeAt(b.stmts.lastIndex)
            }
        }
        val call = Call(callee, args)
        val used = resultRegisterUsed(b, idx)
        for (c in CALLER_SAVED) st.written += c
        st.pending.clear()
        st.flags = null
        if (used != null) {
            val reg = X86Regs.lookup(used)!!
            vars.declare(reg.name, VarTable.typeForBits(reg.bits))
            b.stmts += Assign(Var(reg.name), call)
        } else {
            b.stmts += ExprStmt(call)
        }
    }

    private fun liftStringOp(b: Block, core: String, prefixes: List<String>, st: St) {
        val size = when (core.last()) { 'b' -> 1; 'w' -> 2; 'd' -> 4; else -> 8 }
        val rep = prefixes.any { it.startsWith("rep") }
        val rdi = Var("rdi")
        val rcx = Var("rcx")
        for (r in listOf("rdi", "rsi", "rcx")) readReg(X86Regs.lookup(r)!!, st)
        val bytes: Expr = if (rep) Ex.mul(rcx, Const(size.toLong(), 64)) else Const(size.toLong(), 64)
        if (core.startsWith("stos")) {
            val v = Var(when (size) { 1 -> "al"; 2 -> "ax"; 4 -> "eax"; else -> "rax" })
            readReg(X86Regs.lookup(v.name)!!, st)
            b.stmts += ExprStmt(Call(Sym("memset"), listOf(rdi, v, bytes)))
        } else {
            b.stmts += ExprStmt(Call(Sym("memcpy"), listOf(rdi, Var("rsi"), bytes)))
        }
        if (rep) { st.written += "rcx"; b.stmts += Assign(rcx, Const(0, 64)) }
    }

    private fun liftSseMove(b: Block, core: String, ops: List<Opd>, ins: Instruction, st: St) {
        val type = when (core) { "movss" -> "float"; "movsd" -> "double"; "movq" -> "uint64_t"; "movd" -> "uint32_t"; else -> "double" }
        val dst = ops[0]
        val src = ops[1]
        val v = if (src is MemOpd) memExpr(src, 0, ins, st, typeOverride = type) else readOperand(src, 128, ins, st)
        val s = if (dst is MemOpd) Assign(memExpr(dst, 0, ins, st, typeOverride = type), v) else writeOperand(dst, v, 128, ins, st)
        emit(b, s, st)
    }

    companion object {
        const val RET_MARK = "@retval"
        private const val MAX_UNBOUNDED_TABLE = 256
        private val SSE_MOVES = setOf("movss", "movsd", "movaps", "movups", "movapd", "movupd", "movdqa", "movdqu", "movq", "movd")
        private val SSE_ARITH = mapOf(
            "addsd" to ("+" to 64), "addss" to ("+" to 32), "subsd" to ("-" to 64), "subss" to ("-" to 32),
            "mulsd" to ("*" to 64), "mulss" to ("*" to 32), "divsd" to ("/" to 64), "divss" to ("/" to 32),
        )
    }
}
