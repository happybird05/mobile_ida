package com.mobileasm.decomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class X86OperandParserTest {
    private fun mem(text: String) = X86OperandParser.parse(text) as MemOpd

    @Test
    fun registersAndAliases() {
        val eax = X86OperandParser.parse("eax") as RegOpd
        assertEquals("rax", eax.canon)
        assertEquals(32, eax.bits)
        val ah = X86OperandParser.parse("ah") as RegOpd
        assertTrue(ah.high8)
        assertEquals("r8", (X86OperandParser.parse("r8d") as RegOpd).canon)
        assertEquals("rsi", (X86OperandParser.parse("sil") as RegOpd).canon)
    }

    @Test
    fun immediates() {
        assertEquals(ImmOpd(0x10), X86OperandParser.parse("0x10"))
        assertEquals(ImmOpd(-1), X86OperandParser.parse("-1"))
        assertEquals(ImmOpd(-0x10), X86OperandParser.parse("-0x10"))
        assertEquals(ImmOpd(-1L), X86OperandParser.parse("0xffffffffffffffff"))
    }

    @Test
    fun memoryOperands() {
        val local = mem("dword ptr [rbp - 0x14]")
        assertEquals("rbp", local.base!!.name)
        assertEquals(-0x14L, local.disp)
        assertEquals(32, local.bits)

        val indexed = mem("qword ptr [rax + rdx*8 + 0x10]")
        assertEquals("rax", indexed.base!!.name)
        assertEquals("rdx", indexed.index!!.name)
        assertEquals(8, indexed.scale)
        assertEquals(0x10L, indexed.disp)

        val rip = mem("[rip + 0x2f0e]")
        assertTrue(rip.isRipRelative)
        assertEquals(0x2f0eL, rip.disp)

        val tls = mem("qword ptr fs:[0x28]")
        assertEquals("fs", tls.seg)
        assertNull(tls.base)
        assertEquals(0x28L, tls.disp)

        val scaledOnly = mem("[rax*4]")
        assertNull(scaledOnly.base)
        assertEquals(4, scaledOnly.scale)
    }

    @Test
    fun operandListsSplitOutsideBrackets() {
        val ops = X86OperandParser.parseAll("eax, dword ptr [rdx + rax*4]")
        assertEquals(2, ops.size)
        assertTrue(ops[1] is MemOpd)
        assertTrue(X86OperandParser.parseAll("").isEmpty())
    }
}
