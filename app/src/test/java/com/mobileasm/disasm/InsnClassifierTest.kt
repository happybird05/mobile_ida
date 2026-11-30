package com.mobileasm.disasm

import org.junit.Assert.assertEquals
import org.junit.Test

class InsnClassifierTest {
    private fun kind(mn: String, ops: String, arch: Arch) = InsnClassifier.classify(mn, ops, arch)

    @Test
    fun x86() {
        assertEquals(InsnKind.Call, kind("call", "0x401000", Arch.X86_64))
        assertEquals(InsnKind.Jump, kind("jmp", "0x401000", Arch.X86_64))
        assertEquals(InsnKind.Jump, kind("jne", "0x401000", Arch.X86))
        assertEquals(InsnKind.Jump, kind("bnd jmp", "rax", Arch.X86_64))
        assertEquals(InsnKind.Return, kind("ret", "", Arch.X86_64))
        assertEquals(InsnKind.Return, kind("repz ret", "", Arch.X86_64))
        assertEquals(InsnKind.Nop, kind("nop", "", Arch.X86_64))
        assertEquals(InsnKind.Nop, kind("nop", "dword ptr [rax]", Arch.X86_64))
        assertEquals(InsnKind.Other, kind("mov", "eax, 1", Arch.X86_64))
        assertEquals(InsnKind.Data, kind(".byte", "0xff", Arch.X86_64))
    }

    @Test
    fun arm() {
        assertEquals(InsnKind.Call, kind("bl", "#0x1000", Arch.ARM))
        assertEquals(InsnKind.Call, kind("blx", "#0x1000", Arch.THUMB))
        assertEquals(InsnKind.Call, kind("bleq", "#0x1000", Arch.ARM))
        assertEquals(InsnKind.Jump, kind("b", "#0x1000", Arch.ARM))
        assertEquals(InsnKind.Jump, kind("bne", "#0x1000", Arch.ARM))
        assertEquals(InsnKind.Jump, kind("blt", "#0x1000", Arch.ARM)) // b + lt, not bl + t
        assertEquals(InsnKind.Jump, kind("b.w", "#0x1000", Arch.THUMB))
        assertEquals(InsnKind.Jump, kind("cbz", "r0, #0x1000", Arch.THUMB))
        assertEquals(InsnKind.Return, kind("bx", "lr", Arch.ARM))
        assertEquals(InsnKind.Return, kind("pop", "{r4, r5, pc}", Arch.THUMB))
        assertEquals(InsnKind.Jump, kind("bx", "r3", Arch.ARM))
        assertEquals(InsnKind.Other, kind("bic", "r0, r0, #1", Arch.ARM))
        assertEquals(InsnKind.Nop, kind("nop", "", Arch.ARM))
    }

    @Test
    fun arm64() {
        assertEquals(InsnKind.Call, kind("bl", "#0x1000", Arch.ARM64))
        assertEquals(InsnKind.Call, kind("blr", "x8", Arch.ARM64))
        assertEquals(InsnKind.Jump, kind("b", "#0x1000", Arch.ARM64))
        assertEquals(InsnKind.Jump, kind("b.eq", "#0x1000", Arch.ARM64))
        assertEquals(InsnKind.Jump, kind("cbnz", "x0, #0x1000", Arch.ARM64))
        assertEquals(InsnKind.Jump, kind("br", "x16", Arch.ARM64))
        assertEquals(InsnKind.Return, kind("ret", "", Arch.ARM64))
        assertEquals(InsnKind.Other, kind("bic", "x0, x0, x1", Arch.ARM64))
        assertEquals(InsnKind.Other, kind("bti", "c", Arch.ARM64))
    }

    @Test
    fun mipsPpcRiscv() {
        assertEquals(InsnKind.Call, kind("jal", "0x400100", Arch.MIPS32))
        assertEquals(InsnKind.Return, kind("jr", "\$ra", Arch.MIPS32))
        assertEquals(InsnKind.Jump, kind("beq", "\$a0, \$zero, 0x400100", Arch.MIPS32))

        assertEquals(InsnKind.Return, kind("blr", "", Arch.PPC64))
        assertEquals(InsnKind.Call, kind("bl", "0x10000", Arch.PPC32))
        assertEquals(InsnKind.Jump, kind("b", "0x10000", Arch.PPC32))

        assertEquals(InsnKind.Call, kind("jal", "ra, 0x1000", Arch.RISCV64))
        assertEquals(InsnKind.Jump, kind("jal", "zero, 0x1000", Arch.RISCV64))
        assertEquals(InsnKind.Return, kind("ret", "", Arch.RISCV64))
        assertEquals(InsnKind.Jump, kind("bne", "a0, a1, 0x1000", Arch.RISCV32))
    }
}
