package com.mobileasm.elf

import com.mobileasm.elf.ElfConst.EM_ARM
import com.mobileasm.elf.ElfConst.ET_REL
import com.mobileasm.elf.ElfConst.PT_LOAD
import com.mobileasm.elf.ElfConst.SHN_LORESERVE
import com.mobileasm.elf.ElfConst.SHT_NOBITS
import com.mobileasm.elf.ElfConst.STB_GLOBAL
import com.mobileasm.elf.ElfConst.STB_WEAK
import com.mobileasm.elf.ElfConst.STT_FUNC
import com.mobileasm.elf.ElfConst.STT_GNU_IFUNC
import com.mobileasm.elf.ElfConst.STT_NOTYPE

/** A parsed ELF image. [data] is the complete file; all offsets index into it. */
class ElfFile(
    val name: String,
    val data: ByteArray,
    val header: ElfHeader,
    val sections: List<ElfSection>,
    val segments: List<ElfSegment>,
    val symbols: List<ElfSymbol>,
    val warnings: List<String>,
    /** GOT slot address -> imported symbol name (x86-64 `.rela.plt`/`.rela.dyn`). */
    val gotNames: Map<Long, String> = emptyMap(),
) {
    private val codeSections = sections.filter { it.isAlloc && it.hasCode }
    private val otherSections = sections.filter { it.isAlloc && !it.isExecutable && it.type != SHT_NOBITS && it.backedSize > 0 }
    private val loadSegments = segments.filter { it.type == PT_LOAD && it.backedSize > 0 }

    /** Entry point with the Thumb bit cleared on ARM. */
    val entryAddress: Long
        get() = if (header.machine == EM_ARM) header.entry and 1L.inv() else header.entry

    /** Sections that contain file-backed machine code. */
    val executableSections: List<ElfSection> get() = codeSections

    /** Map a virtual address to a file offset, preferring executable sections. */
    fun mapAddress(vaddr: Long): MappedRange? {
        for (s in codeSections) {
            val d = delta(vaddr, s.addr, s.backedSize)
            if (d >= 0) return MappedRange(s.offset + d, s.backedSize - d)
        }
        for (s in otherSections) {
            val d = delta(vaddr, s.addr, s.backedSize)
            if (d >= 0) return MappedRange(s.offset + d, s.backedSize - d)
        }
        for (p in loadSegments) {
            val d = delta(vaddr, p.vaddr, p.backedSize)
            if (d >= 0) return MappedRange(p.offset + d, p.backedSize - d)
        }
        return null
    }

    /** Offset of [vaddr] from [base] if it lies inside `[base, base + size)` (unsigned), else -1. */
    private fun delta(vaddr: Long, base: Long, size: Long): Long {
        val d = vaddr - base
        return if (java.lang.Long.compareUnsigned(d, size) < 0) d else -1L
    }

    fun regionForAddress(vaddr: Long, title: String): CodeRegion? {
        val mapped = mapAddress(vaddr) ?: return null
        return CodeRegion(title, vaddr, mapped.fileOffset, mapped.remaining)
    }

    fun regionForSection(section: ElfSection): CodeRegion? {
        if (section.type == SHT_NOBITS || section.backedSize <= 0) return null
        return CodeRegion(section.name, section.addr, section.offset, section.backedSize)
    }

    fun regionForSymbol(sym: ElfSymbol): CodeRegion? {
        if (!sym.isDefined || sym.sectionIndex >= SHN_LORESERVE) return null
        val addr = if (header.machine == EM_ARM && sym.isFunction) sym.value and 1L.inv() else sym.value

        if (header.type == ET_REL) {
            // In relocatable objects st_value is an offset into the symbol's section.
            val sec = sections.getOrNull(sym.sectionIndex) ?: return null
            if (sec.type == SHT_NOBITS || addr < 0 || addr >= sec.backedSize) return null
            val remaining = sec.backedSize - addr
            val size = if (sym.size > 0) minOf(sym.size, remaining) else remaining
            return CodeRegion(sym.name, addr, sec.offset + addr, size)
        }

        val mapped = mapAddress(addr) ?: return null
        val size = if (sym.size > 0) minOf(sym.size, mapped.remaining) else mapped.remaining
        return CodeRegion(sym.name, addr, mapped.fileOffset, size)
    }

    fun findSymbol(name: String): ElfSymbol? =
        symbols.firstOrNull { it.isDefined && it.name == name }

    /**
     * Like [regionForSymbol], but for stripped-size symbols (st_size == 0) the region
     * ends at the next known label instead of running to the end of the section.
     */
    fun regionForFunction(sym: ElfSymbol): CodeRegion? {
        val region = regionForSymbol(sym) ?: return null
        if (sym.size > 0 || header.type == ET_REL) return region
        val end = nextLabelAfter(region.vaddr) ?: return region
        val limited = end - region.vaddr
        return if (limited in 1 until region.size) region.copy(size = limited) else region
    }

    /**
     * The code region of the function that starts at [vaddr]: its symbol's size when known,
     * otherwise up to the next label.
     */
    fun functionRegionAt(vaddr: Long, title: String): CodeRegion? {
        val sym = symbols.firstOrNull { it.isFunction && it.isDefined && it.size > 0 && (it.value and 1L.inv()) == vaddr }
        if (sym != null) regionForSymbol(sym)?.let { return it }
        val region = regionForAddress(vaddr, title) ?: return null
        val end = nextLabelAfter(vaddr)
        return if (end != null && end > vaddr && end - vaddr < region.size) region.copy(size = end - vaddr) else region
    }

    private val sortedLabelAddresses: LongArray by lazy(LazyThreadSafetyMode.PUBLICATION) {
        labels.keys.sortedBy { it.toULong() }.toLongArray()
    }

    /** Smallest label address strictly greater than [addr], if any. */
    fun nextLabelAfter(addr: Long): Long? {
        val a = sortedLabelAddresses
        var lo = 0
        var hi = a.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (java.lang.Long.compareUnsigned(a[mid], addr) > 0) {
                found = mid
                hi = mid - 1
            } else {
                lo = mid + 1
            }
        }
        return if (found >= 0) a[found] else null
    }

    // ---- imports / PLT / data ---------------------------------------------

    /** PLT stub address -> imported function name (x86-64 `.plt`, `.plt.sec`, `.plt.got`). */
    val pltNames: Map<Long, String> by lazy(LazyThreadSafetyMode.PUBLICATION) { buildPltNames() }

    private fun buildPltNames(): Map<Long, String> {
        if (gotNames.isEmpty()) return emptyMap()
        val out = HashMap<Long, String>()
        for (s in sections) {
            if (!s.hasCode || s.name !in PLT_SECTIONS) continue
            val stride = if (s.name == ".plt.got") 8 else 16
            var i = 0L
            while (i + 6 <= s.backedSize) {
                val o = (s.offset + i).toInt()
                // jmp qword ptr [rip + disp32]  =  ff 25 disp32
                if (data[o] == 0xff.toByte() && data[o + 1] == 0x25.toByte()) {
                    val disp = (data[o + 2].toInt() and 0xff) or
                        ((data[o + 3].toInt() and 0xff) shl 8) or
                        ((data[o + 4].toInt() and 0xff) shl 16) or
                        ((data[o + 5].toInt() and 0xff) shl 24)
                    val slot = s.addr + i + 6 + disp
                    val name = gotNames[slot]
                    if (name != null) out.putIfAbsent(s.addr + (i / stride) * stride, name)
                    i += 6
                } else {
                    i++
                }
            }
        }
        return out
    }

    /** Defined data symbols (STT_OBJECT / STT_TLS) by address. */
    val dataLabels: Map<Long, String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val out = HashMap<Long, String>()
        for (s in symbols) {
            if (s.isDefined && s.isObject && s.name.isNotEmpty() && s.sectionIndex < SHN_LORESERVE) {
                out.putIfAbsent(s.value, s.name)
            }
        }
        out
    }

    /**
     * Read a NUL-terminated printable string at [vaddr] if it lies in non-executable file data.
     * Returns null for anything that does not look like text (at least two characters).
     */
    fun readCString(vaddr: Long, maxLength: Int = 400): String? {
        val mapped = mapAddress(vaddr) ?: return null
        if (codeSections.any { it.addr <= vaddr && java.lang.Long.compareUnsigned(vaddr - it.addr, it.backedSize) < 0 }) {
            return null
        }
        val start = mapped.fileOffset.toInt()
        val limit = minOf(mapped.remaining, maxLength.toLong(), (data.size - start).toLong()).toInt()
        val sb = StringBuilder()
        for (i in 0 until limit) {
            val b = data[start + i].toInt() and 0xff
            if (b == 0) return if (sb.length >= 2) sb.toString() else null
            if (b == '\n'.code || b == '\t'.code || b == '\r'.code || (b in 0x20..0x7e)) sb.append(b.toChar()) else return null
        }
        return null // unterminated within the window
    }

    private companion object {
        val PLT_SECTIONS = setOf(".plt", ".plt.sec", ".plt.got", ".plt.bnd")
    }

    // ---- labels ----------------------------------------------------------

    /** Address -> raw symbol name, used to annotate the listing. Empty for relocatable objects. */
    val labels: Map<Long, String> by lazy(LazyThreadSafetyMode.PUBLICATION) { buildLabels() }

    private fun buildLabels(): Map<Long, String> {
        if (header.type == ET_REL) return emptyMap()
        val best = HashMap<Long, ElfSymbol>()
        for (s in symbols) {
            if (s.name.isEmpty() || !s.isDefined || s.sectionIndex >= SHN_LORESERVE) continue
            if (s.type != STT_FUNC && s.type != STT_NOTYPE && s.type != STT_GNU_IFUNC) continue
            if (s.name.startsWith("\$")) continue // ARM mapping symbols ($a, $t, $d)
            val key = if (header.machine == EM_ARM && s.isFunction) s.value and 1L.inv() else s.value
            val current = best[key]
            if (current == null || rank(s) > rank(current)) best[key] = s
        }
        val result = HashMap<Long, String>()
        for ((addr, sym) in best) result[addr] = sym.name
        for ((addr, name) in pltNames) result.putIfAbsent(addr, "$name@plt")
        return result
    }

    private fun rank(s: ElfSymbol): Int =
        (if (s.isFunction) 4 else 0) + when (s.bind) {
            STB_GLOBAL -> 2
            STB_WEAK -> 1
            else -> 0
        }

    // ---- ARM / Thumb heuristics -----------------------------------------

    private val armMappingSymbols: List<ElfSymbol> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        symbols.filter { it.name.startsWith("\$a") || it.name.startsWith("\$t") || it.name.startsWith("\$d") }
            .sortedBy { it.value.toULong() }
    }

    /** True if any defined function symbol has the Thumb bit set. */
    val hasThumbFunctions: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) {
        symbols.any { it.isFunction && it.isDefined && (it.value and 1L) != 0L }
    }

    /**
     * Use ARM mapping symbols ($a/$t/$d) to decide whether [vaddr] is Thumb code.
     * Returns null when the file has no mapping symbols or [vaddr] is in a data run.
     */
    fun isThumbAt(vaddr: Long): Boolean? {
        val m = armMappingSymbols
        if (m.isEmpty()) return null
        var lo = 0
        var hi = m.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (java.lang.Long.compareUnsigned(m[mid].value, vaddr) <= 0) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (found < 0) return null
        val n = m[found].name
        return when {
            n.startsWith("\$t") -> true
            n.startsWith("\$a") -> false
            else -> null
        }
    }
}
