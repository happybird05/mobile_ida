package com.mobileasm.elf

import com.mobileasm.elf.ElfConst.SHT_DYNSYM
import com.mobileasm.elf.ElfConst.SHT_NOBITS
import com.mobileasm.elf.ElfConst.SHT_NULL
import com.mobileasm.elf.ElfConst.SHT_STRTAB
import com.mobileasm.elf.ElfConst.SHT_SYMTAB
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Bounds-checked ELF32/ELF64 parser (little- or big-endian).
 *
 * Malformed input never reads outside [ByteArray]; structural problems that still leave a
 * usable file (e.g. a truncated section) are reported through [ElfFile.warnings].
 */
object ElfParser {
    private const val MAX_SYMBOLS = 2_000_000
    private const val MAX_NAME_LENGTH = 4096

    fun parse(name: String, data: ByteArray): ElfFile {
        try {
            return parseInternal(name, data)
        } catch (e: IndexOutOfBoundsException) {
            throw ElfParseException("Truncated or corrupt ELF file")
        }
    }

    private class Reader(private val buf: ByteBuffer) {
        constructor(data: ByteArray, bigEndian: Boolean) : this(
            ByteBuffer.wrap(data).order(if (bigEndian) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN),
        )

        fun u8(o: Long): Int = buf.get(idx(o)).toInt() and 0xff
        fun u16(o: Long): Int = buf.getShort(idx(o)).toInt() and 0xffff
        fun u32(o: Long): Long = buf.getInt(idx(o)).toLong() and 0xffffffffL
        fun u64(o: Long): Long = buf.getLong(idx(o))
        fun word(o: Long, is64: Boolean): Long = if (is64) u64(o) else u32(o)

        private fun idx(o: Long): Int {
            if (o < 0 || o > Int.MAX_VALUE) throw IndexOutOfBoundsException("offset $o")
            return o.toInt()
        }
    }

    private class RawSection(
        val nameIndex: Long,
        val type: Int,
        val flags: Long,
        val addr: Long,
        val offset: Long,
        val size: Long,
        val link: Int,
        val info: Int,
        val align: Long,
        val entSize: Long,
    )

    private fun parseInternal(name: String, data: ByteArray): ElfFile {
        if (data.size < 16 ||
            data[0] != 0x7f.toByte() || data[1] != 'E'.code.toByte() ||
            data[2] != 'L'.code.toByte() || data[3] != 'F'.code.toByte()
        ) {
            throw ElfParseException("Not an ELF file (bad magic)")
        }
        val is64 = when (data[4].toInt()) {
            1 -> false
            2 -> true
            else -> throw ElfParseException("Invalid ELF class ${data[4].toInt()}")
        }
        val bigEndian = when (data[5].toInt()) {
            1 -> false
            2 -> true
            else -> throw ElfParseException("Invalid ELF data encoding ${data[5].toInt()}")
        }
        val ehSize = if (is64) 64 else 52
        if (data.size < ehSize) throw ElfParseException("Truncated ELF header")

        val r = Reader(data, bigEndian)
        val warnings = mutableListOf<String>()

        val header = if (is64) {
            ElfHeader(
                is64 = true, bigEndian = bigEndian,
                osAbi = r.u8(7), abiVersion = r.u8(8),
                type = r.u16(16), machine = r.u16(18), version = r.u32(20),
                entry = r.u64(24), phOff = r.u64(32), shOff = r.u64(40), flags = r.u32(48),
                phEntSize = r.u16(54), phNum = r.u16(56),
                shEntSize = r.u16(58), shNum = r.u16(60), shStrIndex = r.u16(62),
            )
        } else {
            ElfHeader(
                is64 = false, bigEndian = bigEndian,
                osAbi = r.u8(7), abiVersion = r.u8(8),
                type = r.u16(16), machine = r.u16(18), version = r.u32(20),
                entry = r.u32(24), phOff = r.u32(28), shOff = r.u32(32), flags = r.u32(36),
                phEntSize = r.u16(42), phNum = r.u16(44),
                shEntSize = r.u16(46), shNum = r.u16(48), shStrIndex = r.u16(50),
            )
        }

        val segments = parseSegments(r, header, data.size.toLong(), warnings)
        val sections = parseSections(r, header, data.size.toLong(), warnings)
        val symbols = parseSymbols(r, header, sections, data.size.toLong(), warnings)
        val gotNames = parseImportSlots(r, header, sections)

        if (sections.isEmpty() && segments.isEmpty()) {
            warnings += "File has neither section headers nor program headers"
        } else if (sections.isEmpty()) {
            warnings += "No section headers (stripped); disassembly uses program headers"
        }

        return ElfFile(name, data, header, sections, segments, symbols, warnings, gotNames)
    }

