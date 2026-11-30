package com.mobileasm.elf

class ElfParseException(message: String) : Exception(message)

object ElfConst {
    const val ET_REL = 1
    const val ET_EXEC = 2
    const val ET_DYN = 3
    const val ET_CORE = 4

    const val EM_386 = 3
    const val EM_MIPS = 8
    const val EM_PPC = 20
    const val EM_PPC64 = 21
    const val EM_ARM = 40
    const val EM_X86_64 = 62
    const val EM_AARCH64 = 183
    const val EM_RISCV = 243

    const val SHT_NULL = 0
    const val SHT_PROGBITS = 1
    const val SHT_SYMTAB = 2
    const val SHT_STRTAB = 3
    const val SHT_RELA = 4
    const val SHT_HASH = 5
    const val SHT_DYNAMIC = 6
    const val SHT_NOTE = 7
    const val SHT_NOBITS = 8
    const val SHT_REL = 9
    const val SHT_DYNSYM = 11
    const val SHT_INIT_ARRAY = 14
    const val SHT_FINI_ARRAY = 15

    const val SHF_WRITE = 0x1L
    const val SHF_ALLOC = 0x2L
    const val SHF_EXECINSTR = 0x4L

    const val PT_NULL = 0
    const val PT_LOAD = 1
    const val PT_DYNAMIC = 2
    const val PT_INTERP = 3
    const val PT_NOTE = 4
    const val PT_PHDR = 6
    const val PT_TLS = 7

    const val PF_X = 1
    const val PF_W = 2
    const val PF_R = 4

    const val STT_NOTYPE = 0
    const val STT_OBJECT = 1
    const val STT_FUNC = 2
    const val STT_SECTION = 3
    const val STT_FILE = 4
    const val STT_TLS = 6
    const val STT_GNU_IFUNC = 10

    const val STB_LOCAL = 0
    const val STB_GLOBAL = 1
    const val STB_WEAK = 2

    const val SHN_UNDEF = 0
    const val SHN_LORESERVE = 0xff00
}

data class ElfHeader(
    val is64: Boolean,
    val bigEndian: Boolean,
    val osAbi: Int,
    val abiVersion: Int,
    val type: Int,
    val machine: Int,
    val version: Long,
    val entry: Long,
    val phOff: Long,
    val shOff: Long,
    val flags: Long,
    val phEntSize: Int,
    val phNum: Int,
    val shEntSize: Int,
    val shNum: Int,
    val shStrIndex: Int,
)

data class ElfSection(
    val index: Int,
    val name: String,
    val type: Int,
    val flags: Long,
    val addr: Long,
    val offset: Long,
    val size: Long,
    /** Bytes of this section that are actually present in the file (0 for NOBITS). */
    val backedSize: Long,
    val link: Int,
    val info: Int,
    val align: Long,
    val entSize: Long,
) {
    val isAlloc: Boolean get() = flags and ElfConst.SHF_ALLOC != 0L
    val isExecutable: Boolean get() = flags and ElfConst.SHF_EXECINSTR != 0L
    val isWritable: Boolean get() = flags and ElfConst.SHF_WRITE != 0L

    /** Whether this section holds file-backed machine code. */
    val hasCode: Boolean get() = isExecutable && type != ElfConst.SHT_NOBITS && backedSize > 0

    val flagString: String
        get() = buildString {
            if (isWritable) append('W')
            if (isAlloc) append('A')
            if (isExecutable) append('X')
            if (isEmpty()) append('-')
        }
}

data class ElfSegment(
    val type: Int,
    val flags: Int,
    val offset: Long,
    val vaddr: Long,
    val paddr: Long,
    val fileSize: Long,
    val memSize: Long,
    val align: Long,
    /** Bytes of the segment actually present in the file. */
    val backedSize: Long,
) {
    val flagString: String
        get() = buildString {
            append(if (flags and ElfConst.PF_R != 0) 'R' else '-')
            append(if (flags and ElfConst.PF_W != 0) 'W' else '-')
            append(if (flags and ElfConst.PF_X != 0) 'X' else '-')
        }
}

data class ElfSymbol(
    val name: String,
    val value: Long,
    val size: Long,
    val info: Int,
    val other: Int,
    val sectionIndex: Int,
    val isDynamic: Boolean,
) {
    val type: Int get() = info and 0xf
    val bind: Int get() = info shr 4
    val isDefined: Boolean get() = sectionIndex != ElfConst.SHN_UNDEF
    val isFunction: Boolean get() = type == ElfConst.STT_FUNC || type == ElfConst.STT_GNU_IFUNC
    val isObject: Boolean get() = type == ElfConst.STT_OBJECT || type == ElfConst.STT_TLS
}

