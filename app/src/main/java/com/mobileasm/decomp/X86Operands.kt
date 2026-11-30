package com.mobileasm.decomp

/** Parsed x86 operand (from Capstone's Intel-syntax text). */
internal sealed interface Opd

internal data class RegOpd(
    val name: String,
    val bits: Int,
    /** The full-width architectural register this one aliases (eax -> rax). */
    val canon: String,
    val high8: Boolean = false,
) : Opd

internal data class ImmOpd(val value: Long) : Opd

internal data class MemOpd(
    val seg: String?,
    val base: RegOpd?,
    val index: RegOpd?,
    val scale: Int,
    val disp: Long,
    /** Access width from a `... ptr` prefix, or 0 if the text had none. */
    val bits: Int,
) : Opd {
    val isRipRelative: Boolean get() = base?.name == "rip"
}

/** Anything we could not make sense of; carried through verbatim. */
internal data class OtherOpd(val text: String) : Opd

internal object X86Regs {
    private val table = HashMap<String, RegOpd>()

    init {
        val legacy = listOf("ax" to "rax", "bx" to "rbx", "cx" to "rcx", "dx" to "rdx", "si" to "rsi", "di" to "rdi", "bp" to "rbp", "sp" to "rsp")
        for ((w, q) in legacy) {
            val stem = w // "ax"
            table[q] = RegOpd(q, 64, q)
            table["e$stem"] = RegOpd("e$stem", 32, q)
            table[stem] = RegOpd(stem, 16, q)
        }
        for (r in listOf("a", "b", "c", "d")) {
            val q = "r${r}x"
            table["${r}l"] = RegOpd("${r}l", 8, q)
            table["${r}h"] = RegOpd("${r}h", 8, q, high8 = true)
        }
        for ((n, q) in listOf("sil" to "rsi", "dil" to "rdi", "bpl" to "rbp", "spl" to "rsp")) table[n] = RegOpd(n, 8, q)
        for (i in 8..15) {
            val q = "r$i"
            table[q] = RegOpd(q, 64, q)
            table["${q}d"] = RegOpd("${q}d", 32, q)
            table["${q}w"] = RegOpd("${q}w", 16, q)
            table["${q}b"] = RegOpd("${q}b", 8, q)
        }
        table["rip"] = RegOpd("rip", 64, "rip")
        for (i in 0..31) {
            table["xmm$i"] = RegOpd("xmm$i", 128, "xmm$i")
            table["ymm$i"] = RegOpd("ymm$i", 256, "xmm$i")
        }
    }

    fun lookup(name: String): RegOpd? = table[name.lowercase()]

    /** Every name (any width) that aliases [canon], widest first. */
    fun aliases(canon: String): List<RegOpd> = table.values.filter { it.canon == canon }.sortedByDescending { it.bits }
}

internal object X86OperandParser {
    private val sizePrefix = Regex("^(byte|word|dword|qword|fword|tbyte|oword|xmmword|ymmword|zmmword)\\s+ptr\\s+", RegexOption.IGNORE_CASE)
    private val segPrefix = Regex("^(fs|gs|es|cs|ss|ds):", RegexOption.IGNORE_CASE)

    private val sizeBits = mapOf(
        "byte" to 8, "word" to 16, "dword" to 32, "qword" to 64, "fword" to 80,
        "tbyte" to 80, "oword" to 128, "xmmword" to 128, "ymmword" to 256, "zmmword" to 512,
    )

    fun parseAll(text: String): List<Opd> {
        val t = text.trim()
        if (t.isEmpty()) return emptyList()
        return splitTopLevel(t).map { parse(it) }
    }

    /** Split on commas that are not inside `[...]`. */
    private fun splitTopLevel(text: String): List<String> {
        val parts = ArrayList<String>()
        var depth = 0
        val cur = StringBuilder()
        for (ch in text) {
            when {
                ch == '[' -> { depth++; cur.append(ch) }
                ch == ']' -> { depth--; cur.append(ch) }
                ch == ',' && depth == 0 -> { parts += cur.toString(); cur.setLength(0) }
                else -> cur.append(ch)
            }
        }
        parts += cur.toString()
        return parts
    }

    fun parse(raw: String): Opd {
        var t = raw.trim()
        if ('[' in t) return parseMemory(t)
        X86Regs.lookup(t)?.let { return it }
        parseNumber(t)?.let { return ImmOpd(it) }
        return OtherOpd(t)
    }

    private fun parseMemory(text: String): Opd {
        var t = text
        var bits = 0
        sizePrefix.find(t)?.let {
            bits = sizeBits[it.groupValues[1].lowercase()] ?: 0
            t = t.substring(it.range.last + 1)
        }
        var seg: String? = null
        segPrefix.find(t)?.let {
            seg = it.groupValues[1].lowercase()
            t = t.substring(it.range.last + 1)
        }
        val open = t.indexOf('[')
        val close = t.lastIndexOf(']')
        if (open < 0 || close < open) return OtherOpd(text)
        val inner = t.substring(open + 1, close)

        var base: RegOpd? = null
        var index: RegOpd? = null
        var scale = 1
        var disp = 0L

        // Tokenise "rax + rdx*4 - 0x10" into signed terms.
        var sign = 1
        val term = StringBuilder()
        fun flush(): Boolean {
            val s = term.toString().trim()
            term.setLength(0)
            if (s.isEmpty()) return true
            val star = s.indexOf('*')
            if (star >= 0) {
                val reg = X86Regs.lookup(s.substring(0, star).trim()) ?: return false
                val sc = parseNumber(s.substring(star + 1).trim()) ?: return false
                index = reg
                scale = sc.toInt()
                return true
            }
            val reg = X86Regs.lookup(s)
            if (reg != null) {
                if (base == null) base = reg else if (index == null) { index = reg; scale = 1 } else return false
                return true
            }
            val n = parseNumber(s) ?: return false
            disp += sign * n
            return true
        }
        for (ch in inner) {
            if (ch == '+' || ch == '-') {
                if (!flush()) return OtherOpd(text)
                sign = if (ch == '+') 1 else -1
            } else {
                term.append(ch)
            }
        }
        if (!flush()) return OtherOpd(text)
        return MemOpd(seg, base, index, scale, disp, bits)
    }

    /** Parses `12`, `-12`, `0x1f`, `-0x1f`. Hex values wider than 63 bits wrap (two's complement). */
    fun parseNumber(text: String): Long? {
        var s = text.trim()
        if (s.isEmpty()) return null
        var neg = false
        if (s.startsWith("-")) { neg = true; s = s.substring(1).trim() }
        val v = try {
            if (s.startsWith("0x") || s.startsWith("0X")) {
                java.lang.Long.parseUnsignedLong(s.substring(2), 16)
            } else if (s.all { it.isDigit() }) {
                java.lang.Long.parseUnsignedLong(s, 10)
            } else {
                return null
            }
        } catch (_: NumberFormatException) {
            return null
        }
        return if (neg) -v else v
    }
}