    // ---- program headers --------------------------------------------------

    private fun parseSegments(
        r: Reader,
        h: ElfHeader,
        fileSize: Long,
        warnings: MutableList<String>,
    ): List<ElfSegment> {
        if (h.phOff == 0L || h.phNum == 0) return emptyList()
        val minEntry = if (h.is64) 56 else 32
        if (h.phEntSize < minEntry) {
            warnings += "Program header entry size ${h.phEntSize} is too small; ignoring program headers"
            return emptyList()
        }
        val fit = tableFit(h.phOff, h.phEntSize, h.phNum.toLong(), fileSize)
        if (fit < h.phNum) warnings += "Program header table extends past end of file ($fit of ${h.phNum} entries kept)"

        val out = ArrayList<ElfSegment>(fit)
        for (i in 0 until fit) {
            val o = h.phOff + i.toLong() * h.phEntSize
            val seg = if (h.is64) {
                val offset = r.u64(o + 8)
                val fileSz = r.u64(o + 32)
                ElfSegment(
                    type = r.u32(o).toInt(), flags = r.u32(o + 4).toInt(),
                    offset = offset, vaddr = r.u64(o + 16), paddr = r.u64(o + 24),
                    fileSize = fileSz, memSize = r.u64(o + 40), align = r.u64(o + 48),
                    backedSize = backed(offset, fileSz, fileSize),
                )
            } else {
                val offset = r.u32(o + 4)
                val fileSz = r.u32(o + 16)
                ElfSegment(
                    type = r.u32(o).toInt(), flags = r.u32(o + 24).toInt(),
                    offset = offset, vaddr = r.u32(o + 8), paddr = r.u32(o + 12),
                    fileSize = fileSz, memSize = r.u32(o + 20), align = r.u32(o + 28),
                    backedSize = backed(offset, fileSz, fileSize),
                )
            }
            if (seg.backedSize < seg.fileSize) {
                warnings += "Segment $i extends past end of file (file truncated?)"
            }
            out += seg
        }
        return out
    }

    // ---- section headers --------------------------------------------------

    private fun readRawSection(r: Reader, h: ElfHeader, o: Long): RawSection =
        if (h.is64) {
            RawSection(
                nameIndex = r.u32(o), type = r.u32(o + 4).toInt(), flags = r.u64(o + 8),
                addr = r.u64(o + 16), offset = r.u64(o + 24), size = r.u64(o + 32),
                link = r.u32(o + 40).toInt(), info = r.u32(o + 44).toInt(),
                align = r.u64(o + 48), entSize = r.u64(o + 56),
            )
        } else {
            RawSection(
                nameIndex = r.u32(o), type = r.u32(o + 4).toInt(), flags = r.u32(o + 8),
                addr = r.u32(o + 12), offset = r.u32(o + 16), size = r.u32(o + 20),
                link = r.u32(o + 24).toInt(), info = r.u32(o + 28).toInt(),
                align = r.u32(o + 32), entSize = r.u32(o + 36),
            )
        }