/** A file-backed run of bytes to disassemble, shown at [vaddr]. */
data class CodeRegion(
    val title: String,
    val vaddr: Long,
    val fileOffset: Long,
    val size: Long,
)

/** Result of mapping a virtual address into the file. */
data class MappedRange(
    val fileOffset: Long,
    /** Bytes available from this address to the end of the containing section/segment. */
    val remaining: Long,
)

object ElfNames {
    fun elfType(type: Int): String = when (type) {
        ElfConst.ET_REL -> "REL (relocatable)"
        ElfConst.ET_EXEC -> "EXEC (executable)"
        ElfConst.ET_DYN -> "DYN (shared object / PIE)"
        ElfConst.ET_CORE -> "CORE"
        else -> "0x%x".format(type)
    }

    fun machine(machine: Int): String = when (machine) {
        ElfConst.EM_386 -> "x86 (EM_386)"
        ElfConst.EM_X86_64 -> "x86-64 (EM_X86_64)"
        ElfConst.EM_ARM -> "ARM (EM_ARM)"
        ElfConst.EM_AARCH64 -> "AArch64 (EM_AARCH64)"
        ElfConst.EM_MIPS -> "MIPS (EM_MIPS)"
        ElfConst.EM_PPC -> "PowerPC (EM_PPC)"
        ElfConst.EM_PPC64 -> "PowerPC64 (EM_PPC64)"
        ElfConst.EM_RISCV -> "RISC-V (EM_RISCV)"
        else -> "Unknown (e_machine=$machine)"
    }

    fun osAbi(osAbi: Int): String = when (osAbi) {
        0 -> "System V"
        3 -> "Linux (GNU)"
        9 -> "FreeBSD"
        else -> "0x%x".format(osAbi)
    }

    fun sectionType(type: Int): String = when (type) {
        ElfConst.SHT_NULL -> "NULL"
        ElfConst.SHT_PROGBITS -> "PROGBITS"
        ElfConst.SHT_SYMTAB -> "SYMTAB"
        ElfConst.SHT_STRTAB -> "STRTAB"
        ElfConst.SHT_RELA -> "RELA"
        ElfConst.SHT_HASH -> "HASH"
        ElfConst.SHT_DYNAMIC -> "DYNAMIC"
        ElfConst.SHT_NOTE -> "NOTE"
        ElfConst.SHT_NOBITS -> "NOBITS"
        ElfConst.SHT_REL -> "REL"
        ElfConst.SHT_DYNSYM -> "DYNSYM"
        ElfConst.SHT_INIT_ARRAY -> "INIT_ARRAY"
        ElfConst.SHT_FINI_ARRAY -> "FINI_ARRAY"
        0x6ffffff6 -> "GNU_HASH"
        0x6ffffffe -> "VERNEED"
        0x6fffffff -> "VERSYM"
        else -> "0x%x".format(type)
    }

    fun segmentType(type: Int): String = when (type) {
        ElfConst.PT_NULL -> "NULL"
        ElfConst.PT_LOAD -> "LOAD"
        ElfConst.PT_DYNAMIC -> "DYNAMIC"
        ElfConst.PT_INTERP -> "INTERP"
        ElfConst.PT_NOTE -> "NOTE"
        ElfConst.PT_PHDR -> "PHDR"
        ElfConst.PT_TLS -> "TLS"
        0x6474e550 -> "GNU_EH_FRAME"
        0x6474e551 -> "GNU_STACK"
        0x6474e552 -> "GNU_RELRO"
        else -> "0x%x".format(type)
    }

    fun symbolType(type: Int): String = when (type) {
        ElfConst.STT_NOTYPE -> "NOTYPE"
        ElfConst.STT_OBJECT -> "OBJECT"
        ElfConst.STT_FUNC -> "FUNC"
        ElfConst.STT_SECTION -> "SECTION"
        ElfConst.STT_FILE -> "FILE"
        ElfConst.STT_TLS -> "TLS"
        ElfConst.STT_GNU_IFUNC -> "IFUNC"
        else -> "T$type"
    }

    fun symbolBind(bind: Int): String = when (bind) {
        ElfConst.STB_LOCAL -> "LOCAL"
        ElfConst.STB_GLOBAL -> "GLOBAL"
        ElfConst.STB_WEAK -> "WEAK"
        else -> "B$bind"
    }
}
