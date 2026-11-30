package com.mobileasm.disasm

import com.mobileasm.elf.ElfConst
import com.mobileasm.elf.ElfFile

/** Architectures the native layer can decode. [id] must match `ArchId` in mobileasm.cpp. */
enum class Arch(
    val id: Int,
    val label: String,
    /** Upper bound on one instruction's length in bytes; sizes the byte window per page. */
    val maxInsnSize: Int,
    val isX86: Boolean = false,
) {
    ARM(0, "ARM (A32)", 4),
    THUMB(1, "ARM Thumb", 4),
    ARM64(2, "AArch64", 4),
    X86(3, "x86 (32-bit)", 15, isX86 = true),
    X86_64(4, "x86-64", 15, isX86 = true),
    MIPS32(5, "MIPS32", 4),
    MIPS64(6, "MIPS64", 4),
    PPC32(7, "PowerPC", 4),
    PPC64(8, "PowerPC64", 4),
    RISCV32(9, "RISC-V 32", 4),
    RISCV64(10, "RISC-V 64", 4),
}

/** x86 assembly syntax. Ignored for other architectures. */
enum class Syntax(val id: Int, val label: String) {
    DEFAULT(0, "Intel"),
    ATT(1, "AT&T"),
}

/**
 * Pick the decoder for code at [vaddr], or null if the ELF machine is unsupported.
 *
 * ARM is ambiguous (A32 vs Thumb); mapping symbols, Thumb-bit function symbols and the
 * entry point are consulted in that order.
 */
fun ElfFile.archFor(vaddr: Long): Arch? = when (header.machine) {
    ElfConst.EM_386 -> Arch.X86
    ElfConst.EM_X86_64 -> Arch.X86_64
    ElfConst.EM_AARCH64 -> Arch.ARM64
    ElfConst.EM_ARM ->
        if (isThumbAt(vaddr) ?: (hasThumbFunctions || (header.entry and 1L) != 0L)) Arch.THUMB else Arch.ARM
    ElfConst.EM_MIPS -> if (header.is64) Arch.MIPS64 else Arch.MIPS32
    ElfConst.EM_PPC -> Arch.PPC32
    ElfConst.EM_PPC64 -> Arch.PPC64
    ElfConst.EM_RISCV -> if (header.is64) Arch.RISCV64 else Arch.RISCV32
    else -> null
}