    private fun parseSections(
        r: Reader,
        h: ElfHeader,
        fileSize: Long,
        warnings: MutableList<String>,
    ): List<ElfSection> {
        if (h.shOff == 0L) return emptyList()
        val minEntry = if (h.is64) 64 else 40
        if (h.shEntSize < minEntry) {
            warnings += "Section header entry size ${h.shEntSize} is too small; ignoring section headers"
            return emptyList()
        }
        if (backed(h.shOff, minEntry.toLong(), fileSize) < minEntry) {
            warnings += "Section header table is outside the file; ignoring section headers"
            return emptyList()
        }

        var count = h.shNum.toLong()
        var strIndex = h.shStrIndex
        // Extended numbering: the real values live in section header 0.
        if (count == 0L || strIndex == 0xffff) {
            val first = readRawSection(r, h, h.shOff)
            if (count == 0L) count = first.size
            if (strIndex == 0xffff) strIndex = first.link
        }
        if (count <= 0L) return emptyList()
        val fit = tableFit(h.shOff, h.shEntSize, count, fileSize)
        if (fit < count) warnings += "Section header table extends past end of file ($fit of $count entries kept)"
        if (fit <= 0) return emptyList()

        val raws = ArrayList<RawSection>(fit)
        for (i in 0 until fit) raws += readRawSection(r, h, h.shOff + i.toLong() * h.shEntSize)

        val shstr = raws.getOrNull(strIndex)?.takeIf { it.type == SHT_STRTAB }
        if (shstr == null && strIndex != 0) warnings += "Invalid section name string table index $strIndex"

        val out = ArrayList<ElfSection>(fit)
        for ((i, s) in raws.withIndex()) {
            val sectionName = if (shstr != null) {
                readCString(r, shstr.offset, backed(shstr.offset, shstr.size, fileSize), s.nameIndex)
            } else {
                ""
            }
            val backedSize = if (s.type == SHT_NOBITS || s.type == SHT_NULL) 0L else backed(s.offset, s.size, fileSize)
            if (s.type != SHT_NOBITS && s.type != SHT_NULL && backedSize < s.size) {
                warnings += "Section ${sectionName.ifEmpty { "#$i" }} extends past end of file (file truncated?)"
            }
            out += ElfSection(
                index = i, name = sectionName, type = s.type, flags = s.flags,
                addr = s.addr, offset = s.offset, size = s.size, backedSize = backedSize,
                link = s.link, info = s.info, align = s.align, entSize = s.entSize,
            )
        }
        return out
    }

    // ---- symbols ----------------------------------------------------------

    private fun parseSymbols(
        r: Reader,
        h: ElfHeader,
        sections: List<ElfSection>,
        fileSize: Long,
        warnings: MutableList<String>,
    ): List<ElfSymbol> {
        val defaultEntry = if (h.is64) 24L else 16L
        val seen = HashSet<Triple<String, Long, Int>>()
        val out = ArrayList<ElfSymbol>()

        for (sec in sections) {
            if (sec.type != SHT_SYMTAB && sec.type != SHT_DYNSYM) continue
            val strtab = sections.getOrNull(sec.link)?.takeIf { it.type == SHT_STRTAB }
            if (strtab == null) {
                warnings += "Symbol table ${sec.name} has no valid string table"
                continue
            }
            val entSize = if (sec.entSize > 0) sec.entSize else defaultEntry
            if (entSize < defaultEntry) {
                warnings += "Symbol table ${sec.name} has invalid entry size $entSize"
                continue
            }
            val count = sec.backedSize / entSize
            val isDynamic = sec.type == SHT_DYNSYM

            var i = 1L // entry 0 is the null symbol
            while (i < count && out.size < MAX_SYMBOLS) {
                val o = sec.offset + i * entSize
                val nameIdx = r.u32(o)
                val info: Int
                val other: Int
                val shndx: Int
                val value: Long
                val size: Long
                if (h.is64) {
                    info = r.u8(o + 4)
                    other = r.u8(o + 5)
                    shndx = r.u16(o + 6)
                    value = r.u64(o + 8)
                    size = r.u64(o + 16)
                } else {
                    value = r.u32(o + 4)
                    size = r.u32(o + 8)
                    info = r.u8(o + 12)
                    other = r.u8(o + 13)
                    shndx = r.u16(o + 14)
                }
                val symName = readCString(r, strtab.offset, strtab.backedSize, nameIdx)
                if (seen.add(Triple(symName, value, info and 0xf))) {
                    out += ElfSymbol(symName, value, size, info, other, shndx, isDynamic)
                }
                i++
            }
            if (out.size >= MAX_SYMBOLS) {
                warnings += "Symbol table truncated at $MAX_SYMBOLS entries"
                break
            }
        }

        // Defined symbols first, by address (unsigned); undefined imports last.
        out.sortWith(compareBy<ElfSymbol>({ !it.isDefined }, { it.value.toULong() }, { it.name }))
        return out
    }

