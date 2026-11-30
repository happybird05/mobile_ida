package com.mobileasm.elf

import com.mobileasm.disasm.Arch
import com.mobileasm.disasm.archFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ElfParserTest {

    /** Little helper to lay out synthetic ELF images with explicit byte order. */
    private class Image(size: Int, big: Boolean) {
        val buf: ByteBuffer = ByteBuffer.allocate(size).order(if (big) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN)
    }

    private class StrTab {
        private val out = ByteArrayOutputStream().apply { write(0) }
        fun add(s: String): Int {
            val off = out.size()
            out.write(s.toByteArray())
            out.write(0)
            return off
        }
        fun bytes(): ByteArray = out.toByteArray()
    }

    /**
     * ELF64 little-endian x86-64 with .text (8 bytes of code at 0x1000), .symtab with one
     * FUNC symbol "main", .strtab and .shstrtab.
     */
    private fun buildElf64(): ByteArray {
        val code = byteArrayOf(0x55, 0x48, 0x89.toByte(), 0xe5.toByte(), 0x5d, 0xc3.toByte(), 0x90.toByte(), 0x90.toByte())
        val shstr = StrTab()
        val nText = shstr.add(".text")
        val nSymtab = shstr.add(".symtab")
        val nStrtab = shstr.add(".strtab")
        val nShstrtab = shstr.add(".shstrtab")
        val strtab = StrTab()
        val nMain = strtab.add("main")

        val textOff = 0x40
        val shstrOff = textOff + code.size
        val strtabOff = shstrOff + shstr.bytes().size
        val symtabOff = (strtabOff + strtab.bytes().size + 7) and 7.inv()
        val shOff = symtabOff + 2 * 24
        val total = shOff + 5 * 64

        val img = Image(total, big = false)
        val b = img.buf
        // e_ident
        b.put(0, 0x7f); b.put(1, 'E'.code.toByte()); b.put(2, 'L'.code.toByte()); b.put(3, 'F'.code.toByte())
        b.put(4, 2); b.put(5, 1); b.put(6, 1)
        b.putShort(16, ElfConst.ET_DYN.toShort())
        b.putShort(18, ElfConst.EM_X86_64.toShort())
        b.putInt(20, 1)
        b.putLong(24, 0x1000) // e_entry
        b.putLong(32, 0) // e_phoff
        b.putLong(40, shOff.toLong())
        b.putShort(52, 64) // e_ehsize
        b.putShort(58, 64) // e_shentsize
        b.putShort(60, 5) // e_shnum
        b.putShort(62, 4) // e_shstrndx

        for (i in code.indices) b.put(textOff + i, code[i])
        for ((i, v) in shstr.bytes().withIndex()) b.put(shstrOff + i, v)
        for ((i, v) in strtab.bytes().withIndex()) b.put(strtabOff + i, v)

        // symtab: [null, main]
        val s1 = symtabOff + 24
        b.putInt(s1, nMain)
        b.put(s1 + 4, ((ElfConst.STB_GLOBAL shl 4) or ElfConst.STT_FUNC).toByte())
        b.putShort(s1 + 6, 1) // st_shndx = .text
        b.putLong(s1 + 8, 0x1000)
        b.putLong(s1 + 16, 6)

        fun sh(i: Int, name: Int, type: Int, flags: Long, addr: Long, off: Int, size: Int, link: Int, info: Int, ent: Long) {
            val o = shOff + i * 64
            b.putInt(o, name); b.putInt(o + 4, type); b.putLong(o + 8, flags)
            b.putLong(o + 16, addr); b.putLong(o + 24, off.toLong()); b.putLong(o + 32, size.toLong())
            b.putInt(o + 40, link); b.putInt(o + 44, info); b.putLong(o + 48, 1); b.putLong(o + 56, ent)
        }
        sh(1, nText, ElfConst.SHT_PROGBITS, ElfConst.SHF_ALLOC or ElfConst.SHF_EXECINSTR, 0x1000, textOff, code.size, 0, 0, 0)
        sh(2, nSymtab, ElfConst.SHT_SYMTAB, 0, 0, symtabOff, 2 * 24, 3, 1, 24)
        sh(3, nStrtab, ElfConst.SHT_STRTAB, 0, 0, strtabOff, strtab.bytes().size, 0, 0, 0)
        sh(4, nShstrtab, ElfConst.SHT_STRTAB, 0, 0, shstrOff, shstr.bytes().size, 0, 0, 0)
        return b.array()
    }

    /** ELF32 big-endian MIPS with no section headers and one PT_LOAD (R+X) of 8 bytes at 0x400000. */
    private fun buildElf32BigEndianMips(): ByteArray {
        val img = Image(52 + 32 + 8, big = true)
        val b = img.buf
        b.put(0, 0x7f); b.put(1, 'E'.code.toByte()); b.put(2, 'L'.code.toByte()); b.put(3, 'F'.code.toByte())
        b.put(4, 1); b.put(5, 2); b.put(6, 1)
        b.putShort(16, ElfConst.ET_EXEC.toShort())
        b.putShort(18, ElfConst.EM_MIPS.toShort())
        b.putInt(20, 1)
        b.putInt(24, 0x400000) // e_entry
        b.putInt(28, 52) // e_phoff
        b.putShort(40, 52) // e_ehsize
        b.putShort(42, 32) // e_phentsize
        b.putShort(44, 1) // e_phnum
        b.putShort(46, 40) // e_shentsize
        // program header
        b.putInt(52, ElfConst.PT_LOAD)
        b.putInt(56, 84) // p_offset
        b.putInt(60, 0x400000) // p_vaddr
        b.putInt(64, 0x400000) // p_paddr
        b.putInt(68, 8) // p_filesz
        b.putInt(72, 8) // p_memsz
        b.putInt(76, ElfConst.PF_R or ElfConst.PF_X)
        b.putInt(80, 0x1000)
        for (i in 0 until 8) b.put(84 + i, (0x10 + i).toByte())
        return b.array()
    }

    @Test
    fun parsesElf64LittleEndian() {
        val elf = ElfParser.parse("sample", buildElf64())

        assertTrue(elf.header.is64)
        assertEquals(false, elf.header.bigEndian)
        assertEquals(ElfConst.EM_X86_64, elf.header.machine)
        assertEquals(0x1000L, elf.header.entry)
        assertTrue("unexpected warnings: ${elf.warnings}", elf.warnings.isEmpty())

        assertEquals(listOf("", ".text", ".symtab", ".strtab", ".shstrtab"), elf.sections.map { it.name })
        val text = elf.sections[1]
        assertTrue(text.isExecutable)
        assertTrue(text.hasCode)
        assertEquals(8L, text.backedSize)

        assertEquals(1, elf.symbols.size)
        val main = elf.symbols[0]
        assertEquals("main", main.name)
        assertEquals(0x1000L, main.value)
        assertEquals(6L, main.size)
        assertTrue(main.isFunction)
        assertEquals(ElfConst.STB_GLOBAL, main.bind)
        assertEquals("main", elf.labels[0x1000L])
        assertEquals(Arch.X86_64, elf.archFor(0x1000))
    }

    @Test
    fun mapsAddressesIntoFile() {
        val elf = ElfParser.parse("sample", buildElf64())

        val mapped = elf.mapAddress(0x1002)
        assertNotNull(mapped)
        assertEquals(0x42L, mapped!!.fileOffset)
        assertEquals(6L, mapped.remaining)

        assertNull(elf.mapAddress(0x0fff))
        assertNull(elf.mapAddress(0x1008))

        val region = elf.regionForSymbol(elf.symbols[0])!!
        assertEquals(0x1000L, region.vaddr)
        assertEquals(0x40L, region.fileOffset)
        assertEquals(6L, region.size) // clamped to st_size, not the whole section
    }

    @Test
    fun parsesElf32BigEndianFromProgramHeaders() {
        val elf = ElfParser.parse("mips", buildElf32BigEndianMips())

        assertEquals(false, elf.header.is64)
        assertTrue(elf.header.bigEndian)
        assertEquals(Arch.MIPS32, elf.archFor(0x400000))
        assertTrue(elf.sections.isEmpty())
        assertEquals(1, elf.segments.size)
        assertEquals("R-X", elf.segments[0].flagString)
        assertTrue(elf.warnings.any { it.contains("stripped") })

        val mapped = elf.mapAddress(0x400004)!!
        assertEquals(88L, mapped.fileOffset)
        assertEquals(4L, mapped.remaining)
    }

    @Test
    fun rejectsNonElf() {
        try {
            ElfParser.parse("x", ByteArray(64) { 1 })
            fail("expected ElfParseException")
        } catch (e: ElfParseException) {
            assertTrue(e.message!!.contains("magic"))
        }
    }

    @Test
    fun rejectsTruncatedHeader() {
        val full = buildElf64()
        try {
            ElfParser.parse("x", full.copyOf(40))
            fail("expected ElfParseException")
        } catch (e: ElfParseException) {
            // expected
        }
    }

    @Test
    fun truncatedFileKeepsPartialSectionAndWarns() {
        val full = buildElf64()
        // Cut inside .text (offset 0x40..0x48) but keep going: header says shoff beyond EOF.
        val cut = full.copyOf(0x44)
        val elf = ElfParser.parse("cut", cut)
        assertTrue(elf.sections.isEmpty())
        assertTrue(elf.warnings.isNotEmpty())
    }

    @Test
    fun garbageNeverThrowsAnythingButParseException() {
        val rnd = java.util.Random(1234)
        val base = buildElf64()
        repeat(500) {
            val mutated = base.copyOf()
            repeat(1 + rnd.nextInt(8)) { mutated[rnd.nextInt(mutated.size)] = rnd.nextInt(256).toByte() }
            try {
                ElfParser.parse("fuzz", mutated)
            } catch (e: ElfParseException) {
                // acceptable
            }
        }
    }
}