    // ---- imports (GOT slots) ---------------------------------------------

    private const val R_X86_64_GLOB_DAT = 6
    private const val R_X86_64_JUMP_SLOT = 7
    private const val MAX_RELOCATIONS = 1_000_000

    /**
     * Map GOT slot address -> imported symbol name, from `.rela.plt` / `.rela.dyn`
     * (x86-64 only). Lets callers resolve PLT stubs and `call [rip+x]` to names like `puts`.
     */
    private fun parseImportSlots(r: Reader, h: ElfHeader, sections: List<ElfSection>): Map<Long, String> {
        if (h.machine != ElfConst.EM_X86_64 || !h.is64) return emptyMap()
        val out = HashMap<Long, String>()
        for (sec in sections) {
            if (sec.type != ElfConst.SHT_RELA) continue
            val dynsym = sections.getOrNull(sec.link)?.takeIf { it.type == SHT_DYNSYM } ?: continue
            val strtab = sections.getOrNull(dynsym.link)?.takeIf { it.type == SHT_STRTAB } ?: continue
            val count = minOf(sec.backedSize / 24, MAX_RELOCATIONS.toLong())
            for (i in 0 until count) {
                val o = sec.offset + i * 24
                val slot = r.u64(o)
                val info = r.u64(o + 8)
                val type = (info and 0xffffffffL).toInt()
                if (type != R_X86_64_GLOB_DAT && type != R_X86_64_JUMP_SLOT) continue
                val symIndex = info ushr 32
                if (symIndex <= 0L) continue
                val symOff = dynsym.offset + symIndex * 24
                if (symIndex > Int.MAX_VALUE || symOff + 24 > dynsym.offset + dynsym.backedSize) continue
                val name = readCString(r, strtab.offset, strtab.backedSize, r.u32(symOff))
                if (name.isNotEmpty()) out[slot] = name
            }
        }
        return out
    }

    // ---- helpers ----------------------------------------------------------

    /** Bytes of `[offset, offset + size)` that lie inside a file of [fileSize] bytes. */
    private fun backed(offset: Long, size: Long, fileSize: Long): Long {
        if (offset < 0 || offset > fileSize || size <= 0) return 0L
        return minOf(size, fileSize - offset) // size may be "negative" if >= 2^63; treated as 0 above
    }

    /** How many table entries of [entSize] bytes starting at [off] fit inside the file. */
    private fun tableFit(off: Long, entSize: Int, count: Long, fileSize: Long): Int {
        if (off < 0 || off >= fileSize || entSize <= 0 || count <= 0) return 0
        val fits = (fileSize - off) / entSize
        return minOf(count, fits, Int.MAX_VALUE.toLong()).toInt()
    }

    /** Read a NUL-terminated string at `tableOffset + nameOffset`, bounded by [tableSize]. */
    private fun readCString(r: Reader, tableOffset: Long, tableSize: Long, nameOffset: Long): String {
        if (nameOffset < 0 || nameOffset >= tableSize) return ""
        val start = tableOffset + nameOffset
        val limit = minOf(tableSize - nameOffset, MAX_NAME_LENGTH.toLong()).toInt()
        val bytes = ByteArray(limit)
        var n = 0
        while (n < limit) {
            val b = r.u8(start + n)
            if (b == 0) break
            bytes[n++] = b.toByte()
        }
        return String(bytes, 0, n, Charsets.UTF_8)
    }
}
